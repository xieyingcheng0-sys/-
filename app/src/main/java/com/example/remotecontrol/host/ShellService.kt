package com.example.remotecontrol.host

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.example.remotecontrol.IShellService

/**
 * 由 Shizuku（无线调试 / root 启动的 shell 服务）以 uid 2000 或 0 拉起。
 * 这个 Service 运行在 shell 权限的进程里，exec() 里的 input 命令拥有
 * INJECT_EVENTS 权限，因此可以模拟点击/滑动，完全不需要无障碍服务。
 */
class ShellService : Service() {

    companion object { private const val TAG = "ShellService" }

    private val binder = object : IShellService.Stub() {
        override fun exec(command: String): Int = try {
            val p = Runtime.getRuntime().exec(command)
            p.inputStream.close()
            p.errorStream.close()
            p.outputStream.close()
            p.waitFor()
        } catch (e: Exception) {
            Log.w(TAG, "exec failed: $command", e)
            -1
        }

        override fun getIdentity(): String = "uid=${Process.myUid()}"
    }

    override fun onBind(intent: Intent?): IBinder = binder
}
