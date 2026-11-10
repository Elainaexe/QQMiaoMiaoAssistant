package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiReasoningEvidenceTest {
    private val official = AiEndpoint.DEEPSEEK_BASE_URL
    private val length = AiConversationPolicy.lengthPlan("short")
    private fun plan(evidence: Boolean?, mode: String = "follow") =
        AiRequestPolicy.plan(official, "deepseek-chat", mode, "low", "你好", false, false, length, observedReasoning = evidence)

    @Test fun followingANonReasoningResponseRestoresSamplingAndTextBudget() {
        val result = plan(false)
        assertFalse(result.mayReason)
        assertEquals(length.maxTokens, result.parameters["max_tokens"])
        assertEquals(length.temperature, result.parameters["temperature"])
        assertTrue(result.parameters.containsKey("frequency_penalty"))
        assertTrue(result.parameters.containsKey("presence_penalty"))
        assertFalse(result.parameters.containsKey("thinking"))
    }

    @Test fun actualReasoningAndExplicitEnableStillReserveEnoughSpace() {
        assertTrue(plan(true).mayReason)
        assertTrue(plan(null).mayReason) // 未知时只做一次保守预算，不断言服务默认行为。
        assertTrue(plan(false, "always").mayReason)
        assertFalse(plan(true, "off").mayReason)
        assertFalse(plan(true).parameters.containsKey("temperature"))
    }

    @Test fun evidenceIsIsolatedByEndpointPathHostAndModelAndExpires() {
        val evidence = AiReasoningEvidence(1000)
        evidence.record(official, "deepseek-chat", false, 100)
        assertEquals(false, evidence.observed(official + "/chat/completions", "deepseek-chat", 200))
        assertNull(evidence.observed(official + "/v1", "deepseek-chat", 200))
        assertNull(evidence.observed("https://gateway.example", "deepseek-chat", 200))
        assertNull(evidence.observed(official, "deepseek-reasoner", 200))
        assertNull(evidence.observed(official, "deepseek-chat", 1101))
    }

    @Test fun missingReasoningOnOneReplyCannotEraseRecentPositiveEvidence() {
        val evidence = AiReasoningEvidence(1000)
        evidence.record(official, "deepseek-chat", true, 100)
        evidence.record(official, "deepseek-chat", false, 200)
        assertEquals(true, evidence.observed(official, "deepseek-chat", 300))
        evidence.record(official, "deepseek-chat", false, 1500)
        assertEquals(false, evidence.observed(official, "deepseek-chat", 1501))
    }

    @Test fun unknownGatewayDoesNotReceiveGuessedControlsEvenAfterPositiveEvidence() {
        val plan = AiRequestPolicy.plan("https://gateway.example/v1", "custom", "always", "high", "你好", false, false, length, observedReasoning = true)
        assertTrue(plan.mayReason)
        assertFalse(plan.controlled)
        assertFalse(plan.parameters.containsKey("thinking"))
        assertFalse(plan.parameters.containsKey("reasoning_effort"))
    }
}
