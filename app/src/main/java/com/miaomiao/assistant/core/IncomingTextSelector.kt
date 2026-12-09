package com.miaomiao.assistant.core

data class IncomingTextSelection(val text: String, val source: String)

/** Chooses the freshest trustworthy text when list and chat-page observations disagree. */
object IncomingTextSelector {
    fun select(notification: String?, pageIncoming: String?, latestText: String?, preview: String?,
               unreadTextBeforeMedia: String? = null): IncomingTextSelection? {
        fun usable(value: String?): String? = value?.trim()?.takeIf {
            it.isNotEmpty() && !MessageDescriptionParser.isAutomaticReceipt(it)
        }
        usable(notification)?.takeUnless { UnreadMessageSelector.trailingMedia(it) && unreadTextBeforeMedia != null }
            ?.let { return IncomingTextSelection(it, "notification") }
        // 页面最新位置是系统回执时，不能越过它重答旧气泡/旧预览；真实的新通知仍优先。
        if (latestText?.let { MessageDescriptionParser.isAutomaticReceipt(it) } == true) return null
        usable(unreadTextBeforeMedia)?.let { return IncomingTextSelection(it, "unread_text_before_media") }
        // Keep the latest media position instead of resurrecting an older bubble.
        // The engine retains the user's sticker/private-image settings; group AI
        // independently rejects media-only content without guessing its meaning.
        usable(latestText)?.takeIf { AiGroupParticipation.isMediaOnly(it) }?.let {
            return IncomingTextSelection(it, "chat_media")
        }
        val page = usable(pageIncoming)
        val latest = usable(latestText)
        val oldPreview = usable(preview)

        // QQ may expose the same incoming message twice: the bubble selector sees
        // a short visible fragment while the page reader sees the complete text.
        // Prefer the longer value only when it is a clear prefix extension; for
        // unrelated values, retain the conservative page-bubble priority below.
        if (page != null && latest != null && isStrictPrefixExtension(latest, page)) {
            return IncomingTextSelection(latest, "chat_latest_over_page")
        }
        page?.let { return IncomingTextSelection(it, "chat_incoming") }
        if (latest != null) {
            return IncomingTextSelection(
                latest,
                if (oldPreview != null && latest != oldPreview) "chat_latest_over_preview" else "chat_latest"
            )
        }
        oldPreview?.let { return IncomingTextSelection(it, "list_preview") }
        return null
    }

    private fun isStrictPrefixExtension(longer: String, shorter: String): Boolean {
        val full = normalizeWhitespace(longer)
        val prefix = normalizeWhitespace(shorter)
        return full.length > prefix.length && full.startsWith(prefix)
    }

    private fun normalizeWhitespace(value: String): String =
        value.trim().replace(Regex("\\s+"), " ")
}
