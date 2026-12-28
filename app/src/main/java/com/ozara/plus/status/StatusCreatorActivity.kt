package com.ozara.plus.status

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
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
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.example.R
import com.example.databinding.ActivityStatusCreatorBinding
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.launch

class StatusCreatorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStatusCreatorBinding
    private var mediaType: String = "TEXT"
    private var selectedUri: Uri? = null
    private var bgPresetIndex: Int = 0
    private var bgColorHex: String = "#2A68FF"
    private var textColorHex: String = "#FFFFFF"
    private var fontIndex: Int = 0
    private var privacyMode: String = "MY_CONTACTS"
    private var isMutedVideo: Boolean = false
    private var trimMaxSeconds: Int = 28
    private var previewPlayer: ExoPlayer? = null
    private var selectedSong: StatusSongResult? = null
    private var songStartSec: Int = 0
    private var musicVolumePct: Int = 80
    private var videoVolumePct: Int = 100

    private data class BgPreset(val hex: String, val label: String, val isGradient: Boolean = false)

    private val bgPresets = listOf(
        BgPreset("#2A68FF", "Gradient", isGradient = true),
        BgPreset("#FF7A18", "Sunset Orange"),
        BgPreset("#1B5E20", "Forest Green"),
        BgPreset("#000000", "Midnight Black"),
        BgPreset("#FF3B8A", "Neon Pink"),
        BgPreset("#FFFFFF", "Pure White")
    )

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            selectedUri = uri
            val mime = contentResolver.getType(uri).orEmpty()
            mediaType = if (mime.startsWith("video")) "VIDEO" else "IMAGE"
            if (mediaType == "VIDEO") {
                loadVideoThumb(uri)
            }
            updateModeUi()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStatusCreatorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val initial = intent.getStringExtra(EXTRA_INITIAL_MODE).orEmpty()
        mediaType = if (initial == "VIDEO" || initial == "IMAGE") initial else "TEXT"

        binding.btnCloseCreator.setOnClickListener { finish() }

        // Top Bar & Frosted Panel Quick Tools
        val emojiAction = View.OnClickListener { showQuickEmojiPicker() }
        val fontCycleAction = View.OnClickListener { applyFontStyle((fontIndex + 1) % 4) }
        val paletteCycleAction = View.OnClickListener { applyBackgroundPreset((bgPresetIndex + 1) % bgPresets.size) }

        binding.btnTopEmoji.setOnClickListener(emojiAction)
        binding.btnPanelEmoji.setOnClickListener(emojiAction)
        binding.btnTopFont.setOnClickListener(fontCycleAction)
        binding.btnPanelFont.setOnClickListener(fontCycleAction)
        binding.btnTopPalette.setOnClickListener(paletteCycleAction)
        binding.btnPanelPalette.setOnClickListener(paletteCycleAction)

        // Live 700-char counter
        binding.etTextStatusBody.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val len = s?.length ?: 0
                val left = (700 - len).coerceAtLeast(0)
                binding.tvStatusCharCount.text = if (len == 0) {
                    "Tap to type • 700 chars left"
                } else {
                    "$len / 700 • $left chars left"
                }
            }
        })

        // Mode Tabs (inline Text | Photo | Video)
        binding.tabModeText.setOnClickListener {
            mediaType = "TEXT"
            selectedUri = null
            updateModeUi()
        }
        binding.tabModePhoto.setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        binding.tabModeVideo.setOnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        // Video Row controls
        val addVideoAction = View.OnClickListener {
            pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        binding.btnAddVideo.setOnClickListener(addVideoAction)
        binding.videoMiniPreviewBox.setOnClickListener(addVideoAction)

        binding.btnTrimToggle.setOnClickListener {
            val showing = binding.videoTrimBar.visibility == View.VISIBLE
            binding.videoTrimBar.visibility = if (showing) View.GONE else View.VISIBLE
        }
        binding.seekVideoTrim.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                trimMaxSeconds = progress.coerceIn(5, 60)
                val formatted = "00:${trimMaxSeconds.toString().padStart(2, '0')}"
                binding.tvTrimRange.text = "0s - ${trimMaxSeconds}s"
                binding.tvVideoDurationHeader.text = "VIDEO • $formatted"
                if (mediaType == "VIDEO" && selectedUri != null) {
                    binding.tvCreatorTimerHd.text = "VIDEO STATUS • $formatted"
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.btnMuteVideoStatus.setOnClickListener {
            isMutedVideo = !isMutedVideo
            previewPlayer?.volume = if (isMutedVideo) 0f else 1f
            binding.tvMuteLabel.text = if (isMutedVideo) "Muted" else "Mute"
            binding.ivMuteIcon.setColorFilter(
                ContextCompat.getColor(
                    this,
                    if (isMutedVideo) R.color.ozara_error_red else R.color.ozara_white
                )
            )
        }

        // Draggable overlay touch
        var dX = 0f
        var dY = 0f
        binding.tvDraggableOverlay.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dX = v.x - event.rawX
                    dY = v.y - event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    v.animate().x(event.rawX + dX).y(event.rawY + dY).setDuration(0).start()
                }
            }
            true
        }

        // Font Style Pills
        binding.fontBold.setOnClickListener { applyFontStyle(0) }
        binding.fontSerif.setOnClickListener { applyFontStyle(1) }
        binding.fontMono.setOnClickListener { applyFontStyle(2) }
        binding.fontHandwritten.setOnClickListener { applyFontStyle(3) }

        // Text Color Dots
        setupColorDots()
        // Background Swatches
        buildBackgroundSwatches()

        // Privacy Pill
        binding.btnPrivacy.setOnClickListener {
            val options = arrayOf("My Contacts • 24h", "My Contacts Except... • 24h", "Only Share With... • 24h")
            val keys = arrayOf("MY_CONTACTS", "EXCEPT", "ONLY_SHARE")
            AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                .setTitle("Status Privacy")
                .setItems(options) { _, idx ->
                    privacyMode = keys[idx]
                    binding.tvPrivacyText.text = "${options[idx]} ▼"
                }
                .show()
        }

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

        // Send Status
        binding.btnPostStatus.setOnClickListener { postNow() }
        binding.btnPostStatusContainer.setOnClickListener { postNow() }

        applyBackgroundPreset(0)
        applyFontStyle(0)
        applyTextColor("#FFFFFF")
        updateModeUi()

        if ((initial == "VIDEO" || initial == "IMAGE") && selectedUri == null) {
            val pickerType = if (initial == "VIDEO") {
                ActivityResultContracts.PickVisualMedia.VideoOnly
            } else {
                ActivityResultContracts.PickVisualMedia.ImageOnly
            }
            pickMedia.launch(PickVisualMediaRequest(pickerType))
        }
    }

    private fun buildBackgroundSwatches() {
        val density = resources.displayMetrics.density
        val w = (48 * density).toInt()
        val h = (64 * density).toInt()
        val gap = (12 * density).toInt()
        val radius = 12 * density

        binding.bgSwatchesRow.removeAllViews()
        bgPresets.forEachIndexed { idx, preset ->
            val card = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(w, h).apply {
                    if (idx < bgPresets.lastIndex) marginEnd = gap
                }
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
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radius
                        setColor(Color.parseColor(preset.hex))
                        if (idx == bgPresetIndex) {
                            setStroke((2 * density).toInt(), Color.WHITE)
                        } else if (preset.hex == "#000000" || preset.hex == "#FFFFFF") {
                            setStroke((1 * density).toInt(), Color.parseColor("#44FFFFFF"))
                        }
                    }
                }
            }
            card.addView(fillView)

            if (idx == bgPresetIndex) {
                val borderOverlay = View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radius
                        setColor(Color.TRANSPARENT)
                        setStroke((2 * density).toInt(), if (preset.hex == "#FFFFFF") Color.BLACK else Color.WHITE)
                    }
                }
                val check = ImageView(this).apply {
                    val sz = (20 * density).toInt()
                    layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.CENTER)
                    setImageResource(R.drawable.ic_check_24)
                    setColorFilter(if (preset.hex == "#FFFFFF") Color.BLACK else Color.WHITE)
                }
                card.addView(borderOverlay)
                card.addView(check)
            }
            binding.bgSwatchesRow.addView(card)
        }
    }

    private fun applyBackgroundPreset(idx: Int) {
        bgPresetIndex = idx
        val preset = bgPresets[idx]
        bgColorHex = preset.hex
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
                val strokeColor = if (hex == textColorHex) Color.parseColor("#2A68FF") else Color.parseColor("#66FFFFFF")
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
            if (hex == "#FFFFFF") Color.parseColor("#B3FFFFFF") else Color.argb(170, Color.red(parsed), Color.green(parsed), Color.blue(parsed))
        )
        binding.tvDraggableOverlay.setTextColor(parsed)
        setupColorDots()
    }

    private fun showQuickEmojiPicker() {
        val emojis = arrayOf("💜", "🔮", "👾", "🦄", "🍇", "🪻", "🔥", "❤️", "😂", "🙌", "🎉", "🎵", "✨", "💯")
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

    private fun loadVideoThumb(uri: Uri) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(this, uri)
            val frame = retriever.getFrameAtTime(0)
            val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 28000L
            retriever.release()
            if (frame != null) {
                binding.ivVideoMiniThumb.setImageBitmap(frame)
            }
            val sec = (durMs / 1000L).toInt().coerceIn(5, 60)
            trimMaxSeconds = sec
            binding.seekVideoTrim.progress = sec
            binding.tvVideoDurationHeader.text = "VIDEO • 00:${sec.toString().padStart(2, '0')}"
            binding.tvTrimRange.text = "0s - ${sec}s"
        }
    }

    private fun updateModeUi() {
        val uri = selectedUri
        val isText = uri == null || mediaType == "TEXT"

        // Update inline mode tabs highlight
        binding.tabModeText.setBackgroundResource(if (isText) R.drawable.bg_white_button_28 else R.drawable.bg_glass_pill_20)
        binding.tabModeText.setTextColor(ContextCompat.getColor(this, if (isText) R.color.ozara_black else R.color.ozara_white))

        val isPhoto = !isText && mediaType == "IMAGE"
        binding.tabModePhoto.setBackgroundResource(if (isPhoto) R.drawable.bg_white_button_28 else R.drawable.bg_glass_pill_20)
        binding.tvTabPhoto.setTextColor(ContextCompat.getColor(this, if (isPhoto) R.color.ozara_black else R.color.ozara_white))
        binding.icTabPhoto.setColorFilter(ContextCompat.getColor(this, if (isPhoto) R.color.ozara_black else R.color.ozara_white))

        val isVideo = !isText && mediaType == "VIDEO"
        binding.tabModeVideo.setBackgroundResource(if (isVideo) R.drawable.bg_white_button_28 else R.drawable.bg_glass_pill_20)
        binding.tvTabVideo.setTextColor(ContextCompat.getColor(this, if (isVideo) R.color.ozara_black else R.color.ozara_white))
        binding.icTabVideo.setColorFilter(ContextCompat.getColor(this, if (isVideo) R.color.ozara_black else R.color.ozara_white))

        if (isText) {
            previewPlayer?.release()
            previewPlayer = null
            binding.centerInputContainer.visibility = View.VISIBLE
            binding.etCaptionInput.visibility = View.GONE
            binding.imagePreview.visibility = View.GONE
            binding.videoPreviewPlayer.visibility = View.GONE
            binding.tvCreatorTimerHd.text = "TEXT STATUS • HD"
            return
        }

        binding.centerInputContainer.visibility = View.GONE
        binding.etCaptionInput.visibility = View.VISIBLE
        if (isVideo && uri != null) {
            binding.imagePreview.visibility = View.GONE
            binding.videoPreviewPlayer.visibility = View.VISIBLE
            binding.tvCreatorTimerHd.text = "VIDEO STATUS • 00:${trimMaxSeconds.toString().padStart(2, '0')}"
            previewPlayer?.release()
            previewPlayer = ExoPlayer.Builder(this).build().also { player ->
                binding.videoPreviewPlayer.player = player
                player.setMediaItem(MediaItem.fromUri(uri))
                player.repeatMode = ExoPlayer.REPEAT_MODE_ALL
                player.volume = if (isMutedVideo) 0f else 1f
                player.prepare()
                player.play()
            }
        } else if (uri != null) {
            previewPlayer?.release()
            previewPlayer = null
            binding.videoPreviewPlayer.visibility = View.GONE
            binding.imagePreview.visibility = View.VISIBLE
            binding.tvCreatorTimerHd.text = "PHOTO STATUS • HD"
            binding.imagePreview.setImageURI(uri)
        }
        bindAttachedMusicUi()
    }

    private fun bindAttachedMusicUi() {
        val song = selectedSong
        if (song == null) {
            binding.musicAttachedCard.visibility = View.GONE
            binding.btnAddMusicStatus.text = "🎵 Add Music"
            return
        }
        binding.musicAttachedCard.visibility = View.VISIBLE
        binding.btnAddMusicStatus.text = "🎵 Change"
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

    private fun postNow() {
        val caption = if (mediaType == "TEXT") {
            binding.etTextStatusBody.text?.toString().orEmpty().trim()
        } else {
            binding.etCaptionInput.text?.toString().orEmpty().trim()
        }
        if (mediaType == "TEXT" && caption.isBlank() && selectedSong == null) {
            OzaraUiUtils.showToast(this, "Type a status or pick a photo/video/song")
            return
        }
        val song = selectedSong
        lifecycleScope.launch {
            OzaraRepository.postStatus(
                context = this@StatusCreatorActivity,
                caption = caption,
                mediaType = mediaType,
                mediaUri = selectedUri,
                bgColorHex = bgColorHex,
                filterMode = "NORMAL",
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
            OzaraUiUtils.showToast(this@StatusCreatorActivity, "Status posted (24h auto-expiry)")
            finish()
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
