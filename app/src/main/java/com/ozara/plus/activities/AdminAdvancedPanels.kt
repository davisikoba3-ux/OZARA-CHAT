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

    internal fun supabaseStatusBadge(slot: com.ozara.plus.supabase.SupabaseServerSlot): Triple<String, String, String> {
        val msSuffix = if (slot.lastLatencyMs > 0L) " ${slot.lastLatencyMs}ms" else ""
        return when {
            !slot.enabled -> Triple("DISABLED", "#6B7280", "#F3F4F6")
            !slot.isConfigured() -> Triple("EMPTY", "#6B7280", "#F3F4F6")
            slot.lastStatus == "LIVE" -> Triple("LIVE$msSuffix", "#065F46", "#D1FAE5")
            slot.lastStatus == "ONLINE" -> Triple("ONLINE$msSuffix", "#065F46", "#D1FAE5")
            slot.lastStatus == "RLS_ACTIVE" -> Triple("RLS OK$msSuffix", "#065F46", "#D1FAE5")
            slot.lastStatus == "SCHEMA_MISSING" -> Triple("SCHEMA TODO", "#92400E", "#FEF3C7")
            slot.lastStatus == "KEY_INVALID" -> Triple("BAD KEY", "#B91C1C", "#FEE2E2")
            slot.lastStatus == "OFFLINE" -> Triple("OFFLINE", "#B91C1C", "#FEE2E2")
            slot.lastStatus == "ERROR" -> Triple("ERROR", "#B91C1C", "#FEE2E2")
            else -> Triple("READY", "#1D4ED8", "#EFF6FF")
        }
    }

    internal fun supabaseMenuSummary(context: android.content.Context): String {
        val all = com.ozara.plus.supabase.OzaraSupabaseServerPool.getAllSlots(context)
        val active = com.ozara.plus.supabase.OzaraSupabaseServerPool.getActiveSlot(context)
        val readyCount = all.count { it.enabled && it.isConfigured() }
        if (!active.isConfigured()) {
            return "Not configured • Tap to add server slot"
        }
        val (badge, _, _) = supabaseStatusBadge(active)
        val extra = if (readyCount > 1) " • $readyCount slots" else ""
        return "${active.label}: $badge$extra"
    }

    fun renderSupabaseServersPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit,
        autoProbe: Boolean = true
    ) {
        OzaraSupabaseClient.init(activity)

        fun rerender() {
            if (activity.isFinishing || activity.isDestroyed) return
            container.removeAllViews()
            renderSupabaseServersPanel(activity, container, snapshot, scope, onRefresh, autoProbe = false)
        }

        container.addView(
            AdminUiKit.sectionHeader(
                activity,
                "Supabase Server Slots & Auto-Switch",
                "Manage Primary, Backup, and extra server plots with automatic failover switching."
            )
        )

        val allSlots = com.ozara.plus.supabase.OzaraSupabaseServerPool.getAllSlots(activity)
        val activeSlot = com.ozara.plus.supabase.OzaraSupabaseServerPool.getActiveSlot(activity)
        val enabledConfiguredCount = allSlots.count { it.enabled && it.isConfigured() }
        val autoSwitchOn = com.ozara.plus.supabase.OzaraSupabaseServerPool.isAutoSwitchEnabled(activity)

        val activeHealthy = activeSlot.lastStatus in setOf("LIVE", "ONLINE", "RLS_ACTIVE")
        val activeWarn = activeSlot.lastStatus in setOf("SCHEMA_MISSING", "UNCHECKED")
        val activeTitleColor = when {
            !activeSlot.isConfigured() -> "#D97706"
            activeHealthy -> "#059669"
            activeWarn -> "#D97706"
            else -> "#DC2626"
        }
        val activeCheckedText = if (activeSlot.lastCheckedMs > 0L) {
            " • Checked ${timeFmt.format(Date(activeSlot.lastCheckedMs))}"
        } else ""

        // 1. Active Server & Auto-Switch Controls
        val statusCard = AdminUiKit.whiteCard(activity, 14)
        val statusTitle = TextView(activity).apply {
            text = if (activeSlot.isConfigured()) {
                val (badgeLabel, _, _) = supabaseStatusBadge(activeSlot)
                "Active: ${activeSlot.label} • $badgeLabel"
            } else {
                "No Active Supabase Server Configured"
            }
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(activeTitleColor))
        }
        val statusBody = TextView(activity).apply {
            text = if (activeSlot.isConfigured()) {
                val statusDetail = when (activeSlot.lastStatus) {
                    "LIVE" -> "LIVE & Ready"
                    "ONLINE" -> "Online"
                    "RLS_ACTIVE" -> "Online (RLS enforcing auth)"
                    "SCHEMA_MISSING" -> "Online (run SQL schema)"
                    "KEY_INVALID" -> "Invalid publishable key (HTTP 401)"
                    "OFFLINE" -> "Offline / unreachable"
                    "ERROR" -> "Server error"
                    else -> if (autoProbe && enabledConfiguredCount > 0) "Checking live status..." else "Not checked yet"
                }
                val latTxt = if (activeSlot.lastLatencyMs > 0L) " (${activeSlot.lastLatencyMs} ms)" else ""
                "${activeSlot.displayHost()} • Key: ${activeSlot.maskedKey()}\n" +
                    "Status: $statusDetail$latTxt$activeCheckedText • $enabledConfiguredCount ready slot(s)"
            } else {
                "Tap '+ Add Server Slot' below (or configure AI Studio Secrets) using your HTTPS Project URL and Publishable Key."
            }
            textSize = 12f
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, AdminUiKit.dp(activity, 4), 0, AdminUiKit.dp(activity, 8))
        }

        if (autoProbe && enabledConfiguredCount > 0) {
            scope.launch {
                val res = OzaraSupabaseClient.ping(activity)
                if (res.switchedFrom != null) {
                    OzaraUiUtils.showToast(activity, "Auto-switched: ${res.switchedFrom} → ${res.slotLabel}")
                }
                rerender()
            }
        }

        val swAuto = SwitchCompat(activity).apply {
            text = "Auto-Switch to next healthy slot on failure"
            isChecked = autoSwitchOn
            setTextColor(Color.parseColor("#111827"))
            minHeight = AdminUiKit.dp(activity, 48)
            setOnCheckedChangeListener { _, checked ->
                com.ozara.plus.supabase.OzaraSupabaseServerPool.setAutoSwitchEnabled(activity, checked)
                OzaraUiUtils.showToast(
                    activity,
                    if (checked) "Auto-Switch failover enabled" else "Auto-Switch disabled (manual only)"
                )
            }
        }

        val countsText = TextView(activity).apply {
            text = "Tap 'Check Tables' to verify live row counts on the active server."
            textSize = 12f
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, AdminUiKit.dp(activity, 6), 0, AdminUiKit.dp(activity, 4))
        }

        val topScroll = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, AdminUiKit.dp(activity, 4), 0, AdminUiKit.dp(activity, 4))
        }
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(AdminUiKit.chipButton(activity, "Ping Active", "#2563EB", "#FFFFFF") {
            statusBody.text = "Pinging active server..."
            scope.launch {
                val res = OzaraSupabaseClient.ping(activity)
                if (res.switchedFrom != null) {
                    OzaraUiUtils.showToast(activity, "Auto-switched: ${res.switchedFrom} → ${res.slotLabel}")
                } else {
                    OzaraUiUtils.showToast(activity, res.message)
                }
                rerender()
            }
        })
        row.addView(AdminUiKit.chipButton(activity, "Auto-Select Fastest", "#059669", "#FFFFFF") {
            statusBody.text = "Testing all enabled server slots..."
            scope.launch {
                val results = OzaraSupabaseClient.pingAllAndSelectFastest(activity)
                val best = results.filter { it.reachable }.minByOrNull { it.latencyMs }
                OzaraUiUtils.showToast(
                    activity,
                    if (best != null) "Fastest: ${best.slotLabel} (${best.latencyMs} ms)"
                    else "No reachable Supabase slot found"
                )
                rerender()
            }
        })
        row.addView(AdminUiKit.chipButton(activity, "Check Tables", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
            countsText.text = "Loading table counts..."
            scope.launch {
                val tables = listOf(
                    "profiles",
                    "ozara_users",
                    "ozara_channels",
                    "ozara_tv_channels",
                    "ozara_blocked_links",
                    "ozara_announcements",
                    "ozara_admin_audit_logs"
                )
                val sb = StringBuilder()
                tables.forEach { tbl ->
                    val c = OzaraSupabaseClient.fetchTableCount(tbl, activity)
                    sb.append("• $tbl: ${c.getOrElse { "ERR (${it.message})" }}\n")
                }
                countsText.text = sb.toString().trim()
            }
        })
        topScroll.addView(row)

        statusCard.addView(statusTitle)
        statusCard.addView(statusBody)
        statusCard.addView(swAuto)
        statusCard.addView(topScroll)
        statusCard.addView(AdminUiKit.divider(activity))
        statusCard.addView(countsText)
        container.addView(statusCard)

        // 2. Server Slots ("Plots") List + Add Slot Button
        container.addView(
            AdminPanelRenderers.subLabel(
                activity,
                "SERVER SLOTS (${allSlots.size} / ${2 + com.ozara.plus.supabase.OzaraSupabaseServerPool.MAX_CUSTOM_SLOTS})"
            )
        )
        container.addView(AdminUiKit.greenButton(activity, "+ Add Server Slot") {
            showSupabaseSlotDialog(activity, existing = null, onSaved = { rerender() })
        })

        allSlots.forEach { slot ->
            val isActive = slot.id == activeSlot.id && slot.isConfigured() && slot.enabled
            val card = AdminUiKit.whiteCard(activity, 14)

            val headerRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleCol.addView(TextView(activity).apply {
                text = slot.label + if (isActive) " ★ ACTIVE" else if (slot.isBuiltIn) " (Secrets)" else ""
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(if (isActive) "#059669" else "#111827"))
            })
            titleCol.addView(TextView(activity).apply {
                text = if (slot.isConfigured()) {
                    "${slot.displayHost()} • Key: ${slot.maskedKey()}"
                } else {
                    "Not configured — tap Edit to add URL & Publishable Key"
                }
                textSize = 12f
                setTextColor(Color.parseColor("#4B5563"))
                setPadding(0, AdminUiKit.dp(activity, 2), 0, 0)
            })
            val (badgeLabel, badgeTextColor, badgeBgColor) = supabaseStatusBadge(slot)
            val badge = TextView(activity).apply {
                text = badgeLabel
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor(badgeTextColor))
                setPadding(AdminUiKit.dp(activity, 8), AdminUiKit.dp(activity, 4), AdminUiKit.dp(activity, 8), AdminUiKit.dp(activity, 4))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = AdminUiKit.dp(activity, 8).toFloat()
                    setColor(Color.parseColor(badgeBgColor))
                }
            }
            headerRow.addView(titleCol)
            headerRow.addView(badge)
            card.addView(headerRow)

            if (slot.lastCheckedMs > 0L) {
                card.addView(TextView(activity).apply {
                    val latSuffix = if (slot.lastLatencyMs > 0L) " • ${slot.lastLatencyMs} ms" else ""
                    text = "Last checked: ${timeFmt.format(Date(slot.lastCheckedMs))}$latSuffix"
                    textSize = 11f
                    setTextColor(Color.parseColor("#6B7280"))
                    setPadding(0, AdminUiKit.dp(activity, 3), 0, 0)
                })
            }

            if (slot.lastError.isNotBlank()) {
                val isWarnOnly = slot.lastStatus == "SCHEMA_MISSING" || slot.lastStatus == "RLS_ACTIVE"
                card.addView(TextView(activity).apply {
                    text = if (isWarnOnly) slot.lastError else "Last error: ${slot.lastError}"
                    textSize = 11f
                    setTextColor(Color.parseColor(if (isWarnOnly) "#92400E" else "#DC2626"))
                    setPadding(0, AdminUiKit.dp(activity, 3), 0, 0)
                })
            }

            val actScroll = android.widget.HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, AdminUiKit.dp(activity, 8), 0, 0)
            }
            val actRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            if (!isActive && slot.enabled && slot.isConfigured()) {
                actRow.addView(AdminUiKit.chipButton(activity, "Set Active", "#059669", "#FFFFFF") {
                    com.ozara.plus.supabase.OzaraSupabaseServerPool.setActiveSlot(
                        activity, slot.id, "Manual switch by admin", isAutomatic = false
                    )
                    OzaraUiUtils.showToast(activity, "Active server set to ${slot.label}")
                    rerender()
                })
            }
            if (slot.isConfigured()) {
                actRow.addView(AdminUiKit.chipButton(activity, "Ping", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
                    scope.launch {
                        val res = OzaraSupabaseClient.pingSlot(activity, slot)
                        OzaraUiUtils.showToast(activity, "${slot.label}: ${res.message}")
                        rerender()
                    }
                })
            }
            actRow.addView(AdminUiKit.chipButton(activity, "Edit", "#F3F4F6", "#111827", "#D1D5DB") {
                showSupabaseSlotDialog(activity, existing = slot, onSaved = { rerender() })
            })
            actRow.addView(
                AdminUiKit.chipButton(
                    activity,
                    if (slot.enabled) "Disable" else "Enable",
                    if (slot.enabled) "#FEF3C7" else "#D1FAE5",
                    if (slot.enabled) "#92400E" else "#065F46"
                ) {
                    com.ozara.plus.supabase.OzaraSupabaseServerPool.setSlotEnabled(activity, slot.id, !slot.enabled)
                    rerender()
                }
            )
            if (!slot.isBuiltIn) {
                actRow.addView(AdminUiKit.chipButton(activity, "Delete", "#FEE2E2", "#B91C1C") {
                    androidx.appcompat.app.AlertDialog.Builder(activity)
                        .setTitle("Remove ${slot.label}?")
                        .setMessage("This removes the saved server slot from Admin Studio.")
                        .setPositiveButton("Delete") { _, _ ->
                            com.ozara.plus.supabase.OzaraSupabaseServerPool.deleteCustomSlot(activity, slot.id)
                            rerender()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                })
            }
            actScroll.addView(actRow)
            card.addView(actScroll)
            container.addView(card)
        }

        // 3. Migration & Sync Card
        val syncCard = AdminUiKit.whiteCard(activity, 14)
        syncCard.addView(TextView(activity).apply {
            text = "Sync & Multi-Slot Migration"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val syncOutput = TextView(activity).apply {
            text = "Ready to mirror Firestore data to your active slot or migrate across all enabled slots."
            textSize = 12f
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, AdminUiKit.dp(activity, 6), 0, 0)
        }
        syncCard.addView(AdminUiKit.greenButton(activity, "Sync All Tables to Active Slot") {
            syncOutput.text = "Syncing to ${activeSlot.label}..."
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
        val migRow = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
        }
        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(AdminUiKit.chipButton(activity, "Migrate to ALL Slots", "#2563EB", "#FFFFFF") {
            syncOutput.text = "Mirroring to all enabled slots..."
            scope.launch {
                val results = AdminCloudRepository.syncAllToAllEnabledSlots(activity, snapshot)
                syncOutput.text = results.joinToString("\n")
                AdminCloudRepository.logAdminAction(
                    activity,
                    "SUPABASE_MULTI_MIGRATE",
                    "SERVER",
                    "$enabledConfiguredCount slots",
                    results.firstOrNull().orEmpty()
                )
            }
        })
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
                val r = OzaraSupabaseClient.upsertRows("ozara_users", arr, onConflict = "uid", context = activity)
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
                val r = OzaraSupabaseClient.upsertRows("ozara_tv_channels", arr, onConflict = "id", context = activity)
                syncOutput.text = r.message
                OzaraUiUtils.showToast(activity, r.message)
            }
        })
        migRow.addView(btnRow)
        syncCard.addView(migRow)
        syncCard.addView(syncOutput)
        container.addView(syncCard)

        // 4. Security Notice
        val secCard = AdminUiKit.whiteCard(activity, 12)
        secCard.addView(TextView(activity).apply {
            text = "Key Safety"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#B91C1C"))
        })
        secCard.addView(TextView(activity).apply {
            text = "Only enter your public Publishable Key (sb_publishable_... or anon JWT) here. Secret/service_role keys (sb_secret_...) are automatically blocked so they can never be exposed inside the APK."
            textSize = 11f
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, AdminUiKit.dp(activity, 2), 0, 0)
        })
        container.addView(secCard)

        // 5. Switch / Failover History
        val switchLog = com.ozara.plus.supabase.OzaraSupabaseServerPool.getSwitchLog(activity)
        container.addView(AdminPanelRenderers.subLabel(activity, "FAILOVER & SWITCH HISTORY (${switchLog.size})"))
        if (switchLog.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No server switches recorded yet."))
        } else {
            switchLog.take(10).forEach { ev ->
                val c = AdminUiKit.whiteCard(activity, 12)
                val kind = if (ev.isAutomatic) "AUTO-SWITCH" else "MANUAL"
                val dt = if (ev.timestampMs > 0L) timeFmt.format(Date(ev.timestampMs)) else "Just now"
                c.addView(TextView(activity).apply {
                    text = "$kind • ${ev.fromLabel} → ${ev.toLabel}"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(if (ev.isAutomatic) "#D97706" else "#2563EB"))
                })
                c.addView(TextView(activity).apply {
                    text = "${ev.reason}\n$dt"
                    textSize = 11f
                    setTextColor(Color.parseColor("#6B7280"))
                })
                container.addView(c)
            }
        }
    }

    private fun showSupabaseSlotDialog(
        activity: AdminStudioActivity,
        existing: com.ozara.plus.supabase.SupabaseServerSlot?,
        onSaved: () -> Unit
    ) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            val p = AdminUiKit.dp(activity, 18)
            setPadding(p, p, p, AdminUiKit.dp(activity, 8))
        }
        val etLabel = AdminUiKit.lightInput(
            activity,
            "Slot Name (e.g. Migration EU, Backup 3)",
            existing?.label.orEmpty()
        )
        val etUrl = AdminUiKit.lightInput(
            activity,
            "Project URL (https://xxxxx.supabase.co)",
            existing?.url.orEmpty()
        )
        val etKey = AdminUiKit.lightInput(
            activity,
            "Publishable Key ONLY (sb_publishable_... / anon)",
            existing?.publishableKey.orEmpty()
        )
        val swEnabled = SwitchCompat(activity).apply {
            text = "Enable slot for Auto-Switch & Migration"
            isChecked = existing?.enabled ?: true
            setTextColor(Color.parseColor("#111827"))
            minHeight = AdminUiKit.dp(activity, 48)
        }
        val hint = TextView(activity).apply {
            text = "Secret keys (sb_secret_... / service_role) are blocked for security. Rotate any secret key you pasted into chat."
            textSize = 11f
            setTextColor(Color.parseColor("#B91C1C"))
            setPadding(0, AdminUiKit.dp(activity, 4), 0, 0)
        }
        box.addView(etLabel)
        box.addView(etUrl)
        box.addView(etKey)
        box.addView(swEnabled)
        box.addView(hint)

        val dlg = androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle(if (existing == null) "Add Supabase Server Slot" else "Edit ${existing.label}")
            .setView(box)
            .setPositiveButton("Save Slot", null)
            .setNegativeButton("Cancel", null)
            .create()

        dlg.setOnShowListener {
            dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val res = com.ozara.plus.supabase.OzaraSupabaseServerPool.upsertCustomSlot(
                    context = activity,
                    existingId = existing?.id,
                    label = etLabel.text?.toString().orEmpty(),
                    url = etUrl.text?.toString().orEmpty(),
                    publishableKey = etKey.text?.toString().orEmpty(),
                    enabled = swEnabled.isChecked
                )
                res.onSuccess { saved ->
                    OzaraUiUtils.showToast(activity, "Saved ${saved.label}")
                    dlg.dismiss()
                    onSaved()
                }.onFailure { err ->
                    OzaraUiUtils.showToast(activity, err.message ?: "Invalid server details")
                }
            }
        }
        dlg.show()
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
                • Supabase Server: ${supabaseMenuSummary(activity)} (${if (OzaraSupabaseClient.isConfigured()) OzaraSupabaseClient.displayHost() else "no slot set"})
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
