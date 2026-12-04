package com.miaomiao.assistant.core

/** Limits repeated failed sends to one conversation without restoring autonomous-action budgets. */
object BasicDispatchBackoff {
    const val FAILURE_LIMIT = 3
    const val WINDOW_MS = 10 * 60_000L

    fun recent(now: Long, failures: List<Long>): List<Long> = failures.filter { at ->
        now < at || now - at in 0 until WINDOW_MS
    }

    fun allowed(now: Long, failures: List<Long>): Boolean = recent(now, failures).size < FAILURE_LIMIT
}
