package com.miaomiao.assistant.core

import java.net.URI

/** 只记成功响应是否暴露推理字段，不据此断言服务内部有没有思考。 */
class AiReasoningEvidence(private val ttlMs: Long = 30 * 60_000L) {
    private data class Entry(val reasoning: Boolean, val at: Long)
    private val entries = LinkedHashMap<String, Entry>()

    private fun key(base: String, model: String): String? = runCatching {
        val uri = URI(AiEndpoint.completionsUrl(base))
        // 路径也参与隔离；不包含密钥、userinfo 或 query，不写日志。
        "${uri.scheme.lowercase()}://${uri.host.lowercase()}:${uri.port}${uri.path}|${model.trim()}"
    }.getOrNull()

    @Synchronized fun observed(base: String, model: String, now: Long): Boolean? {
        val key = key(base, model) ?: return null
        val entry = entries[key] ?: return null
        if (now - entry.at !in 0..ttlMs) {
            entries.remove(key)
            return null
        }
        return entry.reasoning
    }

    @Synchronized fun record(base: String, model: String, reasoning: Boolean, now: Long) {
        val key = key(base, model) ?: return
        // 同一有效窗口里曾见推理，就不让下一次缺字段将它误降级；过期后重新观察。
        val seen = observed(base, model, now) == true || reasoning
        entries.remove(key)
        entries[key] = Entry(seen, now)
        while (entries.size > 32) entries.remove(entries.keys.first())
    }
}
