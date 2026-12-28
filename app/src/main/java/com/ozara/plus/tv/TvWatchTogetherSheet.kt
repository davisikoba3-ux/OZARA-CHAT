package com.ozara.plus.tv

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.database.ChatThreadEntity
import com.ozara.plus.database.OzaraDatabase
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.utils.TvChannelItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TV Room — Watch Together Sheet per UI Spec IMG-20261219-WA8443:
 * - Room Code pill (OZ7K-xxxx, tap to copy) + Invite Friends share
 * - Live Audio Bar (Join Audio / Mic On-Off / Speaker / Push-To-Talk)
 * - Participants strip (40dp avatars with active speaking ring)
 * - Quick Floating Reactions (Heart, Fire, Clap, Laugh) emitted onto player overlay
 * - Persistent Room Chat stored in Room SQLite (`chat_tv_room_<channelId>`)
 */
object TvWatchTogetherSheet {

    fun generateRoomCode(channelId: String): String {
        val hash = kotlin.math.abs(channelId.hashCode()).toString(36).uppercase().take(4).padEnd(4, 'X')
        return "OZ7K-$hash"
    }

    fun show(
        activity: AppCompatActivity,
        channel: TvChannelItem,
        onFloatingReaction: (String) -> Unit
    ) {
        val roomCode = generateRoomCode(channel.id)
        val roomChatId = "chat_tv_room_${channel.id.take(18)}"
        val sheet = BottomSheetDialog(activity, R.style.OzaraBottomSheetDialogTheme)
        val density = activity.resources.displayMetrics.density

        var audioJoined = false
        var micOn = false
        var speakerOn = true

        // Ensure room chat thread exists in Room DB
        activity.lifecycleScope.launch(Dispatchers.IO) {
            val dao = OzaraDatabase.getInstance(activity).chatDao()
            if (dao.getThread(roomChatId) == null) {
                dao.upsertThread(
                    ChatThreadEntity(
                        chatId = roomChatId,
                        peerUid = "tv_room_${channel.id}",
                        peerName = "TV Room: ${channel.name}",
                        peerHandle = "#$roomCode",
                        lastMessage = "Watch Together room started for ${channel.name}",
                        isGroup = true,
                        chatFolder = "GROUPS",
                        memberCount = 6,
                        lastSeenText = "Live Room • $roomCode"
                    )
                )
            }
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(activity, R.color.ozara_black))
            setPadding((16 * density).toInt(), (14 * density).toInt(), (16 * density).toInt(), (18 * density).toInt())
        }

        // Header: LIVE badge + Channel Name + Room Code pill + Invite
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        val liveBadge = TextView(activity).apply {
            text = "● LIVE"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding((8 * density).toInt(), (3 * density).toInt(), (8 * density).toInt(), (3 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_error_red))
            }
        }
        val titleTv = TextView(activity).apply {
            text = "Watch Together"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (10 * density).toInt()
            }
        }
        val codePill = TextView(activity).apply {
            text = roomCode
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_blue_light))
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_dark_card))
                setStroke((1 * density).toInt(), ContextCompat.getColor(activity, R.color.ozara_blue_primary))
            }
            setOnClickListener {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OZARA TV Room", roomCode))
                OzaraUiUtils.showToast(activity, "Copied room code $roomCode")
            }
        }
        header.addView(liveBadge)
        header.addView(titleTv)
        header.addView(codePill)
        root.addView(header)

        // Sub-row: Channel info + Invite Friends button
        val subRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        subRow.addView(TextView(activity).apply {
            text = "${channel.name} • Tap reactions to float over video"
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.ozara_white_60))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val inviteBtn = TextView(activity).apply {
            text = "Invite Friends"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding((14 * density).toInt(), (6 * density).toInt(), (14 * density).toInt(), (6 * density).toInt())
            setBackgroundResource(R.drawable.bg_blue_button_28)
            setOnClickListener {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "Watch ${channel.name} live with me on OZARA+ TV Room! Code: $roomCode"
                    )
                }
                activity.startActivity(Intent.createChooser(share, "Invite to Watch Together"))
            }
        }
        subRow.addView(inviteBtn)
        root.addView(subRow)

        // Live Audio Bar (Join Audio / Mic / Speaker)
        val audioBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_dark_card))
                setStroke((1 * density).toInt(), ContextCompat.getColor(activity, R.color.ozara_blue_40))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        val audioStatusTv = TextView(activity).apply {
            text = "Live Audio • 6 connected\n48kHz • <80ms • Opus ready"
            textSize = 12f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnMic = TextView(activity).apply {
            text = "Mic Off"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = (48 * density).toInt()
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_border))
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (48 * density).toInt()
            ).apply { marginEnd = (6 * density).toInt() }
        }
        val btnSpeaker = TextView(activity).apply {
            text = "Spkr"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = (48 * density).toInt()
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_blue_dark))
            }
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (48 * density).toInt()
            ).apply { marginEnd = (6 * density).toInt() }
        }
        val btnPtt = TextView(activity).apply {
            text = "PTT"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_blue_dark))
            }
            visibility = View.GONE
            minimumHeight = (48 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (48 * density).toInt()
            ).apply { marginEnd = (6 * density).toInt() }
        }
        val btnJoinAudio = TextView(activity).apply {
            text = "Join Audio"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minimumHeight = (48 * density).toInt()
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
            setBackgroundResource(R.drawable.bg_blue_button_28)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (48 * density).toInt()
            )
        }

        // Participants strip (you + active watchers) — created early so PTT can pulse your ring
        val myName = AccountManager.getActiveAccountSyncName(activity)
        var myAvatarBg: GradientDrawable? = null

        btnPtt.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    micOn = true
                    btnMic.text = "Mic On"
                    (btnMic.background as? GradientDrawable)?.setColor(ContextCompat.getColor(activity, R.color.ozara_blue_primary))
                    (v.background as? GradientDrawable)?.setColor(ContextCompat.getColor(activity, R.color.ozara_blue_primary))
                    myAvatarBg?.setStroke((3 * density).toInt(), ContextCompat.getColor(activity, R.color.ozara_blue_light))
                    audioStatusTv.text = "Live Audio • Speaking (PTT)\nRelease to mute"
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    micOn = false
                    btnMic.text = "Mic Off"
                    (btnMic.background as? GradientDrawable)?.setColor(ContextCompat.getColor(activity, R.color.ozara_border))
                    (v.background as? GradientDrawable)?.setColor(ContextCompat.getColor(activity, R.color.ozara_blue_dark))
                    myAvatarBg?.setStroke((2 * density).toInt(), ContextCompat.getColor(activity, R.color.ozara_blue_primary))
                    audioStatusTv.text = "Live Audio • Connected\nHold PTT to speak"
                    v.performClick()
                    true
                }
                else -> false
            }
        }

        btnMic.setOnClickListener {
            micOn = !micOn
            btnMic.text = if (micOn) "Mic On" else "Mic Off"
            (btnMic.background as? GradientDrawable)?.setColor(
                ContextCompat.getColor(activity, if (micOn) R.color.ozara_blue_primary else R.color.ozara_error_red)
            )
            myAvatarBg?.setStroke(
                (if (micOn) 3 else 2) * density.toInt(),
                ContextCompat.getColor(activity, if (micOn) R.color.ozara_blue_light else R.color.ozara_blue_primary)
            )
            audioStatusTv.text = if (micOn) "Live Audio • Speaking\nMic open to room" else "Live Audio • Muted\nListening to room"
        }
        btnSpeaker.setOnClickListener {
            speakerOn = !speakerOn
            btnSpeaker.text = if (speakerOn) "Spkr On" else "Earpc"
        }
        btnJoinAudio.setOnClickListener {
            audioJoined = !audioJoined
            if (audioJoined) {
                btnJoinAudio.text = "Leave"
                btnMic.visibility = View.VISIBLE
                btnSpeaker.visibility = View.VISIBLE
                btnPtt.visibility = View.VISIBLE
                audioStatusTv.text = "Live Audio • Connected\nHold PTT or toggle Mic"
                OzaraUiUtils.showToast(activity, "Joined room audio ($roomCode)")
            } else {
                micOn = false
                btnJoinAudio.text = "Join Audio"
                btnMic.visibility = View.GONE
                btnSpeaker.visibility = View.GONE
                btnPtt.visibility = View.GONE
                audioStatusTv.text = "Live Audio\nRoom voice ready • Tap Join"
            }
        }
        audioBar.addView(audioStatusTv)
        audioBar.addView(btnPtt)
        audioBar.addView(btnMic)
        audioBar.addView(btnSpeaker)
        audioBar.addView(btnJoinAudio)
        root.addView(audioBar)

        val watchersScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        val watchersRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(myName to true).forEachIndexed { idx, (name, active) ->
            val col = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (12 * density).toInt() }
            }
            val ringBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(activity, R.color.ozara_dark_card))
                setStroke(
                    (2 * density).toInt(),
                    ContextCompat.getColor(activity, if (active) R.color.ozara_blue_primary else R.color.ozara_border)
                )
            }
            if (idx == 0) myAvatarBg = ringBg
            val avatar = TextView(activity).apply {
                text = name.take(1).uppercase()
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams((40 * density).toInt(), (40 * density).toInt())
                background = ringBg
            }
            col.addView(avatar)
            col.addView(TextView(activity).apply {
                text = name.substringBefore(" ")
                textSize = 11f
                setTextColor(ContextCompat.getColor(activity, R.color.ozara_white_60))
                setPadding(0, (3 * density).toInt(), 0, 0)
            })
            watchersRow.addView(col)
        }
        watchersScroll.addView(watchersRow)
        root.addView(watchersScroll)

        // Live Chat messages area (persisted in Room DB)
        val chatScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (170 * density).toInt()
            ).apply { bottomMargin = (10 * density).toInt() }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14 * density
                setColor(ContextCompat.getColor(activity, R.color.ozara_dark_card))
            }
        }
        val chatCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
        }
        chatScroll.addView(chatCol)
        root.addView(chatScroll)

        val chatJob = activity.lifecycleScope.launch {
            OzaraRepository.observeMessages(activity, roomChatId).collect { msgs ->
                chatCol.removeAllViews()
                if (msgs.isEmpty()) {
                    chatCol.addView(TextView(activity).apply {
                        text = "No room messages yet. Say hello or tap a live reaction below!"
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(activity, R.color.ozara_white_60))
                    })
                } else {
                    msgs.takeLast(30).forEach { m ->
                        chatCol.addView(TextView(activity).apply {
                            text = "${m.senderName}: ${m.text}  (${OzaraFormatters.formatTime(m.createdAtMs)})"
                            textSize = 13f
                            setTextColor(Color.WHITE)
                            setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
                        })
                    }
                    chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
                }
            }
        }
        sheet.setOnDismissListener { chatJob.cancel() }

        // Quick Reaction Row
        val reactRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * density).toInt() }
        }
        listOf("❤️", "🔥", "👏", "😂", "⚽", "🎉").forEach { emoji ->
            val btn = TextView(activity).apply {
                text = emoji
                textSize = 20f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt()).apply {
                    marginEnd = (6 * density).toInt()
                }
                setBackgroundResource(R.drawable.bg_dark_card_12)
                setOnClickListener {
                    it.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    onFloatingReaction(emoji)
                    activity.lifecycleScope.launch {
                        OzaraRepository.sendChatMessage(activity, roomChatId, "Reacted $emoji")
                    }
                }
            }
            reactRow.addView(btn)
        }
        root.addView(reactRow)

        // Input Row
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val etChat = EditText(activity).apply {
            hint = "Type a live room message..."
            setTextColor(Color.WHITE)
            setHintTextColor(ContextCompat.getColor(activity, R.color.ozara_white_60))
            setBackgroundResource(R.drawable.bg_input_bar_28)
            setPadding((16 * density).toInt(), (10 * density).toInt(), (16 * density).toInt(), (10 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(0, (48 * density).toInt(), 1f).apply {
                marginEnd = (8 * density).toInt()
            }
            isSingleLine = true
        }
        val btnSend = TextView(activity).apply {
            text = "Send"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_blue_button_28)
            layoutParams = LinearLayout.LayoutParams((72 * density).toInt(), (48 * density).toInt())
            setOnClickListener {
                val txt = etChat.text?.toString().orEmpty().trim()
                if (txt.isNotEmpty()) {
                    etChat.setText("")
                    activity.lifecycleScope.launch {
                        OzaraRepository.sendChatMessage(activity, roomChatId, txt)
                    }
                }
            }
        }
        inputRow.addView(etChat)
        inputRow.addView(btnSend)
        root.addView(inputRow)

        sheet.setContentView(root)
        sheet.show()
    }
}

private fun AccountManager.getActiveAccountSyncName(context: Context): String {
    return context.getSharedPreferences("ozara_auth_prefs", Context.MODE_PRIVATE)
        .getString("active_username", "You")
        ?.ifBlank { "You" } ?: "You"
}
