package com.miaomiao.assistant.core

object MentionDetector {
    /** A list badge belongs to the previewed message, not whichever newer bubble we happen to read. */
    fun forMessage(incoming: String, listPreview: String, listEvidence: String, nickname: String): Boolean {
        if (mentionsMe(incoming, nickname)) return true
        return listOf(listPreview, listEvidence).any { value ->
            hasEvidence(value, nickname) && GroupMentionPolicy.matches(
                GroupSpeakerPolicy.preview(value)?.body ?: value.trim().removePrefix("[有人@我]").trim(), incoming)
        }
    }
    fun mentionsMe(text: String, nickname: String): Boolean {
        val name = nickname.trim()
        if (name.isEmpty() || name == "全体成员") return false
        return Regex("[@＠][^\\S\\r\\n]*${Regex.escape(name)}(?:[^\\S\\r\\n]|$|[，。！？、])", RegexOption.IGNORE_CASE)
            .containsMatchIn(text.replace(Regex("[「『“\"][^」』”\"]*[」』”\"]"), "")
                .lineSequence().filterNot { it.trimStart().startsWith('>') }.joinToString("\n"))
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
