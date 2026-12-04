package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.usage.AiUsageSession
import java.net.HttpURLConnection
import java.net.URL

/** One explicit paid probe, sharing protocol encoding and the normal budget reservation/settlement hooks. */
class AiConnectionProbe(private val connect: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }) {
    data class Settings(val base: String, val key: String, val model: String)
    data class Result(val code: Int, val protocol: AiEndpoint.Protocol) {
        fun description(): String = when (code) {
            in 200..299 -> "连接成功（HTTP $code）；协议：$protocol。仅验证接口接受请求；若聊天仍失败，可能是模型不支持聊天参数，请在试聊里核对喵。"
            401 -> "密钥无效或未授权（HTTP 401），请检查当前服务的 API 密钥喵。"
            403 -> "没有此模型的访问权限（HTTP 403），请检查服务商授权喵。"
            404 -> "服务地址或模型名不对（HTTP 404），请照服务商后台核对喵。"
            429 -> "请求过多或账户额度不足（HTTP 429），请检查服务商额度喵。"
            else -> "连接测试未通过（HTTP $code），请检查服务地址、模型和服务商状态喵。"
        }
    }

    fun run(settings: Settings, allowed: () -> Boolean,
            reserve: (payload: String, maxOutput: Long) -> AiUsageSession): Result {
        require(allowed()) { "先开启允许连接 AI 服务，再测试喵。" }
        AiEndpoint.connectionProblem(settings.base)?.let { error(it) }
        require(settings.model.isNotBlank()) { "请先填写模型名称喵。" }
        require(!AiEndpoint.requiresKey(settings.base) || settings.key.isNotBlank()) { "请先填写 API 密钥喵。" }
        require(settings.key.trim().all { it.code in 33..126 }) { "API 密钥包含空格、换行或非英文字符，请重新粘贴喵。" }
        val target = AiProtocol.url(settings.base,settings.model)
        val payload = StructuredJson.encode(AiProtocol.body(settings.base, linkedMapOf("model" to settings.model,
            "messages" to listOf(mapOf("role" to "user", "content" to "Hi")), "max_tokens" to 1, "stream" to false)))
        val session = reserve(payload,1)
        var code = 0
        var usage: AiTokenUsage? = null
        var con: HttpURLConnection? = null
        try {
            require(allowed()) { "联网已关闭，测试未发送喵。" }
            val connection = connect(target)
            con = connection
            connection.requestMethod = "POST"; connection.connectTimeout = 8000; connection.readTimeout = 15000
            connection.instanceFollowRedirects = false; connection.doOutput = true
            connection.setRequestProperty("Content-Type","application/json; charset=utf-8")
            AiProtocol.headers(settings.base,settings.key).forEach { (k,v) -> connection.setRequestProperty(k,v) }
            require(allowed()) { "联网已关闭，测试未发送喵。" }
            code = -1
            session.sent()
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            code = connection.responseCode
            if (code in 200..299) {
                // A one-token output will normally be truncated. Accept the HTTP result; settle returned usage anyway.
                runCatching {
                    val raw = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val chars = CharArray(262145); var size = 0
                        while (size < chars.size) { val n = reader.read(chars,size,chars.size-size); if (n < 0) break; size += n }
                        require(size <= 262144); String(chars,0,size)
                    }
                    val normalized = StructuredJson.obj(AiProtocol.Decoder(settings.base).decode(raw))
                    val fields = normalized["usage"] as? Map<*, *>
                    usage = fields?.let { AiTokenUsage.parse(it.entries.associate { e -> e.key.toString() to e.value },
                        (it["prompt_tokens_details"] as? Map<*, *>)?.get("cached_tokens")) }
                }
            }
            return Result(code,AiEndpoint.protocol(settings.base))
        } finally {
            con?.disconnect()
            session.finish(usage,code)
        }
    }
}
