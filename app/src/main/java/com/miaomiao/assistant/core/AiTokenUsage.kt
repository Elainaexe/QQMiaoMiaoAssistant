package com.miaomiao.assistant.core

/** 服务未给的数值保持未知，不能把缺字段误报成零命中。 */
data class AiTokenUsage(val prompt: Long? = null, val completion: Long? = null, val total: Long? = null,
                        val cacheHit: Long? = null, val cacheMiss: Long? = null, val costUnavailable: Boolean = false,
                        val cacheWrite: Long = 0, val cacheWrite5m: Long? = null, val cacheWrite1h: Long? = null) {
    fun summary(): String = "用量=输入${prompt ?: "未返回"}/输出${completion ?: "未返回"}/合计${total ?: "未返回"}；" +
        "缓存=命中${cacheHit ?: "未返回"}/未命中${cacheMiss ?: "未返回"}" +
        if (cacheWrite > 0) "；缓存写入=$cacheWrite（5分钟=${cacheWrite5m ?: "未知"}/1小时=${cacheWrite1h ?: "未知"}）" else ""

    companion object {
        private fun token(value: Any?): Long? = value?.toString()?.toLongOrNull()?.takeIf { it >= 0 }
        fun parse(usage: Map<String, Any?>, cachedDetails: Any? = null): AiTokenUsage = AiTokenUsage(
            token(usage["prompt_tokens"]), token(usage["completion_tokens"]), token(usage["total_tokens"]),
            token(usage["prompt_cache_hit_tokens"]) ?: token(cachedDetails), token(usage["prompt_cache_miss_tokens"]),
            usage["cost_unavailable"] == true, token(usage["cache_write_tokens"]) ?: 0,
            token(usage["cache_write_5m_tokens"]), token(usage["cache_write_1h_tokens"]))
    }
}
