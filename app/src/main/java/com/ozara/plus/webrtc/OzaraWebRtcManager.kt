package com.ozara.plus.webrtc

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.ozara.plus.firebase.OperationType
import com.ozara.plus.firebase.OzaraFirebase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicBoolean

sealed class WebRtcCallState {
    data object Ringing : WebRtcCallState()
    data object Connecting : WebRtcCallState()
    data object Connected : WebRtcCallState()
    data object Declined : WebRtcCallState()
    data object Missed : WebRtcCallState()
    data object Ended : WebRtcCallState()
    data class Failed(val reason: String) : WebRtcCallState()
}

class OzaraWebRtcManager(
    context: Context,
    private val callId: String,
    private val isVideoCall: Boolean,
    private val onStateChanged: (WebRtcCallState) -> Unit,
    private val onRemoteVideoChanged: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val fs = OzaraFirebase.firestore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null

    private var callDocReg: ListenerRegistration? = null
    private var candidatesReg: ListenerRegistration? = null

    private var remoteVideoTrack: VideoTrack? = null
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()
    private var remoteSdpApplied = false
    private var answerCreated = false
    @Volatile
    private var acceptRequested = false
    @Volatile
    private var renderersInitialized = false
    private val disposed = AtomicBoolean(false)

    fun initRenderers(local: SurfaceViewRenderer, remote: SurfaceViewRenderer) {
        if (renderersInitialized || disposed.get()) return
        renderersInitialized = true
        localRenderer = local
        remoteRenderer = remote
        val egl = eglBase ?: EglBase.create().also { eglBase = it }
        remote.init(egl.eglBaseContext, null)
        remote.setEnableHardwareScaler(true)
        remote.setMirror(false)

        local.init(egl.eglBaseContext, null)
        local.setEnableHardwareScaler(true)
        local.setMirror(true)
        local.setZOrderMediaOverlay(true)

        remoteVideoTrack?.let { track ->
            track.setEnabled(true)
            track.addSink(remote)
            onRemoteVideoChanged(true)
        }
    }

    private fun attachRemoteVideoTrack(track: VideoTrack) {
        if (disposed.get()) return
        remoteVideoTrack = track
        track.setEnabled(true)
        remoteRenderer?.let { renderer ->
            runCatching { track.removeSink(renderer) }
            runCatching { track.addSink(renderer) }
        }
        onRemoteVideoChanged(true)
    }

    private fun ensurePeerConnection() {
        if (peerConnection != null || disposed.get()) return
        ensureFactoryInitialized(appContext)
        val egl = eglBase ?: EglBase.create().also { eglBase = it }

        val pf = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        factory = pf

        val iceServers = buildList {
            add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
            add(PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer())
            add(PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer())
            val turnUrl = com.example.BuildConfig.TURN_SERVER_URL.trim()
            if (turnUrl.isNotBlank() && turnUrl != "TURN_SERVER_URL_DEFAULT_VALUE") {
                val builder = PeerConnection.IceServer.builder(turnUrl)
                val turnUser = com.example.BuildConfig.TURN_USERNAME.trim()
                val turnCred = com.example.BuildConfig.TURN_CREDENTIAL
                if (turnUser.isNotBlank() && turnUser != "TURN_USERNAME_DEFAULT_VALUE") {
                    builder.setUsername(turnUser)
                }
                if (turnCred.isNotBlank() && turnCred != "TURN_CREDENTIAL_DEFAULT_VALUE") {
                    builder.setPassword(turnCred)
                }
                add(builder.createIceServer())
            }
        }
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pc = pf.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                when (state) {
                    PeerConnection.IceConnectionState.CHECKING -> onStateChanged(WebRtcCallState.Connecting)
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> onStateChanged(WebRtcCallState.Connected)
                    PeerConnection.IceConnectionState.FAILED -> onStateChanged(WebRtcCallState.Failed("Connection lost"))
                    PeerConnection.IceConnectionState.CLOSED -> onStateChanged(WebRtcCallState.Ended)
                    // Do not kill call on transient DISCONNECTED state
                    else -> Unit
                }
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

            override fun onIceCandidate(candidate: IceCandidate?) {
                val cand = candidate ?: return
                val myUid = runCatching { Firebase.auth.currentUser?.uid }.getOrNull().orEmpty()
                if (myUid.isBlank()) return
                scope.launch {
                    runCatching {
                        fs.collection("calls").document(callId)
                            .collection("candidates")
                            .add(
                                mapOf(
                                    "senderId" to myUid,
                                    "sdpMid" to (cand.sdpMid ?: ""),
                                    "sdpMLineIndex" to cand.sdpMLineIndex,
                                    "candidate" to cand.sdp,
                                    "createdAt" to FieldValue.serverTimestamp()
                                )
                            ).await()
                    }
                }
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

            override fun onAddStream(stream: MediaStream?) {
                val remoteVideo = stream?.videoTracks?.firstOrNull() ?: return
                attachRemoteVideoTrack(remoteVideo)
            }

            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(channel: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is VideoTrack) {
                    attachRemoteVideoTrack(track)
                }
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is VideoTrack) {
                    attachRemoteVideoTrack(track)
                }
            }
        }) ?: throw IllegalStateException("Unable to create PeerConnection")

        peerConnection = pc

        val aSource = pf.createAudioSource(MediaConstraints())
        audioSource = aSource
        val aTrack = pf.createAudioTrack("ozara_audio_0", aSource).apply { setEnabled(true) }
        audioTrack = aTrack
        pc.addTrack(aTrack, listOf("ozara_stream"))

        if (isVideoCall) {
            startVideoCapture(pf, pc, egl)
        }
    }

    private fun startVideoCapture(pf: PeerConnectionFactory, pc: PeerConnection, egl: EglBase) {
        if (videoTrack != null) return
        val enumerator = Camera2Enumerator(appContext)
        val deviceName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: return
        val capturer = enumerator.createCapturer(deviceName, null) ?: return
        val vSource = pf.createVideoSource(capturer.isScreencast)
        val texHelper = SurfaceTextureHelper.create("OzaraCaptureThread", egl.eglBaseContext)
        capturer.initialize(texHelper, appContext, vSource.capturerObserver)
        val (capW, capH, capFps) = pickBestCaptureFormat(enumerator, deviceName)
        runCatching { capturer.startCapture(capW, capH, capFps) }

        val vTrack = pf.createVideoTrack("ozara_video_0", vSource).apply {
            setEnabled(true)
            localRenderer?.let { addSink(it) }
        }
        videoCapturer = capturer
        surfaceTextureHelper = texHelper
        videoSource = vSource
        videoTrack = vTrack
        pc.addTrack(vTrack, listOf("ozara_stream"))
    }

    private fun pickBestCaptureFormat(enumerator: Camera2Enumerator, deviceName: String): Triple<Int, Int, Int> {
        val formats = runCatching { enumerator.getSupportedFormats(deviceName) }.getOrNull().orEmpty()
        val chosen = formats
            .filter { it.width in 320..1280 && it.height in 240..1280 }
            .maxByOrNull { it.width * it.height }
            ?: formats.minByOrNull { it.width * it.height }
        return if (chosen != null) {
            val fps = (chosen.framerate?.max ?: 30).coerceIn(15, 30)
            Triple(chosen.width, chosen.height, fps)
        } else {
            Triple(640, 480, 30)
        }
    }

    fun startOutgoingCall(
        callerId: String,
        callerName: String,
        receiverId: String,
        receiverName: String
    ) {
        if (receiverId.isBlank()) {
            onStateChanged(WebRtcCallState.Failed("Call failed"))
            return
        }
        scope.launch {
            try {
                ensurePeerConnection()
                val pc = peerConnection ?: error("PeerConnection unavailable")

                val docPayload = hashMapOf(
                    "callerId" to callerId,
                    "callerName" to callerName.ifBlank { "Member" },
                    "receiverId" to receiverId,
                    "receiverName" to receiverName.ifBlank { "Member" },
                    "callType" to if (isVideoCall) "VIDEO" else "VOICE",
                    "status" to "RINGING",
                    "offerSdp" to "",
                    "answerSdp" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                fs.collection("calls").document(callId).set(docPayload).await()
                onStateChanged(WebRtcCallState.Ringing)

                listenSignaling(myUid = callerId, isCaller = true)

                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isVideoCall) "true" else "false"))
                }
                pc.createOffer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(sdp: SessionDescription?) {
                        val offer = sdp ?: return
                        pc.setLocalDescription(object : SdpObserverAdapter() {
                            override fun onSetSuccess() {
                                scope.launch {
                                    runCatching {
                                        fs.collection("calls").document(callId).update(
                                            mapOf(
                                                "offerSdp" to offer.description,
                                                "updatedAt" to FieldValue.serverTimestamp()
                                            )
                                        ).await()
                                    }.onFailure {
                                        onStateChanged(WebRtcCallState.Failed("Call failed"))
                                    }
                                }
                            }

                            override fun onSetFailure(err: String?) {
                                onStateChanged(WebRtcCallState.Failed("Call failed"))
                            }
                        }, offer)
                    }

                    override fun onCreateFailure(err: String?) {
                        onStateChanged(WebRtcCallState.Failed("Call failed"))
                    }
                }, constraints)
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "calls/$callId")
                onStateChanged(WebRtcCallState.Failed("Call failed"))
            }
        }
    }

    fun observeIncomingCall(myUid: String) {
        onStateChanged(WebRtcCallState.Ringing)
        listenSignaling(myUid = myUid, isCaller = false)
    }

    fun acceptIncomingCall(myUid: String) {
        acceptRequested = true
        scope.launch {
            try {
                onStateChanged(WebRtcCallState.Connecting)
                ensurePeerConnection()
                val snap = fs.collection("calls").document(callId).get().await()
                val offerSdp = snap.getString("offerSdp").orEmpty()
                if (offerSdp.isNotBlank() && !answerCreated) {
                    applyOfferAndSendAnswer(offerSdp)
                } else {
                    fs.collection("calls").document(callId).update(
                        mapOf("status" to "ACCEPTED", "updatedAt" to FieldValue.serverTimestamp())
                    ).await()
                }
            } catch (e: Exception) {
                OzaraFirebase.handleFirestoreError(e, OperationType.WRITE, "calls/$callId")
                onStateChanged(WebRtcCallState.Failed("Call failed"))
            }
        }
    }

    fun declineIncomingCall() {
        scope.launch {
            runCatching {
                fs.collection("calls").document(callId).update(
                    mapOf("status" to "DECLINED", "updatedAt" to FieldValue.serverTimestamp())
                ).await()
            }
            onStateChanged(WebRtcCallState.Declined)
        }
    }

    private fun listenSignaling(myUid: String, isCaller: Boolean) {
        callDocReg?.remove()
        candidatesReg?.remove()

        val callRef = fs.collection("calls").document(callId)
        callDocReg = callRef.addSnapshotListener { snap, err ->
            if (err != null) {
                OzaraFirebase.handleFirestoreError(err, OperationType.GET, "calls/$callId")
                onStateChanged(WebRtcCallState.Failed("Call failed"))
                return@addSnapshotListener
            }
            if (snap == null || !snap.exists()) return@addSnapshotListener

            val status = snap.getString("status").orEmpty()
            when (status) {
                "DECLINED" -> {
                    onStateChanged(WebRtcCallState.Declined)
                    return@addSnapshotListener
                }
                "MISSED" -> {
                    onStateChanged(WebRtcCallState.Missed)
                    return@addSnapshotListener
                }
                "ENDED" -> {
                    onStateChanged(WebRtcCallState.Ended)
                    return@addSnapshotListener
                }
                "FAILED" -> {
                    onStateChanged(WebRtcCallState.Failed("Call failed"))
                    return@addSnapshotListener
                }
            }

            if (isCaller) {
                val answerSdp = snap.getString("answerSdp").orEmpty()
                if (answerSdp.isNotBlank() && !remoteSdpApplied) {
                    applyRemoteAnswer(answerSdp)
                }
            } else if (acceptRequested && peerConnection != null && !answerCreated) {
                val offerSdp = snap.getString("offerSdp").orEmpty()
                if (offerSdp.isNotBlank()) {
                    applyOfferAndSendAnswer(offerSdp)
                }
            }
        }

        candidatesReg = callRef.collection("candidates").addSnapshotListener { snap, err ->
            if (err != null || snap == null) return@addSnapshotListener
            for (change in snap.documentChanges) {
                if (change.type != DocumentChange.Type.ADDED) continue
                val doc = change.document
                val senderId = doc.getString("senderId").orEmpty()
                if (senderId.isBlank() || senderId == myUid) continue
                val sdpMid = doc.getString("sdpMid").orEmpty()
                val sdpMLineIndex = doc.getLong("sdpMLineIndex")?.toInt() ?: 0
                val candStr = doc.getString("candidate").orEmpty()
                if (candStr.isBlank()) continue
                val ice = IceCandidate(sdpMid, sdpMLineIndex, candStr)
                synchronized(pendingRemoteCandidates) {
                    if (remoteSdpApplied && peerConnection != null) {
                        peerConnection?.addIceCandidate(ice)
                    } else {
                        pendingRemoteCandidates.add(ice)
                    }
                }
            }
        }
    }

    private fun applyRemoteAnswer(answerSdp: String) {
        val pc = peerConnection ?: return
        onStateChanged(WebRtcCallState.Connecting)
        val desc = SessionDescription(SessionDescription.Type.ANSWER, answerSdp)
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                flushPendingIceCandidates()
            }

            override fun onSetFailure(err: String?) {
                onStateChanged(WebRtcCallState.Failed("Call failed"))
            }
        }, desc)
    }

    private fun applyOfferAndSendAnswer(offerSdp: String) {
        val pc = peerConnection ?: return
        if (answerCreated) return
        answerCreated = true
        val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        pc.setRemoteDescription(object : SdpObserverAdapter() {
            override fun onSetSuccess() {
                flushPendingIceCandidates()
                val constraints = MediaConstraints().apply {
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                    mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", if (isVideoCall) "true" else "false"))
                }
                pc.createAnswer(object : SdpObserverAdapter() {
                    override fun onCreateSuccess(sdp: SessionDescription?) {
                        val answer = sdp ?: return
                        pc.setLocalDescription(object : SdpObserverAdapter() {
                            override fun onSetSuccess() {
                                scope.launch {
                                    runCatching {
                                        fs.collection("calls").document(callId).update(
                                            mapOf(
                                                "answerSdp" to answer.description,
                                                "status" to "CONNECTED",
                                                "updatedAt" to FieldValue.serverTimestamp()
                                            )
                                        ).await()
                                    }.onFailure {
                                        onStateChanged(WebRtcCallState.Failed("Call failed"))
                                    }
                                }
                            }

                            override fun onSetFailure(err: String?) {
                                onStateChanged(WebRtcCallState.Failed("Call failed"))
                            }
                        }, answer)
                    }

                    override fun onCreateFailure(err: String?) {
                        onStateChanged(WebRtcCallState.Failed("Call failed"))
                    }
                }, constraints)
            }

            override fun onSetFailure(err: String?) {
                onStateChanged(WebRtcCallState.Failed("Call failed"))
            }
        }, offer)
    }

    private fun flushPendingIceCandidates() {
        synchronized(pendingRemoteCandidates) {
            remoteSdpApplied = true
            val pc = peerConnection ?: return
            pendingRemoteCandidates.forEach { pc.addIceCandidate(it) }
            pendingRemoteCandidates.clear()
        }
    }

    fun setMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    fun setVideoEnabled(enabled: Boolean) {
        val pc = peerConnection
        val pf = factory
        val egl = eglBase
        if (enabled && videoTrack == null && pc != null && pf != null && egl != null) {
            startVideoCapture(pf, pc, egl)
        }
        videoTrack?.setEnabled(enabled)
    }

    fun switchCamera() {
        videoCapturer?.switchCamera(null)
    }

    fun updateRemoteCallStatus(finalStatus: String) {
        scope.launch {
            runCatching {
                fs.collection("calls").document(callId).update(
                    mapOf(
                        "status" to finalStatus,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
        }
    }

    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        callDocReg?.remove()
        candidatesReg?.remove()
        callDocReg = null
        candidatesReg = null

        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null

        runCatching { videoTrack?.dispose() }
        videoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null

        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null

        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        peerConnection = null

        runCatching { factory?.dispose() }
        factory = null

        remoteRenderer?.let { r -> runCatching { remoteVideoTrack?.removeSink(r) } }
        remoteVideoTrack = null

        runCatching { localRenderer?.release() }
        runCatching { remoteRenderer?.release() }
        localRenderer = null
        remoteRenderer = null

        runCatching { eglBase?.release() }
        eglBase = null
        runCatching { scope.cancel() }
    }

    private open class SdpObserverAdapter : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(err: String?) = Unit
        override fun onSetFailure(err: String?) = Unit
    }

    companion object {
        @Volatile
        private var factoryInitialized = false

        @Synchronized
        private fun ensureFactoryInitialized(context: Context) {
            if (factoryInitialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            factoryInitialized = true
        }
    }
}
