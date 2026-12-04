package com.miaomiao.assistant.chat

import com.miaomiao.assistant.core.AiTokenUsage
import com.miaomiao.assistant.core.StructuredJson
import com.miaomiao.assistant.core.usage.AiUsageSession
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

class NativeProviderClientTest {
    private val messages = listOf("system" to "系统规则", "user" to "你好")

    private fun runNative(base: String, model: String, response: String, stream: Boolean,
                          verify: (DirectChatClientTest.Request, String, List<DirectChatPolicy.Chunk>, AiTokenUsage?) -> Unit) {
        val request = AtomicReference<DirectChatClientTest.Request>()
        val target = AtomicReference<String>()
        var usage: AiTokenUsage? = null
        DirectChatClientTest.LocalServer { incoming, out ->
            request.set(incoming)
            val type = if (stream) "text/event-stream" else "application/json"
            out.write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(response.toByteArray(Charsets.UTF_8)); out.flush()
        }.use { server ->
            val client = DirectChatClient(connect = { url ->
                target.set(url)
                val remote = java.net.URI(url)
                URL("http://127.0.0.1:${server.port}${remote.rawPath}" + (remote.rawQuery?.let { "?$it" } ?: "")).openConnection() as HttpURLConnection
            }, budget = { _, _, _, _ -> AiUsageSession({}, { u, _ -> usage = u }) })
            val chunks = mutableListOf<DirectChatPolicy.Chunk>()
            assertEquals("stop", client.run(DirectChatClient.Settings(base, "native-key", model, "follow", "low"), messages, { true }, chunks::add))
            verify(request.get(), target.get(), chunks, usage)
        }
    }

    @Test fun claudeUsesNativeHeadersBodyAndSseWhileSettlingCumulativeUsage() {
        val response = """data: {"type":"message_start","message":{"usage":{"input_tokens":12,"output_tokens":0,"cache_read_input_tokens":3}}}

data: {"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"想想"}}

data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"你好喵"}}

data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":5}}

data: {"type":"message_stop"}

"""
        runNative("https://api.anthropic.com", "claude-sonnet-4-5", response, true) { request, target, chunks, usage ->
            assertEquals("https://api.anthropic.com/v1/messages", target)
            assertEquals("native-key", request.headers["x-api-key"]); assertNull(request.headers["authorization"])
            assertEquals("2023-06-01", request.headers["anthropic-version"])
            val body = StructuredJson.obj(request.body)
            assertEquals("系统规则", body["system"]); assertEquals(1, (body["messages"] as List<*>).size)
            assertEquals("你好喵", chunks.joinToString("") { it.content }); assertEquals("想想", chunks.joinToString("") { it.reasoning })
            assertEquals(15L, usage?.prompt); assertEquals(5L, usage?.completion)
        }
    }

    @Test fun geminiUsesNativeUrlAndSseAndIncludesThinkingTokensInSettlement() {
        val response = """data: {"candidates":[{"content":{"parts":[{"thought":true,"text":"想想"}]}}]}

data: {"candidates":[{"content":{"parts":[{"text":"你好喵"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":20,"candidatesTokenCount":5,"thoughtsTokenCount":10,"cachedContentTokenCount":3,"totalTokenCount":35}}

"""
        runNative("https://generativelanguage.googleapis.com", "gemini-2.5-flash", response, true) { request, target, chunks, usage ->
            assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse", target)
            assertEquals("native-key", request.headers["x-goog-api-key"]); assertNull(request.headers["authorization"])
            val body = StructuredJson.obj(request.body)
            assertNotNull(body["systemInstruction"]); assertNotNull(body["contents"]); assertFalse(body.containsKey("messages"))
            assertEquals("你好喵", chunks.joinToString("") { it.content }); assertEquals("想想", chunks.joinToString("") { it.reasoning })
            assertEquals(20L, usage?.prompt); assertEquals(15L, usage?.completion)
        }
    }

    @Test fun nativeJsonFallbackUsesSameReplyAndBudgetDecoder() {
        runNative("https://api.anthropic.com", "claude-sonnet-4-5",
            """{"content":[{"type":"thinking","thinking":"推理"},{"type":"text","text":"正文"}],"stop_reason":"end_turn","usage":{"input_tokens":4,"output_tokens":9}}""", false) { _, _, chunks, usage ->
            assertEquals("正文", chunks.single().content); assertEquals("推理", chunks.single().reasoning)
            assertEquals(4L, usage?.prompt); assertEquals(9L, usage?.completion)
        }
    }

    @Test fun nativeStreamDisconnectRetainsUnknownOutputInsteadOfChargingStartZero() {
        var usage: AiTokenUsage? = null
        DirectChatClientTest.LocalServer { _, out ->
            out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
            out.write("data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":12,\"output_tokens\":0}}}\n\n".toByteArray())
        }.use { server ->
            val client = DirectChatClient(connect = { URL("http://127.0.0.1:${server.port}/v1/messages").openConnection() as HttpURLConnection },
                budget = { _, _, _, _ -> AiUsageSession({}, { u, _ -> usage = u }) })
            assertTrue(runCatching { client.run(DirectChatClient.Settings("https://api.anthropic.com", "test", "claude-sonnet-4-5", "follow", "low"), messages, { true }) {} }.isFailure)
            assertEquals(12L, usage?.prompt); assertNull(usage?.completion)
        }
    }

    @Test fun nativeJsonWithoutAnEndMarkerIsNotMarkedComplete() {
        val failure = runCatching {
            runNative("https://api.anthropic.com", "claude-sonnet-4-5",
                """{"content":[{"type":"text","text":"半截正文"}],"usage":{"input_tokens":4,"output_tokens":9}}""", false) { _, _, _, _ -> }
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure?.message.orEmpty().contains("结束标记"))
    }
}
