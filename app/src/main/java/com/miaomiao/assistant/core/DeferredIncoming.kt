package com.miaomiao.assistant.core

/** Groups retain a bounded backlog; each model turn still contains at most five messages. */
class DeferredIncoming {
    data class Message(val conversation: ChatMemoryConversation, val text: String, val at: Long, val occurrenceId: String, val sender: String? = null, val priority: Boolean = false,
                       val verified: Boolean = false)
    private data class UnknownMessage(val text: String, val at: Long, val occurrenceId: String)
    private val pending = ArrayDeque<Message>()
    private var chatKey = ""
    private var sequence = 0L

    fun offer(conversation: ChatMemoryConversation?, text: String, now: Long, activeText: String = "", occurrenceId: String = "", sender: String? = null, priority: Boolean = false,
              verified: Boolean = false): Boolean {
        val value = text.trim()
        if (conversation == null || value.isBlank() || (occurrenceId.isBlank() && value == activeText.trim())) return false
        if (chatKey != conversation.key) clear()
        chatKey = conversation.key
        if (pending.any { if (occurrenceId.isBlank()) it.text == value else it.occurrenceId == occurrenceId }) return false
        pending.addLast(Message(conversation, value, now, occurrenceId.ifBlank { "deferred:$now:${++sequence}" },
            sender.takeIf { conversation.isGroup }?.let(GroupSpeakerPolicy::cleanName), priority, verified))
        pending.removeAll { now - it.at !in 0L..60_000L }
        while (pending.size > if (conversation.isGroup) 64 else 5) {
            val evicted = pending.firstOrNull { !it.priority } ?: pending.first()
            pending.remove(evicted)
        }
        return true
    }

    fun take(conversation: ChatMemoryConversation?, now: Long): Message? {
        val message = pending.lastOrNull()
        clear()
        return message?.takeIf { it.conversation == conversation && now - it.at in 0L..60_000L }
    }

    private val unknown = ArrayDeque<UnknownMessage>()
    fun hasBatch(chat: String, isGroup: Boolean?, now: Long): Boolean {
        val expected = ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:" + chat.trim()
        return expected == chatKey && (pending.any { now - it.at in 0L..60_000L } || unknown.any { now - it.at in 0L..60_000L })
    }
    fun groupWindow(chat: String, now: Long): List<Message> {
        val key = ChatMemoryConversation.of(chat, true)?.key ?: return emptyList()
        return pending.filter { it.conversation.key == key && now - it.at in 0..60_000L }
    }

    fun offerChat(chat: String, isGroup: Boolean?, text: String, now: Long, activeText: String = "", occurrenceId: String? = null, sender: String? = null, priority: Boolean = false,
                  verified: Boolean = false): Boolean {
        val conversation = ChatMemoryConversation.of(chat, isGroup)
        if (conversation != null) return offer(conversation, text, now, activeText, occurrenceId.orEmpty(), sender, priority, verified)
        val key = "unknown:" + chat.trim()
        if (chat.isBlank() || text.isBlank() || (occurrenceId.isNullOrBlank() && text == activeText)) return false
        if (key != chatKey) clear()
        chatKey = key
        val id = occurrenceId?.takeIf { it.isNotBlank() }
        if (unknown.any { if (id == null) it.text == text.trim() else it.occurrenceId == id }) return false
        unknown.addLast(UnknownMessage(text.trim(), now, id ?: "deferred:$now:${++sequence}"))
        while (unknown.size > 5) unknown.removeFirst()
        return true
    }

    fun takeBatch(chat: String, isGroup: Boolean?, now: Long): IncomingBurst? {
        val burst = peekBatch(chat, isGroup, now)
        clear()
        return burst
    }

    /** A priority @ consumes only its own occurrence; later chat/media remain queued. */
    fun consumeSelected(chat: String, isGroup: Boolean?, selected: IncomingBurst, now: Long) {
        val expected = ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:" + chat.trim()
        if (expected != chatKey) return
        val ids = selected.occurrenceIds.toSet()
        pending.removeAll { it.occurrenceId in ids || now - it.at !in 0L..60_000L }
        unknown.removeAll { it.occurrenceId in ids || now - it.at !in 0L..60_000L }
    }

    /** Remove echoes that were captured before the successful send was recorded. */
    fun discard(chat: String, isGroup: Boolean?, excluded: (String) -> Boolean) {
        val expected = ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:" + chat.trim()
        if (expected != chatKey) return
        pending.removeAll { excluded(it.text) }
        unknown.removeAll { excluded(it.text) }
    }

    /** Reading a waiting turn must not consume it before the reply cooldown has elapsed. */
    fun peekBatch(chat: String, isGroup: Boolean?, now: Long, prioritized: (String) -> Boolean = { false }): IncomingBurst? {
        val expected = ChatMemoryConversation.of(chat, isGroup)?.key ?: "unknown:" + chat.trim()
        val available = if (expected != chatKey) emptyList() else
            (pending.map { Triple(it.text, it.at, it.occurrenceId) } + unknown.map { Triple(it.text, it.at, it.occurrenceId) })
                .filter { now - it.second in 0L..60_000L }
        if (available.isEmpty()) return null
        val priority = available.firstOrNull { prioritized(it.first) }
        if (priority != null && isGroup == true) {
            val message = pending.firstOrNull { it.occurrenceId == priority.third }
            if (message != null && message.verified && message.sender != null)
                return GroupTurnSelector.Turn(message.text, message.sender, message.occurrenceId,
                    message.at, GroupTurnSelector.Kind.MENTION).burst()
        }
        val messages = if (priority != null) listOf(priority) else available.takeLast(5)
        val speakers = pending.associate { it.occurrenceId to it.sender }
        return IncomingBurst(messages.map { it.first }, messages.map { it.third },
            if (priority != null) "priority_mention" else "observed_during_send", false, null,
            messages.map { speakers[it.third] })
    }

    fun clear() { pending.clear(); unknown.clear(); chatKey = "" }
}
