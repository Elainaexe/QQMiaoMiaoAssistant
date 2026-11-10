package com.miaomiao.assistant.core

/** 动作发出不代表列表移动；必须等待新快照，失败的真实手势才算边界证据。 */
object ListScrollPolicy {
    const val SETTLE_MS = 1500L
    enum class Outcome { WAIT, MOVED, RETRY_GESTURE, BOTTOM, REVERSE, TOP_ACTION_FAILED }

    data class GestureRange(val top: Int, val bottom: Int)

    /** QQ sometimes reports a full-window list. Keep both endpoints clear of
     * its title and bottom tabs, including when the window is vertically offset. */
    fun gestureRange(windowTop: Int, windowBottom: Int, listTop: Int, listBottom: Int): GestureRange? {
        val height = windowBottom - windowTop
        if (height < 300 || listBottom <= listTop) return null
        val listInset = ((listBottom - listTop) * 0.08f).toInt()
        val windowInset = (height * 0.18f).toInt()
        val top = maxOf(windowTop + windowInset, listTop + listInset)
        val bottom = minOf(windowBottom - windowInset, listBottom - listInset)
        return if (bottom - top >= 160) GestureRange(top, bottom) else null
    }

    fun observe(before: String, after: String, issuedAt: Long, now: Long,
                forward: Boolean, gesture: Boolean, toTop: Boolean = false): Outcome {
        if (after.isBlank() || now - issuedAt < SETTLE_MS) return Outcome.WAIT
        if (before != after) return Outcome.MOVED
        if (toTop) return Outcome.TOP_ACTION_FAILED
        if (!gesture) return Outcome.RETRY_GESTURE
        return if (forward) Outcome.BOTTOM else Outcome.REVERSE
    }

    /** One real gesture plus two settled observations confirms a boundary without another swipe. */
    class BoundaryConfirmation {
        private var anchor = ""
        private var direction = true
        private var misses = 0
        private var lastAttemptAt = Long.MIN_VALUE
        private var stableAt = 0L

        fun reset() {
            anchor = ""
            misses = 0
            lastAttemptAt = Long.MIN_VALUE
            stableAt = 0L
        }

        fun observe(before: String, after: String, issuedAt: Long, now: Long,
                    forward: Boolean, gesture: Boolean, toTop: Boolean): Outcome {
            val outcome = ListScrollPolicy.observe(before, after, issuedAt, now, forward, gesture, toTop)
            if (outcome == Outcome.WAIT) return outcome
            if (outcome == Outcome.MOVED) {
                reset()
                return outcome
            }
            if (anchor != before || direction != forward || toTop) {
                reset()
                anchor = before
                direction = forward
            }
            if (outcome == Outcome.TOP_ACTION_FAILED) return outcome
            if (lastAttemptAt != issuedAt) {
                misses++
                lastAttemptAt = issuedAt
                stableAt = now
            }
            if (!gesture) return Outcome.RETRY_GESTURE
            return if (misses >= 2 || now - stableAt >= 500L) outcome else Outcome.WAIT
        }
    }
}
