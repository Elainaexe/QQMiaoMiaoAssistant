package com.miaomiao.assistant.core

/** Wait for the next page sample after sending before navigating away from a conversation. */
class ReplyHandoffPolicy {
    private var quietSince: Long? = null

    fun canLeave(busy: Boolean, pendingIncoming: Boolean, now: Long): Boolean {
        if (busy || pendingIncoming) {
            quietSince = null
            return false
        }
        val since = quietSince
        if (since == null || now < since) {
            quietSince = now
            return false
        }
        return now - since >= 1_500L
    }

    fun reset() { quietSince = null }

    companion object {
        fun cooldownRemainingMs(lastReplyAt: Long?, cooldownSec: Int, now: Long): Long {
            if (lastReplyAt == null || now < lastReplyAt) return 0L
            return (cooldownSec.coerceAtLeast(0).toLong() * 1_000L - (now - lastReplyAt)).coerceAtLeast(0L)
        }
    }
}
