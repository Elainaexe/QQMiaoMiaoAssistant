package com.miaomiao.assistant.core

/** Pure filtering rules used before a live accessibility node is clicked. */
object RowEligibility {
    data class Input(
        val name: String,
        val isBadRow: Boolean,
        val channelVerdict: Verdict?,
        val scopeVerdict: Verdict?,
        val neverSkipped: Boolean,
        val isCooling: Boolean = false
    )

    fun rejectReason(input: Input): String? = when {
        input.isBadRow -> "失败行"
        input.scopeVerdict != null && !input.neverSkipped -> "范围"
        input.channelVerdict != null && !input.neverSkipped -> "频道"
        input.isCooling -> "冷却"
        else -> null
    }

    fun isUsable(input: Input): Boolean = rejectReason(input) == null

    /** A notification is subject to the same scope checks as every other candidate. */
    fun isNotificationCandidate(input: Input): Boolean = isUsable(input)
}
