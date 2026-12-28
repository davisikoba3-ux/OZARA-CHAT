package com.ozara.plus.activities

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.example.data.LiveTvCatalog
import com.ozara.plus.models.LinkDetection
import com.ozara.plus.moderation.LinkModerationStatus
import com.ozara.plus.moderation.OzaraLinkModeration
import com.ozara.plus.supabase.OzaraSupabaseClient
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object AdminAdvancedPanels {

    private val timeFmt = SimpleDateFormat("MMM d, HH:mm", Locale.US)

    fun renderChannelsPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(
            AdminUiKit.sectionHeader(
                activity,
                "Add & Manage Channels",
                "Create official OZARA+ broadcast channels, assign BlueTick ✓, suspend, block, or delete."
            )
        )

        val form = AdminUiKit.whiteCard(activity, 14)
        form.addView(TextView(activity).apply {
            text = "Create Official Channel"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val etTitle = AdminUiKit.lightInput(activity, "Channel Name (e.g. OZARA+ News Uganda)")
        val etDesc = AdminUiKit.lightInput(activity, "Description / welcome message...", minLinesCount = 2)
        val swPublic = SwitchCompat(activity).apply {
            text = "Public channel (discoverable by all users)"
            isChecked = true
            setTextColor(Color.parseColor("#111827"))
            minHeight = AdminUiKit.dp(activity, 48)
        }
        val swVerified = SwitchCompat(activity).apply {
            text = "Give BlueTick ✓ verified badge"
            isChecked = true
            setTextColor(Color.parseColor("#111827"))
            minHeight = AdminUiKit.dp(activity, 48)
        }
        form.addView(etTitle)
        form.addView(etDesc)
        form.addView(swPublic)
        form.addView(swVerified)
        form.addView(AdminUiKit.greenButton(activity, "+ Create Channel") {
            val title = etTitle.text?.toString().orEmpty().trim()
            val desc = etDesc.text?.toString().orEmpty().trim()
            if (title.length < 3) {
                OzaraUiUtils.showToast(activity, "Channel name must be at least 3 characters")
                return@greenButton
            }
            scope.launch {
                val res = AdminCloudRepository.createOfficialChannel(
                    context = activity,
                    title = title,
                    description = desc,
                    isPublic = swPublic.isChecked,
                    verified = swVerified.isChecked
                )
                res.onSuccess {
                    OzaraUiUtils.showToast(activity, "Channel \"$title\" created!")
                    etTitle.setText("")
                    etDesc.setText("")
                    onRefresh()
                }.onFailure { err ->
                    OzaraUiUtils.showToast(activity, err.message ?: "Failed to create channel")
                }
            }
        })
        container.addView(form)

        container.addView(AdminPanelRenderers.subLabel(activity, "ALL CHANNELS & GROUPS (${snapshot.groups.size})"))
        if (snapshot.groups.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No channels or groups yet."))
            return
        }
        snapshot.groups.forEach { g ->
            val card = AdminUiKit.whiteCard(activity, 14)
            card.addView(TextView(activity).apply {
                text = g.title + if (g.isVerified) " ✓" else ""
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            val state = when {
                g.isBlocked -> "BLOCKED"
                g.isSuspended -> "SUSPENDED"
                else -> "ACTIVE"
            }
            card.addView(TextView(activity).apply {
                text = "${g.chatType} • ${g.memberCount} member(s) • $state"
                textSize = 12f
                setTextColor(
                    Color.parseColor(
                        when {
                            g.isBlocked -> "#DC2626"
                            g.isSuspended -> "#D97706"
                            else -> "#059669"
                        }
                    )
                )
                setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 10))
            })

            val row1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            row1.addView(
                AdminUiKit.chipButton(
                    activity,
                    label = if (g.isVerified) "Remove ✓" else "BlueTick ✓",
                    bgHex = if (g.isVerified) "#F3F4F6" else "#2563EB",
                    textHex = if (g.isVerified) "#111827" else "#FFFFFF"
                ) {
                    scope.launch {
                        val ok = AdminCloudRepository.setGroupBlueTick(activity, g.chatId, !g.isVerified)
                        OzaraUiUtils.showToast(activity, if (ok) "Channel badge updated" else "Update failed")
                        if (ok) onRefresh()
                    }
                }
            )
            row1.addView(
                AdminUiKit.chipButton(
                    activity,
                    label = if (g.isSuspended) "Unsuspend" else "Suspend",
                    bgHex = if (g.isSuspended) "#D1FAE5" else "#FEF3C7",
                    textHex = if (g.isSuspended) "#065F46" else "#92400E"
                ) {
                    scope.launch {
                        AdminCloudRepository.updateGroupModeration(activity, g.chatId, suspend = !g.isSuspended)
                        onRefresh()
                    }
                }
            )
            row1.addView(
                AdminUiKit.chipButton(
                    activity,
                    label = if (g.isBlocked) "Unblock" else "Block",
                    bgHex = if (g.isBlocked) "#25D366" else "#FEE2E2",
                    textHex = if (g.isBlocked) "#FFFFFF" else "#B91C1C"
                ) {
                    scope.launch {
                        AdminCloudRepository.updateGroupModeration(activity, g.chatId, ban = !g.isBlocked)
                        onRefresh()
                    }
                }
            )
            card.addView(row1)
            container.addView(card)
        }
    }

    fun renderLinkMonitorPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(
            AdminUiKit.sectionHeader(
                activity,
                "Link Suspend, Block & Monitor",
                "Restrict malicious or banned links across chats & in-app browser, and monitor shared URLs."
            )
        )

        val addCard = AdminUiKit.whiteCard(activity, 14)
        addCard.addView(TextView(activity).apply {
            text = "Add Link / Domain Rule"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val etPattern = AdminUiKit.lightInput(activity, "Domain or URL (e.g. spam-site.com or https://bad.link/x)")
        val etReason = AdminUiKit.lightInput(activity, "Reason (shown to users if blocked/suspended)")
        addCard.addView(etPattern)
        addCard.addView(etReason)

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            Triple("Block Link", LinkModerationStatus.BLOCKED, "#DC2626"),
            Triple("Suspend Link", LinkModerationStatus.SUSPENDED, "#D97706"),
            Triple("Allow", LinkModerationStatus.ALLOWED, "#059669")
        ).forEach { (label, status, hex) ->
            btnRow.addView(AdminUiKit.chipButton(activity, label, hex, "#FFFFFF") {
                val raw = etPattern.text?.toString().orEmpty().trim()
                val reason = etReason.text?.toString().orEmpty().trim()
                scope.launch {
                    val res = OzaraLinkModeration.saveRule(activity, raw, status, reason)
                    res.onSuccess { rule ->
                        AdminCloudRepository.logAdminAction(
                            activity,
                            "LINK_${status.name}",
                            "LINK",
                            rule.id,
                            "${rule.pattern} — ${rule.reason}"
                        )
                        OzaraUiUtils.showToast(activity, "${rule.pattern} marked ${status.name}")
                        etPattern.setText("")
                        etReason.setText("")
                        onRefresh()
                    }.onFailure { err ->
                        OzaraUiUtils.showToast(activity, err.message ?: "Invalid URL/domain")
                    }
                }
            })
        }
        addCard.addView(btnRow)
        container.addView(addCard)

        // Active Rules
        container.addView(AdminPanelRenderers.subLabel(activity, "ACTIVE LINK RULES (${snapshot.linkRules.size})"))
        if (snapshot.linkRules.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No blocked or suspended link rules yet."))
        } else {
            snapshot.linkRules.forEach { rule ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = rule.pattern
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#111827"))
                })
                card.addView(TextView(activity).apply {
                    text = "${rule.status.name} • ${rule.hitCount} hit(s) • ${rule.reason.ifBlank { "No reason" }}"
                    textSize = 12f
                    setTextColor(
                        Color.parseColor(
                            when (rule.status) {
                                LinkModerationStatus.BLOCKED -> "#DC2626"
                                LinkModerationStatus.SUSPENDED -> "#D97706"
                                LinkModerationStatus.ALLOWED -> "#059669"
                            }
                        )
                    )
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 8))
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                if (rule.status != LinkModerationStatus.BLOCKED) {
                    row.addView(AdminUiKit.chipButton(activity, "Block", "#FEE2E2", "#B91C1C") {
                        scope.launch {
                            OzaraLinkModeration.saveRule(activity, rule.pattern, LinkModerationStatus.BLOCKED, rule.reason)
                            AdminCloudRepository.logAdminAction(activity, "LINK_BLOCKED", "LINK", rule.id, rule.pattern)
                            onRefresh()
                        }
                    })
                }
                if (rule.status != LinkModerationStatus.SUSPENDED) {
                    row.addView(AdminUiKit.chipButton(activity, "Suspend", "#FEF3C7", "#92400E") {
                        scope.launch {
                            OzaraLinkModeration.saveRule(activity, rule.pattern, LinkModerationStatus.SUSPENDED, rule.reason)
                            AdminCloudRepository.logAdminAction(activity, "LINK_SUSPENDED", "LINK", rule.id, rule.pattern)
                            onRefresh()
                        }
                    })
                }
                if (rule.status != LinkModerationStatus.ALLOWED) {
                    row.addView(AdminUiKit.chipButton(activity, "Allow", "#D1FAE5", "#065F46") {
                        scope.launch {
                            OzaraLinkModeration.saveRule(activity, rule.pattern, LinkModerationStatus.ALLOWED, rule.reason)
                            AdminCloudRepository.logAdminAction(activity, "LINK_ALLOWED", "LINK", rule.id, rule.pattern)
                            onRefresh()
                        }
                    })
                }
                row.addView(AdminUiKit.chipButton(activity, "Delete", "#F3F4F6", "#111827", "#D1D5DB") {
                    scope.launch {
                        OzaraLinkModeration.deleteRule(activity, rule.id)
                        AdminCloudRepository.logAdminAction(activity, "LINK_RULE_DELETED", "LINK", rule.id, rule.pattern)
                        onRefresh()
                    }
                })
                card.addView(row)
                container.addView(card)
            }
        }

        // Live Monitor: Detected URLs inside recent messages & statuses
        val detectedLinks = buildList {
            snapshot.messages.forEach { m ->
                LinkDetection.extractUrls(m.text).forEach { url ->
                    add(Triple(url, "${m.senderName} in ${m.chatTitle}", m))
                }
            }
        }
        container.addView(AdminPanelRenderers.subLabel(activity, "SHARED LINKS MONITOR (${detectedLinks.size})"))
        if (detectedLinks.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No links detected in recent cloud messages."))
        } else {
            detectedLinks.take(25).forEach { (url, sourceLabel, msg) ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = url
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#1D4ED8"))
                })
                card.addView(TextView(activity).apply {
                    text = "Shared by $sourceLabel"
                    textSize = 11f
                    setTextColor(Color.parseColor("#6B7280"))
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 8))
                })
                val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                r.addView(AdminUiKit.chipButton(activity, "Suspend", "#FEF3C7", "#92400E") {
                    scope.launch {
                        OzaraLinkModeration.saveRule(activity, url, LinkModerationStatus.SUSPENDED, "Suspended from Monitor")
                        AdminCloudRepository.logAdminAction(activity, "LINK_SUSPENDED", "LINK", url, sourceLabel)
                        OzaraUiUtils.showToast(activity, "Link suspended")
                        onRefresh()
                    }
                })
                r.addView(AdminUiKit.chipButton(activity, "Block", "#FEE2E2", "#B91C1C") {
                    scope.launch {
                        OzaraLinkModeration.saveRule(activity, url, LinkModerationStatus.BLOCKED, "Blocked from Monitor")
                        AdminCloudRepository.logAdminAction(activity, "LINK_BLOCKED", "LINK", url, sourceLabel)
                        OzaraUiUtils.showToast(activity, "Link blocked")
                        onRefresh()
                    }
                })
                r.addView(AdminUiKit.chipButton(activity, "Delete Msg", "#F3F4F6", "#111827", "#D1D5DB") {
                    scope.launch {
                        AdminCloudRepository.deleteMessage(activity, msg.chatId, msg.msgId)
                        onRefresh()
                    }
                })
                card.addView(r)
                container.addView(card)
            }
        }

        // Hit Events Feed
        container.addView(AdminPanelRenderers.subLabel(activity, "BLOCKED / SUSPENDED HITS (${snapshot.linkEvents.size})"))
        if (snapshot.linkEvents.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No blocked link attempts logged yet."))
        } else {
            snapshot.linkEvents.take(25).forEach { ev ->
                val card = AdminUiKit.whiteCard(activity, 12)
                card.addView(TextView(activity).apply {
                    text = "${ev.action} • ${ev.source} • ${ev.host}"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#DC2626"))
                })
                card.addView(TextView(activity).apply {
                    val dt = if (ev.createdAtMs > 0L) timeFmt.format(Date(ev.createdAtMs)) else "Just now"
                    text = "${ev.url}\n$dt • uid=${ev.reporterUid.take(10)}"
                    textSize = 11f
                    setTextColor(Color.parseColor("#4B5563"))
                })
                container.addView(card)
            }
        }
    }

    fun renderSupabaseServersPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(
            AdminUiKit.sectionHeader(
                activity,
                "Supabase Servers",
                "Connect & sync OZARA+ PostgreSQL mirror tables using AI Studio Secrets."
            )
        )

        val configured = OzaraSupabaseClient.isConfigured()
        val statusCard = AdminUiKit.whiteCard(activity, 14)
        val statusTitle = TextView(activity).apply {
            text = if (configured) "Server: ${OzaraSupabaseClient.displayHost()}" else "Supabase Secrets Not Set"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(if (configured) "#059669" else "#D97706"))
        }
        val statusBody = TextView(activity).apply {
            text = if (configured) {
                "Configured via BuildConfig (SUPABASE_URL & SUPABASE_ANON_KEY). Tap Ping to test live latency."
            } else {
                "Add SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets panel (never hardcode keys), then run supabase_schema.sql in your Supabase SQL Editor."
            }
            textSize = 12f
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, AdminUiKit.dp(activity, 4), 0, AdminUiKit.dp(activity, 10))
        }
        val countsText = TextView(activity).apply {
            text = "Tap 'Check Tables' to fetch live Supabase row counts."
            textSize = 12f
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, AdminUiKit.dp(activity, 6), 0, AdminUiKit.dp(activity, 6))
        }
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(AdminUiKit.chipButton(activity, "Ping Server", "#2563EB", "#FFFFFF") {
            statusBody.text = "Pinging Supabase REST..."
            scope.launch {
                val res = OzaraSupabaseClient.ping()
                statusBody.text = res.message
                statusTitle.setTextColor(Color.parseColor(if (res.reachable) "#059669" else "#DC2626"))
            }
        })
        row.addView(AdminUiKit.chipButton(activity, "Check Tables", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
            countsText.text = "Loading table counts..."
            scope.launch {
                val tables = listOf(
                    "ozara_users",
                    "ozara_channels",
                    "ozara_tv_channels",
                    "ozara_blocked_links",
                    "ozara_announcements",
                    "ozara_admin_audit_logs"
                )
                val sb = StringBuilder()
                tables.forEach { tbl ->
                    val c = OzaraSupabaseClient.fetchTableCount(tbl)
                    sb.append("• $tbl: ${c.getOrElse { "ERR (${it.message})" }}\n")
                }
                countsText.text = sb.toString().trim()
            }
        })
        statusCard.addView(statusTitle)
        statusCard.addView(statusBody)
        statusCard.addView(row)
        statusCard.addView(AdminUiKit.divider(activity))
        statusCard.addView(countsText)
        container.addView(statusCard)

        val syncCard = AdminUiKit.whiteCard(activity, 14)
        syncCard.addView(TextView(activity).apply {
            text = "Sync Data to Supabase"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val syncOutput = TextView(activity).apply {
            text = "Ready to mirror Firestore data to Supabase."
            textSize = 12f
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, AdminUiKit.dp(activity, 6), 0, 0)
        }
        syncCard.addView(AdminUiKit.greenButton(activity, "Sync All Tables to Supabase") {
            syncOutput.text = "Syncing..."
            scope.launch {
                val results = AdminCloudRepository.syncAllToSupabase(activity, snapshot)
                syncOutput.text = results.joinToString("\n") { "• $it" }
                AdminCloudRepository.logAdminAction(
                    activity,
                    "SUPABASE_SYNC",
                    "SERVER",
                    OzaraSupabaseClient.displayHost(),
                    results.firstOrNull().orEmpty()
                )
                onRefresh()
            }
        })
        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(AdminUiKit.chipButton(activity, "Sync Users", "#F3F4F6", "#111827", "#D1D5DB") {
            scope.launch {
                val arr = JSONArray()
                snapshot.users.forEach { u ->
                    arr.put(JSONObject().apply {
                        put("uid", u.uid)
                        put("username", u.username)
                        put("display_name", u.displayName)
                        put("email", u.email)
                        put("ozara_number", u.ozaraNumberFormatted)
                        put("country_code", u.countryCode)
                        put("is_verified", u.isVerified)
                        put("is_suspended", u.isSuspended)
                        put("is_banned", u.isBanned)
                        put("suspended_reason", u.suspendedReason)
                        put("app_version", u.installedAppVersion)
                    })
                }
                val r = OzaraSupabaseClient.upsertRows("ozara_users", arr, onConflict = "uid")
                syncOutput.text = r.message
                OzaraUiUtils.showToast(activity, r.message)
            }
        })
        btnRow.addView(AdminUiKit.chipButton(activity, "Sync TV Links", "#F3F4F6", "#111827", "#D1D5DB") {
            scope.launch {
                val arr = JSONArray()
                LiveTvCatalog.allAvailableChannels().forEach { ch ->
                    arr.put(JSONObject().apply {
                        put("id", ch.id)
                        put("name", ch.name)
                        put("stream_uri", ch.streamUri)
                        put("category", ch.category.name)
                        put("country", ch.country)
                        put("logo_url", ch.logoUrl)
                        put("enabled", LiveTvCatalog.isChannelEnabled(ch.id))
                    })
                }
                val r = OzaraSupabaseClient.upsertRows("ozara_tv_channels", arr, onConflict = "id")
                syncOutput.text = r.message
                OzaraUiUtils.showToast(activity, r.message)
            }
        })
        syncCard.addView(btnRow)
        syncCard.addView(syncOutput)
        container.addView(syncCard)
    }

    fun renderAuditMonitorPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot
    ) {
        container.addView(
            AdminUiKit.sectionHeader(
                activity,
                "Audit Log & System Monitor",
                "Real-time overview of accounts, moderation, links, and every admin action."
            )
        )

        val statsCard = AdminUiKit.whiteCard(activity, 14)
        statsCard.addView(TextView(activity).apply {
            text = "Platform Summary"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 6))
        })
        statsCard.addView(TextView(activity).apply {
            text = """
                • Users: ${snapshot.users.size} (${snapshot.users.count { it.isVerified }} verified, ${snapshot.users.count { it.isSuspended }} suspended, ${snapshot.users.count { it.isBanned }} banned)
                • Groups & Channels: ${snapshot.groups.size} (${snapshot.groups.count { it.isBlocked }} blocked, ${snapshot.groups.count { it.isSuspended }} suspended)
                • Link Rules: ${snapshot.linkRules.size} (${snapshot.linkRules.count { it.status == LinkModerationStatus.BLOCKED }} blocked, ${snapshot.linkRules.count { it.status == LinkModerationStatus.SUSPENDED }} suspended)
                • Blocked/Suspended Link Hits: ${snapshot.linkEvents.size}
                • Active Live Watch Rooms: ${snapshot.watchRooms.size}
                • Statuses: ${snapshot.statuses.size} • Recent Msgs: ${snapshot.messages.size}
                • Supabase Server: ${if (OzaraSupabaseClient.isConfigured()) OzaraSupabaseClient.displayHost() else "Not configured"}
            """.trimIndent()
            textSize = 13f
            setTextColor(Color.parseColor("#374151"))
        })
        container.addView(statsCard)

        container.addView(AdminPanelRenderers.subLabel(activity, "ADMIN AUDIT LOG (${snapshot.auditLogs.size})"))
        if (snapshot.auditLogs.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No admin actions logged yet."))
            return
        }
        snapshot.auditLogs.forEach { log ->
            val card = AdminUiKit.whiteCard(activity, 12)
            card.gravity = Gravity.START
            card.addView(TextView(activity).apply {
                text = "${log.action} • ${log.targetType}"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            card.addView(TextView(activity).apply {
                val ts = if (log.createdAtMs > 0L) timeFmt.format(Date(log.createdAtMs)) else "Just now"
                text = "${log.details.ifBlank { log.targetId }}\n$ts • ${log.adminEmail}"
                textSize = 11f
                setTextColor(Color.parseColor("#6B7280"))
            })
            container.addView(card)
        }
    }
}
