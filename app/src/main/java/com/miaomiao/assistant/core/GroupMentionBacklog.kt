package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

/** Scheduling hints, not message bodies or permission to send. A persistent badge cannot renew its TTL. */
class GroupMentionBacklog {
    private data class Pending(val text: String, val at: Long)
    private val pending = LinkedHashMap<String, Pending>()
    private val signals = LinkedHashMap<String, String>()
    @Synchronized fun offer(chat: String, text: String, now: Long) {
        prune(now)
        val key = ReplyIdentity.normalizeChat(chat)
        if (key.isBlank()) return
        if (signals.put(key, text) == text) return
        if (pending[key]?.text != text) pending[key] = Pending(text, now)
        while (pending.size > 50) pending.remove(pending.keys.first())
        while (signals.size > 50) signals.remove(signals.keys.first())
    }
    @Synchronized fun noSignal(chat: String) { signals.remove(ReplyIdentity.normalizeChat(chat)) }
    @Synchronized fun other(chat: String, now: Long): String? {
        prune(now)
        return pending.keys.firstOrNull { it != ReplyIdentity.normalizeChat(chat) }
    }
    @Synchronized fun has(chat: String, now: Long): Boolean {
        prune(now)
        return pending.containsKey(ReplyIdentity.normalizeChat(chat))
    }
    @Synchronized fun searchExhausted(chat: String, preview: String) {
        val key = ReplyIdentity.normalizeChat(chat)
        val target = pending[key]?.text ?: return
        if (GroupMentionPolicy.sameSearchPreview(target, preview)) pending.remove(key)
    }
    @Synchronized fun replied(chat: String, incoming: String) {
        val key = ReplyIdentity.normalizeChat(chat)
        // Do not clear a newer notification which arrived while an older @ was sending.
        val target = pending[key]?.text ?: return
        val body = GroupSpeakerPolicy.preview(target)?.body ?: target
        if (GroupSpeakerPolicy.sameBody(body, incoming)) pending.remove(key)
    }
    @Synchronized fun clear() { pending.clear(); signals.clear() }
    private fun prune(now: Long) { pending.entries.removeAll { now - it.value.at !in 0..60_000 } }
}
