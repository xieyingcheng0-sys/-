package com.example.remotecontrol.core

import android.util.Log

/**
 * 全局指令分发器：解耦 WebRTC 数据通道和具体注入实现（无障碍/输入法）。
 * 被控端的 DataChannel 回调调用 dispatch()，由注册进来的无障碍服务执行。
 */
object InputDispatcher {

    private const val TAG = "InputDispatcher"
    private var injector: ((InputCommand) -> Unit)? = null

    @Synchronized
    fun setInjector(fn: (InputCommand) -> Unit) {
        injector = fn
        Log.d(TAG, "injector registered")
    }

    @Synchronized
    fun clearInjector() {
        injector = null
        Log.d(TAG, "injector cleared")
    }

    fun dispatch(command: InputCommand) {
        injector?.invoke(command) ?: Log.w(TAG, "no injector available, drop: $command")
    }
}
