package com.example.remotecontrol.host

import android.content.Context
import android.util.Log
import com.example.remotecontrol.core.InputCommand
import com.example.remotecontrol.core.InputDispatcher
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * 被控端 WebRTC 引擎：
 * - 创建 PeerConnection，添加视频轨（屏幕捕获）
 * - 创建 DataChannel 接收主控端的控制指令
 * - 信令通过外部注入的 signaling 回调交换（LAN/Tailcat/Tailscale 共用）
 *
 * 设计上把 Signaling 抽象成接口，与魅影的 RtcEngine 思路一致但代码自己实现。
 */
class HostRtcEngine(private val context: Context) {

    companion object {
        private const val TAG = "HostRtcEngine"
        private const val VIDEO_TRACK_ID = "screen_video"
        private const val DATA_CHANNEL_LABEL = "control"
        private val RTC_CONFIG = PeerConnection.RTCConfiguration(
            listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        )
    }

    interface Signaling {
        fun send(message: JSONObject)
        fun onRemoteMessage(handler: (JSONObject) -> Unit)
    }

    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: ScreenCapturer? = null
    private var signaling: Signaling? = null

    val isConnected: Boolean
        get() = peerConnection?.connectionState() == PeerConnection.PeerConnectionState.CONNECTED

    fun initialize() {
        val options = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(options)

        val encoderFactory = DefaultVideoEncoderFactory(
            /* eglBaseContext = */ null,
            /* enableIntelVp8Encoder = */ true,
            /* enableH264HighProfile = */ true
        )
        val decoderFactory = DefaultVideoDecoderFactory(null)
        factory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .setAudioDeviceModule(JavaAudioDeviceModule.builder(context).createAudioDeviceModule())
            .createPeerConnectionFactory()
        Log.d(TAG, "PeerConnectionFactory initialized")
    }

    /** 设置信令通道。三个网络层实现同一个 Signaling 接口 */
    fun setSignaling(signaling: Signaling) {
        this.signaling = signaling
        signaling.onRemoteMessage { msg -> handleSignalingMessage(msg) }
    }

    /** 被控端连上信令后，主动创建 offer（和魅影一致：host 是 offer 发起方） */
    fun createOffer() {
        val pc = ensurePeerConnection()
        // 添加视频轨（屏幕捕获）——阶段 3 接入 MediaProjection 的 Surface
        addScreenTrack(pc)
        // 创建控制数据通道
        dataChannel = pc.createDataChannel(DATA_CHANNEL_LABEL, DataChannel.Init())
        dataChannel?.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() { Log.d(TAG, "DataChannel state: ${dataChannel?.state()}") }
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                val json = bytes.decodeToString()
                val cmd = InputCommand.fromJson(json)
                if (cmd != null) InputDispatcher.dispatch(cmd)
                else Log.w(TAG, "unknown control message: $json")
            }
        })

        pc.createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                sdp ?: return
                pc.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        signaling?.send(JSONObject().apply {
                            put("type", "offer")
                            put("sdp", sdp.description)
                        })
                        Log.d(TAG, "offer sent")
                    }
                    override fun onSetFailure(reason: String?) { Log.e(TAG, "setLocalDescription failed: $reason") }
                    override fun onCreateSuccess(sdp: SessionDescription?) {}
                    override fun onCreateFailure(reason: String?) {}
                }, sdp)
            }
            override fun onCreateFailure(reason: String?) { Log.e(TAG, "createOffer failed: $reason") }
            override fun onSetSuccess() {}
            override fun onSetFailure(reason: String?) {}
        }, MediaConstraints())
    }

    private fun handleSignalingMessage(msg: JSONObject) {
        val pc = peerConnection ?: return
        when (msg.optString("type")) {
            "answer" -> {
                val sdp = SessionDescription(SessionDescription.Type.ANSWER, msg.getString("sdp"))
                pc.setRemoteDescription(object : SdpObserver {
                    override fun onSetSuccess() { Log.d(TAG, "answer set") }
                    override fun onSetFailure(reason: String?) { Log.e(TAG, "setRemoteDescription failed: $reason") }
                    override fun onCreateSuccess(sdp: SessionDescription?) {}
                    override fun onCreateFailure(reason: String?) {}
                }, sdp)
            }
            "candidate" -> {
                val candidate = IceCandidate(
                    msg.optString("sdpMid"),
                    msg.optInt("sdpMLineIndex"),
                    msg.getString("candidate")
                )
                pc.addIceCandidate(candidate)
            }
        }
    }

    private fun ensurePeerConnection(): PeerConnection {
        peerConnection?.let { return it }
        val pc = factory!!.createPeerConnection(RTC_CONFIG, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.d(TAG, "ICE state: $state")
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate ?: return
                signaling?.send(JSONObject().apply {
                    put("type", "candidate")
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                })
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dc: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
            override fun onConnectionChange(state: PeerConnection.PeerConnectionState?) {
                Log.d(TAG, "PC state: $state")
            }
        }) ?: throw IllegalStateException("createPeerConnection failed")
        peerConnection = pc
        return pc
    }

    private fun addScreenTrack(pc: PeerConnection) {
        // 阶段 3 接入 CaptureService 的 MediaProjection：
        // 用 SurfaceTextureHelper + 自定义 VideoCapturer 把屏幕帧喂给 videoSource
        // 当前先创建轨道骨架，保证 SDP 协商流程可跑通
        val source = factory!!.createVideoSource(false)
        videoTrack = factory!!.createVideoTrack(VIDEO_TRACK_ID, source)
        pc.addTrack(videoTrack, listOf("screen_stream"))
        Log.d(TAG, "screen track added (placeholder, capturer TODO)")
    }

    fun close() {
        dataChannel?.close()
        peerConnection?.close()
        capturer?.stopCapture()
        surfaceTextureHelper?.dispose()
        factory?.dispose()
        dataChannel = null
        peerConnection = null
        factory = null
    }
}

// 占位：阶段 3 实现真正的屏幕捕获器（把 MediaProjection 帧喂给 WebRTC）
class ScreenCapturer {
    fun startCapture() {}
    fun stopCapture() {}
}
