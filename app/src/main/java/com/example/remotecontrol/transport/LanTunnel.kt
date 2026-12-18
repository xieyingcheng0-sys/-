package com.example.remotecontrol.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 局域网直连隧道：不需要任何额外依赖，用本机 WiFi IP 作为地址。
 * 对方在同一 WiFi 下，直接用  IP:port 访问。
 */
class LanTunnel(private val context: Context) : Tunnel {

    override val kind = TunnelKind.LAN
    override val isConnected get() = _state.value is TunnelState.Connected

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Idle)
    override val state: Flow<TunnelState> = _state.asStateFlow()

    private var _localAddress: String? = null
    override val localAddress: String? get() = _localAddress

    override suspend fun connect(config: TunnelConfig): Result<Unit> = runCatching {
        _state.value = TunnelState.Connecting("获取局域网 IP")
        val ip = getLocalIpAddress()
            ?: throw IllegalStateException("未连接到 WiFi 或局域网，无法获取 IP")
        _localAddress = ip
        _state.value = TunnelState.Connected(ip)
    }.onFailure { e ->
        _state.value = TunnelState.Failed(e.message ?: "局域网连接失败")
    }

    override suspend fun disconnect() {
        _localAddress = null
        _state.value = TunnelState.Disconnected
    }

    override suspend fun exposePort(localPort: Int): Result<ExposedEndpoint> = runCatching {
        val ip = _localAddress ?: getLocalIpAddress()
            ?: throw IllegalStateException("无局域网 IP")
        ExposedEndpoint(
            kind = TunnelKind.LAN,
            address = ip,
            port = localPort,
            raw = "lan://$ip:$localPort"
        )
    }

    override suspend fun resolve(peer: ExposedEndpoint): Result<PeerEndpoint> = runCatching {
        val raw = peer.raw.removePrefix("lan://")
        val parts = raw.split(":")
        if (parts.size != 2) throw IllegalArgumentException("地址格式错误: $raw")
        PeerEndpoint(parts[0], parts[1].toInt())
    }

    /** 获取本机在 WiFi/以太网上的 IPv4 地址（过滤 127.0.0.1 和 169.254.x） */
    private fun getLocalIpAddress(): String? {
        // 优先从 WifiManager 拿（更准）
        try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val ipInt = wifi?.connectionInfo?.ipAddress ?: 0
            if (ipInt != 0) {
                val ip = String.format(
                    "%d.%d.%d.%d",
                    ipInt and 0xff, (ipInt shr 8) and 0xff,
                    (ipInt shr 16) and 0xff, (ipInt shr 24) and 0xff
                )
                if (!ip.startsWith("127.") && !ip.startsWith("169.254.")) return ip
            }
        } catch (_: Exception) {}

        // 回退：遍历网卡
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress }
                .firstOrNull { !it.startsWith("127.") && !it.startsWith("169.254.") }
        } catch (_: Exception) { null }
    }
}
