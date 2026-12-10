package com.miaomiao.assistant.core

/** Account evidence stays in its chat: QQ group cards can differ from the account nickname. */
object SelfIdentity {
    private val zeroWidth = Regex("[\\u200B-\\u200D\\uFEFF\\u2060]")
    fun normalizeName(raw: String): String = raw.replace(zeroWidth, "").trim()

    data class Resolution(val primaryName: String, val source: String, val allNames: List<String>)

    fun names(configuredNickname: String, chat: String, persona: PersonaProvider.AiPersona,
              aliases: List<String> = emptyList(), visibleSpeakers: Collection<String> = emptyList()): Resolution {
        val primary = MentionDetector.nicknameForChat(chat, configuredNickname)
        val learned = MentionDetector.nicknameForChat(chat, "")
        val source = when {
            configuredNickname.isNotBlank() -> "配置昵称"
            primary.isNotBlank() -> "QQ@证据（本群）"
            else -> "人格或设置别名（未确认账号名）"
        }
        val speakers = visibleSpeakers.map(::normalizeName).toSet()
        val fallback = if (persona.id == "bigfish") listOf("肥肥的鱼", "肥肥鱼") else emptyList()
        val aliasNames = (listOf(persona.name, persona.selfName) + aliases + fallback)
            .map(::normalizeName).filter { it.length >= 2 && it !in speakers }
        return Resolution(primary, source, (listOf(primary, learned).filter { it.isNotBlank() } + aliasNames).distinct())
    }

    fun isMe(text: String, names: List<String>): Boolean = names.any { MentionDetector.mentionsMe(text, it) }
}
