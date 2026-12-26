package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.GroupConversationSamples.Message
import com.miaomiao.assistant.util.ReplyIdentity

/** Driven only by the list pilot. A history page is never a candidate for dispatch. */
internal class GroupHistoryReader {
    enum class Step { OLDER, RETURN, WAIT, READY, CANCEL }
    private var generation = -1L
    private val visited = mutableSetOf<String>()
    private val attempts = mutableMapOf<String, Int>()
    private var chat = ""
    private var original = emptyList<Message>()
    private var started = 0L
    private var moved = 0L
    private var up = 0
    private var down = 0
    private var before = 0
    var history = emptyList<Message>()
        private set
    val active get() = chat.isNotEmpty()

    fun visited(run: Long, name: String) = generation == run && ReplyIdentity.normalizeChat(name) in visited

    /** 临时记忆已提供上文时直接算作本轮已读，避免再翻屏。 */
    fun markVisited(run: Long, name: String) {
        if (generation != run) {
            stop()
            visited.clear()
            attempts.clear()
            generation = run
        }
        val key = ReplyIdentity.normalizeChat(name)
        if (key.isNotBlank()) visited.add(key)
    }

    fun stop() {
        chat = ""
        history = emptyList()
        original = emptyList()
    }

    /** An interrupted first read may retry once in the same run; a confirmed read is never repeated. */
    fun abandon() {
        if (chat.isNotBlank() && (attempts[chat] ?: 0) < 2) visited.remove(chat)
        stop()
    }

    fun begin(run: Long, name: String, page: List<Message>, incoming: String, sender: String?, now: Long): Step {
        if (generation != run) {
            stop()
            visited.clear()
            attempts.clear()
            generation = run
        }
        val key = ReplyIdentity.normalizeChat(name)
        if (key.isBlank() || key in visited || (attempts[key] ?: 0) >= 2) return Step.READY
        val index = page.indices.singleOrNull {
            !page[it].outgoing && GroupSpeakerPolicy.sameBody(page[it].text, incoming) &&
                (sender == null || page[it].sender == null || page[it].sender == sender)
        } ?: return Step.READY
        visited.add(key)
        attempts[key] = (attempts[key] ?: 0) + 1
        before = page.take(index).count { useful(it) }
        if (before >= 6) return Step.READY
        chat = key
        original = page
        started = now
        moved = now
        up = 1
        down = 0
        return Step.OLDER
    }

    private fun useful(row: Message) = !AiGroupParticipation.isMediaOnly(row.text) &&
        !UnreadMessageSelector.trailingMedia(row.text)

    private fun same(a: Message, b: Message) =
        a.sender == b.sender && a.outgoing == b.outgoing && a.text == b.text

    fun advance(run: Long, name: String, page: List<Message>, now: Long, interrupted: Boolean): Step {
        if (!active || interrupted || run != generation || ReplyIdentity.normalizeChat(name) != chat ||
            now - started !in 0..9_000) return Step.CANCEL
        if (now - moved < 250 || page.isEmpty()) return Step.WAIT
        val restored = page.size == original.size && page.zip(original).all { same(it.first, it.second) }
        if (down > 0 && restored) return Step.READY
        if (down == 0) {
            val known = history + original
            val overlap = (minOf(page.size, known.size) downTo 1).firstOrNull { count ->
                page.takeLast(count).zip(known).all { same(it.first, it.second) }
            } ?: 0
            // Disjoint screens cannot establish chronological continuity.
            if (overlap > 0 && overlap < page.size) {
                history = page.dropLast(overlap).map { it.copy(liveAppend = false, isNew = false) } + history
                if (up < 1 && before + history.count { useful(it) } < 6 && now - started < 2_500) {
                    up++
                    moved = now
                    return Step.OLDER
                }
            }
            if (restored) return Step.READY
        }
        if (down >= 3) return Step.CANCEL
        down++
        moved = now
        return Step.RETURN
    }
}
