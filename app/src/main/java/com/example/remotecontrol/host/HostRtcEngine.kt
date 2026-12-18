package com.example.remotecontrol.host

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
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
    private var videoSource: VideoSource? = null
    private var capturer: ScreenCapturerAndroid? = null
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

    /**
     * 用 WebRTC 官方的 ScreenCapturerAndroid 把 MediaProjection 的真实画面喂给视频轨。
     * 它内部自己创建 VirtualDisplay，因此 CaptureService 不需要再创建一块离屏 Surface。
     * 授权 data 来自 MainActivity 的 createScreenCaptureIntent 回调；Android 14+ 只允许消费一次。
     */
    fun startScreenCapture(permissionData: Intent, width: Int = 720, height: Int = 1280, fps: Int = 20) {
        val f = factory ?: throw IllegalStateException("initialize() first")
        val cap = ScreenCapturerAndroid(permissionData, object : MediaProjection.Callback() {
            override fun onStop() { Log.d(TAG, "MediaProjection stopped by system") }
        })
        val source = f.createVideoSource(cap.isScreencast)
        val helper = SurfaceTextureHelper.create("ScreenCaptureThread", null)
        cap.initialize(helper, context, source.capturerObserver)
        cap.startCapture(width, height, fps)
        capturer = cap
        videoSource = source
        surfaceTextureHelper = helper
        videoTrack = f.createVideoTrack(VIDEO_TRACK_ID, source)
        Log.d(TAG, "screen capture started ${width}x${height}@${fps}")
    }

    /** 被控端连上信令后，主动创建 offer（和魅影一致：host 是 offer 发起方） */
    fun createOffer() {
        val pc = ensurePeerConnection()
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
        val track = videoTrack ?: run {
            Log.w(TAG, "screen track not ready: call startScreenCapture() first")
            return
        }
        pc.addTrack(track, listOf("screen_stream"))
        Log.d(TAG, "screen track added")
    }

    fun close() {
        dataChannel?.close()
        peerConnection?.close()
        try { capturer?.stopCapture() } catch (_: Exception) {}
        try { capturer?.dispose() } catch (_: Exception) {}
        videoSource?.dispose()
        surfaceTextureHelper?.dispose()
        factory?.dispose()
        dataChannel = null
        peerConnection = null
        factory = null
        capturer = null
        videoSource = null
        videoTrack = null
        surfaceTextureHelper = null
    }
}
