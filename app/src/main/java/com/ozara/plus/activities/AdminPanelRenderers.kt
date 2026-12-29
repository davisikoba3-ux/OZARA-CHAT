package com.ozara.plus.activities

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.example.R
import com.example.data.LiveTvCatalog
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.ozara.plus.tv.LiveTvHealthStore
import com.ozara.plus.tv.TvPlayerActivity
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.launch

enum class AdminSection(
    val title: String,
    val subtitle: String,
    val iconRes: Int
) {
    BLUETICK("BlueTick Verification", "Grant or remove blue checkmark ✓", R.drawable.ic_bluetick_verified_16),
    ALL_USERS("All Users", "Search directory and inspect profiles", R.drawable.ic_person_24),
    ALL_COUNTRIES("All Countries & Access", "Manage 195+ countries: users, access & notices", R.drawable.ic_shield_24),
    SUSPEND_BAN("Suspend & Ban", "Pause posting or block users & groups", R.drawable.ic_shield_24),
    CHANNELS("Add & Manage Channels", "Create official channels & BlueTick ✓", R.drawable.ic_megaphone_24),
    GROUPS("Groups & Channels", "Manage groups, titles, and moderation", R.drawable.ic_group_24),
    LINK_MONITOR("Link Block & Monitor", "Suspend, block & monitor shared URLs", R.drawable.ic_shield_24),
    LIVE_TVS("Monitor Live TVs", "Watch live channels and end rooms", R.drawable.ic_tv_24),
    TV_LINKS("TV Links (m3u8)", "Add, edit, test & toggle stream links", R.drawable.ic_play_24),
    DELETE_EDIT("Delete & Edit Content", "Moderate statuses, chats & posts", R.drawable.ic_edit_24),
    BROADCAST_PUSH("Broadcast Push", "Send push notices & country cut-off", R.drawable.ic_megaphone_24),
    APP_UPDATE("App Update (GDrive)", "Publish updates & track versions", R.drawable.ic_backup_24),
    ADD_CONTENT("Add Content", "Post official status, banner & alerts", R.drawable.ic_add_24),
    SUPABASE_SERVERS("Supabase Servers", "Server status, table counts & sync", R.drawable.ic_backup_24),
    AUDIT_MONITOR("Audit Log & Monitor", "Full admin action log & platform stats", R.drawable.ic_check_24)
}

internal object AdminUiKit {
    fun dp(activity: AdminStudioActivity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    fun whiteCard(activity: AdminStudioActivity, padDp: Int = 16): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_admin_white_card)
            val p = dp(activity, padDp)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 12) }
        }

    fun sectionHeader(activity: AdminStudioActivity, title: String, subtitle: String = ""): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(activity, 12))
            addView(TextView(activity).apply {
                text = title
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            if (subtitle.isNotBlank()) {
                addView(TextView(activity).apply {
                    text = subtitle
                    textSize = 13f
                    setTextColor(Color.parseColor("#6B7280"))
                    setPadding(0, dp(activity, 2), 0, 0)
                })
            }
        }

    fun lightInput(activity: AdminStudioActivity, hintText: String, initial: String = "", minLinesCount: Int = 1): EditText =
        EditText(activity).apply {
            hint = hintText
            setText(initial)
            setTextColor(Color.parseColor("#111827"))
            setHintTextColor(Color.parseColor("#9CA3AF"))
            textSize = 14f
            setBackgroundResource(R.drawable.bg_admin_input)
            val hPad = dp(activity, 14)
            val vPad = dp(activity, 12)
            setPadding(hPad, vPad, hPad, vPad)
            minHeight = dp(activity, 48)
            minLines = minLinesCount
            gravity = if (minLinesCount > 1) Gravity.TOP or Gravity.START else Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 10) }
        }

    fun greenButton(activity: AdminStudioActivity, label: String, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minHeight = dp(activity, 48)
            setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 10))
            setBackgroundResource(R.drawable.bg_admin_green_btn)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 8) }
            setOnClickListener { onClick() }
        }

    fun chipButton(
        activity: AdminStudioActivity,
        label: String,
        bgHex: String,
        textHex: String = "#FFFFFF",
        strokeHex: String? = null,
        onClick: () -> Unit
    ): TextView = TextView(activity).apply {
        text = label
        textSize = 12f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor(textHex))
        gravity = Gravity.CENTER
        minHeight = dp(activity, 48)
        setPadding(dp(activity, 14), dp(activity, 8), dp(activity, 14), dp(activity, 8))
        background = GradientDrawable().apply {
            cornerRadius = dp(activity, 10).toFloat()
            setColor(Color.parseColor(bgHex))
            if (strokeHex != null) setStroke(dp(activity, 1), Color.parseColor(strokeHex))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(activity, 8) }
        setOnClickListener { onClick() }
    }

    fun divider(activity: AdminStudioActivity): View = View(activity).apply {
        setBackgroundColor(Color.parseColor("#E5E7EB"))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            1
        ).apply {
            val v = dp(activity, 10)
            setMargins(0, v, 0, v)
        }
    }

    fun showInputDialog(
        activity: AdminStudioActivity,
        title: String,
        hint: String,
        initialValue: String,
        confirmLabel: String,
        onConfirm: (String) -> Unit
    ) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            val p = dp(activity, 20)
            setPadding(p, p, p, dp(activity, 8))
        }
        val input = lightInput(activity, hint, initialValue, minLinesCount = 2)
        box.addView(input)
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(confirmLabel) { _, _ ->
                onConfirm(input.text?.toString().orEmpty().trim())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}

internal object AdminPanelRenderers {

    fun renderMenuRows(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        onSelect: (AdminSection) -> Unit
    ) {
        container.removeAllViews()
        val sections = AdminSection.entries
        sections.forEachIndexed { idx, section ->
            val dynamicSub = when (section) {
                AdminSection.BLUETICK -> "${snapshot.users.count { it.isVerified }} verified users"
                AdminSection.ALL_USERS -> "${snapshot.users.size} registered accounts"
                AdminSection.ALL_COUNTRIES -> "${com.ozara.plus.utils.OzaraNumberManager.allCountries.size} countries • ${snapshot.countryModes.count { it.value != com.ozara.plus.firebase.CountryAccessMode.ALLOW }} restricted"
                AdminSection.SUSPEND_BAN -> "${snapshot.users.count { it.isBanned || it.isSuspended }} restricted accounts"
                AdminSection.CHANNELS -> "${snapshot.groups.count { it.chatType.equals("CHANNEL", ignoreCase = true) }} channels • Create & verify"
                AdminSection.GROUPS -> "${snapshot.groups.size} groups & channels"
                AdminSection.LINK_MONITOR -> "${snapshot.linkRules.size} rules • ${snapshot.linkEvents.size} hits"
                AdminSection.LIVE_TVS -> "${LiveTvCatalog.activeChannelsFlow.value.size} channels • ${snapshot.watchRooms.size} rooms"
                AdminSection.TV_LINKS -> "${LiveTvCatalog.allAvailableChannels().size} total streams"
                AdminSection.DELETE_EDIT -> "${snapshot.statuses.size} statuses • ${snapshot.messages.size} msgs"
                AdminSection.BROADCAST_PUSH -> "${snapshot.announcements.size} active broadcasts"
                AdminSection.APP_UPDATE -> snapshot.appUpdateConfig?.versionName?.takeIf { it.isNotBlank() }?.let { "Latest: v$it" } ?: "No update published"
                AdminSection.ADD_CONTENT -> "Publish official status or alert"
                AdminSection.SUPABASE_SERVERS -> if (com.ozara.plus.supabase.OzaraSupabaseClient.isConfigured()) "Connected host configured" else "Add Secrets to connect"
                AdminSection.AUDIT_MONITOR -> "${snapshot.auditLogs.size} admin action(s) logged"
            }

            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = AdminUiKit.dp(activity, 60)
                setPadding(AdminUiKit.dp(activity, 16), AdminUiKit.dp(activity, 12), AdminUiKit.dp(activity, 12), AdminUiKit.dp(activity, 12))
                val outValue = android.util.TypedValue()
                activity.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
                setOnClickListener { onSelect(section) }
            }

            val icon = ImageView(activity).apply {
                val sz = AdminUiKit.dp(activity, 20)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = AdminUiKit.dp(activity, 14) }
                setImageResource(section.iconRes)
                if (section != AdminSection.BLUETICK) {
                    setColorFilter(Color.parseColor("#6B7280"))
                }
            }

            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(activity).apply {
                text = section.title
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            textCol.addView(TextView(activity).apply {
                text = dynamicSub
                textSize = 12f
                setTextColor(Color.parseColor("#6B7280"))
                setPadding(0, AdminUiKit.dp(activity, 2), 0, 0)
            })

            val chevron = ImageView(activity).apply {
                val sz = AdminUiKit.dp(activity, 20)
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                setImageResource(R.drawable.ic_chevron_right_20)
                setColorFilter(Color.parseColor("#9CA3AF"))
            }

            row.addView(icon)
            row.addView(textCol)
            row.addView(chevron)
            container.addView(row)

            if (idx < sections.lastIndex) {
                container.addView(View(activity).apply {
                    setBackgroundColor(Color.parseColor("#F3F4F6"))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = AdminUiKit.dp(activity, 50)
                    }
                })
            }
        }
    }

    fun renderBlueTickPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "BlueTick Verification", "Grant or revoke verified blue checkmarks."))
        val search = AdminUiKit.lightInput(activity, "Search name, @username, or email...")
        val listHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        container.addView(search)
        container.addView(listHolder)

        fun rebuild(query: String) {
            listHolder.removeAllViews()
            val q = query.trim().lowercase()
            val filtered = snapshot.users.filter {
                q.isBlank() || it.displayName.lowercase().contains(q) || it.username.lowercase().contains(q) || it.email.lowercase().contains(q)
            }
            if (filtered.isEmpty()) {
                listHolder.addView(emptyCard(activity, "No matching users found."))
                return
            }
            filtered.forEach { u ->
                val card = AdminUiKit.whiteCard(activity, 14)
                val topRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val titleRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                titleRow.addView(TextView(activity).apply {
                    text = u.displayName
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#111827"))
                })
                if (u.isVerified) {
                    titleRow.addView(ImageView(activity).apply {
                        val sz = AdminUiKit.dp(activity, 16)
                        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = AdminUiKit.dp(activity, 5) }
                        setImageResource(R.drawable.ic_bluetick_verified_16)
                    })
                }
                info.addView(titleRow)
                info.addView(TextView(activity).apply {
                    text = "@${u.username} • ${u.ozaraNumberFormatted.ifBlank { u.email.ifBlank { u.countryCode } }}"
                    textSize = 12f
                    setTextColor(Color.parseColor("#6B7280"))
                })
                val actionBtn = AdminUiKit.chipButton(
                    activity,
                    label = if (u.isVerified) "Remove ✓" else "Give BlueTick",
                    bgHex = if (u.isVerified) "#FEE2E2" else "#25D366",
                    textHex = if (u.isVerified) "#B91C1C" else "#FFFFFF"
                ) {
                    scope.launch {
                        val ok = AdminCloudRepository.setUserBlueTick(activity, u.uid, !u.isVerified)
                        OzaraUiUtils.showToast(activity, if (ok) "BlueTick updated" else "Failed to update BlueTick")
                        if (ok) onRefresh()
                    }
                }
                topRow.addView(info)
                topRow.addView(actionBtn)
                card.addView(topRow)
                listHolder.addView(card)
            }
        }
        rebuild("")
        search.addTextChangedListener(afterWatcher { rebuild(it) })
    }

    fun renderAllUsersPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "All Users Directory", "Tap any user to view full profile & moderate."))
        val search = AdminUiKit.lightInput(activity, "Search users by name, username, number or country...")
        val listHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        container.addView(search)
        container.addView(listHolder)

        fun rebuild(query: String) {
            listHolder.removeAllViews()
            val q = query.trim().lowercase()
            val filtered = snapshot.users.filter {
                q.isBlank() || it.displayName.lowercase().contains(q) || it.username.lowercase().contains(q) ||
                    it.ozaraNumberFormatted.lowercase().contains(q) || it.email.lowercase().contains(q)
            }
            if (filtered.isEmpty()) {
                listHolder.addView(emptyCard(activity, "No users matched your search."))
                return
            }
            filtered.forEach { u ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.setOnClickListener { showUserProfileModal(activity, u, scope, onRefresh) }
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val col = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val statusLabel = when {
                    u.isBanned -> "BANNED"
                    u.isSuspended -> "SUSPENDED"
                    else -> "ACTIVE"
                }
                col.addView(TextView(activity).apply {
                    text = u.displayName + if (u.isVerified) " ✓" else ""
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(if (u.isBanned) "#DC2626" else "#111827"))
                })
                col.addView(TextView(activity).apply {
                    text = "@${u.username} • ${u.countryCode} • $statusLabel • v${u.installedAppVersion.ifBlank { "?" }}"
                    textSize = 12f
                    setTextColor(Color.parseColor("#6B7280"))
                })
                val chevron = ImageView(activity).apply {
                    val sz = AdminUiKit.dp(activity, 18)
                    layoutParams = LinearLayout.LayoutParams(sz, sz)
                    setImageResource(R.drawable.ic_chevron_right_20)
                    setColorFilter(Color.parseColor("#9CA3AF"))
                }
                row.addView(col)
                row.addView(chevron)
                card.addView(row)
                listHolder.addView(card)
            }
        }
        rebuild("")
        search.addTextChangedListener(afterWatcher { rebuild(it) })
    }

    private fun showUserProfileModal(
        activity: AdminStudioActivity,
        u: AdminCloudUser,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            val p = AdminUiKit.dp(activity, 20)
            setPadding(p, p, p, p)
        }
        box.addView(TextView(activity).apply {
            text = "${u.displayName}${if (u.isVerified) " ✓" else ""}"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
        })
        val details = """
            Username: @${u.username}
            Email: ${u.email.ifBlank { "—" }}
            OZARA+: ${u.ozaraNumberFormatted.ifBlank { "—" }}
            Country: ${u.countryCode}
            App Version: ${u.installedAppVersion.ifBlank { "Legacy" }}
            Status: ${if (u.isBanned) "BANNED" else if (u.isSuspended) "SUSPENDED" else "ACTIVE"}
        """.trimIndent()
        box.addView(TextView(activity).apply {
            text = details
            textSize = 13f
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, AdminUiKit.dp(activity, 8), 0, AdminUiKit.dp(activity, 14))
        })

        var dialog: AlertDialog? = null
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(AdminUiKit.chipButton(
            activity,
            label = if (u.isVerified) "Remove ✓" else "BlueTick ✓",
            bgHex = if (u.isVerified) "#F3F4F6" else "#25D366",
            textHex = if (u.isVerified) "#111827" else "#FFFFFF"
        ) {
            scope.launch {
                AdminCloudRepository.setUserBlueTick(activity, u.uid, !u.isVerified)
                dialog?.dismiss()
                onRefresh()
            }
        })
        row.addView(AdminUiKit.chipButton(
            activity,
            label = if (u.isSuspended) "Unsuspend" else "Suspend",
            bgHex = "#FEF3C7",
            textHex = "#92400E"
        ) {
            if (u.uid == myUid) {
                OzaraUiUtils.showToast(activity, "Cannot suspend your active admin account")
                return@chipButton
            }
            scope.launch {
                AdminCloudRepository.updateUserModeration(activity, u.uid, suspend = !u.isSuspended)
                dialog?.dismiss()
                onRefresh()
            }
        })
        row.addView(AdminUiKit.chipButton(
            activity,
            label = if (u.isBanned) "Unban" else "Ban",
            bgHex = "#FEE2E2",
            textHex = "#B91C1C"
        ) {
            if (u.uid == myUid) {
                OzaraUiUtils.showToast(activity, "Cannot ban your active admin account")
                return@chipButton
            }
            if (!u.isBanned) {
                AdminUiKit.showInputDialog(activity, "Ban ${u.displayName}", "Reason for ban", "Violation of OZARA+ rules", "Ban User") { reason ->
                    scope.launch {
                        AdminCloudRepository.updateUserModeration(activity, u.uid, ban = true, reason = reason)
                        dialog?.dismiss()
                        onRefresh()
                    }
                }
            } else {
                scope.launch {
                    AdminCloudRepository.updateUserModeration(activity, u.uid, ban = false)
                    dialog?.dismiss()
                    onRefresh()
                }
            }
        })
        box.addView(row)
        val extraRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, AdminUiKit.dp(activity, 10), 0, 0)
        }
        extraRow.addView(AdminUiKit.chipButton(activity, "Edit Name", "#F3F4F6", "#111827", "#D1D5DB") {
            AdminUiKit.showInputDialog(activity, "Rename User", "Display name (3–25 chars)", u.displayName, "Save") { newName ->
                if (newName.trim().length >= 3) {
                    scope.launch {
                        AdminCloudRepository.updateUserDisplayName(activity, u.uid, newName)
                        dialog?.dismiss()
                        onRefresh()
                    }
                }
            }
        })
        extraRow.addView(AdminUiKit.chipButton(activity, "Copy UID", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
            val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("OZARA UID", u.uid))
            OzaraUiUtils.showToast(activity, "Copied UID")
        })
        box.addView(extraRow)
        dialog = AlertDialog.Builder(activity)
            .setView(box)
            .setNegativeButton("Close", null)
            .create()
        dialog.show()
    }

    fun renderSuspendBanPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(
            activity,
            "Suspend & Ban",
            "Suspend stops posting while allowing viewing. Ban blocks app/group access."
        ))
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val search = AdminUiKit.lightInput(activity, "Filter users or groups...")
        val listHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        container.addView(search)
        container.addView(listHolder)

        fun rebuild(query: String) {
            listHolder.removeAllViews()
            val q = query.trim().lowercase()
            listHolder.addView(subLabel(activity, "USERS"))
            snapshot.users.filter {
                q.isBlank() || it.displayName.lowercase().contains(q) || it.username.lowercase().contains(q)
            }.forEach { u ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = "${u.displayName} (@${u.username})"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#111827"))
                })
                card.addView(TextView(activity).apply {
                    text = when {
                        u.isBanned -> "BANNED — blocked from app"
                        u.isSuspended -> "SUSPENDED — view only, cannot post"
                        else -> "ACTIVE"
                    }
                    textSize = 12f
                    setTextColor(Color.parseColor(if (u.isBanned) "#DC2626" else if (u.isSuspended) "#D97706" else "#059669"))
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 10))
                })
                val btns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                btns.addView(AdminUiKit.chipButton(
                    activity,
                    label = if (u.isSuspended) "Unsuspend" else "Suspend",
                    bgHex = if (u.isSuspended) "#D1FAE5" else "#FEF3C7",
                    textHex = if (u.isSuspended) "#065F46" else "#92400E"
                ) {
                    if (u.uid == myUid) {
                        OzaraUiUtils.showToast(activity, "Cannot suspend your own admin account")
                        return@chipButton
                    }
                    scope.launch {
                        AdminCloudRepository.updateUserModeration(activity, u.uid, suspend = !u.isSuspended)
                        onRefresh()
                    }
                })
                btns.addView(AdminUiKit.chipButton(
                    activity,
                    label = if (u.isBanned) "Unban" else "Ban User",
                    bgHex = if (u.isBanned) "#25D366" else "#FEE2E2",
                    textHex = if (u.isBanned) "#FFFFFF" else "#B91C1C"
                ) {
                    if (u.uid == myUid) {
                        OzaraUiUtils.showToast(activity, "Cannot ban your own admin account")
                        return@chipButton
                    }
                    scope.launch {
                        AdminCloudRepository.updateUserModeration(activity, u.uid, ban = !u.isBanned)
                        onRefresh()
                    }
                })
                card.addView(btns)
                listHolder.addView(card)
            }

            listHolder.addView(subLabel(activity, "GROUPS & CHANNELS"))
            snapshot.groups.filter { q.isBlank() || it.title.lowercase().contains(q) }.forEach { g ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = "${g.title} (${g.memberCount} members)"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#111827"))
                })
                card.addView(TextView(activity).apply {
                    text = when {
                        g.isBlocked -> "BANNED GROUP"
                        g.isSuspended -> "SUSPENDED GROUP (read-only)"
                        else -> "ACTIVE ${g.chatType}"
                    }
                    textSize = 12f
                    setTextColor(Color.parseColor(if (g.isBlocked) "#DC2626" else if (g.isSuspended) "#D97706" else "#059669"))
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 10))
                })
                val btns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                btns.addView(AdminUiKit.chipButton(
                    activity,
                    label = if (g.isSuspended) "Unsuspend" else "Suspend",
                    bgHex = if (g.isSuspended) "#D1FAE5" else "#FEF3C7",
                    textHex = if (g.isSuspended) "#065F46" else "#92400E"
                ) {
                    scope.launch {
                        AdminCloudRepository.updateGroupModeration(activity, g.chatId, suspend = !g.isSuspended)
                        onRefresh()
                    }
                })
                btns.addView(AdminUiKit.chipButton(
                    activity,
                    label = if (g.isBlocked) "Unban" else "Ban Group",
                    bgHex = if (g.isBlocked) "#25D366" else "#FEE2E2",
                    textHex = if (g.isBlocked) "#FFFFFF" else "#B91C1C"
                ) {
                    scope.launch {
                        AdminCloudRepository.updateGroupModeration(activity, g.chatId, ban = !g.isBlocked)
                        onRefresh()
                    }
                })
                card.addView(btns)
                listHolder.addView(card)
            }
        }
        rebuild("")
        search.addTextChangedListener(afterWatcher { rebuild(it) })
    }

    fun renderGroupsPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "Groups & Channels", "Edit names, suspend/ban posting, or delete."))
        if (snapshot.groups.isEmpty()) {
            container.addView(emptyCard(activity, "No cloud groups created yet."))
            return
        }
        snapshot.groups.forEach { g ->
            val card = AdminUiKit.whiteCard(activity, 14)
            card.addView(TextView(activity).apply {
                text = g.title
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            card.addView(TextView(activity).apply {
                text = "${g.chatType} • ${g.memberCount} members • ${if (g.isBlocked) "Banned" else if (g.isSuspended) "Suspended" else "Active"}"
                textSize = 12f
                setTextColor(Color.parseColor("#6B7280"))
                setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 10))
            })
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(AdminUiKit.chipButton(activity, "Rename", "#F3F4F6", "#111827", "#D1D5DB") {
                AdminUiKit.showInputDialog(activity, "Rename Group", "Group name", g.title, "Save") { newTitle ->
                    if (newTitle.isNotBlank()) {
                        scope.launch {
                            AdminCloudRepository.updateGroupModeration(activity, g.chatId, newTitle = newTitle)
                            onRefresh()
                        }
                    }
                }
            })
            row.addView(AdminUiKit.chipButton(
                activity,
                label = if (g.isSuspended) "Unsuspend" else "Suspend",
                bgHex = "#FEF3C7",
                textHex = "#92400E"
            ) {
                scope.launch {
                    AdminCloudRepository.updateGroupModeration(activity, g.chatId, suspend = !g.isSuspended)
                    onRefresh()
                }
            })
            row.addView(AdminUiKit.chipButton(activity, "Delete", "#FEE2E2", "#B91C1C") {
                scope.launch {
                    AdminCloudRepository.deleteGroup(activity, g.chatId)
                    onRefresh()
                }
            })
            card.addView(row)
            container.addView(card)
        }
    }

    fun renderLiveTvsPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "Monitor Live TVs", "Watch streams right now, check active rooms, or turn off."))
        container.addView(subLabel(activity, "ACTIVE WATCH-TOGETHER LIVE ROOMS (${snapshot.watchRooms.size})"))
        if (snapshot.watchRooms.isEmpty()) {
            container.addView(emptyCard(activity, "No user Watch-Together rooms live right now."))
        } else {
            snapshot.watchRooms.forEach { r ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = "${r.channelName} • Host: ${r.hostName}"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#111827"))
                })
                card.addView(TextView(activity).apply {
                    text = "${r.viewersCount} viewer(s) watching"
                    textSize = 12f
                    setTextColor(Color.parseColor("#25D366"))
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 10))
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                if (r.channelId.isNotBlank()) {
                    row.addView(AdminUiKit.chipButton(activity, "Watch Live", "#25D366", "#FFFFFF") {
                        activity.startActivity(Intent(activity, TvPlayerActivity::class.java).apply {
                            putExtra(TvPlayerActivity.EXTRA_CHANNEL_ID, r.channelId)
                        })
                    })
                }
                row.addView(AdminUiKit.chipButton(activity, "End Room", "#FEE2E2", "#B91C1C") {
                    scope.launch {
                        AdminCloudRepository.endWatchRoom(activity, r.id)
                        onRefresh()
                    }
                })
                card.addView(row)
                container.addView(card)
            }
        }

        val liveChannels = LiveTvCatalog.activeChannelsFlow.value
        container.addView(subLabel(activity, "BROADCASTING TV CHANNELS (${liveChannels.size})"))
        liveChannels.take(40).forEach { ch ->
            val card = AdminUiKit.whiteCard(activity, 14)
            val isOff = LiveTvHealthStore.isOffline(ch.id)
            card.addView(TextView(activity).apply {
                text = "${ch.name} • ${ch.country}${if (isOff) " (Offline)" else ""}"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            card.addView(TextView(activity).apply {
                text = ch.streamUri
                textSize = 11f
                maxLines = 1
                setTextColor(Color.parseColor("#6B7280"))
                setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 8))
            })
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(AdminUiKit.chipButton(activity, "Watch", "#25D366", "#FFFFFF") {
                activity.startActivity(Intent(activity, TvPlayerActivity::class.java).apply {
                    putExtra(TvPlayerActivity.EXTRA_CHANNEL_ID, ch.id)
                })
            })
            row.addView(AdminUiKit.chipButton(activity, "Turn OFF", "#FEE2E2", "#B91C1C") {
                LiveTvCatalog.setChannelEnabled(ch.id, false)
                LiveTvCatalog.persistLocal(activity)
                scope.launch { AdminCloudRepository.publishTvCatalogToCloud(activity) }
                onRefresh()
            })
            card.addView(row)
            container.addView(card)
        }
    }

    internal fun subLabel(activity: AdminStudioActivity, textValue: String): TextView = TextView(activity).apply {
        text = textValue
        textSize = 11f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#6B7280"))
        setPadding(0, AdminUiKit.dp(activity, 8), 0, AdminUiKit.dp(activity, 6))
    }

    internal fun emptyCard(activity: AdminStudioActivity, message: String): LinearLayout =
        AdminUiKit.whiteCard(activity, 14).apply {
            addView(TextView(activity).apply {
                text = message
                textSize = 13f
                setTextColor(Color.parseColor("#6B7280"))
            })
        }

    internal fun afterWatcher(onChange: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            onChange(s?.toString().orEmpty())
        }
    }
}
