package com.miaomiao.assistant.core

data class GroupAudience(val speakers: Int, val messages: Int, val busy: Boolean) {
    companion object {
        fun measure(window: List<GroupConversationSamples.Message>, now: Long,
                    minSpeakers: Int = 3, minMessages: Int = 6, spanMs: Long = 120_000L): GroupAudience {
            val recent = window.filter { !it.outgoing && now - it.at in 0..spanMs }
            val count = recent.mapNotNull { GroupSpeakerPolicy.cleanName(it.sender) }
                .map { SelfIdentity.normalizeName(it).lowercase(java.util.Locale.ROOT) }.distinct().size
            return GroupAudience(count, recent.size, count >= minSpeakers && recent.size >= minMessages)
        }
    }
}

/** Only fresh sampled messages advance the counter. Candidate and send checks are read-only. */
class GroupReplyRhythm {
    data class Incoming(val text: String, val sender: String?, val directed: Boolean)
    data class Transition(val lowUntil: Long = 0, val resumed: Boolean = false)
    private data class Seen(val ordinal: Int)
    private data class State(var lastSent: Long, var count: Int = 0, var until: Long = 0,
                             var repliedThrough: Int = 0,
                             val seen: LinkedHashMap<Pair<String?, String>, Seen> = LinkedHashMap())
    private val states = LinkedHashMap<String, State>(64, 0.75f, true)

    companion object { const val LOW_REPLY_MS = 120_000L }

    @Synchronized fun clear() = states.clear()

    @Synchronized fun resume(chat: String, now: Long) {
        val state = active(chat, now) ?: return
        state.count = 0
        state.until = 0
        state.repliedThrough = 0
        state.seen.clear()
    }

    @Synchronized fun sent(chat: String, now: Long) {
        val key = key(chat)
        val previous = states[key]
        // A cooled-down or idle state must not carry its old count into the next round.
        val state = if (previous == null || expired(previous, now)) State(now) else previous
        states[key] = state
        state.lastSent = now
        if (state.until > now) state.repliedThrough = state.count
        while (states.size > 100) states.remove(states.keys.first())
    }

    @Synchronized fun observe(chat: String, now: Long, incoming: List<Incoming>): Transition {
        val state = active(chat, now) ?: return Transition()
        var transition = Transition()
        incoming.forEach { message ->
            if (message.directed) {
                transition = Transition(resumed = state.count > 0 || state.until != 0L)
                state.count = 0
                state.until = 0
                state.repliedThrough = 0
                state.seen.clear()
            } else if (MessageDescriptionParser.mediaPreview(message.text) == null &&
                !AiGroupParticipation.isMediaOnly(message.text) &&
                !GroupMediaQuestionPolicy.isCancellation(message.text)) {
                state.count++
                state.seen[message.sender to body(message.text)] = Seen(state.count)
                if (state.count == 3) {
                    state.until = now + LOW_REPLY_MS
                    transition = Transition(lowUntil = state.until)
                }
                while (state.seen.size > 128) state.seen.remove(state.seen.keys.first())
            }
        }
        return transition
    }

    @Synchronized fun allow(chat: String, now: Long, directed: Boolean,
                            text: String, sender: String?): Boolean {
        if (directed) return true
        val state = active(chat, now) ?: return true
        if (state.until == 0L) return true
        val normalized = body(text)
        val seen = state.seen[sender to normalized] ?: state.seen.entries
            .filter { it.key.second == normalized && (sender == null || it.key.first == null) }
            .singleOrNull()?.value ?: return false
        // The message that triggers cooling (ordinal 3) still gets its normal evaluation;
        // after it, every fourth ordinary message may be answered while low mode lasts.
        return seen.ordinal >= 3 && (seen.ordinal - 3) % 4 == 0 && seen.ordinal > state.repliedThrough
    }

    private fun expired(state: State, now: Long): Boolean =
        now < state.lastSent || state.until != 0L && now >= state.until ||
            state.until == 0L && now - state.lastSent >= 300_000L

    private fun active(chat: String, now: Long): State? {
        val key = key(chat)
        val state = states[key] ?: return null
        if (expired(state, now)) {
            states.remove(key)
            return null
        }
        return state
    }

    private fun key(chat: String) = com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)
    private fun body(text: String) = text.trim().replace(Regex("\\s+"), " ")
}
