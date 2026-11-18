package com.miaomiao.assistant.core

/** 固定备用文字不假装是 AI 生成，也不混入改写人格的尾巴。 */
object FallbackReplyText {
    const val DEFAULT = "在听呢\n嗯嗯，我在\n怎么啦\n稍等，我看看\n好，我知道了"
    private const val LEGACY_DEFAULT = "喵~ 在听呢\n嗯嗯，我在呀\n主人怎么啦\n喵呜~ 别闹啦\n嗷~ 好嘛好嘛"

    private fun lines(value: String): List<String> = value.lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** 仅替换旧版内置默认池，用户填写的其它文案保持原样。 */
    fun normalizeConfigured(value: String): String =
        if (lines(value) == lines(LEGACY_DEFAULT)) DEFAULT else value

    fun replies(configured: String): List<String> =
        lines(normalizeConfigured(configured)).ifEmpty { lines(DEFAULT) }
}
