package com.example.remotecontrol

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.remotecontrol.client.ControlActivity
import com.example.remotecontrol.host.CaptureService
import com.example.remotecontrol.host.ShellInputInjector
import com.example.remotecontrol.transport.LanSignalingServer
import com.example.remotecontrol.transport.TunnelKind

/**
 * 主界面：选择角色（被控/主控）+ 选择隧道（LAN/Tailcat/Tailscale）。
 * 两端装同一个 APK，靠这里的角色切换区分。
 *
 * 控制注入走「无线调试 -> Shizuku -> shell」，与 DD-Remote 一致，
 * 不需要在设置里开启无障碍服务，也不受 Android 13+ 受限设置影响。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var roleGroup: RadioGroup
    private lateinit var tunnelGroup: RadioGroup
    private lateinit var statusText: TextView
    private lateinit var actionButton: Button
    private lateinit var permButton: Button

    companion object {
        private const val REQ_SCREEN_CAPTURE = 1001
        private const val REQ_PERMISSIONS = 1002
        private const val REQ_SHIZUKU = 1003
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        roleGroup = findViewById(R.id.roleGroup)
        tunnelGroup = findViewById(R.id.tunnelGroup)
        statusText = findViewById(R.id.statusText)
        actionButton = findViewById(R.id.actionButton)
        permButton = findViewById(R.id.permButton)

        actionButton.setOnClickListener { onAction() }
        permButton.setOnClickListener { onPermissionAction() }

        ShellInputInjector.onStateChanged = { runOnUiThread { updatePermissionUi() } }
        ShellInputInjector.init(this)
        requestPermissionsIfNeeded()
        updatePermissionUi()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
    }

    private fun requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERMISSIONS
            )
        }
    }

    /** 权限按钮：检测 -> 授权 -> 引导开启无线调试 */
    private fun onPermissionAction() {
        when {
            ShellInputInjector.isShellConnected() ->
                Toast.makeText(this, "无线调试已连接，可以远程点击/滑动", Toast.LENGTH_SHORT).show()
            !ShellInputInjector.isShizukuRunning() -> showWirelessDebugGuide()
            !ShellInputInjector.isReady() -> {
                ShellInputInjector.requestPermission(REQ_SHIZUKU)
                Toast.makeText(this, "请在弹窗中允许本应用使用 Shizuku", Toast.LENGTH_LONG).show()
            }
            else -> {
                ShellInputInjector.requestPermission(REQ_SHIZUKU)
                Toast.makeText(this, "正在连接 shell 服务…", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showWirelessDebugGuide() {
        AlertDialog.Builder(this)
            .setTitle("开启无线调试（只需一次）")
            .setMessage(
                "本应用不用无障碍，和 DD 一样通过「无线调试」获得系统权限：\n\n" +
                    "1. 安装 Shizuku（应用商店或 GitHub 搜 Shizuku）\n" +
                    "2. 设置 → 关于手机 → 连点「版本号」7 次，打开开发者选项\n" +
                    "3. 开发者选项 → 打开「无线调试」\n" +
                    "4. 打开 Shizuku → 选「通过无线调试启动」→ 按提示输入配对码\n" +
                    "5. 回到本应用，点「检查/授权无线调试」\n\n" +
                    "配对完成后本应用会自动获得 shell 权限，" +
                    "无需进设置开启无障碍，也不会被 Play 保护机制拦截。"
            )
            .setPositiveButton("去开发者选项") { _, _ ->
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                catch (_: Exception) { Toast.makeText(this, "请手动打开设置里的开发者选项", Toast.LENGTH_LONG).show() }
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    private fun updatePermissionUi() {
        permButton.text = when {
            ShellInputInjector.isShellConnected() -> "无线调试已连接（可远程控制）"
            !ShellInputInjector.isShizukuRunning() -> "检查/授权无线调试（未连接）"
            ShellInputInjector.isReady() -> "正在连接 shell 服务…"
            else -> "检查/授权无线调试（待授权）"
        }
    }

    private fun selectedTunnel(): TunnelKind = when (tunnelGroup.checkedRadioButtonId) {
        R.id.radioLan -> TunnelKind.LAN
        R.id.radioTailcat -> TunnelKind.TAILCAT
        R.id.radioTailscale -> TunnelKind.TAILSCALE
        else -> TunnelKind.LAN
    }

    private fun onAction() {
        val role = if (roleGroup.checkedRadioButtonId == R.id.radioController) "controller" else "host"
        val tunnel = selectedTunnel()
        if (role == "host") startHost(tunnel) else startController(tunnel)
    }

    /** 被控端：申请 MediaProjection → 启动前台服务 */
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
            val permissionHint = if (ShellInputInjector.isShellConnected())
                "无线调试已连接，可直接远程点击/滑动。"
            else "若要远程点击/滑动，请点上方按钮完成一次无线调试授权（不需要开启无障碍）。"
            statusText.text = "屏幕共享已启动。\n本机地址：$addr\n在主控端输入这个地址即可连接；\n$permissionHint"
            updatePermissionUi()
        }
    }
}
