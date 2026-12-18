package com.example.remotecontrol.transport

import android.util.Log
import com.example.remotecontrol.client.ClientRtcEngine
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 主控端局域网信令客户端：连接被控端的 [LanSignalingServer]，按行交换 JSON。
 * 回调均在后台线程执行，UI 更新需自行切回主线程。
 */
class LanSignalingClient(
    private val host: String,
    private val port: Int = LanSignalingServer.DEFAULT_PORT
) : ClientRtcEngine.Signaling {

    companion object {
        private const val TAG = "LanSignalingClient"
        private const val CONNECT_TIMEOUT_MS = 5000
    }

    private var socket: Socket? = null
    private var writer: BufferedWriter? = null
    private val running = AtomicBoolean(false)
    private var handler: ((JSONObject) -> Unit)? = null

    override fun send(message: JSONObject) {
        val w = writer ?: run {
            Log.w(TAG, "signaling not connected, drop: $message")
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

    fun connect(onConnected: () -> Unit, onFailure: (String) -> Unit) {
        if (!running.compareAndSet(false, true)) return
        Thread({
            try {
                val s = Socket()
                s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                socket = s
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
                Log.d(TAG, "connected to $host:$port")
                onConnected()
                while (running.get()) {
                    val line = reader.readLine() ?: break
                    try {
                        handler?.invoke(JSONObject(line))
                    } catch (e: Exception) {
                        Log.e(TAG, "bad signaling json: $line")
                    }
                }
                onFailure("连接已断开")
            } catch (e: Exception) {
                Log.e(TAG, "connect failed: ${e.message}")
                onFailure(e.message ?: "连接失败")
            } finally {
                closeSocket()
            }
        }, "LanSignalingClient").start()
    }

    private fun closeSocket() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        writer = null
    }

    fun close() {
        running.set(false)
        closeSocket()
    }
}
