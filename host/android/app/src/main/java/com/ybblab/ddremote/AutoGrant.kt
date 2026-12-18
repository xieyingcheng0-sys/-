// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.content.Context

/**
 * 用已经取得的 shell 身份补齐无人值守所需的系统设置。没有 shell 身份时静默跳过，
 * 后续配对/授权完成后会在下一次看门狗或开机广播里重试。
 */
object AutoGrant {
    fun apply(context: Context) {
        val app = context.applicationContext as? RemoteApp ?: return
        val pkg = context.packageName
        listOf(
            "dumpsys deviceidle whitelist +$pkg",
            "settings put global hidden_api_policy 1",
            "appops set $pkg RUN_ANY_IN_BACKGROUND allow",
        ).forEach { command ->
            runCatching { app.access.runPrivileged(command, 3_000L) }
        }
    }
}
