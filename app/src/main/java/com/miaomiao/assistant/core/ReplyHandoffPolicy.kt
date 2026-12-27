package com.miaomiao.assistant.core

/** 发送真正结束后固定等待一小段时间再回列表；这段时间里新来信只保留，不打断离场。 */
class PostSendLeaveGate {
    private var busySeen = false
    private var idleSince: Long? = null

    val hasSeenBusy: Boolean get() = busySeen

    /** 返回 true 表示等待结束、可以回列表；调用方负责 reset。 */
    fun ready(busy: Boolean, now: Long, holdMs: Long): Boolean {
        if (busy) {
            busySeen = true
            idleSince = null
            return false
        }
        if (!busySeen) return false
        val since = idleSince
        if (since == null || now < since) {
            idleSince = now
            return false
        }
        return now - since >= holdMs
    }

    fun reset() {
        busySeen = false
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
