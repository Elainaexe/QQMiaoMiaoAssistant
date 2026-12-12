package com.miaomiao.assistant.core

/** Boost at most one media row per ordinary scan cycle, never above a mention. */
class MediaProbeQueue {
    private val recent = linkedMapOf<String, Long>()
    private var last: Long? = null
    fun ready(chat: String, now: Long): Boolean {
        recent.entries.removeAll { now - it.value !in 0 until 90_000L }
        return chat !in recent && last?.let { now - it !in 0 until 15_000L } != false
    }
    fun opened(chat: String, now: Long) { recent[chat] = now; last = now }
    fun clear() { recent.clear(); last = null }
}
