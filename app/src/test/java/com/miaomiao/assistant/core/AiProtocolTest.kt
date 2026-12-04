package com.miaomiao.assistant.core

import com.miaomiao.assistant.chat.DirectChatPolicy
import com.miaomiao.assistant.core.usage.AiBudgetPolicy
import com.miaomiao.assistant.core.usage.AiPriceTable
import com.miaomiao.assistant.core.usage.AiUsageKind
import com.miaomiao.assistant.core.usage.AiUsageMeter
import org.junit.Assert.*
import org.junit.Test

class AiProtocolTest {
    private val claude = "https://api.anthropic.com"
    private val gemini = "https://generativelanguage.googleapis.com"
    private fun source(model: String = "test") = mapOf("model" to model, "messages" to listOf(
        mapOf("role" to "system", "content" to "规则"), mapOf("role" to "user", "content" to "你好"),
        mapOf("role" to "assistant", "content" to "你好呀"), mapOf("role" to "user", "content" to "继续")),
        "max_tokens" to 1500, "frequency_penalty" to 0.35, "stream" to true,
        "stream_options" to mapOf("include_usage" to true))
    private fun usage(raw: String) = AiBudgetPolicy.usage(StructuredJson.obj(raw)["usage"] as? Map<*, *>)!!

    @Test fun knownVendorRootsChooseCorrectChatPathsWhileCustomPathsRemainIntact() {
        for ((base, path) in mapOf("api.openai.com" to "/v1", "api.moonshot.cn" to "/v1",
            "dashscope.aliyuncs.com" to "/compatible-mode/v1", "open.bigmodel.cn" to "/api/paas/v4",
            "ark.cn-beijing.volces.com" to "/api/v3", "openrouter.ai" to "/api/v1", "api.x.ai" to "/v1",
            "api.siliconflow.cn" to "/v1")) {
            assertEquals("https://$base$path/chat/completions", AiEndpoint.completionsUrl("https://$base"))
            if (base != "api.openai.com") {
                val plan = AiRequestPolicy.plan("https://$base", "configured-model", "follow", "low", "你好", false, false, AiConversationPolicy.lengthPlan("short"))
                assertEquals("configured-model", plan.model)
                assertNotNull(plan.parameters["max_tokens"])
                assertFalse(plan.parameters.containsKey("temperature"))
                assertFalse(plan.parameters.containsKey("frequency_penalty"))
                assertFalse(plan.parameters.containsKey("presence_penalty"))
            }
        }
        assertEquals("https://gateway.test/custom/chat/completions", AiEndpoint.completionsUrl("https://gateway.test/custom/"))
        assertEquals("http://127.0.0.1:11434/v1/chat/completions", AiEndpoint.completionsUrl("http://127.0.0.1:11434"))
        assertEquals(AiEndpoint.Protocol.OPENAI_CHAT, AiEndpoint.protocol("https://api.anthropic.com.gateway.test"))
        assertEquals("", AiEndpoint.defaultModel(claude))
        assertEquals("", AiEndpoint.defaultModel(gemini))
    }

    @Test fun nativeUrlsAndHeadersNeverPutKeysInQueryOrSendBearerToNativeEndpoints() {
        assertEquals("$claude/v1/messages", AiProtocol.url(claude, "claude-sonnet-4-5"))
        assertEquals("$claude/v1/messages", AiProtocol.url("$claude/v1/messages", "x"))
        assertEquals("$gemini/v1beta/models/gemini-2.5-flash:generateContent", AiProtocol.url(gemini, "models/gemini-2.5-flash"))
        assertEquals("$gemini/v1beta/models/a%2Fb%20c:streamGenerateContent?alt=sse", AiProtocol.url(gemini, "a/b c", true))
        assertEquals("test", AiProtocol.headers(claude, " test ")["x-api-key"])
        assertEquals("2023-06-01", AiProtocol.headers(claude, "test")["anthropic-version"])
        assertFalse(AiProtocol.headers(claude, "test").containsKey("Authorization"))
        assertEquals(mapOf("x-goog-api-key" to "test"), AiProtocol.headers(gemini, "test"))
        assertEquals("$gemini/v1beta/openai/chat/completions", AiProtocol.url("$gemini/v1beta/openai", "gemini-2.5-flash"))
        assertEquals(mapOf("Authorization" to "Bearer test"), AiProtocol.headers("$gemini/v1beta/openai", "test"))
        assertTrue(runCatching { AiProtocol.url("https://secret@api.anthropic.com", "x") }.isFailure)
    }

    @Test fun claudeBodyExtractsSystemRequiresOutputBudgetAndStripsOpenAiFields() {
        val body = AiProtocol.body(claude, source())
        assertEquals("规则", body["system"])
        assertEquals(3, (body["messages"] as List<*>).size)
        assertEquals(1500, body["max_tokens"])
        assertEquals(true, body["stream"])
        assertFalse(body.containsKey("frequency_penalty")); assertFalse(body.containsKey("stream_options"))
        assertEquals(4096, AiProtocol.body(claude, source().minus("max_tokens"))["max_tokens"])
    }

    @Test fun geminiBodyMapsRolesSystemAndGenerationConfig() {
        val body = AiProtocol.body(gemini, source())
        assertNotNull(body["systemInstruction"])
        assertEquals("model", ((body["contents"] as List<*>)[1] as Map<*, *>)["role"])
        assertEquals(1500, (body["generationConfig"] as Map<*, *>)["maxOutputTokens"])
        assertFalse(body.containsKey("model")); assertFalse(body.containsKey("stream"))
    }

    @Test fun nativeAdaptersRejectAttachmentsRatherThanSilentlyDroppingThem() {
        val bad = source().toMutableMap().apply { put("messages", listOf(mapOf("role" to "user", "content" to listOf(mapOf("type" to "image_url"))))) }
        assertTrue(runCatching { AiProtocol.body(claude, bad) }.isFailure)
        assertTrue(runCatching { AiProtocol.body(gemini, bad) }.isFailure)
    }

    @Test fun claudeResponseSeparatesThoughtsConcatenatesTextAndMapsCacheInclusiveInput() {
        val raw = AiProtocol.Decoder(claude).decode("""{"content":[{"type":"thinking","thinking":"秘密"},{"type":"text","text":"你好"},{"type":"text","text":"喵"}],"stop_reason":"end_turn","usage":{"input_tokens":10,"output_tokens":5,"cache_read_input_tokens":20}}""")
        val chunk = DirectChatPolicy.chunk(raw)
        assertEquals("你好喵", chunk.content); assertEquals("秘密", chunk.reasoning); assertEquals("stop", chunk.finish)
        assertEquals(30L, usage(raw).prompt); assertEquals(20L, usage(raw).cacheHit)
        assertEquals(10L, usage(raw).cacheMiss); assertEquals(35L, usage(raw).total)
        assertEquals(60L, AiPriceTable.costMicros(AiPriceTable.Price("1","2","4"), usage(raw)))
    }

    @Test fun claudeCacheCreationRetainsTokensButMoneyRemainsUnconfirmed() {
        val u = usage(AiProtocol.Decoder(claude).decode("""{"content":[],"usage":{"input_tokens":10,"output_tokens":5,"cache_read_input_tokens":20,"cache_creation_input_tokens":8}}"""))
        assertEquals(38L, u.prompt); assertEquals(8L,u.cacheWrite); assertFalse(u.costUnavailable)
        assertNull(AiPriceTable.costMicros(AiPriceTable.Price("1","2","4"), u))
        var journal: String? = null
        val meter = AiUsageMeter({ journal }, { journal = it; true })
        val ticket = meter.reserve(AiUsageKind.DIRECT_CHAT, AiPriceTable.Price("1","2","4"), 1000, 5000).ticket!!
        meter.sent(ticket); assertNull(meter.settle(ticket, u, 200))
        assertEquals(1000L, meter.today().uncertainMicros); assertEquals(1L, meter.today().unknownUsage)
    }

    @Test fun claudeStreamCombinesInputAndFinalOutputWithoutCountingStartZeroAsSettled() {
        val decoder = AiProtocol.Decoder(claude)
        val start = decoder.decode("""{"type":"message_start","message":{"usage":{"input_tokens":12,"output_tokens":0,"cache_read_input_tokens":3}}}""", true)
        assertEquals(15L, usage(start).prompt); assertNull(usage(start).completion)
        assertEquals("想", DirectChatPolicy.chunk(decoder.decode("""{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"想"}}""", true)).reasoning)
        val end = decoder.decode("""{"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":7}}""", true)
        assertEquals(15L, usage(end).prompt); assertEquals(7L, usage(end).completion)
        assertEquals("length", DirectChatPolicy.chunk(end).finish)
    }

    @Test fun geminiCountsThoughtTokensAsOutputAndNeverSendsThemAsReply() {
        val raw = AiProtocol.Decoder(gemini).decode("""{"candidates":[{"content":{"parts":[{"thought":true,"text":"推理"},{"text":"回答"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":100,"candidatesTokenCount":10,"thoughtsTokenCount":30,"cachedContentTokenCount":25,"totalTokenCount":140}}""")
        assertEquals("回答", DirectChatPolicy.chunk(raw).content); assertEquals("推理", DirectChatPolicy.chunk(raw).reasoning)
        assertEquals(40L, usage(raw).completion); assertEquals(25L, usage(raw).cacheHit)
        assertEquals(335L, AiPriceTable.costMicros(AiPriceTable.Price("1","2","4"), usage(raw)))
    }

    @Test fun geminiPartialStreamUsageStaysUnconfirmedAndFinalUsageIsCumulative() {
        val decoder = AiProtocol.Decoder(gemini)
        val partial = decoder.decode("""{"candidates":[{"content":{"parts":[{"text":"一"}]}}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":1}}""", true)
        assertNull(usage(partial).completion)
        val end = decoder.decode("""{"candidates":[{"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":2}}""", true)
        assertEquals(7L, usage(end).completion); assertEquals("stop", DirectChatPolicy.chunk(end).finish)
    }

    @Test fun unsupportedFinishesAndServiceErrorsCannotBecomeSuccessfulQqReplies() {
        val blocked = AiProtocol.Decoder(gemini).decode("""{"candidates":[{"content":{"parts":[{"text":"半句"}]},"finishReason":"SAFETY"}]}""")
        val chunk = DirectChatPolicy.chunk(blocked)
        assertNull(AiRequestPolicy.reply(chunk.content, chunk.reasoning, chunk.finish).text)
        for ((base, raw) in listOf(
            claude to """{"content":[{"type":"text","text":"半句"}]}""",
            gemini to """{"candidates":[{"content":{"parts":[{"text":"半句"}]}}]}"""
        )) {
            val partial = DirectChatPolicy.chunk(AiProtocol.Decoder(base).decode(raw))
            assertEquals("incomplete", partial.finish)
            assertNull(AiRequestPolicy.reply(partial.content, partial.reasoning, partial.finish).text)
        }
        assertTrue(runCatching { AiProtocol.Decoder(claude).decode("""{"type":"error","error":{"message":"secret"}}""") }.exceptionOrNull()?.message?.contains("secret") == false)
    }

    @Test fun thinkingUsesOnlyKnownModelControlsAndBudgetAlwaysExceedsClaudeThinking() {
        val length = AiConversationPolicy.lengthPlan("short")
        val plan = AiRequestPolicy.plan(claude, "claude-sonnet-4-5", "always", "high", "你好", false, false, length)
        assertTrue(plan.controlled)
        val body = AiProtocol.body(claude, source(plan.model) + plan.parameters)
        assertTrue((body["max_tokens"] as Int) > ((body["thinking"] as Map<*, *>)["budget_tokens"] as Int))
        assertFalse(body.containsKey("temperature"))
        assertFalse(AiRequestPolicy.supportsThinking(claude, "claude-unknown"))
        assertFalse(AiRequestPolicy.supportsThinking(gemini, "gemini-2.5-pro")) // Cannot disable its required thinking.
        val flash = AiRequestPolicy.plan(gemini, "gemini-2.5-flash", "off", "low", "你好", false, false, length)
        assertEquals(0, ((AiProtocol.body(gemini, source() + flash.parameters)["generationConfig"] as Map<*, *>)["thinkingConfig"] as Map<*, *>)["thinkingBudget"])
    }

    @Test fun officialOpenAiReasoningModelsUseCompletionBudgetWhileGatewayRemainsUntouched() {
        for (model in listOf("gpt-5-mini", "gpt-5.1", "gpt-5.2", "o3-mini", "o4-mini")) {
            val body = AiProtocol.body("https://api.openai.com", source(model))
            assertEquals(1500, body["max_completion_tokens"]); assertFalse(body.containsKey("max_tokens"))
            assertFalse(body.containsKey("frequency_penalty"))
            val plan = AiRequestPolicy.plan("https://api.openai.com", model, "follow", "low", "你好", false, false, AiConversationPolicy.lengthPlan("short"))
            assertTrue(plan.mayReason); assertFalse(plan.parameters.containsKey("temperature"))
            assertTrue((plan.parameters["max_tokens"] as Int) > 2048)
        }
        assertEquals(source("gpt-5-mini"), AiProtocol.body("https://gateway.test/v1", source("gpt-5-mini")))
    }

    @Test fun localPhoneEndpointsAreDistinctFromLanHttpThatAndroidWouldReject() {
        assertNull(AiEndpoint.connectionProblem("http://127.0.0.1:11434"))
        assertNotNull(AiEndpoint.connectionProblem("http://192.168.1.20:11434"))
        assertNull(AiEndpoint.connectionProblem("https://model.home/v1"))
    }
}
