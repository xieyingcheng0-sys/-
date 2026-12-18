package com.example.remotecontrol.transport

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * WebSocket 信令：在 LAN/Tailcat/Tailscale 建立的通道上交换 SDP 和 ICE candidate。
 *
 * 信令服务器地址由网络层给出：
 * - LAN: ws://<被控端IP>:<port>/signal  （被控端内置一个轻量 HTTP/WS 服务）
 * - Tailcat/Tailscale: 通过隧道转发后同样是 ws://127.0.0.1:<映射端口>/signal
 *
 * 因此上层 RtcEngine 完全不关心底层是哪种隧道 —— 这是可切换的关键。
 */
class WebSocketSignaling(private val url: String) : com.example.remotecontrol.host.HostRtcEngine.Signaling,
    com.example.remotecontrol.client.ClientRtcEngine.Signaling {

    companion object {
        private const val TAG = "Signaling"
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var webSocket: WebSocket? = null
    private var handler: ((JSONObject) -> Unit)? = null

    override fun send(message: JSONObject) {
        webSocket?.send(message.toString()) ?: Log.w(TAG, "WS not connected, drop: $message")
    }

    override fun onRemoteMessage(handler: (JSONObject) -> Unit) {
        this.handler = handler
    }

    fun connect(onOpen: () -> Unit, onFailure: (String) -> Unit) {
        val request = Request.Builder().url(url).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "WS connected: $url")
                onOpen()
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    handler?.invoke(JSONObject(text))
                } catch (e: Exception) {
                    Log.e(TAG, "bad signaling json: $text", e)
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WS failure: ${t.message}")
                onFailure(t.message ?: "unknown")
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WS closed: $reason")
            }
        })
    }

    fun close() {
        webSocket?.close(1000, "bye")
        webSocket = null
    }
}
