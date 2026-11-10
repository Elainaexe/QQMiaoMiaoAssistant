package com.miaomiao.assistant.core

object MentionDetector {
    fun mentionsMe(text: String, nickname: String): Boolean {
        val name = nickname.trim()
        if (name.isEmpty()) return false
        return Regex("@\\s*${Regex.escape(name)}(?:\\s|$|[，。！？、])", RegexOption.IGNORE_CASE)
            .containsMatchIn(text) &&
            !Regex("@\\s*全体成员", RegexOption.IGNORE_CASE).containsMatchIn(text)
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
