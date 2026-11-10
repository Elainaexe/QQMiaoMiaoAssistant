package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig

/** Retained call boundary only; this edition never collects action context or requests proposals. */
@Suppress("UNUSED_PARAMETER")
object ProactiveEngine {
    fun stop() = Unit
    fun noteIncoming() = Unit
    fun record(cfg: AppConfig, chat: String, isGroup: Boolean?, incoming: String, reply: String) = Unit
    fun tick(cfg: AppConfig, userBusy: Boolean) = Unit
    fun executionGuard(cfg: AppConfig, action: ProactivePolicy.Action) =
        ProactivePolicy.GuardResult(false, reason = "本版不提供 AI 主动接管")
}

/** 普通触发共享20分钟冷却；明确请求有独立的有效期与至少1分钟评估间隔。 */
internal object ProactiveSchedule {
    fun due(now: Long, startedAt: Long, lastEvaluatedAt: Long, lastActivityAt: Long,
            evaluatedActivityAt: Long, idleEnabled: Boolean, timerEnabled: Boolean,
            requestAt: Long = 0L, lastRequestEvaluatedAt: Long = 0L): String? {
        if (requestAt > lastRequestEvaluatedAt && requestAt > 0 && now - requestAt in 15_000L..120_000L &&
            now - lastActivityAt >= 15_000L && (lastEvaluatedAt == 0L || now - lastEvaluatedAt >= 60_000L)) return "动作请求"
        if (lastEvaluatedAt > 0 && now - lastEvaluatedAt < 20 * 60_000L) return null
        if (idleEnabled && lastActivityAt > evaluatedActivityAt && now - lastActivityAt >= 5 * 60_000L) return "对话结束"
        if (timerEnabled && now - maxOf(startedAt, lastEvaluatedAt) >= 45 * 60_000L) return "45 分钟兜底"
        return null
    }
}
