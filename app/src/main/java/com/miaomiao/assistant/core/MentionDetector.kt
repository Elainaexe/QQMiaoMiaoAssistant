package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

object MentionDetector {
    private val confirmedNames = LinkedHashMap<String, String>()
    private val zeroWidth = Regex("[\\u200B-\\u200D\\uFEFF\\u2060]")
    private const val badge = "[有人@我]"
    private const val badgeName = "(?:\\[有人[@＠]我]|有人[@＠]我)"
    private val inlineName = Regex("[@＠]($badgeName[^\\s\\u2005\\u00a0@＠]*|[^\\s\\u2005\\u00a0@＠]+)(?=[\\s\\u2005\\u00a0]|$)")
    private val badgeLikeName = Regex("^$badgeName")
    private val leadingBadges = Regex("^(?:\\[有人@我]\\s*)+")
    private val mentionToken = Regex("(?<![A-Za-z0-9._%+\\-])[@＠][\\t \\u2005\\u00a0]*[^\\s\\u2005\\u00a0@＠，。！？、,:：;；!?]+")

    private fun stripZeroWidth(value: String): String = value.replace(zeroWidth, "")

    /** Intent analysis only: account/display names are addressing metadata, not teasing or insults. */
    fun withoutInlineMentions(text: String): String = mentionToken.replace(text, " ")

    /** Only call after QQ's badge/native navigation has identified this actual bubble. */
    @Synchronized fun confirmForChat(chat: String, incoming: String): String? {
        val name = singleRecipient(incoming)?.takeUnless { badgeLikeName.containsMatchIn(it) } ?: return null
        val key = ReplyIdentity.normalizeChat(chat).ifEmpty { chat }
        confirmedNames[key] = name
        while (confirmedNames.size > 50) confirmedNames.remove(confirmedNames.keys.first())
        return name
    }

    fun recipients(incoming: String): List<String> {
        val body = unquoted(incoming.replace(zeroWidth, " "))
        return inlineName.findAll(body).filterNot {
            body.startsWith("有人", it.range.first - 2) &&
                (it.groupValues[1] == "我" || it.groupValues[1].startsWith("我]"))
        }.mapNotNull { GroupSpeakerPolicy.cleanName(it.groupValues[1]) }.filter { it != "全体成员" }.distinct().toList()
    }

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
        val suffix = "(?:\\s|[\\u2005\\u00a0]|$|[，。！？、,:：;；!?])"
        return Regex("[@＠][^\\S\\r\\n]*${Regex.escape(name)}$suffix", RegexOption.IGNORE_CASE)
            .containsMatchIn(body)
    }

    fun literalSender(preview: String, sender: String): Boolean {
        if (!sender.startsWith(badge) || !preview.startsWith(badge)) return false
        val head = preview.substringBefore(':').substringBefore('：').trimEnd()
        if (head == sender) return true
        if (head.startsWith(badge + badge)) return false
        return head == preview && head.length > badge.length && sender.startsWith(head.removeSuffix("…"))
    }

    // QQ flattens the badge and sender into the same description. The separate
    // sender TextView before ':' distinguishes a literal nickname from a badge.
    fun listEvidence(preview: String, fields: List<String>): String {
        val raw = preview.trim()
        val separator = fields.indexOfFirst { it.trim() == ":" || it.trim() == "：" }
        val sender = fields.getOrNull(separator - 1)?.trim()
        val literal = sender != null && literalSender(raw, sender)
        val marked = raw.startsWith(badge) && !literal && raw.removePrefix(badge).trimStart().firstOrNull() !in listOf(':', '：')
        val body = if (literal) raw.substringAfter(':', raw.substringAfter('：', "")).trimStart()
            else GroupSpeakerPolicy.preview(raw)?.body ?: raw.removePrefix(badge).trimStart()
        return (if (marked) badge else "") + body.replaceFirst(leadingBadges, "")
    }

    /** Only normalized list evidence may carry a badge. Bubble text uses mentionsMe. */
    fun hasEvidence(text: String, nickname: String): Boolean {
        if (Regex("@\\s*全体成员", RegexOption.IGNORE_CASE).containsMatchIn(text) &&
            !mentionsMe(text, nickname)
        ) return false
        return text.trimStart().startsWith(badge) || mentionsMe(text, nickname)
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
            .any { mentionsMe(it.text, nickname) }
    }
}
