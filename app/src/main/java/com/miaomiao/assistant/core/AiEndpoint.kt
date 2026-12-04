package com.miaomiao.assistant.core

import java.net.URI

object AiEndpoint {
    const val DEEPSEEK_BASE_URL = "https://api.deepseek.com"
    const val DEEPSEEK_DEFAULT_MODEL = "deepseek-flash"

    enum class Provider { DEEPSEEK, OPENAI, ANTHROPIC, GEMINI, MOONSHOT, DASHSCOPE, ZHIPU, VOLC, OPENROUTER, XAI, SILICONFLOW, LOCAL, CUSTOM }
    enum class Protocol { OPENAI_CHAT, ANTHROPIC_MESSAGES, GEMINI_CONTENT }

    fun providerOf(input: String): Provider = when (runCatching { URI(input.trim()).host?.lowercase(java.util.Locale.ROOT) }.getOrNull()) {
        "api.deepseek.com" -> Provider.DEEPSEEK
        "api.openai.com" -> Provider.OPENAI
        "api.anthropic.com" -> Provider.ANTHROPIC
        "generativelanguage.googleapis.com" -> Provider.GEMINI
        "api.moonshot.cn", "api.moonshot.ai" -> Provider.MOONSHOT
        "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com" -> Provider.DASHSCOPE
        "open.bigmodel.cn" -> Provider.ZHIPU
        "ark.cn-beijing.volces.com", "ark.cn-shanghai.volces.com" -> Provider.VOLC
        "openrouter.ai" -> Provider.OPENROUTER
        "api.x.ai" -> Provider.XAI
        "api.siliconflow.cn", "api.siliconflow.com" -> Provider.SILICONFLOW
        "localhost", "127.0.0.1", "[::1]" -> Provider.LOCAL
        else -> Provider.CUSTOM
    }

    fun protocol(input: String): Protocol = when (providerOf(input)) {
        Provider.ANTHROPIC -> Protocol.ANTHROPIC_MESSAGES
        Provider.GEMINI -> {
            val path = runCatching { URI(input.trim()).path.orEmpty().trimEnd('/') }.getOrDefault("")
            if (path.endsWith("/openai") || path.endsWith("/chat/completions")) Protocol.OPENAI_CHAT else Protocol.GEMINI_CONTENT
        }
        else -> Protocol.OPENAI_CHAT // Never guess a gateway's native protocol from its model name.
    }

    fun requiresKey(input: String): Boolean = providerOf(input) !in setOf(Provider.LOCAL, Provider.CUSTOM)

    fun usesCompletionBudget(base: String, model: String): Boolean = providerOf(base) == Provider.OPENAI &&
        Regex("(?:o[134](?:-|$)|gpt-5(?:[.-]|$)).*").matches(model)

    fun connectionProblem(input: String): String? = runCatching {
        val uri = URI(input.trim())
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null)
        if (uri.scheme == "http" && providerOf(input) != Provider.LOCAL) "此连接请使用 HTTPS；电脑上的本地模型需配置局域网 HTTPS 地址，localhost 指手机自身喵。" else null
    }.getOrElse { "AI 服务地址格式不正确，请填写完整 HTTPS 地址喵。" }

    fun completionsUrl(input: String): String {
        val uri = URI(input.trim())
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() && uri.userInfo == null)
        val supplied = uri.path.orEmpty().trimEnd('/')
        val path = if (supplied.isNotEmpty()) supplied else when (providerOf(input)) {
            Provider.OPENAI, Provider.MOONSHOT, Provider.XAI, Provider.SILICONFLOW -> "/v1"
            Provider.DASHSCOPE -> "/compatible-mode/v1"
            Provider.ZHIPU -> "/api/paas/v4"
            Provider.VOLC -> "/api/v3"
            Provider.OPENROUTER -> "/api/v1"
            else -> if (uri.port in setOf(11434, 1234)) "/v1" else ""
        }
        val finalPath = if (path.endsWith("/chat/completions")) path else "$path/chat/completions"
        return URI(uri.scheme, uri.userInfo, uri.host, uri.port, finalPath, null, null).toString()
    }

    fun isDeepSeek(input: String): Boolean =
        runCatching { URI(input.trim()).host.equals("api.deepseek.com", ignoreCase = true) }
            .getOrDefault(false)

    fun modelName(baseUrl: String, configured: String): String {
        val model = configured.trim()
        return if (isDeepSeek(baseUrl) && (model.isBlank() || model == "gpt-4o-mini")) {
            DEEPSEEK_DEFAULT_MODEL
        } else model.ifBlank { defaultModel(baseUrl) }
    }

    fun defaultModel(baseUrl: String): String =
        if (baseUrl.isBlank() || isDeepSeek(baseUrl)) DEEPSEEK_DEFAULT_MODEL else when (providerOf(baseUrl)) {
            Provider.OPENAI, Provider.CUSTOM, Provider.LOCAL -> "gpt-4o-mini"
            else -> "" // Native/vendor model names must be supplied, never silently pick a paid model.
        }

    /** Upgrade only the old official default; preserve custom providers and explicit other models. */
    fun migrateLegacyDefault(baseUrl: String, configured: String): String =
        if ((baseUrl.isBlank() || isDeepSeek(baseUrl)) && configured.trim() in setOf("", "deepseek-chat", "gpt-4o-mini"))
            DEEPSEEK_DEFAULT_MODEL else configured
}
