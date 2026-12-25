package com.miaomiao.assistant.core

/** 只用 QQ 明确给出的未读数量，从当前可见的左侧消息气泡里取最近几条。 */
object UnreadMessageSelector {
    data class Bubble(val text: String, val top: Int, val left: Int, val right: Int, val sender: String? = null,
                      val senderEvidence: String = "none")

    data class ReplyEvidence(val latestIncoming: String?, val visibleOutgoing: List<String>,
                             val blockReason: String? = null)

    fun replyEvidence(bubbles: List<Bubble>, screenWidth: Int, screenHeight: Int,
                      isAssistantMessage: (String) -> Boolean): ReplyEvidence =
        replyEvidence(bubbles, screenWidth, screenHeight, null, "", isAssistantMessage)

    /** Sent-message evidence overrides ambiguous whole-row accessibility bounds. */
    fun replyEvidence(bubbles: List<Bubble>, screenWidth: Int, screenHeight: Int,
                      expectedIncoming: String?, previousReply: String,
                      isAssistantMessage: (String) -> Boolean): ReplyEvidence {
        if (screenWidth <= 0 || screenHeight <= 0) return ReplyEvidence(null, emptyList())
        val visible = bubbles.filter { it.top in 0 until screenHeight }
        val incoming = incomingBubbles(visible, screenWidth).filterNot { isAssistantMessage(it.text) }
        val tail = incoming.lastOrNull()
        // An image/sticker is not a replacement for a still-visible text turn. A
        // newer TEXT still cancels immediately; never recover a hidden old anchor.
        val latest = if (tail != null && trailingMedia(tail.text) && expectedIncoming != null)
            incoming.lastOrNull { !trailingMedia(it.text) }?.takeIf { sameText(it.text, expectedIncoming) } ?: tail
            else tail
        val previousTop = visible.filter { previousReply.isNotEmpty() && sameText(it.text, previousReply) &&
            (it.left > screenWidth * 0.55f || isAssistantMessage(it.text)) }.maxOfOrNull { it.top }
        // Keyboard/scrolling can expose an older incoming bubble above our previous reply.
        // Its different text is not evidence of a NEW incoming message.
        val stale = latest != null && expectedIncoming != null && !sameText(latest.text, expectedIncoming) &&
            previousTop != null && latest.top < previousTop
        val outgoing = visible.filter { it.left > screenWidth * 0.55f || isAssistantMessage(it.text) }.map { it.text }
        return ReplyEvidence(if (stale) null else latest?.text, outgoing)
    }

    fun batchReadable(isGroup: Boolean?, scope: String): Boolean = isGroup == false ||
        (isGroup == null && com.miaomiao.assistant.config.AppConfig.normalizeAutoReplyScope(scope) == com.miaomiao.assistant.config.AppConfig.SCOPE_ALL)

    fun selectBurst(unreadCount: Int, latestPreview: String, bubbles: List<Bubble>, screenWidth: Int, screenHeight: Int): IncomingBurst? {
        if (unreadCount <= 0 || MessageDescriptionParser.isAutomaticReceipt(latestPreview) || MessageDescriptionParser.isChatUiText(latestPreview)) return null
        val incoming = if (screenWidth > 0 && screenHeight > 0) incomingBubbles(bubbles, screenWidth)
            .filter { it.top in 0 until screenHeight } else emptyList()
        val fallback = incoming.lastOrNull()?.text ?: latestPreview.takeIf { it.isNotBlank() } ?: return null
        fun one(reason: String) = IncomingBurst(listOf(fallback), evidence = reason, complete = unreadCount == 1, missing = (unreadCount - 1).coerceAtLeast(0))
        if (incoming.isEmpty()) return one("preview_only")
        val wanted = unreadCount.coerceAtMost(5)
        val anchor = incoming.indexOfLast { sameText(it.text, latestPreview) }
        val latestIndex = incoming.lastIndex
        val latestTop = incoming[latestIndex].top
        // A right-side bubble is the lower bound of the unread window. This
        // prevents old left-side history from being merged when the page still
        // contains messages from before the last assistant reply.
        val lowerBoundTop = bubbles.asSequence()
            .filter { it.left > screenWidth * 0.55f && it.top < latestTop }
            .maxOfOrNull { it.top } ?: Int.MIN_VALUE
        val scoped = incoming.filter { it.top > lowerBoundTop && it.top <= latestTop }
        val candidates = scoped.takeLast(wanted)
        val evidence = when {
            anchor == latestIndex -> "page_anchor"
            anchor >= 0 -> "page_latest_over_preview"
            else -> "page_suffix"
        }
        if (candidates.size < wanted) return one("insufficient_visible")
        val firstTop = candidates.first().top
        val candidateLatestTop = candidates.last().top
        if (candidateLatestTop - firstTop > screenHeight * 0.40f) return one("span_too_large")
        if (bubbles.any { it.top in firstTop..candidateLatestTop && it.left > screenWidth * 0.55f }) return one("outgoing_interleaved")
        // Without a preview anchor, only use an actual incoming suffix after the last outgoing bubble.
        if (anchor < 0 && bubbles.any { it.left > screenWidth * 0.55f && it.top in firstTop until screenHeight }) return one("suffix_not_confirmed")
        val complete = wanted == unreadCount && anchor >= 0
        val missing = (unreadCount - candidates.size).coerceAtLeast(0)
        return IncomingBurst(candidates.map { it.text }, evidence = evidence,
            complete = complete, missing = if (complete || missing > 0) missing else null)
    }

    /** 只返回真正从页面左侧气泡读到的内容，绝不把预览兜底冒充页面证据。 */
    fun latestIncoming(bubbles: List<Bubble>, screenWidth: Int, screenHeight: Int): String? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        return incomingBubbles(bubbles, screenWidth)
            .lastOrNull { it.top in 0 until screenHeight }?.text
    }

    fun trailingMedia(text: String): Boolean = MessageDescriptionParser.pureMediaPreview(text) in
        setOf(MessageDescriptionParser.MediaPreview.IMAGE, MessageDescriptionParser.MediaPreview.STICKER)

    /** Only recover text inside a proven unread suffix, never from a stale list preview. */
    fun textBeforeTrailingMedia(bubbles: List<Bubble>, width: Int, height: Int, unreadCount: Int): String? {
        if (width <= 0 || height <= 0 || unreadCount <= 1) return null
        val incoming = incomingBubbles(bubbles, width).filter { it.top in 0 until height }
        if (incoming.lastOrNull()?.text?.let(::trailingMedia) != true) return null
        val suffix = incoming.takeLast(unreadCount.coerceAtMost(5))
        val text = suffix.lastOrNull { !trailingMedia(it.text) } ?: return null
        if (MessageDescriptionParser.pureMediaPreview(text.text) != null ||
            bubbles.any { it.left > width * .55f && it.top in text.top until height }) return null
        return text.text
    }

    /** 同一屏的来信样本，沿用正文选源的左右侧及节点去重规则；不推断发送者。 */
    fun visibleIncomingTexts(bubbles: List<Bubble>, screenWidth: Int, screenHeight: Int): List<String> {
        if (screenWidth <= 0 || screenHeight <= 0) return emptyList()
        return incomingBubbles(bubbles, screenWidth).filter { it.top in 0 until screenHeight }
            .takeLast(64).map { it.text }
    }

    fun select(
        unreadCount: Int, latestPreview: String, bubbles: List<Bubble>,
        screenWidth: Int, screenHeight: Int
    ): List<String> {
        if (latestPreview.isBlank() || MessageDescriptionParser.isAutomaticReceipt(latestPreview)) return emptyList()
        if (screenWidth <= 0 || screenHeight <= 0) return listOf(latestPreview)

        val incoming = incomingBubbles(bubbles, screenWidth)
        if (unreadCount <= 1) {
            // The list preview can lag behind the chat page after an unread
            // message arrives. If the preview is visible and a newer left-side
            // bubble follows it, that newer bubble is the latest incoming text.
            // Right-side bubbles are our own messages and stay excluded.
            val anchor = incoming.indexOfLast { sameText(it.text, latestPreview) }
            if (anchor >= 0 && anchor < incoming.lastIndex) {
                val newer = incoming.last().text
                if (!sameText(newer, latestPreview)) return listOf(newer)
            }
            return listOf(latestPreview)
        }

        val anchor = incoming.indexOfLast { sameText(it.text, latestPreview) }
        if (anchor < 0) return listOf(latestPreview)

        // 一次最多处理 5 条；未读更多时不猜测屏幕外或已加载的历史消息。
        val wanted = unreadCount.coerceAtMost(5)
        val before = incoming.take(anchor).takeLast(wanted - 1)
        if (before.size != wanted - 1) return listOf(latestPreview)
        val firstTop = before.first().top
        val latestTop = incoming[anchor].top
        if (latestTop - firstTop > screenHeight * 0.40f) return listOf(latestPreview)
        if (bubbles.any { it.top in firstTop..latestTop && it.left > screenWidth * 0.55f }) {
            return listOf(latestPreview)
        }
        return before.map { it.text } + latestPreview
    }

    /** Visible left-side message bubbles are the conservative incoming-message view. */
    internal fun incomingBubbles(bubbles: List<Bubble>, screenWidth: Int): List<Bubble> =
        bubbles.asSequence()
            .filter { it.left >= 0 && it.left < screenWidth * 0.45f }
            // QQ sometimes exposes a left-side message node with the bounds of
            // the whole accessibility row, so its right edge can reach (or
            // slightly exceed) the screen width. The left edge remains the
            // reliable incoming/outgoing discriminator.
            .filter { it.right > it.left && it.right <= screenWidth * 1.08f }
            .filter { !MessageDescriptionParser.isChatUiText(it.text) }
            .filter { !MessageDescriptionParser.isAutomaticReceipt(it.text) }
            .sortedWith(compareBy<Bubble> { it.top }.thenBy { it.left })
            .distinctBy { it.top / 24 to it.text.trim() }
            .toList()

    private fun sameText(first: String, second: String): Boolean =
        first.trim().replace(Regex("\\s+"), " ") == second.trim().replace(Regex("\\s+"), " ")
}
