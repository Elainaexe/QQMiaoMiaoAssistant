package com.miaomiao.assistant.core

/** Starts only after a successful send click. A pending operation may still fail or be cancelled. */
class PostSendLeaveGate {
    private var sent = false
    private var idleSince: Long? = null

    val hasSent: Boolean get() = sent

    fun onSent(now: Long) {
        sent = true
        idleSince = now
    }

    /** 返回 true 表示等待结束、可以回列表；调用方负责 reset。 */
    fun ready(busy: Boolean, now: Long, holdMs: Long, pendingIncoming: Boolean = false): Boolean {
        if (busy || pendingIncoming) {
            idleSince = null
            return false
        }
        if (!sent) return false
        val since = idleSince
        if (since == null || now < since) {
            idleSince = now
            return false
        }
        return now - since >= holdMs
    }

    fun reset() {
        sent = false
        idleSince = null
    }
}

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
