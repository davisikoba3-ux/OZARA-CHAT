package com.ozara.plus.activities

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import com.example.BuildConfig
import com.example.R
import com.example.databinding.ActivitySettingsBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.AccountEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.sync.OzaraSyncWorker
import com.ozara.plus.utils.AppLockManager
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraQrGenerator
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private var currentAccount: AccountEntity? = null
    private var pendingWallpaperApply: ((String) -> Unit)? = null

    private val pickCustomWallpaper = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                com.ozara.plus.utils.ChatWallpaperStore.saveCustomWallpaper(this@SettingsActivity, uri)
                    .onSuccess { key -> pendingWallpaperApply?.invoke(key) }
                    .onFailure {
                        OzaraUiUtils.showToast(this@SettingsActivity, "Could not set background, try a smaller image")
                    }
            }
        }
    }

    private val requestStoragePermForWallpaper = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pickCustomWallpaper.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            OzaraUiUtils.showToast(this, "Permission needed")
        }
    }

    private val requestNotifPerm = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            fireConnectionStatusNotification()
        } else {
            OzaraUiUtils.showToast(this, "Enable Notifications in system settings to receive alerts")
        }
    }

    private fun launchSafeWallpaperPicker(onSaved: (String) -> Unit) {
        pendingWallpaperApply = onSaved
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestStoragePermForWallpaper.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            pickCustomWallpaper.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.ozara.plus.audio.OzaraMiniAudioBarController.attach(this, binding.miniAudioPlayerBar)

        binding.btnSettingsBack.applyOzaraTapAnim(tooltipLabel = "Back") {
            OzaraMotion.finishActivityIos(this)
        }

        observeAccountAndStarred()
        refreshNotificationSubtitle()

        binding.rowSettingsAccount.setOnClickListener { showAccountAndNumberSheet() }
        binding.rowSettingsPrivacy.setOnClickListener { showPrivacyDialog() }
        binding.rowSettingsChats.setOnClickListener { showChatsSettingsDialog() }
        binding.rowSettingsStarred.setOnClickListener { showStarredMessagesDialog() }
        binding.rowSettingsStorage.setOnClickListener {
            startActivity(Intent(this, StorageBackupActivity::class.java))
        }
        binding.rowSettingsNotifications.setOnClickListener { showNotificationSettingsDialog() }
        binding.rowSettingsDevices.setOnClickListener { showLinkedDevicesDialog() }
        binding.rowSettingsPayments.setOnClickListener {
            OzaraUiUtils.showToast(this, "Local chat payment receipts enabled inside any chat (+ -> Contact / Document)")
        }
        binding.rowSettingsHelp.setOnClickListener { showHelpDialog() }
        binding.rowSettingsInvite.setOnClickListener { shareInvite() }
        binding.rowSettingsDeleteAccount.setOnClickListener { confirmDeleteAccount() }
    }

    private fun observeAccountAndStarred() {
        lifecycleScope.launch {
            AccountManager.observeActiveAccount(this@SettingsActivity).collect { acc ->
                val resolved = acc ?: AccountManager.getActiveAccount(this@SettingsActivity) ?: return@collect
                currentAccount = resolved
                val numDisplay = resolved.ozaraNumberFormatted.ifBlank { "@${resolved.username}" }
                binding.tvSettingsAccountSub.text = "${resolved.displayName} • $numDisplay"
                val fontDesc = when (resolved.fontSizeMode) {
                    "SMALL" -> "Small (13sp)"
                    "LARGE" -> "Large (17sp)"
                    else -> "Medium (15sp)"
                }
                binding.tvSettingsChatsSub.text = "Font size $fontDesc • Room backup & clear history"
                binding.tvSettingsPrivacySub.text = buildString {
                    append(if (resolved.showOnlineStatus) "Online visible" else "Online hidden")
                    append(" • ")
                    append(if (resolved.readReceipts) "Blue ticks ON" else "Blue ticks OFF")
                    append(" • Find: ")
                    append(
                        when (resolved.numberFindPrivacy) {
                            "CONTACTS" -> "Contacts"
                            "NOBODY" -> "Nobody"
                            else -> "Everyone"
                        }
                    )
                    if (resolved.fingerprintLockEnabled) append(" • Lock ON")
                }
            }
        }

        lifecycleScope.launch {
            OzaraRepository.observeStarredMessages(this@SettingsActivity).collect { starred ->
                binding.tvSettingsStarredSub.text = "${starred.size} saved message(s)"
            }
        }
    }

    private fun showAccountAndNumberSheet() {
        val acc = currentAccount ?: return
        val formatted = acc.ozaraNumberFormatted.ifBlank { acc.ozaraNumber }
        val payload = OzaraNumberManager.buildQrPayload(acc.ozaraNumber, acc.displayName)
        val qrBmp = OzaraQrGenerator.createQrBitmap(payload, 480)

        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 32, 48, 48)
        }
        root.addView(TextView(this).apply {
            text = "My OZARA+ Number"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        })
        root.addView(TextView(this).apply {
            text = formatted
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_cyan_accent))
            setPadding(0, 12, 0, 4)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.works_inside_ozara_only)
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
        })
        root.addView(ImageView(this).apply {
            setImageBitmap(qrBmp)
            contentDescription = "QR code for $formatted"
            setPadding(20, 20, 20, 20)
            setBackgroundResource(R.drawable.bg_dark_card_16)
            layoutParams = LinearLayout.LayoutParams(440, 440).apply { topMargin = 20; bottomMargin = 20 }
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 132)
        }
        row.addView(TextView(this).apply {
            text = getString(R.string.copy_number)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_outline_white_20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = 12 }
            setOnClickListener { OzaraNumberManager.copyOzaraNumber(this@SettingsActivity, formatted) }
        })
        row.addView(TextView(this).apply {
            text = getString(R.string.share_number)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_blue_button_28)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { OzaraNumberManager.shareOzaraNumber(this@SettingsActivity, formatted) }
        })
        root.addView(row)
        root.addView(TextView(this).apply {
            text = "Open Full Profile"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = resources.getDimensionPixelSize(R.dimen._48dp)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
            setPadding(0, 20, 0, 4)
            setOnClickListener {
                sheet.dismiss()
                startActivity(Intent(this@SettingsActivity, ProfileActivity::class.java))
            }
        })
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showPrivacyDialog() {
        val acc = currentAccount ?: return
        val lockOn = AppLockManager.isEnabled(this)
        val findLabel = when (acc.numberFindPrivacy) {
            "CONTACTS" -> "My Contacts"
            "NOBODY" -> "Nobody"
            else -> "Everyone"
        }
        val items = arrayOf(
            "Online Status: ${if (acc.showOnlineStatus) "Visible" else "Hidden"}",
            "Read Receipts (Blue Ticks): ${if (acc.readReceipts) "ON" else "OFF"}",
            "Who can find me by number: $findLabel",
            "Show Number in Groups: ${if (acc.showNumberInGroups) "ON" else "OFF"}",
            "Two-Step PIN Protection: ${if (acc.twoStepEnabled) "ON" else "OFF"}",
            "App Lock PIN / Password / Biometric (${if (lockOn) "ON" else "OFF"})"
        )
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Privacy & Security")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> lifecycleScope.launch {
                        AccountManager.updateProfile(this@SettingsActivity, showOnlineStatus = !acc.showOnlineStatus)
                    }
                    1 -> lifecycleScope.launch {
                        AccountManager.updateProfile(this@SettingsActivity, readReceipts = !acc.readReceipts)
                    }
                    2 -> showNumberFindPrivacyDialog(acc)
                    3 -> lifecycleScope.launch {
                        AccountManager.updateProfile(this@SettingsActivity, showNumberInGroups = !acc.showNumberInGroups)
                        OzaraUiUtils.showToast(
                            this@SettingsActivity,
                            "Show Number in Groups: ${if (!acc.showNumberInGroups) "ON" else "OFF"}"
                        )
                    }
                    4 -> lifecycleScope.launch {
                        AccountManager.updateProfile(this@SettingsActivity, twoStepEnabled = !acc.twoStepEnabled)
                    }
                    5 -> showAppLockOptionsDialog()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showNumberFindPrivacyDialog(acc: AccountEntity) {
        val modes = arrayOf("EVERYONE", "CONTACTS", "NOBODY")
        val labels = arrayOf("Everyone", "My Contacts", "Nobody")
        val currentIdx = modes.indexOf(acc.numberFindPrivacy).coerceAtLeast(0)
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Who can find me by number")
            .setSingleChoiceItems(labels, currentIdx) { dialog, idx ->
                dialog.dismiss()
                lifecycleScope.launch {
                    AccountManager.updateProfile(
                        context = this@SettingsActivity,
                        numberFindPrivacy = modes[idx]
                    )
                    OzaraUiUtils.showToast(this@SettingsActivity, "Search privacy: ${labels[idx]}")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAppLockOptionsDialog() {
        val lockOn = AppLockManager.isEnabled(this)
        val bioOn = AppLockManager.isBiometricEnabled(this)
        val notifOn = AppLockManager.showNotificationContentWhenLocked(this)
        val items = if (lockOn) {
            arrayOf(
                "Change 6-digit PIN",
                "Fingerprint Unlock: ${if (bioOn) "ON" else "OFF"}",
                "Notification Preview When Locked: ${if (notifOn) "Show" else "Hide"}",
                "Auto-lock: Immediately",
                "Auto-lock: 1 minute",
                "Auto-lock: 5 minutes",
                "Disable App Lock"
            )
        } else {
            arrayOf("Set 6-digit PIN Lock")
        }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("App Lock Security")
            .setItems(items) { _, which ->
                if (!lockOn || which == 0) {
                    OzaraMotion.openModalIos(
                        this,
                        Intent(this, AppLockActivity::class.java).apply {
                            putExtra(AppLockActivity.EXTRA_MODE, AppLockActivity.MODE_SET_PIN)
                        }
                    )
                    return@setItems
                }
                when (which) {
                    1 -> {
                        AppLockManager.setBiometricEnabled(this, !bioOn)
                        OzaraUiUtils.showToast(this, "Fingerprint unlock ${if (!bioOn) "enabled" else "disabled"}")
                    }
                    2 -> {
                        AppLockManager.setShowNotificationContentWhenLocked(this, !notifOn)
                        OzaraUiUtils.showToast(this, "Notification previews ${if (!notifOn) "shown" else "hidden"} when locked")
                    }
                    3 -> {
                        AppLockManager.setAutoLockTimeoutMs(this, AppLockManager.AUTO_LOCK_IMMEDIATELY)
                        OzaraUiUtils.showToast(this, "Auto-lock set to Immediately")
                    }
                    4 -> {
                        AppLockManager.setAutoLockTimeoutMs(this, AppLockManager.AUTO_LOCK_1_MIN)
                        OzaraUiUtils.showToast(this, "Auto-lock set to 1 minute")
                    }
                    5 -> {
                        AppLockManager.setAutoLockTimeoutMs(this, AppLockManager.AUTO_LOCK_5_MIN)
                        OzaraUiUtils.showToast(this, "Auto-lock set to 5 minutes")
                    }
                    6 -> {
                        AppLockManager.disableLock(this)
                        OzaraUiUtils.showToast(this, "App Lock disabled")
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showChatsSettingsDialog() {
        val acc = currentAccount ?: return
        val items = arrayOf(
            "Chat Wallpaper (All Chats)",
            "Reset Wallpaper to Default",
            "Language (English / Luganda / Swahili)",
            "Font Size: Small (13sp)",
            "Font Size: Medium (15sp)",
            "Font Size: Large (17sp)",
            "Export Room Chat Backup",
            "Clear All Local Messages"
        )
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Chat Settings (Current: ${acc.fontSizeMode})")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> com.ozara.plus.utils.ChatWallpaperStore.showWallpaperPickerSheet(
                        activity = this,
                        chatId = "",
                        isGlobalOnly = true,
                        onPickCustomPhoto = { onSaved -> launchSafeWallpaperPicker(onSaved) }
                    )
                    1 -> {
                        com.ozara.plus.utils.ChatWallpaperStore.resetToDefault(this, "")
                        OzaraUiUtils.showToast(this, "Wallpaper reset to default")
                    }
                    2 -> showLanguagePickerDialog()
                    3 -> updateFontMode("SMALL")
                    4 -> updateFontMode("MEDIUM")
                    5 -> updateFontMode("LARGE")
                    6 -> startActivity(Intent(this, StorageBackupActivity::class.java))
                    7 -> confirmClearMessages()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showLanguagePickerDialog() {
        val labels = arrayOf("English", "Luganda (Oluganda)", "Swahili (Kiswahili)")
        val tags = arrayOf("en", "lg", "sw")
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("App Language")
            .setItems(labels) { _, idx ->
                val locales = LocaleListCompat.forLanguageTags(tags[idx])
                AppCompatDelegate.setApplicationLocales(locales)
                OzaraUiUtils.showToast(this, "Language switched to ${labels[idx]}")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateFontMode(mode: String) {
        lifecycleScope.launch {
            AccountManager.updateProfile(this@SettingsActivity, fontSizeMode = mode)
            OzaraUiUtils.showToast(this@SettingsActivity, "Chat font size set to $mode")
        }
    }

    private fun confirmClearMessages() {
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Clear All Messages?")
            .setMessage("This removes local messages in Room SQLite on this device.")
            .setPositiveButton("Clear") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        OzaraDatabase.getInstance(this@SettingsActivity).chatDao().clearAllMessages()
                    }
                    OzaraUiUtils.showToast(this@SettingsActivity, "All local messages cleared")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showStarredMessagesDialog() {
        lifecycleScope.launch {
            val starred = withContext(Dispatchers.IO) {
                OzaraDatabase.getInstance(this@SettingsActivity).chatDao().getRecentMessages()
                    .filter { it.isStarred && !it.isDeleted }
            }
            if (starred.isEmpty()) {
                OzaraUiUtils.showToast(this@SettingsActivity, "No starred messages yet")
                return@launch
            }
            val lines = starred.map {
                "${it.senderName}: ${it.text} (${OzaraFormatters.formatTime(it.createdAtMs)})"
            }.toTypedArray()
            AlertDialog.Builder(this@SettingsActivity, R.style.OzaraAlertDialogTheme)
                .setTitle("Starred Messages (${starred.size})")
                .setItems(lines) { _, which ->
                    val picked = starred.getOrNull(which) ?: return@setItems
                    startActivity(Intent(this@SettingsActivity, ChatActivity::class.java).apply {
                        putExtra(ChatActivity.EXTRA_CHAT_ID, picked.chatId)
                    })
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun showNotificationSettingsDialog() {
        val prefs = getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        val labels = arrayOf("Message Sound", "UI Button Click Sound", "Vibration", "Group Notifications", "Call Ringtone")
        val values = booleanArrayOf(
            prefs.getBoolean("sound", true),
            prefs.getBoolean("ui_click_sound", true),
            prefs.getBoolean("vibrate", true),
            prefs.getBoolean("groups", true),
            prefs.getBoolean("calls", true)
        )
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Notification Settings")
            .setMultiChoiceItems(labels, values) { _, which, isChecked ->
                values[which] = isChecked
            }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putBoolean("sound", values[0])
                    .putBoolean("ui_click_sound", values[1])
                    .putBoolean("vibrate", values[2])
                    .putBoolean("groups", values[3])
                    .putBoolean("calls", values[4])
                    .apply()
                refreshNotificationSubtitle()
                OzaraUiUtils.showToast(this, "Notification preferences saved")
            }
            .setNeutralButton("Test Alert") { _, _ ->
                if (OzaraNotificationManager.hasNotificationPermission(this)) {
                    fireConnectionStatusNotification()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestNotifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun fireConnectionStatusNotification() {
        val acc = currentAccount
        val label = acc?.displayName?.ifBlank { "OZARA+" } ?: "OZARA+"
        val chatId = acc?.uid?.let { "self_$it" } ?: "ozara_system"
        OzaraNotificationManager.showMessageNotification(
            context = this,
            chatId = chatId,
            senderName = label,
            messageText = "Notification & FCM alerts are active for your account.",
            unreadCount = 1,
            forceShowEvenIfForeground = true
        )
        OzaraUiUtils.showToast(this, "Test notification sent")
    }

    private fun refreshNotificationSubtitle() {
        val prefs = getSharedPreferences(PREFS_NOTIF, Context.MODE_PRIVATE)
        val soundOn = prefs.getBoolean("sound", true)
        val vibrateOn = prefs.getBoolean("vibrate", true)
        binding.tvSettingsNotifSub.text =
            "Sound: ${if (soundOn) "On" else "Muted"} • Vibrate: ${if (vibrateOn) "On" else "Off"}"
    }

    private fun showLinkedDevicesDialog() {
        val pid = OzaraFirebase.projectId(this)
        val dbId = OzaraFirebase.databaseId(this)
        val uid = OzaraFirebase.auth().currentUser?.uid
        val turnUrl = BuildConfig.TURN_SERVER_URL.trim()
        val turnStatus = if (turnUrl.isNotBlank() && turnUrl != "TURN_SERVER_URL_DEFAULT_VALUE") "Configured" else "STUN active"
        val statusMsg = if (uid != null) {
            "Status: Connected ✅\nServer Host: Google Cloud Firestore\nGoogle Project: $pid\nDatabase ID: $dbId\nAuth UID: $uid\nOffline Cache: Persistent Firestore + Room\nTURN Relay: $turnStatus"
        } else {
            "Status: Not signed in with Google\nServer Host: Google Cloud Firestore\nGoogle Project: $pid\nDatabase ID: $dbId\nTURN Relay: $turnStatus"
        }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Firebase Cloud Sync")
            .setMessage(statusMsg)
            .setPositiveButton("Test Firebase Connection") { _, _ ->
                lifecycleScope.launch {
                    val result = OzaraFirebase.testConnection(this@SettingsActivity)
                    OzaraUiUtils.showToast(this@SettingsActivity, result.summary)
                    if (result.connected) {
                        OzaraSyncWorker.triggerImmediate(this@SettingsActivity)
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showHelpDialog() {
        val pid = OzaraFirebase.projectId(this)
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("OZARA+ V5")
            .setMessage(
                "Version ${BuildConfig.VERSION_NAME}\n\n" +
                    "• Real-time Firebase Firestore & FCM Cloud Messaging ($pid)\n" +
                    "• Google Sign-In + Unique OZARA+ Virtual Number\n" +
                    "• WebRTC Live Voice & Video Calls\n" +
                    "• Video, Image & Text Status (24h expiry)\n" +
                    "• Live TV, Radio & Chrome-Style Multi-Tab Browser"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun shareInvite() {
        val formatted = currentAccount?.ozaraNumberFormatted.orEmpty()
        if (formatted.isNotBlank()) {
            OzaraNumberManager.shareOzaraNumber(this, formatted)
        } else {
            val uname = currentAccount?.username ?: "friend"
            val msg = "Chat with me on OZARA+ (@$uname)!"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, msg)
            }, "Invite a Friend"))
        }
    }

    private fun confirmDeleteAccount() {
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Delete Local Account?")
            .setMessage("This removes your active account profile from this device and signs you out.")
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    AccountManager.deleteCurrentAccount(this@SettingsActivity)
                    startActivity(Intent(this@SettingsActivity, SignupActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    })
                    finish()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        private const val PREFS_NOTIF = "ozara_notif_prefs"
    }
}
