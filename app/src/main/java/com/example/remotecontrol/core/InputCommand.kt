package com.example.remotecontrol.core

import org.json.JSONObject

/**
 * 控制指令模型：主控端序列化成 JSON 经 DataChannel 发送，被控端解析后注入。
 * 字段设计参考魅影的 MediaInputV4Wire（kind/down/x/y/sequence），但用 JSON 更易调试。
 * 坐标一律为归一化 0..1，由被控端按屏幕物理像素换算。
 */
sealed class InputCommand {

    data class Touch(
        val x: Float,
        val y: Float,
        val durationMs: Long = 80,
        val sequence: Long = 0
    ) : InputCommand()

    data class Swipe(
        val fromX: Float, val fromY: Float,
        val toX: Float, val toY: Float,
        val durationMs: Long = 300,
        val sequence: Long = 0
    ) : InputCommand()

    data class Key(val code: String, val sequence: Long = 0) : InputCommand()

    fun toJson(): String = JSONObject().apply {
        when (this@InputCommand) {
            is Touch -> {
                put("kind", "TOUCH")
                put("x", x); put("y", y)
                put("duration", durationMs); put("seq", sequence)
            }
            is Swipe -> {
                put("kind", "SWIPE")
                put("x1", fromX); put("y1", fromY)
                put("x2", toX); put("y2", toY)
                put("duration", durationMs); put("seq", sequence)
            }
            is Key -> {
                put("kind", "KEY")
                put("code", code); put("seq", sequence)
            }
        }
    }.toString()

    companion object {
        fun fromJson(json: String): InputCommand? = try {
            val o = JSONObject(json)
            when (o.optString("kind")) {
                "TOUCH" -> Touch(
                    o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
                    o.optLong("duration", 80), o.optLong("seq")
                )
                "SWIPE" -> Swipe(
                    o.getDouble("x1").toFloat(), o.getDouble("y1").toFloat(),
                    o.getDouble("x2").toFloat(), o.getDouble("y2").toFloat(),
                    o.optLong("duration", 300), o.optLong("seq")
                )
                "KEY" -> Key(o.optString("code"), o.optLong("seq"))
                else -> null
            }
        } catch (_: Exception) { null }
    }
}
