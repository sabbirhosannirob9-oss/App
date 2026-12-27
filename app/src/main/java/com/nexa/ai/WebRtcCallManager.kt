package com.nexa.ai

import android.content.Context
import android.media.AudioManager
import org.webrtc.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WebRTC peer media engine. Signaling stays on the ephemeral WebSocket;
 * media flows peer-to-peer and is never written to storage.
 */
class WebRtcCallManager(
    context: Context,
    private val peerId: String,
    private val videoEnabled: Boolean,
    private val sendSignal: (String, String, org.json.JSONObject) -> Unit,
    private val onState: (String) -> Unit,
    private val onRemoteVideo: (VideoTrack?) -> Unit,
    private val onDataMessage: (String) -> Unit = {},
    private val onFileReceived: (String, String, ByteArray) -> Unit = { _, _, _ -> },
    private val dataOnly: Boolean = false,
    private val iceServers: List<PeerConnection.IceServer> = emptyList()
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val closed = AtomicBoolean(false)
    private val egl = EglBase.create()
    private val factory: PeerConnectionFactory
    private val peer: PeerConnection
    private val audioTrack: AudioTrack
    private var videoTrack: VideoTrack? = null
    private var cameraCapturer: VideoCapturer? = null
    private var cameraEnumerator: CameraEnumerator? = null
    @Volatile private var currentCameraName: String? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    @Volatile private var dataChannel: DataChannel? = null
    private val pendingIce = mutableListOf<IceCandidate>()
    private var incomingFileName = ""
    private var incomingFileMime = "application/octet-stream"
    private var incomingFileSize = 0
    private var incomingFileBuffer = java.io.ByteArrayOutputStream()

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()

        val fallbackIceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        val config = PeerConnection.RTCConfiguration(if (iceServers.isNotEmpty()) iceServers else fallbackIceServers).apply {
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        peer = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                onState(when (state) {
                    PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> "Connected"
                    PeerConnection.IceConnectionState.DISCONNECTED -> "Reconnecting"
                    PeerConnection.IceConnectionState.FAILED -> "Connection failed"
                    PeerConnection.IceConnectionState.CLOSED -> "Call ended"
                    else -> "Connecting…"
                })
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
            override fun onIceCandidate(candidate: IceCandidate) {
                sendSignal("ice", peerId, org.json.JSONObject()
                    .put("sdpMid", candidate.sdpMid)
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                    .put("candidate", candidate.sdp))
            }
            override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
            override fun onAddStream(stream: MediaStream) {}
            override fun onRemoveStream(stream: MediaStream) {}
            override fun onDataChannel(channel: DataChannel) { attachDataChannel(channel) }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver, mediaStreams: Array<MediaStream>) {
                (receiver.track() as? VideoTrack)?.let { remoteVideo = it; remoteRenderer?.let(it::addSink); onRemoteVideo(it) }
            }
            override fun onTrack(transceiver: RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let { remoteVideo = it; remoteRenderer?.let(it::addSink); onRemoteVideo(it) }
            }
        }) ?: error("Could not create WebRTC peer connection")

        val audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("nexa-audio", audioSource)
        peer.addTrack(audioTrack, listOf("nexa-stream"))
        audioTrack.setEnabled(!dataOnly)
        if (!dataOnly) {
            runCatching {
                @Suppress("DEPRECATION")
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = videoEnabled
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }
        attachDataChannel(peer.createDataChannel("nexa-data", DataChannel.Init()))
        if (videoEnabled) startCamera()
    }

    private fun attachDataChannel(channel: DataChannel) {
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                if (channel.state() == DataChannel.State.OPEN) onState("Peer connection ready")
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                if (buffer.binary) {
                    incomingFileBuffer.write(bytes)
                    if (incomingFileSize > 0 && incomingFileBuffer.size() >= incomingFileSize) {
                        onFileReceived(incomingFileName, incomingFileMime, incomingFileBuffer.toByteArray())
                        incomingFileBuffer = java.io.ByteArrayOutputStream()
                        incomingFileSize = 0
                    }
                } else {
                    val message = String(bytes, Charsets.UTF_8)
                    runCatching { org.json.JSONObject(message) }.getOrNull()?.let { packet ->
                        if (packet.optString("type") == "file-start") {
                            incomingFileName = packet.optString("name", "attachment")
                            incomingFileMime = packet.optString("mime", "application/octet-stream")
                            incomingFileSize = packet.optInt("size", 0).coerceIn(0, 3 * 1024 * 1024)
                            incomingFileBuffer = java.io.ByteArrayOutputStream()
                        } else onDataMessage(message)
                    } ?: onDataMessage(message)
                }
            }
        })
    }

    fun sendText(text: String): Boolean {
        val channel = dataChannel ?: return false
        if (channel.state() != DataChannel.State.OPEN) return false
        return channel.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8)), false))
    }

    fun sendFile(name: String, mime: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > 3 * 1024 * 1024) return false
        val meta = org.json.JSONObject().put("type", "file-start")
            .put("name", name.take(100)).put("mime", mime.take(100)).put("size", bytes.size)
        if (!sendText(meta.toString())) return false
        val channel = dataChannel ?: return false
        var offset = 0
        while (offset < bytes.size) {
            if (channel.state() != DataChannel.State.OPEN) return false
            val end = minOf(offset + 12 * 1024, bytes.size)
            val chunk = bytes.copyOfRange(offset, end)
            if (!channel.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(chunk), true))) return false
            offset = end
        }
        return true
    }

    private fun startCamera() {
        val enumerator: CameraEnumerator = if (Camera2Enumerator.isSupported(appContext))
            Camera2Enumerator(appContext) else Camera1Enumerator(true)
        cameraEnumerator = enumerator
        val cameraName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
        if (cameraName.isNullOrBlank()) {
            onState("Camera unavailable")
            return
        }
        currentCameraName = cameraName
        cameraCapturer = enumerator.createCapturer(cameraName, null)
        val capturer = cameraCapturer ?: return
        surfaceHelper = SurfaceTextureHelper.create("NexaCameraThread", egl.eglBaseContext)
        val source = factory.createVideoSource(false)
        capturer.initialize(surfaceHelper, appContext, source.capturerObserver)
        capturer.startCapture(640, 480, 24)
        videoTrack = factory.createVideoTrack("nexa-video", source).also {
            it.setEnabled(true)
            peer.addTrack(it, listOf("nexa-stream"))
        }
    }

    fun attachLocalRenderer(renderer: SurfaceViewRenderer) {
        localRenderer = renderer
        renderer.init(egl.eglBaseContext, null)
        renderer.setEnableHardwareScaler(true)
        renderer.setMirror(true)
        videoTrack?.addSink(renderer)
    }

    fun attachRemoteRenderer(renderer: SurfaceViewRenderer) {
        remoteRenderer = renderer
        renderer.init(egl.eglBaseContext, null)
        renderer.setEnableHardwareScaler(true)
        renderer.setMirror(false)
        remoteVideo?.addSink(renderer)
    }

    @Volatile private var remoteVideo: VideoTrack? = null

    fun createOffer() {
        peer.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                peer.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        sendSignal("offer", peerId, org.json.JSONObject().put("type", desc.type.canonicalForm()).put("sdp", desc.description).put("mode", if (dataOnly) "data" else if (videoEnabled) "video" else "voice"))
                    }
                    override fun onSetFailure(error: String) { onState("Offer failed: $error") }
                    override fun onCreateSuccess(desc: SessionDescription) {}
                    override fun onCreateFailure(error: String) {}
                }, desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { onState("Offer failed: $error") }
            override fun onSetFailure(error: String) {}
        }, MediaConstraints())
    }

    fun acceptOffer(payload: org.json.JSONObject) {
        val desc = SessionDescription(SessionDescription.Type.OFFER, payload.optString("sdp"))
        peer.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                flushPendingIce()
                peer.createAnswer(object : SdpObserver {
                    override fun onCreateSuccess(answer: SessionDescription) {
                        peer.setLocalDescription(object : SdpObserver {
                            override fun onSetSuccess() {
                                sendSignal("answer", peerId, org.json.JSONObject().put("type", answer.type.canonicalForm()).put("sdp", answer.description))
                            }
                            override fun onSetFailure(error: String) { onState("Answer failed: $error") }
                            override fun onCreateSuccess(desc: SessionDescription) {}
                            override fun onCreateFailure(error: String) {}
                        }, answer)
                    }
                    override fun onSetSuccess() {}
                    override fun onCreateFailure(error: String) { onState("Answer failed: $error") }
                    override fun onSetFailure(error: String) {}
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String) { onState("Offer rejected: $error") }
            override fun onCreateSuccess(desc: SessionDescription) {}
            override fun onCreateFailure(error: String) {}
        }, desc)
    }

    fun acceptAnswer(payload: org.json.JSONObject) {
        val desc = SessionDescription(SessionDescription.Type.ANSWER, payload.optString("sdp"))
        peer.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { flushPendingIce(); onState("Connecting…") }
            override fun onSetFailure(error: String) { onState("Answer rejected: $error") }
            override fun onCreateSuccess(desc: SessionDescription) {}
            override fun onCreateFailure(error: String) {}
        }, desc)
    }

    fun addRemoteIce(payload: org.json.JSONObject) {
        val candidate = IceCandidate(
            payload.optString("sdpMid"),
            payload.optInt("sdpMLineIndex"),
            payload.optString("candidate")
        )
        if (peer.remoteDescription == null) pendingIce.add(candidate) else peer.addIceCandidate(candidate)
    }

    private fun flushPendingIce() {
        pendingIce.toList().forEach { peer.addIceCandidate(it) }
        pendingIce.clear()
    }

    fun switchCamera() {
        val capturer = cameraCapturer as? CameraVideoCapturer ?: run { onState("Camera switching unavailable"); return }
        val enumerator = cameraEnumerator ?: return
        val current = currentCameraName
        val currentIsFront = current?.let { enumerator.isFrontFacing(it) } == true
        val next = enumerator.deviceNames.firstOrNull { name ->
            name != current && if (currentIsFront) enumerator.isBackFacing(name) else enumerator.isFrontFacing(name)
        } ?: enumerator.deviceNames.firstOrNull { it != current }
        if (next == null) { onState("Only one camera is available"); return }
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                currentCameraName = next
                onState(if (isFrontCamera) "Front camera" else "Back camera")
            }
            override fun onCameraSwitchError(errorDescription: String) {
                onState("Camera switch failed")
            }
        })
    }

    fun setMicrophoneEnabled(enabled: Boolean) { audioTrack.setEnabled(enabled) }
    fun setCameraEnabled(enabled: Boolean) { videoTrack?.setEnabled(enabled) }
    fun setSpeakerEnabled(enabled: Boolean) {
        runCatching {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = enabled
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { cameraCapturer?.stopCapture() }
        videoTrack?.let { track -> localRenderer?.let { track.removeSink(it) }; track.dispose() }
        runCatching { localRenderer?.release() }
        runCatching { remoteVideo?.let { track -> remoteRenderer?.let(track::removeSink) }; remoteRenderer?.release() }
        runCatching { surfaceHelper?.dispose() }
        runCatching { cameraCapturer?.dispose() }
        runCatching { dataChannel?.close(); dataChannel?.dispose() }
        runCatching { peer.close(); peer.dispose() }
        runCatching { audioTrack.dispose(); factory.dispose(); egl.release() }
        if (!dataOnly) runCatching {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
            @Suppress("DEPRECATION")
            audioManager.mode = AudioManager.MODE_NORMAL
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(null)
        }
        onRemoteVideo(null)
    }
}
