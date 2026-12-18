package com.example.remotecontrol.host

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.IBinder
import android.util.Log
import com.example.remotecontrol.IShellService
import com.example.remotecontrol.core.InputCommand
import com.example.remotecontrol.core.InputDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

/**
 * 权限通道：无线调试 -> Shizuku -> shell 进程 -> input 命令。
 *
 * 与 DD-Remote 相同的思路：不声明无障碍服务，也不需要用户去设置里打开
 * 「无障碍」或「受限设置」。开发者选项里开启「无线调试」并配对一次后，
 * 本应用通过 Shizuku 拿到 shell 权限，自动完成输入注入。
 */
object ShellInputInjector {

    private const val TAG = "ShellInputInjector"
    private const val VERSION = 1

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Any()
    private var pending: InputCommand? = null
    private var running = false
    private var shell: IShellService? = null
    private var appContext: Context? = null

    /** 权限/连接状态变化时回调，供界面刷新提示 */
    var onStateChanged: (() -> Unit)? = null

    private fun notifyState() { onStateChanged?.invoke() }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shell = IShellService.Stub.asInterface(service)
            InputDispatcher.setInjector { inject(it) }
            Log.i(TAG, "shell service connected: ${shell?.getIdentity()}")
            notifyState()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shell = null
            InputDispatcher.clearInjector()
            Log.w(TAG, "shell service disconnected")
            notifyState()
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        Shizuku.addBinderDeadListener {
            shell = null
            InputDispatcher.clearInjector()
            notifyState()
        }
        refresh()
        notifyState()
    }

    /** 注入服务是否已经连上（真正具备点击/滑动能力） */
    fun isShellConnected(): Boolean = shell != null

    /** Shizuku 服务是否在运行且已授权（shell 或 root 身份） */
    fun isReady(): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED &&
            (Shizuku.getUid() == 2000 || Shizuku.getUid() == 0)
    } catch (_: Exception) { false }

    /** Shizuku 服务进程是否存在（未授权也算） */
    fun isShizukuRunning(): Boolean = try { Shizuku.pingBinder() } catch (_: Exception) { false }

    fun requestPermission(requestCode: Int) {
        if (!isShizukuRunning()) return
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(requestCode)
        } else refresh()
    }

    private fun refresh() {
        if (!isReady() || shell != null) return
        val ctx = appContext ?: return
        val args = Shizuku.UserServiceArgs(ComponentName(ctx, ShellService::class.java))
            .daemon(false)
            .version(VERSION)
            .tag("remote-shell")
        try {
            Shizuku.bindUserService(args, connection)
            Log.i(TAG, "bindUserService requested")
        } catch (e: Exception) {
            Log.w(TAG, "bindUserService failed", e)
        }
    }

    private fun inject(command: InputCommand) {
        synchronized(lock) {
            // 高频拖拽指令只保留最新一条，避免堆积大量 input 进程
            pending = command
            if (running) return
            running = true
        }
        scope.launch { drain() }
    }

    private fun drain() {
        while (true) {
            val cmd: InputCommand = synchronized(lock) {
                val p = pending
                pending = null
                if (p == null) {
                    running = false
                    return
                }
                p
            }
            val svc = shell ?: continue
            val argv = toCommand(cmd) ?: continue
            try {
                svc.exec(argv)
            } catch (e: Exception) {
                Log.w(TAG, "inject failed: $argv", e)
            }
        }
    }

    /** 归一化坐标(0..1) -> 屏幕物理像素；兼容旧的像素值输入 */
    private fun px(v: Float, size: Int): Int =
        if (v in 0f..1f) (v * size).toInt().coerceIn(0, size - 1) else v.toInt()

    private fun toCommand(cmd: InputCommand): String? {
        val dm = Resources.getSystem().displayMetrics
        return when (cmd) {
            is InputCommand.Touch ->
                "input tap ${px(cmd.x, dm.widthPixels)} ${px(cmd.y, dm.heightPixels)}"
            is InputCommand.Swipe ->
                "input swipe ${px(cmd.fromX, dm.widthPixels)} ${px(cmd.fromY, dm.heightPixels)} " +
                    "${px(cmd.toX, dm.widthPixels)} ${px(cmd.toY, dm.heightPixels)} " +
                    cmd.durationMs.coerceIn(16, 5000)
            is InputCommand.Key -> when (cmd.code) {
                "HOME" -> "input keyevent 3"
                "BACK" -> "input keyevent 4"
                "RECENTS" -> "input keyevent 187"
                "POWER" -> "input keyevent 26"
                else -> null
            }
        }
    }
}
