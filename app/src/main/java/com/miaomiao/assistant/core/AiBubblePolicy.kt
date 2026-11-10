package com.miaomiao.assistant.core

/** Split only complete, unquoted sentences; never generate extra content or cut by a character quota. */
object AiBubblePolicy {
    data class Continuation(
        val incoming: String,
        val previousReply: String,
        val requiresMultiBubble: Boolean = true
    )

    /** The first merged reply checks incoming evidence without requiring multi-bubble mode. */
    fun settingsBlockReason(personaChanged: Boolean, aiEnabled: Boolean, replyMode: Int,
                            multiBubble: Boolean, continuation: Continuation?): String? = when {
        personaChanged -> "PERSONA_CHANGED：回复人格已改变"
        !aiEnabled -> "AI_DISABLED：AI 回复已关闭"
        replyMode < 2 -> "REPLY_MODE_CHANGED：回复模式已改变"
        continuation?.requiresMultiBubble == true && !multiBubble -> "MULTI_BUBBLE_DISABLED：多气泡续发已关闭"
        else -> null
    }
    fun continuationBlockReason(expected: Continuation, latestIncoming: String?, visibleOutgoing: List<String>): String? {
        fun normalized(value: String) = value.trim().replace(Regex("\\s+"), " ")
        if (latestIncoming == null || normalized(latestIncoming) != normalized(expected.incoming))
            return "INCOMING_CHANGED：来信已更新或无法回读，取消本次发送"
        if (expected.previousReply.isNotEmpty() && visibleOutgoing.none { normalized(it) == normalized(expected.previousReply) })
            return "未回读到上一条右侧气泡，停止剩余气泡，不重发首条"
        return null
    }
    fun split(answer: String, enabled: Boolean): List<String> {
        if (!enabled || answer.length !in 24..240 || Regex("https?://|www\\.|`|[\\r\\n]|(?:^| )\\d+[.)、]").containsMatchIn(answer))
            return listOf(answer)
        val closing = mapOf('（' to '）', '(' to ')', '「' to '」', '『' to '』', '“' to '”', '[' to ']')
        val stack = ArrayDeque<Char>()
        var quoted = false
        val boundaries = mutableListOf<Int>()
        answer.forEachIndexed { index, c ->
            if (c == '"') quoted = !quoted
            closing[c]?.let { stack.addLast(it) }
            if (stack.lastOrNull() == c) stack.removeLast()
            if (!quoted && stack.isEmpty() && c in "。！？!?；;" &&
                answer.getOrNull(index + 1)?.let { it !in "。！？!?；;…" } != false) {
                if (index + 1 >= 8 && answer.length - index - 1 >= 8) boundaries += index + 1
            }
        }
        if (stack.isNotEmpty() || quoted || boundaries.isEmpty()) return listOf(answer)
        val boundary = boundaries.minBy { kotlin.math.abs(it - answer.length / 2) }
        // Keep every original character; memory stores the concatenation of the parts actually sent.
        return listOf(answer.substring(0, boundary), answer.substring(boundary))
    }
}
