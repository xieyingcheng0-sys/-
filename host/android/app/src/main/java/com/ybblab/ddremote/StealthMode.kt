// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.app.NotificationManager
import android.content.Context

/**
 * 可选免通知模式。开启后前台服务在拿到前台资格时立刻撤销自己的常驻通知，
 * 服务、引擎与组网隧道继续运行，由 KeepWatchdog 兜底自检。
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
        // 开启时立刻清掉此前已经挂出的所有通知（包括连接、隐私使用与配对状态）。
        if (value) runCatching { context.getSystemService(NotificationManager::class.java)?.cancelAll() }
    }
}
