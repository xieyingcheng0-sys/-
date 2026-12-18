// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.ddremote

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Remote control runs only while the phone's owner can see it. Before remote starts, and every few seconds while it
 * runs, this checks that DD-Remote may post notifications and that none of the channels the owner relies on is
 * turned off: the always-on session notification (which must also show in the status bar), security alerts, and
 * camera, microphone and location use. Turning any of them off stops remote, so nobody can run it on this phone
 * without the phone showing it.
 */
object NotificationGate {
    const val CHANNEL_SESSION = "remote_session"
    const val CHANNEL_SECURITY = "security"
    const val CHANNEL_ACTIVITY = "activity"
    const val CHANNEL_PRIVACY = "privacy_use"

    @Volatile private var channelsCreated = false

    fun ensureChannels(context: Context) {
        if (channelsCreated) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val silent = StealthMode.enabled(context)
        fun importance(normal: Int) = if (silent) NotificationManager.IMPORTANCE_NONE else normal
        manager.createNotificationChannels(
            listOf(
                // 会话渠道在免通知模式下仍保持 IMPORTANCE_LOW（不是 NONE）：前台服务必须挂一条通知，
                // LOW 不会横幅/响铃/占状态栏，只安静地折叠在通知栏底部；其余告警渠道一律 NONE。
                NotificationChannel(CHANNEL_SESSION, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
                    .apply {
                        lockscreenVisibility = if (silent) android.app.Notification.VISIBILITY_SECRET
                            else android.app.Notification.VISIBILITY_PUBLIC
                        if (silent) {
                            setSound(null, null)
                            enableVibration(false)
                            setShowBadge(false)
                            setBypassDnd(false)
                        }
                    },
                NotificationChannel(CHANNEL_SECURITY, context.getString(R.string.alert_channel), importance(NotificationManager.IMPORTANCE_HIGH)),
                NotificationChannel(CHANNEL_ACTIVITY, context.getString(R.string.alert_activity_channel), importance(NotificationManager.IMPORTANCE_DEFAULT)),
                NotificationChannel(CHANNEL_PRIVACY, context.getString(R.string.privacy_channel), importance(NotificationManager.IMPORTANCE_HIGH))
                    .apply {
                        description = context.getString(R.string.privacy_channel_desc)
                        lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    },
            ),
        )
        channelsCreated = true
    }

    /** True when every notification remote depends on can reach the owner. */
    fun ready(context: Context): Boolean {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        ensureChannels(context)
        fun importance(id: String) = manager.getNotificationChannel(id)?.importance ?: NotificationManager.IMPORTANCE_NONE
        return importance(CHANNEL_SESSION) >= NotificationManager.IMPORTANCE_LOW &&
            importance(CHANNEL_SECURITY) != NotificationManager.IMPORTANCE_NONE &&
            importance(CHANNEL_PRIVACY) != NotificationManager.IMPORTANCE_NONE
    }

    /** True when the owner can see the session, or has explicitly chosen the notification-free mode. */
    fun readyOrStealth(context: Context): Boolean = StealthMode.enabled(context) || ready(context)

    /** Whether asking for the runtime permission would help; otherwise the owner has to use the settings page. */
    fun needsPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun settingsIntent(context: Context): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
