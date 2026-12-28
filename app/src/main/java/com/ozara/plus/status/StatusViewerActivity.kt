package com.ozara.plus.status

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.example.R
import com.example.databinding.ActivityStatusViewerBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.ozara.plus.ai.OzaAiRepository
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.database.StatusEntity
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Locale

class StatusViewerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStatusViewerBinding
    private var userStatuses: List<StatusEntity> = emptyList()
    private var currentIndex: Int = 0
    private var currentStatus: StatusEntity? = null
    private var statusPlayer: ExoPlayer? = null
    private var progressJob: Job? = null
    private var isPaused: Boolean = false
    private var isMuted: Boolean = false
    private var showingTranslation: Boolean = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStatusViewerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val statusId = intent.getStringExtra(EXTRA_STATUS_ID).orEmpty()
        if (statusId.isBlank()) {
            finish()
            return
        }

        binding.btnCloseViewer.applyOzaraTapAnim { dismissWithShrink() }

        // Tap left 35% = Previous, Tap right 65% = Next, Hold = Pause, Swipe Down = Close shrink
        var downX = 0f
        var downY = 0f
        var downMs = 0L
        val dismissThresholdPx = 110f * resources.displayMetrics.density

        binding.viewerCanvas.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    downMs = System.currentTimeMillis()
                    isPaused = true
                    statusPlayer?.pause()
                    if (com.ozara.plus.audio.OzaraGlobalAudioManager.state.value.isPlaying) {
                        com.ozara.plus.audio.OzaraGlobalAudioManager.togglePlayPause()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - downY).coerceAtLeast(0f)
                    if (dy > 16f) {
                        val frac = (dy / (v.height.coerceAtLeast(1) * 0.65f)).coerceIn(0f, 1f)
                        binding.viewerCanvas.translationY = dy
                        val scale = 1f - 0.14f * frac
                        binding.viewerCanvas.scaleX = scale
                        binding.viewerCanvas.scaleY = scale
                        binding.viewerCanvas.alpha = 1f - 0.35f * frac
                    }
                }
                MotionEvent.ACTION_UP -> {
                    isPaused = false
                    val dy = event.rawY - downY
                    val dx = kotlin.math.abs(event.rawX - downX)
                    val elapsed = System.currentTimeMillis() - downMs
                    if (dy > dismissThresholdPx) {
                        dismissWithShrink()
                        return@setOnTouchListener true
                    }
                    binding.viewerCanvas.animate()
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(160L)
                        .start()
                    statusPlayer?.play()
                    val stAudio = com.ozara.plus.audio.OzaraGlobalAudioManager.state.value
                    if (stAudio.isVisible && !stAudio.isPlaying && currentStatus?.songPreviewUrl?.isNotBlank() == true) {
                        com.ozara.plus.audio.OzaraGlobalAudioManager.togglePlayPause()
                    }

                    if (elapsed < 260L && dx < 36f && dy < 36f) {
                        val isLeft = event.x < (v.width * 0.35f)
                        if (isLeft) prevStatus() else nextStatus()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    isPaused = false
                    binding.viewerCanvas.animate().translationY(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(150L).start()
                    statusPlayer?.play()
                }
            }
            true
        }

        lifecycleScope.launch {
            val db = OzaraDatabase.getInstance(this@StatusViewerActivity)
            val requested = db.statusDao().getById(statusId)
            if (requested == null) {
                finish()
                return@launch
            }
            val list = db.statusDao().getAllActiveSync()
                .filter { it.userId == requested.userId }
                .sortedBy { it.createdAtMs }
            userStatuses = if (list.isNotEmpty()) list else listOf(requested)
            currentIndex = userStatuses.indexOfFirst { it.id == requested.id }.coerceAtLeast(0)
            showIndex(currentIndex, slideDir = 0)
        }

        binding.btnViewerMute.setOnClickListener {
            isMuted = !isMuted
            statusPlayer?.volume = if (isMuted) 0f else 1f
            val musicVol = if (isMuted) 0f else (currentStatus?.musicVolume?.coerceIn(0, 100)?.div(100f) ?: 1f)
            com.ozara.plus.audio.OzaraGlobalAudioManager.setVolume(musicVol)
            binding.btnViewerMute.setImageResource(if (isMuted) R.drawable.ic_mute_16 else R.drawable.ic_volume_24)
            OzaraUiUtils.showToast(this, if (isMuted) "Muted" else "Sound on")
        }

        binding.tvViewerTranslate.setOnClickListener {
            val st = currentStatus ?: return@setOnClickListener
            val original = st.caption.ifBlank { st.overlayText }
            if (original.isBlank()) return@setOnClickListener
            showingTranslation = !showingTranslation
            if (showingTranslation) {
                binding.tvViewerTranslate.text = "Translating..."
                val targetLang = resolveTargetLanguageName()
                lifecycleScope.launch {
                    val translated = OzaAiRepository.translateText(original, targetLang)
                    if (translated != null) {
                        if (st.mediaType == "TEXT") {
                            binding.tvTextStatusCenter.text = translated
                        } else {
                            binding.tvViewerCaption.text = translated
                        }
                        binding.tvViewerTranslate.text = "Show Original"
                    } else {
                        showingTranslation = false
                        binding.tvViewerTranslate.text = getString(R.string.see_translation)
                        OzaraUiUtils.showToast(
                            this@StatusViewerActivity,
                            "Translation unavailable offline"
                        )
                    }
                }
            } else {
                if (st.mediaType == "TEXT") {
                    binding.tvTextStatusCenter.text = st.caption
                } else {
                    binding.tvViewerCaption.text = st.caption
                }
                binding.tvViewerTranslate.text = getString(R.string.see_translation)
            }
        }

        binding.btnViewerMore.setOnClickListener { anchor ->
            val st = currentStatus ?: return@setOnClickListener
            val popup = PopupMenu(this, anchor)
            popup.menu.add(0, 1, 0, "Copy Caption")
            popup.menu.add(0, 2, 1, "Viewers (${st.viewsCount})")
            popup.menu.add(0, 3, 2, "Delete Status")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("OZARA Status", st.caption.ifBlank { st.overlayText }))
                        OzaraUiUtils.showToast(this, "Caption copied")
                    }
                    2 -> showViewersSheet()
                    3 -> {
                        lifecycleScope.launch {
                            OzaraDatabase.getInstance(this@StatusViewerActivity).statusDao().deleteById(st.id)
                            val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
                            if (myUid == st.userId) {
                                runCatching {
                                    OzaraFirebase.firestore(this@StatusViewerActivity)
                                        .collection("statuses").document(st.id)
                                        .delete().await()
                                }
                            }
                            OzaraUiUtils.showToast(this@StatusViewerActivity, "Status deleted")
                            finish()
                        }
                    }
                }
                true
            }
            popup.show()
        }

        binding.btnHeartStatus.setOnClickListener {
            val st = currentStatus ?: return@setOnClickListener
            lifecycleScope.launch {
                val liked = !st.isLiked
                OzaraDatabase.getInstance(this@StatusViewerActivity).statusDao().toggleLike(st.id, liked)
                currentStatus = st.copy(isLiked = liked)
                applyHeartTint(liked)
                val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
                if (myUid.isNotBlank()) {
                    runCatching {
                        val fs = OzaraFirebase.firestore(this@StatusViewerActivity)
                        fs.collection("statuses").document(st.id).update(
                            mapOf(
                                "likedByUids" to if (liked) FieldValue.arrayUnion(myUid) else FieldValue.arrayRemove(myUid),
                                "likeCount" to FieldValue.increment(if (liked) 1L else -1L),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }
            }
        }

        listOf(
            binding.reactHeart to "❤️",
            binding.reactFire to "🔥",
            binding.reactClap to "👏",
            binding.reactLaugh to "😂"
        ).forEach { (view, emoji) ->
            view.setOnClickListener { sendStatusReply("Reacted $emoji") }
        }

        binding.btnSendStatusReply.setOnClickListener {
            val reply = binding.etStatusReply.text?.toString().orEmpty().trim()
            if (reply.isNotBlank()) {
                binding.etStatusReply.setText("")
                sendStatusReply(reply)
            }
        }

        binding.btnViewersSheet.setOnClickListener { showViewersSheet() }
    }

    private fun prevStatus() {
        if (currentIndex > 0) {
            currentIndex--
            showIndex(currentIndex, slideDir = -1)
        } else {
            showIndex(0, slideDir = 0)
        }
    }

    private fun nextStatus() {
        if (currentIndex < userStatuses.lastIndex) {
            currentIndex++
            showIndex(currentIndex, slideDir = 1)
        } else {
            dismissWithShrink()
        }
    }

    private fun showIndex(idx: Int, slideDir: Int) {
        val st = userStatuses.getOrNull(idx) ?: return
        currentStatus = st
        showingTranslation = false
        lifecycleScope.launch {
            OzaraDatabase.getInstance(this@StatusViewerActivity).statusDao().markViewed(st.id)
            val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
            if (myUid.isNotBlank() && myUid != st.userId) {
                runCatching {
                    OzaraFirebase.firestore(this@StatusViewerActivity)
                        .collection("statuses").document(st.id)
                        .update(
                            mapOf(
                                "viewerUids" to FieldValue.arrayUnion(myUid),
                                "viewerTimes.$myUid" to System.currentTimeMillis(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                }
            }
        }
        statusPlayer?.release()
        statusPlayer = null

        if (slideDir != 0) {
            val offset = slideDir * 44f * resources.displayMetrics.density
            binding.viewerCanvas.alpha = 0.7f
            binding.viewerCanvas.translationX = offset
            binding.viewerCanvas.animate().translationX(0f).alpha(1f).setDuration(190L).start()
        }
        renderStatus(st, idx, userStatuses.size)
    }

    private fun dismissWithShrink() {
        progressJob?.cancel()
        binding.viewerCanvas.animate()
            .translationY(160f * resources.displayMetrics.density)
            .scaleX(0.84f)
            .scaleY(0.84f)
            .alpha(0f)
            .setDuration(180L)
            .withEndAction {
                finish()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, R.anim.fade_out_fast)
            }
            .start()
    }

    private fun applyHeartTint(liked: Boolean) {
        binding.btnHeartStatus.setColorFilter(
            ContextCompat.getColor(
                this,
                if (liked) R.color.ozara_blue_primary else R.color.ozara_white
            )
        )
    }

    private fun sendStatusReply(reply: String) {
        val st = currentStatus ?: return
        lifecycleScope.launch {
            val targetChatId = "chat_status_${st.userId.take(16)}"
            val dao = OzaraDatabase.getInstance(this@StatusViewerActivity).chatDao()
            if (dao.getThread(targetChatId) == null) {
                dao.upsertThread(
                    ChatThreadEntity(
                        chatId = targetChatId,
                        peerUid = st.userId,
                        peerName = st.username,
                        peerHandle = "@${st.username.lowercase().replace(" ", "_")}",
                        lastMessage = reply,
                        isOnline = true
                    )
                )
            }
            OzaraRepository.sendChatMessage(
                context = this@StatusViewerActivity,
                chatId = targetChatId,
                text = reply,
                replyToId = st.id,
                replyToSender = st.username,
                replyToPreview = "Status: ${st.caption.ifBlank { st.mediaType }}"
            )
            OzaraUiUtils.showToast(this@StatusViewerActivity, "Reply sent to ${st.username}")
        }
    }

    private fun renderStatus(st: StatusEntity, index: Int, totalCount: Int) {
        binding.tvViewerName.text = st.username
        OzaraUiUtils.bindBlueTick(binding.ivViewerVerified, st.isVerified)
        binding.tvViewerTime.text = OzaraFormatters.formatTime(st.createdAtMs)
        binding.tvViewersCount.text = "${st.viewsCount} views"
        applyHeartTint(st.isLiked)
        OzaraUiUtils.bindAvatar(binding.imgViewerAvatar, binding.tvViewerInitial, st.username, st.userAvatarUrl)

        if (st.songPreviewUrl.isNotBlank()) {
            binding.badgeStatusMusic.visibility = View.VISIBLE
            val label = listOf(st.songArtist, st.songTitle).filter { it.isNotBlank() }.joinToString(" • ")
            binding.tvStatusMusicLabel.text = label.ifBlank { "Status Music" }
            binding.badgeStatusMusic.setOnClickListener {
                com.ozara.plus.audio.OzaraGlobalAudioManager.togglePlayPause()
            }
            com.ozara.plus.audio.OzaraGlobalAudioManager.play(
                trackId = "status_${st.id}",
                sourcePathOrUrl = st.songPreviewUrl,
                artist = st.songArtist.ifBlank { st.username },
                title = st.songTitle.ifBlank { "Status Music" },
                artworkUrl = st.songArtworkUrl,
                isVoiceNote = false,
                volume = (st.musicVolume.coerceIn(0, 100) / 100f),
                startAtMs = st.songStartMs.toInt().coerceAtLeast(0)
            )
        } else {
            binding.badgeStatusMusic.visibility = View.GONE
        }

        if (st.overlayText.isNotBlank()) {
            binding.tvOverlayRender.visibility = View.VISIBLE
            binding.tvOverlayRender.text = st.overlayText
            runCatching { binding.tvOverlayRender.setTextColor(Color.parseColor(st.overlayColorHex)) }
        } else {
            binding.tvOverlayRender.visibility = View.GONE
        }

        binding.viewerCanvas.setBackgroundColor(Color.BLACK)
        when (st.mediaType) {
            "VIDEO" -> {
                binding.statusVideoPlayer.visibility = View.VISIBLE
                binding.btnViewerMute.visibility = View.VISIBLE
                binding.statusImage.visibility = View.GONE
                binding.tvTextStatusCenter.visibility = View.GONE
                binding.tvViewerCaption.visibility = if (st.caption.isNotBlank()) View.VISIBLE else View.GONE
                binding.tvViewerCaption.text = st.caption
                isMuted = st.isMutedVideo
                binding.btnViewerMute.setImageResource(if (isMuted) R.drawable.ic_mute_16 else R.drawable.ic_volume_24)
                statusPlayer = ExoPlayer.Builder(this).build().also { p ->
                    binding.statusVideoPlayer.player = p
                    p.setMediaItem(MediaItem.fromUri(st.mediaLocalPath))
                    p.volume = if (isMuted) 0f else (st.videoVolume.coerceIn(0, 100) / 100f)
                    p.repeatMode = ExoPlayer.REPEAT_MODE_ALL
                    p.prepare()
                    p.play()
                }
            }
            "IMAGE" -> {
                binding.statusVideoPlayer.visibility = View.GONE
                binding.btnViewerMute.visibility = View.GONE
                binding.statusImage.visibility = View.VISIBLE
                binding.tvTextStatusCenter.visibility = View.GONE
                OzaraUiUtils.bindMediaImage(binding.statusImage, st.mediaLocalPath)
                binding.tvViewerCaption.visibility = if (st.caption.isNotBlank()) View.VISIBLE else View.GONE
                binding.tvViewerCaption.text = st.caption
            }
            else -> {
                binding.statusVideoPlayer.visibility = View.GONE
                binding.btnViewerMute.visibility = View.GONE
                binding.statusImage.visibility = View.GONE
                binding.tvViewerCaption.visibility = View.GONE
                binding.tvTextStatusCenter.visibility = View.VISIBLE
                binding.tvTextStatusCenter.text = st.caption
                runCatching { binding.viewerCanvas.setBackgroundColor(Color.parseColor(st.bgColorHex)) }
            }
        }

        val hasTranslatableText = st.caption.isNotBlank() || st.overlayText.isNotBlank()
        binding.tvViewerTranslate.visibility = if (hasTranslatableText) View.VISIBLE else View.GONE
        binding.tvViewerTranslate.text = getString(R.string.see_translation)

        // Top 2dp White Progress Bars (1 per status in sequence)
        binding.progressSegmentsRow.removeAllViews()
        val radiusPx = resources.displayMetrics.density * 1f
        val bars = mutableListOf<ProgressBar>()
        for (i in 0 until totalCount) {
            val track = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(Color.parseColor("#44FFFFFF"))
            }
            val fill = ClipDrawable(
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radiusPx
                    setColor(Color.WHITE)
                },
                Gravity.START,
                ClipDrawable.HORIZONTAL
            )
            val layer = LayerDrawable(arrayOf(track, fill)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = when {
                    i < index -> 100
                    else -> 0
                }
                progressDrawable = layer
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i < totalCount - 1) marginEnd = resources.getDimensionPixelSize(R.dimen._3dp)
                }
            }
            bars.add(bar)
            binding.progressSegmentsRow.addView(bar)
        }

        progressJob?.cancel()
        val currentBar = bars.getOrNull(index) ?: return
        val stepDelayMs = if (st.mediaType == "VIDEO") 70L else 50L
        progressJob = lifecycleScope.launch {
            var p = 0
            while (p < 100) {
                delay(stepDelayMs)
                if (!isPaused) {
                    p++
                    currentBar.progress = p
                }
            }
            nextStatus()
        }
    }

    private fun resolveTargetLanguageName(): String {
        val sysLang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return when (sysLang) {
            "lg" -> "Luganda"
            "sw" -> "Swahili"
            "fr" -> "French"
            "ar" -> "Arabic"
            "es" -> "Spanish"
            "de" -> "German"
            "pt" -> "Portuguese"
            else -> "English"
        }
    }

    private fun showViewersSheet() {
        val st = currentStatus ?: return
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = resources.getDimensionPixelSize(R.dimen._300dp)
            setPadding(40, 32, 40, 40)
        }
        val header = TextView(this).apply {
            text = "Viewed by ${st.viewsCount}"
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, 20)
        }
        root.addView(header)

        val statusLabel = TextView(this).apply {
            text = "Loading viewers..."
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
        }
        root.addView(statusLabel)

        sheet.setContentView(root)
        sheet.show()

        lifecycleScope.launch {
            val fs = OzaraFirebase.firestore(this@StatusViewerActivity)
            val snap = runCatching { fs.collection("statuses").document(st.id).get().await() }.getOrNull()
            val viewerUids = (snap?.get("viewerUids") as? List<*>)
                ?.mapNotNull { it?.toString() }
                ?.distinct()
                .orEmpty()
            val viewerTimes = (snap?.get("viewerTimes") as? Map<*, *>).orEmpty()

            header.text = "Viewed by ${viewerUids.size}"
            if (viewerUids.isEmpty()) {
                statusLabel.text = "No viewers yet"
                return@launch
            }
            root.removeView(statusLabel)
            val dirDao = OzaraDatabase.getInstance(this@StatusViewerActivity).directoryDao()
            for (uid in viewerUids) {
                val dir = dirDao.findByUid(uid) ?: run {
                    val d = runCatching { fs.collection("directory").document(uid).get().await() }.getOrNull()
                    null to (d?.getString("displayName").orEmpty().ifBlank { "Member" })
                }
                val displayName = when (dir) {
                    is com.ozara.plus.database.OzaraDirectoryEntity -> dir.displayName
                    is Pair<*, *> -> dir.second.toString()
                    else -> "Member"
                }
                val viewedAtMs = (viewerTimes[uid] as? Number)?.toLong() ?: 0L
                val timePart = if (viewedAtMs > 0L) " • ${OzaraFormatters.formatTime(viewedAtMs)}" else ""
                val row = TextView(this@StatusViewerActivity).apply {
                    text = "$displayName$timePart"
                    textSize = 14f
                    minimumHeight = resources.getDimensionPixelSize(R.dimen._56dp)
                    gravity = Gravity.CENTER_VERTICAL
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                }
                root.addView(row)
            }
        }
    }

    override fun onDestroy() {
        progressJob?.cancel()
        super.onDestroy()
        statusPlayer?.release()
        statusPlayer = null
    }

    companion object {
        const val EXTRA_STATUS_ID = "extra_status_id"
    }
}
