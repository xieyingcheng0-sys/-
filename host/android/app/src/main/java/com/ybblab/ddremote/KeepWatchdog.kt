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
            runCatching {
                alarm.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + INTERVAL_MS,
                    pending(context),
                )
            }
        }

        fun cancel(context: Context) {
            runCatching { context.getSystemService(AlarmManager::class.java)?.cancel(pending(context)) }
        }
    }
}
