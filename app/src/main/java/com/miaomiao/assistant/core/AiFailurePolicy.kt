package com.miaomiao.assistant.core

/** Converts provider status and response validation into distinct user-facing causes. */
object AiFailurePolicy {
    const val DAILY_BUDGET_EXHAUSTED = "daily_token_budget_exhausted"

    data class Failure(val code: Int, val problem: String? = null) {
        val reason: String get() = reason(code, problem)
        val permitsFallback: Boolean get() = problem != DAILY_BUDGET_EXHAUSTED && code != 402 && code != -4
        val countsAsServiceFailure: Boolean get() = permitsFallback
    }

    fun reason(code: Int, problem: String? = null): String {
        if (problem == DAILY_BUDGET_EXHAUSTED)
            return "今日这碗饭吃完啦，可在「AI 服务 → 用量与预算」调高上限，或者明天再喂本鱼喵"
        if (!problem.isNullOrBlank()) return problem
        return when (code) {
            404 -> "服务地址或模型不存在，请检查当前厂商的地址与模型名"
            403 -> "当前密钥无权使用此模型，请检查服务商权限"
            401 -> "密钥无效或未授权"
            402 -> "账户余额不足"
            429 -> "请求太频繁，稍后再试"
            -2 -> "本轮 AI 请求次数已达上限"
            -1 -> "连不上 AI 服务（网络不通或地址写错）"
            else -> "AI 服务请求失败"
        }
    }
}
