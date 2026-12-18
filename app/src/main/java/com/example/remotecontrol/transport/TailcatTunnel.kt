package com.example.remotecontrol.transport

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tailcat 隧道（零账号、零登录、纯用户态）。
 *
 * Tailcat 是 Tailscale 2026 年开源的 netcat 风格工具，走 WireGuard + magicsock
 * 数据平面，但不建 TUN、不需要 root，用一串 tc... 地址令牌建连。
 *
 * 集成方式（阶段 5）：
 * 1. 用 gomobile bind 把 github.com/tailscale/tailcat 的核心包编译成 AAR
 * 2. 被控端调用 tailcat.Listen 生成 tc 地址，分享给主控端
 * 3. 主控端调用 tailcat.Dial(tc地址)，双方建立本地 TCP 转发端口
 * 4. WebRTC 信令走这条隧道，媒体流也走隧道转发的 UDP/TCP
 *
 * 注意：Tailcat 是 Go 用户态实现，Android 上 gomobile 产出的 AAR 提供 Java 绑定。
 * 当前版本：保留接口骨架，未集成 AAR 时返回明确的降级错误。
 */
class TailcatTunnel(private val context: Context) : Tunnel {

    override val kind = TunnelKind.TAILCAT
    override val isConnected get() = _state.value is TunnelState.Connected

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
    override val state: Flow<TunnelState> = _state.asStateFlow()

    private var _localAddress: String? = null
    override val localAddress: String? get() = _localAddress

    private val aarAvailable = try {
        Class.forName("com.tailscale.tailcat.Tailcat")
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    override suspend fun connect(config: TunnelConfig): Result<Unit> {
        if (!aarAvailable) {
            val msg = "Tailcat AAR 未集成：请用 gomobile bind 编译 tailcat 并放入 app/libs/"
            _state.value = TunnelState.Failed(msg)
            return Result.failure(IllegalStateException(msg))
        }
        _state.value = TunnelState.Connecting("建立 Tailcat 隧道")
        // TODO(阶段5):
        // when (config.role) {
        //   Role.HOST -> { val addr = tailcat.listen(); _localAddress = addr }
        //   Role.CONTROLLER -> { tailcat.dial(config.peerAddress!!) }
        // }
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        // TODO(阶段5): tailcat.close()
        _localAddress = null
        _state.value = TunnelState.Disconnected
    }

    override suspend fun exposePort(localPort: Int): Result<ExposedEndpoint> = runCatching {
        val token = _localAddress ?: throw IllegalStateException("Tailcat 隧道未建立")
        ExposedEndpoint(TunnelKind.TAILCAT, token, localPort, "tailcat://$token:$localPort")
    }

    override suspend fun resolve(peer: ExposedEndpoint): Result<PeerEndpoint> = runCatching {
        // Tailcat 地址本身就是完整令牌，需要 Tailcat 库内部解析出本地代理端口
        val token = peer.raw.removePrefix("tailcat://").substringBeforeLast(":")
        // TODO(阶段5): val proxyPort = tailcat.dial(token) 返回本地监听端口
        PeerEndpoint("127.0.0.1", peer.port)
    }
}
