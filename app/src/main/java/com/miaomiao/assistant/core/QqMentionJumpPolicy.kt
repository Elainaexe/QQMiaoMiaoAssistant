package com.miaomiao.assistant.core

/** QQ reuses the same right-side control for mentions AND unread counts. IDs/position alone are ambiguous. */
object QqMentionJumpPolicy {
    private val labels = setOf("有人@我", "有人＠我", "[有人@我]")
    private val returnToLatest = Regex("(?:\\d+|[一二三四五六七八九十百]+)条(?:新|未读)?消息|新消息|未读消息|回到(?:最新|底部)|返回(?:最新|底部)|跳到(?:最新|底部)")

    /** One dispatch per visit, even if ACTION_CLICK reports false or QQ reuses the control. */
    class Attempt {
        var attempted = false
            private set
        private var startedAt = 0L
        private var before = ""
        private var viewportTop = 0

        data class Observation(val waiting: Boolean, val bubble: UnreadMessageSelector.Bubble? = null)

        fun start(now: Long, signature: String, top: Int): Boolean {
            if (attempted) return false
            attempted = true
            startedAt = now
            before = signature
            viewportTop = top
            return true
        }

        fun observe(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
                    nickname: String, now: Long): Observation {
            if (!attempted) return Observation(false)
            if (now - startedAt in 0 until 650L) return Observation(true)
            val bubble = landed(bubbles, width, height, viewportTop, before, nickname)
            return Observation(bubble == null && now - startedAt in 0 until 3500L, bubble)
        }

        // Modal recovery grants rendering time, never a second click.
        fun resume(now: Long) { if (attempted) startedAt = now }
        fun reset() { attempted = false; startedAt = 0L; before = ""; viewportTop = 0 }
    }

    /** A matching copy without an actual @ cannot consume QQ's outstanding mention button. */
    fun needsNativeNavigation(buttonPresent: Boolean, candidate: UnreadMessageSelector.Bubble?,
                              preview: String, nickname: String): Boolean {
        if (!buttonPresent) return false
        if (candidate == null) return true
        if (MentionDetector.mentionsMe(candidate.text, nickname)) return false
        // A known account nickname must never be relearned from another recipient.
        if (nickname.isNotBlank()) return true
        val anchor = GroupSpeakerPolicy.preview(preview)?.body.orEmpty()
        if (anchor.isBlank() && GroupSpeakerPolicy.preview(preview)?.sender == candidate.sender &&
            MentionDetector.singleRecipient(candidate.text) != null) return false
        return !(Regex("[@＠][^\\s\\u2005\\u00a0@＠]+").containsMatchIn(anchor) &&
            GroupMentionPolicy.matches(anchor, candidate.text))
    }

    fun button(nodes: List<ChatPageReader.Node>, width: Int, height: Int, allowHidden: Boolean = false,
               confirmedMention: Boolean = false): ChatPageReader.Node? {
        if (width <= 0 || height <= 0) return null
        val inputTop = nodes.filter { it.editable && it.bounds.isOnScreen(width, height) }
            .minOfOrNull { it.bounds.top } ?: (height * .90f).toInt()
        val candidates = nodes.filter { node ->
            val b = node.bounds
            if (!node.clickable || !(node.visible || allowHidden) || !b.isOnScreen(width, height) ||
                b.left < width * .60f || b.right < width * .90f ||
                b.top < height * .10f || b.bottom > inputTop ||
                b.right - b.left !in (width / 10)..(width / 2) || b.bottom - b.top !in (height / 50)..(height / 10)) return@filter false
            val index = nodes.indexOf(node)
            // Text may belong to a child of the clickable control. Never borrow a sibling/message label.
            val local = nodes.filter { child ->
                if (child == node) true else {
                    var parent = child.parentIndex
                    var belongs = false
                    repeat(4) {
                        if (parent == index) belongs = true
                        parent = nodes.getOrNull(parent)?.parentIndex ?: -1
                    }
                    belongs && (child.visible || allowHidden)
                }
            }.flatMap { listOf(it.text, it.description) }.map { it.filterNot(Char::isWhitespace) }.filter { it.isNotEmpty() }
            val semantic = local.any { it in labels }
            val topControl = b.bottom <= height * .30f
            val bottomControl = b.top >= height * .55f && b.bottom <= inputTop
            val unreadCount = local.any { returnToLatest.containsMatchIn(it) }
            val observed = node.resourceId == "com.tencent.mobileqq:id/mjs" &&
                nodes.getOrNull(node.parentIndex)?.resourceId == "com.tencent.mobileqq:id/mko"
            !unreadCount && (semantic && (topControl || bottomControl) ||
                topControl && observed && local.isEmpty() && confirmedMention) &&
                node.clickable && (node.visible || allowHidden) && b.isOnScreen(width, height) &&
                b.left >= width * .60f && b.right >= width * .90f &&
                b.top >= height * .10f && b.bottom <= inputTop &&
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
