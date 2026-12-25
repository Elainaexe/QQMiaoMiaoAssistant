package com.miaomiao.assistant.core

/** Only the verified author may supply the first bubble's text mention. */
object GroupMentionReply {
    const val MAX_NAME = 40
    private val leadingMention = Regex("""^[@＠][^@＠\s\u2005，,：:。！？!?]+(?:[\s\u2005，,：:。！？!?]+|$)""")
    private val mistakenMention = Regex("^[＠@](?=(?:我干嘛|我干吗|我做什么|你谁|你干嘛|我有事吗)(?:$|[\\s，。！？,.!?]))")

    data class Outcome(val text: String, val appliedName: String? = null, val skipReason: String? = null)

    fun apply(
        answer: String,
        sender: String?,
        addressedToMe: Boolean,
        selfNames: List<String> = emptyList(),
        maxChars: Int = Int.MAX_VALUE,
        audience: GroupAudience? = null
    ): Outcome {
        val rawSender = sender?.trim().orEmpty()
        val name = GroupSpeakerPolicy.cleanName(rawSender)
        var replyBody = answer.trimStart().replace(mistakenMention, "")
        while (replyBody.startsWith('@') || replyBody.startsWith('＠')) {
            val tail = replyBody.drop(1)
            replyBody = if (name != null && tail.startsWith(name) &&
                (tail.length == name.length || tail[name.length].isWhitespace()))
                tail.drop(name.length).trimStart()
            else leadingMention.find(replyBody)?.let { replyBody.drop(it.value.length).trimStart() }
                ?: replyBody.drop(1).trimStart()
        }
        if (replyBody.isEmpty()) return Outcome("", skipReason = "只有点名没有正文")
        if (audience?.busy == false) return Outcome(replyBody,
            skipReason = "安静群 ${audience.speakers} 人/${audience.messages} 条，不加 @")
        if (!addressedToMe) return Outcome(replyBody, skipReason = "本轮没有点名或 @ 我，不加 @")
        if (name == null || name.length > MAX_NAME) return Outcome(replyBody, skipReason = "发言人为空、无效或超长")
        if ('@' in name || '＠' in name || name == "全体成员")
            return Outcome(replyBody, skipReason = "发言人名称容易误点名")
        val normalizedName = SelfIdentity.normalizeName(name)
        if (selfNames.any { SelfIdentity.normalizeName(it).equals(normalizedName, ignoreCase = true) })
            return Outcome(replyBody, skipReason = "发言人与本账号同名")
        val prefix = "@$name "
        if (maxChars <= prefix.length) return Outcome(replyBody, skipReason = "长度不足以保留完整昵称和正文")
        val body = if (maxChars < Int.MAX_VALUE && prefix.length + replyBody.length > maxChars) {
            val allowed = (maxChars - prefix.length).coerceAtLeast(1)
            val cut = if (replyBody.length > allowed && replyBody[allowed - 1].isHighSurrogate()) allowed - 1 else allowed
            replyBody.take(cut)
        } else replyBody
        if (body.isBlank()) return Outcome("", skipReason = "正文无法完整保留")
        return Outcome(prefix + body, appliedName = name)
    }
}
