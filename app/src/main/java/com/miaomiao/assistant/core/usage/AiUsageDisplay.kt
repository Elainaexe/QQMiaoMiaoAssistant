package com.miaomiao.assistant.core.usage

import java.text.NumberFormat
import java.util.Locale

/** Non-persona presentation helpers for usage totals and the home card state. */
object AiUsageDisplay {
    enum class CardState { NORMAL, UNKNOWN, BLOCKED, BROKEN }

    fun cardState(ledgerHealthy: Boolean, blocked: Boolean, unknownUsage: Boolean, priceReady: Boolean, active: Boolean = true): CardState = when {
        !ledgerHealthy -> CardState.BROKEN
        blocked -> CardState.BLOCKED
        unknownUsage || (!priceReady && active) -> CardState.UNKNOWN
        else -> CardState.NORMAL
    }

    fun active(day: AiUsageDay?, serviceReady: Boolean): Boolean =
        serviceReady || day?.let { it.attempts > 0 || it.requests > 0 || it.reserved > 0 || it.unknownUsage > 0 } == true

    fun tokenText(prompt: Long, completion: Long, total: Long): String {
        val sum = if (total > 0) total else prompt + completion
        if (sum <= 0) return ""
        return "输入 ${amount(prompt)} / 输出 ${amount(completion)} / 合计 ${amount(sum)} token"
    }

    private fun amount(value: Long): String = when {
        value >= 100_000_000L -> String.format(Locale.ROOT,"%.2f 亿",value/100_000_000.0)
        value >= 10_000L -> String.format(Locale.ROOT,"%.1f 万",value/10_000.0)
        else -> NumberFormat.getIntegerInstance(Locale.ROOT).format(value)
    }
}
