package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity
import java.util.UUID

/** Distinguishes newly appended chat bubbles even when their visible text is identical. */
class ChatIncomingTimeline(private val sessionId: String = UUID.randomUUID().toString()) {
    data class Message(val text: String, val occurrenceId: String)

    private var chatKey = ""
    private var previous = emptyList<String>()
    private var sequence = 0L

    @Synchronized
    fun reset(chat: String, visibleIncoming: List<String>, selectedIncoming: String = "") {
        chatKey = ReplyIdentity.normalizeChat(chat)
        val visible = normalize(visibleIncoming)
        val selected = selectedIncoming.trim()
        // The selected text may precede a trailing picture (or be an older @).
        // Preserve its actual position; appending a second copy breaks the next overlap.
        previous = if (selected.isNotEmpty() && selected !in visible) visible + selected else visible
    }

    @Synchronized
    fun isTracking(chat: String): Boolean = chatKey == ReplyIdentity.normalizeChat(chat)

    @Synchronized
    fun capture(chat: String, visibleIncoming: List<String>, isAssistantMessage: (String) -> Boolean = { false }): List<Message> {
        val key = ReplyIdentity.normalizeChat(chat)
        val current = normalize(visibleIncoming)
        if (key != chatKey) {
            chatKey = key
            previous = current
            return emptyList()
        }
        if (current == previous) return emptyList()
        // QQ briefly hides/reveals old bubbles when the keyboard or a sent reply
        // changes the viewport. Keep the longer baseline across those samples.
        if (current.isEmpty() || previous.windowed(current.size).any { it == current }) return emptyList()

        val overlap = (minOf(previous.size, current.size) downTo 1).firstOrNull { count ->
            previous.takeLast(count) == current.take(count)
        } ?: 0
        val additions = when {
            overlap > 0 -> current.drop(overlap)
            else -> emptyList()
        }
        previous = if (overlap > 0) (previous + additions).takeLast(64) else current
        // A whole-row QQ node can look left-aligned even for our own message.
        // An occurrence ID proves novelty, never the identity of its sender.
        return additions.filterNot(isAssistantMessage).takeLast(64).map { text ->
            Message(text, "chat:$sessionId:${++sequence}")
        }
    }

    private fun normalize(texts: List<String>) = texts.map { it.trim() }.filter { it.isNotBlank() }
}
