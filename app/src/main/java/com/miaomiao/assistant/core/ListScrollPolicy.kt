package com.miaomiao.assistant.core

/** 动作发出不代表列表移动；必须等待新快照，失败的真实手势才算边界证据。 */
object ListScrollPolicy {
    const val SETTLE_MS = 1500L
    const val MAX_CONFIRM_MS = 5000L
    enum class Outcome { WAIT, MOVED, RETRY_GESTURE, BOTTOM, REVERSE, TOP_ACTION_FAILED, UNOBSERVABLE }

    data class GestureRange(val top: Int, val bottom: Int)
    data class Item(val index: Int, val top: Int, val bottom: Int)

    /** 只有集合总数和完整可见的行范围能证明一屏装得下；过滤后的聊天数量不能作证。 */
    fun fitsViewport(totalItems: Int, items: List<Item>, top: Int, bottom: Int): Boolean =
        totalItems > 0 && bottom > top && items.size == totalItems &&
            items.map { it.index }.toSet() == (0 until totalItems).toSet() &&
            items.all { it.top >= top && it.bottom > it.top && it.bottom <= bottom }

    /** 同一视口双向都到边界是正常短列表；只暂停手势，仍每轮检查来信。 */
    class IdleViewport {
        private var bottomAnchor = ""
        private var idleAnchor = ""
        private var until = 0L

        fun reset() { bottomAnchor = ""; idleAnchor = ""; until = 0L }
        fun hold(viewport: String, now: Long) {
            idleAnchor = viewport
            until = now + 60_000L
        }
        fun boundary(viewport: String, forward: Boolean, now: Long): Boolean {
            if (forward) { bottomAnchor = viewport; return false }
            val singlePage = viewport.isNotBlank() && bottomAnchor == viewport
            if (singlePage) hold(viewport, now)
            bottomAnchor = ""
            return singlePage
        }
        fun pausesScrolling(viewport: String, now: Long): Boolean {
            if (viewport != idleAnchor) { idleAnchor = ""; until = 0L }
            return viewport.isNotBlank() && viewport == idleAnchor && now < until
        }
    }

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
        if (after.isBlank()) return if (now - issuedAt >= MAX_CONFIRM_MS) Outcome.UNOBSERVABLE else Outcome.WAIT
        if (now - issuedAt < SETTLE_MS) return Outcome.WAIT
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
            if (outcome == Outcome.MOVED || outcome == Outcome.UNOBSERVABLE) {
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
