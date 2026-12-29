package com.ozara.plus.adapters

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ItemChatMessageBinding
import com.ozara.plus.database.ChatMessageEntity
import com.ozara.plus.models.AnimatedEmojiMotion
import com.ozara.plus.models.EmojiCatalog
import com.ozara.plus.models.LinkDetection
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraEmojiAnimator
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraTickAnimator
import com.ozara.plus.utils.OzaraUiUtils
import org.json.JSONObject

class ChatMessageAdapter(
    private val myUid: String,
    private val isGroupOrChannel: Boolean,
    private val isChannel: Boolean,
    private val onLongPressMessage: (ChatMessageEntity) -> Unit,
    private val onVotePoll: (String, Int) -> Unit,
    private val onOpenUrl: (String) -> Unit,
    private val onTapMessage: ((ChatMessageEntity) -> Unit)? = null,
    private val onTapMedia: ((ChatMessageEntity) -> Unit)? = null,
    private val onRetryFailed: ((ChatMessageEntity) -> Unit)? = null
) : ListAdapter<ChatMessageEntity, ChatMessageAdapter.Holder>(Diff) {

    var selectedIds: Set<String> = emptySet()
    var messageFontSp: Float = 13f
    var bubbleAccentColor: Int = Color.parseColor("#2196F3")
    var highlightedMessageId: String = ""
    var readReceiptsEnabled: Boolean = true
    private var lastAnimatedMessageId: String = ""
    private var playingMsgId: String = ""
    private var isGlobalPlaying: Boolean = false
    private val playedVoiceMsgIds = mutableSetOf<String>()

    fun syncGlobalAudioState(trackId: String, isPlaying: Boolean) {
        val changed = playingMsgId != trackId || isGlobalPlaying != isPlaying
        playingMsgId = trackId
        isGlobalPlaying = isPlaying
        if (changed) notifyDataSetChanged()
    }

    inner class Holder(private val b: ItemChatMessageBinding) : RecyclerView.ViewHolder(b.root) {
        fun clearAnimations() {
            OzaraEmojiAnimator.stop(b.tvAnimatedEmojiBig)
            OzaraEmojiAnimator.stop(b.tvMessageText)
            OzaraEmojiAnimator.stop(b.tvReactionEmoji)
        }

        fun bind(msg: ChatMessageEntity, prevMsg: ChatMessageEntity?) {
            clearAnimations()
            val ctx = b.root.context
            val dp = ctx.resources.displayMetrics.density
            val isMine = msg.senderId == myUid
            val emojiOnlyCount = if (!msg.isDeleted && msg.messageType == "TEXT") {
                EmojiCatalog.extractStandaloneEmojiCount(msg.text)
            } else 0
            val isAnimatedEmojiCard = !msg.isDeleted && (
                msg.messageType == "ANIMATED_EMOJI" ||
                    (msg.messageType == "GIF" && msg.mediaLocalPath.isBlank())
                )
            val isTransparentBubble = !msg.isDeleted && (
                msg.messageType == "STICKER" ||
                    isAnimatedEmojiCard ||
                    emojiOnlyCount in 1..3
                )

            // Date chip grouping with high-contrast pill backing over wallpapers
            val curDay = OzaraFormatters.formatDateChip(msg.createdAtMs)
            val prevDay = prevMsg?.let { OzaraFormatters.formatDateChip(it.createdAtMs) }
            if (curDay != prevDay) {
                b.tvDateChip.visibility = View.VISIBLE
                b.tvDateChip.text = curDay
                b.tvDateChip.alpha = 0.94f
            } else {
                b.tvDateChip.visibility = View.GONE
            }

            // Selection or active search highlight
            val rowBgColor = when {
                msg.id in selectedIds -> ContextCompat.getColor(ctx, R.color.ozara_blue_20)
                msg.id == highlightedMessageId && highlightedMessageId.isNotBlank() -> Color.argb(72, 33, 150, 243)
                else -> Color.TRANSPARENT
            }
            b.rowWrapper.setBackgroundColor(rowBgColor)

            val lp = b.bubbleBox.layoutParams as FrameLayout.LayoutParams
            val margin64 = ctx.resources.getDimensionPixelSize(R.dimen._64dp)
            val margin8 = ctx.resources.getDimensionPixelSize(R.dimen._8dp)
            if (isMine) {
                lp.gravity = Gravity.END
                lp.marginStart = margin64
                lp.marginEnd = margin8
                if (isTransparentBubble) {
                    b.bubbleBox.setBackgroundResource(android.R.color.transparent)
                } else if (bubbleAccentColor == Color.parseColor("#2196F3")) {
                    b.bubbleBox.setBackgroundResource(R.drawable.bg_bubble_mine)
                } else {
                    val mineBg = ContextCompat.getDrawable(ctx, R.drawable.bg_bubble_mine)?.mutate()
                    if (mineBg is GradientDrawable) {
                        mineBg.setColor(bubbleAccentColor)
                        b.bubbleBox.background = mineBg
                    } else {
                        b.bubbleBox.setBackgroundResource(R.drawable.bg_bubble_mine)
                    }
                }
            } else {
                lp.gravity = Gravity.START
                lp.marginStart = margin8
                lp.marginEnd = margin64
                if (isTransparentBubble) {
                    b.bubbleBox.setBackgroundResource(android.R.color.transparent)
                } else {
                    b.bubbleBox.setBackgroundResource(R.drawable.bg_bubble_other)
                }
            }
            b.bubbleBox.layoutParams = lp
            b.bubbleBox.elevation = if (isTransparentBubble) 0f else 2f

            val screenWidth = ctx.resources.displayMetrics.widthPixels
            val maxBubblePx = (screenWidth * 0.72f).toInt()
            val innerMaxPx = (maxBubblePx - (24 * dp).toInt()).coerceAtLeast(180)
            b.tvMessageText.maxWidth = innerMaxPx
            listOf(b.mediaCard, b.locationCard, b.pollContainer, b.linkPreviewCard).forEach { v ->
                val vlp = v.layoutParams
                if (vlp.width > innerMaxPx) {
                    vlp.width = innerMaxPx
                    v.layoutParams = vlp
                }
            }

            b.forwardedRow.visibility = if (msg.isForwarded && !msg.isDeleted) View.VISIBLE else View.GONE
            b.tvSenderName.visibility = if (!isMine && isGroupOrChannel && !msg.isDeleted) View.VISIBLE else View.GONE
            b.tvSenderName.text = msg.senderName

            if (msg.replyToPreview.isNotBlank() && !msg.isDeleted) {
                b.replyQuoteBox.visibility = View.VISIBLE
                b.tvQuoteSender.text = msg.replyToSender
                b.tvQuoteText.text = msg.replyToPreview
            } else {
                b.replyQuoteBox.visibility = View.GONE
            }

            // Reset attachment sections
            b.mediaCard.visibility = View.GONE
            b.tvMediaHdBadge.visibility = View.GONE
            b.btnMediaPlayOverlay.visibility = View.GONE
            b.tvMediaDurationBadge.visibility = View.GONE
            b.videoBubbleProgress.visibility = View.GONE
            b.imgSticker.visibility = View.GONE
            b.animatedEmojiCard.visibility = View.GONE
            b.tvAnimatedEmojiTitle.visibility = View.GONE
            b.docCard.visibility = View.GONE
            b.voiceCard.visibility = View.GONE
            b.contactCard.visibility = View.GONE
            b.locationCard.visibility = View.GONE
            b.pollContainer.visibility = View.GONE
            b.linkPreviewCard.visibility = View.GONE

            if (!msg.isDeleted) {
                when (msg.messageType) {
                    "IMAGE" -> {
                        b.mediaCard.visibility = View.VISIBLE
                        val isHd = msg.extraJson.contains("HD", ignoreCase = true) ||
                            msg.text.contains("HD", ignoreCase = true)
                        b.tvMediaHdBadge.visibility = if (isHd) View.VISIBLE else View.GONE
                        OzaraUiUtils.bindMediaImage(b.imgAttachment, msg.mediaLocalPath)
                        b.mediaCard.setOnClickListener {
                            if (selectedIds.isNotEmpty()) onTapMessage?.invoke(msg)
                            else onTapMedia?.invoke(msg) ?: onTapMessage?.invoke(msg)
                        }
                    }
                    "VIDEO" -> {
                        b.mediaCard.visibility = View.VISIBLE
                        val isHd = msg.extraJson.contains("HD", ignoreCase = true)
                        b.tvMediaHdBadge.visibility = if (isHd) View.VISIBLE else View.GONE
                        b.btnMediaPlayOverlay.visibility = View.VISIBLE
                        b.tvMediaDurationBadge.visibility = View.VISIBLE
                        b.tvMediaDurationBadge.text = msg.extraJson.substringBefore("|").ifBlank { "00:42" }
                        b.videoBubbleProgress.visibility = View.VISIBLE
                        b.videoBubbleProgress.progress = 35
                        OzaraUiUtils.bindMediaImage(b.imgAttachment, msg.mediaLocalPath)
                        b.mediaCard.setOnClickListener {
                            if (selectedIds.isNotEmpty()) onTapMessage?.invoke(msg)
                            else onTapMedia?.invoke(msg) ?: onTapMessage?.invoke(msg)
                        }
                    }
                    "ANIMATED_EMOJI", "GIF" -> {
                        if (msg.messageType == "GIF" && msg.mediaLocalPath.isNotBlank()) {
                            b.mediaCard.visibility = View.VISIBLE
                            b.tvMediaHdBadge.visibility = View.VISIBLE
                            b.tvMediaHdBadge.text = "GIF"
                            OzaraUiUtils.bindMediaImage(b.imgAttachment, msg.mediaLocalPath)
                            b.mediaCard.setOnClickListener { onTapMessage?.invoke(msg) }
                        } else {
                            b.animatedEmojiCard.visibility = View.VISIBLE
                            val meta = runCatching { JSONObject(msg.extraJson) }.getOrNull()
                            val emojiGlyph = msg.text.ifBlank { "💜" }
                            val title = meta?.optString("title").orEmpty()
                            val motionName = meta?.optString("motion").orEmpty()
                            val accentHex = meta?.optString("accentHex").orEmpty().ifBlank { "#7B2DFF" }
                            val motion = AnimatedEmojiMotion.entries.firstOrNull { it.name == motionName }
                                ?: EmojiCatalog.detectMotionStyle(emojiGlyph)

                            val accent = runCatching { Color.parseColor(accentHex) }
                                .getOrDefault(Color.parseColor("#7B2DFF"))
                            b.animatedEmojiCard.background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = 22f * dp
                                setColor(Color.argb(48, Color.red(accent), Color.green(accent), Color.blue(accent)))
                                setStroke((1f * dp).toInt().coerceAtLeast(1), Color.argb(96, Color.red(accent), Color.green(accent), Color.blue(accent)))
                            }
                            b.tvAnimatedEmojiBig.text = emojiGlyph
                            b.tvAnimatedEmojiBig.textSize = 62f
                            if (title.isNotBlank()) {
                                b.tvAnimatedEmojiTitle.visibility = View.VISIBLE
                                b.tvAnimatedEmojiTitle.text = title
                            } else {
                                b.tvAnimatedEmojiTitle.visibility = View.GONE
                            }
                            OzaraEmojiAnimator.startLoop(b.tvAnimatedEmojiBig, emojiGlyph, motion)
                            b.animatedEmojiCard.setOnClickListener {
                                if (selectedIds.isNotEmpty()) {
                                    onTapMessage?.invoke(msg)
                                } else {
                                    OzaraEmojiAnimator.playBurstPop(b.tvAnimatedEmojiBig, emojiGlyph)
                                }
                            }
                        }
                    }
                    "STICKER" -> {
                        b.imgSticker.visibility = View.VISIBLE
                        OzaraUiUtils.bindMediaImage(b.imgSticker, msg.mediaLocalPath)
                    }
                    "APK", "FILE" -> {
                        b.docCard.visibility = View.VISIBLE
                        val isApk = msg.messageType == "APK" || msg.text.endsWith(".apk", ignoreCase = true)
                        b.tvDocName.text = msg.text.ifBlank { if (isApk) "App.apk" else "Document" }
                        b.tvDocSize.text = msg.extraJson.ifBlank {
                            if (isApk) "Android App • Tap to share or save" else "File • Tap to share or save"
                        }
                        if (isApk) {
                            b.imgDocIcon.setImageResource(R.drawable.ic_tools_24)
                            b.imgDocIcon.setColorFilter(Color.parseColor("#34C759"))
                        } else {
                            b.imgDocIcon.setImageResource(R.drawable.ic_folder_24)
                            b.imgDocIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.ozara_blue_primary))
                        }
                        b.docCard.setOnClickListener {
                            if (selectedIds.isNotEmpty()) onTapMessage?.invoke(msg)
                            else onTapMedia?.invoke(msg) ?: onTapMessage?.invoke(msg)
                        }
                    }
                    "AUDIO" -> {
                        b.voiceCard.visibility = View.VISIBLE
                        b.tvVoiceDuration.text = msg.extraJson.ifBlank { "0:12" }
                        b.btnPlayVoice.setImageResource(
                            if (playingMsgId == msg.id && isGlobalPlaying) R.drawable.ic_pause_24 else R.drawable.ic_play_24
                        )
                        val micColor = if (msg.id in playedVoiceMsgIds || playingMsgId == msg.id) {
                            Color.parseColor("#53BDEB")
                        } else {
                            ContextCompat.getColor(ctx, R.color.ozara_white)
                        }
                        b.ivVoiceMic.setColorFilter(micColor)
                        b.btnPlayVoice.setOnClickListener {
                            togglePlayAudio(msg.id, msg.mediaLocalPath, msg.senderName)
                        }
                    }
                    "CONTACT" -> {
                        b.contactCard.visibility = View.VISIBLE
                        val parts = msg.text.split("|")
                        b.tvContactName.text = parts.getOrNull(0) ?: msg.text
                        b.tvContactNumber.text = parts.getOrNull(1).orEmpty()
                    }
                    "LOCATION" -> {
                        b.locationCard.visibility = View.VISIBLE
                        b.tvLocationAddress.text = msg.text
                    }
                    "POLL" -> bindPoll(msg)
                }
            }

            // Text styling (WhatsApp-style jumbo animated emojis for 1-3 emojis, or rich text)
            b.tvMessageText.setOnClickListener(null)
            b.tvMessageText.gravity = Gravity.START
            b.tvMessageText.textSize = if (msg.isDeleted) 13f else messageFontSp
            if (msg.isDeleted) {
                b.tvMessageText.visibility = View.VISIBLE
                b.tvMessageText.setTypeface(null, Typeface.ITALIC)
                b.tvMessageText.text = ctx.getString(R.string.deleted_message_text)
            } else if (msg.messageType == "STICKER" || msg.messageType == "CONTACT" || msg.messageType == "POLL" || isAnimatedEmojiCard) {
                b.tvMessageText.visibility = View.GONE
            } else if (emojiOnlyCount in 1..3) {
                b.tvMessageText.visibility = View.VISIBLE
                b.tvMessageText.setTypeface(null, Typeface.NORMAL)
                b.tvMessageText.gravity = Gravity.CENTER
                b.tvMessageText.textSize = when (emojiOnlyCount) {
                    1 -> 52f
                    2 -> 42f
                    else -> 34f
                }
                b.tvMessageText.text = msg.text.trim()
                b.tvMessageText.movementMethod = null
                OzaraEmojiAnimator.startLoop(b.tvMessageText, msg.text.trim())
                b.tvMessageText.setOnClickListener {
                    if (selectedIds.isNotEmpty()) {
                        onTapMessage?.invoke(msg)
                    } else {
                        OzaraEmojiAnimator.playBurstPop(b.tvMessageText, msg.text.trim())
                    }
                }
            } else {
                b.tvMessageText.visibility = if (msg.text.isBlank()) View.GONE else View.VISIBLE
                b.tvMessageText.setTypeface(null, Typeface.NORMAL)
                b.tvMessageText.text = buildRichMessageSpans(msg.text, isMine)
                b.tvMessageText.movementMethod = LinkMovementMethod.getInstance()

                val firstUrl = LinkDetection.extractUrls(msg.text).firstOrNull()
                if (firstUrl != null && msg.messageType == "TEXT") {
                    b.linkPreviewCard.visibility = View.VISIBLE
                    b.tvLinkUrl.text = firstUrl
                    b.linkPreviewCard.setOnClickListener { onOpenUrl(firstUrl) }
                }
            }

            if (isTransparentBubble) {
                b.footerMetaRow.setBackgroundResource(R.drawable.bg_date_chip_8)
                b.footerMetaRow.setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (2 * dp).toInt())
            } else {
                b.footerMetaRow.background = null
                b.footerMetaRow.setPadding(0, 0, 0, 0)
            }

            // Metadata footer
            b.icStarred.visibility = if (msg.isStarred && !msg.isDeleted) View.VISIBLE else View.GONE
            if (isMine && !msg.isDeleted && msg.deliveryState == "FAILED") {
                b.tvEditedLabel.visibility = View.VISIBLE
                b.tvEditedLabel.text = "Failed. Tap to retry"
                b.tvEditedLabel.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_error_red))
                b.tvEditedLabel.setOnClickListener { onRetryFailed?.invoke(msg) }
            } else {
                b.tvEditedLabel.visibility = if (msg.isEdited && !msg.isDeleted) View.VISIBLE else View.GONE
                b.tvEditedLabel.text = ctx.getString(R.string.edited_label)
                b.tvEditedLabel.setTextColor(ContextCompat.getColor(ctx, R.color.ozara_blue_light))
                b.tvEditedLabel.setOnClickListener(null)
            }
            b.icViewsEye.visibility = if (isChannel && !msg.isDeleted) View.VISIBLE else View.GONE
            b.tvViewsCount.visibility = if (isChannel && !msg.isDeleted) View.VISIBLE else View.GONE
            b.tvViewsCount.text = msg.viewCount.toString()
            b.tvMessageTime.text = OzaraFormatters.formatTime(msg.createdAtMs)
            b.tvMessageTime.setTextColor(
                ContextCompat.getColor(
                    ctx,
                    if (isMine || isTransparentBubble) R.color.ozara_white else R.color.ozara_blue_light
                )
            )

            if (isMine && !msg.isDeleted) {
                OzaraTickAnimator.bindTick(
                    imageView = b.imgDeliveryTick,
                    messageId = msg.id,
                    rawState = msg.deliveryState,
                    readReceiptsEnabled = readReceiptsEnabled,
                    playSoundOnUpgrade = true
                )
                b.imgDeliveryTick.setOnClickListener {
                    if (msg.deliveryState == "FAILED") {
                        onRetryFailed?.invoke(msg)
                    } else {
                        onTapMessage?.invoke(msg)
                    }
                }
            } else {
                b.imgDeliveryTick.visibility = View.GONE
                b.imgDeliveryTick.setOnClickListener(null)
            }

            // Reaction pill
            val reactLp = b.reactionPill.layoutParams as LinearLayout.LayoutParams
            reactLp.gravity = if (isMine) Gravity.END else Gravity.START
            b.reactionPill.layoutParams = reactLp
            if (msg.reactionEmoji.isNotBlank() && !msg.isDeleted) {
                val wasHidden = b.reactionPill.visibility != View.VISIBLE
                b.reactionPill.visibility = View.VISIBLE
                b.tvReactionEmoji.text = msg.reactionEmoji
                b.tvReactionCount.text = msg.reactionCount.coerceAtLeast(1).toString()
                if (wasHidden) OzaraMotion.animateReactionPop(b.reactionPill)
                OzaraEmojiAnimator.startLoop(b.tvReactionEmoji, msg.reactionEmoji)
            } else {
                b.reactionPill.visibility = View.GONE
            }

            if (bindingAdapterPosition == itemCount - 1 && msg.id != lastAnimatedMessageId) {
                lastAnimatedMessageId = msg.id
                OzaraMotion.animateBubbleIn(b.bubbleBox)
            }

            b.bubbleBox.setOnClickListener {
                onTapMessage?.invoke(msg)
            }
            b.bubbleBox.setOnLongClickListener {
                onLongPressMessage(msg)
                true
            }
            b.root.setOnLongClickListener {
                onLongPressMessage(msg)
                true
            }
        }

        private fun bindPoll(msg: ChatMessageEntity) {
            val ctx = b.root.context
            val obj = runCatching { JSONObject(msg.extraJson) }.getOrNull() ?: return
            b.pollContainer.visibility = View.VISIBLE
            b.pollContainer.removeAllViews()

            val questionTv = TextView(ctx).apply {
                text = obj.optString("question", msg.text)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.ozara_white))
                setPadding(0, 0, 0, 12)
            }
            b.pollContainer.addView(questionTv)

            val arr = obj.optJSONArray("options") ?: return
            val isQuiz = obj.optBoolean("isQuiz", false)
            val correctIdx = obj.optInt("correctIndex", 0)
            val votedIdx = obj.optInt("votedIndex", -1)
            var totalVotes = 0
            for (i in 0 until arr.length()) {
                totalVotes += arr.optJSONObject(i)?.optInt("votes", 0) ?: 0
            }

            for (i in 0 until arr.length()) {
                val opt = arr.optJSONObject(i) ?: continue
                val text = opt.optString("text")
                val votes = opt.optInt("votes", 0)
                val pct = if (totalVotes > 0) (votes * 100 / totalVotes) else 0

                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.bg_dark_card_12)
                    setPadding(20, 14, 20, 14)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 10 }
                    setOnClickListener { onVotePoll(msg.id, i) }
                }

                val label = TextView(ctx).apply {
                    val mark = if (votedIdx == i) "● " else "○ "
                    val quizBadge = if (isQuiz && votedIdx >= 0 && i == correctIdx) " ✓" else ""
                    this.text = "$mark$text ($pct%)$quizBadge"
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(ctx, R.color.ozara_white))
                }
                val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = pct
                    progressTintList = ContextCompat.getColorStateList(ctx, R.color.ozara_blue_primary)
                }
                row.addView(label)
                row.addView(bar)
                b.pollContainer.addView(row)
            }
        }

        private fun buildRichMessageSpans(rawText: String, isMine: Boolean): SpannableStringBuilder {
            val ctx = b.root.context
            val linkColor = ContextCompat.getColor(
                ctx,
                if (isMine) R.color.ozara_white else R.color.ozara_blue_primary
            )
            val ssb = SpannableStringBuilder(rawText)

            // Apply inline markdown-like spans (*bold*, _italic_, ~strike~, `code`)
            applyInlineToken(ssb, Regex("""\*([^\*\n]+)\*""")) { start, end ->
                ssb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            applyInlineToken(ssb, Regex("""_([^_\n]+)_""")) { start, end ->
                ssb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            applyInlineToken(ssb, Regex("""~([^~\n]+)~""")) { start, end ->
                ssb.setSpan(StrikethroughSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            applyInlineToken(ssb, Regex("""`([^`\n]+)`""")) { start, end ->
                ssb.setSpan(TypefaceSpan("monospace"), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(
                    BackgroundColorSpan(Color.argb(65, 0, 0, 0)),
                    start,
                    end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            val finalText = ssb.toString()
            LinkDetection.findUrlSpans(finalText).forEach { span ->
                ssb.setSpan(
                    object : ClickableSpan() {
                        override fun onClick(widget: View) {
                            onOpenUrl(span.normalizedUrl)
                        }
                    },
                    span.start,
                    span.end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(
                    ForegroundColorSpan(linkColor),
                    span.start,
                    span.end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            Regex("""([@#][a-zA-Z0-9_]+)""").findAll(finalText).forEach { match ->
                ssb.setSpan(
                    ForegroundColorSpan(linkColor),
                    match.range.first,
                    match.range.last + 1,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                ssb.setSpan(
                    StyleSpan(Typeface.BOLD),
                    match.range.first,
                    match.range.last + 1,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            return ssb
        }

        private fun applyInlineToken(
            ssb: SpannableStringBuilder,
            regex: Regex,
            applySpan: (Int, Int) -> Unit
        ) {
            val matches = regex.findAll(ssb.toString()).toList().asReversed()
            for (m in matches) {
                val inner = m.groupValues.getOrNull(1) ?: continue
                val start = m.range.first
                val end = m.range.last + 1
                ssb.replace(start, end, inner)
                applySpan(start, start + inner.length)
            }
        }
    }

    private fun togglePlayAudio(msgId: String, path: String, senderName: String) {
        if (path.isBlank()) return
        playedVoiceMsgIds.add(msgId)
        com.ozara.plus.audio.OzaraGlobalAudioManager.play(
            trackId = msgId,
            sourcePathOrUrl = path,
            artist = "Voice Note",
            title = senderName.ifBlank { "Member" },
            isVoiceNote = true
        )
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val b = ItemChatMessageBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return Holder(b)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val prev = if (position > 0) getItem(position - 1) else null
        holder.bind(getItem(position), prev)
    }

    override fun onViewRecycled(holder: Holder) {
        super.onViewRecycled(holder)
        holder.clearAnimations()
    }

    fun releaseAudio() {
        playingMsgId = ""
        isGlobalPlaying = false
    }

    private object Diff : DiffUtil.ItemCallback<ChatMessageEntity>() {
        override fun areItemsTheSame(oldItem: ChatMessageEntity, newItem: ChatMessageEntity) = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: ChatMessageEntity, newItem: ChatMessageEntity) = oldItem == newItem
    }
}
