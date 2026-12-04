package com.miaomiao.assistant.core

import java.net.URI
import java.net.URLEncoder

/** Wire adapters share the existing reply, streaming and budget pipelines. No SDK or key-bearing URLs. */
object AiProtocol {
    fun url(base: String, model: String, stream: Boolean = false): String {
        val protocol = AiEndpoint.protocol(base)
        if (protocol == AiEndpoint.Protocol.OPENAI_CHAT) return AiEndpoint.completionsUrl(base)
        val uri = URI(base.trim())
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null)
        val path = uri.path.orEmpty().trimEnd('/')
        if (protocol == AiEndpoint.Protocol.ANTHROPIC_MESSAGES) {
            val target = when { path.endsWith("/messages") -> path; path.isEmpty() -> "/v1/messages"; else -> "$path/messages" }
            return URI(uri.scheme, null, uri.host, uri.port, target, null, null).toASCIIString()
        }
        require(model.isNotBlank()) { "请填写 Gemini 模型名" }
        val prefix = when { "/models/" in path -> path.substringBefore("/models/"); path.isEmpty() -> "/v1beta"; else -> path }
        val origin = URI(uri.scheme, null, uri.host, uri.port, prefix, null, null).toASCIIString()
        val encoded = URLEncoder.encode(model.removePrefix("models/"), "UTF-8").replace("+", "%20")
        return "$origin/models/$encoded:" + if (stream) "streamGenerateContent?alt=sse" else "generateContent"
    }

    fun headers(base: String, key: String): Map<String, String> = when (AiEndpoint.protocol(base)) {
        AiEndpoint.Protocol.ANTHROPIC_MESSAGES -> mapOf("x-api-key" to key.trim(), "anthropic-version" to "2023-06-01")
        AiEndpoint.Protocol.GEMINI_CONTENT -> mapOf("x-goog-api-key" to key.trim())
        else -> if (key.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${key.trim()}")
    }

    /** Text only on native protocols; don't silently discard unsupported attachments or tools. */
    fun body(base: String, source: Map<String, Any?>): Map<String, Any?> {
        val protocol = AiEndpoint.protocol(base)
        if (protocol == AiEndpoint.Protocol.OPENAI_CHAT) {
            val model = source["model"] as? String ?: ""
            if (AiEndpoint.usesCompletionBudget(base, model)) {
                return source.toMutableMap().apply {
                    remove("max_tokens")?.let { put("max_completion_tokens", it) }
                    remove("temperature"); remove("frequency_penalty"); remove("presence_penalty")
                }
            }
            return source
        }
        require(source["tools"] == null) { "当前厂商未接入这些工具" }
        val messages = (source["messages"] as? List<*>)?.map {
            val message = it as? Map<*, *> ?: error("消息格式不兼容")
            val content = message["content"] as? String ?: error("当前厂商仅支持文字对话，附件请使用 DeepSeek 官方模型")
            (message["role"] as? String ?: "user") to content
        }.orEmpty()
        val system = messages.filter { it.first == "system" }.joinToString("\n\n") { it.second }
        val turns = messages.filter { it.first != "system" }
        val max = (source["max_tokens"] as? Number)?.toInt() ?: 4096
        val thinking = source["thinking"] as? Map<*, *>
        if (protocol == AiEndpoint.Protocol.ANTHROPIC_MESSAGES) return linkedMapOf<String, Any?>(
            "model" to source["model"], "max_tokens" to max,
            "messages" to turns.map { mapOf("role" to it.first, "content" to it.second) }
        ).apply {
            if (system.isNotEmpty()) put("system", system)
            if (source["stream"] == true) put("stream", true)
            if (thinking != null) put("thinking", thinking)
            // Extended thinking requires the service's sampling defaults.
            if (thinking?.get("type") != "enabled") source["temperature"]?.let { put("temperature", it) }
        }
        return linkedMapOf<String, Any?>("contents" to turns.map {
            mapOf("role" to if (it.first == "assistant") "model" else "user", "parts" to listOf(mapOf("text" to it.second)))
        }, "generationConfig" to linkedMapOf<String, Any?>("maxOutputTokens" to max).apply {
            source["temperature"]?.let { put("temperature", it) }
            (source["gemini_thinking"] as? Map<*, *>)?.let { put("thinkingConfig", it) }
        }).apply {
            if (system.isNotEmpty()) put("systemInstruction", mapOf("parts" to listOf(mapOf("text" to system))))
        }
    }

    /** Stateful only for one Anthropic stream: start input usage + cumulative final output usage. */
    class Decoder(private val base: String) {
        private val anthropicUsage = linkedMapOf<String, Any?>()
        private var geminiFinished = false
        fun decode(raw: String, stream: Boolean = false): String {
            val protocol = AiEndpoint.protocol(base)
            if (protocol == AiEndpoint.Protocol.OPENAI_CHAT) return raw
            val obj = StructuredJson.obj(raw)
            require(obj["error"] == null && obj["type"] != "error") { "服务返回生成错误" }
            return StructuredJson.encode(if (protocol == AiEndpoint.Protocol.ANTHROPIC_MESSAGES) anthropic(obj, stream) else gemini(obj, stream))
        }

        private fun anthropic(obj: Map<String, Any?>, stream: Boolean): Map<String, Any?> {
            var text = ""
            var reasoning = ""
            var finish: String? = null
            val rawUsage = if (!stream) obj["usage"] as? Map<*, *> else when (obj["type"]) {
                "message_start" -> (obj["message"] as? Map<*, *>)?.get("usage") as? Map<*, *>
                "message_delta" -> obj["usage"] as? Map<*, *>
                else -> null
            }
            rawUsage?.forEach { (k, v) ->
                // message_start's output=0 is provisional. A disconnect must retain its reservation.
                if (!stream || obj["type"] != "message_start" || k != "output_tokens") anthropicUsage[k.toString()] = v
            }
            fun block(block: Map<*, *>?) {
                when (block?.get("type")) {
                    "text", "text_delta" -> text += block["text"] as? String ?: ""
                    "thinking", "thinking_delta" -> reasoning += block["thinking"] as? String ?: ""
                }
            }
            if (stream) {
                if (obj["type"] == "content_block_delta") block(obj["delta"] as? Map<*, *>)
                if (obj["type"] == "content_block_start") block(obj["content_block"] as? Map<*, *>)
                if (obj["type"] == "message_delta") finish = stop((obj["delta"] as? Map<*, *>)?.get("stop_reason") as? String)
            } else {
                (obj["content"] as? List<*>)?.forEach { block(it as? Map<*, *>) }
                finish = stop(obj["stop_reason"] as? String)
            }
            val input = count(anthropicUsage["input_tokens"])
            val output = count(anthropicUsage["output_tokens"])
            val hit = count(anthropicUsage["cache_read_input_tokens"]) ?: 0L
            val creation = count(anthropicUsage["cache_creation_input_tokens"]) ?: 0L
            val creationDetails = anthropicUsage["cache_creation"] as? Map<*, *>
            val five = count(creationDetails?.get("ephemeral_5m_input_tokens"))
            val hour = count(creationDetails?.get("ephemeral_1h_input_tokens"))
            val prompt = input?.let { sum(it, hit, creation) }
            val usage = if (rawUsage == null) null else mapOf(
                "prompt_tokens" to prompt, "completion_tokens" to output,
                "total_tokens" to if (prompt != null && output != null) sum(prompt, output) else null,
                "prompt_cache_hit_tokens" to hit, "prompt_cache_miss_tokens" to prompt?.minus(hit),
                "cache_write_tokens" to creation,
                "cache_write_5m_tokens" to five, "cache_write_1h_tokens" to hour,
                "cost_unavailable" to (creationDetails != null && (five == null || hour == null || sum(five, hour) != creation))
            )
            return normalized(text, reasoning, finish ?: if (stream) null else "incomplete", usage)
        }

        private fun gemini(obj: Map<String, Any?>, stream: Boolean): Map<String, Any?> {
            val candidate = (obj["candidates"] as? List<*>)?.firstOrNull() as? Map<*, *>
            val parts = ((candidate?.get("content") as? Map<*, *>)?.get("parts") as? List<*>)?.mapNotNull { it as? Map<*, *> }.orEmpty()
            val text = parts.filter { it["thought"] != true }.joinToString("") { it["text"] as? String ?: "" }
            val reasoning = parts.filter { it["thought"] == true }.joinToString("") { it["text"] as? String ?: "" }
            val u = obj["usageMetadata"] as? Map<*, *>
            val input = count(u?.get("promptTokenCount"))
            val candidates = count(u?.get("candidatesTokenCount"))
            val thoughts = count(u?.get("thoughtsTokenCount")) ?: 0L
            val reason = candidate?.get("finishReason") as? String
            if (reason != null) geminiFinished = true
            val output = if (stream && !geminiFinished) null else candidates?.let { sum(it, thoughts) }
            val hit = count(u?.get("cachedContentTokenCount"))
            val usage = u?.let { mapOf("prompt_tokens" to input, "completion_tokens" to output,
                "total_tokens" to count(it["totalTokenCount"]), "prompt_cache_hit_tokens" to hit) }
            val finish = if (parts.any { it["functionCall"] != null }) "content_filter"
                else when (reason) { null -> null; "STOP" -> "stop"; "MAX_TOKENS" -> "length"; else -> "content_filter" }
            require(obj["promptFeedback"] == null || candidate != null) { "服务未返回可用回复，请检查模型或内容限制" }
            return normalized(text, reasoning, finish ?: if (stream) null else "incomplete", usage)
        }

        private fun normalized(text: String, reasoning: String, finish: String?, usage: Map<String, Any?>?) =
            linkedMapOf<String, Any?>("choices" to listOf(mapOf("message" to mapOf("content" to text, "reasoning_content" to reasoning),
                "finish_reason" to finish))).apply { if (usage != null) put("usage", usage) }

        private fun stop(value: String?): String? = when (value) {
            null -> null
            "end_turn", "stop_sequence" -> "stop"
            "max_tokens" -> "length"
            else -> "content_filter" // Tool calls/refusals are not completed assistant text.
        }
        private fun count(value: Any?): Long? = (value as? Number)?.toLong()?.takeIf { it >= 0 }
        private fun sum(vararg values: Long): Long? = runCatching { values.fold(0L, Math::addExact) }.getOrNull()
    }
}
