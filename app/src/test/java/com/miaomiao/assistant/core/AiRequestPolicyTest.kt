package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiRequestPolicyTest {
    private val length = AiConversationPolicy.lengthPlan("short")
    private fun plan(mode: String, incoming: String = "你好", retry: Boolean = false, compatible: Boolean = false) =
        AiRequestPolicy.plan(AiEndpoint.DEEPSEEK_BASE_URL, "deepseek-chat", mode, "low", incoming, false, retry, length, compatible)

    @Test fun automaticThinkingControlsSimpleAndComplexTurnsDifferently() {
        assertEquals(mapOf("type" to "disabled"), plan("auto").parameters["thinking"])
        val complex = plan("auto", "这件事为什么会发生，我现在应该怎么办")
        assertEquals(mapOf("type" to "enabled"), complex.parameters["thinking"])
        assertFalse(complex.parameters.containsKey("temperature"))
        assertFalse(complex.parameters.containsKey("frequency_penalty"))
        assertFalse(complex.parameters.containsKey("presence_penalty"))
        assertTrue(complex.parameters["max_tokens"] as Int > 2048)
        assertTrue(plan("auto", retry = true).mayReason)
    }

    @Test fun offStaysOffEvenForRewritesAndFollowDoesNotAssumeProviderDefault() {
        assertEquals(mapOf("type" to "disabled"), plan("off", retry = true).parameters["thinking"])
        assertFalse(plan("follow").parameters.containsKey("thinking"))
        assertFalse(plan("follow").controlled)
        assertTrue(plan("follow").mayReason)
        assertTrue(plan("follow").parameters["max_tokens"] as Int > 2048)
    }

    @Test fun unknownProvidersKeepTheirModelAndNeverReceiveGuessedThinkingProtocol() {
        val custom = AiRequestPolicy.plan("https://gateway.example/v1", "some-custom-model", "always", "high", "你好", false, false, length)
        assertEquals("some-custom-model", custom.model)
        assertFalse(custom.parameters.containsKey("thinking"))
        assertFalse(custom.parameters.containsKey("reasoning_effort"))
        assertFalse(custom.controlled)
    }

    @Test fun reasoningModelsGetEnoughBudgetWithoutChangingSelectedModel() {
        val fixed = AiRequestPolicy.plan(AiEndpoint.DEEPSEEK_BASE_URL, "deepseek-reasoner", "off", "high", "你好", false, true, length)
        assertEquals("deepseek-reasoner", fixed.model)
        assertTrue(fixed.mayReason)
        assertFalse(fixed.parameters.containsKey("temperature"))
        assertTrue(fixed.parameters["max_tokens"] as Int > 4096)
    }

    @Test fun compatibilityRequestRemovesAllOptionalControls() {
        val minimal = plan("always", compatible = true)
        assertTrue(minimal.parameters.isEmpty())
        assertFalse(minimal.controlled)
    }

    @Test fun reasoningContentIsNeverReturnedAsTheAnswer() {
        assertEquals("好呀", AiRequestPolicy.reply("好呀", "内部分析", "stop").text)
        val onlyThought = AiRequestPolicy.reply(null, "内部分析", "stop")
        assertNull(onlyThought.text)
        assertTrue(onlyThought.reasoningPresent)
        assertNotNull(onlyThought.problem)
        assertNull(AiRequestPolicy.reply("null", null, "stop").text)
        assertNull(AiRequestPolicy.reply("这是没写完的", "", "length").text)
    }
}
