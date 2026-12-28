package com.ozara.plus.activities

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.BuildConfig
import com.example.R
import com.example.databinding.ActivityProfileBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.AccountEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.status.StatusCreatorActivity
import com.ozara.plus.status.StatusViewerActivity
import com.ozara.plus.tv.TvStreamRecorder
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraNumberManager
import com.ozara.plus.utils.OzaraQrGenerator
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.utils.ProfilePicPreviewOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private var currentAccount: AccountEntity? = null
    private var myStatuses: List<StatusEntity> = emptyList()

    private val pickAvatarLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            showManualAvatarFilterDialog(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.ozara.plus.audio.OzaraMiniAudioBarController.attach(this, binding.miniAudioPlayerBar)

        binding.tvAboutVersionSub.text = "OZARA+ v${BuildConfig.VERSION_NAME}"

        binding.btnProfileBack.applyOzaraTapAnim(tooltipLabel = "Back") { finish() }
        binding.btnProfileMoreAction.applyOzaraTapAnim(tooltipLabel = "More") { showMoreMenu(it) }

        binding.avatarTapContainer.setOnClickListener {
            val acc = currentAccount
            if (acc != null) {
                AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                    .setTitle(acc.displayName)
                    .setItems(arrayOf("View Fullscreen Photo", "Change Profile Photo")) { _, idx ->
                        if (idx == 0) {
                            ProfilePicPreviewOverlay.show(
                                activity = this,
                                sourceView = binding.avatarTapContainer,
                                displayName = acc.displayName,
                                subtitle = acc.ozaraNumberFormatted.ifBlank { "@${acc.username}" },
                                urlOrPath = acc.profilePicUrl
                            )
                        } else {
                            pickAvatarLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    }
                    .show()
            } else {
                pickAvatarLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }
        }

        binding.tvProfileOzaraNumber.setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            val num = currentAccount?.ozaraNumberFormatted ?: binding.tvProfileOzaraNumber.text?.toString().orEmpty()
            OzaraNumberManager.copyOzaraNumber(this, num)
        }
        binding.btnProfileCopyNumber.applyOzaraTapAnim(tooltipLabel = getString(R.string.copy_number)) {
            binding.btnProfileCopyNumber.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            val num = currentAccount?.ozaraNumberFormatted ?: binding.tvProfileOzaraNumber.text?.toString().orEmpty()
            OzaraNumberManager.copyOzaraNumber(this, num)
        }
        binding.btnProfileShareNumber.applyOzaraTapAnim(tooltipLabel = getString(R.string.share_number)) {
            val num = currentAccount?.ozaraNumberFormatted ?: binding.tvProfileOzaraNumber.text?.toString().orEmpty()
            OzaraNumberManager.shareOzaraNumber(this, num)
        }

        binding.vibePillContainer.setOnClickListener { showMoodPickerDialog() }
        binding.tvProfileMoodPill.setOnClickListener { showMoodPickerDialog() }
        binding.btnEditProfile.setOnClickListener { showEditProfileDialog() }

        binding.rowProfilePhone.setOnClickListener { showOzaraNumberQrSheet() }

        binding.rowProfileStatusMedia.setOnClickListener { showStatusAndMediaSheet() }
        binding.rowProfileNotifications.setOnClickListener { showNotificationsDialog() }
        binding.rowProfilePrivacy.setOnClickListener { showPrivacyDialog() }
        binding.rowProfileStorage.setOnClickListener {
            startActivity(Intent(this, StorageBackupActivity::class.java))
        }
        binding.rowProfileHelp.setOnClickListener { showHelpDialog() }
        binding.rowProfileAbout.setOnClickListener { showAboutDialog() }

        observeProfileData()
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "Edit Profile")
        popup.menu.add(0, 6, 1, "My OZARA+ QR Code")
        popup.menu.add(0, 2, 2, "Settings")
        popup.menu.add(0, 3, 3, "Switch Account")
        val isBoss = com.ozara.plus.firebase.OzaraCountryControl.isBossAdminEmail(
            runCatching { com.google.firebase.Firebase.auth.currentUser?.email }.getOrNull()
        )
        if (isBoss) {
            popup.menu.add(0, 4, 4, "Admin Studio")
        }
        popup.menu.add(0, 5, 5, "Sign Out")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showEditProfileDialog()
                6 -> showOzaraNumberQrSheet()
                2 -> startActivity(Intent(this, SettingsActivity::class.java))
                3 -> showMultiAccountDialog()
                4 -> startActivity(Intent(this, AdminStudioActivity::class.java))
                5 -> {
                    AccountManager.signOut(this)
                    startActivity(Intent(this, SignupActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    })
                    finish()
                }
            }
            true
        }
        popup.show()
    }

    private fun showMoodPickerDialog() {
        val moods = arrayOf(
            "Available • Tap to set vibe",
            "Available • Ready to chat",
            "Watching Live TV",
            "At Work • Slow replies",
            "Listening to Radio",
            "Away • Text me"
        )
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Set Status Vibe")
            .setItems(moods) { _, idx ->
                val chosen = moods[idx]
                getSharedPreferences("ozara_profile_meta", Context.MODE_PRIVATE)
                    .edit().putString("mood_text", chosen).apply()
                binding.tvProfileMoodPill.text = chosen
                OzaraUiUtils.showToast(this, "Vibe updated")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun observeProfileData() {
        val savedMood = getSharedPreferences("ozara_profile_meta", Context.MODE_PRIVATE)
            .getString("mood_text", null)
        if (!savedMood.isNullOrBlank()) {
            binding.tvProfileMoodPill.text = savedMood
        }

        lifecycleScope.launch {
            AccountManager.observeActiveAccount(this@ProfileActivity).collect { acc ->
                val resolved = acc ?: AccountManager.getActiveAccount(this@ProfileActivity)
                if (resolved != null) {
                    bindAccount(resolved)
                }
            }
        }

        lifecycleScope.launch {
            OzaraRepository.observeStatuses(this@ProfileActivity).collect { statuses ->
                val myUid = AccountManager.getActiveUid(this@ProfileActivity)
                myStatuses = statuses.filter { it.userId == myUid }
                val recCount = withContext(Dispatchers.IO) {
                    TvStreamRecorder.listRecordings(this@ProfileActivity).size
                }
                binding.tvStatusMediaSub.text =
                    "${myStatuses.size} status updates • $recCount saved recordings"
            }
        }
    }

    private fun bindAccount(acc: AccountEntity) {
        currentAccount = acc
        binding.tvProfileDisplayName.text = acc.displayName
        OzaraUiUtils.bindBlueTick(binding.ivProfileVerified, acc.isVerified)
        // Never show admin banner on normal user profile per spec
        binding.tvProfileAdminBadge.visibility = View.GONE

        val numFormatted = acc.ozaraNumberFormatted.ifBlank { acc.ozaraNumber }
        binding.tvProfileOzaraNumber.text = numFormatted
        binding.tvProfileOzaraNumber.post {
            val w = binding.tvProfileOzaraNumber.paint.measureText(numFormatted).coerceAtLeast(120f)
            binding.tvProfileOzaraNumber.paint.shader = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(
                    ContextCompat.getColor(this, R.color.ozara_blue_primary),
                    ContextCompat.getColor(this, R.color.ozara_purple_accent)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            binding.tvProfileOzaraNumber.invalidate()
        }
        binding.tvProfilePhone.text = numFormatted
        binding.tvProfileHandle.text = "@${acc.username}"
        binding.tvProfileBio.text = acc.bio.ifBlank { "Hey, I'm on OZARA+" }

        val onlineLabel = if (acc.showOnlineStatus) "Online visible" else "Online hidden"
        val receiptLabel = if (acc.readReceipts) "Read receipts on" else "Read receipts off"
        binding.tvPrivacySub.text = "$onlineLabel • $receiptLabel"

        OzaraUiUtils.bindAvatar(
            imageView = binding.ivProfileAvatar,
            initialView = binding.tvProfileInitial,
            displayName = acc.displayName,
            urlOrPath = acc.profilePicUrl
        )
    }

    private fun showOzaraNumberQrSheet() {
        val acc = currentAccount ?: return
        val formatted = acc.ozaraNumberFormatted.ifBlank { acc.ozaraNumber }
        val payload = OzaraNumberManager.buildQrPayload(acc.ozaraNumber, acc.displayName)
        val qrBmp = OzaraQrGenerator.createQrBitmap(payload, 540)

        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(48, 36, 48, 48)
        }
        root.addView(TextView(this).apply {
            text = "My OZARA+ QR & Number"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        })
        root.addView(ImageView(this).apply {
            setImageBitmap(qrBmp)
            contentDescription = "QR code for $formatted"
            setPadding(24, 24, 24, 24)
            setBackgroundResource(R.drawable.bg_dark_card_16)
            layoutParams = LinearLayout.LayoutParams(520, 520).apply { topMargin = 24 }
        })
        root.addView(TextView(this).apply {
            text = formatted
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_cyan_accent))
            setPadding(0, 20, 0, 4)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.works_inside_ozara_only)
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(0, 0, 0, 20)
        })
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 132)
        }
        btnRow.addView(TextView(this).apply {
            text = getString(R.string.copy_number)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_outline_white_20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = 12 }
            setOnClickListener { OzaraNumberManager.copyOzaraNumber(this@ProfileActivity, formatted) }
        })
        btnRow.addView(TextView(this).apply {
            text = getString(R.string.share_number)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_blue_button_28)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { OzaraNumberManager.shareOzaraNumber(this@ProfileActivity, formatted) }
        })
        root.addView(btnRow)
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showManualAvatarFilterDialog(uri: Uri) {
        val labels = arrayOf("Normal (512x512 Square)", "Bright Filter", "Black & White Filter", "Blue Accent Filter")
        val codes = arrayOf("NORMAL", "BRIGHT", "BW", "BLUE")
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Crop 512x512 Avatar & Choose Filter")
            .setItems(labels) { _, which ->
                lifecycleScope.launch {
                    val saved = OzaraRepository.saveCroppedAvatar512(this@ProfileActivity, uri, codes[which])
                    saved.onSuccess { path ->
                        AccountManager.updateProfile(this@ProfileActivity, profilePicPathOrUrl = path)
                        OzaraUiUtils.showToast(this@ProfileActivity, "Profile photo updated (512x512)")
                    }.onFailure { err ->
                        OzaraUiUtils.showToast(this@ProfileActivity, err.message ?: "Unable to save photo")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditProfileDialog() {
        val acc = currentAccount ?: return
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val etName = EditText(this).apply {
            hint = "Display Name (3-25 chars)"
            setText(acc.displayName)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
        }
        val etUsername = EditText(this).apply {
            hint = if (acc.googleId.isNotBlank() && acc.usernameEditedOnce) {
                "Username locked (edited once)"
            } else {
                "Username (letters, numbers, _ .)"
            }
            setText(acc.username)
            isEnabled = !(acc.googleId.isNotBlank() && acc.usernameEditedOnce)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
        }
        val tvAssignedNumber = TextView(this).apply {
            text = "OZARA+ Number: ${acc.ozaraNumberFormatted} (fixed in V1)"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(8, 12, 8, 12)
        }
        val etBio = EditText(this).apply {
            hint = "About (max 120 chars)"
            setText(acc.bio)
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
        }
        val tvBioCounter = TextView(this).apply {
            text = "${acc.bio.length} / 120"
            textSize = 11f
            gravity = Gravity.END
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(0, 4, 8, 8)
        }
        etBio.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val len = s?.length ?: 0
                tvBioCounter.text = "$len / 120"
            }
        })
        layout.addView(etName)
        layout.addView(etUsername)
        layout.addView(tvAssignedNumber)
        layout.addView(etBio)
        layout.addView(tvBioCounter)

        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Edit Profile")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                lifecycleScope.launch {
                    val res = AccountManager.updateProfile(
                        context = this@ProfileActivity,
                        displayName = etName.text?.toString(),
                        newUsername = if (etUsername.isEnabled) etUsername.text?.toString() else null,
                        bio = etBio.text?.toString()
                    )
                    res.onSuccess {
                        OzaraUiUtils.showToast(this@ProfileActivity, "Profile saved")
                    }.onFailure { err ->
                        OzaraUiUtils.showToast(this@ProfileActivity, err.message ?: "Update failed")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showStatusAndMediaSheet() {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 44)
        }
        root.addView(TextView(this).apply {
            text = "Status Posts & Media (${myStatuses.size})"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, 16)
        })

        val postBtn = TextView(this).apply {
            text = "+ Create New Status"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setBackgroundResource(R.drawable.bg_blue_button_20)
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
            setOnClickListener {
                sheet.dismiss()
                startActivity(Intent(this@ProfileActivity, StatusCreatorActivity::class.java))
            }
        }
        root.addView(postBtn)

        if (myStatuses.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "No active status posts right now. Status updates expire automatically after 24 hours."
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                setPadding(0, 8, 0, 16)
            })
        } else {
            myStatuses.forEach { st ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_dark_card_16)
                    setPadding(28, 22, 28, 22)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 14 }
                    setOnClickListener {
                        sheet.dismiss()
                        startActivity(Intent(this@ProfileActivity, StatusViewerActivity::class.java).apply {
                            putExtra(StatusViewerActivity.EXTRA_STATUS_ID, st.id)
                        })
                    }
                }
                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                header.addView(TextView(this).apply {
                    text = "${st.mediaType} Status • ${OzaraFormatters.formatTime(st.createdAtMs)}"
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                header.addView(TextView(this).apply {
                    text = "Delete"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_error_red))
                    setPadding(16, 4, 4, 4)
                    setOnClickListener {
                        lifecycleScope.launch {
                            OzaraDatabase.getInstance(this@ProfileActivity).statusDao().deleteById(st.id)
                            sheet.dismiss()
                            OzaraUiUtils.showToast(this@ProfileActivity, "Status deleted")
                        }
                    }
                })
                card.addView(header)
                card.addView(TextView(this).apply {
                    text = st.caption.ifBlank { "${st.viewsCount} views • ${st.likesCount} likes" }
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                    setPadding(0, 6, 0, 0)
                })
                root.addView(card)
            }
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showNotificationsDialog() {
        val prefs = getSharedPreferences("ozara_notif_prefs", Context.MODE_PRIVATE)
        val options = arrayOf("Message Alerts", "Group Alerts", "Call Ringtone & Vibration")
        val keys = arrayOf("msg_alerts", "group_alerts", "call_alerts")
        val checked = booleanArrayOf(
            prefs.getBoolean(keys[0], true),
            prefs.getBoolean(keys[1], true),
            prefs.getBoolean(keys[2], true)
        )
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Notifications")
            .setMultiChoiceItems(options, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putBoolean(keys[0], checked[0])
                    .putBoolean(keys[1], checked[1])
                    .putBoolean(keys[2], checked[2])
                    .apply()
                binding.tvNotificationsSub.text = if (checked.any { it }) {
                    "Message, group & call tones active"
                } else {
                    "All notification tones muted"
                }
                OzaraUiUtils.showToast(this, "Notification preferences saved")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPrivacyDialog() {
        val acc = currentAccount ?: return
        val options = arrayOf(
            "Show Online Presence",
            "Double-Tick Read Receipts",
            "Show Number in Groups",
            "Google Database Sync"
        )
        val checked = booleanArrayOf(acc.showOnlineStatus, acc.readReceipts, acc.showNumberInGroups, acc.vpsSyncEnabled)
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Privacy (${acc.numberFindPrivacy})")
            .setMultiChoiceItems(options, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setNeutralButton("Find by Number") { _, _ ->
                val modes = arrayOf("EVERYONE", "CONTACTS", "NOBODY")
                val labels = arrayOf("Everyone", "My Contacts", "Nobody")
                val cur = modes.indexOf(acc.numberFindPrivacy).coerceAtLeast(0)
                AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                    .setTitle("Who can find me by number")
                    .setSingleChoiceItems(labels, cur) { d, w ->
                        d.dismiss()
                        lifecycleScope.launch {
                            AccountManager.updateProfile(
                                context = this@ProfileActivity,
                                numberFindPrivacy = modes[w]
                            )
                            OzaraUiUtils.showToast(this@ProfileActivity, "Find by number: ${labels[w]}")
                        }
                    }
                    .show()
            }
            .setPositiveButton("Save") { _, _ ->
                lifecycleScope.launch {
                    AccountManager.updateProfile(
                        context = this@ProfileActivity,
                        showOnlineStatus = checked[0],
                        readReceipts = checked[1],
                        showNumberInGroups = checked[2],
                        vpsSyncEnabled = checked[3]
                    )
                    OzaraUiUtils.showToast(this@ProfileActivity, "Privacy settings saved")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showHelpDialog() {
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("OZARA+ Help")
            .setMessage(
                "• Tap your photo to view fullscreen or crop a new 512x512 avatar.\n" +
                    "• Use Edit Profile to update your name, @username, phone number, or About text.\n" +
                    "• Tap Status Posts / Media to view or post 24-hour Text, Photo, or Video statuses."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showAboutDialog() {
        val acc = currentAccount
        val handle = if (acc != null) "@${acc.username}" else "@member"
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("About OZARA+")
            .setMessage(
                "OZARA+ v${BuildConfig.VERSION_NAME}\n" +
                    "Signed in as $handle\n\n" +
                    "Fast private messaging, live TV & radio casting, and 24-hour status updates."
            )
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showMultiAccountDialog() {
        lifecycleScope.launch {
            val activeUid = AccountManager.getActiveUid(this@ProfileActivity)
            AccountManager.observeAllAccounts(this@ProfileActivity).collect { accounts ->
                val items = accounts.map {
                    if (it.uid == activeUid) "${it.displayName} (@${it.username}) ✓" else "${it.displayName} (@${it.username})"
                }.toTypedArray()
                val builder = AlertDialog.Builder(this@ProfileActivity, R.style.OzaraAlertDialogTheme)
                    .setTitle("Switch Account (${accounts.size}/${AccountManager.MAX_ACCOUNTS})")
                    .setItems(items) { _, which ->
                        val picked = accounts.getOrNull(which) ?: return@setItems
                        lifecycleScope.launch {
                            AccountManager.switchActiveAccount(this@ProfileActivity, picked.uid)
                            OzaraUiUtils.showToast(this@ProfileActivity, "Switched to @${picked.username}")
                        }
                    }
                if (accounts.size < AccountManager.MAX_ACCOUNTS) {
                    builder.setPositiveButton("Add Account") { _, _ ->
                        startActivity(Intent(this@ProfileActivity, SignupActivity::class.java).apply {
                            putExtra(SignupActivity.EXTRA_ADD_ACCOUNT, true)
                        })
                    }
                }
                builder.setNegativeButton("Close", null).show()
                return@collect
            }
        }
    }
}
