package com.ozara.plus.activities

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.LifecycleCoroutineScope
import com.example.BuildConfig
import com.example.data.LiveTvCatalog
import com.example.data.TvCategory
import com.example.data.TvChannel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.ozara.plus.firebase.CountryAccessMode
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.tv.LiveTvHealthStore
import com.ozara.plus.utils.OzaraAppUpdateManager
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

internal object AdminContentPanels {

    fun renderTvLinksPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(
            activity,
            "TV Links (m3u8)",
            "Add TV channels with logo & referer, test streams in 5s, toggle ON/OFF, or publish to Cloud."
        ))

        val formCard = AdminUiKit.whiteCard(activity, 14)
        formCard.addView(AdminUiKit.greenButton(activity, "+ Add TV Channel (m3u8)") {
            showTvChannelDialog(activity, existing = null, scope = scope, onSaved = onRefresh)
        })
        val rowActions = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        rowActions.addView(AdminUiKit.chipButton(activity, "Publish to Cloud", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
            scope.launch {
                val ok = AdminCloudRepository.publishTvCatalogToCloud(activity)
                OzaraUiUtils.showToast(activity, if (ok) "TV Catalog synced to Firebase" else "Cloud sync failed")
            }
        })
        rowActions.addView(AdminUiKit.chipButton(activity, "Reset Defaults", "#FEE2E2", "#B91C1C") {
            LiveTvCatalog.resetToDefaults(activity)
            scope.launch { AdminCloudRepository.publishTvCatalogToCloud(activity) }
            onRefresh()
        })
        formCard.addView(rowActions)
        container.addView(formCard)

        val search = AdminUiKit.lightInput(activity, "Search TV channels by name, country or m3u8...")
        val listHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        container.addView(search)
        container.addView(listHolder)

        fun rebuild(query: String) {
            listHolder.removeAllViews()
            val q = query.trim().lowercase()
            val all = LiveTvCatalog.allAvailableChannels().filter {
                q.isBlank() || it.name.lowercase().contains(q) || it.country.lowercase().contains(q) || it.streamUri.lowercase().contains(q)
            }
            all.forEach { ch ->
                val enabled = LiveTvCatalog.isChannelEnabled(ch.id)
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = "${ch.name} • ${ch.country} (${ch.category.label})"
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(if (enabled) "#111827" else "#9CA3AF"))
                })
                card.addView(TextView(activity).apply {
                    text = ch.streamUri
                    textSize = 11f
                    maxLines = 1
                    setTextColor(Color.parseColor("#6B7280"))
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 4))
                })
                val statusView = TextView(activity).apply {
                    text = if (enabled) "Status: ON" else "Status: OFF"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor(if (enabled) "#059669" else "#DC2626"))
                    setPadding(0, 0, 0, AdminUiKit.dp(activity, 10))
                }
                card.addView(statusView)

                val btns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                btns.addView(AdminUiKit.chipButton(activity, "Test TV Link", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
                    statusView.text = "Testing 5s..."
                    statusView.setTextColor(Color.parseColor("#6B7280"))
                    scope.launch {
                        val res = LiveTvHealthStore.testTvLink(ch.streamUri, ch.referer)
                        if (res.isWorking) LiveTvHealthStore.markWorking(ch.id) else LiveTvHealthStore.markOffline(ch.id)
                        statusView.text = res.message
                        statusView.setTextColor(Color.parseColor(if (res.isWorking) "#059669" else "#DC2626"))
                    }
                })
                btns.addView(AdminUiKit.chipButton(activity, "Edit", "#F3F4F6", "#111827", "#D1D5DB") {
                    showTvChannelDialog(activity, existing = ch, scope = scope, onSaved = onRefresh)
                })
                btns.addView(AdminUiKit.chipButton(
                    activity,
                    label = if (enabled) "Turn OFF" else "Turn ON",
                    bgHex = if (enabled) "#FEF3C7" else "#D1FAE5",
                    textHex = if (enabled) "#92400E" else "#065F46"
                ) {
                    LiveTvCatalog.setChannelEnabled(ch.id, !enabled)
                    LiveTvCatalog.persistLocal(activity)
                    scope.launch { AdminCloudRepository.publishTvCatalogToCloud(activity) }
                    onRefresh()
                })
                btns.addView(AdminUiKit.chipButton(activity, "Delete", "#FEE2E2", "#B91C1C") {
                    LiveTvCatalog.removeChannel(ch.id)
                    LiveTvCatalog.persistLocal(activity)
                    scope.launch { AdminCloudRepository.publishTvCatalogToCloud(activity) }
                    onRefresh()
                })
                card.addView(btns)
                listHolder.addView(card)
            }
        }
        rebuild("")
        search.addTextChangedListener(AdminPanelRenderers.afterWatcher { rebuild(it) })
    }

    private fun showTvChannelDialog(
        activity: AdminStudioActivity,
        existing: TvChannel?,
        scope: LifecycleCoroutineScope,
        onSaved: () -> Unit
    ) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            val p = AdminUiKit.dp(activity, 18)
            setPadding(p, p, p, AdminUiKit.dp(activity, 8))
        }
        val etName = AdminUiKit.lightInput(activity, "TV Name (e.g. NTV Uganda)", existing?.name.orEmpty())
        val etLogo = AdminUiKit.lightInput(activity, "TV Logo URL (optional https://...)", existing?.logoUrl.orEmpty())
        val etUrl = AdminUiKit.lightInput(activity, "m3u8 / Stream / Embed URL", existing?.streamUri.orEmpty())
        val etCountry = AdminUiKit.lightInput(activity, "Country (e.g. Uganda)", existing?.country.orEmpty().ifBlank { "Uganda" })
        val etReferer = AdminUiKit.lightInput(activity, "Referer Header (optional)", existing?.referer.orEmpty())
        val etPayment = AdminUiKit.lightInput(activity, "OBPay Payment Link (e.g. https://obpay.online/pay/ozara-tv)", existing?.paymentLink.orEmpty().ifBlank { "https://obpay.online/pay/ozara-tv" })
        val cats = TvCategory.entries.filter { it != TvCategory.ALL }
        val spinner = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, cats.map { it.label })
            val idx = existing?.let { cats.indexOf(it.category) }?.takeIf { it >= 0 } ?: 0
            setSelection(idx)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AdminUiKit.dp(activity, 10) }
        }
        val testStatus = TextView(activity).apply {
            text = ""
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        }
        val btnTest = AdminUiKit.chipButton(activity, "Test TV Link", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
            testStatus.text = "Testing stream..."
            scope.launch {
                val res = LiveTvHealthStore.testTvLink(etUrl.text?.toString().orEmpty(), etReferer.text?.toString().orEmpty())
                testStatus.text = res.message
                testStatus.setTextColor(Color.parseColor(if (res.isWorking) "#059669" else "#DC2626"))
            }
        }
        box.addView(etName)
        box.addView(etLogo)
        box.addView(etUrl)
        box.addView(etCountry)
        box.addView(etReferer)
        box.addView(etPayment)
        box.addView(spinner)
        box.addView(btnTest)
        box.addView(testStatus)

        AlertDialog.Builder(activity)
            .setTitle(if (existing == null) "Add TV Channel" else "Edit ${existing.name}")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = etName.text?.toString().orEmpty().trim()
                val rawUrl = etUrl.text?.toString().orEmpty().trim()
                if (name.isBlank() || (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://"))) {
                    OzaraUiUtils.showToast(activity, "Enter valid TV name and HTTP/HTTPS m3u8 link")
                    return@setPositiveButton
                }
                val isEmbed = rawUrl.contains("embed", ignoreCase = true) || rawUrl.contains("youtube.com", ignoreCase = true)
                val channel = TvChannel(
                    id = existing?.id ?: "tv_${UUID.randomUUID().toString().take(8)}",
                    name = name,
                    url = if (isEmbed) null else rawUrl,
                    embedUrl = if (isEmbed) rawUrl else null,
                    category = cats.getOrElse(spinner.selectedItemPosition) { TvCategory.UGANDA },
                    country = etCountry.text?.toString().orEmpty().trim().ifBlank { "Global" },
                    description = existing?.description.orEmpty().ifBlank { "Managed via Admin Studio" },
                    logoUrl = etLogo.text?.toString().orEmpty().trim(),
                    referer = etReferer.text?.toString().orEmpty().trim(),
                    paymentLink = etPayment.text?.toString().orEmpty().trim()
                )
                if (existing == null) LiveTvCatalog.addCustomChannel(channel) else LiveTvCatalog.updateChannel(channel)
                LiveTvCatalog.persistLocal(activity)
                scope.launch { AdminCloudRepository.publishTvCatalogToCloud(activity) }
                OzaraUiUtils.showToast(activity, "Saved & synced $name")
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun renderDeleteEditPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "Delete & Edit Content", "Moderate statuses, chat messages, groups, and announcements."))

        container.addView(AdminPanelRenderers.subLabel(activity, "STATUSES (${snapshot.statuses.size})"))
        if (snapshot.statuses.isEmpty()) {
            container.addView(AdminPanelRenderers.emptyCard(activity, "No active statuses found."))
        } else {
            snapshot.statuses.forEach { st ->
                val card = AdminUiKit.whiteCard(activity, 14)
                card.addView(TextView(activity).apply {
                    text = "${st.username} • ${st.mediaType}"
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#111827"))
                })
                card.addView(TextView(activity).apply {
                    text = st.caption.ifBlank { "(No caption)" }
                    textSize = 13f
                    setTextColor(Color.parseColor("#4B5563"))
                    setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 8))
                })
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(AdminUiKit.chipButton(activity, "Edit Caption", "#F3F4F6", "#111827", "#D1D5DB") {
                    AdminUiKit.showInputDialog(activity, "Edit Status Caption", "New caption", st.caption, "Save") { newCap ->
                        scope.launch {
                            AdminCloudRepository.editStatusCaption(activity, st.id, newCap)
                            onRefresh()
                        }
                    }
                })
                row.addView(AdminUiKit.chipButton(activity, "Delete", "#FEE2E2", "#B91C1C") {
                    scope.launch {
                        AdminCloudRepository.deleteStatus(activity, st.id)
                        onRefresh()
                    }
                })
                card.addView(row)
                container.addView(card)
            }
        }

        container.addView(AdminPanelRenderers.subLabel(activity, "RECENT MESSAGES (${snapshot.messages.size})"))
        snapshot.messages.take(25).forEach { m ->
            val card = AdminUiKit.whiteCard(activity, 14)
            card.addView(TextView(activity).apply {
                text = "${m.senderName} in ${m.chatTitle}"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#111827"))
            })
            card.addView(TextView(activity).apply {
                text = m.text
                textSize = 13f
                maxLines = 2
                setTextColor(Color.parseColor("#4B5563"))
                setPadding(0, AdminUiKit.dp(activity, 2), 0, AdminUiKit.dp(activity, 8))
            })
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(AdminUiKit.chipButton(activity, "Edit", "#F3F4F6", "#111827", "#D1D5DB") {
                AdminUiKit.showInputDialog(activity, "Edit Message", "Message text", m.text, "Save") { newTxt ->
                    if (newTxt.isNotBlank()) {
                        scope.launch {
                            AdminCloudRepository.editMessageText(activity, m.chatId, m.msgId, newTxt)
                            onRefresh()
                        }
                    }
                }
            })
            row.addView(AdminUiKit.chipButton(activity, "Delete", "#FEE2E2", "#B91C1C") {
                scope.launch {
                    AdminCloudRepository.deleteMessage(activity, m.chatId, m.msgId)
                    onRefresh()
                }
            })
            card.addView(row)
            container.addView(card)
        }
    }

    fun renderAllCountriesPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        val allCountries = OzaraNumberManager.allCountries
        val usersByIso = snapshot.users.groupBy { it.countryCode.trim().uppercase(Locale.ROOT) }
        val modes = snapshot.countryModes
        val messages = OzaraCountryControl.allCountryMessages.value

        container.addView(AdminUiKit.sectionHeader(
            activity,
            "All Countries & Access (${allCountries.size})",
            "Inspect registered users per country, allow/restrict access, set custom notices, or broadcast."
        ))

        val blockedCount = modes.count { it.value == CountryAccessMode.BLOCK }
        val readOnlyCount = modes.count { it.value == CountryAccessMode.READ_ONLY }
        val allowedCount = (allCountries.size - blockedCount - readOnlyCount).coerceAtLeast(0)
        val activeCountryCount = usersByIso.keys.count { it.isNotBlank() && (usersByIso[it]?.isNotEmpty() == true) }

        val summaryCard = AdminUiKit.whiteCard(activity, 14)
        summaryCard.addView(TextView(activity).apply {
            text = "Total: ${allCountries.size} • Allowed: $allowedCount • Read-Only: $readOnlyCount • Blocked: $blockedCount\n" +
                "Active Countries with Users: $activeCountryCount (${snapshot.users.size} total accounts)"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 10))
        })
        if (blockedCount + readOnlyCount > 0) {
            summaryCard.addView(AdminUiKit.greenButton(activity, "Allow All Countries (Reset Restrictions)") {
                AlertDialog.Builder(activity)
                    .setTitle("Reset All Country Restrictions?")
                    .setMessage("This will set all ${allCountries.size} countries back to ALLOW and clear restriction notices.")
                    .setPositiveButton("Allow All") { _, _ ->
                        scope.launch {
                            val res = OzaraCountryControl.allowAllCountries(activity)
                            OzaraUiUtils.showToast(activity, if (res.isSuccess) "All countries set to ALLOW" else "Failed to reset")
                            if (res.isSuccess) onRefresh()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }
        container.addView(summaryCard)

        var selectedFilter = "ALL"
        var currentQuery = ""
        var showAllUnfiltered = false

        val filterScroll = android.widget.HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = AdminUiKit.dp(activity, 10) }
        }
        val filterRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        filterScroll.addView(filterRow)
        container.addView(filterScroll)

        val search = AdminUiKit.lightInput(activity, "Search country name, ISO (UG), or dial (+256)...")
        container.addView(search)

        val listHolder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        container.addView(listHolder)

        lateinit var rebuildList: () -> Unit

        fun rebuildFilterChips() {
            filterRow.removeAllViews()
            val filters = listOf(
                "ALL" to "All (${allCountries.size})",
                "HAS_USERS" to "Has Users ($activeCountryCount)",
                "ALLOWED" to "Allowed ($allowedCount)",
                "READ_ONLY" to "Read-Only ($readOnlyCount)",
                "BLOCKED" to "Blocked ($blockedCount)"
            )
            filters.forEach { (key, label) ->
                val isSelected = selectedFilter == key
                filterRow.addView(AdminUiKit.chipButton(
                    activity,
                    label = label,
                    bgHex = if (isSelected) "#111827" else "#F3F4F6",
                    textHex = if (isSelected) "#FFFFFF" else "#374151",
                    strokeHex = if (isSelected) null else "#D1D5DB"
                ) {
                    selectedFilter = key
                    showAllUnfiltered = false
                    rebuildFilterChips()
                    rebuildList()
                })
            }
        }

        rebuildList = {
            listHolder.removeAllViews()
            val q = currentQuery.trim().lowercase(Locale.ROOT)
            val filtered = allCountries.filter { c ->
                val iso = c.countryCode.uppercase(Locale.ROOT)
                val mode = modes[iso] ?: CountryAccessMode.ALLOW
                val userCount = usersByIso[iso]?.size ?: 0
                val filterMatch = when (selectedFilter) {
                    "HAS_USERS" -> userCount > 0
                    "ALLOWED" -> mode == CountryAccessMode.ALLOW
                    "READ_ONLY" -> mode == CountryAccessMode.READ_ONLY
                    "BLOCKED" -> mode == CountryAccessMode.BLOCK
                    else -> true
                }
                val searchMatch = q.isBlank() ||
                    c.countryName.lowercase(Locale.ROOT).contains(q) ||
                    c.countryCode.lowercase(Locale.ROOT).contains(q) ||
                    c.dialCode.lowercase(Locale.ROOT).contains(q)
                filterMatch && searchMatch
            }

            if (filtered.isEmpty()) {
                listHolder.addView(AdminPanelRenderers.emptyCard(activity, "No countries matched this filter."))
            } else {
                val limit = if (q.isNotBlank() || showAllUnfiltered || selectedFilter != "ALL") filtered.size else 60
                val visible = filtered.take(limit)
                visible.forEach { c ->
                    val iso = c.countryCode.uppercase(Locale.ROOT)
                    val mode = modes[iso] ?: CountryAccessMode.ALLOW
                    val userCount = usersByIso[iso]?.size ?: 0
                    val customMsg = messages[iso].orEmpty()

                    val card = AdminUiKit.whiteCard(activity, 14)
                    val topRow = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val infoCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    infoCol.addView(TextView(activity).apply {
                        text = "${c.flagEmoji} ${c.countryName} ($iso)"
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor("#111827"))
                    })
                    infoCol.addView(TextView(activity).apply {
                        text = "${c.dialCode} • $userCount user(s)"
                        textSize = 12f
                        setTextColor(Color.parseColor("#6B7280"))
                        setPadding(0, AdminUiKit.dp(activity, 2), 0, 0)
                    })
                    val statusBadge = TextView(activity).apply {
                        text = when (mode) {
                            CountryAccessMode.ALLOW -> "ALLOW"
                            CountryAccessMode.READ_ONLY -> "READ-ONLY"
                            CountryAccessMode.BLOCK -> "BLOCKED"
                        }
                        textSize = 11f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor(when (mode) {
                            CountryAccessMode.ALLOW -> "#065F46"
                            CountryAccessMode.READ_ONLY -> "#92400E"
                            CountryAccessMode.BLOCK -> "#B91C1C"
                        }))
                        setPadding(AdminUiKit.dp(activity, 10), AdminUiKit.dp(activity, 4), AdminUiKit.dp(activity, 10), AdminUiKit.dp(activity, 4))
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = AdminUiKit.dp(activity, 8).toFloat()
                            setColor(Color.parseColor(when (mode) {
                                CountryAccessMode.ALLOW -> "#D1FAE5"
                                CountryAccessMode.READ_ONLY -> "#FEF3C7"
                                CountryAccessMode.BLOCK -> "#FEE2E2"
                            }))
                        }
                    }
                    topRow.addView(infoCol)
                    topRow.addView(statusBadge)
                    card.addView(topRow)

                    if (customMsg.isNotBlank()) {
                        card.addView(TextView(activity).apply {
                            text = "Notice: $customMsg"
                            textSize = 12f
                            setTextColor(Color.parseColor("#92400E"))
                            setPadding(0, AdminUiKit.dp(activity, 6), 0, 0)
                        })
                    }

                    val actionsScroll = android.widget.HorizontalScrollView(activity).apply {
                        isHorizontalScrollBarEnabled = false
                        setPadding(0, AdminUiKit.dp(activity, 10), 0, 0)
                    }
                    val actionsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    actionsRow.addView(AdminUiKit.chipButton(
                        activity, "Allow",
                        bgHex = if (mode == CountryAccessMode.ALLOW) "#25D366" else "#D1FAE5",
                        textHex = if (mode == CountryAccessMode.ALLOW) "#FFFFFF" else "#065F46"
                    ) {
                        scope.launch {
                            OzaraCountryControl.setCountryMode(activity, iso, CountryAccessMode.ALLOW)
                            OzaraUiUtils.showToast(activity, "$iso set to ALLOW")
                            onRefresh()
                        }
                    })
                    actionsRow.addView(AdminUiKit.chipButton(
                        activity, "Read-Only",
                        bgHex = if (mode == CountryAccessMode.READ_ONLY) "#D97706" else "#FEF3C7",
                        textHex = if (mode == CountryAccessMode.READ_ONLY) "#FFFFFF" else "#92400E"
                    ) {
                        scope.launch {
                            OzaraCountryControl.setCountryMode(activity, iso, CountryAccessMode.READ_ONLY, customMsg)
                            OzaraUiUtils.showToast(activity, "$iso set to READ-ONLY")
                            onRefresh()
                        }
                    })
                    actionsRow.addView(AdminUiKit.chipButton(
                        activity, "Block",
                        bgHex = if (mode == CountryAccessMode.BLOCK) "#DC2626" else "#FEE2E2",
                        textHex = if (mode == CountryAccessMode.BLOCK) "#FFFFFF" else "#B91C1C"
                    ) {
                        scope.launch {
                            OzaraCountryControl.setCountryMode(activity, iso, CountryAccessMode.BLOCK, customMsg)
                            OzaraUiUtils.showToast(activity, "$iso BLOCKED")
                            onRefresh()
                        }
                    })
                    actionsRow.addView(AdminUiKit.chipButton(activity, "Set Notice", "#F3F4F6", "#111827", "#D1D5DB") {
                        val targetMode = if (mode == CountryAccessMode.ALLOW) CountryAccessMode.READ_ONLY else mode
                        AdminUiKit.showInputDialog(
                            activity,
                            "Notice for ${c.countryName} (${targetMode.name})",
                            "Restriction notice shown to users in $iso...",
                            customMsg,
                            "Save Notice"
                        ) { noteText ->
                            scope.launch {
                                OzaraCountryControl.setCountryMode(activity, iso, targetMode, noteText)
                                OzaraUiUtils.showToast(activity, "Saved notice for $iso (${targetMode.name})")
                                onRefresh()
                            }
                        }
                    })
                    actionsRow.addView(AdminUiKit.chipButton(activity, "Broadcast", "#EFF6FF", "#1D4ED8", "#BFDBFE") {
                        AdminUiKit.showInputDialog(
                            activity,
                            "Broadcast to ${c.countryName} ($iso)",
                            "Push message to users in $iso...",
                            "",
                            "Send Push"
                        ) { body ->
                            if (body.isNotBlank()) {
                                scope.launch {
                                    val ok = publishAnnouncement(activity, iso, body)
                                    OzaraUiUtils.showToast(activity, if (ok) "Push sent to $iso" else "Broadcast failed")
                                    if (ok) onRefresh()
                                }
                            }
                        }
                    })
                    actionsScroll.addView(actionsRow)
                    card.addView(actionsScroll)
                    listHolder.addView(card)
                }

                if (visible.size < filtered.size) {
                    listHolder.addView(AdminUiKit.greenButton(activity, "Show All ${filtered.size} Countries") {
                        showAllUnfiltered = true
                        rebuildList()
                    })
                }
            }
        }

        rebuildFilterChips()
        rebuildList()
        search.addTextChangedListener(AdminPanelRenderers.afterWatcher { q ->
            currentQuery = q
            rebuildList()
        })
    }

    fun renderBroadcastAndCountryPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "Broadcast Push & Country Cut-Off", "Send push announcements to all users or restrict countries."))

        val broadcastCard = AdminUiKit.whiteCard(activity, 14)
        broadcastCard.addView(TextView(activity).apply {
            text = "Push Notification Broadcast"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val etTarget = AdminUiKit.lightInput(activity, "Target (ALL or Country ISO e.g. UG)", "ALL")
        val etMsg = AdminUiKit.lightInput(activity, "Message to push to users...", minLinesCount = 3)
        broadcastCard.addView(etTarget)
        broadcastCard.addView(etMsg)
        broadcastCard.addView(AdminUiKit.greenButton(activity, "Send Push Notification to Users") {
            val body = etMsg.text?.toString().orEmpty().trim()
            val target = etTarget.text?.toString().orEmpty().trim().uppercase(Locale.ROOT).ifBlank { "ALL" }
            if (body.isBlank()) {
                OzaraUiUtils.showToast(activity, "Enter message first")
                return@greenButton
            }
            scope.launch {
                val ok = publishAnnouncement(activity, target, body)
                if (ok) {
                    OzaraNotificationManager.showMessageNotification(
                        context = activity,
                        chatId = "announcements",
                        senderName = "OZARA+ Official ($target)",
                        messageText = body,
                        unreadCount = 1,
                        isGroup = true,
                        groupTitle = "OZARA+ Official",
                        forceShowEvenIfForeground = true
                    )
                    OzaraUiUtils.showToast(activity, "Push broadcast sent to $target")
                    onRefresh()
                } else {
                    OzaraUiUtils.showToast(activity, "Failed to publish broadcast")
                }
            }
        })
        container.addView(broadcastCard)

        val countryCard = AdminUiKit.whiteCard(activity, 14)
        countryCard.addView(TextView(activity).apply {
            text = "Country Cut-Off Control"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val etIso = AdminUiKit.lightInput(activity, "Country ISO (e.g. UG, KE, TZ)", "UG")
        val etReason = AdminUiKit.lightInput(activity, "Notice message for cut-off country (optional)")
        countryCard.addView(etIso)
        countryCard.addView(etReason)
        val cRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            Triple("Allow", CountryAccessMode.ALLOW, "#25D366"),
            Triple("Read-Only", CountryAccessMode.READ_ONLY, "#D97706"),
            Triple("Block", CountryAccessMode.BLOCK, "#DC2626")
        ).forEach { (label, mode, hex) ->
            cRow.addView(AdminUiKit.chipButton(activity, label, hex, "#FFFFFF") {
                val iso = etIso.text?.toString().orEmpty().trim().uppercase(Locale.ROOT)
                if (iso.length !in 2..4) {
                    OzaraUiUtils.showToast(activity, "Enter valid ISO code")
                    return@chipButton
                }
                scope.launch {
                    OzaraCountryControl.setCountryMode(activity, iso, mode, etReason.text?.toString().orEmpty().trim())
                    OzaraUiUtils.showToast(activity, "$iso set to ${mode.name}")
                    onRefresh()
                }
            })
        }
        countryCard.addView(cRow)
        if (snapshot.countryModes.isNotEmpty()) {
            countryCard.addView(AdminUiKit.divider(activity))
            snapshot.countryModes.forEach { (iso, mode) ->
                countryCard.addView(TextView(activity).apply {
                    text = "$iso → ${mode.name}"
                    textSize = 12f
                    setTextColor(Color.parseColor("#374151"))
                })
            }
        }
        container.addView(countryCard)
    }

    fun renderAppUpdatePanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        snapshot: AdminDashboardSnapshot,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(
            activity,
            "App Update (Google Drive)",
            "Push new APK versions via Google Drive link and track how many users updated."
        ))

        val cur = snapshot.appUpdateConfig
        val form = AdminUiKit.whiteCard(activity, 14)
        val etVer = AdminUiKit.lightInput(activity, "Version Number (e.g. 4.1)", cur?.versionName.orEmpty().ifBlank { BuildConfig.VERSION_NAME })
        val etNotes = AdminUiKit.lightInput(activity, "What's New", cur?.whatsNew.orEmpty(), minLinesCount = 3)
        val etUrl = AdminUiKit.lightInput(activity, "Google Drive APK Link (https://drive.google.com/...)", cur?.gdriveUrl.orEmpty())
        val forceRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = AdminUiKit.dp(activity, 48)
            setPadding(0, AdminUiKit.dp(activity, 4), 0, AdminUiKit.dp(activity, 10))
        }
        forceRow.addView(TextView(activity).apply {
            text = "Force Update (hide Later button)"
            textSize = 14f
            setTextColor(Color.parseColor("#111827"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val swForce = SwitchCompat(activity).apply { isChecked = cur?.forceUpdate == true }
        forceRow.addView(swForce)

        form.addView(etVer)
        form.addView(etNotes)
        form.addView(etUrl)
        form.addView(forceRow)
        form.addView(AdminUiKit.greenButton(activity, "Publish Update") {
            val ver = etVer.text?.toString().orEmpty().trim()
            val url = etUrl.text?.toString().orEmpty().trim()
            if (ver.isBlank() || !OzaraAppUpdateManager.isValidUpdateUrl(url)) {
                OzaraUiUtils.showToast(activity, "Enter valid Version Number and HTTP/HTTPS Google Drive URL")
                return@greenButton
            }
            scope.launch {
                val ok = AdminCloudRepository.publishAppUpdate(activity, ver, etNotes.text?.toString().orEmpty(), url, swForce.isChecked)
                OzaraUiUtils.showToast(activity, if (ok) "App update v$ver published!" else "Failed to publish update")
                if (ok) onRefresh()
            }
        })
        if (cur != null) {
            form.addView(AdminUiKit.chipButton(activity, "Delete Active Update", "#FEE2E2", "#B91C1C") {
                scope.launch {
                    AdminCloudRepository.deleteAppUpdate(activity)
                    OzaraUiUtils.showToast(activity, "Active app update removed")
                    onRefresh()
                }
            })
        }
        container.addView(form)

        // Version Adoption Card
        val adoption = AdminUiKit.whiteCard(activity, 14)
        val latest = cur?.versionName?.ifBlank { BuildConfig.VERSION_NAME } ?: BuildConfig.VERSION_NAME
        val totalUsers = snapshot.users.size
        val onLatest = snapshot.users.count { it.installedAppVersion == latest }
        val onOlder = snapshot.users.count { it.installedAppVersion.isNotBlank() && it.installedAppVersion != latest }
        val unknown = totalUsers - onLatest - onOlder
        adoption.addView(TextView(activity).apply {
            text = "User Version Tracking"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 6))
        })
        adoption.addView(TextView(activity).apply {
            text = "Target Version: v$latest (App running v${BuildConfig.VERSION_NAME})\n" +
                "• On Latest: $onLatest users\n" +
                "• On Older Versions: $onOlder users\n" +
                "• Unreported / Legacy: $unknown users"
            textSize = 13f
            setTextColor(Color.parseColor("#374151"))
        })
        container.addView(adoption)
    }

    fun renderAddContentPanel(
        activity: AdminStudioActivity,
        container: LinearLayout,
        scope: LifecycleCoroutineScope,
        onRefresh: () -> Unit
    ) {
        container.addView(AdminUiKit.sectionHeader(activity, "Add Content", "Publish an official OZARA+ Status update or official Announcement."))

        val statusCard = AdminUiKit.whiteCard(activity, 14)
        statusCard.addView(TextView(activity).apply {
            text = "Post Official Admin Status"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val etStatusText = AdminUiKit.lightInput(activity, "Status text to display on everyone's Updates tab...", minLinesCount = 3)
        statusCard.addView(etStatusText)
        statusCard.addView(AdminUiKit.greenButton(activity, "Publish Official Status") {
            val txt = etStatusText.text?.toString().orEmpty().trim()
            if (txt.isBlank()) {
                OzaraUiUtils.showToast(activity, "Write status text first")
                return@greenButton
            }
            scope.launch {
                val ok = AdminCloudRepository.postOfficialAdminStatus(activity, txt, "#075E54")
                OzaraUiUtils.showToast(activity, if (ok) "Official status live for 24h" else "Failed to post status")
                if (ok) {
                    etStatusText.setText("")
                    onRefresh()
                }
            }
        })
        container.addView(statusCard)

        val annCard = AdminUiKit.whiteCard(activity, 14)
        annCard.addView(TextView(activity).apply {
            text = "Add Featured Announcement Banner"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, AdminUiKit.dp(activity, 8))
        })
        val etAnn = AdminUiKit.lightInput(activity, "Announcement headline & message...", minLinesCount = 2)
        annCard.addView(etAnn)
        annCard.addView(AdminUiKit.greenButton(activity, "Publish Announcement") {
            val txt = etAnn.text?.toString().orEmpty().trim()
            if (txt.isBlank()) return@greenButton
            scope.launch {
                val ok = publishAnnouncement(activity, "ALL", txt)
                OzaraUiUtils.showToast(activity, if (ok) "Announcement published" else "Failed")
                if (ok) {
                    etAnn.setText("")
                    onRefresh()
                }
            }
        })
        container.addView(annCard)
    }

    private suspend fun publishAnnouncement(activity: AdminStudioActivity, target: String, body: String): Boolean =
        withContext(Dispatchers.IO) {
            val uid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
            if (uid.isBlank()) return@withContext false
            val annId = "ann_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
            val topic = if (target == "ALL") "announcements" else "country_$target"
            runCatching {
                OzaraFirebase.firestore(activity)
                    .collection("announcements").document(annId)
                    .set(
                        mapOf(
                            "title" to "OZARA+ Official",
                            "body" to body,
                            "targetCountry" to target,
                            "fcmTopic" to topic,
                            "priority" to "INFO",
                            "authorId" to uid,
                            "active" to true,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                true
            }.getOrDefault(false)
        }
}
