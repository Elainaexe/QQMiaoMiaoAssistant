package com.miaomiao.assistant.core

/** The source selected by the reply decision layer. */
enum class ReplySource { RULE, AI, FALLBACK, NONE }

data class ReplyInput(
    val ruleMatched: Boolean,
    val scopeOk: Boolean = true,
    val cooldownOk: Boolean = true,
    val aiReady: Boolean = false,
    val aiReason: String? = null,
    val aiHardBlockReason: String? = null,
    val aiCostBlockReason: String? = null,
    val aiBudgetOk: Boolean = true,
    val aiCircuitOpen: Boolean = false,
    val fallbackEnabled: Boolean = false,
    val fallbackForced: Boolean = false,
    val mode: Int = 0,
    /** 群聊规则和固定备用话术是否通过名单/@ 策略。私聊和未启用联动时为 true。 */
    val groupRulesAllowed: Boolean = true,
    val groupRulesReason: String? = null
)

data class ReplyPlan(val source: ReplySource, val reason: String)

/** Pure selection logic shared by foreground, notification and standby paths. */
object ReplyPipeline {
    fun decide(input: ReplyInput): ReplyPlan {
        if (!input.scopeOk) return ReplyPlan(ReplySource.NONE, "这个会话不在回复范围里")
        if (!input.cooldownOk) return ReplyPlan(ReplySource.NONE, "刚回过，先歇一会儿")
        if (input.mode == ReplyModePolicy.OFF) return ReplyPlan(ReplySource.NONE, "全部关闭")
        if (input.mode == ReplyModePolicy.AI_ONLY) {
            val blocked = input.aiCostBlockReason ?: input.aiHardBlockReason ?: when {
                !input.aiReady -> input.aiReason ?: "AI 未配置或网络未允许"
                !input.aiBudgetOk -> "AI 用量已到上限"
                input.aiCircuitOpen -> "AI 连续失败，暂时不用 AI"
                else -> null
            }
            return if (blocked == null) ReplyPlan(ReplySource.AI, "回复来源=AI；只用 AI")
                else ReplyPlan(ReplySource.NONE, "$blocked；本条不回，未回落规则或备用话术")
        }
        if (input.mode >= 2 && input.aiCostBlockReason != null) {
            return if (input.ruleMatched && input.groupRulesAllowed) ReplyPlan(ReplySource.RULE, "AI 这碗饭见底，规则照样回喵")
                else ReplyPlan(ReplySource.NONE, input.aiCostBlockReason)
        }
        if (input.mode >= 2 && input.aiHardBlockReason != null &&
            (input.mode == 3 || !input.ruleMatched || !input.groupRulesAllowed))
            return ReplyPlan(ReplySource.NONE, input.aiHardBlockReason)
        if (input.mode == 3 && input.aiReady && input.aiBudgetOk && !input.aiCircuitOpen) {
            return ReplyPlan(ReplySource.AI, "按你的设置先问 AI")
        }
        // AI 优先只是“有条件地优先”。AI 未配置、熔断或限额后，已经命中的规则仍应保留，
        // 但群聊额外策略可以明确禁止规则越过白名单/@ 闸门。
        if (input.ruleMatched) {
            if (!input.groupRulesAllowed) {
                if (input.mode >= 2 && input.aiReady && input.aiBudgetOk && !input.aiCircuitOpen) {
                    return ReplyPlan(ReplySource.AI, "群聊里不让用回复规则，改用 AI")
                }
                return ReplyPlan(ReplySource.NONE, input.groupRulesReason ?: "群聊里不让用回复规则")
            }
            return ReplyPlan(
                ReplySource.RULE,
                if (input.mode == 3) "AI 用不了，改用规则" else "匹配到规则了"
            )
        }
        if (input.mode >= 2 && input.aiReady && input.aiBudgetOk && !input.aiCircuitOpen) {
            return ReplyPlan(ReplySource.AI, "没有匹配到规则，交给 AI 回")
        }
        // 名单或 @ 拒绝不能降级成固定备用文字；有没有匹配规则都一样。
        if (!input.groupRulesAllowed) {
            return ReplyPlan(ReplySource.NONE, input.groupRulesReason ?: "群聊策略不允许规则与备用话术")
        }
        // 0/1 都是仅规则；未命中时不应伪装成“兜底已开启”。
        if (input.fallbackEnabled && (input.mode >= 2 || input.fallbackForced)) {
            return ReplyPlan(ReplySource.FALLBACK, "规则和 AI 都用不上，发的是备用话")
        }
        return ReplyPlan(ReplySource.NONE, when {
            input.aiReason != null -> input.aiReason
            input.aiCircuitOpen -> "AI 连续失败，暂时不用 AI"
            !input.aiBudgetOk -> "AI 用量已到上限"
            else -> "没有匹配到规则"
        })
    }
}
