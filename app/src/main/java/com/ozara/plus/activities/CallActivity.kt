package com.ozara.plus.activities

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.R
import com.example.databinding.ActivityCallBinding
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.ozara.plus.firebase.CountryAccessMode
import com.ozara.plus.firebase.OzaraCountryControl
import com.ozara.plus.models.OzaraFormatters
import com.ozara.plus.notifications.OzaraNotificationManager
import com.ozara.plus.utils.OzaraAppState
import com.ozara.plus.utils.OzaraMotion
import com.ozara.plus.utils.OzaraMotion.applyOzaraTapAnim
import com.ozara.plus.utils.OzaraRepository
import com.ozara.plus.utils.OzaraSoundManager
import com.ozara.plus.utils.OzaraUiUtils
import com.ozara.plus.webrtc.OzaraWebRtcManager
import com.ozara.plus.webrtc.WebRtcCallState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

class CallActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCallBinding
    private var webRtcManager: OzaraWebRtcManager? = null
    private var audioManager: AudioManager? = null

    private var callId: String = ""
    private var isIncoming: Boolean = false
    private var autoAcceptRequested: Boolean = false
    private var pendingAccept: Boolean = false
    private var sessionStarted: Boolean = false
    private var peerUid: String = ""
    private var peerName: String = "Member"
    private var callType: String = "VOICE"
    private var muted = false
    private var speaker = false
    private var videoOn = false
    private var elapsedSec = 0
    private var wasConnected = false
    private var recorded = false

    private var timerJob: Job? = null
    private var timeoutJob: Job? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            handleCallFailed("Call failed — microphone permission denied")
            return@registerForActivityResult
        }
        if (videoOn) {
            val camGranted = grants[Manifest.permission.CAMERA] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (!camGranted) {
                videoOn = false
                binding.btnCallVideo.setBackgroundResource(R.drawable.bg_circle_blue_20)
            }
        }
        startWebRtcSession()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableLockScreenWake()
        OzaraAppState.isCallActive = true
        binding = ActivityCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
            .ifBlank { "call_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}" }
        isIncoming = intent.getBooleanExtra(EXTRA_IS_INCOMING, false)
        autoAcceptRequested = intent.getBooleanExtra(EXTRA_AUTO_ACCEPT, false)
        pendingAccept = autoAcceptRequested
        peerUid = intent.getStringExtra(EXTRA_PEER_UID).orEmpty()
        peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty().ifBlank { "Member" }
        callType = intent.getStringExtra(EXTRA_CALL_TYPE).orEmpty().ifBlank { "VOICE" }
        videoOn = callType == "VIDEO"
        speaker = videoOn

        audioManager = (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.apply {
            mode = AudioManager.MODE_IN_COMMUNICATION
            isSpeakerphoneOn = speaker
        }

        binding.tvCallScreenName.text = peerName
        OzaraUiUtils.bindAvatar(binding.imgCallScreenAvatar, binding.tvCallScreenInitial, peerName, null)
        binding.tvCallScreenStatus.text = when {
            autoAcceptRequested -> "Connecting..."
            isIncoming && videoOn -> "Incoming video call..."
            isIncoming -> "Incoming voice call..."
            videoOn -> "Video Calling..."
            else -> "Calling..."
        }
        binding.btnCallSpeaker.setBackgroundResource(if (speaker) R.drawable.bg_circle_blue else R.drawable.bg_circle_blue_20)
        binding.btnCallVideo.setBackgroundResource(if (videoOn) R.drawable.bg_circle_blue else R.drawable.bg_circle_blue_20)
        updateVideoUiVisibility(remoteActive = false)

        val access = OzaraCountryControl.statusFlow.value
        if (!isIncoming && access.mode != CountryAccessMode.ALLOW) {
            OzaraUiUtils.showToast(this, access.message.ifBlank { "Calling paused by country control" })
            OzaraMotion.finishActivityIos(this)
            return
        }

        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (myUid.isBlank() || peerUid.isBlank() || !OzaraFormatters.isOnline(this)) {
            handleCallFailed("Call failed")
            return
        }

        setupButtons(myUid)

        if (isIncoming && !autoAcceptRequested) {
            binding.incomingControlsRow.visibility = View.VISIBLE
            binding.activeControlsRow.visibility = View.GONE
        } else {
            binding.incomingControlsRow.visibility = View.GONE
            binding.activeControlsRow.visibility = View.VISIBLE
            if (autoAcceptRequested) {
                OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
            }
        }
        ensurePermissionsThenStart()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newAutoAccept = intent.getBooleanExtra(EXTRA_AUTO_ACCEPT, false)
        val newCallId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
        if (newAutoAccept && (newCallId.isBlank() || newCallId == callId)) {
            triggerAcceptCall()
        }
    }

    private fun enableLockScreenWake() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
    }

    private fun setupButtons(myUid: String) {
        binding.btnCallAccept.applyOzaraTapAnim(tooltipLabel = "Accept") {
            triggerAcceptCall(myUid)
        }
        binding.btnCallDecline.applyOzaraTapAnim(tooltipLabel = "Decline", playClickSound = false) {
            OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
            timeoutJob?.cancel()
            webRtcManager?.declineIncomingCall()
            finishWithDirection("MISSED", 0)
        }

        binding.btnCallMute.applyOzaraTapAnim(tooltipLabel = "Mute") {
            muted = !muted
            webRtcManager?.setMuted(muted)
            binding.btnCallMute.setBackgroundResource(if (muted) R.drawable.bg_circle_blue else R.drawable.bg_circle_blue_20)
        }
        binding.btnCallSpeaker.applyOzaraTapAnim(tooltipLabel = "Speaker") {
            speaker = !speaker
            audioManager?.isSpeakerphoneOn = speaker
            binding.btnCallSpeaker.setBackgroundResource(if (speaker) R.drawable.bg_circle_blue else R.drawable.bg_circle_blue_20)
        }
        binding.btnCallVideo.applyOzaraTapAnim(tooltipLabel = "Video") {
            if (!videoOn && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                OzaraUiUtils.showToast(this, "Camera permission required for video")
                return@applyOzaraTapAnim
            }
            videoOn = !videoOn
            webRtcManager?.setVideoEnabled(videoOn)
            binding.btnCallVideo.setBackgroundResource(if (videoOn) R.drawable.bg_circle_blue else R.drawable.bg_circle_blue_20)
            updateVideoUiVisibility(remoteActive = binding.remoteVideoView.visibility == View.VISIBLE)
        }
        binding.btnCallSwitchCam.applyOzaraTapAnim(tooltipLabel = "Switch camera") {
            webRtcManager?.switchCamera()
        }
        binding.btnCallEnd.applyOzaraTapAnim(tooltipLabel = "End call", playClickSound = false) {
            endCall()
        }
    }

    private fun triggerAcceptCall(explicitUid: String? = null) {
        pendingAccept = true
        autoAcceptRequested = true
        OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
        binding.incomingControlsRow.visibility = View.GONE
        binding.activeControlsRow.visibility = View.VISIBLE
        if (!wasConnected) {
            binding.tvCallScreenStatus.text = "Connecting..."
        }
        timeoutJob?.cancel()
        val myUid = explicitUid ?: runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        val mgr = webRtcManager
        if (mgr != null && myUid.isNotBlank()) {
            pendingAccept = false
            mgr.acceptIncomingCall(myUid)
        } else {
            ensurePermissionsThenStart()
        }
    }

    private fun ensurePermissionsThenStart() {
        if (sessionStarted) return
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (videoOn && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            startWebRtcSession()
        }
    }

    private fun startWebRtcSession() {
        if (sessionStarted || isFinishing || isDestroyed) return
        val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
        if (myUid.isBlank()) {
            handleCallFailed("Call failed")
            return
        }
        sessionStarted = true
        val myName = getSharedPreferences("ozara_v5_account_prefs", MODE_PRIVATE)
            .getString("display_name", null)
            .orEmpty()
            .ifBlank { Firebase.auth.currentUser?.displayName.orEmpty() }
            .ifBlank { "OZARA+ User" }

        val mgr = OzaraWebRtcManager(
            context = this,
            callId = callId,
            isVideoCall = videoOn,
            onStateChanged = { state ->
                runOnUiThread { handleWebRtcState(state) }
            },
            onRemoteVideoChanged = { active ->
                runOnUiThread { updateVideoUiVisibility(remoteActive = active) }
            }
        )
        webRtcManager = mgr
        mgr.initRenderers(binding.localVideoView, binding.remoteVideoView)
        updateVideoUiVisibility(remoteActive = false)

        if (isIncoming) {
            mgr.observeIncomingCall(myUid)
            if (pendingAccept || autoAcceptRequested) {
                pendingAccept = false
                binding.incomingControlsRow.visibility = View.GONE
                binding.activeControlsRow.visibility = View.VISIBLE
                binding.tvCallScreenStatus.text = "Connecting..."
                mgr.acceptIncomingCall(myUid)
            }
        } else {
            mgr.startOutgoingCall(
                callerId = myUid,
                callerName = myName,
                receiverId = peerUid,
                receiverName = peerName
            )
        }

        if (!pendingAccept && !autoAcceptRequested) {
            timeoutJob?.cancel()
            timeoutJob = lifecycleScope.launch {
                delay(35_000L)
                if (!wasConnected && !isFinishing && !isDestroyed) {
                    mgr.updateRemoteCallStatus("MISSED")
                    handleCallFailed("Call failed — no answer")
                }
            }
        }
    }

    private fun handleWebRtcState(state: WebRtcCallState) {
        when (state) {
            WebRtcCallState.Ringing -> {
                if (!wasConnected && !autoAcceptRequested) {
                    binding.tvCallScreenStatus.text = when {
                        isIncoming -> "Incoming call..."
                        videoOn -> "Ringing (Video)..."
                        else -> "Ringing..."
                    }
                }
            }
            WebRtcCallState.Connecting -> {
                if (!wasConnected) {
                    binding.tvCallScreenStatus.text = "Connecting..."
                }
            }
            WebRtcCallState.Connected -> {
                timeoutJob?.cancel()
                OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
                if (!wasConnected) {
                    wasConnected = true
                    binding.incomingControlsRow.visibility = View.GONE
                    binding.activeControlsRow.visibility = View.VISIBLE
                    startRealConnectedTimer()
                }
            }
            WebRtcCallState.Declined -> {
                handleCallFailed("Call declined")
            }
            WebRtcCallState.Missed -> {
                handleCallFailed("Missed call")
            }
            WebRtcCallState.Ended -> {
                if (wasConnected) {
                    endCall()
                } else {
                    handleCallFailed("Call ended")
                }
            }
            is WebRtcCallState.Failed -> {
                handleCallFailed(state.reason)
            }
        }
    }

    private fun startRealConnectedTimer() {
        timerJob?.cancel()
        timerJob = lifecycleScope.launch {
            while (isActive) {
                binding.tvCallScreenStatus.text = OzaraFormatters.formatDuration(elapsedSec)
                delay(1000L)
                elapsedSec++
            }
        }
    }

    private fun updateVideoUiVisibility(remoteActive: Boolean) {
        binding.localVideoView.visibility = if (videoOn) View.VISIBLE else View.GONE
        binding.btnCallSwitchCam.visibility = if (videoOn) View.VISIBLE else View.GONE
        binding.remoteVideoView.visibility = if (remoteActive) View.VISIBLE else View.GONE
        binding.callAvatarContainer.visibility = if (remoteActive) View.GONE else View.VISIBLE
    }

    private fun handleCallFailed(message: String) {
        if (recorded || isFinishing || isDestroyed) return
        OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
        timeoutJob?.cancel()
        timerJob?.cancel()
        binding.tvCallScreenStatus.text = message
        binding.incomingControlsRow.visibility = View.GONE
        binding.activeControlsRow.visibility = View.VISIBLE
        OzaraUiUtils.showToast(this, message)
        lifecycleScope.launch {
            delay(1100L)
            finishWithDirection(if (isIncoming) "MISSED" else "OUTGOING", elapsedSec)
        }
    }

    private fun endCall() {
        OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
        timeoutJob?.cancel()
        timerJob?.cancel()
        webRtcManager?.updateRemoteCallStatus(if (wasConnected) "ENDED" else "MISSED")
        finishWithDirection(
            direction = if (!wasConnected && isIncoming) "MISSED" else if (isIncoming) "INCOMING" else "OUTGOING",
            duration = if (wasConnected) elapsedSec else 0
        )
    }

    private fun finishWithDirection(direction: String, duration: Int) {
        if (recorded) return
        recorded = true
        OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
        OzaraSoundManager.playCallEnded(this)
        lifecycleScope.launch {
            if (peerUid.isNotBlank()) {
                OzaraRepository.recordCall(
                    context = this@CallActivity,
                    peerUid = peerUid,
                    peerName = peerName,
                    callType = if (videoOn) "VIDEO" else "VOICE",
                    direction = direction,
                    durationSec = duration
                )
            }
            OzaraMotion.finishActivityIos(this@CallActivity)
        }
    }

    override fun onDestroy() {
        OzaraNotificationManager.cancelIncomingCallNotification(this, callId, peerUid)
        timeoutJob?.cancel()
        timerJob?.cancel()
        webRtcManager?.dispose()
        webRtcManager = null
        runCatching {
            audioManager?.isSpeakerphoneOn = false
            audioManager?.mode = AudioManager.MODE_NORMAL
        }
        OzaraAppState.isCallActive = false
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_IS_INCOMING = "extra_is_incoming"
        const val EXTRA_AUTO_ACCEPT = "extra_auto_accept"
        const val EXTRA_PEER_UID = "extra_peer_uid"
        const val EXTRA_PEER_NAME = "extra_peer_name"
        const val EXTRA_CALL_TYPE = "extra_call_type"
    }
}
