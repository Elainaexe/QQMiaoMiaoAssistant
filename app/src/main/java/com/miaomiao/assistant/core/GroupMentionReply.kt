package com.miaomiao.assistant.core

/** Prepends a manual "@sender " prefix to the first reply bubble when the turn addressed this assistant. */
object GroupMentionReply {
    const val MAX_NAME = 40

    data class Outcome(val text: String, val appliedName: String? = null, val skipReason: String? = null)

    fun apply(
        answer: String,
        sender: String?,
        addressedToMe: Boolean,
        selfNames: List<String> = emptyList(),
        maxChars: Int = Int.MAX_VALUE
    ): Outcome {
        if (!addressedToMe) return Outcome(answer, skipReason = "非点名或@我消息")
        val rawSender = sender?.trim().orEmpty()
        if (rawSender.isEmpty()) return Outcome(answer, skipReason = "发言人为空")
        if (rawSender.contains('\n') || rawSender.contains('\r')) return Outcome(answer, skipReason = "发言人含换行")
        val name = GroupSpeakerPolicy.cleanName(rawSender)
            ?: return Outcome(answer, skipReason = "发言人无效或超长")
        if (name.length > MAX_NAME) return Outcome(answer, skipReason = "发言人超过 $MAX_NAME 字")
        val normalizedName = SelfIdentity.normalizeName(name)
        if (selfNames.any { SelfIdentity.normalizeName(it).equals(normalizedName, ignoreCase = true) }) {
            return Outcome(answer, skipReason = "发言人与本账号同名")
        }
        val trimmed = answer.trimStart()
        if (trimmed.isBlank()) return Outcome(answer, skipReason = "正文为空")
        if (MentionDetector.mentionsMe(trimmed, name) && (trimmed.startsWith("@$name") || trimmed.startsWith("＠$name"))) {
            return Outcome(answer, skipReason = "正文已含@前缀")
        }
        val prefix = "@$name "
        if (maxChars <= prefix.length) return Outcome(answer, skipReason = "长度不足以保留完整昵称和正文")
        val body = if (maxChars < Int.MAX_VALUE && prefix.length + trimmed.length > maxChars) {
            val allowed = (maxChars - prefix.length).coerceAtLeast(1)
            val cut = if (trimmed.length > allowed && trimmed[allowed - 1].isHighSurrogate()) allowed - 1 else allowed
            trimmed.take(cut)
        } else trimmed
        return Outcome(prefix + body, appliedName = name)
    }
}
