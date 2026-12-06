package com.miaomiao.assistant.core

/** QQ 9.3.70 USB evidence: the blue “有人@我” is an unlabeled mjs child of mko. */
object QqMentionJumpPolicy {
    private val labels = setOf("有人@我", "有人＠我", "[有人@我]")

    /** A matching copy without an actual @ cannot consume QQ's outstanding mention button. */
    fun needsNativeNavigation(buttonPresent: Boolean, candidate: UnreadMessageSelector.Bubble?,
                              preview: String, nickname: String): Boolean {
        if (!buttonPresent) return false
        if (candidate == null) return true
        if (MentionDetector.mentionsMe(candidate.text, nickname)) return false
        val anchor = GroupSpeakerPolicy.preview(preview)?.body.orEmpty()
        return !(Regex("[@＠][^\\s\\u2005\\u00a0@＠]+").containsMatchIn(anchor) &&
            GroupMentionPolicy.matches(anchor, candidate.text))
    }

    fun button(nodes: List<ChatPageReader.Node>, width: Int, height: Int, allowHidden: Boolean = false): ChatPageReader.Node? {
        if (width <= 0 || height <= 0) return null
        val candidates = nodes.filter { node ->
            val b = node.bounds
            val label = (node.text.ifBlank { node.description }).filterNot(Char::isWhitespace)
            val semantic = label in labels
            val observed = node.resourceId == "com.tencent.mobileqq:id/mjs" &&
                nodes.getOrNull(node.parentIndex)?.resourceId == "com.tencent.mobileqq:id/mko"
            (semantic || observed) && node.clickable && (node.visible || allowHidden) && b.isOnScreen(width, height) &&
                b.left >= width * .60f && b.right >= width * .90f &&
                b.top >= height * .10f && b.bottom <= height * .30f &&
                b.right - b.left in (width / 10)..(width / 2) && b.bottom - b.top in (height / 50)..(height / 10)
        }
        return candidates.singleOrNull()
    }

    /** A successful click alone is not message evidence: require a changed viewport and an @ body in the top row. */
    fun landed(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int, viewportTop: Int,
               before: String, nickname: String): UnreadMessageSelector.Bubble? {
        val incoming = bubbles.filter { it.top in viewportTop until height && it.left >= 0 && it.left < width * .45f && it.right > it.left }
            .sortedBy { it.top }.distinctBy { it.top / 24 to it.text }
        if (signature(bubbles) == before) return null
        val first = incoming.firstOrNull() ?: return null
        if (first.top - viewportTop !in 0..(height / 6)) return null
        // Native QQ navigation identifies the current account even when the nickname setting is blank/outdated.
        // Still require an actual inline @ token, never the list badge or a generic numeric bubble.
        val inlineMention = Regex("[@＠][^\\s\\u2005\\u00a0@＠]+(?:[\\s\\u2005\\u00a0]|$)").containsMatchIn(first.text) &&
            !Regex("[@＠]\\s*全体成员").containsMatchIn(first.text)
        return first.takeIf { MentionDetector.mentionsMe(it.text, nickname) || inlineMention }
    }

    fun signature(bubbles: List<UnreadMessageSelector.Bubble>): String = StructuredJson.encode(
        bubbles.map { listOf(it.top, it.left, it.text, it.sender) })
}
