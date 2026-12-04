package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.AiTokenUsage

/** Stable reasons for logs and request failures; persona copy belongs in the UI. */
object AiBudgetDiagnostics {
    enum class Stop(val code: String, val description: String) {
        UNPRICED("budget_unpriced", "每日金额上限已启用，但当前模型未填写价格"),
        UNKNOWN("budget_unknown", "今日有未定价请求，费用待确认，金额护栏已暂停 AI"),
        EXHAUSTED("budget_exhausted", "今日费用及待确认预留已达到每日金额上限"),
        RESERVE_LOW("budget_reserve_low", "剩余额度不足以预留本次请求"),
        LEDGER_BROKEN("ledger_broken", "用量账本异常，AI 已暂停，请重建账本"),
        SAVE_FAILED("ledger_save_failed", "用量账本保存失败，AI 已暂停"),
        EXTRA_FEES("budget_extra_fees", "每日金额上限已启用，暂不支持有额外费用的图片、文件、搜索或语音请求");

        val reason: String get() = "$description（$code）"
    }

    fun missingPrice(limit: Long, priceReady: Boolean): Boolean = limit > 0 && !priceReady

    fun block(day: AiUsageDay, limit: Long, priceReady: Boolean): Stop? = when {
        limit == 0L -> null
        missingPrice(limit, priceReady) -> Stop.UNPRICED
        day.unpriced > 0 -> Stop.UNKNOWN
        day.costMicros + day.uncertainMicros + day.reserved >= limit -> Stop.EXHAUSTED
        else -> null
    }

    enum class Action { PRICE, BUDGET, REBUILD }
    data class Warning(val message: String, val action: Action, val allowUnlimited: Boolean)

    fun warning(stop: Stop?): Warning? = when (stop) {
        null -> null
        Stop.UNPRICED -> Warning("限额已开，但当前模型没填价格，这个模型的 AI 请求已暂停喵。先填价格，或把每日上限设为不限。", Action.PRICE, true)
        Stop.UNKNOWN -> Warning("今日有未定价请求，费用仍待确认，AI 已暂停喵。补价不会重算旧账；请先核对服务商账单，再到用量与预算处理。", Action.BUDGET, true)
        Stop.EXHAUSTED -> Warning("今日已结算费用加上待确认和预留已到上限，AI 已暂停喵。可以等待额度释放或次日重置，也可在用量与预算调整上限。", Action.BUDGET, true)
        Stop.RESERVE_LOW -> Warning("剩余额度不够预留这次请求，AI 暂时无法发送喵。请到用量与预算检查费用和上限。", Action.BUDGET, true)
        Stop.LEDGER_BROKEN, Stop.SAVE_FAILED -> Warning("本机用量账本异常，AI 已暂停喵。请先检查存储空间，再备份并重建账本；关闭限额不能修复账本。", Action.REBUILD, false)
        Stop.EXTRA_FEES -> Warning("每日上限已开，图片、文件、搜索和语音请求暂不可用喵。可改用文字，或到用量与预算调整上限。", Action.BUDGET, true)
    }

    fun settlement(cost: Long?, price: AiPriceTable.Price?, usage: AiTokenUsage?, httpCode: Int): String {
        if (cost != null) return "费用=约${AiPriceTable.money(cost)}" +
            if (usage != null && usage.cacheWrite > 0 && (usage.cacheWrite5m == null || usage.cacheWrite1h == null))
                "；缓存写入缺少时长明细，按较高写入价估算" else ""
        if (httpCode == 0) return "费用=未发送；未产生请求费用"
        if (httpCode > 0 && httpCode !in 200..299) return "费用=未结算；HTTP 请求失败，不虚构扣费"
        val detail = when {
            price == null -> "当前模型未定价"
            usage == null -> "服务未返回用量或传输中断"
            else -> AiPriceTable.cacheWriteProblem(price, usage) ?: "输入或输出用量缺失或不一致"
        }
        return "费用=待确认；$detail"
    }
}
