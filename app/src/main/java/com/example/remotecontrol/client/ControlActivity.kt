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
    private var tunnelKind = TunnelKind.LAN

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

    private fun connectTo(address: String) {
        statusText.text = "连接中（${tunnelKind.label}）→ $address"
        // 阶段 4：这里创建 WebSocketSignaling 连接信令服务器，
        // 收到 offer → ClientRtcEngine 自动回 answer → 建立 P2P
        // 当前先显示占位，信令实现见 WebSocketSignaling.kt
        Log.d(TAG, "connect to $address via ${tunnelKind.label}")
    }

    private fun setupTouchControl() {
        renderer.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    engine.sendCommand(InputCommand.Touch(event.x, event.y))
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    engine.sendCommand(
                        InputCommand.Swipe(
                            event.x, event.y, event.x, event.y, durationMs = 16
                        )
                    )
                    true
                }
                else -> false
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        engine.close()
    }
}
