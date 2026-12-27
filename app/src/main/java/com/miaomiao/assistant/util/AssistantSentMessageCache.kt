package com.miaomiao.assistant.util

import com.miaomiao.assistant.core.MessageDescriptionParser

/**
 * 最近由助手真正发送成功的消息。
 *
 * QQ 会把列表预览截断，单纯用“最后一次写入输入框的完整文本”无法识别
 * 这种预览。这个缓存只在点击发送成功后写入，避免把未发送草稿误判成来信。
 */
object AssistantSentMessageCache {
    private const val CAPACITY = 128
    private const val TTL_MS = 10 * 60_000L

    private data class Entry(val chat: String, val text: String, val at: Long)

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun record(chat: String, text: String, now: Long = System.currentTimeMillis()) {
        val value = text.trim()
        if (value.isBlank()) return
        purge(now)
        entries.removeAll { it.chat == chat && it.text == value }
        entries.addLast(Entry(chat.trim(), value, now))
        while (entries.size > CAPACITY) entries.removeFirst()
    }

    @Synchronized
    fun recent(chat: String? = null, limit: Int = CAPACITY, now: Long = System.currentTimeMillis()): List<String> {
        purge(now)
        return entries.asReversed()
            .asSequence()
            .filter { chat.isNullOrBlank() || sameChat(it.chat, chat) }
            .map { it.text }
            .distinct()
            .take(limit.coerceIn(1, CAPACITY))
            .toList()
    }

    /** candidate 可以是 QQ 列表里的截断预览；预览通常是完整消息的开头。 */
    @Synchronized
    fun isLikelyAssistantMessage(candidate: String, chat: String? = null, now: Long = System.currentTimeMillis()): Boolean {
        // 自己刚发的气泡有时会被页面解析成“非正文节点”并带上前缀；识别自己时先剥掉前缀。
        val value = compact(candidate.removePrefix(MessageDescriptionParser.NON_MESSAGE_PREFIX))
        if (value.isBlank()) return false
        purge(now)
        return entries.any { entry ->
            (chat.isNullOrBlank() || sameChat(entry.chat, chat)) &&
                prefixMatch(value, compact(entry.text))
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private fun purge(now: Long) {
        entries.removeAll { now - it.at > TTL_MS || now < it.at }
    }

    private fun sameChat(left: String, right: String): Boolean {
        val a = ReplyIdentity.normalizeChat(left)
        val b = ReplyIdentity.normalizeChat(right)
        return a == b || (a.length >= 8 && b.length >= 8 && (a.startsWith(b) || b.startsWith(a)))
    }

    private fun compact(value: String): String =
        value.trim().replace(Regex("\\s+"), "").lowercase(java.util.Locale.ROOT)

    private fun prefixMatch(candidate: String, sent: String): Boolean {
        if (candidate == sent) return true
        // QQ 列表只会把完整消息截短，不会凭空把短消息扩成长消息；因此只接受
        // “候选文本是已发送文本前缀”，且过短的“嗯/好”不参与模糊判定。
        if (candidate.length < 4) return false
        return sent.startsWith(candidate)
    }
}
