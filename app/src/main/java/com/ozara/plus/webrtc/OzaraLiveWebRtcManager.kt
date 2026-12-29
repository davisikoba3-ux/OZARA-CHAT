package com.ozara.plus.webrtc

import android.content.Context
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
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
import org.webrtc.MediaStreamTrack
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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class OzaraLiveWebRtcManager(
    context: Context,
    private val roomId: String,
    private val isHost: Boolean,
    private val myUid: String,
    private val myName: String,
    private val onStatusText: (String) -> Unit,
    private val onViewerPeerCountChanged: (Int) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val fs = OzaraFirebase.firestore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var surfaceRenderer: SurfaceViewRenderer? = null

    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    // Broadcaster: one PeerConnection per viewerUid
    private val hostPeerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val hostRemoteDescApplied = ConcurrentHashMap<String, Boolean>()
    private val hostSessionKeys = ConcurrentHashMap<String, String>()
    private val hostPendingCands = ConcurrentHashMap<String, MutableList<IceCandidate>>()
    private val hostCandRegs = ConcurrentHashMap<String, ListenerRegistration>()
    private var viewersReg: ListenerRegistration? = null

    // Viewer: single receive-only PeerConnection
    private var viewerPc: PeerConnection? = null
    private var viewerDocReg: ListenerRegistration? = null
    private var viewerCandReg: ListenerRegistration? = null
    private val viewerPendingCands = mutableListOf<IceCandidate>()
    private var viewerRemoteDescApplied = false
    private var viewerRemoteVideoTrack: VideoTrack? = null
    private var viewerRemoteAudioTrack: AudioTrack? = null
    private var viewerSessionId: String = ""

    @Volatile
    private var rendererInitialized = false
    private val disposed = AtomicBoolean(false)

    fun initRenderer(renderer: SurfaceViewRenderer) {
        if (rendererInitialized || disposed.get()) return
        rendererInitialized = true
        surfaceRenderer = renderer
        val egl = eglBase ?: EglBase.create().also { eglBase = it }
        renderer.init(egl.eglBaseContext, null)
        renderer.setEnableHardwareScaler(true)
        renderer.setMirror(isHost)

        videoTrack?.addSink(renderer)
        viewerRemoteVideoTrack?.let {
            it.setEnabled(true)
            it.addSink(renderer)
        }
    }

    fun start() {
        if (disposed.get()) return
        ensureFactoryInitialized(appContext)
        val egl = eglBase ?: EglBase.create().also { eglBase = it }
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()

        if (isHost) {
            startHostBroadcast(egl)
        } else {
            startViewerWatch()
        }
    }

    private fun buildRtcConfig(): PeerConnection.RTCConfiguration {
        val iceServers = buildList {
            add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
            add(PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer())
            add(PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer())
            val turnUrl = com.example.BuildConfig.TURN_SERVER_URL.trim()
            if (turnUrl.isNotBlank() && turnUrl != "TURN_SERVER_URL_DEFAULT_VALUE") {
                val b = PeerConnection.IceServer.builder(turnUrl)
                val user = com.example.BuildConfig.TURN_USERNAME.trim()
                val cred = com.example.BuildConfig.TURN_CREDENTIAL
                if (user.isNotBlank() && user != "TURN_USERNAME_DEFAULT_VALUE") b.setUsername(user)
                if (cred.isNotBlank() && cred != "TURN_CREDENTIAL_DEFAULT_VALUE") b.setPassword(cred)
                add(b.createIceServer())
            }
        }
        return PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
    }

    private fun startHostBroadcast(egl: EglBase) {
        val pf = factory ?: return
        val aSrc = pf.createAudioSource(MediaConstraints())
        audioSource = aSrc
        audioTrack = pf.createAudioTrack("ozara_live_audio", aSrc).apply { setEnabled(true) }

        val enumerator = Camera2Enumerator(appContext)
        val dev = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
        if (dev != null) {
            val capturer = enumerator.createCapturer(dev, null)
            if (capturer != null) {
                val vSrc = pf.createVideoSource(capturer.isScreencast)
                val texHelper = SurfaceTextureHelper.create("OzaraLiveCapture", egl.eglBaseContext)
                capturer.initialize(texHelper, appContext, vSrc.capturerObserver)
                val (capW, capH, capFps) = pickBestCaptureFormat(enumerator, dev)
                runCatching { capturer.startCapture(capW, capH, capFps) }
                val vTrack = pf.createVideoTrack("ozara_live_video", vSrc).apply {
                    setEnabled(true)
                    surfaceRenderer?.let { addSink(it) }
                }
                videoCapturer = capturer
                surfaceTextureHelper = texHelper
                videoSource = vSrc
                videoTrack = vTrack
            }
        }

        onStatusText("You are LIVE")
        val viewersCol = fs.collection("liveBroadcasts").document(roomId).collection("viewers")
        viewersReg = viewersCol.addSnapshotListener { snap, err ->
            if (err != null || snap == null || disposed.get()) return@addSnapshotListener
            for (change in snap.documentChanges) {
                val doc = change.document
                val vUid = doc.id
                if (vUid == myUid) continue
                when (change.type) {
                    DocumentChange.Type.ADDED, DocumentChange.Type.MODIFIED -> {
                        val offerSdp = doc.getString("offerSdp").orEmpty()
                        if (offerSdp.isBlank()) continue
                        val sessionId = doc.getString("sessionId").orEmpty()
                        val offerKey = "$sessionId|${offerSdp.hashCode()}"
                        if (hostSessionKeys[vUid] != offerKey) {
                            createHostPeerForViewer(vUid, offerSdp, sessionId, offerKey)
                        }
                    }
                    DocumentChange.Type.REMOVED -> {
                        cleanupHostViewerPeer(vUid)
                    }
                }
            }
            onViewerPeerCountChanged(hostPeerConnections.size)
        }
    }

    private fun createHostPeerForViewer(
        viewerUid: String,
        offerSdp: String,
        sessionId: String,
        offerKey: String
    ) {
        val pf = factory ?: return
        cleanupHostViewerPeer(viewerUid)
        hostSessionKeys[viewerUid] = offerKey

        val viewerDocRef = fs.collection("liveBroadcasts").document(roomId)
            .collection("viewers").document(viewerUid)
        val candsCol = viewerDocRef.collection("candidates")

        val pc = pf.createPeerConnection(buildRtcConfig(), object : PeerConnection.Observer {
            override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                if (s == PeerConnection.IceConnectionState.FAILED || s == PeerConnection.IceConnectionState.CLOSED) {
                    onViewerPeerCountChanged(hostPeerConnections.size)
                }
            }
            override fun onIceConnectionReceivingChange(b: Boolean) = Unit
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(cand: IceCandidate?) {
                val c = cand ?: return
                scope.launch {
                    runCatching {
                        val payload = hashMapOf<String, Any>(
                            "senderId" to myUid,
                            "sdpMid" to (c.sdpMid ?: ""),
                            "sdpMLineIndex" to c.sdpMLineIndex,
                            "candidate" to c.sdp,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                        if (sessionId.isNotBlank()) payload["sessionId"] = sessionId
                        candsCol.add(payload).await()
                    }
                }
            }
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) = Unit
            override fun onAddStream(p0: MediaStream?) = Unit
            override fun onRemoveStream(p0: MediaStream?) = Unit
            override fun onDataChannel(p0: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) = Unit
        }) ?: return

        hostPeerConnections[viewerUid] = pc
        onViewerPeerCountChanged(hostPeerConnections.size)

        hostCandRegs[viewerUid] = candsCol.addSnapshotListener { snap, err ->
            if (err != null || snap == null || disposed.get()) return@addSnapshotListener
            for (ch in snap.documentChanges) {
                if (ch.type != DocumentChange.Type.ADDED) continue
                val d = ch.document
                val sender = d.getString("senderId").orEmpty()
                if (sender == myUid || sender.isBlank()) continue
                val candSession = d.getString("sessionId").orEmpty()
                if (sessionId.isNotBlank() && candSession.isNotBlank() && candSession != sessionId) continue
                val candStr = d.getString("candidate").orEmpty()
                if (candStr.isBlank()) continue
                val ice = IceCandidate(
                    d.getString("sdpMid").orEmpty(),
                    d.getLong("sdpMLineIndex")?.toInt() ?: 0,
                    candStr
                )
                if (hostRemoteDescApplied[viewerUid] == true) {
                    pc.addIceCandidate(ice)
                } else {
                    hostPendingCands.getOrPut(viewerUid) { mutableListOf() }.add(ice)
                }
            }
        }

        val offer = SessionDescription(SessionDescription.Type.OFFER, offerSdp)
        pc.setRemoteDescription(object : SdpAdapter() {
            override fun onSetSuccess() {
                if (disposed.get()) return
                hostRemoteDescApplied[viewerUid] = true
                hostPendingCands.remove(viewerUid)?.forEach { pc.addIceCandidate(it) }

                var boundAudio = false
                var boundVideo = false
                for (transceiver in pc.transceivers) {
                    if (transceiver.isStopped) continue
                    when (transceiver.mediaType) {
                        MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO -> {
                            if (!boundAudio) {
                                runCatching { transceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_ONLY }
                                audioTrack?.let { tr ->
                                    runCatching { transceiver.sender.setTrack(tr, false) }
                                    runCatching { transceiver.sender.setStreams(listOf("ozara_live")) }
                                    boundAudio = true
                                }
                            }
                        }
                        MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO -> {
                            if (!boundVideo) {
                                runCatching { transceiver.direction = RtpTransceiver.RtpTransceiverDirection.SEND_ONLY }
                                videoTrack?.let { tr ->
                                    runCatching { transceiver.sender.setTrack(tr, false) }
                                    runCatching { transceiver.sender.setStreams(listOf("ozara_live")) }
                                    boundVideo = true
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                if (!boundAudio) audioTrack?.let { pc.addTrack(it, listOf("ozara_live")) }
                if (!boundVideo) videoTrack?.let { pc.addTrack(it, listOf("ozara_live")) }

                pc.createAnswer(object : SdpAdapter() {
                    override fun onCreateSuccess(sdp: SessionDescription?) {
                        val ans = sdp ?: return
                        pc.setLocalDescription(object : SdpAdapter() {
                            override fun onSetSuccess() {
                                scope.launch {
                                    runCatching {
                                        val update = hashMapOf<String, Any>(
                                            "answerSdp" to ans.description,
                                            "status" to "CONNECTED",
                                            "updatedAt" to FieldValue.serverTimestamp()
                                        )
                                        if (sessionId.isNotBlank()) update["sessionId"] = sessionId
                                        viewerDocRef.update(update).await()
                                    }
                                }
                            }
                            override fun onSetFailure(err: String?) {
                                hostSessionKeys.remove(viewerUid)
                            }
                        }, ans)
                    }
                    override fun onCreateFailure(err: String?) {
                        hostSessionKeys.remove(viewerUid)
                    }
                }, MediaConstraints())
            }

            override fun onSetFailure(err: String?) {
                hostSessionKeys.remove(viewerUid)
            }
        }, offer)
    }

    private fun cleanupHostViewerPeer(viewerUid: String) {
        hostCandRegs.remove(viewerUid)?.remove()
        hostRemoteDescApplied.remove(viewerUid)
        hostSessionKeys.remove(viewerUid)
        hostPendingCands.remove(viewerUid)
        hostPeerConnections.remove(viewerUid)?.let { pc ->
            runCatching { pc.close() }
            runCatching { pc.dispose() }
        }
    }

    private fun startViewerWatch() {
        val pf = factory ?: return
        val sessionId = UUID.randomUUID().toString()
        viewerSessionId = sessionId
        viewerRemoteDescApplied = false
        synchronized(viewerPendingCands) { viewerPendingCands.clear() }
        onStatusText("Connecting to live stream...")

        val viewerDocRef = fs.collection("liveBroadcasts").document(roomId)
            .collection("viewers").document(myUid)
        val candsCol = viewerDocRef.collection("candidates")

        val pc = pf.createPeerConnection(buildRtcConfig(), object : PeerConnection.Observer {
            override fun onSignalingChange(s: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
                when (s) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> onStatusText("LIVE")
                    PeerConnection.IceConnectionState.DISCONNECTED,
                    PeerConnection.IceConnectionState.FAILED -> onStatusText("Reconnecting...")
                    else -> Unit
                }
            }
            override fun onIceConnectionReceivingChange(b: Boolean) = Unit
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(cand: IceCandidate?) {
                val c = cand ?: return
                scope.launch {
                    runCatching {
                        candsCol.add(
                            mapOf(
                                "senderId" to myUid,
                                "sessionId" to sessionId,
                                "sdpMid" to (c.sdpMid ?: ""),
                                "sdpMLineIndex" to c.sdpMLineIndex,
                                "candidate" to c.sdp,
                                "createdAt" to FieldValue.serverTimestamp()
                            )
                        ).await()
                    }
                }
            }
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) {
                stream?.audioTracks?.firstOrNull()?.let { it.setEnabled(true); viewerRemoteAudioTrack = it }
                val track = stream?.videoTracks?.firstOrNull() ?: return
                attachViewerVideoTrack(track)
            }
            override fun onRemoveStream(p0: MediaStream?) = Unit
            override fun onDataChannel(p0: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is AudioTrack) {
                    track.setEnabled(true)
                    viewerRemoteAudioTrack = track
                } else if (track is VideoTrack) {
                    attachViewerVideoTrack(track)
                }
            }
            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is AudioTrack) {
                    track.setEnabled(true)
                    viewerRemoteAudioTrack = track
                } else if (track is VideoTrack) {
                    attachViewerVideoTrack(track)
                }
            }
        }) ?: run {
            onStatusText("Could not initialize live video")
            return
        }
        viewerPc = pc

        pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        )
        pc.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        )

        viewerDocReg = viewerDocRef.addSnapshotListener { snap, err ->
            if (err != null || snap == null || !snap.exists() || disposed.get()) return@addSnapshotListener
            if (snap.getString("sessionId").orEmpty() != sessionId) return@addSnapshotListener
            val ans = snap.getString("answerSdp").orEmpty()
            if (ans.isNotBlank() && !viewerRemoteDescApplied) {
                val answer = SessionDescription(SessionDescription.Type.ANSWER, ans)
                pc.setRemoteDescription(object : SdpAdapter() {
                    override fun onSetSuccess() {
                        synchronized(viewerPendingCands) {
                            viewerRemoteDescApplied = true
                            viewerPendingCands.forEach { pc.addIceCandidate(it) }
                            viewerPendingCands.clear()
                        }
                    }
                    override fun onSetFailure(err: String?) {
                        onStatusText("Stream sync error: ${err.orEmpty().take(40)}")
                    }
                }, answer)
            }
        }

        viewerCandReg = candsCol.addSnapshotListener { snap, err ->
            if (err != null || snap == null || disposed.get()) return@addSnapshotListener
            for (ch in snap.documentChanges) {
                if (ch.type != DocumentChange.Type.ADDED) continue
                val d = ch.document
                val sender = d.getString("senderId").orEmpty()
                if (sender == myUid || sender.isBlank()) continue
                if (d.getString("sessionId").orEmpty() != sessionId) continue
                val candStr = d.getString("candidate").orEmpty()
                if (candStr.isBlank()) continue
                val ice = IceCandidate(
                    d.getString("sdpMid").orEmpty(),
                    d.getLong("sdpMLineIndex")?.toInt() ?: 0,
                    candStr
                )
                synchronized(viewerPendingCands) {
                    if (viewerRemoteDescApplied) pc.addIceCandidate(ice)
                    else viewerPendingCands.add(ice)
                }
            }
        }

        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
        pc.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                val offer = sdp ?: return
                pc.setLocalDescription(object : SdpAdapter() {
                    override fun onSetSuccess() {
                        scope.launch {
                            val writeRes = runCatching {
                                viewerDocRef.set(
                                    mapOf(
                                        "viewerId" to myUid,
                                        "viewerName" to myName,
                                        "sessionId" to sessionId,
                                        "offerSdp" to offer.description,
                                        "answerSdp" to "",
                                        "status" to "JOINING",
                                        "createdAt" to FieldValue.serverTimestamp(),
                                        "updatedAt" to FieldValue.serverTimestamp()
                                    )
                                ).await()
                            }
                            if (writeRes.isFailure) {
                                onStatusText("Unable to join broadcast room")
                            }
                        }
                    }
                    override fun onSetFailure(err: String?) {
                        onStatusText("Offer setup failed")
                    }
                }, offer)
            }
            override fun onCreateFailure(err: String?) {
                onStatusText("Offer creation failed")
            }
        }, constraints)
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

    private fun attachViewerVideoTrack(track: VideoTrack) {
        if (disposed.get()) return
        viewerRemoteVideoTrack = track
        track.setEnabled(true)
        surfaceRenderer?.let { r ->
            runCatching { track.removeSink(r) }
            runCatching { track.addSink(r) }
        }
        onStatusText("LIVE")
    }

    fun switchCamera() {
        videoCapturer?.switchCamera(null)
    }

    fun setMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        viewersReg?.remove()
        viewersReg = null
        viewerDocReg?.remove()
        viewerDocReg = null
        viewerCandReg?.remove()
        viewerCandReg = null

        if (!isHost && myUid.isNotBlank()) {
            runCatching {
                fs.collection("liveBroadcasts").document(roomId)
                    .collection("viewers").document(myUid).delete()
            }
        }

        hostCandRegs.values.forEach { runCatching { it.remove() } }
        hostCandRegs.clear()
        hostPeerConnections.values.forEach { pc ->
            runCatching { pc.close() }
            runCatching { pc.dispose() }
        }
        hostPeerConnections.clear()

        runCatching { viewerPc?.close() }
        runCatching { viewerPc?.dispose() }
        viewerPc = null

        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null

        surfaceRenderer?.let { r ->
            runCatching { videoTrack?.removeSink(r) }
            runCatching { viewerRemoteVideoTrack?.removeSink(r) }
        }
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

        runCatching { factory?.dispose() }
        factory = null

        runCatching { surfaceRenderer?.release() }
        surfaceRenderer = null

        runCatching { eglBase?.release() }
        eglBase = null
        runCatching { scope.cancel() }
    }

    private open class SdpAdapter : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(err: String?) = Unit
        override fun onSetFailure(err: String?) = Unit
    }

    companion object {
        @Volatile
        private var initialized = false

        @Synchronized
        private fun ensureFactoryInitialized(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .setEnableInternalTracer(false)
                    .createInitializationOptions()
            )
            initialized = true
        }
    }
}
