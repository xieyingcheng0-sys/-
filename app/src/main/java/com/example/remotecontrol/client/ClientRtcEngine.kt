package com.example.remotecontrol.client

import android.content.Context
import android.util.Log
import com.example.remotecontrol.core.InputCommand
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * 主控端 WebRTC 引擎：
 * - 接收被控端推来的视频流，渲染到 SurfaceViewRenderer
 * - 建立 DataChannel 发送触摸/按键指令
 *
 * 和魅影一致：主控端是 answer 方，收到 offer 后回 answer。
 */
class ClientRtcEngine(private val context: Context) {

    companion object {
        private const val TAG = "ClientRtcEngine"
        private val RTC_CONFIG = PeerConnection.RTCConfiguration(
            listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        )
    }

    interface Signaling {
        fun send(message: org.json.JSONObject)
        fun onRemoteMessage(handler: (org.json.JSONObject) -> Unit)
    }

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var signaling: Signaling? = null
    private var eglBase: EglBase? = null
    private var remoteVideoTrack: VideoTrack? = null

    val isConnected: Boolean
        get() = peerConnection?.connectionState() == PeerConnection.PeerConnectionState.CONNECTED

    fun initialize() {
        eglBase = EglBase.create()
        val options = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(options)

        val encoderFactory = DefaultVideoEncoderFactory(eglBase?.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase?.eglBaseContext)
        factory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .setAudioDeviceModule(JavaAudioDeviceModule.builder(context).createAudioDeviceModule())
            .createPeerConnectionFactory()
        Log.d(TAG, "initialized")
    }

    fun setSignaling(signaling: Signaling) {
        this.signaling = signaling
        signaling.onRemoteMessage { handleSignalingMessage(it) }
    }

    fun getEglContext(): EglBase.Context? = eglBase?.eglBaseContext

    private fun handleSignalingMessage(msg: org.json.JSONObject) {
        when (msg.optString("type")) {
            "offer" -> handleOffer(msg.getString("sdp"))
            "candidate" -> {
                val candidate = IceCandidate(
                    msg.optString("sdpMid"), msg.optInt("sdpMLineIndex"), msg.getString("candidate")
                )
                peerConnection?.addIceCandidate(candidate)
            }
        }
    }

    private fun handleOffer(sdpString: String) {
        val pc = ensurePeerConnection()
        val sdp = SessionDescription(SessionDescription.Type.OFFER, sdpString)
        pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                createAndSendAnswer(pc)
            }
            override fun onSetFailure(reason: String?) { Log.e(TAG, "setRemote offer failed: $reason") }
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onCreateFailure(reason: String?) {}
        }, sdp)
    }

    private fun createAndSendAnswer(pc: PeerConnection) {
        pc.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                sdp ?: return
                pc.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        signaling?.send(org.json.JSONObject().apply {
                            put("type", "answer")
                            put("sdp", sdp.description)
                        })
                        Log.d(TAG, "answer sent")
                    }
                    override fun onSetFailure(reason: String?) { Log.e(TAG, "setLocal answer failed: $reason") }
                    override fun onCreateSuccess(sdp: SessionDescription?) {}
                    override fun onCreateFailure(reason: String?) {}
                }, sdp)
            }
            override fun onCreateFailure(reason: String?) { Log.e(TAG, "createAnswer failed: $reason") }
            override fun onSetSuccess() {}
            override fun onSetFailure(reason: String?) {}
        }, MediaConstraints())
    }

    private fun ensurePeerConnection(): PeerConnection {
        peerConnection?.let { return it }
        val pc = factory!!.createPeerConnection(RTC_CONFIG, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.d(TAG, "ICE: $state")
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate ?: return
                signaling?.send(org.json.JSONObject().apply {
                    put("type", "candidate")
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                })
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {
                stream?.videoTracks?.firstOrNull()?.let { track ->
                    remoteVideoTrack = track
                    videoSink?.let { track.addSink(it) }
                }
            }
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dc: DataChannel?) {
                dataChannel = dc
                dc?.registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) {}
                    override fun onStateChange() {}
                    override fun onMessage(buffer: DataChannel.Buffer) {}
                })
                Log.d(TAG, "DataChannel received")
            }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                receiver?.track()?.let { track ->
                    if (track.kind() == "video" && track is VideoTrack) {
                        remoteVideoTrack = track
                        videoSink?.let { track.addSink(it) }
                    }
                }
            }
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState?) {
                Log.d(TAG, "PC: $state")
            }
        }) ?: throw IllegalStateException("createPeerConnection failed")
        peerConnection = pc
        return pc
    }

    private var videoSink: VideoSink? = null

    /** 把远端视频轨绑定到渲染视图 */
    fun attachRenderer(renderer: SurfaceViewRenderer) {
        renderer.init(getEglContext(), null)
        videoSink = VideoSink { frame -> renderer.onFrame(frame) }
        remoteVideoTrack?.addSink(videoSink)
    }

    /** 发送控制指令到被控端 */
    fun sendCommand(command: InputCommand) {
        val dc = dataChannel ?: run { Log.w(TAG, "DataChannel not ready"); return }
        val bytes = command.toJson().toByteArray()
        dc.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(bytes), false))
    }

    fun close() {
        dataChannel?.close()
        peerConnection?.close()
        remoteVideoTrack?.removeSink(videoSink)
        factory?.dispose()
        eglBase?.release()
        dataChannel = null
        peerConnection = null
        factory = null
        eglBase = null
    }
}
