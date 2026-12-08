package com.miaomiao.assistant.core

/** Persisted legacy values 0..3 keep their meaning. Switching never erases configuration. */
object ReplyModePolicy {
    const val RULES = 1
    const val AI_ONLY = 4
    const val OFF = 5
    fun usesAi(mode: Int) = mode in 2..4
    fun allowsLocalReply(mode: Int) = mode in 0..3
    fun allowsRewrite(mode: Int) = mode != OFF
    fun allowsSendRewrite(mode: Int) = mode != AI_ONLY && mode != OFF
    fun label(mode: Int): String = when (mode) {
        AI_ONLY -> "AI 自动回复"
        OFF -> "全部关闭"
        2 -> "规则优先（兼容）"
        3 -> "AI 优先（兼容）"
        else -> "规则+改写"
    }
    fun changed(expected: Int, current: Int): String? =
        if (expected != current) "REPLY_MODE_CHANGED：回复模式已改变" else null
}
