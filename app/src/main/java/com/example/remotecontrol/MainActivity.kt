package com.example.remotecontrol

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.remotecontrol.client.ControlActivity
import com.example.remotecontrol.host.CaptureService
import com.example.remotecontrol.transport.LanSignalingServer
import com.example.remotecontrol.transport.TunnelKind

/**
 * 主界面：选择角色（被控/主控）+ 选择隧道（LAN/Tailcat/Tailscale）。
 * 两端装同一个 APK，靠这里的角色切换区分。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var roleGroup: RadioGroup
    private lateinit var tunnelGroup: RadioGroup
    private lateinit var statusText: TextView
    private lateinit var actionButton: Button

    private var pendingRole = "host"

    companion object {
        private const val REQ_SCREEN_CAPTURE = 1001
        private const val REQ_PERMISSIONS = 1002
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        roleGroup = findViewById(R.id.roleGroup)
        tunnelGroup = findViewById(R.id.tunnelGroup)
        statusText = findViewById(R.id.statusText)
        actionButton = findViewById(R.id.actionButton)

        actionButton.setOnClickListener { onAction() }
        requestPermissionsIfNeeded()
    }

    private fun requestPermissionsIfNeeded() {
        val perms = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= 33) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (perms.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, perms.toTypedArray(), REQ_PERMISSIONS)
        }
    }

    private fun selectedTunnel(): TunnelKind = when (tunnelGroup.checkedRadioButtonId) {
        R.id.radioLan -> TunnelKind.LAN
        R.id.radioTailcat -> TunnelKind.TAILCAT
        R.id.radioTailscale -> TunnelKind.TAILSCALE
        else -> TunnelKind.LAN
    }

    private fun onAction() {
        pendingRole = if (roleGroup.checkedRadioButtonId == R.id.radioController) "controller" else "host"
        val tunnel = selectedTunnel()

        when (pendingRole) {
            "host" -> startHost(tunnel)
            "controller" -> startController(tunnel)
        }
    }

    /** 被控端：申请 MediaProjection → 启动前台服务 → 提示开启无障碍 */
    private fun startHost(tunnel: TunnelKind) {
        if (tunnel != TunnelKind.LAN) {
            statusText.text = "提示：${tunnel.label} 隧道需要 AAR 集成（阶段5），当前先用局域网"
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_SCREEN_CAPTURE)
    }

    /** 主控端：打开控制界面，输入对方地址连接 */
    private fun startController(tunnel: TunnelKind) {
        val intent = Intent(this, ControlActivity::class.java).apply {
            putExtra("tunnel", tunnel.name)
        }
        startActivity(intent)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SCREEN_CAPTURE && resultCode == Activity.RESULT_OK && data != null) {
            CaptureService.start(this, resultCode, data)
            val addr = "${CaptureService.localIpAddress(this)}:${LanSignalingServer.DEFAULT_PORT}"
            statusText.text = "屏幕共享已启动。\n本机地址：$addr\n在主控端输入这个地址即可连接；\n若要远程点击/滑动，请到系统设置开启本应用的无障碍服务。"
            Toast.makeText(this, "请在设置中启用无障碍服务", Toast.LENGTH_LONG).show()
            // 引导用户去无障碍设置页
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {}
        }
    }
}
