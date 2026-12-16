package com.amanfamily.app.call

import android.content.Context
import android.media.AudioManager
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One WebRTC peer connection with the microphone (and the camera for video calls). Signalling
 * messages use the same JSON shape as browsers: {type, sdp} and {candidate, sdpMid, sdpMLineIndex}.
 */
class RtcEngine(
    private val context: Context,
    iceServers: JsonArray,
    val video: Boolean,
    /** Send our camera (false when the parent only watches the child's camera). */
    private val sendVideo: Boolean = video,
    /** Start with the back camera: the child shows what is around them. */
    private val backCamera: Boolean = false,
    private val sendSignal: (JsonObject) -> Unit,
    private val onConnected: () -> Unit,
    private val onFailed: () -> Unit,
    private val onRemoteVideo: (VideoTrack) -> Unit,
) {
    private val pc: PeerConnection
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    private var videoSource: VideoSource? = null
    private var capturer: CameraVideoCapturer? = null
    @Volatile private var usingBack = false
    private var textureHelper: SurfaceTextureHelper? = null
    var localVideo: VideoTrack? = null
        private set
    private val pendingCandidates = mutableListOf<IceCandidate>()
    private var remoteSet = false
    private val audio = context.getSystemService(AudioManager::class.java)
    private val oldAudioMode = audio.mode
    @Volatile private var closed = false

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(c: IceCandidate) {
            sendSignal(buildJsonObject {
                put("candidate", c.sdp); put("sdpMid", c.sdpMid); put("sdpMLineIndex", c.sdpMLineIndex)
            })
        }
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            Log.i(TAG, "connection $state")
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> onConnected()
                PeerConnection.PeerConnectionState.FAILED -> if (!closed) onFailed()
                else -> Unit
            }
        }
        override fun onTrack(transceiver: RtpTransceiver) {
            (transceiver.receiver.track() as? VideoTrack)?.let(onRemoteVideo)
        }
        override fun onSignalingChange(s: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(b: Boolean) = Unit
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) = Unit
        override fun onAddStream(s: MediaStream) = Unit
        override fun onRemoveStream(s: MediaStream) = Unit
        override fun onDataChannel(d: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    init {
        val config = PeerConnection.RTCConfiguration(parseIce(iceServers)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        pc = factory(context).createPeerConnection(config, observer)
            ?: throw IllegalStateException("peer connection")
        audioSource = factory(context).createAudioSource(MediaConstraints())
        audioTrack = factory(context).createAudioTrack("aman-audio", audioSource)
        pc.addTrack(audioTrack, listOf("aman"))
        if (sendVideo) startCamera()
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        setSpeaker(video)
    }

    private fun startCamera() {
        val enumerator = Camera2Enumerator(context)
        val wanted: (String) -> Boolean = if (backCamera) enumerator::isBackFacing else enumerator::isFrontFacing
        val name = enumerator.deviceNames.firstOrNull(wanted) ?: enumerator.deviceNames.firstOrNull() ?: return
        usingBack = enumerator.isBackFacing(name)
        val cap = enumerator.createCapturer(name, null) ?: return
        val helper = SurfaceTextureHelper.create("aman-camera", egl.eglBaseContext)
        val source = factory(context).createVideoSource(false)
        cap.initialize(helper, context, source.capturerObserver)
        cap.startCapture(640, 480, 24)
        val track = factory(context).createVideoTrack("aman-video", source)
        pc.addTrack(track, listOf("aman"))
        capturer = cap; textureHelper = helper; videoSource = source; localVideo = track
    }

    // ------------------------------------------------------------ signalling
    suspend fun makeOffer() {
        val offer = create(true)
        setLocal(offer)
        sendSignal(buildJsonObject { put("type", "offer"); put("sdp", offer.description) })
    }

    suspend fun onSignal(data: JsonObject) {
        val type = data["type"]?.jsonPrimitive?.contentOrNull
        val sdp = data["sdp"]?.jsonPrimitive?.contentOrNull
        val cand = data["candidate"]?.jsonPrimitive?.contentOrNull
        when {
            type == "offer" && sdp != null -> {
                setRemote(SessionDescription(SessionDescription.Type.OFFER, sdp))
                val answer = create(false)
                setLocal(answer)
                sendSignal(buildJsonObject { put("type", "answer"); put("sdp", answer.description) })
            }
            type == "answer" && sdp != null -> setRemote(SessionDescription(SessionDescription.Type.ANSWER, sdp))
            cand != null -> {
                val c = IceCandidate(data["sdpMid"]?.jsonPrimitive?.contentOrNull ?: "0",
                    data["sdpMLineIndex"]?.jsonPrimitive?.intOrNull ?: 0, cand)
                if (remoteSet) pc.addIceCandidate(c) else pendingCandidates += c
            }
        }
    }

    private suspend fun create(offer: Boolean): SessionDescription = suspendCancellableCoroutine { cont ->
        val constraints = MediaConstraints().apply {
            mandatory += MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true")
            mandatory += MediaConstraints.KeyValuePair("OfferToReceiveVideo", video.toString())
        }
        val obs = object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) = cont.resume(d)
            override fun onCreateFailure(e: String?) = cont.resumeWithException(IllegalStateException(e))
            override fun onSetSuccess() = Unit
            override fun onSetFailure(e: String?) = Unit
        }
        if (offer) pc.createOffer(obs, constraints) else pc.createAnswer(obs, constraints)
    }

    private suspend fun setLocal(d: SessionDescription) = set(d, local = true)

    private suspend fun setRemote(d: SessionDescription) {
        set(d, local = false)
        remoteSet = true
        pendingCandidates.forEach(pc::addIceCandidate)
        pendingCandidates.clear()
    }

    private suspend fun set(d: SessionDescription, local: Boolean): Unit = suspendCancellableCoroutine { cont ->
        val obs = object : SdpObserver {
            override fun onCreateSuccess(d: SessionDescription) = Unit
            override fun onCreateFailure(e: String?) = Unit
            override fun onSetSuccess() = cont.resume(Unit)
            override fun onSetFailure(e: String?) = cont.resumeWithException(IllegalStateException(e))
        }
        if (local) pc.setLocalDescription(obs, d) else pc.setRemoteDescription(obs, d)
    }

    // -------------------------------------------------------------- controls
    fun setMuted(muted: Boolean) { audioTrack.setEnabled(!muted) }
    fun setCameraOn(on: Boolean) { localVideo?.setEnabled(on) }
    fun switchCamera() { capturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
        override fun onCameraSwitchDone(front: Boolean) { usingBack = !front }
        override fun onCameraSwitchError(error: String?) {}
    }) }

    /** Use the front or back camera (asked by the parent who watches). */
    fun useCamera(back: Boolean) {
        val cap = capturer ?: return
        if (back == usingBack) return
        val enumerator = Camera2Enumerator(context)
        val name = enumerator.deviceNames.firstOrNull { if (back) enumerator.isBackFacing(it) else enumerator.isFrontFacing(it) } ?: return
        cap.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(front: Boolean) { usingBack = !front }
            override fun onCameraSwitchError(error: String?) {}
        }, name)
    }

    @Suppress("DEPRECATION")
    fun setSpeaker(on: Boolean) { audio.isSpeakerphoneOn = on }

    fun close() {
        if (closed) return
        closed = true
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { textureHelper?.dispose() }
        runCatching { pc.dispose() }
        runCatching { audioSource.dispose() }
        @Suppress("DEPRECATION")
        runCatching { audio.isSpeakerphoneOn = false; audio.mode = oldAudioMode }
    }

    companion object {
        private const val TAG = "AmanCall"
        val egl: EglBase by lazy { EglBase.create() }
        @Volatile private var pcf: PeerConnectionFactory? = null

        fun factory(context: Context): PeerConnectionFactory = pcf ?: synchronized(this) {
            pcf ?: run {
                val app = context.applicationContext
                PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
                val adm = JavaAudioDeviceModule.builder(app)
                    .setUseHardwareAcousticEchoCanceler(true)
                    .setUseHardwareNoiseSuppressor(true)
                    .createAudioDeviceModule()
                PeerConnectionFactory.builder()
                    .setAudioDeviceModule(adm)
                    .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                    .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                    .createPeerConnectionFactory().also { pcf = it }
            }
        }

        /** [{"urls": [...], "username": "...", "credential": "..."}] from the server. */
        fun parseIce(arr: JsonArray): List<PeerConnection.IceServer> = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val urls = when (val u = o["urls"]) {
                is JsonArray -> u.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> listOfNotNull(u.contentOrNull)
                else -> emptyList()
            }
            if (urls.isEmpty()) return@mapNotNull null
            PeerConnection.IceServer.builder(urls)
                .setUsername(o["username"]?.jsonPrimitive?.contentOrNull ?: "")
                .setPassword(o["credential"]?.jsonPrimitive?.contentOrNull ?: "")
                .createIceServer()
        }
    }
}
