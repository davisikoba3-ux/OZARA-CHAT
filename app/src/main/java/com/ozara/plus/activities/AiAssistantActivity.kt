package com.ozara.plus.activities

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.ai.AiAssistantUiState
import com.ozara.plus.ai.AiAssistantViewModel
import com.ozara.plus.ai.AiBackendMode
import com.ozara.plus.ai.AiTurnUiState
import com.ozara.plus.ai.NgrokConnectionState
import com.ozara.plus.ai.OzaAiMessage
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class AiAssistantActivity : AppCompatActivity() {

    private val viewModel: AiAssistantViewModel by viewModels()

    private lateinit var messagesContainer: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var etInput: EditText
    private lateinit var btnImagineToggle: TextView
    private lateinit var btnNgrokStatus: TextView
    private lateinit var attachmentPreviewBar: LinearLayout
    private lateinit var ivAttachmentPreview: ImageView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatusBanner: TextView

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.attachPhotoFromUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        val dp = { v: Int -> (v * density).toInt() }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#060A14"))
            fitsSystemWindows = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Meta AI-style Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0C1324"))
            setPadding(dp(8), dp(8), dp(12), dp(8))
        }

        val btnBack = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setImageResource(R.drawable.ic_back_24)
            setColorFilter(Color.WHITE)
            background = ContextCompat.getDrawable(context, R.drawable.bg_ripple_blue)
            contentDescription = "Back"
            setOnClickListener { finish() }
        }

        val orbBadge = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginStart = dp(4)
                marginEnd = dp(10)
            }
            setBackgroundResource(R.drawable.bg_oza_ai_ring)
            addView(ImageView(this@AiAssistantActivity).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                setImageResource(R.drawable.ic_oza_ai_orb)
                contentDescription = "Oza AI"
            })
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "Oza AI"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleCol.addView(TextView(this).apply {
            text = "Meta-style Assistant • Chat & Imagine"
            textSize = 11f
            setTextColor(Color.parseColor("#93C5FD"))
        })

        btnNgrokStatus = TextView(this).apply {
            text = "ngrok"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_dark_card_16)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            contentDescription = "ngrok tunnel status"
            setOnClickListener { showNgrokBottomSheet() }
        }

        header.addView(btnBack)
        header.addView(orbBadge)
        header.addView(titleCol)
        header.addView(btnNgrokStatus)
        root.addView(header)

        // Subtle animated status bar during streaming or 30-60s image synthesis
        val loadingStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0F1A33"))
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }
        progressBar = ProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) }
            visibility = View.GONE
        }
        tvStatusBanner = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#93C5FD"))
            visibility = View.GONE
        }
        loadingStrip.addView(progressBar)
        loadingStrip.addView(tvStatusBanner)
        root.addView(loadingStrip)

        // Quick Meta AI suggestion chips
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#080E1C"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val suggestions = listOf(
            "Imagine: Futuristic Lagos" to "/imagine futuristic Lagos skyline at sunset cyberpunk",
            "Imagine: Neon Lion" to "/imagine glowing neon lion portrait dark background",
            "Imagine: Anime Hero" to "/imagine anime cyber warrior glowing blue sword",
            "Explain AI simply" to "Explain how AI image generation works in 3 short sentences",
            "Write a WhatsApp bio" to "Give me 3 cool short bio lines for OZARA+"
        )
        suggestions.forEach { (label, prompt) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                setTextColor(Color.parseColor("#E2E8F0"))
                setBackgroundResource(R.drawable.bg_dark_card_16)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    viewModel.sendPrompt(prompt)
                }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        // Scrollable chat history
        scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        messagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scrollView.addView(messagesContainer)
        root.addView(scrollView)

        // Optional attached photo preview strip
        attachmentPreviewBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111B30"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
        }
        ivAttachmentPreview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Attached reference image"
        }
        val tvAttachHint = TextView(this).apply {
            text = "Reference photo attached (ask or type edit instruction)"
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        }
        val btnClearAttach = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(Color.WHITE)
            background = ContextCompat.getDrawable(context, R.drawable.bg_ripple_blue)
            contentDescription = "Remove attached image"
            setOnClickListener { viewModel.clearAttachedPhoto() }
        }
        attachmentPreviewBar.addView(ivAttachmentPreview)
        attachmentPreviewBar.addView(tvAttachHint)
        attachmentPreviewBar.addView(btnClearAttach)
        root.addView(attachmentPreviewBar)

        // Bottom composer bar
        val inputBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0C1324"))
            setPadding(dp(8), dp(8), dp(10), dp(10))
        }

        val btnPhoto = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            setImageResource(R.drawable.ic_camera_24)
            setColorFilter(Color.parseColor("#93C5FD"))
            background = ContextCompat.getDrawable(context, R.drawable.bg_ripple_blue)
            contentDescription = "Attach photo for AI vision or editing"
            setOnClickListener {
                pickPhotoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }

        btnImagineToggle = TextView(this).apply {
            text = "Imagine"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_dark_card_16)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener { viewModel.toggleImagineMode() }
        }

        etInput = EditText(this).apply {
            hint = "Ask Oza AI or /imagine..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = ContextCompat.getDrawable(context, R.drawable.bg_input_bar_28)
            textSize = 14f
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val btnSend = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(6) }
            setImageResource(R.drawable.ic_send_24)
            setColorFilter(Color.WHITE)
            setBackgroundResource(R.drawable.bg_oza_ai_ring)
            contentDescription = "Send to Oza AI"
            setOnClickListener {
                val q = etInput.text?.toString().orEmpty().trim()
                if (q.isNotBlank()) {
                    etInput.setText("")
                    viewModel.sendPrompt(q)
                }
            }
        }

        inputBar.addView(btnPhoto)
        inputBar.addView(btnImagineToggle)
        inputBar.addView(etInput)
        inputBar.addView(btnSend)
        root.addView(inputBar)

        setContentView(root)

        val initialPrompt = intent.getStringExtra(EXTRA_INITIAL_PROMPT).orEmpty().trim()
        if (initialPrompt.isNotBlank()) {
            viewModel.sendPrompt(initialPrompt)
        }

        observeUiState()
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: AiAssistantUiState) {
        btnImagineToggle.setBackgroundResource(
            if (state.forceImagineMode) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_16
        )
        etInput.hint = if (state.forceImagineMode) {
            "Describe the image you want Oza AI to create..."
        } else {
            "Ask Oza AI or type /imagine..."
        }

        if (state.attachedPreviewUri.isNotBlank()) {
            attachmentPreviewBar.visibility = View.VISIBLE
            OzaraUiUtils.bindMediaImage(ivAttachmentPreview, state.attachedPreviewUri)
        } else {
            attachmentPreviewBar.visibility = View.GONE
        }

        when (val ts = state.turnState) {
            is AiTurnUiState.Loading -> {
                progressBar.visibility = View.VISIBLE
                tvStatusBanner.visibility = View.VISIBLE
                tvStatusBanner.text = "Oza AI is thinking..."
            }
            is AiTurnUiState.Streaming -> {
                progressBar.visibility = View.VISIBLE
                tvStatusBanner.visibility = View.VISIBLE
                tvStatusBanner.text = "Streaming response..."
            }
            is AiTurnUiState.GeneratingImage -> {
                progressBar.visibility = View.VISIBLE
                tvStatusBanner.visibility = View.VISIBLE
                tvStatusBanner.text = "Synthesizing AI image (may take 30–60s)..."
            }
            else -> {
                progressBar.visibility = View.GONE
                tvStatusBanner.visibility = View.GONE
            }
        }

        btnNgrokStatus.text = when (val ns = state.ngrokState) {
            is NgrokConnectionState.Checking -> "ngrok: ..."
            is NgrokConnectionState.Connected -> {
                val active = state.backendMode == AiBackendMode.NGROK_TUNNEL
                if (active) "ngrok: ON (${ns.endpoints.size.coerceAtLeast(1)})" else "ngrok (${ns.endpoints.size})"
            }
            is NgrokConnectionState.Error -> {
                if (state.backendMode == AiBackendMode.NGROK_TUNNEL && state.selectedNgrokEndpoint != null) {
                    "ngrok: ON"
                } else {
                    "ngrok: Setup"
                }
            }
            is NgrokConnectionState.NotConfigured -> {
                if (state.backendMode == AiBackendMode.NGROK_TUNNEL && state.selectedNgrokEndpoint != null) {
                    "ngrok: ON"
                } else {
                    "ngrok: Setup"
                }
            }
        }

        renderMessages(state.messages)
    }

    private fun renderMessages(messages: List<OzaAiMessage>) {
        val dp = resources.displayMetrics.density
        messagesContainer.removeAllViews()
        messages.forEach { msg ->
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(
                    when {
                        msg.isUser -> R.drawable.bg_blue_button_20
                        else -> R.drawable.bg_dark_card_16
                    }
                )
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (10 * dp).toInt()
                    marginStart = if (msg.isUser) (48 * dp).toInt() else 0
                    marginEnd = if (msg.isUser) 0 else (36 * dp).toInt()
                }
            }

            val topLabel = TextView(this).apply {
                text = if (msg.isUser) "You" else msg.sourceBadge.ifBlank { "Oza AI" }
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    when {
                        msg.isUser -> Color.parseColor("#E0F2FE")
                        msg.isError -> ContextCompat.getColor(context, R.color.ozara_error_red)
                        else -> Color.parseColor("#60A5FA")
                    }
                )
            }
            bubble.addView(topLabel)

            val tvBody = TextView(this).apply {
                text = msg.text
                textSize = 14f
                setTextColor(
                    if (msg.isError) ContextCompat.getColor(context, R.color.ozara_error_red)
                    else Color.WHITE
                )
                setPadding(0, (4 * dp).toInt(), 0, 0)
            }
            bubble.addView(tvBody)

            if (msg.imagePath.isNotBlank()) {
                val iv = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (240 * dp).toInt()
                    ).apply { topMargin = (10 * dp).toInt() }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = "AI image for ${msg.text}"
                    OzaraUiUtils.bindMediaImage(this, msg.imagePath)
                    setOnClickListener { openFullscreenPreview(msg.imagePath) }
                }
                bubble.addView(iv)

                if (!msg.isUser && msg.imagePath.startsWith("/")) {
                    val btnSendToChat = TextView(this).apply {
                        text = "Send AI Image to Chat →"
                        textSize = 12f
                        setTypeface(null, Typeface.BOLD)
                        gravity = Gravity.CENTER
                        minHeight = (48 * dp).toInt()
                        setTextColor(Color.WHITE)
                        setBackgroundResource(R.drawable.bg_blue_button_28)
                        setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = (8 * dp).toInt() }
                        setOnClickListener { promptPickChatToShareImage(msg.imagePath, msg.text) }
                    }
                    bubble.addView(btnSendToChat)
                }
            }

            messagesContainer.addView(bubble)
        }
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun openFullscreenPreview(imagePath: String) {
        val dp = resources.displayMetrics.density
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val iv = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Generated AI Artwork"
            OzaraUiUtils.bindMediaImage(this, imagePath)
        }
        val close = ImageButton(this).apply {
            layoutParams = FrameLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt(), Gravity.TOP or Gravity.START).apply {
                topMargin = (16 * dp).toInt()
                marginStart = (16 * dp).toInt()
            }
            setImageResource(R.drawable.ic_close_24)
            setColorFilter(Color.WHITE)
            setBackgroundResource(R.drawable.bg_dark_card_16)
            contentDescription = "Close preview"
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(iv)
        root.addView(close)
        dialog.setContentView(root)
        dialog.show()
    }

    private fun promptPickChatToShareImage(localImagePath: String, promptCaption: String) {
        if (!File(localImagePath).exists()) {
            OzaraUiUtils.showToast(this, "Generated image file not found")
            return
        }
        lifecycleScope.launch {
            val chats = OzaraRepository.observeChats(this@AiAssistantActivity).first()
            if (chats.isEmpty()) {
                OzaraUiUtils.showToast(this@AiAssistantActivity, "No OZARA+ chats yet")
                return@launch
            }
            val dp = resources.displayMetrics.density
            val sheet = BottomSheetDialog(this@AiAssistantActivity, R.style.OzaraBottomSheetDialogTheme)
            val root = LinearLayout(this@AiAssistantActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt())
            }
            root.addView(TextView(this@AiAssistantActivity).apply {
                text = "Send AI Image to OZARA+ Chat"
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
            val scroll = ScrollView(this@AiAssistantActivity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (320 * dp).toInt()
                )
            }
            val listCol = LinearLayout(this@AiAssistantActivity).apply { orientation = LinearLayout.VERTICAL }
            chats.forEach { thread ->
                listCol.addView(TextView(this@AiAssistantActivity).apply {
                    text = thread.peerName
                    textSize = 15f
                    minHeight = (48 * dp).toInt()
                    gravity = Gravity.CENTER_VERTICAL
                    setTextColor(Color.WHITE)
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                    setOnClickListener {
                        sheet.dismiss()
                        lifecycleScope.launch {
                            OzaraRepository.sendChatMessage(
                                context = this@AiAssistantActivity,
                                chatId = thread.chatId,
                                text = "Oza AI: $promptCaption",
                                messageType = "IMAGE",
                                mediaLocalPath = localImagePath
                            )
                            OzaraUiUtils.showToast(this@AiAssistantActivity, "Sent AI image to ${thread.peerName}")
                            OzaraMotion.openActivityIos(
                                this@AiAssistantActivity,
                                Intent(this@AiAssistantActivity, ChatActivity::class.java).apply {
                                    putExtra(ChatActivity.EXTRA_CHAT_ID, thread.chatId)
                                }
                            )
                        }
                    }
                })
            }
            scroll.addView(listCol)
            root.addView(scroll)
            sheet.setContentView(root)
            sheet.show()
        }
    }

    private fun showNgrokBottomSheet() {
        val dp = resources.displayMetrics.density
        val sheet = BottomSheetDialog(this, R.style.OzaraBottomSheetDialogTheme)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        val dynamicContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val etTunnelUrl = EditText(this).apply {
            hint = "https://your-tunnel.ngrok-free.app"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setSingleLine(true)
            setBackgroundResource(R.drawable.bg_dark_card_12)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            minHeight = (48 * dp).toInt()
            setText(viewModel.uiState.value.savedTunnelUrl)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }

        val tvUrlError = TextView(this).apply {
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.ozara_error_red))
            visibility = View.GONE
            setPadding(0, 0, 0, (8 * dp).toInt())
        }

        fun rebuildBody(state: AiAssistantUiState) {
            dynamicContainer.removeAllViews()

            dynamicContainer.addView(TextView(this).apply {
                val selected = state.backendMode == AiBackendMode.FIREBASE_AI
                text = if (selected) "✓ Oza AI (Firebase AI Logic • Default)" else "Use Oza AI (Firebase AI Logic)"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                minHeight = (48 * dp).toInt()
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(Color.WHITE)
                setBackgroundResource(if (selected) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_12)
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * dp).toInt() }
                setOnClickListener {
                    viewModel.setBackendMode(AiBackendMode.FIREBASE_AI)
                    sheet.dismiss()
                }
            })

            when (val ns = state.ngrokState) {
                is NgrokConnectionState.NotConfigured -> {
                    dynamicContainer.addView(TextView(this).apply {
                        text = "NGROK_API_KEY is not set in AI Studio Secrets (or rebuild needed after adding it). You can also connect a live ngrok tunnel URL directly below."
                        textSize = 12f
                        setTextColor(Color.parseColor("#FBBF24"))
                        setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
                    })
                }
                is NgrokConnectionState.Checking -> {
                    dynamicContainer.addView(TextView(this).apply {
                        text = "Checking ngrok active endpoints & tunnels..."
                        textSize = 13f
                        setTextColor(Color.parseColor("#93C5FD"))
                        setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
                    })
                }
                is NgrokConnectionState.Error -> {
                    dynamicContainer.addView(TextView(this).apply {
                        text = ns.message
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(context, R.color.ozara_error_red))
                        setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
                    })
                }
                is NgrokConnectionState.Connected -> {
                    if (ns.endpoints.isEmpty()) {
                        dynamicContainer.addView(TextView(this).apply {
                            text = "ngrok API connected, no active tunnels running right now. Start your ngrok agent or paste a tunnel URL below."
                            textSize = 12f
                            setTextColor(Color.parseColor("#CBD5E1"))
                            setPadding(0, (4 * dp).toInt(), 0, (10 * dp).toInt())
                        })
                    } else {
                        ns.endpoints.forEach { ep ->
                            val isSel = state.backendMode == AiBackendMode.NGROK_TUNNEL &&
                                state.selectedNgrokEndpoint?.id == ep.id
                            dynamicContainer.addView(TextView(this).apply {
                                text = (if (isSel) "✓ " else "") + "${ep.publicUrl} (${ep.proto})"
                                textSize = 13f
                                minHeight = (48 * dp).toInt()
                                gravity = Gravity.CENTER_VERTICAL
                                setTextColor(Color.WHITE)
                                setBackgroundResource(if (isSel) R.drawable.bg_blue_button_20 else R.drawable.bg_dark_card_12)
                                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = (8 * dp).toInt() }
                                setOnClickListener {
                                    viewModel.setBackendMode(AiBackendMode.NGROK_TUNNEL, ep)
                                    sheet.dismiss()
                                }
                            })
                        }
                    }
                }
            }
        }

        root.addView(TextView(this).apply {
            text = "Oza AI Routing & ngrok Tunnel"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Use Oza AI (Gemini + Imagine) or route text chat through an active ngrok tunnel (/v1/chat/completions or /api/chat)."
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, (6 * dp).toInt(), 0, (12 * dp).toInt())
        })
        root.addView(dynamicContainer)

        root.addView(TextView(this).apply {
            text = "Direct Tunnel URL"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#93C5FD"))
            setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
        })
        root.addView(etTunnelUrl)
        root.addView(tvUrlError)

        root.addView(TextView(this).apply {
            text = "Connect Tunnel URL"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = (48 * dp).toInt()
            setTextColor(Color.WHITE)
            setBackgroundResource(R.drawable.bg_blue_button_20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
            setOnClickListener {
                val ok = viewModel.connectCustomTunnelUrl(etTunnelUrl.text?.toString().orEmpty())
                if (ok) {
                    tvUrlError.visibility = View.GONE
                    sheet.dismiss()
                } else {
                    tvUrlError.text = "Enter a full https:// or http:// ngrok tunnel URL."
                    tvUrlError.visibility = View.VISIBLE
                }
            }
        })

        root.addView(TextView(this).apply {
            text = "Refresh ngrok API Tunnels"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = (48 * dp).toInt()
            setTextColor(Color.parseColor("#60A5FA"))
            setBackgroundResource(R.drawable.bg_ripple_blue)
            setOnClickListener {
                viewModel.refreshNgrokStatus()
            }
        })

        val observerJob = lifecycleScope.launch {
            viewModel.uiState.collect { st ->
                rebuildBody(st)
            }
        }
        sheet.setOnDismissListener {
            observerJob.cancel()
        }

        sheet.setContentView(root)
        sheet.show()
    }

    companion object {
        const val EXTRA_INITIAL_PROMPT = "extra_initial_prompt"
    }
}
