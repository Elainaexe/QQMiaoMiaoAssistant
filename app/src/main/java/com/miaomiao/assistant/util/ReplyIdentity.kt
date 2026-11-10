package com.miaomiao.assistant.util

/** QQ 不提供稳定消息 ID 时，用明确的未读批次标识区分同文消息。 */
object ReplyIdentity {
    const val FALLBACK_TTL_MS = 10 * 60_000L
    private val aggregateTail = Regex("[（(]\\d+\\s*条(?:新)?(?:消息|通知)[)）]\\s*$")

    /** QQ 通知聚合标题和列表行统一使用同一个会话键。 */
    fun normalizeChat(name: String): String =
        aggregateTail.replace(name.trim(), "").trim().ifBlank { name.trim() }

    fun key(chat: String, text: String, occurrenceId: String? = null): String =
        normalizeChat(chat) + "\u0001" + if (occurrenceId.isNullOrBlank()) {
            "text\u0001${text.trim()}"
        } else {
            "occurrence\u0001$occurrenceId"
        }

    fun isFresh(at: Long, now: Long): Boolean = at in (now - FALLBACK_TTL_MS)..now
}
