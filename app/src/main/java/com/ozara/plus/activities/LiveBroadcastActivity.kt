package com.ozara.plus.activities

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.databinding.ActivityLiveBroadcastBinding
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.ozara.plus.auth.AccountManager
import com.ozara.plus.firebase.OzaraFirebase
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.utils.OzaraAppState
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.webrtc.OzaraLiveWebRtcManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID

class LiveBroadcastActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLiveBroadcastBinding
    private var liveManager: OzaraLiveWebRtcManager? = null
    private var roomReg: ListenerRegistration? = null
    private var commentsReg: ListenerRegistration? = null
    private var timerJob: Job? = null

    private var roomId: String = ""
    private var isHost: Boolean = false
    private var liveTitle: String = "OZARA+ Live Stream"
    private var muted = false
    private var elapsedSec = 0
    private var roomEndedHandled = false
    private var audioManager: AudioManager? = null
    private var prevAudioMode: Int = AudioManager.MODE_NORMAL
    private var prevSpeakerphoneOn: Boolean = false
    private var audioConfigured = false

    private val commentsList = mutableListOf<LiveCommentItem>()
    private val seenCommentIds = HashSet<String>()
    private lateinit var commentsAdapter: LiveCommentsAdapter

    private val hostPermsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val mic = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cam = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (mic && cam) {
            bootLiveSession()
        } else {
            OzaraUiUtils.showToast(this, "Camera & microphone required to go live")
            OzaraMotion.finishActivityIos(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding = ActivityLiveBroadcastBinding.inflate(layoutInflater)
        setContentView(binding.root)

        isHost = intent.getBooleanExtra(EXTRA_IS_HOST, false)
        liveTitle = intent.getStringExtra(EXTRA_LIVE_TITLE).orEmpty().trim()
            .ifBlank { "OZARA+ Live Stream" }
            .take(140)
        roomId = intent.getStringExtra(EXTRA_ROOM_ID).orEmpty()
            .ifBlank { "live_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}" }

        OzaraAppState.currentLiveRoomId = roomId
        binding.tvLiveHostTitle.text = liveTitle
        binding.liveHostControlsRow.visibility = if (isHost) View.VISIBLE else View.GONE

        commentsAdapter = LiveCommentsAdapter(commentsList)
        binding.rvLiveComments.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.rvLiveComments.adapter = commentsAdapter

        setupControls()

        if (isHost) {
            val needed = mutableListOf<String>()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.CAMERA)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.RECORD_AUDIO)
            }
            if (needed.isNotEmpty()) {
                hostPermsLauncher.launch(needed.toTypedArray())
            } else {
                bootLiveSession()
            }
        } else {
            bootLiveSession()
        }
    }

    private fun setupControls() {
        binding.btnLiveClose.setOnClickListener {
            endOrLeaveRoom()
        }
        binding.btnLiveFlipCamera.setOnClickListener {
            liveManager?.switchCamera()
        }
        binding.btnLiveMute.setOnClickListener {
            muted = !muted
            liveManager?.setMuted(muted)
            binding.btnLiveMute.setBackgroundResource(if (muted) R.drawable.bg_circle_blue else R.drawable.bg_circle_blue_20)
            OzaraUiUtils.showToast(this, if (muted) "Mic muted" else "Mic unmuted")
        }
        binding.btnSendLiveComment.setOnClickListener {
            sendLiveComment("TEXT", binding.etLiveComment.text?.toString().orEmpty().trim())
        }
        binding.etLiveComment.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendLiveComment("TEXT", binding.etLiveComment.text?.toString().orEmpty().trim())
                true
            } else {
                false
            }
        }
        binding.btnSendLiveHeart.setOnClickListener {
            spawnFloatingHeart()
            sendLiveComment("HEART", "❤️")
        }
    }

    private fun bootLiveSession() {
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (myUid.isBlank()) {
            OzaraUiUtils.showToast(this, "Sign in required for Live")
            OzaraMotion.finishActivityIos(this)
            return
        }
        lifecycleScope.launch {
            val acc = AccountManager.getActiveAccount(this@LiveBroadcastActivity)
            val myName = acc?.displayName?.ifBlank { "Member" } ?: "Member"
            val fs = OzaraFirebase.firestore(this@LiveBroadcastActivity)
            val roomRef = fs.collection("liveBroadcasts").document(roomId)

            if (isHost) {
                runCatching {
                    roomRef.set(
                        mapOf(
                            "roomId" to roomId,
                            "hostId" to myUid,
                            "hostName" to myName,
                            "hostAvatarUrl" to (acc?.profilePicUrl ?: ""),
                            "title" to liveTitle,
                            "status" to "LIVE",
                            "viewerCount" to 0,
                            "likesCount" to 0,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                startHostTimer()
            } else {
                val roomSnap = runCatching { roomRef.get().await() }.getOrNull()
                if (roomSnap == null || !roomSnap.exists() || roomSnap.getString("status") == "ENDED") {
                    OzaraUiUtils.showToast(this@LiveBroadcastActivity, "This live broadcast has ended")
                    OzaraMotion.finishActivityIos(this@LiveBroadcastActivity)
                    return@launch
                }
                if (roomSnap.getString("hostId") == myUid) {
                    OzaraUiUtils.showToast(this@LiveBroadcastActivity, "You are the host of this broadcast")
                    OzaraMotion.finishActivityIos(this@LiveBroadcastActivity)
                    return@launch
                }
                runCatching {
                    roomRef.update(
                        mapOf(
                            "viewerCount" to FieldValue.increment(1),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }

            configureAudioRouting()

            val mgr = OzaraLiveWebRtcManager(
                context = this@LiveBroadcastActivity,
                roomId = roomId,
                isHost = isHost,
                myUid = myUid,
                myName = myName,
                onStatusText = { status ->
                    runOnUiThread {
                        if (!isHost) binding.tvLiveStatusMeta.text = status
                    }
                },
                onViewerPeerCountChanged = { peerCount ->
                    if (isHost) {
                        runCatching {
                            roomRef.update(
                                mapOf(
                                    "viewerCount" to peerCount,
                                    "updatedAt" to FieldValue.serverTimestamp()
                                )
                            )
                        }
                    }
                }
            )
            liveManager = mgr
            mgr.initRenderer(binding.liveVideoRenderer)
            mgr.start()

            roomReg = roomRef.addSnapshotListener { snap, err ->
                if (err != null || snap == null) return@addSnapshotListener
                if (!snap.exists()) {
                    if (!isHost && !roomEndedHandled) {
                        roomEndedHandled = true
                        OzaraUiUtils.showToast(this@LiveBroadcastActivity, "Live broadcast ended")
                        OzaraMotion.finishActivityIos(this@LiveBroadcastActivity)
                    }
                    return@addSnapshotListener
                }
                val title = snap.getString("title").orEmpty()
                val hostName = snap.getString("hostName").orEmpty()
                val status = snap.getString("status").orEmpty()
                val viewers = (snap.getLong("viewerCount") ?: 0L).toInt().coerceAtLeast(0)
                val likes = (snap.getLong("likesCount") ?: 0L).toInt().coerceAtLeast(0)
                if (!isHost && title.isNotBlank()) {
                    binding.tvLiveHostTitle.text = "$hostName • $title"
                }
                binding.tvLiveViewersCount.text = "$viewers watching • $likes ♥"
                if (status == "ENDED" && !isHost && !roomEndedHandled) {
                    roomEndedHandled = true
                    OzaraUiUtils.showToast(this@LiveBroadcastActivity, "$hostName ended the live broadcast")
                    OzaraMotion.finishActivityIos(this@LiveBroadcastActivity)
                }
            }

            commentsReg = roomRef.collection("comments")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .limitToLast(60)
                .addSnapshotListener { snap, err ->
                    if (err != null || snap == null) return@addSnapshotListener
                    var addedAny = false
                    for (ch in snap.documentChanges) {
                        if (ch.type != DocumentChange.Type.ADDED) continue
                        val d = ch.document
                        if (!seenCommentIds.add(d.id)) continue
                        val type = d.getString("type").orEmpty().ifBlank { "TEXT" }
                        val sender = d.getString("senderName").orEmpty().ifBlank { "Viewer" }
                        val text = d.getString("text").orEmpty()
                        if (type == "HEART") {
                            spawnFloatingHeart()
                        } else if (text.isNotBlank()) {
                            commentsList.add(LiveCommentItem(d.id, sender, text))
                            addedAny = true
                        }
                    }
                    if (addedAny) {
                        commentsAdapter.notifyDataSetChanged()
                        binding.rvLiveComments.scrollToPosition((commentsList.size - 1).coerceAtLeast(0))
                    }
                }
        }
    }

    private fun startHostTimer() {
        timerJob?.cancel()
        timerJob = lifecycleScope.launch {
            while (isActive) {
                binding.tvLiveStatusMeta.text = "Live • ${OzaraFormatters.formatDuration(elapsedSec)}"
                delay(1000L)
                elapsedSec++
            }
        }
    }

    private fun sendLiveComment(type: String, rawText: String) {
        val text = rawText.trim().take(500)
        if (type == "TEXT" && text.isBlank()) return
        if (type == "TEXT") binding.etLiveComment.setText("")

        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (myUid.isBlank()) return
        lifecycleScope.launch {
            val myName = AccountManager.getActiveAccount(this@LiveBroadcastActivity)?.displayName?.ifBlank { "Member" }
                ?: "Member"
            val roomRef = OzaraFirebase.firestore(this@LiveBroadcastActivity)
                .collection("liveBroadcasts").document(roomId)
            runCatching {
                roomRef.collection("comments").add(
                    mapOf(
                        "senderId" to myUid,
                        "senderName" to myName,
                        "type" to type,
                        "text" to text,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                if (type == "HEART") {
                    roomRef.update(
                        mapOf(
                            "likesCount" to FieldValue.increment(1),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
        }
    }

    private fun spawnFloatingHeart() {
        val heart = TextView(this).apply {
            text = "❤️"
            textSize = 22f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                marginEnd = (12 + (Math.random() * 44)).toInt()
            }
        }
        binding.liveHeartsContainer.addView(heart)
        heart.animate()
            .translationY(-480f)
            .alpha(0f)
            .scaleX(1.35f)
            .scaleY(1.35f)
            .setDuration(1400L)
            .withEndAction {
                binding.liveHeartsContainer.removeView(heart)
            }
            .start()
    }

    private fun endOrLeaveRoom() {
        val fs = OzaraFirebase.firestore(this)
        val roomRef = fs.collection("liveBroadcasts").document(roomId)
        if (isHost) {
            runCatching {
                roomRef.update(
                    mapOf(
                        "status" to "ENDED",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
        } else {
            runCatching {
                roomRef.update("viewerCount", FieldValue.increment(-1))
            }
        }
        OzaraMotion.finishActivityIos(this)
    }

    private fun configureAudioRouting() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = am
        if (!audioConfigured) {
            prevAudioMode = am.mode
            prevSpeakerphoneOn = am.isSpeakerphoneOn
            audioConfigured = true
        }
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = true
        }
    }

    private fun restoreAudioRouting() {
        val am = audioManager ?: return
        if (!audioConfigured) return
        runCatching {
            am.isSpeakerphoneOn = prevSpeakerphoneOn
            am.mode = prevAudioMode
        }
        audioConfigured = false
    }

    override fun onDestroy() {
        if (OzaraAppState.currentLiveRoomId == roomId) {
            OzaraAppState.currentLiveRoomId = null
        }
        timerJob?.cancel()
        roomReg?.remove()
        commentsReg?.remove()
        if (isHost) {
            runCatching {
                OzaraFirebase.firestore(this).collection("liveBroadcasts").document(roomId)
                    .update(mapOf("status" to "ENDED", "updatedAt" to FieldValue.serverTimestamp()))
            }
        }
        restoreAudioRouting()
        liveManager?.dispose()
        liveManager = null
        super.onDestroy()
    }

    data class LiveCommentItem(val id: String, val sender: String, val text: String)

    private class LiveCommentsAdapter(
        private val items: List<LiveCommentItem>
    ) : RecyclerView.Adapter<LiveCommentsAdapter.Vh>() {
        class Vh(val tv: TextView) : RecyclerView.ViewHolder(tv)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Vh {
            val dp = parent.resources.displayMetrics.density
            val tv = TextView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
                setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
                setBackgroundResource(R.drawable.bg_media_badge_8)
                textSize = 13f
                setTextColor(Color.WHITE)
            }
            return Vh(tv)
        }

        override fun onBindViewHolder(holder: Vh, position: Int) {
            val item = items[position]
            val sb = android.text.SpannableStringBuilder().apply {
                append("${item.sender}: ")
                setSpan(
                    android.text.style.StyleSpan(Typeface.BOLD),
                    0,
                    item.sender.length + 1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setSpan(
                    android.text.style.ForegroundColorSpan(Color.parseColor("#FF93C5FD")),
                    0,
                    item.sender.length + 1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                append(item.text)
            }
            holder.tv.text = sb
        }

        override fun getItemCount(): Int = items.size
    }

    companion object {
        const val EXTRA_ROOM_ID = "extra_room_id"
        const val EXTRA_IS_HOST = "extra_is_host"
        const val EXTRA_LIVE_TITLE = "extra_live_title"
    }
}
