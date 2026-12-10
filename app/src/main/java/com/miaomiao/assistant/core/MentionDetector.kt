package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

object MentionDetector {
    private val confirmedNames = LinkedHashMap<String, String>()
    private val zeroWidth = Regex("[\\u200B-\\u200D\\uFEFF\\u2060]")
    private val inlineName = Regex("[@＠]([^\\s\\u2005\\u00a0@＠]+)(?=[\\s\\u2005\\u00a0]|$)")
    private val mentionToken = Regex("(?<![A-Za-z0-9._%+\\-])[@＠][\\t \\u2005\\u00a0]*[^\\s\\u2005\\u00a0@＠，。！？、,:：;；!?]+")

    private fun stripZeroWidth(value: String): String = value.replace(zeroWidth, "")

    /** Intent analysis only: account/display names are addressing metadata, not teasing or insults. */
    fun withoutInlineMentions(text: String): String = mentionToken.replace(text, " ")

    /** Only call after QQ's badge/native navigation has identified this actual bubble. */
    @Synchronized fun confirmForChat(chat: String, incoming: String): String? {
        val name = singleRecipient(incoming) ?: return null
        val key = ReplyIdentity.normalizeChat(chat).ifEmpty { chat }
        confirmedNames[key] = name
        while (confirmedNames.size > 50) confirmedNames.remove(confirmedNames.keys.first())
        return name
    }

    fun recipients(incoming: String): List<String> = inlineName.findAll(unquoted(incoming.replace(zeroWidth, " ")))
        .mapNotNull { GroupSpeakerPolicy.cleanName(it.groupValues[1]) }.filter { it != "全体成员" }.distinct().toList()

    fun singleRecipient(incoming: String): String? = recipients(incoming).singleOrNull()

    @Synchronized fun nicknameForChat(chat: String, configured: String): String =
        stripZeroWidth(configured).trim().ifEmpty {
            val key = ReplyIdentity.normalizeChat(chat).ifEmpty { chat }
            confirmedNames[key].orEmpty()
        }

    fun mentionsInChat(text: String, chat: String, configured: String): Boolean =
        mentionsMe(text, nicknameForChat(chat, configured))

    @Synchronized fun clearConfirmedNames() { confirmedNames.clear() }

    private fun unquoted(text: String): String = text.replace(Regex("[「『“\"][^」』”\"]*[」』”\"]"), "")
        .lineSequence().filterNot { it.trimStart().startsWith('>') }.joinToString("\n")

    /** A list badge belongs to the previewed message, not whichever newer bubble we happen to read. */
    fun forMessage(incoming: String, listPreview: String, listEvidence: String, nickname: String): Boolean {
        if (mentionsMe(incoming, nickname)) return true
        return listOf(listPreview, listEvidence).any { value ->
            hasEvidence(value, nickname) && GroupMentionPolicy.matches(
                GroupSpeakerPolicy.preview(value)?.body ?: value.trim().removePrefix("[有人@我]").trim(), incoming)
        }
    }
    fun mentionsMe(text: String, nickname: String): Boolean {
        val name = stripZeroWidth(nickname).trim()
        if (name.isEmpty() || name == "全体成员") return false
        val body = unquoted(text.replace(zeroWidth, " "))
        val suffix = "(?:[^\\S\\r\\n]|[\\u2005\\u00a0]|$|[，。！？、,:：;；!?])"
        return Regex("[@＠][^\\S\\r\\n]*${Regex.escape(name)}$suffix", RegexOption.IGNORE_CASE)
            .containsMatchIn(body)
    }

    /** QQ's conversation list uses this marker when the current account was mentioned. */
    fun hasEvidence(text: String, nickname: String): Boolean {
        if (Regex("@\\s*全体成员", RegexOption.IGNORE_CASE).containsMatchIn(text) &&
            !mentionsMe(text, nickname)
        ) return false
        return text.contains("[有人@我]", ignoreCase = true) || mentionsMe(text, nickname)
    }

    /** Only use visible incoming bubbles when the list gave us a positive unread count. */
    fun hasRecentIncomingEvidence(
        unreadCount: Int,
        bubbles: List<UnreadMessageSelector.Bubble>,
        screenWidth: Int,
        nickname: String
    ): Boolean {
        if (unreadCount <= 0 || screenWidth <= 0) return false
        val limit = unreadCount.coerceAtMost(5)
        return bubbles.asSequence()
            .filter { it.left >= 0 && it.left < screenWidth * 0.45f && it.right > it.left }
            .sortedBy { it.top }
            .toList()
            .takeLast(limit)
            .any { hasEvidence(it.text, nickname) }
    }
}
