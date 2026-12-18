package com.example.remotecontrol.client

import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.remotecontrol.R
import com.example.remotecontrol.core.InputCommand
import com.example.remotecontrol.transport.LanSignalingClient
import com.example.remotecontrol.transport.LanSignalingServer
import com.example.remotecontrol.transport.TunnelKind
import org.webrtc.SurfaceViewRenderer

/**
 * 主控端界面：显示远端屏幕，触摸/按键经 DataChannel 发给被控端。
 */
class ControlActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "ControlActivity"
    }

    private lateinit var renderer: SurfaceViewRenderer
    private lateinit var addressInput: EditText
    private lateinit var connectButton: Button
    private lateinit var statusText: TextView
    private lateinit var engine: ClientRtcEngine
    private var signaling: LanSignalingClient? = null
    private var tunnelKind = TunnelKind.LAN
    private var lastX = 0f
    private var lastY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_control)

        renderer = findViewById(R.id.remoteVideo)
        addressInput = findViewById(R.id.addressInput)
        connectButton = findViewById(R.id.connectButton)
        statusText = findViewById(R.id.controlStatus)
        tunnelKind = TunnelKind.valueOf(intent.getStringExtra("tunnel") ?: "LAN")

        engine = ClientRtcEngine(this)
        engine.initialize()
        engine.attachRenderer(renderer)

        connectButton.setOnClickListener {
            val addr = addressInput.text.toString().trim()
            if (addr.isEmpty()) {
                Toast.makeText(this, "请输入被控端地址", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            connectTo(addr)
        }

        setupTouchControl()
    }

    /** 连接被控端：建立 TCP 信令 → 收到 offer 自动回 answer → WebRTC 直连出画面 */
    private fun connectTo(address: String) {
        if (tunnelKind != TunnelKind.LAN) {
            statusText.text = "${tunnelKind.label} 需要 AAR 集成，当前请选局域网直连"
            return
        }
        val parts = address.split(":")
        val host = parts[0].trim()
        val port = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: LanSignalingServer.DEFAULT_PORT
        if (host.isEmpty()) {
            Toast.makeText(this, "请输入被控端 IP", Toast.LENGTH_SHORT).show()
            return
        }
        statusText.text = "连接中（局域网）→ $host:$port"
        Log.d(TAG, "connect to $host:$port")

        signaling?.close()
        val client = LanSignalingClient(host, port)
        signaling = client
        // setSignaling 注册消息处理器；被控端在连入后发 offer，引擎自动回 answer
        engine.setSignaling(client)
        client.connect(
            onConnected = { runOnUiThread { statusText.text = "信令已连接，等待画面…" } },
            onFailure = { msg -> runOnUiThread { statusText.text = "连接中断：$msg" } }
        )
    }

    /** 发送归一化坐标(0..1)，由被控端按自身屏幕尺寸换算，避免两端分辨率不同导致点偏 */
    private fun setupTouchControl() {
        renderer.setOnTouchListener { _, event ->
            val nx = (event.x / renderer.width.coerceAtLeast(1)).coerceIn(0f, 1f)
            val ny = (event.y / renderer.height.coerceAtLeast(1)).coerceIn(0f, 1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = nx; lastY = ny
                    engine.sendCommand(InputCommand.Touch(nx, ny))
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    engine.sendCommand(InputCommand.Swipe(lastX, lastY, nx, ny, durationMs = 60))
                    lastX = nx; lastY = ny
                    true
                }
                else -> false
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        signaling?.close()
        engine.close()
    }
}
