package com.miaomiao.assistant.core

/** Coalesces content events before acquiring an accessibility root. Uses a monotonic clock. */
class ContentRefreshSchedule(private val intervalMs: Long = 600L) {
    private var pending = false
    private var lastStartedAt: Long? = null

    /** Only the first event schedules work. Later events cannot postpone it indefinitely. */
    fun request(now: Long): Long? {
        if (pending) return null
        pending = true
        val last = lastStartedAt ?: return 0L
        return if (now < last) 0L else (intervalMs - (now - last)).coerceAtLeast(0L)
    }

    fun started(now: Long) {
        pending = false
        lastStartedAt = now
    }

    fun reset() {
        pending = false
        lastStartedAt = null
    }
}
