package com.ozara.plus.activities

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ActivityChatBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.adapters.ChatMessageAdapter
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.ChatMessageEntity
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.models.EmojiCatalog
import com.ozara.plus.models.LinkDetection
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.telegram.StickerMakerActivity
import com.google.android.material.snackbar.Snackbar
import com.ozara.plus.utils.ChatWallpaperStore
import com.ozara.plus.utils.GalleryUploadBottomSheet
import com.ozara.plus.utils.OzaraAppState
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraSoundManager
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.utils.ProfilePicPreviewOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

class ChatActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatBinding
    private lateinit var chatId: String
    private lateinit var myUid: String
    private lateinit var adapter: ChatMessageAdapter
    private lateinit var layoutManager: LinearLayoutManager

    private var currentThread: ChatThreadEntity? = null
    private var replyingTo: ChatMessageEntity? = null
    private var editingMessage: ChatMessageEntity? = null
    private val selectedMessageIds = mutableSetOf<String>()
    private val allMessages = mutableListOf<ChatMessageEntity>()
    private val inChatSearchFlow = MutableStateFlow("")
    private var searchMatchIndices: List<Int> = emptyList()
    private var searchCursor: Int = -1
    private var messageFontSp: Float = 13f

    private var recorder: MediaRecorder? = null
    private var activeRecordingFile: File? = null
    private var recordingStartedMs: Long = 0L
    private var pendingCameraUri: android.net.Uri? = null
    private var pendingWallpaperDialogApply: ((String) -> Unit)? = null

    private val voiceTimerHandler = Handler(Looper.getMainLooper())
    private val waveformSamples = MutableList(20) { 0.25f }
    private val voiceTimerRunnable = object : Runnable {
        override fun run() {
            if (recorder != null) {
                val sec = (((System.currentTimeMillis() - recordingStartedMs) / 1000L).toInt()).coerceAtLeast(0)
                binding.tvVoiceRecTimer.text = OzaraFormatters.formatDuration(sec)
                binding.voiceRecPulseDot.alpha = if (binding.voiceRecPulseDot.alpha > 0.6f) 0.35f else 1f
                val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
                val normalized = (amp / 22000f).coerceIn(0.18f, 1.0f)
                if (waveformSamples.isNotEmpty()) {
                    waveformSamples.removeAt(0)
                    waveformSamples.add(normalized)
                    updateWaveformBars()
                }
                voiceTimerHandler.postDelayed(this, 140L)
            }
        }
    }

    private var pendingGalleryHd: Boolean = true
    private var currentTrayMode: String = "EMOJI"

    private var pendingVideoCaptureUri: android.net.Uri? = null
    private var pendingSaveSourcePath: String? = null

    private val pickVideo = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val path = OzaraRepository.copyUriToPrivateMedia(this@ChatActivity, uri, "vid_${System.currentTimeMillis()}.mp4")
                val dur = resolveVideoDurationLabel(path)
                sendNow("", "VIDEO", path, "$dur|HD")
                OzaraUiUtils.showToast(this@ChatActivity, "Video sent")
            }
        }
    }

    private val captureVideo = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val uri = pendingVideoCaptureUri
        if (ok && uri != null) {
            lifecycleScope.launch {
                val path = OzaraRepository.copyUriToPrivateMedia(this@ChatActivity, uri, "rec_${System.currentTimeMillis()}.mp4")
                val dur = resolveVideoDurationLabel(path)
                sendNow("", "VIDEO", path, "$dur|HD")
                OzaraUiUtils.showToast(this@ChatActivity, "Recorded video sent")
            }
        }
    }

    private val saveAttachmentLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { destUri ->
        val srcPath = pendingSaveSourcePath ?: return@registerForActivityResult
        if (destUri == null) return@registerForActivityResult
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val inputStream = if (srcPath.startsWith("http", ignoreCase = true)) {
                    java.net.URL(srcPath).openStream()
                } else {
                    File(srcPath).inputStream()
                }
                inputStream.use { inp ->
                    contentResolver.openOutputStream(destUri)?.use { out -> inp.copyTo(out) }
                }
                true
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                OzaraUiUtils.showToast(this@ChatActivity, if (ok) "Saved to device" else "Could not save file")
            }
        }
    }

    private val pickMultiplePhotos = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            lifecycleScope.launch {
                uris.forEachIndexed { idx, uri ->
                    val mime = contentResolver.getType(uri).orEmpty()
                    val isVideo = mime.startsWith("video/", ignoreCase = true)
                    val ext = if (isVideo) "mp4" else "jpg"
                    val path = OzaraRepository.copyUriToPrivateMedia(
                        this@ChatActivity,
                        uri,
                        "media_${System.currentTimeMillis()}_$idx.$ext"
                    )
                    if (isVideo) {
                        val dur = resolveVideoDurationLabel(path)
                        val extra = if (pendingGalleryHd) "$dur|HD" else dur
                        sendNow("", "VIDEO", path, extra)
                    } else {
                        val extra = if (pendingGalleryHd) "HD" else ""
                        sendNow("", "IMAGE", path, extra)
                    }
                }
                OzaraUiUtils.showToast(
                    this@ChatActivity,
                    "Sent ${uris.size} item(s)${if (pendingGalleryHd) " in HD" else ""}"
                )
            }
        }
    }

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val path = OzaraRepository.copyUriToPrivateMedia(this@ChatActivity, uri, "img_${System.currentTimeMillis()}.jpg")
                sendNow("", "IMAGE", path)
            }
        }
    }

    private val pickCustomWallpaper = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                ChatWallpaperStore.saveCustomWallpaper(this@ChatActivity, uri)
                    .onSuccess { key ->
                        pendingWallpaperDialogApply?.invoke(key)
                    }
                    .onFailure {
                        OzaraUiUtils.showToast(this@ChatActivity, "Could not set background, try a smaller image")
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
            OzaraUiUtils.showToast(this@ChatActivity, "Permission needed")
        }
    }

    private val pickDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val displayName = resolveDocumentDisplayName(uri)
                val isApk = displayName.endsWith(".apk", ignoreCase = true) ||
                    contentResolver.getType(uri)?.contains("android.package-archive") == true
                val safeName = if (isApk && !displayName.endsWith(".apk", true)) "${displayName}.apk" else displayName
                val path = OzaraRepository.copyUriToPrivateMedia(this@ChatActivity, uri, "${System.currentTimeMillis()}_$safeName")
                val file = File(path)
                val sizeLabel = formatAttachmentSize(file.length())
                if (isApk) {
                    sendNow(displayName, "APK", path, "App APK • $sizeLabel")
                } else {
                    sendNow(displayName, "FILE", path, sizeLabel)
                }
            }
        }
    }

    private val exportChatLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { destUri ->
        if (destUri == null) return@registerForActivityResult
        val title = currentThread?.peerName ?: "OZARA_Chat"
        val snapshot = allMessages.toList()
        lifecycleScope.launch(Dispatchers.IO) {
            val transcript = buildString {
                appendLine("OZARA+ Chat Export — $title")
                appendLine("Messages: ${snapshot.size}")
                appendLine("=".repeat(36))
                snapshot.forEach { m ->
                    val time = OzaraFormatters.formatTime(m.createdAtMs)
                    val body = if (m.isDeleted) "[Deleted]" else m.text.ifBlank { "[${m.messageType}]" }
                    appendLine("[$time] ${m.senderName}: $body")
                }
            }
            runCatching {
                contentResolver.openOutputStream(destUri)?.use { it.write(transcript.toByteArray()) }
            }.onSuccess {
                withContext(Dispatchers.Main) { OzaraUiUtils.showToast(this@ChatActivity, "Exported chat transcript") }
            }.onFailure {
                withContext(Dispatchers.Main) { OzaraUiUtils.showToast(this@ChatActivity, "Export failed") }
            }
        }
    }

    private val takeCameraPhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) {
            lifecycleScope.launch {
                val path = OzaraRepository.copyUriToPrivateMedia(this@ChatActivity, uri, "cam_${System.currentTimeMillis()}.jpg")
                sendNow("Camera photo", "IMAGE", path)
            }
        }
    }

    private val requestAudioPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecording() else OzaraUiUtils.showToast(this, "Microphone permission denied")
    }

    private val requestCameraPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCameraCapture() else OzaraUiUtils.showToast(this, "Camera permission denied")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chatId = intent.getStringExtra(EXTRA_CHAT_ID).orEmpty()
        myUid = AccountManager.getActiveUid(this).orEmpty()
        if (chatId.isBlank() || myUid.isBlank()) {
            finish()
            return
        }

        binding = ActivityChatBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.ozara.plus.audio.OzaraMiniAudioBarController.attach(this, binding.miniAudioPlayerBar)

        OzaraNotificationManager.cancelNotification(this, chatId.hashCode())
        setupRecyclerAndSwipeReply()
        applyCurrentWallpaperAndAccent()
        setupInputBarAndEmojiKeyboard()
        setupTopBarAndSelection()
        observeThreadAndMessages()

        lifecycleScope.launch {
            com.ozara.plus.audio.OzaraGlobalAudioManager.state.collect { st ->
                if (::adapter.isInitialized) {
                    adapter.syncGlobalAudioState(st.trackId, st.isPlaying)
                }
            }
        }
    }

    private fun applyCurrentWallpaperAndAccent() {
        val resolved = ChatWallpaperStore.resolve(this, chatId)
        ChatWallpaperStore.bindWallpaper(binding.ivChatWallpaper, binding.viewWallpaperDim, resolved)
        if (::adapter.isInitialized) {
            adapter.bubbleAccentColor = ChatWallpaperStore.accentColor(resolved.bubbleAccentKey)
            adapter.notifyDataSetChanged()
        }
    }

    private fun setupRecyclerAndSwipeReply() {
        val resolved = ChatWallpaperStore.resolve(this, chatId)
        adapter = ChatMessageAdapter(
            myUid = myUid,
            isGroupOrChannel = true,
            isChannel = false,
            onLongPressMessage = { msg -> showLongPressActions(msg) },
            onVotePoll = { msgId, optIdx ->
                lifecycleScope.launch { OzaraRepository.voteOnPoll(this@ChatActivity, msgId, optIdx) }
            },
            onOpenUrl = { url ->
                startActivity(Intent(this, BrowserActivity::class.java).apply {
                    putExtra(BrowserActivity.EXTRA_OPEN_URL, url)
                })
            },
            onTapMessage = { msg ->
                if (selectedMessageIds.isNotEmpty()) {
                    if (selectedMessageIds.contains(msg.id)) selectedMessageIds.remove(msg.id)
                    else selectedMessageIds.add(msg.id)
                    updateSelectionUi()
                } else if (!msg.isDeleted) {
                    showLongPressActions(msg)
                }
            },
            onTapMedia = { msg ->
                if (selectedMessageIds.isNotEmpty()) {
                    if (selectedMessageIds.contains(msg.id)) selectedMessageIds.remove(msg.id)
                    else selectedMessageIds.add(msg.id)
                    updateSelectionUi()
                } else {
                    openMediaPreview(msg)
                }
            },
            onRetryFailed = { msg ->
                lifecycleScope.launch {
                    OzaraRepository.retryFailedMessage(this@ChatActivity, msg.id)
                }
            }
        ).apply {
            bubbleAccentColor = ChatWallpaperStore.accentColor(resolved.bubbleAccentKey)
            messageFontSp = this@ChatActivity.messageFontSp
        }
        layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.rvMessages.layoutManager = layoutManager
        binding.rvMessages.adapter = adapter

        binding.rvMessages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                val total = adapter.itemCount
                binding.fabScrollBottom.visibility = if (total > 4 && lastVisible < total - 3) View.VISIBLE else View.GONE
            }
        })
        binding.fabScrollBottom.setOnClickListener {
            if (adapter.itemCount > 0) {
                binding.rvMessages.smoothScrollToPosition(adapter.itemCount - 1)
            }
        }

        val swipeHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            0,
            ItemTouchHelper.RIGHT or ItemTouchHelper.LEFT
        ) {
            private val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            private val replyIcon = ContextCompat.getDrawable(this@ChatActivity, R.drawable.ic_reply_24)?.mutate()
            private val deleteIcon = ContextCompat.getDrawable(this@ChatActivity, R.drawable.ic_delete_24)?.mutate()

            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

            override fun onChildDraw(
                c: android.graphics.Canvas,
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val itemView = vh.itemView
                val pos = vh.bindingAdapterPosition
                val msg = adapter.currentList.getOrNull(pos)
                if (msg != null && !msg.isDeleted) {
                    val density = resources.displayMetrics.density
                    val iconSize = (24 * density).toInt()
                    val iconMargin = (20 * density).toInt()
                    val iconTop = itemView.top + (itemView.height - iconSize) / 2
                    val iconBottom = iconTop + iconSize

                    if (dX > 12f) {
                        bgPaint.color = ContextCompat.getColor(this@ChatActivity, R.color.ozara_blue_dark)
                        val rect = android.graphics.RectF(
                            itemView.left.toFloat(),
                            itemView.top.toFloat() + 4f,
                            (itemView.left + dX).coerceAtMost(itemView.left + 96 * density),
                            itemView.bottom.toFloat() - 4f
                        )
                        c.drawRoundRect(rect, 16 * density, 16 * density, bgPaint)
                        replyIcon?.apply {
                            setTint(android.graphics.Color.WHITE)
                            setBounds(itemView.left + iconMargin, iconTop, itemView.left + iconMargin + iconSize, iconBottom)
                            draw(c)
                        }
                    } else if (dX < -12f) {
                        bgPaint.color = ContextCompat.getColor(this@ChatActivity, R.color.ozara_error_red)
                        val rect = android.graphics.RectF(
                            (itemView.right + dX).coerceAtLeast(itemView.right - 96 * density),
                            itemView.top.toFloat() + 4f,
                            itemView.right.toFloat(),
                            itemView.bottom.toFloat() - 4f
                        )
                        c.drawRoundRect(rect, 16 * density, 16 * density, bgPaint)
                        deleteIcon?.apply {
                            setTint(android.graphics.Color.WHITE)
                            setBounds(itemView.right - iconMargin - iconSize, iconTop, itemView.right - iconMargin, iconBottom)
                            draw(c)
                        }
                    }
                }
                super.onChildDraw(c, rv, vh, dX.coerceIn(-120f * resources.displayMetrics.density, 120f * resources.displayMetrics.density), dY, actionState, isCurrentlyActive)
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                val msg = adapter.currentList.getOrNull(pos)
                adapter.notifyItemChanged(pos)
                if (msg != null && !msg.isDeleted) {
                    if (direction == ItemTouchHelper.RIGHT) {
                        startReply(msg)
                    } else if (direction == ItemTouchHelper.LEFT) {
                        if (msg.senderId == myUid) {
                            confirmDeleteForEveryone(msg)
                        } else {
                            deleteForMeWithUndo(msg)
                        }
                    }
                }
            }
        })
        swipeHelper.attachToRecyclerView(binding.rvMessages)
    }

    private fun setupTopBarAndSelection() {
        binding.btnBack.applyOzaraTapAnim(tooltipLabel = "Back") { OzaraMotion.finishActivityIos(this) }
        binding.btnVoiceCall.applyOzaraTapAnim(tooltipLabel = "Voice call") { launchCall("VOICE") }
        binding.btnVideoCall.applyOzaraTapAnim(tooltipLabel = "Video call") { launchCall("VIDEO") }
        binding.btnChatMore.applyOzaraTapAnim(tooltipLabel = "More options") { showChatMenu(it) }
        binding.headerTitleGroup.setOnClickListener { showChatInfoSheet() }
        binding.headerAvatarTap.setOnClickListener {
            val thread = currentThread ?: return@setOnClickListener
            ProfilePicPreviewOverlay.show(
                activity = this,
                sourceView = binding.headerAvatarTap,
                displayName = thread.peerName,
                subtitle = thread.lastSeenText.ifBlank { if (thread.isOnline) "Online" else "OZARA+" },
                urlOrPath = thread.peerAvatarUrl
            )
        }

        binding.btnUnpinMessage.setOnClickListener {
            lifecycleScope.launch {
                OzaraRepository.pinChatMessage(this@ChatActivity, chatId, "")
                OzaraUiUtils.showToast(this@ChatActivity, "Unpinned")
            }
        }

        binding.btnCloseInChatSearch.setOnClickListener {
            binding.inChatSearchBar.visibility = View.GONE
            binding.etInChatSearch.setText("")
            inChatSearchFlow.value = ""
            searchMatchIndices = emptyList()
            searchCursor = -1
            adapter.highlightedMessageId = ""
            adapter.notifyDataSetChanged()
        }
        binding.btnSearchPrev.setOnClickListener { jumpSearchMatch(-1) }
        binding.btnSearchNext.setOnClickListener { jumpSearchMatch(+1) }
        binding.etInChatSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                inChatSearchFlow.value = q
                recomputeSearchMatches(q)
            }
        })

        binding.btnCancelSelect.setOnClickListener { clearSelection() }
        binding.btnSelectCopy.setOnClickListener {
            val txt = allMessages.filter { it.id in selectedMessageIds }.joinToString("\n") { it.text }
            copyText(txt)
            clearSelection()
        }
        binding.btnSelectForward.setOnClickListener {
            val msg = allMessages.firstOrNull { it.id in selectedMessageIds }
            clearSelection()
            if (msg != null) promptForward(msg)
        }
        binding.btnSelectDelete.setOnClickListener {
            val selected = allMessages.filter { it.id in selectedMessageIds }
            clearSelection()
            lifecycleScope.launch {
                selected.forEach { msg ->
                    if (msg.senderId == myUid) {
                        OzaraRepository.deleteMessageForEveryone(this@ChatActivity, chatId, msg.id)
                    } else {
                        OzaraRepository.deleteMessageForMe(this@ChatActivity, msg.id)
                    }
                }
            }
        }
    }

    private fun recomputeSearchMatches(query: String) {
        val clean = query.trim().lowercase()
        if (clean.isBlank()) {
            searchMatchIndices = emptyList()
            searchCursor = -1
            binding.tvSearchMatchCount.text = "0"
            adapter.highlightedMessageId = ""
            adapter.notifyDataSetChanged()
            return
        }
        searchMatchIndices = allMessages.mapIndexedNotNull { idx, msg ->
            if (!msg.isDeleted && msg.text.lowercase().contains(clean)) idx else null
        }
        if (searchMatchIndices.isEmpty()) {
            searchCursor = -1
            binding.tvSearchMatchCount.text = "0"
            adapter.highlightedMessageId = ""
            adapter.notifyDataSetChanged()
        } else {
            searchCursor = searchMatchIndices.lastIndex
            focusCurrentSearchMatch()
        }
    }

    private fun jumpSearchMatch(delta: Int) {
        if (searchMatchIndices.isEmpty()) return
        searchCursor = (searchCursor + delta + searchMatchIndices.size) % searchMatchIndices.size
        focusCurrentSearchMatch()
    }

    private fun focusCurrentSearchMatch() {
        val msgIdx = searchMatchIndices.getOrNull(searchCursor) ?: return
        val msg = allMessages.getOrNull(msgIdx) ?: return
        binding.tvSearchMatchCount.text = "${searchCursor + 1}/${searchMatchIndices.size}"
        adapter.highlightedMessageId = msg.id
        adapter.notifyDataSetChanged()
        binding.rvMessages.scrollToPosition(msgIdx)
    }

    private fun setupInputBarAndEmojiKeyboard() {
        binding.etMessageInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val txt = s?.toString().orEmpty()
                val hasText = txt.isNotBlank()
                binding.btnSendOrMic.setImageResource(if (hasText) R.drawable.ic_send_24 else R.drawable.ic_mic_24)
                if (txt.endsWith("@") && (currentThread?.isGroup == true || currentThread?.isChannel == true)) {
                    showMentionPickerDialog()
                }
            }
        })

        binding.btnSendOrMic.setOnClickListener {
            val text = binding.etMessageInput.text?.toString().orEmpty().trim()
            if (text.isNotEmpty()) {
                val editing = editingMessage
                if (editing != null) {
                    lifecycleScope.launch {
                        OzaraRepository.editChatMessage(this@ChatActivity, chatId, editing.id, text)
                        editingMessage = null
                        binding.etMessageInput.setText("")
                        binding.replyPreviewBar.visibility = View.GONE
                    }
                } else {
                    binding.etMessageInput.setText("")
                    sendNow(text, "TEXT")
                }
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startVoiceRecording()
                } else {
                    requestAudioPerm.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }

        binding.btnCancelVoiceRec.setOnClickListener { stopVoiceRecording(send = false) }
        binding.btnSendVoiceRec.setOnClickListener { stopVoiceRecording(send = true) }

        binding.btnAttachPaperclip.setOnClickListener { showAttachmentGridSheet() }
        binding.btnInputCamera.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                launchCameraCapture()
            } else {
                requestCameraPerm.launch(Manifest.permission.CAMERA)
            }
        }
        binding.btnCancelReply.setOnClickListener {
            replyingTo = null
            editingMessage = null
            binding.replyPreviewBar.visibility = View.GONE
        }

        binding.etMessageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND && !binding.etMessageInput.text.isNullOrBlank()) {
                binding.btnSendOrMic.performClick()
                true
            } else false
        }
        binding.btnFmtBold.setOnClickListener { wrapInputSelection("*") }
        binding.btnFmtItalic.setOnClickListener { wrapInputSelection("_") }
        binding.btnFmtStrike.setOnClickListener { wrapInputSelection("~") }
        binding.btnFmtCode.setOnClickListener { wrapInputSelection("`") }
        binding.btnQuickReplies.setOnClickListener { showQuickRepliesSheet() }

        buildEmojiKeyboard(0)
        binding.btnEmojiToggle.setOnClickListener { toggleTrayMode("EMOJI") }
        binding.trayTabEmoji.setOnClickListener { switchTrayTab("EMOJI") }
        binding.trayTabSticker.setOnClickListener { switchTrayTab("STICKER") }
        binding.trayTabGif.setOnClickListener { switchTrayTab("GIF") }

        binding.btnBotCmdMenu.setOnClickListener { promptPollCreator(isQuiz = false) }
        binding.btnBotInlinePoll.setOnClickListener { promptPollCreator(isQuiz = false) }
        binding.btnBotInlineSchedule.setOnClickListener {
            val noteInput = EditText(this).apply {
                hint = "Write update to post"
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setHintTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                setPadding(32, 24, 32, 24)
            }
            AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
                .setTitle("Post Note")
                .setView(noteInput)
                .setPositiveButton("Send") { _, _ ->
                    val note = noteInput.text?.toString().orEmpty().trim()
                    if (note.isNotEmpty()) {
                        sendNow(note, "TEXT")
                        OzaraUiUtils.showToast(this, "Note posted")
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun wrapInputSelection(token: String) {
        val et = binding.etMessageInput
        val text = et.text ?: return
        val start = et.selectionStart.coerceAtLeast(0)
        val end = et.selectionEnd.coerceAtLeast(start)
        if (start == end) {
            text.insert(start, "$token$token")
            et.setSelection((start + token.length).coerceAtMost(text.length))
        } else {
            val selected = text.substring(start, end)
            text.replace(start, end, "$token$selected$token")
            et.setSelection((end + token.length * 2).coerceAtMost(text.length))
        }
    }

    private fun showQuickRepliesSheet() {
        val replies = ChatWallpaperStore.getQuickReplies(this)
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 44)
        }
        root.addView(TextView(this).apply {
            text = "Quick Replies"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, 16)
        })
        replies.forEach { reply ->
            root.addView(TextView(this).apply {
                text = reply
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setBackgroundResource(R.drawable.bg_dark_card_12)
                setPadding(28, 22, 28, 22)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 12 }
                setOnClickListener {
                    sheet.dismiss()
                    binding.etMessageInput.setText(reply)
                    binding.etMessageInput.setSelection(reply.length)
                }
            })
        }
        root.addView(TextView(this).apply {
            text = "+ Add Custom Quick Reply"
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
            setPadding(20, 20, 20, 12)
            setOnClickListener {
                sheet.dismiss()
                val et = EditText(this@ChatActivity).apply {
                    hint = "Type reusable reply..."
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                    setHintTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                    setPadding(32, 24, 32, 24)
                }
                AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                    .setTitle("New Quick Reply")
                    .setView(et)
                    .setPositiveButton("Save") { _, _ ->
                        ChatWallpaperStore.addQuickReply(this@ChatActivity, et.text?.toString().orEmpty())
                        OzaraUiUtils.showToast(this@ChatActivity, "Saved quick reply")
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        })
        sheet.setContentView(root)
        sheet.show()
    }

    private fun buildEmojiKeyboard(selectedCategoryIndex: Int) {
        ChatEmojiTrayHelper.buildEmojiKeyboard(
            activity = this,
            binding = binding,
            selectedTabIndex = selectedCategoryIndex,
            onInsertEmoji = { emoji -> binding.etMessageInput.append(emoji) },
            onSendAnimatedEmoji = { emoji, title, motionName, accentHex ->
                binding.emojiKeyboardPanel.visibility = View.GONE
                val extra = ChatEmojiTrayHelper.buildAnimatedExtraJson(title, motionName, accentHex)
                sendNow(emoji, "ANIMATED_EMOJI", "", extra)
            }
        )
    }

    private fun toggleTrayMode(mode: String) {
        val isOpen = binding.emojiKeyboardPanel.visibility == View.VISIBLE
        if (isOpen && currentTrayMode == mode) {
            binding.emojiKeyboardPanel.visibility = View.GONE
        } else {
            binding.emojiKeyboardPanel.visibility = View.VISIBLE
            switchTrayTab(mode)
        }
    }

    private fun switchTrayTab(mode: String) {
        currentTrayMode = mode
        binding.trayTabEmoji.setBackgroundResource(
            if (mode == "EMOJI") R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected
        )
        binding.trayTabSticker.setBackgroundResource(
            if (mode == "STICKER") R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected
        )
        binding.trayTabGif.setBackgroundResource(
            if (mode == "GIF") R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected
        )
        when (mode) {
            "STICKER" -> {
                binding.emojiTabsScroll.visibility = View.GONE
                buildStickerTray()
            }
            "GIF" -> {
                binding.emojiTabsScroll.visibility = View.GONE
                buildGifTray()
            }
            else -> {
                binding.emojiTabsScroll.visibility = View.VISIBLE
                buildEmojiKeyboard(0)
            }
        }
    }

    private fun buildStickerTray() {
        ChatEmojiTrayHelper.buildStickerTray(
            activity = this,
            binding = binding,
            onSendSticker = { label, imagePath ->
                sendNow(label, "STICKER", imagePath)
            }
        )
    }

    private fun buildGifTray() {
        ChatEmojiTrayHelper.buildAnimatedEmojiTray(
            activity = this,
            binding = binding,
            onSendAnimatedEmoji = { pack ->
                binding.emojiKeyboardPanel.visibility = View.GONE
                val extra = ChatEmojiTrayHelper.buildAnimatedExtraJson(
                    pack.title,
                    pack.motion.name,
                    pack.accentHex
                )
                sendNow(pack.emoji, "ANIMATED_EMOJI", "", extra)
            }
        )
    }

    private fun initWaveformBars() {
        val density = resources.displayMetrics.density
        binding.waveformBarsContainer.removeAllViews()
        waveformSamples.indices.forEach { _ ->
            val bar = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 2 * density
                    setColor(ContextCompat.getColor(this@ChatActivity, R.color.ozara_blue_primary))
                }
                layoutParams = LinearLayout.LayoutParams(
                    (3 * density).toInt(),
                    (8 * density).toInt(),
                    1f
                ).apply {
                    marginEnd = (2 * density).toInt()
                }
            }
            binding.waveformBarsContainer.addView(bar)
        }
    }

    private fun updateWaveformBars() {
        val density = resources.displayMetrics.density
        val count = binding.waveformBarsContainer.childCount.coerceAtMost(waveformSamples.size)
        for (i in 0 until count) {
            val child = binding.waveformBarsContainer.getChildAt(i)
            val lp = child.layoutParams as LinearLayout.LayoutParams
            lp.height = ((6 + waveformSamples[i] * 18f) * density).toInt()
            child.layoutParams = lp
        }
    }

    private fun startTypingDotsAnimation() {
        val dots = listOf(binding.dot1, binding.dot2, binding.dot3)
        dots.forEachIndexed { idx, dot ->
            dot.animate().cancel()
            dot.translationY = 0f
            dot.animate()
                .translationY(-8f)
                .setStartDelay((idx * 160).toLong())
                .setDuration(420L)
                .withEndAction {
                    if (binding.typingIndicatorBubble.visibility == View.VISIBLE) {
                        dot.animate()
                            .translationY(0f)
                            .setDuration(420L)
                            .withEndAction {
                                if (idx == 2 && binding.typingIndicatorBubble.visibility == View.VISIBLE) {
                                    startTypingDotsAnimation()
                                }
                            }
                            .start()
                    }
                }
                .start()
        }
    }

    private fun openMediaPreview(msg: ChatMessageEntity) {
        if (msg.mediaLocalPath.isBlank()) {
            showLongPressActions(msg)
            return
        }
        if (msg.messageType == "APK" || msg.messageType == "FILE") {
            showFileOrApkActionSheet(msg)
            return
        }
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val density = resources.displayMetrics.density
        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        if (msg.messageType == "VIDEO") {
            val videoUri = if (msg.mediaLocalPath.startsWith("http", ignoreCase = true)) {
                android.net.Uri.parse(msg.mediaLocalPath)
            } else {
                android.net.Uri.fromFile(File(msg.mediaLocalPath))
            }
            val videoView = android.widget.VideoView(this).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
                val mc = android.widget.MediaController(this@ChatActivity)
                mc.setAnchorView(this)
                setMediaController(mc)
                setVideoURI(videoUri)
                setOnPreparedListener { mp ->
                    mp.isLooping = true
                    start()
                }
                setOnErrorListener { _, _, _ ->
                    OzaraUiUtils.showToast(this@ChatActivity, "Unable to play video on this device")
                    true
                }
            }
            root.addView(videoView)
        } else {
            val iv = ImageView(this).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                OzaraUiUtils.bindMediaImage(this, msg.mediaLocalPath)
            }
            root.addView(iv)
        }
        val closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_dark_card_16)
            layoutParams = android.widget.FrameLayout.LayoutParams(
                (48 * density).toInt(),
                (48 * density).toInt(),
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = (16 * density).toInt()
                marginStart = (16 * density).toInt()
            }
            setOnClickListener { dialog.dismiss() }
        }
        val saveBtn = TextView(this).apply {
            text = "Save"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_dark_card_16)
            setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                (48 * density).toInt(),
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = (16 * density).toInt()
                marginEnd = (16 * density).toInt()
            }
            setOnClickListener {
                pendingSaveSourcePath = msg.mediaLocalPath
                val suggested = if (msg.messageType == "VIDEO") "OZARA_Video_${System.currentTimeMillis()}.mp4"
                else "OZARA_Image_${System.currentTimeMillis()}.jpg"
                saveAttachmentLauncher.launch(suggested)
            }
        }
        root.addView(closeBtn)
        root.addView(saveBtn)
        dialog.setContentView(root)
        dialog.show()
    }

    private fun observeThreadAndMessages() {
        lifecycleScope.launch {
            OzaraRepository.markChatRead(this@ChatActivity, chatId)
            val acc = AccountManager.getActiveAccount(this@ChatActivity)
            messageFontSp = when (acc?.fontSizeMode) {
                "SMALL" -> 12f
                "LARGE" -> 15f
                else -> 13f
            }
            adapter.messageFontSp = messageFontSp
            adapter.readReceiptsEnabled = acc?.readReceipts ?: true

            OzaraRepository.observeThread(this@ChatActivity, chatId).collect { thread ->
                if (thread == null) return@collect
                val firstLoad = currentThread == null
                currentThread = thread
                if (firstLoad && thread.draftText.isNotBlank() && binding.etMessageInput.text.isNullOrBlank()) {
                    binding.etMessageInput.setText(thread.draftText)
                }
                if (thread.isSecretChat) {
                    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                    binding.icHeaderSecret.visibility = View.VISIBLE
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    binding.icHeaderSecret.visibility = View.GONE
                }
                binding.icHeaderTimer.visibility = if (thread.disappearingSeconds > 0) View.VISIBLE else View.GONE
                val showCalls = !thread.isChannel
                binding.btnVoiceCall.visibility = if (showCalls) View.VISIBLE else View.GONE
                binding.btnVideoCall.visibility = if (showCalls) View.VISIBLE else View.GONE
                binding.tvPeerName.text = thread.peerName
                OzaraUiUtils.bindBlueTick(binding.ivHeaderVerified, thread.isPeerVerified)
                binding.tvPeerStatus.text = when {
                    thread.isSuspended -> "Suspended from posting"
                    thread.isTyping -> getString(R.string.status_typing)
                    else -> thread.lastSeenText
                }
                binding.typingIndicatorBubble.visibility = if (thread.isTyping) View.VISIBLE else View.GONE
                if (thread.isTyping) startTypingDotsAnimation()
                binding.headerOnlineDot.visibility = if (thread.isOnline && !thread.isGroup) View.VISIBLE else View.GONE
                OzaraUiUtils.bindAvatar(binding.imgHeaderAvatar, binding.tvHeaderInitial, thread.peerName, thread.peerAvatarUrl)

                binding.pinnedMessageBar.visibility = if (thread.pinnedMessageText.isNotBlank()) View.VISIBLE else View.GONE
                binding.tvPinnedMessage.text = thread.pinnedMessageText
                binding.botCommandsBar.visibility = if (thread.isBot) View.VISIBLE else View.GONE

                if (firstLoad) {
                    val resolved = ChatWallpaperStore.resolve(this@ChatActivity, chatId)
                    adapter = ChatMessageAdapter(
                        myUid = myUid,
                        isGroupOrChannel = thread.isGroup || thread.isChannel,
                        isChannel = thread.isChannel,
                        onLongPressMessage = { msg -> showLongPressActions(msg) },
                        onVotePoll = { msgId, optIdx ->
                            lifecycleScope.launch { OzaraRepository.voteOnPoll(this@ChatActivity, msgId, optIdx) }
                        },
                        onOpenUrl = { url ->
                            startActivity(Intent(this@ChatActivity, BrowserActivity::class.java).apply {
                                putExtra(BrowserActivity.EXTRA_OPEN_URL, url)
                            })
                        },
                        onTapMessage = { msg ->
                            if (selectedMessageIds.isNotEmpty()) {
                                if (selectedMessageIds.contains(msg.id)) selectedMessageIds.remove(msg.id)
                                else selectedMessageIds.add(msg.id)
                                updateSelectionUi()
                            } else if (!msg.isDeleted) {
                                showLongPressActions(msg)
                            }
                        },
                        onTapMedia = { msg ->
                            if (selectedMessageIds.isNotEmpty()) {
                                if (selectedMessageIds.contains(msg.id)) selectedMessageIds.remove(msg.id)
                                else selectedMessageIds.add(msg.id)
                                updateSelectionUi()
                            } else {
                                openMediaPreview(msg)
                            }
                        },
                        onRetryFailed = { msg ->
                            lifecycleScope.launch {
                                OzaraRepository.retryFailedMessage(this@ChatActivity, msg.id)
                            }
                        }
                    ).apply {
                        messageFontSp = this@ChatActivity.messageFontSp
                        bubbleAccentColor = ChatWallpaperStore.accentColor(resolved.bubbleAccentKey)
                    }
                    binding.rvMessages.adapter = adapter
                }
            }
        }

        com.ozara.plus.firebase.OzaraFirestoreSync.listenChatMessages(this@ChatActivity, chatId)

        lifecycleScope.launch {
            OzaraRepository.observeMessages(this@ChatActivity, chatId).collect { list ->
                val hadCount = allMessages.size
                allMessages.clear()
                allMessages.addAll(list)
                adapter.submitList(list) {
                    if (inChatSearchFlow.value.isBlank() && list.isNotEmpty() && (hadCount == 0 || list.size > hadCount)) {
                        binding.rvMessages.scrollToPosition(list.size - 1)
                    }
                }
                if (inChatSearchFlow.value.isNotBlank()) {
                    recomputeSearchMatches(inChatSearchFlow.value)
                }
            }
        }
    }

    private fun showAttachmentGridSheet() {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 28, 32, 44)
        }
        root.addView(TextView(this).apply {
            text = "Attach to Chat"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(12, 0, 12, 20)
        })

        data class GridOpt(val label: String, val icon: Int, val color: Int, val action: () -> Unit)
        val items = listOf(
            GridOpt("Video", R.drawable.ic_videocam_24, Color.parseColor("#E53935")) {
                showVideoSourceChooser()
            },
            GridOpt("Share App", R.drawable.ic_tools_24, Color.parseColor("#25D366")) {
                showShareInstalledAppSheet()
            },
            GridOpt("Gallery", R.drawable.ic_palette_24, Color.parseColor("#2196F3")) {
                GalleryUploadBottomSheet.show(
                    context = this,
                    onLaunchSystemPicker = { hd ->
                        pendingGalleryHd = hd
                        pickMultiplePhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    onSendSelectedPaths = { paths, caption, hd ->
                        lifecycleScope.launch {
                            paths.forEach { p -> sendNow(caption, "IMAGE", p, if (hd) "HD" else "") }
                            OzaraUiUtils.showToast(this@ChatActivity, "Sent ${paths.size} photo(s)")
                        }
                    }
                )
            },
            GridOpt("Camera", R.drawable.ic_camera_24, Color.parseColor("#1565C0")) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    launchCameraCapture()
                } else {
                    requestCameraPerm.launch(Manifest.permission.CAMERA)
                }
            },
            GridOpt("Document", R.drawable.ic_folder_24, Color.parseColor("#2196F3")) {
                pickDocument.launch(arrayOf("*/*"))
            },
            GridOpt("Audio", R.drawable.ic_mic_24, Color.parseColor("#1976D2")) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startVoiceRecording()
                } else {
                    requestAudioPerm.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            GridOpt("Location", R.drawable.ic_location_24, Color.parseColor("#1565C0")) {
                promptSendLocation()
            },
            GridOpt("Contact", R.drawable.ic_person_24, Color.parseColor("#2196F3")) {
                promptSendDirectoryContact()
            },
            GridOpt("Poll", R.drawable.ic_poll_24, Color.parseColor("#0D47A1")) {
                promptPollCreator(isQuiz = false)
            },
            GridOpt("Sticker", R.drawable.ic_sticker_24, Color.parseColor("#1565C0")) {
                promptPickExistingSticker()
            }
        )

        val grid = GridLayout(this).apply {
            columnCount = 4
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        items.forEach { item ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = (88 * resources.displayMetrics.density).toInt()
                setPadding(12, 18, 12, 18)
                setBackgroundResource(R.drawable.bg_ripple_blue)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                }
                setOnClickListener {
                    sheet.dismiss()
                    item.action()
                }
            }
            val iconCircle = ImageView(this).apply {
                setImageResource(item.icon)
                setColorFilter(Color.WHITE)
                setPadding(28, 28, 28, 28)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(item.color)
                }
                contentDescription = item.label
                layoutParams = LinearLayout.LayoutParams(124, 124)
            }
            val labelTv = TextView(this).apply {
                text = item.label
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setPadding(0, 10, 0, 0)
            }
            cell.addView(iconCircle)
            cell.addView(labelTv)
            grid.addView(cell)
        }
        root.addView(grid)
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showVideoSourceChooser() {
        val opts = arrayOf("Choose Video from Device", "Record Video with Camera")
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Share Video")
            .setItems(opts) { _, which ->
                if (which == 0) {
                    pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                } else {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        val file = File(File(filesDir, "ozara_media").apply { mkdirs() }, "rec_cap_${System.currentTimeMillis()}.mp4")
                        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
                        pendingVideoCaptureUri = uri
                        captureVideo.launch(uri)
                    } else {
                        requestCameraPerm.launch(Manifest.permission.CAMERA)
                    }
                }
            }
            .show()
    }

    private fun showShareInstalledAppSheet() {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (24 * dp).toInt())
        }
        root.addView(TextView(this).apply {
            text = "Share App (.apk)"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, (4 * dp).toInt())
        })
        root.addView(TextView(this).apply {
            text = "Pick an installed app or browse an APK file to send in this chat"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        val browseBtn = TextView(this).apply {
            text = "Browse .apk file from storage"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = (48 * dp).toInt()
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_blue_button_20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
            setOnClickListener {
                sheet.dismiss()
                pickDocument.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*"))
            }
        }
        root.addView(browseBtn)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((240 * dp).toInt())
            )
        }
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listBox)
        root.addView(scroll)

        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(launcherIntent, 0) }.getOrDefault(emptyList())
            val seenPkgs = HashSet<String>()
            data class ShareableApp(val label: String, val pkg: String, val ver: String, val apkPath: String, val sizeLabel: String, val icon: android.graphics.drawable.Drawable)
            val apps = mutableListOf<ShareableApp>()
            resolved.forEach { ri ->
                val appInfo = ri.activityInfo?.applicationInfo ?: return@forEach
                val pkg = appInfo.packageName ?: return@forEach
                if (!seenPkgs.add(pkg)) return@forEach
                val src = appInfo.sourceDir ?: return@forEach
                val f = File(src)
                if (!f.exists() || !f.canRead()) return@forEach
                val label = ri.loadLabel(pm).toString().ifBlank { pkg }
                val ver = runCatching { pm.getPackageInfo(pkg, 0).versionName ?: "1.0" }.getOrDefault("1.0")
                val icon = runCatching { ri.loadIcon(pm) }.getOrNull() ?: return@forEach
                apps.add(ShareableApp(label, pkg, ver, src, formatAttachmentSize(f.length()), icon))
            }
            apps.sortBy { it.label.lowercase() }

            withContext(Dispatchers.Main) {
                if (apps.isEmpty()) {
                    listBox.addView(TextView(this@ChatActivity).apply {
                        text = "Tap 'Browse .apk file from storage' above to pick an APK."
                        setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        setPadding((8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt())
                    })
                } else {
                    apps.forEach { app ->
                        val row = LinearLayout(this@ChatActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            minimumHeight = (56 * dp).toInt()
                            setBackgroundResource(R.drawable.bg_dark_card_16)
                            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = (8 * dp).toInt() }
                            setOnClickListener {
                                sheet.dismiss()
                                lifecycleScope.launch(Dispatchers.IO) {
                                    val cleanApp = app.label.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                    val destDir = File(filesDir, "ozara_media").apply { mkdirs() }
                                    val destFile = File(destDir, "${cleanApp}_v${app.ver}.apk")
                                    runCatching { File(app.apkPath).copyTo(destFile, overwrite = true) }
                                    withContext(Dispatchers.Main) {
                                        sendNow(
                                            "${app.label}.apk",
                                            "APK",
                                            destFile.absolutePath,
                                            "App v${app.ver} • ${app.sizeLabel}"
                                        )
                                        OzaraUiUtils.showToast(this@ChatActivity, "Sent ${app.label}")
                                    }
                                }
                            }
                        }
                        row.addView(ImageView(this@ChatActivity).apply {
                            setImageDrawable(app.icon)
                            contentDescription = app.label
                            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt())
                        })
                        val col = LinearLayout(this@ChatActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginStart = (12 * dp).toInt()
                            }
                        }
                        col.addView(TextView(this@ChatActivity).apply {
                            text = app.label
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                            maxLines = 1
                        })
                        col.addView(TextView(this@ChatActivity).apply {
                            text = "v${app.ver} • ${app.sizeLabel}"
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        })
                        row.addView(col)
                        listBox.addView(row)
                    }
                }
            }
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showFileOrApkActionSheet(msg: ChatMessageEntity) {
        val label = msg.text.ifBlank { if (msg.messageType == "APK") "App.apk" else "Document" }
        val opts = arrayOf("Share via another app", "Save copy to device")
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle(label)
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> shareAttachmentExternally(msg.mediaLocalPath, label, msg.messageType == "APK")
                    1 -> {
                        pendingSaveSourcePath = msg.mediaLocalPath
                        saveAttachmentLauncher.launch(label)
                    }
                }
            }
            .show()
    }

    private fun shareAttachmentExternally(pathOrUrl: String, label: String, isApk: Boolean) {
        if (pathOrUrl.startsWith("http", ignoreCase = true)) {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, label)
                putExtra(Intent.EXTRA_TEXT, "$label\n$pathOrUrl")
            }
            startActivity(Intent.createChooser(shareIntent, "Share $label"))
            return
        }
        val file = File(pathOrUrl)
        if (!file.exists()) {
            OzaraUiUtils.showToast(this, "File not available locally yet")
            return
        }
        val contentUri = runCatching {
            FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        }.getOrNull() ?: return
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = if (isApk) "application/vnd.android.package-archive" else "*/*"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "Share $label"))
    }

    private suspend fun resolveVideoDurationLabel(path: String): String = withContext(Dispatchers.IO) {
        runCatching {
            val mmr = android.media.MediaMetadataRetriever()
            mmr.setDataSource(path)
            val ms = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            mmr.release()
            val sec = (ms / 1000L).toInt().coerceAtLeast(1)
            OzaraFormatters.formatDuration(sec)
        }.getOrDefault("00:15")
    }

    private fun resolveDocumentDisplayName(uri: android.net.Uri): String {
        runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "Document" } ?: "Document"
    }

    private fun formatAttachmentSize(bytes: Long): String {
        if (bytes <= 0L) return "Ready"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(java.util.Locale.US, "%.1f MB", mb)
        else "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }

    private fun promptSendLocation() {
        val input = EditText(this).apply {
            hint = "Enter address, place, or coordinates"
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
            setPadding(32, 24, 32, 24)
        }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Share Location")
            .setView(input)
            .setPositiveButton("Send") { _, _ ->
                val place = input.text?.toString().orEmpty().trim()
                if (place.isNotEmpty()) {
                    sendNow(place, "LOCATION")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptSendDirectoryContact() {
        lifecycleScope.launch {
            val contacts = OzaraRepository.searchDirectoryByNameOrNumber(this@ChatActivity, "")
            val me = AccountManager.getActiveAccount(this@ChatActivity)
            val entries = mutableListOf<Pair<String, String>>()
            contacts.forEach { c ->
                val handle = c.ozaraNumberFormatted.ifBlank { if (c.username.isNotBlank()) "@${c.username}" else "" }
                if (handle.isNotBlank()) {
                    entries.add("${c.displayName} ($handle)" to "${c.displayName}|$handle")
                }
            }
            if (me != null) {
                val handle = me.ozaraNumberFormatted.ifBlank { if (me.username.isNotBlank()) "@${me.username}" else "" }
                if (handle.isNotBlank()) {
                    entries.add("My Card: ${me.displayName} ($handle)" to "${me.displayName}|$handle")
                }
            }
            if (entries.isEmpty()) {
                OzaraUiUtils.showToast(this@ChatActivity, "No directory contacts available")
                return@launch
            }
            val labels = entries.map { it.first }.toTypedArray()
            AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                .setTitle("Share Contact")
                .setItems(labels) { _, idx ->
                    sendNow(entries[idx].second, "CONTACT")
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun showWallpaperPickerSheet() {
        ChatWallpaperStore.showWallpaperPickerSheet(
            activity = this,
            chatId = chatId,
            isGlobalOnly = false,
            onLivePreview = { preview ->
                ChatWallpaperStore.bindWallpaper(binding.ivChatWallpaper, binding.viewWallpaperDim, preview)
                adapter.bubbleAccentColor = ChatWallpaperStore.accentColor(preview.bubbleAccentKey)
                adapter.notifyDataSetChanged()
            },
            onPickCustomPhoto = { onSaved ->
                pendingWallpaperDialogApply = onSaved
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestStoragePermForWallpaper.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
                } else {
                    pickCustomWallpaper.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            },
            onFinished = { applyCurrentWallpaperAndAccent() }
        )
    }

    private fun showChatInfoSheet() {
        val thread = currentThread ?: return
        val photos = allMessages.filter { !it.isDeleted && it.messageType == "IMAGE" }
        val docs = allMessages.filter { !it.isDeleted && it.messageType == "FILE" }
        val starred = allMessages.filter { !it.isDeleted && it.isStarred }
        val links = allMessages.filter { !it.isDeleted }.flatMap { LinkDetection.extractUrls(it.text) }.distinct()

        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 32, 40, 48)
        }
        root.addView(TextView(this).apply {
            text = thread.peerName
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        })
        root.addView(TextView(this).apply {
            text = "${thread.peerHandle} • ${allMessages.size} messages"
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
            setPadding(0, 4, 0, 8)
        })
        if (thread.peerOzaraNumber.isNotBlank()) {
            root.addView(TextView(this).apply {
                text = "${thread.peerOzaraNumber} • Works inside OZARA+ only (Tap to copy)"
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_cyan_accent))
                setPadding(0, 4, 0, 16)
                setOnClickListener {
                    com.ozara.plus.utils.OzaraNumberManager.copyOzaraNumber(
                        this@ChatActivity,
                        thread.peerOzaraNumber
                    )
                }
            })
        }

        // Shared media summary strip (tappable WhatsApp categories)
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.bg_dark_card_12)
            setPadding(8, 10, 8, 10)
        }
        val statItems = listOf(
            Triple(photos.size.toString(), "Photos") {
                sheet.dismiss()
                showSharedMediaDocsSheet(0, photos, links, docs)
            },
            Triple(links.size.toString(), "Links") {
                sheet.dismiss()
                showSharedMediaDocsSheet(1, photos, links, docs)
            },
            Triple(docs.size.toString(), "Docs") {
                sheet.dismiss()
                showSharedMediaDocsSheet(2, photos, links, docs)
            },
            Triple(starred.size.toString(), "Starred") {
                sheet.dismiss()
                showChatStarredSheet(starred)
            }
        )
        statItems.forEach { (num, lbl, onTap) ->
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = (48f * resources.displayMetrics.density).toInt()
                setBackgroundResource(R.drawable.bg_ripple_blue)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { onTap() }
            }
            col.addView(TextView(this).apply {
                text = num
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
            })
            col.addView(TextView(this).apply {
                text = lbl
                textSize = 11f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white_60))
            })
            statsRow.addView(col)
        }
        root.addView(statsRow)

        val actions = buildList {
            if (thread.isGroup || thread.isChannel) {
                add("Group Members & Admin Controls" to { showGroupMembersSheet() })
            }
            add("Media, Links, and Docs (${photos.size + links.size + docs.size})" to {
                showSharedMediaDocsSheet(0, photos, links, docs)
            })
            add("Wallpaper & Bubble Theme" to { showWallpaperPickerSheet() })
            add("Starred Messages (${starred.size})" to { showChatStarredSheet(starred) })
            add("Disappearing Messages Timer" to { showDisappearingDialog() })
            add((if (thread.isMuted) "Unmute Notifications" else "Mute Notifications") to {
                lifecycleScope.launch {
                    OzaraDatabase.getInstance(this@ChatActivity).chatDao().setMuted(chatId, !thread.isMuted)
                    OzaraUiUtils.showToast(this@ChatActivity, if (thread.isMuted) "Unmuted" else "Muted")
                }
            })
            add("Export Transcript (.txt)" to {
                exportChatLauncher.launch("ozara_${thread.peerName.replace(Regex("[^a-zA-Z0-9_]"), "_")}.txt")
            })
            add("Clear Chat History" to {
                AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                    .setTitle("Clear this chat?")
                    .setMessage("All local messages in this thread will be removed.")
                    .setPositiveButton("Clear") { _, _ ->
                        lifecycleScope.launch {
                            OzaraDatabase.getInstance(this@ChatActivity).chatDao().deleteMessagesForChat(chatId)
                            OzaraUiUtils.showToast(this@ChatActivity, "Chat cleared")
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }

        val spacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 20) }
        root.addView(spacer)
        actions.forEach { (label, act) ->
            root.addView(TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (label.startsWith("Clear")) R.color.ozara_error_red else R.color.ozara_white
                    )
                )
                setBackgroundResource(R.drawable.bg_ripple_blue)
                setPadding(16, 26, 16, 26)
                setOnClickListener {
                    sheet.dismiss()
                    act()
                }
            })
        }

        scroll.addView(root)
        sheet.setContentView(scroll)
        sheet.show()
    }

    private fun showSharedMediaDocsSheet(
        initialTab: Int,
        photos: List<ChatMessageEntity>,
        links: List<String>,
        docs: List<ChatMessageEntity>
    ) {
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "Media, Links, and Docs"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(0, 0, 0, dp(12))
        })

        var activeTab = initialTab
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }
        val listHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast(dp(240))
            )
            addView(listHolder)
        }

        lateinit var renderContent: () -> Unit
        val tabLabels = listOf("Photos (${photos.size})", "Links (${links.size})", "Docs (${docs.size})")
        val tabViews = tabLabels.mapIndexed { idx, label ->
            TextView(this).apply {
                text = label
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabLabels.lastIndex) marginEnd = dp(8)
                }
                setOnClickListener {
                    activeTab = idx
                    renderContent()
                }
            }
        }
        tabViews.forEach { tabRow.addView(it) }
        root.addView(tabRow)
        root.addView(scroll)

        renderContent = {
            tabViews.forEachIndexed { idx, tv ->
                tv.setBackgroundResource(if (idx == activeTab) R.drawable.bg_tv_chip_selected else R.drawable.bg_tv_chip_unselected)
            }
            listHolder.removeAllViews()
            when (activeTab) {
                0 -> if (photos.isEmpty()) {
                    listHolder.addView(TextView(this).apply {
                        text = "No photos shared in this chat yet."
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        setPadding(dp(4), dp(16), dp(4), dp(16))
                    })
                } else {
                    photos.forEach { p ->
                        val card = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            minimumHeight = dp(52)
                            setBackgroundResource(R.drawable.bg_dark_card_16)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(8) }
                            setOnClickListener {
                                val src = p.mediaLocalPath.ifBlank { p.extraJson }
                                ProfilePicPreviewOverlay.show(
                                    activity = this@ChatActivity,
                                    sourceView = it,
                                    displayName = p.senderName,
                                    subtitle = p.text.ifBlank { OzaraFormatters.formatTime(p.createdAtMs) },
                                    urlOrPath = src
                                )
                            }
                        }
                        card.addView(TextView(this).apply {
                            text = p.text.ifBlank { "Shared photo" }
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.WHITE)
                        })
                        card.addView(TextView(this).apply {
                            text = "${p.senderName} • ${OzaraFormatters.formatTime(p.createdAtMs)}"
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        })
                        listHolder.addView(card)
                    }
                }
                1 -> if (links.isEmpty()) {
                    listHolder.addView(TextView(this).apply {
                        text = "No links shared in this chat yet."
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        setPadding(dp(4), dp(16), dp(4), dp(16))
                    })
                } else {
                    links.forEach { url ->
                        listHolder.addView(TextView(this).apply {
                            text = url
                            textSize = 13f
                            minHeight = dp(48)
                            gravity = Gravity.CENTER_VERTICAL
                            setTextColor(ContextCompat.getColor(context, R.color.ozara_cyan_accent))
                            setBackgroundResource(R.drawable.bg_dark_card_16)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(8) }
                            setOnClickListener {
                                sheet.dismiss()
                                startActivity(Intent(this@ChatActivity, BrowserActivity::class.java).apply {
                                    putExtra(BrowserActivity.EXTRA_OPEN_URL, url)
                                })
                            }
                        })
                    }
                }
                else -> if (docs.isEmpty()) {
                    listHolder.addView(TextView(this).apply {
                        text = "No documents shared in this chat yet."
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        setPadding(dp(4), dp(16), dp(4), dp(16))
                    })
                } else {
                    docs.forEach { doc ->
                        val card = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            minimumHeight = dp(52)
                            setBackgroundResource(R.drawable.bg_dark_card_16)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(8) }
                        }
                        card.addView(TextView(this).apply {
                            text = doc.text.ifBlank { "Document" }
                            textSize = 14f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(Color.WHITE)
                        })
                        card.addView(TextView(this).apply {
                            text = "${doc.extraJson.ifBlank { "File" }} • ${doc.senderName}"
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                        })
                        listHolder.addView(card)
                    }
                }
            }
        }
        renderContent()
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showChatStarredSheet(starred: List<ChatMessageEntity>) {
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "Starred Messages (${starred.size})"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(12))
        })
        val listHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast(dp(220))
            )
            addView(listHolder)
        }
        if (starred.isEmpty()) {
            listHolder.addView(TextView(this).apply {
                text = "Long-press any message in chat and choose Star to save it here."
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_text_grey))
                setPadding(dp(4), dp(16), dp(4), dp(16))
            })
        } else {
            starred.forEach { msg ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_dark_card_16)
                    setPadding(dp(14), dp(12), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                }
                card.addView(TextView(this).apply {
                    text = "${msg.senderName} • ${OzaraFormatters.formatTime(msg.createdAtMs)}"
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_primary))
                })
                card.addView(TextView(this).apply {
                    text = msg.text.ifBlank { msg.messageType }
                    textSize = 14f
                    setTextColor(Color.WHITE)
                    setPadding(0, dp(4), 0, dp(8))
                })
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(TextView(this).apply {
                    text = "Copy"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setTextColor(Color.WHITE)
                    setPadding(dp(12), 0, dp(12), 0)
                    setOnClickListener {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("OZARA+ Starred", msg.text))
                        OzaraUiUtils.showToast(this@ChatActivity, "Copied message")
                    }
                })
                row.addView(TextView(this).apply {
                    text = "Unstar"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_error_red))
                    setPadding(dp(12), 0, dp(12), 0)
                    setOnClickListener {
                        lifecycleScope.launch {
                            OzaraDatabase.getInstance(this@ChatActivity).chatDao().setStarred(msg.id, false)
                            OzaraUiUtils.showToast(this@ChatActivity, "Removed from Starred")
                            sheet.dismiss()
                        }
                    }
                })
                card.addView(row)
                listHolder.addView(card)
            }
        }
        root.addView(scroll)
        sheet.setContentView(root)
        sheet.show()
    }

    private fun launchCameraCapture() {
        val dir = File(cacheDir, "cam_tmp").apply { mkdirs() }
        val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        pendingCameraUri = uri
        takeCameraPhoto.launch(uri)
    }

    private fun startVoiceRecording() {
        if (recorder != null) return
        val dir = File(filesDir, "ozara_media").apply { mkdirs() }
        val out = File(dir, "voice_${System.currentTimeMillis()}.m4a")
        activeRecordingFile = out
        recordingStartedMs = System.currentTimeMillis()
        val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        runCatching {
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setOutputFile(out.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr
            binding.normalInputBar.visibility = View.GONE
            binding.voiceRecordingBar.visibility = View.VISIBLE
            binding.tvVoiceRecTimer.text = "0:00"
            initWaveformBars()
            voiceTimerHandler.post(voiceTimerRunnable)
        }.onFailure {
            OzaraUiUtils.showToast(this, "Microphone busy")
        }
    }

    private fun stopVoiceRecording(send: Boolean) {
        val activeRec = recorder ?: return
        voiceTimerHandler.removeCallbacks(voiceTimerRunnable)
        runCatching {
            activeRec.stop()
            activeRec.release()
        }
        recorder = null
        binding.voiceRecordingBar.visibility = View.GONE
        binding.normalInputBar.visibility = View.VISIBLE

        val file = activeRecordingFile
        activeRecordingFile = null
        if (send && file != null && file.exists()) {
            val sec = (((System.currentTimeMillis() - recordingStartedMs) / 1000L).toInt()).coerceAtLeast(1)
            sendNow("Voice message", "AUDIO", file.absolutePath, OzaraFormatters.formatDuration(sec))
            OzaraUiUtils.showToast(this, "Voice note sent")
        } else {
            runCatching { file?.delete() }
            OzaraUiUtils.showToast(this, "Recording discarded")
        }
    }

    private fun promptPollCreator(isQuiz: Boolean) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 12)
        }
        val etQ = EditText(this).apply { hint = if (isQuiz) "Quiz question" else "Poll question" }
        val etA = EditText(this).apply { hint = if (isQuiz) "Option 1 (Correct Answer)" else "Option 1" }
        val etB = EditText(this).apply { hint = "Option 2" }
        val etC = EditText(this).apply { hint = "Option 3 (optional)" }
        listOf(etQ, etA, etB, etC).forEach {
            it.setTextColor(ContextCompat.getColor(this, R.color.ozara_white))
            it.setHintTextColor(ContextCompat.getColor(this, R.color.ozara_blue_light))
            container.addView(it)
        }
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle(if (isQuiz) "Create Quiz" else "Create Poll")
            .setView(container)
            .setPositiveButton("Post") { _, _ ->
                val q = etQ.text?.toString().orEmpty().trim()
                val opts = listOf(etA.text.toString(), etB.text.toString(), etC.text.toString()).filter { it.isNotBlank() }
                if (q.isNotBlank() && opts.size >= 2) {
                    val json = OzaraRepository.buildPollJson(q, opts, isQuiz = isQuiz, correctIndex = 0)
                    sendNow(q, "POLL", "", json)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptPickExistingSticker() {
        lifecycleScope.launch {
            OzaraRepository.observeStickers(this@ChatActivity).collect { stickers ->
                if (stickers.isEmpty()) {
                    startActivity(Intent(this@ChatActivity, StickerMakerActivity::class.java))
                } else {
                    val labels = stickers.map { "${it.packName} • ${it.label}" }.toTypedArray()
                    AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                        .setTitle("Send Sticker")
                        .setItems(labels) { _, idx ->
                            val st = stickers.getOrNull(idx) ?: return@setItems
                            sendNow("Sticker", "STICKER", st.imagePath)
                        }
                        .setPositiveButton("New Sticker") { _, _ ->
                            startActivity(Intent(this@ChatActivity, StickerMakerActivity::class.java))
                        }
                        .show()
                }
                return@collect
            }
        }
    }

    private fun showLongPressActions(msg: ChatMessageEntity) {
        if (selectedMessageIds.contains(msg.id)) {
            selectedMessageIds.remove(msg.id)
        } else {
            selectedMessageIds.add(msg.id)
        }
        updateSelectionUi()

        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 28, 36, 40)
        }
        val reactRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f * resources.displayMetrics.density
                setColor(ContextCompat.getColor(this@ChatActivity, R.color.ozara_dark_card))
                setStroke(
                    (1 * resources.displayMetrics.density).toInt().coerceAtLeast(1),
                    ContextCompat.getColor(this@ChatActivity, R.color.ozara_purple_accent)
                )
            }
            setPadding(16, 10, 16, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        EmojiCatalog.quickReactions.forEach { emoji ->
            val tv = TextView(this).apply {
                text = emoji
                textSize = 26f
                setPadding(16, 6, 16, 6)
                setOnClickListener {
                    sheet.dismiss()
                    clearSelection()
                    lifecycleScope.launch {
                        OzaraRepository.reactToMessage(
                            context = this@ChatActivity,
                            chatId = chatId,
                            msgId = msg.id,
                            emoji = emoji,
                            currentEmoji = msg.reactionEmoji,
                            currentCount = msg.reactionCount
                        )
                    }
                }
            }
            reactRow.addView(tv)
            com.ozara.plus.utils.OzaraEmojiAnimator.startLoop(tv, emoji)
        }
        root.addView(reactRow)

        val actions = listOf(
            "Reply",
            "Forward",
            "Copy",
            "More (Edit / Pin / Star / Info)",
            "Delete for Me",
            "Delete for Everyone"
        )
        actions.forEach { label ->
            val row = TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        when (label) {
                            "Delete for Everyone" -> R.color.ozara_error_red
                            "Delete for Me" -> R.color.ozara_blue_light
                            else -> R.color.ozara_white
                        }
                    )
                )
                setBackgroundResource(R.drawable.bg_ripple_blue)
                setPadding(16, 24, 16, 24)
                setOnClickListener {
                    sheet.dismiss()
                    clearSelection()
                    handleMessageAction(msg, label)
                }
            }
            root.addView(row)
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private fun handleMessageAction(msg: ChatMessageEntity, action: String) {
        when (action) {
            "Reply" -> startReply(msg)
            "Edit" -> {
                if (msg.senderId == myUid && !msg.isDeleted) {
                    editingMessage = msg
                    binding.etMessageInput.setText(msg.text)
                    binding.replyPreviewBar.visibility = View.VISIBLE
                    binding.tvReplySender.text = "Editing message"
                    binding.tvReplyText.text = msg.text
                } else {
                    OzaraUiUtils.showToast(this, "You can edit your own messages")
                }
            }
            "Copy" -> showCopySubOptionsSheet(msg)
            "Forward" -> promptForward(msg)
            "More (Edit / Pin / Star / Info)" -> showMoreMessageSheet(msg)
            "Pin Message" -> lifecycleScope.launch {
                OzaraRepository.pinChatMessage(this@ChatActivity, chatId, msg.text)
            }
            "Star", "Unstar" -> lifecycleScope.launch {
                OzaraDatabase.getInstance(this@ChatActivity).chatDao().setStarred(msg.id, !msg.isStarred)
            }
            "Delete for Me" -> deleteForMeWithUndo(msg)
            "Delete for Everyone" -> confirmDeleteForEveryone(msg)
            "Info" -> showMessageInfoDialog(msg)
        }
    }

    private fun showMessageInfoDialog(msg: ChatMessageEntity) {
        lifecycleScope.launch {
            val fs = com.ozara.plus.firebase.OzaraFirebase.firestore(this@ChatActivity)
            val snap = runCatching {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    com.google.android.gms.tasks.Tasks.await(
                        fs.collection("chats").document(chatId).collection("messages").document(msg.id).get()
                    )
                }
            }.getOrNull()
            val deliveredCount = (snap?.get("receivedByUids") as? List<*>)
                ?.count { it?.toString() != myUid } ?: 0
            val readCount = (snap?.get("readByUids") as? List<*>)
                ?.count { it?.toString() != myUid } ?: 0
            val statusLabel = when (msg.deliveryState) {
                "FAILED" -> "Failed (not delivered to server)"
                "SENDING" -> "Sending..."
                "SENT_SINGLE" -> "Sent to server"
                "DELIVERED" -> "Delivered ($deliveredCount)"
                "READ" -> "Read ($readCount)"
                else -> msg.deliveryState
            }
            val builder = AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                .setTitle("Message Info")
                .setMessage(
                    "Sender: ${msg.senderName}\n" +
                        "Status: $statusLabel\n" +
                        "Sent: ${OzaraFormatters.formatTime(msg.createdAtMs)}"
                )
                .setPositiveButton("OK", null)
            if (msg.deliveryState == "FAILED") {
                builder.setNeutralButton("Retry") { _, _ ->
                    lifecycleScope.launch { OzaraRepository.retryFailedMessage(this@ChatActivity, msg.id) }
                }
            }
            builder.show()
        }
    }

    private fun showMentionPickerDialog() {
        lifecycleScope.launch {
            val fs = com.ozara.plus.firebase.OzaraFirebase.firestore(this@ChatActivity)
            val snap = runCatching {
                withContext(Dispatchers.IO) {
                    com.google.android.gms.tasks.Tasks.await(fs.collection("chats").document(chatId).get())
                }
            }.getOrNull() ?: return@launch
            val memberUids = (snap.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val profiles = snap.get("memberProfiles") as? Map<*, *>
            val handles = memberUids.filter { it != myUid }.mapNotNull { uid ->
                val p = profiles?.get(uid) as? Map<*, *>
                val uname = p?.get("username")?.toString().orEmpty()
                val name = p?.get("name")?.toString().orEmpty()
                if (uname.isNotBlank()) uname to name else null
            }
            if (handles.isEmpty()) return@launch
            val labels = handles.map { "@${it.first} (${it.second})" }.toTypedArray()
            AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                .setTitle("Mention member")
                .setItems(labels) { _, idx ->
                    val handle = handles[idx].first
                    binding.etMessageInput.append("$handle ")
                }
                .show()
        }
    }

    private fun showGroupMembersSheet() {
        lifecycleScope.launch {
            val fs = com.ozara.plus.firebase.OzaraFirebase.firestore(this@ChatActivity)
            val snap = runCatching {
                withContext(Dispatchers.IO) {
                    com.google.android.gms.tasks.Tasks.await(fs.collection("chats").document(chatId).get())
                }
            }.getOrNull()
            if (snap == null || !snap.exists()) {
                OzaraUiUtils.showToast(this@ChatActivity, "Unable to load group members")
                return@launch
            }
            val ownerId = snap.getString("ownerId").orEmpty()
            val memberUids = (snap.get("memberUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val adminUids = (snap.get("adminUids") as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
            val profiles = snap.get("memberProfiles") as? Map<*, *>
            val iAmAdmin = myUid == ownerId || myUid in adminUids

            val sheet = BottomSheetDialog(this@ChatActivity, R.style.OzaraBottomSheetDialogTheme)
            val root = LinearLayout(this@ChatActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 32, 40, 44)
            }
            root.addView(TextView(this@ChatActivity).apply {
                text = "Members (${memberUids.size})"
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, 16)
            })
            memberUids.forEach { uid ->
                val p = profiles?.get(uid) as? Map<*, *>
                val name = p?.get("name")?.toString()?.ifBlank { uid } ?: if (uid == myUid) "You" else uid
                val role = when {
                    uid == ownerId -> "Owner"
                    uid in adminUids -> "Admin"
                    else -> "Member"
                }
                val row = TextView(this@ChatActivity).apply {
                    text = "$name • $role"
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    setPadding(24, 20, 24, 20)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                    if (iAmAdmin && uid != myUid && uid != ownerId) {
                        setOnClickListener {
                            val isAdm = uid in adminUids
                            val opts = arrayOf(
                                if (isAdm) "Demote Admin" else "Promote to Admin",
                                "Remove from Group"
                            )
                            AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                                .setTitle(name)
                                .setItems(opts) { _, which ->
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        val ref = fs.collection("chats").document(chatId)
                                        if (which == 0) {
                                            com.google.android.gms.tasks.Tasks.await(
                                                ref.update(
                                                    "adminUids",
                                                    if (isAdm) com.google.firebase.firestore.FieldValue.arrayRemove(uid)
                                                    else com.google.firebase.firestore.FieldValue.arrayUnion(uid)
                                                )
                                            )
                                        } else {
                                            com.google.android.gms.tasks.Tasks.await(
                                                ref.update(
                                                    mapOf(
                                                        "memberUids" to com.google.firebase.firestore.FieldValue.arrayRemove(uid),
                                                        "adminUids" to com.google.firebase.firestore.FieldValue.arrayRemove(uid)
                                                    )
                                                )
                                            )
                                        }
                                        withContext(Dispatchers.Main) {
                                            sheet.dismiss()
                                            OzaraUiUtils.showToast(this@ChatActivity, "Updated group member")
                                        }
                                    }
                                }
                                .show()
                        }
                    }
                }
                root.addView(row)
            }
            sheet.setContentView(root)
            sheet.show()
        }
    }

    private fun showCopySubOptionsSheet(msg: ChatMessageEntity) {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 28, 36, 40)
        }
        root.addView(TextView(this).apply {
            text = "Copy"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(8, 0, 8, 16)
        })
        val firstUrl = LinkDetection.extractUrls(msg.text).firstOrNull().orEmpty()
        val copyAll = "[${OzaraFormatters.formatTime(msg.createdAtMs)}] ${msg.senderName}: ${msg.text.ifBlank { msg.messageType }}"
        val opts = buildList {
            add("Copy Text" to msg.text.ifBlank { msg.messageType })
            if (firstUrl.isNotBlank()) add("Copy Link" to firstUrl)
            add("Copy All (with timestamp)" to copyAll)
        }
        opts.forEach { (label, value) ->
            root.addView(TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
                setBackgroundResource(R.drawable.bg_ripple_blue)
                setPadding(16, 24, 16, 24)
                setOnClickListener {
                    sheet.dismiss()
                    copyText(value)
                }
            })
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private fun showMoreMessageSheet(msg: ChatMessageEntity) {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 28, 36, 40)
        }
        root.addView(TextView(this).apply {
            text = "More Actions"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
            setPadding(8, 0, 8, 16)
        })
        val opts = buildList {
            add("Edit" to { handleMessageAction(msg, "Edit") })
            add("Pin Message" to { handleMessageAction(msg, "Pin Message") })
            add((if (msg.isStarred) "Unstar" else "Star") to { handleMessageAction(msg, if (msg.isStarred) "Unstar" else "Star") })
            if (msg.mediaLocalPath.isNotBlank() && !msg.isDeleted) {
                add("Save Media to Phone" to {
                    lifecycleScope.launch {
                        com.ozara.plus.utils.ChatLocalBackupHelper.saveMediaToPhone(
                            this@ChatActivity,
                            msg.mediaLocalPath,
                            msg.messageType
                        ).onSuccess { savedPath ->
                            OzaraDatabase.getInstance(this@ChatActivity).chatDao()
                                .insertMessage(msg.copy(mediaLocalPath = savedPath))
                            OzaraUiUtils.showToast(this@ChatActivity, "Saved to phone (Downloads/OZARA+)")
                        }.onFailure {
                            OzaraUiUtils.showToast(this@ChatActivity, "Unable to save media")
                        }
                    }
                })
            }
            add("Info" to { handleMessageAction(msg, "Info") })
            add("Report Message" to {
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching {
                        com.google.android.gms.tasks.Tasks.await(
                            com.ozara.plus.firebase.OzaraFirebase.firestore(this@ChatActivity)
                                .collection("cinemaReports")
                                .add(
                                    mapOf(
                                        "reporterId" to myUid,
                                        "targetUid" to msg.senderId,
                                        "chatId" to chatId,
                                        "messageId" to msg.id,
                                        "reason" to msg.text.take(120),
                                        "status" to "OPEN",
                                        "createdAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                                    )
                                )
                        )
                    }
                    withContext(Dispatchers.Main) {
                        OzaraUiUtils.showToast(this@ChatActivity, "Message reported for review")
                    }
                }
            })
        }
        opts.forEach { (label, act) ->
            root.addView(TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (label.startsWith("Report")) R.color.ozara_error_red else R.color.ozara_white
                    )
                )
                setBackgroundResource(R.drawable.bg_ripple_blue)
                setPadding(16, 24, 16, 24)
                setOnClickListener {
                    sheet.dismiss()
                    act()
                }
            })
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private fun deleteForMeWithUndo(msg: ChatMessageEntity) {
        lifecycleScope.launch {
            OzaraRepository.deleteMessageForMe(this@ChatActivity, msg.id)
            Snackbar.make(binding.root, "Deleted on your phone", 4500)
                .setAction("UNDO") {
                    lifecycleScope.launch {
                        com.ozara.plus.utils.LocalMessageStorePrefs.unmarkDeletedForMe(this@ChatActivity, msg.id)
                        OzaraDatabase.getInstance(this@ChatActivity).chatDao().insertMessage(msg)
                    }
                }
                .setActionTextColor(ContextCompat.getColor(this@ChatActivity, R.color.ozara_blue_primary))
                .setBackgroundTint(ContextCompat.getColor(this@ChatActivity, R.color.ozara_dark_card))
                .setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.ozara_white))
                .show()
        }
    }

    private fun confirmDeleteForEveryone(msg: ChatMessageEntity) {
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Delete this message?")
            .setMessage("Delete on your phone only, or remove for everyone in this chat?")
            .setPositiveButton("Delete for Everyone") { _, _ ->
                lifecycleScope.launch {
                    OzaraRepository.deleteMessageForEveryone(this@ChatActivity, chatId, msg.id)
                    OzaraUiUtils.showToast(this@ChatActivity, "Deleted for everyone")
                }
            }
            .setNeutralButton("Delete for Me") { _, _ ->
                deleteForMeWithUndo(msg)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptForward(msg: ChatMessageEntity) {
        lifecycleScope.launch {
            val targets = OzaraRepository.observeChats(this@ChatActivity)
                .first()
                .filterNot { it.chatId == chatId }
            if (targets.isEmpty()) {
                OzaraUiUtils.showToast(this@ChatActivity, "No other chats available to forward")
                return@launch
            }
            showMultiForwardSheet(msg, targets)
        }
    }

    private fun showMultiForwardSheet(msg: ChatMessageEntity, targets: List<ChatThreadEntity>) {
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val density = resources.displayMetrics.density
        val selectedTargets = linkedSetOf<ChatThreadEntity>()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).toInt(), (16 * density).toInt(), (16 * density).toInt(), (20 * density).toInt())
        }
        val titleTv = TextView(this).apply {
            text = "Forward to..."
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.ozara_white))
        }
        root.addView(titleTv)

        val searchBox = EditText(this).apply {
            hint = "Search name, group or chat..."
            setTextColor(Color.WHITE)
            setHintTextColor(ContextCompat.getColor(context, R.color.ozara_white_60))
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * density).toInt()
            ).apply {
                topMargin = (10 * density).toInt()
                bottomMargin = (10 * density).toInt()
            }
            isSingleLine = true
        }
        root.addView(searchBox)

        val listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (260 * density).toInt()
            )
            addView(listContainer)
        }
        root.addView(scroll)

        val chipsStrip = TextView(this).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
            setPadding(4, (8 * density).toInt(), 4, (8 * density).toInt())
            visibility = View.GONE
        }
        root.addView(chipsStrip)

        val btnForward = TextView(this).apply {
            text = "Forward (0)"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            alpha = 0.5f
            setBackgroundResource(R.drawable.bg_blue_button_28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (48 * density).toInt()
            )
        }
        root.addView(btnForward)

        fun renderTargets(filter: String) {
            listContainer.removeAllViews()
            val clean = filter.trim().lowercase()
            targets.filter { clean.isBlank() || it.peerName.lowercase().contains(clean) }.forEach { t ->
                val isSel = selectedTargets.any { it.chatId == t.chatId }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(if (isSel) R.drawable.bg_dark_card_12 else R.drawable.bg_ripple_blue)
                    setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
                }
                val nameCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                nameCol.addView(TextView(this).apply {
                    text = t.peerName
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                })
                nameCol.addView(TextView(this).apply {
                    text = t.lastSeenText.ifBlank { if (t.isGroup) "Group" else "Chat" }
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.ozara_blue_light))
                })
                val badge = TextView(this).apply {
                    text = if (isSel) "✓" else "○"
                    textSize = 18f
                    setTextColor(
                        ContextCompat.getColor(
                            context,
                            if (isSel) R.color.ozara_blue_primary else R.color.ozara_white_60
                        )
                    )
                }
                row.addView(nameCol)
                row.addView(badge)
                row.setOnClickListener {
                    val existing = selectedTargets.firstOrNull { it.chatId == t.chatId }
                    if (existing != null) selectedTargets.remove(existing) else selectedTargets.add(t)
                    val count = selectedTargets.size
                    titleTv.text = if (count > 0) "Forward to... ($count selected)" else "Forward to..."
                    btnForward.text = "Forward to $count >"
                    btnForward.alpha = if (count > 0) 1f else 0.5f
                    chipsStrip.visibility = if (count > 0) View.VISIBLE else View.GONE
                    chipsStrip.text = selectedTargets.joinToString(" • ") { it.peerName.substringBefore(" ") }
                    renderTargets(searchBox.text?.toString().orEmpty())
                }
                listContainer.addView(row)
            }
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = renderTargets(s?.toString().orEmpty())
        })
        renderTargets("")

        btnForward.setOnClickListener {
            if (selectedTargets.isEmpty()) return@setOnClickListener
            val batch = selectedTargets.toList()
            sheet.dismiss()
            lifecycleScope.launch {
                batch.forEach { target ->
                    OzaraRepository.sendChatMessage(
                        context = this@ChatActivity,
                        chatId = target.chatId,
                        text = msg.text,
                        messageType = msg.messageType,
                        mediaLocalPath = msg.mediaLocalPath,
                        extraJson = msg.extraJson,
                        isForwarded = true
                    )
                }
                OzaraUiUtils.showToast(this@ChatActivity, "Forwarded to ${batch.size} chat(s)")
            }
        }
        sheet.setContentView(root)
        sheet.show()
    }

    private fun startReply(msg: ChatMessageEntity) {
        replyingTo = msg
        editingMessage = null
        binding.replyPreviewBar.visibility = View.VISIBLE
        binding.tvReplySender.text = msg.senderName
        binding.tvReplyText.text = msg.text.ifBlank { msg.messageType }
    }

    private fun updateSelectionUi() {
        val hasSel = selectedMessageIds.isNotEmpty()
        binding.selectionAppBar.visibility = if (hasSel) View.VISIBLE else View.GONE
        binding.chatAppBar.visibility = if (hasSel) View.GONE else View.VISIBLE
        binding.tvSelectCount.text = selectedMessageIds.size.toString()
        adapter.selectedIds = selectedMessageIds.toSet()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selectedMessageIds.clear()
        updateSelectionUi()
    }

    private fun showChatMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, "Search in chat")
        popup.menu.add(0, 7, 1, "Wallpaper & bubble theme")
        popup.menu.add(0, 8, 2, "Chat info & shared media")
        popup.menu.add(0, 2, 3, "Disappearing messages")
        popup.menu.add(0, 3, 4, "Toggle Secret Chat (E2EE)")
        popup.menu.add(0, 4, 5, "Mute notifications")
        popup.menu.add(0, 5, 6, "Clear chat")
        popup.menu.add(0, 6, 7, "Block / Report")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> {
                    binding.inChatSearchBar.visibility = View.VISIBLE
                    binding.etInChatSearch.requestFocus()
                }
                7 -> showWallpaperPickerSheet()
                8 -> showChatInfoSheet()
                2 -> showDisappearingDialog()
                3 -> lifecycleScope.launch {
                    val cur = currentThread ?: return@launch
                    OzaraDatabase.getInstance(this@ChatActivity).chatDao().updateSecretMode(chatId, !cur.isSecretChat)
                }
                4 -> lifecycleScope.launch {
                    val cur = currentThread ?: return@launch
                    OzaraDatabase.getInstance(this@ChatActivity).chatDao().setMuted(chatId, !cur.isMuted)
                    OzaraUiUtils.showToast(this@ChatActivity, if (cur.isMuted) "Unmuted" else "Muted")
                }
                5 -> lifecycleScope.launch {
                    OzaraRepository.clearChatHistory(this@ChatActivity, chatId)
                    OzaraUiUtils.showToast(this@ChatActivity, "Chat cleared")
                }
                6 -> showBlockReportDialog()
            }
            true
        }
        popup.show()
    }

    private fun showDisappearingDialog() {
        val labels = arrayOf("Off", "24 hours", "7 days", "90 days")
        val secs = intArrayOf(0, 86_400, 604_800, 7_776_000)
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Disappearing Messages")
            .setItems(labels) { _, idx ->
                lifecycleScope.launch {
                    OzaraRepository.updateDisappearingTimer(this@ChatActivity, chatId, secs[idx])
                    OzaraUiUtils.showToast(this@ChatActivity, "Timer: ${labels[idx]}")
                }
            }
            .show()
    }

    private fun showBlockReportDialog() {
        val thread = currentThread
        val peer = thread?.peerName ?: "this user"
        AlertDialog.Builder(this, R.style.OzaraAlertDialogTheme)
            .setTitle("Block $peer?")
            .setMessage("Blocked contacts cannot call or send you messages on OZARA+.")
            .setPositiveButton("Block") { _, _ ->
                lifecycleScope.launch {
                    if (thread != null) {
                        val db = OzaraDatabase.getInstance(this@ChatActivity)
                        db.chatDao().setBlockedByPeerUid(thread.peerUid, true)
                        db.directoryDao().setBlocked(thread.peerUid, true)
                    }
                    OzaraUiUtils.showToast(this@ChatActivity, "Blocked & reported $peer")
                    finish()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sendNow(text: String, type: String, mediaPath: String = "", extra: String = "") {
        val rep = replyingTo
        replyingTo = null
        binding.replyPreviewBar.visibility = View.GONE
        OzaraMotion.animateSendFlight(binding.btnSendOrMic)
        OzaraSoundManager.playMessageSent(this)
        lifecycleScope.launch {
            OzaraRepository.sendChatMessage(
                context = this@ChatActivity,
                chatId = chatId,
                text = text,
                messageType = type,
                mediaLocalPath = mediaPath,
                extraJson = extra,
                replyToId = rep?.id.orEmpty(),
                replyToSender = rep?.senderName.orEmpty(),
                replyToPreview = rep?.text?.ifBlank { rep.messageType }.orEmpty()
            )
        }
    }

    private fun launchCall(callType: String) {
        val thread = currentThread ?: return
        if (thread.isChannel) {
            OzaraUiUtils.showToast(this, "Calls are not available in channels")
            return
        }
        if (thread.isGroup || thread.peerUid.startsWith("group_") || thread.peerUid.isBlank()) {
            lifecycleScope.launch {
                val fs = com.ozara.plus.firebase.OzaraFirebase.firestore(this@ChatActivity)
                val snap = runCatching { fs.collection("chats").document(chatId).get().await() }.getOrNull()
                val members = (snap?.get("memberUids") as? List<*>)
                    ?.mapNotNull { it?.toString()?.trim() }
                    ?.filter { it.isNotBlank() && it != myUid }
                    ?.distinct()
                    .orEmpty()
                if (members.isEmpty()) {
                    OzaraUiUtils.showToast(this@ChatActivity, "No members available to call in this group")
                    return@launch
                }
                val profiles = snap?.get("memberProfiles") as? Map<*, *>
                val dirDao = OzaraDatabase.getInstance(this@ChatActivity).directoryDao()
                val labels = members.map { uid ->
                    val dirName = dirDao.findByUid(uid)?.displayName.orEmpty()
                    val profName = (profiles?.get(uid) as? Map<*, *>)?.get("name")?.toString().orEmpty()
                    dirName.ifBlank { profName }.ifBlank { "Member" }
                }
                if (members.size == 1) {
                    OzaraMotion.openActivityIos(this@ChatActivity, Intent(this@ChatActivity, CallActivity::class.java).apply {
                        putExtra(CallActivity.EXTRA_PEER_UID, members[0])
                        putExtra(CallActivity.EXTRA_PEER_NAME, labels[0])
                        putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
                    })
                } else {
                    AlertDialog.Builder(this@ChatActivity, R.style.OzaraAlertDialogTheme)
                        .setTitle(if (callType == "VIDEO") "Video call member" else "Voice call member")
                        .setItems(labels.toTypedArray()) { _, idx ->
                            OzaraMotion.openActivityIos(this@ChatActivity, Intent(this@ChatActivity, CallActivity::class.java).apply {
                                putExtra(CallActivity.EXTRA_PEER_UID, members[idx])
                                putExtra(CallActivity.EXTRA_PEER_NAME, labels[idx])
                                putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
                            })
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            return
        }
        OzaraMotion.openActivityIos(this, Intent(this, CallActivity::class.java).apply {
            putExtra(CallActivity.EXTRA_PEER_UID, thread.peerUid)
            putExtra(CallActivity.EXTRA_PEER_NAME, thread.peerName)
            putExtra(CallActivity.EXTRA_CALL_TYPE, callType)
        })
    }

    private fun copyText(text: String) {
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("ozara_msg", text))
        OzaraUiUtils.showToast(this, "Copied")
    }

    override fun onResume() {
        super.onResume()
        OzaraAppState.currentChatId = chatId
        if (currentThread?.isGroup == true) {
            OzaraAppState.currentGroupId = chatId
        }
    }

    override fun onPause() {
        super.onPause()
        if (OzaraAppState.currentChatId == chatId) {
            OzaraAppState.currentChatId = null
        }
        if (OzaraAppState.currentGroupId == chatId) {
            OzaraAppState.currentGroupId = null
        }
        val draft = binding.etMessageInput.text?.toString().orEmpty().trim()
        lifecycleScope.launch {
            OzaraDatabase.getInstance(this@ChatActivity).chatDao().updateDraft(chatId, draft)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        com.ozara.plus.firebase.OzaraFirestoreSync.stopChatMessages(chatId)
        voiceTimerHandler.removeCallbacks(voiceTimerRunnable)
        adapter.releaseAudio()
        runCatching { recorder?.release() }
        recorder = null
    }

    companion object {
        const val EXTRA_CHAT_ID = "extra_chat_id"
    }
}
