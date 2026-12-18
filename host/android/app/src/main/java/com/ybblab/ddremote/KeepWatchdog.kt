// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * 定时自检看门狗：界面被从最近任务划掉、服务被系统回收或开机之后，把会话重新拉起来。
 * 与 RemoteService 内每 2 秒的 keepSessionRunning 互补，后者管服务活着时的链路，这里管服务本身不在的情况。
 */
class KeepWatchdog : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? RemoteApp ?: return
        if (!app.setupDone || !app.lock.isSet.value || !app.sessions.enabled.value) return
        val state = RemoteService.state
        if (state != RemoteService.State.RUNNING && state != RemoteService.State.STARTING) {
            runCatching {
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, RemoteService::class.java).setAction(RemoteService.ACTION_START),
                )
            }.onFailure {
                // 仍被后台启动限制挡住时交给 shell 常驻守护进程：它以 am 从 shell 身份拉起，不受该限制。
                android.util.Log.w("DDRemote", "watchdog FGS start blocked; shell daemon recovers", it)
            }
        }
        schedule(app)
    }

    companion object {
        private const val ACTION = "com.ybblab.ddremote.WATCHDOG_TICK"
        private const val INTERVAL_MS = 60_000L
        private const val REQUEST = 9021

        private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST,
            Intent(context, KeepWatchdog::class.java).setAction(ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun schedule(context: Context) {
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val at = SystemClock.elapsedRealtime() + INTERVAL_MS
            val p = pending(context)
            // 精确闹钟在 Doze 下不会被推迟到维护窗口；而且「精确 alarm 的 BroadcastReceiver 里启动 FGS」
            // 是 Android 12+ 后台启动前台服务限制的官方豁免路径，避免 ForegroundServiceStartNotAllowedException。
            val exact = runCatching {
                alarm.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, p)
                true
            }.getOrDefault(false)
            if (!exact) runCatching { alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, p) }
        }

        fun cancel(context: Context) {
            runCatching { context.getSystemService(AlarmManager::class.java)?.cancel(pending(context)) }
        }
    }
}
