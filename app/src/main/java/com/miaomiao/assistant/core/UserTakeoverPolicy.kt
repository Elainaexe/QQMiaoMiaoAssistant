package com.miaomiao.assistant.core

/**
 * Keeps the small state machine for handing control to the person using the phone.
 * It deliberately has no Android dependencies so timing behavior can be tested on the JVM.
 */
class UserTakeoverPolicy {
    data class TakeoverState(
        val yielding: Boolean,
        val resumeAt: Long,
        val reason: String,
        val lastActivityAt: Long = 0L
    )

    private var lastActivityAt = 0L
    private var selfActionUntil = 0L
    private var lastObservedNow = Long.MIN_VALUE

    @Synchronized
    fun onUserActivity(now: Long, touch: Boolean = false) {
        val t = normalizeNow(now)
        // 自动写入后的文本回声可以忽略，但不能吞掉用户同时发生的触摸。
        if (!touch && t < selfActionUntil) return
        lastActivityAt = t
    }

    @Synchronized
    fun onSelfAction(now: Long, holdMs: Long = DEFAULT_SELF_HOLD_MS) {
        val t = normalizeNow(now)
        selfActionUntil = maxOf(selfActionUntil, t + holdMs.coerceAtLeast(0L))
    }

    @Synchronized
    fun state(now: Long, graceSec: Int): TakeoverState {
        val t = normalizeNow(now)
        if (graceSec <= 0) return TakeoverState(false, t, "disabled")
        val resumeAt = if (lastActivityAt == 0L) 0L else lastActivityAt + graceSec * 1000L
        val yielding = resumeAt > t
        return TakeoverState(
            yielding,
            if (yielding) resumeAt else t,
            if (yielding) "user_activity" else "ready",
            lastActivityAt
        )
    }

    @Synchronized
    fun reset() {
        lastActivityAt = 0L
        selfActionUntil = 0L
        lastObservedNow = Long.MIN_VALUE
    }

    private fun normalizeNow(now: Long): Long {
        // The service passes elapsedRealtime(). Tests may use an arbitrary clock. If the
        // clock moves backwards, discard stale deadlines instead of extending the pause.
        if (lastObservedNow != Long.MIN_VALUE && now < lastObservedNow) {
            lastActivityAt = 0L
            selfActionUntil = 0L
        }
        lastObservedNow = now
        return now
    }

    companion object {
        // QQ may emit window/text events several seconds after an injected action.
        const val DEFAULT_SELF_HOLD_MS = 2_500L
    }
}
