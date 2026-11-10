package com.miaomiao.assistant.core

import java.net.URI

object AiEndpoint {
    const val DEEPSEEK_BASE_URL = "https://api.deepseek.com"
    const val DEEPSEEK_CHAT_MODEL = "deepseek-chat"

    fun completionsUrl(input: String): String {
        val uri = URI(input.trim())
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank())
        val path = uri.path.orEmpty().trimEnd('/')
        val finalPath = if (path.endsWith("/chat/completions")) path else "$path/chat/completions"
        return URI(uri.scheme, uri.userInfo, uri.host, uri.port, finalPath, null, null).toString()
    }

    fun isDeepSeek(input: String): Boolean =
        runCatching { URI(input.trim()).host.equals("api.deepseek.com", ignoreCase = true) }
            .getOrDefault(false)

    fun modelName(baseUrl: String, configured: String): String {
        val model = configured.trim()
        return if (isDeepSeek(baseUrl) && (model.isBlank() || model == "gpt-4o-mini")) {
            DEEPSEEK_CHAT_MODEL
        } else model.ifBlank { "gpt-4o-mini" }
    }
}
