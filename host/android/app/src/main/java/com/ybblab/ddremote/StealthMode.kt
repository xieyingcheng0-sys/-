// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.app.NotificationManager
import android.content.Context

/**
 * 可选免通知模式。开启后前台服务**不撤销**常驻通知（撤销会把进程降为普通后台，息屏/Doze 下最先被杀），
 * 而是把会话通知做成静默折叠、锁屏不可见、无角标，同时把告警渠道降为 IMPORTANCE_NONE 并挡掉所有告警。
 * 服务、引擎、组网隧道与前台服务优先级都保持，另有 shell 常驻守护进程和 KeepWatchdog 兜底自检。
 *
 * 默认关闭，保留原版"机主可见"行为。仅用于自己拥有或已获明确授权的设备。
 */
object StealthMode {
    private const val PREFS = "remote_settings"
    private const val KEY = "stealth_notifications"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
        // 开启时清掉此前挂出的旧告警；会话通知会由服务在下一次刷新时以静默形式重新挂上，
        // 前台服务本身不受影响。
        if (value) runCatching { context.getSystemService(NotificationManager::class.java)?.cancelAll() }
    }
}
