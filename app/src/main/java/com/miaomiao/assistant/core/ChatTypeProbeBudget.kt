package com.miaomiao.assistant.core

/** Opening QQ settings is intrusive: bound both per-chat retries and the total in a run. */
class ChatTypeProbeBudget {
    private val lastAttempt = mutableMapOf<String, Long>()
    private var count = 0
    fun resetRun() { count = 0 }
    fun available(chat: String, now: Long): Boolean = chat.isNotBlank() && count < 5 &&
        (lastAttempt[chat]?.let { now >= it && now - it >= 10 * 60_000L } ?: true)
    fun record(chat: String, now: Long) {
        check(available(chat, now))
        count++
        lastAttempt[chat] = now
        lastAttempt.entries.removeAll { now >= it.value && now - it.value >= 10 * 60_000L }
    }
}
