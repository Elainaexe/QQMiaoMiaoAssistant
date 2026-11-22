package com.miaomiao.assistant.core

/** Retains up to five distinct observed messages while a reply is in flight; never crosses chat/type. */
class DeferredIncoming {
    data class Message(val conversation: ChatMemoryConversation, val text: String, val at: Long)
    private val pending = ArrayDeque<Message>()
    private var chatKey = ""

    fun offer(conversation: ChatMemoryConversation?, text: String, now: Long, activeText: String = ""): Boolean {
        val value = text.trim()
        if (conversation == null || value.isBlank() || value == activeText.trim()) return false
        if (chatKey != conversation.key) clear()
        chatKey = conversation.key
        if (pending.any { it.text == value }) return false
        pending.addLast(Message(conversation, value, now))
        while (pending.size > 5) pending.removeFirst()
        return true
    }

    fun take(conversation: ChatMemoryConversation?, now: Long): Message? {
        val message = pending.lastOrNull()
        clear()
        return message?.takeIf { it.conversation == conversation && now - it.at in 0L..60_000L }
    }

    private val unknown = ArrayDeque<Pair<String, Long>>()
    fun hasBatch(chat: String, isGroup: Boolean?, now: Long): Boolean {
        val expected = ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:" + chat.trim()
        return expected == chatKey && (pending.any { now - it.at in 0L..60_000L } || unknown.any { now - it.second in 0L..60_000L })
    }
    fun offerChat(chat: String, isGroup: Boolean?, text: String, now: Long, activeText: String = ""): Boolean {
        val conversation = ChatMemoryConversation.of(chat, isGroup)
        if (conversation != null) return offer(conversation, text, now, activeText)
        val key = "unknown:" + chat.trim()
        if (chat.isBlank() || text.isBlank() || text == activeText) return false
        if (key != chatKey) clear()
        chatKey = key
        if (unknown.any { it.first == text.trim() }) return false
        unknown.addLast(text.trim() to now)
        while (unknown.size > 5) unknown.removeFirst()
        return true
    }

    fun takeBatch(chat: String, isGroup: Boolean?, now: Long): IncomingBurst? {
        val burst = peekBatch(chat, isGroup, now)
        clear()
        return burst
    }

    /** Reading a waiting turn must not consume it before the reply cooldown has elapsed. */
    fun peekBatch(chat: String, isGroup: Boolean?, now: Long): IncomingBurst? {
        val expected = ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:" + chat.trim()
        val messages = if (expected != chatKey) emptyList() else
            (pending.map { it.text to it.at } + unknown).filter { now - it.second in 0L..60_000L }
        if (messages.isEmpty()) return null
        return IncomingBurst(messages.map { it.first }, messages.map { "deferred:${it.second}" }, "observed_during_send", false, null)
    }

    fun clear() { pending.clear(); unknown.clear(); chatKey = "" }
}
