package com.example.remotecontrol.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.remotecontrol.MainActivity
import com.example.remotecontrol.R
import com.example.remotecontrol.transport.LanSignalingServer

/**
 * 被控端前台服务：常驻通知 + 保活，并承载信令服务器与 WebRTC 引擎。
 *
 * 流程：MainActivity 拿到 MediaProjection 授权 Intent → 本服务启动 →
 * 监听 8765 端口等主控端连入 → 连入后用 ScreenCapturerAndroid 开始真实录屏并发出 offer。
 * 前台服务 + 常驻通知是 Android 长时间录屏的必需条件，也是魅影/向日葵的核心机制。
 */
class CaptureService : Service() {

    companion object {
        private const val TAG = "CaptureService"
        private const val CHANNEL_ID = "remote_control_capture"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "start_capture"
        const val ACTION_STOP = "stop_capture"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, CaptureService::class.java).apply { action = ACTION_STOP }
            context.stopService(intent)
        }

        /** 本机 WiFi IPv4，用于通知和主界面提示主控端该填什么地址 */
        fun localIpAddress(context: Context): String {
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
            return try {
                java.net.NetworkInterface.getNetworkInterfaces().toList()
                    .flatMap { it.inetAddresses.toList() }
                    .filterIsInstance<java.net.Inet4Address>()
                    .mapNotNull { it.hostAddress }
                    .firstOrNull { !it.startsWith("127.") && !it.startsWith("169.254.") }
                    ?: "未知"
            } catch (_: Exception) { "未知" }
        }
    }

    private var signalingServer: LanSignalingServer? = null
    private var engine: HostRtcEngine? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        Log.d(TAG, "onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundWithNotification()
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_DATA)
                }
                if (data == null) {
                    Log.e(TAG, "MediaProjection 授权数据为空")
                    updateNotification("录屏授权失败，请重新启动")
                } else {
                    startSession(data)
                }
            }
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
            }
        }
        return START_STICKY
    }

    /** 启动局域网信令服务；主控端连入时才创建 WebRTC 引擎并发 offer */
    private fun startSession(permissionData: Intent) {
        stopCapture()
        val ip = localIpAddress(this)
        updateNotification("等待连接 · $ip:${LanSignalingServer.DEFAULT_PORT}")

        lateinit var server: LanSignalingServer
        server = LanSignalingServer(LanSignalingServer.DEFAULT_PORT, onClientConnected = {
            Log.d(TAG, "controller connected, starting screen capture")
            // 每个新连接重建引擎，避免上一次 PeerConnection 残留
            try { engine?.close() } catch (_: Exception) {}
            try {
                val eng = HostRtcEngine(applicationContext)
                eng.initialize()
                eng.setSignaling(server)
                eng.startScreenCapture(permissionData)
                eng.createOffer()
                engine = eng
                updateNotification("已连接主控端 · $ip:${LanSignalingServer.DEFAULT_PORT}")
            } catch (e: Exception) {
                Log.e(TAG, "start engine failed: ${e.message}")
                updateNotification("启动失败：${e.message}")
            }
        })
        server.start()
        signalingServer = server
        Log.d(TAG, "signaling server started on $ip:${LanSignalingServer.DEFAULT_PORT}")
    }

    private fun stopCapture() {
        try { engine?.close() } catch (_: Exception) {}
        engine = null
        signalingServer?.stop()
        signalingServer = null
        Log.d(TAG, "session released")
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification("正在启动屏幕共享…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "屏幕共享", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "远程控制屏幕共享常驻通知"
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, CaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_screen_share)
            .setContentTitle("远控 · 被控端")
            .setContentText(text)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_delete, "停止共享", stopIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }
}
