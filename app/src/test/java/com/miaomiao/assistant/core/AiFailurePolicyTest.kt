package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiFailurePolicyTest {
    @Test fun responseValidationProblemsAreNotReportedAsHttpErrors() {
        assertEquals("没有可发送正文", AiFailurePolicy.reason(200, "没有可发送正文"))
        assertEquals("只返回推理内容，没有可发送正文", AiFailurePolicy.reason(200, "只返回推理内容，没有可发送正文"))
        assertEquals("输出额度用尽，正文可能截断", AiFailurePolicy.reason(200, "输出额度用尽，正文可能截断"))
    }

    @Test fun budgetRequestLimitAndHttpFailuresHaveDistinctMessages() {
        val budget = AiFailurePolicy.reason(-2,AiFailurePolicy.DAILY_BUDGET_EXHAUSTED)
        assertTrue(budget.contains("用量与预算"))
        assertTrue(budget.contains("上限"))
        assertNotEquals(budget,AiFailurePolicy.reason(-2))
        assertFalse(AiFailurePolicy.Failure(-2,AiFailurePolicy.DAILY_BUDGET_EXHAUSTED).permitsFallback)
        assertFalse(AiFailurePolicy.Failure(-4).countsAsServiceFailure)
        assertTrue(AiFailurePolicy.Failure(401).countsAsServiceFailure)
        assertEquals("本轮 AI 请求次数已达上限", AiFailurePolicy.reason(-2))
        assertEquals("密钥无效或未授权", AiFailurePolicy.reason(401))
        assertEquals("AI 服务请求失败", AiFailurePolicy.reason(200))
    }
}
