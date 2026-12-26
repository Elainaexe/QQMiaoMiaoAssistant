package com.miaomiao.assistant.core

/** 群 AI 的消息级参与判断。只跳过明确占位或收尾，不用“字少”代替意图判断。 */
object AiGroupParticipation {
    data class Decision(val allowed: Boolean, val reason: String = "")
    private val acknowledgements = setOf("嗯", "嗯嗯", "哦", "哦哦", "好", "好的", "收到", "确实", "哈哈", "哈哈哈", "喵", "喵呜")
    private val mediaOnly = Regex("^(?:(?:(?:表情)?\\[(?:图片|表情|动画表情|语音|视频|文件)(?:[:：][^\\]]*)?\\]|表情\\[[^\\]\\r\\n]*\\])\\s*)+$")

    internal fun body(value: String): String = value.trim().removePrefix("[有人@我]").trimStart()
        .replace(Regex("^(?:[@＠][^@＠\\s]+[\\s\\u2005]+)+"), "").trim()

    fun isMediaOnly(value: String): Boolean = mediaOnly.matches(body(value))

    fun decide(incoming: String, isGroup: Boolean?, mentioned: Boolean): Decision {
        if (isGroup != true) return Decision(true)
        val text = body(incoming)
        if (mediaOnly.matches(text)) return Decision(false, "只有媒体占位，看不到内容，不猜图接话")
        if (MessageDescriptionParser.isAutomaticReceipt(text)) return Decision(false, "系统回执，不是聊天正文")
        // 被 @ 时的表情和短句可能是在直接回应，不能像背景聊天一样跳过。
        if (mentioned) return Decision(true)
        // 问号、数字、单字请求和普通短评价仍可能有实质含义，不按长度一刀切。
        if (Regex("[？?]|救命|帮忙|🆘|SOS", RegexOption.IGNORE_CASE).containsMatchIn(text)) return Decision(true)
        if (text in acknowledgements) return Decision(false, "未 @ 的简短附和或收尾，这轮不接话")
        if (text.codePoints().noneMatch { Character.isLetterOrDigit(it) } && text.isNotEmpty())
            return Decision(false, "未 @ 的纯表情或装饰，不另起话题")
        if (text.startsWith('/') && !text.contains(' ')) return Decision(false, "其他机器人的独立命令，不抢答")
        return Decision(true)
    }
}
