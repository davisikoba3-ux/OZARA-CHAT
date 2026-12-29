package com.ozara.plus.status

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.example.R
import com.example.databinding.ActivityStatusCreatorBinding
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class StatusCreatorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStatusCreatorBinding
    private var mediaType: String = "TEXT" // TEXT, IMAGE, VIDEO
    private var selectedUri: Uri? = null
    private var bgPresetIndex: Int = 0
    private var bgColorHex: String = "#2A68FF"
    private var textColorHex: String = "#FFFFFF"
    private var fontIndex: Int = 0
    private var filterMode: String = "NORMAL" // NORMAL, BRIGHT, BW, BLUE
    private var privacyMode: String = "MY_CONTACTS"
    private var selectedPrivacyContacts: List<String> = emptyList()
    private var isMutedVideo: Boolean = false
    private var trimMaxSeconds: Int = 28
    private var previewPlayer: ExoPlayer? = null
    private var selectedSong: StatusSongResult? = null
    private var songStartSec: Int = 0
    private var musicVolumePct: Int = 80
    private var videoVolumePct: Int = 100
    private var pendingCaptureUri: Uri? = null
    private var pendingCameraAction: String = ""
    private var isPosting: Boolean = false
    private var hasPostedSuccessfully: Boolean = false
    private var lastPostTapMs: Long = 0L
    private var activeStatusCount: Int = 0

    private data class BgPreset(val hex: String, val label: String, val isGradient: Boolean = false)

    private val bgPresets = listOf(
        BgPreset("#2A68FF", "Gradient", isGradient = true),
        BgPreset("#FF7A18", "Sunset"),
        BgPreset("#075E54", "WhatsApp"),
        BgPreset("#000000", "Black"),
        BgPreset("#FF3B8A", "Rose"),
        BgPreset("#5E35B1", "Indigo"),
        BgPreset("#FFFFFF", "White")
    )

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            selectedUri = uri
            val mime = contentResolver.getType(uri).orEmpty()
            mediaType = if (mime.startsWith("video")) "VIDEO" else "IMAGE"
            if (mediaType == "VIDEO") {
                loadVideoMetadata(uri)
            }
            updateModeUi()
        }
    }

    private val capturePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCaptureUri
        pendingCaptureUri = null
        if (ok && uri != null) {
            selectedUri = uri
            mediaType = "IMAGE"
            updateModeUi()
        }
    }

    private val captureVideo = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val uri = pendingCaptureUri
        pendingCaptureUri = null
        if (ok && uri != null) {
            selectedUri = uri
            mediaType = "VIDEO"
            loadVideoMetadata(uri)
            updateModeUi()
        }
    }

    private val requestCameraPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchCameraInternal(pendingCameraAction == "VIDEO")
        } else {
            OzaraUiUtils.showToast(this, "Camera permission needed to capture status media")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStatusCreatorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val initial = intent.getStringExtra(EXTRA_INITIAL_MODE).orEmpty()
        mediaType = when (initial) {
            "VIDEO" -> "VIDEO"
            "IMAGE", "PHOTO" -> "IMAGE"
            else -> "TEXT"
        }

        binding.btnCloseCreator.setOnClickListener { finish() }

        binding.btnTopEmoji.setOnClickListener { showQuickEmojiPicker() }
        binding.btnTopPalette.setOnClickListener {
            applyBackgroundPreset((bgPresetIndex + 1) % bgPresets.size)
        }
        binding.btnTopFont.setOnClickListener {
            if (mediaType == "TEXT") {
                applyFontStyle((fontIndex + 1) % 4)
            } else {
                promptTextOverlaySticker()
            }
        }
        binding.btnTopTrim.setOnClickListener {
            val showing = binding.videoTrimBar.visibility == View.VISIBLE
            binding.videoTrimBar.visibility = if (showing) View.GONE else View.VISIBLE
        }
        binding.btnTopMute.setOnClickListener {
            isMutedVideo = !isMutedVideo
            previewPlayer?.volume = if (isMutedVideo) 0f else (videoVolumePct / 100f)
            binding.btnTopMute.setImageResource(
                if (isMutedVideo) R.drawable.ic_mute_16 else R.drawable.ic_volume_24
            )
            binding.btnTopMute.setColorFilter(
                ContextCompat.getColor(
                    this,
                    if (isMutedVideo) R.color.ozara_error_red else R.color.ozara_white
                )
            )
            OzaraUiUtils.showToast(this, if (isMutedVideo) "Video audio muted" else "Video audio on")
        }

        // Live 700-char counter
        binding.etTextStatusBody.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val len = s?.length ?: 0
                val left = (700 - len).coerceAtLeast(0)
                binding.tvStatusCharCount.text = if (len == 0) {
                    "Tap to type • 700 left"
                } else {
                    "$len / 700 • $left left"
                }
            }
        })

        // Mode Tabs (Text | Photo | Video)
        binding.tabModeText.setOnClickListener {
            mediaType = "TEXT"
            updateModeUi()
        }
        binding.tabModePhoto.setOnClickListener {
            val wasPhoto = mediaType == "IMAGE"
            mediaType = "IMAGE"
            val curType = selectedUri?.let { contentResolver.getType(it).orEmpty() }.orEmpty()
            if (selectedUri != null && curType.startsWith("video")) {
                selectedUri = null
            }
            updateModeUi()
            if (wasPhoto && selectedUri == null) {
                launchGalleryPicker(isVideo = false)
            }
        }
        binding.tabModeVideo.setOnClickListener {
            val wasVideo = mediaType == "VIDEO"
            mediaType = "VIDEO"
            val curType = selectedUri?.let { contentResolver.getType(it).orEmpty() }.orEmpty()
            if (selectedUri != null && !curType.startsWith("video")) {
                selectedUri = null
            }
            updateModeUi()
            if (wasVideo && selectedUri == null) {
                launchGalleryPicker(isVideo = true)
            }
        }

        // Empty-state & Replace buttons
        binding.btnPickFromGallery.setOnClickListener {
            launchGalleryPicker(isVideo = (mediaType == "VIDEO"))
        }
        binding.btnCaptureWithCamera.setOnClickListener {
            requestCameraOrLaunch(isVideo = (mediaType == "VIDEO"))
        }
        binding.btnChangeMedia.setOnClickListener {
            val opts = arrayOf(
                if (mediaType == "VIDEO") "Pick Another Video" else "Pick Another Photo",
                if (mediaType == "VIDEO") "Record Video" else "Take Photo",
                "Switch to Photo / Video"
            )
            AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                .setTitle("Change Status Media")
                .setItems(opts) { _, which ->
                    when (which) {
                        0 -> launchGalleryPicker(isVideo = (mediaType == "VIDEO"))
                        1 -> requestCameraOrLaunch(isVideo = (mediaType == "VIDEO"))
                        2 -> pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }
                }
                .show()
        }

        // Trim slider
        binding.seekVideoTrim.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                trimMaxSeconds = progress.coerceIn(5, 60)
                binding.tvTrimRange.text = "0s - ${trimMaxSeconds}s"
                if (mediaType == "VIDEO" && selectedUri != null) {
                    updateQuotaLabelSuffix()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Photo Filters
        binding.filterNormal.setOnClickListener { applyPhotoFilter("NORMAL") }
        binding.filterBright.setOnClickListener { applyPhotoFilter("BRIGHT") }
        binding.filterBw.setOnClickListener { applyPhotoFilter("BW") }
        binding.filterBlue.setOnClickListener { applyPhotoFilter("BLUE") }

        // Draggable overlay sticker touch + tap to edit
        var dX = 0f
        var dY = 0f
        var downRawX = 0f
        var downRawY = 0f
        binding.tvDraggableOverlay.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    dX = v.x - event.rawX
                    dY = v.y - event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    v.animate().x(event.rawX + dX).y(event.rawY + dY).setDuration(0).start()
                }
                MotionEvent.ACTION_UP -> {
                    val moved = kotlin.math.hypot((event.rawX - downRawX).toDouble(), (event.rawY - downRawY).toDouble())
                    if (moved < 12.0) {
                        promptTextOverlaySticker()
                    }
                }
            }
            true
        }

        // Font Style Pills
        binding.fontBold.setOnClickListener { applyFontStyle(0) }
        binding.fontSerif.setOnClickListener { applyFontStyle(1) }
        binding.fontMono.setOnClickListener { applyFontStyle(2) }
        binding.fontHandwritten.setOnClickListener { applyFontStyle(3) }

        setupColorDots()
        buildBackgroundSwatches()

        // Privacy Selector with Contact Picker
        binding.btnPrivacy.setOnClickListener { showPrivacyPickerDialog() }

        // Music Search & Mixer
        binding.btnAddMusicStatus.setOnClickListener {
            MusicSearchBottomSheet.show(this) { song ->
                selectedSong = song
                songStartSec = 0
                binding.seekMusicStartOffset.progress = 0
                bindAttachedMusicUi()
            }
        }
        binding.btnRemoveAttachedMusic.setOnClickListener {
            selectedSong = null
            bindAttachedMusicUi()
        }
        binding.seekMusicStartOffset.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                songStartSec = progress.coerceIn(0, 15)
                binding.tvMusicTrimLabel.text = "Clip: ${songStartSec}s-${songStartSec + 15}s"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        binding.seekMusicVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                musicVolumePct = progress.coerceIn(0, 100)
                binding.tvMusicVolumeLabel.text = "Music: $musicVolumePct%"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })
        binding.seekVideoVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                videoVolumePct = progress.coerceIn(0, 100)
                binding.tvVideoVolumeLabel.text = "Video: $videoVolumePct%"
                if (!isMutedVideo) {
                    previewPlayer?.volume = videoVolumePct / 100f
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) = Unit
            override fun onStopTrackingTouch(sb: SeekBar?) = Unit
        })

        // Single-listener Send Status (prevent flick / double-tap duplicate sends)
        binding.btnPostStatusContainer.isClickable = false
        binding.btnPostStatus.setOnClickListener { postNow() }

        applyBackgroundPreset(0)
        applyFontStyle(0)
        applyTextColor("#FFFFFF")
        applyPhotoFilter("NORMAL")
        updateModeUi()
        refreshStatusQuotaBadge()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusQuotaBadge()
    }

    private fun refreshStatusQuotaBadge() {
        lifecycleScope.launch {
            val quota = OzaraRepository.checkStatusUploadQuota(this@StatusCreatorActivity)
            activeStatusCount = quota.activeCount
            updateQuotaLabelSuffix()
        }
    }

    private fun updateQuotaLabelSuffix() {
        val quotaTag = "$activeStatusCount/${OzaraRepository.MAX_ACTIVE_STATUSES_24H}"
        binding.tvCreatorTimerHd.text = when {
            mediaType == "TEXT" -> "TEXT STATUS • $quotaTag"
            selectedUri == null && mediaType == "VIDEO" -> "VIDEO STATUS • $quotaTag"
            selectedUri == null -> "PHOTO STATUS • $quotaTag"
            mediaType == "VIDEO" -> "VIDEO • 00:${trimMaxSeconds.toString().padStart(2, '0')} • $quotaTag"
            else -> "PHOTO • HD • $quotaTag"
        }
    }

    private fun launchGalleryPicker(isVideo: Boolean) {
        val type = if (isVideo) {
            ActivityResultContracts.PickVisualMedia.VideoOnly
        } else {
            ActivityResultContracts.PickVisualMedia.ImageOnly
        }
        pickMedia.launch(PickVisualMediaRequest(type))
    }

    private fun requestCameraOrLaunch(isVideo: Boolean) {
        pendingCameraAction = if (isVideo) "VIDEO" else "PHOTO"
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraInternal(isVideo)
        } else {
            requestCameraPerm.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCameraInternal(isVideo: Boolean) {
        val dir = File(cacheDir, "status_cam").apply { mkdirs() }
        val ext = if (isVideo) "mp4" else "jpg"
        val outFile = File(dir, "st_${System.currentTimeMillis()}.$ext")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
        pendingCaptureUri = uri
        if (isVideo) {
            captureVideo.launch(uri)
        } else {
            capturePhoto.launch(uri)
        }
    }

    private fun promptTextOverlaySticker() {
        val input = EditText(this).apply {
            hint = "Text sticker on photo/video..."
            setText(binding.tvDraggableOverlay.text?.toString().orEmpty())
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_white_60))
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Overlay Text Sticker")
            .setView(input)
            .setPositiveButton("Apply") { _, _ ->
                val txt = input.text?.toString().orEmpty().trim()
                if (txt.isBlank()) {
                    binding.tvDraggableOverlay.text = ""
                    binding.tvDraggableOverlay.visibility = View.GONE
                } else {
                    binding.tvDraggableOverlay.text = txt
                    binding.tvDraggableOverlay.visibility = View.VISIBLE
                }
            }
            .setNeutralButton("Remove") { _, _ ->
                binding.tvDraggableOverlay.text = ""
                binding.tvDraggableOverlay.visibility = View.GONE
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showPrivacyPickerDialog() {
        val options = arrayOf("My Contacts • 24h", "My Contacts Except... • 24h", "Only Share With... • 24h")
        val keys = arrayOf("MY_CONTACTS", "EXCEPT", "ONLY_SHARE")
        val curIdx = keys.indexOf(privacyMode).coerceAtLeast(0)
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Status Privacy")
            .setSingleChoiceItems(options, curIdx) { dialog, idx ->
                dialog.dismiss()
                val chosen = keys[idx]
                if (chosen == "MY_CONTACTS") {
                    privacyMode = chosen
                    selectedPrivacyContacts = emptyList()
                    binding.tvPrivacyText.text = "My Contacts ▼"
                } else {
                    openPrivacyContactSelector(chosen)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openPrivacyContactSelector(mode: String) {
        lifecycleScope.launch {
            val peers = withContext(Dispatchers.IO) {
                val db = OzaraDatabase.getInstance(this@StatusCreatorActivity)
                val dir = db.directoryDao().getAll()
                val threads = db.chatDao().getAllThreadsSync()
                    .filter { !it.isChannel && !it.isBot && !it.isSavedMessages }
                val map = LinkedHashMap<String, String>()
                dir.forEach { map[it.uid] = "${it.displayName} (${it.ozaraNumberFormatted.ifBlank { "@" + it.username }})" }
                threads.forEach { if (!map.containsKey(it.peerUid)) map[it.peerUid] = it.peerName }
                map.entries.toList()
            }
            if (peers.isEmpty()) {
                privacyMode = mode
                selectedPrivacyContacts = emptyList()
                binding.tvPrivacyText.text = if (mode == "EXCEPT") "Contacts Except (0) ▼" else "Only Share (0) ▼"
                OzaraUiUtils.showToast(this@StatusCreatorActivity, "No contacts found yet — privacy mode updated")
                return@launch
            }
            val names = peers.map { it.value }.toTypedArray()
            val checked = BooleanArray(peers.size) { i -> selectedPrivacyContacts.contains(peers[i].key) }
            val title = if (mode == "EXCEPT") "Hide Status From..." else "Only Share Status With..."
            AlertDialog.Builder(this@StatusCreatorActivity, R.style.OzaraAlertDialogTheme)
                .setTitle(title)
                .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                    checked[which] = isChecked
                }
                .setPositiveButton("Done") { _, _ ->
                    privacyMode = mode
                    selectedPrivacyContacts = peers.indices.filter { checked[it] }.map { peers[it].key }
                    binding.tvPrivacyText.text = if (mode == "EXCEPT") {
                        "Except (${selectedPrivacyContacts.size}) ▼"
                    } else {
                        "Only (${selectedPrivacyContacts.size}) ▼"
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun buildBackgroundSwatches() {
        val density = resources.displayMetrics.density
        val size = (38 * density).toInt()
        val gap = (10 * density).toInt()

        binding.bgSwatchesRow.removeAllViews()
        bgPresets.forEachIndexed { idx, preset ->
            val card = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (idx < bgPresets.lastIndex) marginEnd = gap
                }
                contentDescription = "${preset.label} background"
                setOnClickListener { applyBackgroundPreset(idx) }
            }

            val fillView = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                if (preset.isGradient) {
                    setBackgroundResource(R.drawable.bg_swatch_gradient)
                } else {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(preset.hex))
                        setStroke(
                            if (idx == bgPresetIndex) (2.5f * density).toInt() else (1 * density).toInt(),
                            if (idx == bgPresetIndex) {
                                if (preset.hex == "#FFFFFF") Color.BLACK else Color.WHITE
                            } else Color.parseColor("#55FFFFFF")
                        )
                    }
                }
            }
            card.addView(fillView)

            if (idx == bgPresetIndex) {
                val check = ImageView(this).apply {
                    val sz = (18 * density).toInt()
                    layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER)
                    setImageResource(R.drawable.ic_check_24)
                    setColorFilter(if (preset.hex == "#FFFFFF") Color.BLACK else Color.WHITE)
                }
                card.addView(check)
            }
            binding.bgSwatchesRow.addView(card)
        }
    }

    private fun applyBackgroundPreset(idx: Int) {
        bgPresetIndex = idx
        val preset = bgPresets[idx]
        bgColorHex = preset.hex
        if (mediaType == "TEXT") {
            if (preset.isGradient) {
                binding.statusCanvas.setBackgroundResource(R.drawable.bg_status_canvas_gradient)
                if (textColorHex == "#000000") applyTextColor("#FFFFFF")
            } else {
                binding.statusCanvas.setBackgroundColor(Color.parseColor(preset.hex))
                if (preset.hex == "#FFFFFF") {
                    applyTextColor("#000000")
                } else if (textColorHex == "#000000") {
                    applyTextColor("#FFFFFF")
                }
            }
        }
        buildBackgroundSwatches()
    }

    private fun applyFontStyle(idx: Int) {
        fontIndex = idx
        val tf = when (idx) {
            1 -> Typeface.SERIF
            2 -> Typeface.MONOSPACE
            3 -> Typeface.create("cursive", Typeface.BOLD)
            else -> Typeface.DEFAULT_BOLD
        }
        binding.etTextStatusBody.typeface = tf
        binding.tvDraggableOverlay.typeface = tf

        val pills = listOf(binding.fontBold, binding.fontSerif, binding.fontMono, binding.fontHandwritten)
        pills.forEachIndexed { i, tv ->
            if (i == idx) {
                tv.setBackgroundResource(R.drawable.bg_white_button_28)
                tv.setTextColor(ContextCompat.getColor(this, R.color.ozara_black))
            } else {
                tv.setBackgroundResource(R.drawable.bg_glass_pill_20)
                tv.setTextColor(ContextCompat.getColor(this, R.color.ozara_white))
            }
        }
    }

    private fun applyPhotoFilter(mode: String) {
        filterMode = mode
        val cm = ColorMatrix()
        when (mode) {
            "BW" -> cm.setSaturation(0f)
            "BRIGHT" -> cm.set(
                floatArrayOf(
                    1.2f, 0f, 0f, 0f, 20f,
                    0f, 1.2f, 0f, 0f, 20f,
                    0f, 0f, 1.2f, 0f, 20f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            "BLUE" -> cm.set(
                floatArrayOf(
                    0.9f, 0f, 0f, 0f, 0f,
                    0f, 1.0f, 0f, 0f, 10f,
                    0f, 0f, 1.25f, 0f, 28f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        binding.imagePreview.colorFilter = if (mode == "NORMAL") null else ColorMatrixColorFilter(cm)

        val chips = listOf(
            binding.filterNormal to "NORMAL",
            binding.filterBright to "BRIGHT",
            binding.filterBw to "BW",
            binding.filterBlue to "BLUE"
        )
        chips.forEach { (view, key) ->
            val selected = key == mode
            view.setBackgroundResource(if (selected) R.drawable.bg_white_button_28 else R.drawable.bg_glass_pill_20)
            view.setTextColor(ContextCompat.getColor(this, if (selected) R.color.ozara_black else R.color.ozara_white))
        }
    }

    private fun setupColorDots() {
        val density = resources.displayMetrics.density
        val dots = listOf(
            binding.colorDotWhite to "#FFFFFF",
            binding.colorDotBlack to "#000000",
            binding.colorDotYellow to "#FFC107",
            binding.colorDotRed to "#FF3B4E",
            binding.colorDotGreen to "#34C759"
        )
        dots.forEach { (view, hex) ->
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(hex))
                val strokeColor = if (hex == textColorHex) Color.parseColor("#25D366") else Color.parseColor("#77FFFFFF")
                val strokeW = if (hex == textColorHex) (2.5f * density).toInt() else (1 * density).toInt()
                setStroke(strokeW, strokeColor)
            }
            view.setOnClickListener { applyTextColor(hex) }
        }
    }

    private fun applyTextColor(hex: String) {
        textColorHex = hex
        val parsed = Color.parseColor(hex)
        binding.etTextStatusBody.setTextColor(parsed)
        binding.etTextStatusBody.setHintTextColor(
            if (hex == "#FFFFFF") Color.parseColor("#B3FFFFFF")
            else Color.argb(170, Color.red(parsed), Color.green(parsed), Color.blue(parsed))
        )
        binding.tvDraggableOverlay.setTextColor(parsed)
        setupColorDots()
    }

    private fun showQuickEmojiPicker() {
        val emojis = arrayOf("🔥", "❤️", "😂", "🙌", "🎉", "🎵", "✨", "💯", "💜", "😍", "🙏", "😎")
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Add Emoji")
            .setItems(emojis) { _, idx ->
                val e = emojis[idx]
                if (mediaType == "TEXT") {
                    val cur = binding.etTextStatusBody.text?.toString().orEmpty()
                    binding.etTextStatusBody.setText("$cur$e")
                    binding.etTextStatusBody.setSelection(binding.etTextStatusBody.text.length)
                } else {
                    val cur = binding.etCaptionInput.text?.toString().orEmpty()
                    binding.etCaptionInput.setText("$cur$e")
                    binding.etCaptionInput.setSelection(binding.etCaptionInput.text.length)
                }
            }
            .show()
    }

    private fun loadVideoMetadata(uri: Uri) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(this, uri)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 28000L
            val sec = (durMs / 1000L).toInt().coerceIn(5, 60)
            trimMaxSeconds = sec
            binding.seekVideoTrim.progress = sec
            binding.tvTrimRange.text = "0s - ${sec}s"
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun updateModeUi() {
        val uri = selectedUri
        val isText = mediaType == "TEXT"
        val isPhoto = mediaType == "IMAGE"
        val isVideo = mediaType == "VIDEO"
        val hasMedia = uri != null && !isText

        // Update segmented mode tabs
        binding.tabModeText.setBackgroundResource(if (isText) R.drawable.bg_white_button_28 else 0)
        binding.tabModeText.setTextColor(ContextCompat.getColor(this, if (isText) R.color.ozara_black else R.color.ozara_white))

        binding.tabModePhoto.setBackgroundResource(if (isPhoto) R.drawable.bg_white_button_28 else 0)
        binding.tvTabPhoto.setTextColor(ContextCompat.getColor(this, if (isPhoto) R.color.ozara_black else R.color.ozara_white))
        binding.icTabPhoto.setColorFilter(ContextCompat.getColor(this, if (isPhoto) R.color.ozara_black else R.color.ozara_white))

        binding.tabModeVideo.setBackgroundResource(if (isVideo) R.drawable.bg_white_button_28 else 0)
        binding.tvTabVideo.setTextColor(ContextCompat.getColor(this, if (isVideo) R.color.ozara_black else R.color.ozara_white))
        binding.icTabVideo.setColorFilter(ContextCompat.getColor(this, if (isVideo) R.color.ozara_black else R.color.ozara_white))

        // Top bar context tools
        binding.btnTopPalette.visibility = if (isText) View.VISIBLE else View.GONE
        binding.btnTopTrim.visibility = if (isVideo && hasMedia) View.VISIBLE else View.GONE
        binding.btnTopMute.visibility = if (isVideo && hasMedia) View.VISIBLE else View.GONE

        // Scrims
        binding.mediaTopScrim.visibility = if (hasMedia) View.VISIBLE else View.GONE
        binding.mediaBottomScrim.visibility = if (hasMedia) View.VISIBLE else View.GONE

        if (isText) {
            previewPlayer?.release()
            previewPlayer = null
            applyBackgroundPreset(bgPresetIndex)
            binding.centerInputContainer.visibility = View.VISIBLE
            binding.textToolsContainer.visibility = View.VISIBLE
            binding.mediaEmptyCard.visibility = View.GONE
            binding.mediaToolsContainer.visibility = View.GONE
            binding.imagePreview.visibility = View.GONE
            binding.videoPreviewPlayer.visibility = View.GONE
            binding.tvDraggableOverlay.visibility = View.GONE
            binding.tvCreatorTimerHd.text = "TEXT STATUS • $activeStatusCount/${OzaraRepository.MAX_ACTIVE_STATUSES_24H}"
            bindAttachedMusicUi()
            return
        }

        // Media Mode
        binding.statusCanvas.setBackgroundColor(Color.parseColor("#0B0E14"))
        binding.centerInputContainer.visibility = View.GONE
        binding.textToolsContainer.visibility = View.GONE

        if (!hasMedia) {
            previewPlayer?.release()
            previewPlayer = null
            binding.imagePreview.visibility = View.GONE
            binding.videoPreviewPlayer.visibility = View.GONE
            binding.mediaToolsContainer.visibility = View.GONE
            binding.mediaEmptyCard.visibility = View.VISIBLE
            if (isVideo) {
                binding.ivMediaEmptyIcon.setImageResource(R.drawable.ic_videocam_24)
                binding.tvMediaEmptyTitle.text = "Select a Video for your Status"
                binding.tvMediaEmptySubtitle.text = "Pick from your gallery or record a crisp video clip (up to 60s)."
                binding.btnCaptureWithCamera.text = "Record Video"
                binding.tvCreatorTimerHd.text = "VIDEO STATUS • $activeStatusCount/${OzaraRepository.MAX_ACTIVE_STATUSES_24H}"
            } else {
                binding.ivMediaEmptyIcon.setImageResource(R.drawable.ic_camera_24)
                binding.tvMediaEmptyTitle.text = "Select a Photo for your Status"
                binding.tvMediaEmptySubtitle.text = "Pick a photo from your gallery or capture one with your camera."
                binding.btnCaptureWithCamera.text = "Take Photo"
                binding.tvCreatorTimerHd.text = "PHOTO STATUS • $activeStatusCount/${OzaraRepository.MAX_ACTIVE_STATUSES_24H}"
            }
            bindAttachedMusicUi()
            return
        }

        binding.mediaEmptyCard.visibility = View.GONE
        binding.mediaToolsContainer.visibility = View.VISIBLE

        if (isVideo && uri != null) {
            binding.imagePreview.visibility = View.GONE
            binding.photoFilterStrip.visibility = View.GONE
            binding.videoPreviewPlayer.visibility = View.VISIBLE
            binding.tvCreatorTimerHd.text = "VIDEO • 00:${trimMaxSeconds.toString().padStart(2, '0')} • $activeStatusCount/${OzaraRepository.MAX_ACTIVE_STATUSES_24H}"
            previewPlayer?.release()
            previewPlayer = ExoPlayer.Builder(this).build().also { player ->
                binding.videoPreviewPlayer.player = player
                player.setMediaItem(MediaItem.fromUri(uri))
                player.repeatMode = ExoPlayer.REPEAT_MODE_ALL
                player.volume = if (isMutedVideo) 0f else (videoVolumePct / 100f)
                player.prepare()
                player.play()
            }
        } else if (uri != null) {
            previewPlayer?.release()
            previewPlayer = null
            binding.videoPreviewPlayer.visibility = View.GONE
            binding.videoTrimBar.visibility = View.GONE
            binding.photoFilterStrip.visibility = View.VISIBLE
            binding.imagePreview.visibility = View.VISIBLE
            binding.tvCreatorTimerHd.text = "PHOTO • HD • $activeStatusCount/${OzaraRepository.MAX_ACTIVE_STATUSES_24H}"
            binding.imagePreview.setImageURI(uri)
            applyPhotoFilter(filterMode)
        }
        bindAttachedMusicUi()
    }

    private fun bindAttachedMusicUi() {
        val song = selectedSong
        if (song == null) {
            binding.musicAttachedCard.visibility = View.GONE
            binding.btnAddMusicStatus.text = "🎵 Music"
            return
        }
        binding.musicAttachedCard.visibility = View.VISIBLE
        binding.btnAddMusicStatus.text = "🎵 ${song.title.take(12)}"
        binding.tvAttachedSongTitle.text = "${song.artist} • ${song.title}"
        binding.tvMusicTrimLabel.text = "Clip: ${songStartSec}s-${songStartSec + 15}s"
        binding.tvMusicVolumeLabel.text = "Music: $musicVolumePct%"
        binding.tvVideoVolumeLabel.text = "Video: $videoVolumePct%"
        binding.rowVideoVolumeMix.visibility = if (mediaType == "VIDEO") View.VISIBLE else View.GONE
        if (song.artworkUrl.isNotBlank()) {
            coil.Coil.imageLoader(this).let { loader ->
                val req = coil.request.ImageRequest.Builder(this)
                    .data(song.artworkUrl)
                    .target(binding.ivAttachedCover)
                    .error(R.drawable.emblem_tv_music)
                    .build()
                loader.enqueue(req)
            }
        }
    }

    private fun setPostingState(posting: Boolean) {
        isPosting = posting
        binding.uploadingStatusOverlay.visibility = if (posting) View.VISIBLE else View.GONE
        binding.btnPostStatus.isEnabled = !posting
        binding.btnPostStatusContainer.isEnabled = !posting
    }

    private fun postNow() {
        if (isPosting || hasPostedSuccessfully) return
        val tapNow = SystemClock.elapsedRealtime()
        if (tapNow - lastPostTapMs < 700L) return
        lastPostTapMs = tapNow

        val caption = if (mediaType == "TEXT") {
            binding.etTextStatusBody.text?.toString().orEmpty().trim()
        } else {
            binding.etCaptionInput.text?.toString().orEmpty().trim()
        }
        if (mediaType == "TEXT" && caption.isBlank() && selectedSong == null) {
            OzaraUiUtils.showToast(this, "Type a status update or switch to Photo / Video")
            return
        }
        if (mediaType != "TEXT" && selectedUri == null) {
            OzaraUiUtils.showToast(this, "Choose a ${if (mediaType == "VIDEO") "video" else "photo"} first")
            launchGalleryPicker(isVideo = (mediaType == "VIDEO"))
            return
        }
        val song = selectedSong
        setPostingState(true)
        lifecycleScope.launch {
            val quota = OzaraRepository.checkStatusUploadQuota(
                context = this@StatusCreatorActivity,
                caption = caption,
                mediaType = mediaType,
                hasMediaUri = selectedUri != null
            )
            activeStatusCount = quota.activeCount
            if (!quota.allowed) {
                setPostingState(false)
                updateQuotaLabelSuffix()
                val dialog = AlertDialog.Builder(this@StatusCreatorActivity, R.style.OzaraAlertDialogTheme)
                    .setTitle("Status Upload Control")
                    .setMessage(quota.blockReason)
                    .setNegativeButton("OK", null)
                if (quota.activeCount >= quota.maxCount) {
                    dialog.setPositiveButton("Delete Oldest") { _, _ ->
                        lifecycleScope.launch {
                            val deleted = OzaraRepository.deleteMyOldestStatus(this@StatusCreatorActivity)
                            if (deleted) {
                                refreshStatusQuotaBadge()
                                OzaraUiUtils.showToast(this@StatusCreatorActivity, "Oldest status removed — tap Send when ready")
                            }
                        }
                    }
                }
                dialog.show()
                return@launch
            }

            val result = runCatching {
                OzaraRepository.postStatus(
                    context = this@StatusCreatorActivity,
                    caption = caption,
                    mediaType = mediaType,
                    mediaUri = selectedUri,
                    bgColorHex = bgColorHex,
                    filterMode = if (mediaType == "IMAGE") filterMode else "NORMAL",
                    overlayText = binding.tvDraggableOverlay.text?.toString().orEmpty(),
                    overlayColorHex = textColorHex,
                    trimStartMs = 0L,
                    trimEndMs = trimMaxSeconds * 1000L,
                    isMutedVideo = isMutedVideo,
                    privacyMode = privacyMode,
                    songTitle = song?.title.orEmpty(),
                    songArtist = song?.artist.orEmpty(),
                    songPreviewUrl = song?.previewUrl.orEmpty(),
                    songArtworkUrl = song?.artworkUrl.orEmpty(),
                    songTrackId = song?.trackId.orEmpty(),
                    songStartMs = songStartSec * 1000L,
                    musicVolume = musicVolumePct,
                    videoVolume = videoVolumePct
                )
            }.getOrNull()
            if (result != null) {
                hasPostedSuccessfully = true
                binding.uploadingStatusOverlay.visibility = View.GONE
                OzaraUiUtils.showToast(
                    this@StatusCreatorActivity,
                    "Status posted (${(activeStatusCount + 1).coerceAtMost(OzaraRepository.MAX_ACTIVE_STATUSES_24H)}/${OzaraRepository.MAX_ACTIVE_STATUSES_24H} active)"
                )
                finish()
            } else {
                setPostingState(false)
                OzaraUiUtils.showToast(this@StatusCreatorActivity, "Upload blocked or failed — please wait and try again.")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        previewPlayer?.release()
        previewPlayer = null
    }

    companion object {
        const val EXTRA_INITIAL_MODE = "extra_initial_mode"
    }
}
