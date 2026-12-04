package com.miaomiao.assistant.chat

import com.miaomiao.assistant.core.usage.AiUsageSession
import com.miaomiao.assistant.core.usage.AiBudgetPolicy
import com.miaomiao.assistant.core.AiTokenUsage
import com.miaomiao.assistant.core.AiProtocol
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.AiRequestPolicy
import com.miaomiao.assistant.core.AiConversationPolicy
import com.miaomiao.assistant.core.StructuredJson
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import java.io.File
import java.util.UUID
import java.net.URI
import java.security.MessageDigest

/** A cancellable, single request stream. Never logs bodies, reasoning, URLs or API keys. */
class DirectChatClient(private val connect: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
    private val budget: ((Settings, String, Long, Boolean) -> AiUsageSession)? = null) {
    data class Settings(val base: String, val key: String, val model: String, val thinking: String, val effort: String)
    @Volatile private var cancelled = false
    @Volatile private var connection: HttpURLConnection? = null
    fun cancel() {
        cancelled = true
        val current = connection ?: return
        // Some HttpURLConnection implementations block while closing a read in progress.
        Thread({ current.disconnect() }, "miaomiao-chat-cancel").apply { isDaemon = true; start() }
    }

    fun run(settings: Settings, messages: List<Pair<String, String>>, allowed: () -> Boolean,
            onChunk: (DirectChatPolicy.Chunk) -> Unit): String = runWithContent(settings, messages, allowed, onChunk = onChunk)

    fun runWithContent(settings: Settings, messages: List<Pair<String, String>>, allowed: () -> Boolean,
            wireMessages: List<Map<String, Any>>? = null, search: Boolean = false, generateTitle: Boolean = false,
            onChunk: (DirectChatPolicy.Chunk) -> Unit): String {
        val startedAt = System.nanoTime()
        fun check() {
            if (cancelled || !allowed()) throw CancellationException()
            if (System.nanoTime() - startedAt > 300_000_000_000L) throw java.net.SocketTimeoutException()
        }
        check()
        val plan = AiRequestPolicy.plan(settings.base, settings.model, settings.thinking, settings.effort,
            messages.last().second, false, false, AiConversationPolicy.LengthPlan("", 4096, 0.7, "long"))
        val body = linkedMapOf<String, Any>("model" to plan.model,
            "messages" to (wireMessages ?: messages.map { mapOf("role" to it.first, "content" to it.second) }), "stream" to true)
        body.putAll(plan.parameters)
        if (budget != null) body["stream_options"] = mapOf("include_usage" to true)
        if (AiEndpoint.isDeepSeek(settings.base) && settings.model in setOf("deepseek-flash", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp", "deepseek-v4-pro")) {
            val requested = (plan.parameters["thinking"] as? Map<*, *>)?.get("type") as? String
            val enabled = requested?.let { it == "enabled" } ?: (settings.thinking != "off")
            body["thinking"] = mapOf("type" to if (enabled) "enabled" else "disabled")
            body.remove("temperature"); body.remove("frequency_penalty"); body.remove("presence_penalty")
            body["max_tokens"] = if (enabled) 12_288 else 8_192
        }
        if (search) {
            require(DirectChatPolicy.flash(settings.base, settings.model)) { "智能搜索需要官方 DeepSeek Flash 模型" }
            body["tools"] = listOf(mapOf("type" to "deepseek_web_search"), mapOf("type" to "deepseek_read_url"))
        }
        if (generateTitle && DirectChatPolicy.flash(settings.base, settings.model)) body["title"] = mapOf("enabled" to true)
        require(plan.model.isNotBlank()) { "请填写所选服务的模型名" }
        val payload = StructuredJson.encode(AiProtocol.body(settings.base, body))
        val decoder = AiProtocol.Decoder(settings.base)
        val session = budget?.invoke(settings, payload, (body["max_tokens"] as? Number)?.toLong() ?: 32768L,
            search || payload.contains("\"file_id\"") || payload.contains("\"image_url\""))
        var usage: AiTokenUsage? = null
        var httpCode = -1
        fun readUsage(raw: String) {
            AiBudgetPolicy.usage(StructuredJson.obj(raw)["usage"] as? Map<*, *>)?.let { usage = it }
        }
        val con = try { connect(AiProtocol.url(settings.base, plan.model, stream = true)) } catch (e: Exception) { session?.finish?.invoke(null,0); throw e }
        connection = con
        try {
            check()
            con.requestMethod = "POST"; con.connectTimeout = 15_000; con.readTimeout = 120_000
            con.instanceFollowRedirects = false // Do not forward a key to a redirected host.
            con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            con.setRequestProperty("Accept", "text/event-stream, application/json")
            AiProtocol.headers(settings.base, settings.key).forEach { (key, value) -> con.setRequestProperty(key, value) }
            session?.sent?.invoke()
            con.outputStream.use { check(); it.write(payload.toByteArray(Charsets.UTF_8)) }
            check()
            val code = con.responseCode
            httpCode = code
            if (code !in 200..299) throw IllegalStateException(DirectChatPolicy.httpError(code))
            var finish: String? = null
            if (con.contentType.orEmpty().contains("application/json", true)) {
                val raw = con.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val chars = CharArray(262_145)
                    var n = 0
                    while (n < chars.size) { check(); val got = reader.read(chars, n, chars.size - n); if (got < 0) break; n += got }
                    require(n <= 262_144) { "服务响应过长" }
                    String(chars, 0, n)
                }
                val normalized = decoder.decode(raw)
                readUsage(normalized)
                val chunk = DirectChatPolicy.chunk(normalized); check(); onChunk(chunk)
                if (AiEndpoint.protocol(settings.base) != AiEndpoint.Protocol.OPENAI_CHAT)
                    require(chunk.finish != null && chunk.finish != "incomplete") { "服务没有返回结束标记，已保留收到的内容" }
                return chunk.finish ?: "stop"
            }
            var done = false
            con.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val data = StringBuilder()
                fun dispatch() {
                    if (data.isEmpty()) return
                    val event = data.toString().trim(); data.setLength(0)
                    if (event == "[DONE]") { done = true; return }
                    val normalized = decoder.decode(event, stream = true)
                    readUsage(normalized)
                    val chunk = DirectChatPolicy.chunk(normalized)
                    check(); onChunk(chunk)
                    if (chunk.finish != null) finish = chunk.finish
                }
                while (!done) {
                    check()
                    val line = reader.readLine() ?: break
                    require(line.length <= 131_072 && data.length + line.length <= 262_144) { "服务响应过长" }
                    if (line.isBlank()) dispatch()
                    else if (line.startsWith("data:")) {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.substring(5).trimStart())
                    }
                }
                check(); dispatch()
            }
            check()
            require(done || finish != null) { "连接提前断开，已保留收到的内容，可重新生成" }
            return finish ?: "stop"
        } finally { connection = null; con.disconnect(); session?.finish?.invoke(usage,httpCode) }
    }

    fun scope(settings: Settings): String = MessageDigest.getInstance("SHA-256")
        .digest((settings.base.trimEnd('/') + "\u0000" + settings.key).toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun upload(settings: Settings, attachment: DirectAttachment, file: File, allowed: () -> Boolean): DirectAttachment {
        fun check() { if (cancelled || !allowed()) throw CancellationException() }
        check()
        val scope = scope(settings)
        require(DirectChatPolicy.flash(settings.base, settings.model)) { "文件读取需要官方 deepseek-flash；请在侧栏设置中选择该模型" }
        if (attachment.remoteId.isNotBlank() && attachment.remoteScope == scope && attachment.expiresAt > System.currentTimeMillis() + 60_000L) return attachment
        require(file.exists() && file.length() > 0) { "附件已丢失，请重新选择" }
        require(DirectChatPolicy.flash(settings.base, settings.model)) { "文件读取需要官方 deepseek-flash；请在侧栏设置中选择该模型" }
        val url = AiEndpoint.completionsUrl(settings.base).removeSuffix("/chat/completions") + "/files"
        val session = budget?.invoke(settings,"",0,true)
        var code = -1
        val con = try { connect(url) } catch (e: Exception) { session?.finish?.invoke(null,0); throw e }
        connection = con
        val boundary = "miaomiao-" + UUID.randomUUID().toString()
        try {
            con.requestMethod = "POST"; con.connectTimeout = 15_000; con.readTimeout = 180_000
            con.instanceFollowRedirects = false; con.doOutput = true; con.setChunkedStreamingMode(32 * 1024)
            con.setRequestProperty("Authorization", "Bearer ${settings.key.trim()}")
            con.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            session?.sent?.invoke()
            con.outputStream.use { out ->
                fun field(name: String, value: String) {
                    out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n").toByteArray())
                }
                // DeepSeek requires purpose before the document payload, and parses it during upload.
                field("purpose", DirectChatPolicy.filePurpose(attachment.name))
                field("expires_after[anchor]", "created_at"); field("expires_after[seconds]", "86400")
                val name = attachment.name.replace(Regex("[\\r\\n\"\\\\]"), "_").take(120)
                out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\nContent-Type: ${attachment.mime}\r\n\r\n").toByteArray())
                file.inputStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) { check(); val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                }
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            check()
            code = con.responseCode
            if (code !in 200..299) throw IllegalStateException(if (code == 400) "文件格式不受支持、文件加密或解析失败，请更换文件" else DirectChatPolicy.httpError(code))
            val raw = con.inputStream.bufferedReader().use { it.readText().also { value -> require(value.length < 65_536) } }
            val obj = StructuredJson.obj(raw)
            val id = obj["id"] as? String ?: error("服务没有返回附件编号")
            require(id.startsWith("file-api-")) { "文件服务返回格式不兼容" }
            val expires = (obj["expires_at"] as? Number)?.toLong()?.times(1000) ?: System.currentTimeMillis() + 86_400_000L
            return attachment.copy(remoteId = id, remoteScope = scope, expiresAt = expires)
        } finally { connection = null; con.disconnect(); session?.finish?.invoke(null,code) }
    }
}
