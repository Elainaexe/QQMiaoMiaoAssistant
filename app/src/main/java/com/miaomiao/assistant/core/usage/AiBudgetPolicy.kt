package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiTokenUsage
import com.miaomiao.assistant.core.StructuredJson

/** Common cost infrastructure. UI never owns accounting, reservations or network decisions. */
object AiBudgetPolicy {
    data class LedgerRecoveryPlan(val backupKey: String?, val removeKeys: List<String>, val emptyJournal: String)
    fun ledgerRecoveryPlan(existing: Map<String,*>, now: Long): LedgerRecoveryPlan {
        val previous = existing.keys.filter { it.startsWith("journal.broken.") }.sortedDescending()
        val raw = existing["journal"]?.toString()
        var suffix = now
        var backup = raw?.let { "journal.broken.$suffix" }
        while (backup != null && backup in existing) { suffix++; backup = "journal.broken.$suffix" }
        return LedgerRecoveryPlan(backup,previous.drop(4),"{\"version\":1,\"days\":[],\"pending\":[]}")
    }
    fun session(cfg: AppConfig, kind: AiUsageKind, base: String, model: String, payload: String,
                maxOutput: Long, extraFees: Boolean = false): AiUsageSession {
        if (extraFees && limit(cfg) > 0) error(AiBudgetDiagnostics.Stop.EXTRA_FEES.reason)
        val result = if (extraFees) meter(cfg).reserve(kind,null,0L,0L)
            else beforeRequest(cfg,kind,base,model,payload.toByteArray(Charsets.UTF_8).size.toLong(),maxOutput)
        val ticket = result.ticket ?: error(result.reason ?: AiBudgetDiagnostics.Stop.RESERVE_LOW.reason)
        return AiUsageSession({ meter(cfg).sent(ticket) }, { usage, code ->
            com.miaomiao.assistant.util.HistoryLog.add("AI用量[${kind.label}]：${usage?.summary() ?: "用量未返回"}；" + afterRequest(cfg,ticket,usage,code))
        })
    }
    private var meter: AiUsageMeter? = null
    @Synchronized fun meter(cfg: AppConfig): AiUsageMeter = meter ?: run {
        val prefs = cfg.applicationContext.getSharedPreferences("ai_usage", 0)
        AiUsageMeter({ prefs.getString("journal", null) }, { prefs.edit().putString("journal", it).commit() }).also { meter = it }
    }
    @Synchronized fun rebuildLedger(cfg: AppConfig): Boolean = runCatching {
        val prefs = cfg.applicationContext.getSharedPreferences("ai_usage",0)
        val all = prefs.all
        val old = all["journal"]?.toString()
        val plan = ledgerRecoveryPlan(all,System.currentTimeMillis())
        val editor = prefs.edit().putString("journal",plan.emptyJournal)
        plan.backupKey?.let { editor.putString(it,old) }
        plan.removeKeys.forEach(editor::remove)
        if (!editor.commit()) return false
        meter = null
        meter(cfg).today()
        true
    }.getOrDefault(false)
    fun ledgerHealthy(cfg: AppConfig): Boolean = runCatching { meter(cfg).today(); true }.getOrDefault(false)
    fun limit(cfg: AppConfig): Long = AiPriceTable.yuanMicros(cfg.aiBudgetYuan) ?: error(AiMoneyCopy.pick(AiMoneyCopy.Scene.LEDGER_BROKEN))
    fun price(cfg: AppConfig, base: String, model: String): AiPriceTable.Price? = runCatching {
        val entry = StructuredJson.obj(cfg.aiPriceTableJson)[AiPriceTable.key(base, model)] as? Map<*, *> ?: return null
        AiPriceTable.readPrice(entry)
    }.getOrNull()
    fun savePrice(cfg: AppConfig, base: String, model: String, price: AiPriceTable.Price?) {
        val values = StructuredJson.obj(cfg.aiPriceTableJson).toMutableMap()
        val key = AiPriceTable.key(base,model)
        if (price == null) values.remove(key) else values[key] = AiPriceTable.priceEntry(price)
        require(values.size <= 100) { "最多保存100组模型价格" }
        cfg.aiPriceTableJson = StructuredJson.encode(values)
    }
    fun beforeRequest(cfg: AppConfig, kind: AiUsageKind, base: String, model: String,
                      promptBytes: Long, maxOutput: Long): AiUsageMeter.Reservation = try {
        val price = price(cfg,base,model)
        val reserve = price?.let { AiPriceTable.reserveMicros(it, promptBytes, maxOutput) } ?: 0L
        meter(cfg).reserve(kind, price, reserve, limit(cfg))
    } catch (_: Exception) { AiUsageMeter.Reservation(reason = AiBudgetDiagnostics.Stop.SAVE_FAILED.reason) }

    fun afterRequest(cfg: AppConfig, ticket: AiUsageMeter.Ticket, usage: AiTokenUsage?, httpCode: Int): String = try {
        val cost = meter(cfg).settle(ticket,usage,httpCode)
        AiBudgetAlerts.check(cfg)
        AiBudgetDiagnostics.settlement(cost, ticket.price, usage, httpCode)
    } catch (_: Exception) { "费用=待确认；${AiBudgetDiagnostics.Stop.SAVE_FAILED.reason}" }

    fun block(cfg: AppConfig, base: String = cfg.aiUsageBase, model: String = cfg.aiUsageModel): AiBudgetDiagnostics.Stop? = try {
        val cap = limit(cfg)
        val d = meter(cfg).today()
        AiBudgetDiagnostics.block(d, cap, price(cfg,base,model) != null)
    } catch (_: Exception) { AiBudgetDiagnostics.Stop.LEDGER_BROKEN }

    fun blockReason(cfg: AppConfig, base: String = cfg.aiUsageBase, model: String = cfg.aiUsageModel): String? =
        block(cfg, base, model)?.reason

    fun summary(cfg: AppConfig): String = try {
        val d = meter(cfg).today(); val cap = limit(cfg)
        val priceReady = price(cfg,cfg.aiUsageBase,cfg.aiUsageModel) != null
        buildString {
            append("今日花费：").append(AiMoneyNoticePolicy.mainValue(d,priceReady))
            if (d.unknownUsage > 0 && d.costMicros > 0) append("\n已结算部分约 ").append(AiPriceTable.money(d.costMicros))
            if (d.unknownUsage > 0) append("（${d.unknownUsage} 次费用待确认，不是白吃喵）")
            if (d.cacheWriteUnpriced > 0) append("\nClaude 缓存写入未定价或明细不完整：${d.cacheWriteUnpriced} 次；补价仅影响后续请求")
            if (d.uncertainMicros + d.reserved > 0) append("\n待确认及预留 ").append(AiPriceTable.money(d.uncertainMicros + d.reserved))
            AiUsageDisplay.tokenText(d.prompt,d.completion,d.total).takeIf { it.isNotBlank() }?.let { append("\n用量：").append(it) }
            if (d.total > 0) {
                if (d.cacheUnknown > 0) append("\n缓存命中未知，按未命中价估（${d.cacheUnknown} 次缺少缓存明细）")
                else if (d.prompt > 0) append("\n缓存命中 ${d.cacheHit * 100 / d.prompt}%")
            }
            append(if (cap == 0L) "\n每日金额上限：不限，本鱼随你吃喵" else if (d.unpriced > 0) "\n每日上限 ${AiPriceTable.money(cap)} · 剩余待确认喵" else "\n每日上限 ${AiPriceTable.money(cap)} · 剩余 ${AiPriceTable.money((cap-d.costMicros-d.uncertainMicros-d.reserved).coerceAtLeast(0))}")
            if (cap > 0) append(" · 已占用 ${((d.costMicros+d.uncertainMicros+d.reserved).coerceAtMost(cap) * 100 / cap)}%")
            append("\n${d.requests} 次成功 / ${d.attempts} 次尝试")
            if (!priceReady) append("\n当前模型没填价格，本鱼算不出钱，去「用量与预算」补一口喵")
        }
    } catch (_: Exception) { AiMoneyCopy.pick(AiMoneyCopy.Scene.LEDGER_BROKEN) }

    fun usage(raw: Map<*, *>?): AiTokenUsage? {
        if (raw == null) return null
        return AiTokenUsage.parse(raw.entries.associate { it.key.toString() to it.value },
            (raw["prompt_tokens_details"] as? Map<*, *>)?.get("cached_tokens"))
    }
}
