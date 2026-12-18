package com.example.remotecontrol.transport

import android.util.Log
import com.example.remotecontrol.host.HostRtcEngine
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 被控端内置的局域网信令服务器（端口 8765）。
 *
 * 两端都是同一个 APK，因此不必兼容标准 WebSocket：直接用「一行一个 JSON」的 TCP 明文协议，
 * 省掉 HTTP 握手、掩码与帧解析，零额外依赖且更稳定。
 * 传输内容只有 SDP / ICE candidate，画面和控制指令走 WebRTC，不经这里。
 */
class LanSignalingServer(
    private val port: Int = DEFAULT_PORT,
    private val onClientConnected: () -> Unit
) : HostRtcEngine.Signaling {

    companion object {
        const val DEFAULT_PORT = 8765
        private const val TAG = "LanSignalingServer"
    }

    private var serverSocket: ServerSocket? = null
    private var client: Socket? = null
    private var writer: BufferedWriter? = null
    private val running = AtomicBoolean(false)
    private var handler: ((JSONObject) -> Unit)? = null

    override fun send(message: JSONObject) {
        val w = writer ?: run {
            Log.w(TAG, "no client connected, drop: $message")
            return
        }
        try {
            synchronized(this) {
                w.write(message.toString())
                w.newLine()
                w.flush()
            }
        } catch (e: Exception) {
            Log.e(TAG, "send failed: ${e.message}")
        }
    }

    override fun onRemoteMessage(handler: (JSONObject) -> Unit) {
        this.handler = handler
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        Thread({
            try {
                serverSocket = ServerSocket(port)
                Log.d(TAG, "signaling listening on port $port")
                while (running.get()) {
                    val socket = serverSocket!!.accept()
                    Log.d(TAG, "controller connected: ${socket.inetAddress?.hostAddress}")
                    // 只支持一个主控端：先断开旧连接
                    try { client?.close() } catch (_: Exception) {}
                    client = socket
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))

                    onClientConnected()

                    try {
                        while (running.get()) {
                            val line = reader.readLine() ?: break
                            try {
                                handler?.invoke(JSONObject(line))
                            } catch (e: Exception) {
                                Log.e(TAG, "bad signaling json: $line")
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "read loop ended: ${e.message}")
                    } finally {
                        writer = null
                        try { socket.close() } catch (_: Exception) {}
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "server error: ${e.message}")
            } finally {
                try { serverSocket?.close() } catch (_: Exception) {}
                serverSocket = null
            }
        }, "LanSignalingServer").start()
    }

    fun stop() {
        running.set(false)
        try { client?.close() } catch (_: Exception) {}
        try { serverSocket?.close() } catch (_: Exception) {}
        client = null
        writer = null
        serverSocket = null
    }
}
