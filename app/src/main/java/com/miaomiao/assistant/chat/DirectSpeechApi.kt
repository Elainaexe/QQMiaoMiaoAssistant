package com.miaomiao.assistant.chat

import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.StructuredJson
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.CancellationException

/** Speech recognition only. The returned text is edited locally before an explicit send. */
class DirectSpeechApi(private val connect: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
    private val budget: (() -> com.miaomiao.assistant.core.usage.AiUsageSession)? = null) {
    @Volatile private var cancelled = false
    @Volatile private var connection: HttpURLConnection? = null

    fun cancel() {
        cancelled = true
        val current = connection ?: return
        Thread({ current.disconnect() }, "miaomiao-asr-cancel").apply { isDaemon = true; start() }
    }

    fun transcribe(settings: DirectChatClient.Settings, file: File, allowed: () -> Boolean): String {
        fun check() { if (cancelled || !allowed()) throw CancellationException() }
        check()
        require(AiEndpoint.isDeepSeek(settings.base)) { "语音转文字需要官方 DeepSeek 服务" }
        require(settings.key.isNotBlank()) { "请先填写 DeepSeek API 密钥" }
        require(file.isFile && file.length() in 45L..8_388_608L) { "录音为空或超过大小限制，请重新录音" }
        val boundary = "miaomiao-asr-" + UUID.randomUUID().toString()
        val prefix = ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n" +
            "Content-Type: audio/wav\r\n\r\n").toByteArray()
        val suffix = "\r\n--$boundary--\r\n".toByteArray()
        val session = budget?.invoke()
        var code = -1
        val con = try { connect("https://api.deepseek.com/v1/tools/asr") } catch (e: Exception) { session?.finish?.invoke(null,0); throw e }
        connection = con
        try {
            check()
            con.requestMethod = "POST"; con.connectTimeout = 15_000; con.readTimeout = 120_000
            con.instanceFollowRedirects = false; con.doOutput = true
            con.setRequestProperty("Authorization", "Bearer ${settings.key.trim()}")
            con.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            con.setFixedLengthStreamingMode(prefix.size.toLong() + file.length() + suffix.size)
            session?.sent?.invoke()
            con.outputStream.use { out ->
                out.write(prefix)
                file.inputStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) { check(); val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                }
                out.write(suffix)
            }
            check()
            code = con.responseCode
            if (code !in 200..299) error(when (code) {
                400 -> "录音格式不受支持，请重新录音"
                413 -> "录音太大，请缩短后重试"
                408, 504 -> "语音识别超时，请重试"
                else -> DirectChatPolicy.httpError(code)
            })
            val raw = con.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val text = StringBuilder(); val buffer = CharArray(4096)
                while (true) {
                    check(); val n = reader.read(buffer); if (n < 0) break
                    require(text.length + n <= 65_536) { "语音识别结果过长" }
                    text.append(buffer, 0, n)
                }
                text.toString()
            }
            check()
            return (StructuredJson.obj(raw)["text"] as? String).orEmpty().trim().ifBlank { error("未识别到说话内容，请重试") }
        } finally { connection = null; con.disconnect(); session?.finish?.invoke(null,code) }
    }
}
