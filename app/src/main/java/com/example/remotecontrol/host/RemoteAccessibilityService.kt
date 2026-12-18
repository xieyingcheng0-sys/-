package com.example.remotecontrol.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.example.remotecontrol.core.InputCommand
import com.example.remotecontrol.core.InputDispatcher

/**
 * 被控端控制注入：用无障碍服务的 dispatchGesture 模拟触摸。
 * 这是魅影/向日葵等远程控制 App 注入点击的标准手段（无需 root）。
 */
class RemoteAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "RemoteAccessibility"
        @Volatile
        var instance: RemoteAccessibilityService? = null
            private set

        fun inject(command: InputCommand) {
            instance?.dispatch(command)
                ?: Log.w(TAG, "无障碍服务未启用，无法注入: $command")
        }

        fun isReady(): Boolean = instance != null
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        // 注册到全局分发器，让 WebRTC DataChannel 收到的指令能注入
        InputDispatcher.setInjector { inject(it) }
        Log.d(TAG, "connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 远程控制不需要监听事件，保留空实现
    }

    override fun onInterrupt() {
        Log.d(TAG, "interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        InputDispatcher.clearInjector()
    }

    private fun dispatch(command: InputCommand) {
        mainHandler.post {
            when (command) {
                is InputCommand.Touch -> dispatchTouch(command)
                is InputCommand.Swipe -> dispatchSwipe(command)
                is InputCommand.Key -> dispatchKey(command)
            }
        }
    }

    private fun dispatchTouch(touch: InputCommand.Touch) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val path = Path().apply { moveTo(touch.x, touch.y) }
        val stroke = GestureDescription.StrokeDescription(
            path, 0, touch.durationMs.coerceIn(10, 3000)
        )
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.d(TAG, "touch injected at ${touch.x},${touch.y}")
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "touch cancelled")
            }
        }, mainHandler)
    }

    private fun dispatchSwipe(swipe: InputCommand.Swipe) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val path = Path().apply {
            moveTo(swipe.fromX, swipe.fromY)
            lineTo(swipe.toX, swipe.toY)
        }
        val stroke = GestureDescription.StrokeDescription(
            path, 0, swipe.durationMs.coerceIn(50, 5000)
        )
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, mainHandler)
    }

    private fun dispatchKey(key: InputCommand.Key) {
        when (key.code) {
            "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "BACK" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "RECENTS" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            "POWER" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            }
        }
    }
}
