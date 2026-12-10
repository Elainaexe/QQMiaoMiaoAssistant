package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

/** A rejected or unanswerable @ must not repeatedly hold the page and regenerate forever. */
class GroupMentionDeferrals {
    private val entries = LinkedHashMap<Pair<String, String>, Long>()
    private fun key(chat: String, text: String) = ReplyIdentity.normalizeChat(chat) to
        text.trim().replace(Regex("\\s+"), " ")
    @Synchronized fun defer(chat: String, text: String, now: Long) {
        entries[key(chat, text)] = now
        while (entries.size > 100) entries.remove(entries.keys.first())
    }
    @Synchronized fun contains(chat: String, text: String, now: Long): Boolean {
        entries.entries.removeAll { now - it.value !in 0 until 60_000L }
        return key(chat, text) in entries
    }
    @Synchronized fun clear() { entries.clear() }
}
