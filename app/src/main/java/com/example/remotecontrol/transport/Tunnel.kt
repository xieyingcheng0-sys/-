package com.example.remotecontrol.transport

import kotlinx.coroutines.flow.Flow

/**
 * 网络层抽象：把"连接怎么建立"和"业务怎么用连接"解耦。
 * 局域网直连 / Tailcat / Tailscale 都实现这个接口，上层 WebRTC/控制逻辑不关心底层是谁。
 */
interface Tunnel {

    /** 隧道类型标识，用于 UI 显示和日志 */
    val kind: TunnelKind

    /** 当前是否已连接（隧道已建立，两端可互相访问） */
    val isConnected: Boolean

    /** 本端在隧道内的地址（LAN IP / 100.x IP / tc 地址），供 WebRTC 生成 candidate */
    val localAddress: String?

    /** 连接状态流 */
    val state: Flow<TunnelState>

    /** 建立隧道。hostname 是对方在隧道内的地址；role 区分谁是 listen 方 */
    suspend fun connect(config: TunnelConfig): Result<Unit>

    /** 关闭隧道 */
    suspend fun disconnect()

    /**
     * 把本机的监听端口暴露到隧道上，返回对方可访问的地址:端口。
     * - LAN: 直接返回 本机IP:port
     * - Tailscale: 返回 100.x:port
     * - Tailcat: 返回 tc地址（对应 mapping 的端口）
     */
    suspend fun exposePort(localPort: Int): Result<ExposedEndpoint>

    /** 解析对方给出的 endpoint，返回可直接 TCP/WebSocket 连接的地址 */
    suspend fun resolve(peer: ExposedEndpoint): Result<PeerEndpoint>
}

enum class TunnelKind(val label: String) {
    LAN("局域网直连"),
    TAILCAT("Tailcat"),
    TAILSCALE("Tailscale 登录")
}

data class TunnelConfig(
    val role: Role,                 // HOST = 被控（listen方）, CONTROLLER = 主控（connect方）
    val peerAddress: String? = null, // 主控端要连的地址；LAN 下是对方 IP，Tailcat 下是 tc 令牌
    val pin: String? = null          // 配对码，用于简单鉴权
)

enum class Role { HOST, CONTROLLER }

data class ExposedEndpoint(
    val kind: TunnelKind,
    val address: String,   // IP 或 tc 令牌
    val port: Int,
    val raw: String        // 完整可分享字符串（如 tc... 或 192.168.1.5:8888）
)

data class PeerEndpoint(
    val host: String,
    val port: Int
)

sealed class TunnelState {
    data object Idle : TunnelState()
    data class Connecting(val stage: String) : TunnelState()
    data class Connected(val address: String) : TunnelState()
    data class Failed(val reason: String) : TunnelState()
    data object Disconnected : TunnelState()
}
