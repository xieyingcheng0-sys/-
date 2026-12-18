// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 开机、快速开机与应用更新后恢复远控，并安排持续自检。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON" -> Unit
            else -> return
        }
        val app = context.applicationContext as? RemoteApp ?: return
        KeepWatchdog.schedule(app)
        // 开机后尽快把 shell 常驻守护进程拉回来。此时无线调试可能还没打开，失败没关系：
        // 服务起来后 Sessions.ensureDaemon() 会在每次引擎重试时再试。
        app.scope.launch(Dispatchers.IO) {
            AutoGrant.apply(app)
            runCatching { app.sessions.ensureDaemon() }
        }
        if (!app.setupDone || !app.lock.isSet.value || !app.sessions.enabled.value) return
        val state = RemoteService.state
        if (state == RemoteService.State.RUNNING || state == RemoteService.State.STARTING) return
        runCatching {
            ContextCompat.startForegroundService(
                app,
                Intent(app, RemoteService::class.java).setAction(RemoteService.ACTION_START),
            )
        }
    }
}
