package com.example.remotecontrol.transport

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tailscale 登录隧道。
 *
 * 集成方式（阶段 5）：
 * 1. 从 tailscale-android 源码用 gomobile bind 编译出 libtailscale.aar，放入 app/libs/
 * 2. 取消 app/build.gradle.kts 中 implementation(files("libs/libtailscale.aar")) 注释
 * 3. 通过 IPNService / App 内登录拿到 tailnet 身份，Android 侧 VpnService 建 TUN
 * 4. 本机获得 100.x.y.z 地址，暴露端口即 100.x:port
 *
 * 难点参考 DSHgo 开源项目（github.com/just-a-FA-for-name/DSHgo），
 * 它已实现 App 内登录 + 内置隧道，可直接借鉴其 IPNService 封装。
 *
 * 当前版本：保留接口骨架，未集成 AAR 时返回明确的降级错误。
 */
class TailscaleTunnel(private val context: Context) : Tunnel {

    override val kind = TunnelKind.TAILSCALE
    override val isConnected get() = _state.value is TunnelState.Connected

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
    override val state: Flow<TunnelState> = _state.asStateFlow()

    private var _localAddress: String? = null
    override val localAddress: String? get() = _localAddress

    private val aarAvailable = try {
        Class.forName("com.tailscale.ipn.IPNService")
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    override suspend fun connect(config: TunnelConfig): Result<Unit> {
        if (!aarAvailable) {
            val msg = "Tailscale AAR 未集成：请在 app/libs/ 放入 libtailscale.aar 并启用依赖"
            _state.value = TunnelState.Failed(msg)
            return Result.failure(IllegalStateException(msg))
        }
        _state.value = TunnelState.Connecting("启动 Tailscale 隧道")
        // TODO(阶段5): 启动 IPNService，请求 VpnService 授权，等待状态变为 Running
        // val ip = waitForTailnetIp()
        // _localAddress = ip
        // _state.value = TunnelState.Connected(ip)
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        // TODO(阶段5): IPNService.stop()
        _localAddress = null
        _state.value = TunnelState.Disconnected
    }

    override suspend fun exposePort(localPort: Int): Result<ExposedEndpoint> = runCatching {
        val ip = _localAddress ?: throw IllegalStateException("Tailnet 未连接")
        ExposedEndpoint(TunnelKind.TAILSCALE, ip, localPort, "tailscale://$ip:$localPort")
    }

    override suspend fun resolve(peer: ExposedEndpoint): Result<PeerEndpoint> = runCatching {
        val raw = peer.raw.removePrefix("tailscale://")
        val parts = raw.split(":")
        if (parts.size != 2) throw IllegalArgumentException("地址格式错误: $raw")
        PeerEndpoint(parts[0], parts[1].toInt())
    }
}
