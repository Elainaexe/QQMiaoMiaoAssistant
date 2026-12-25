package com.miaomiao.assistant.core

/** Native/inline mentions and selected ordinary turns have different evidence requirements. */
object GroupIncomingScorer {
    fun pick(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
             names: List<String>, alreadyReplied: (String) -> Boolean): UnreadMessageSelector.Bubble? =
        bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f && it.right > it.left &&
            !MessageDescriptionParser.isAutomaticReceipt(it.text) && !AiGroupParticipation.isMediaOnly(it.text) &&
            !GroupAutomationPolicy.bot(it.sender) && SelfIdentity.isMe(it.text, names) && !alreadyReplied(it.text) &&
            !GroupMediaQuestionPolicy.isCancellation(it.text) && !cancelled(it, bubbles, width, height) }
            .distinctBy { Triple(it.top / 24, it.text, it.sender) }.minByOrNull { it.top }

    fun cancelled(row: UnreadMessageSelector.Bubble, page: List<UnreadMessageSelector.Bubble>,
                  width: Int, height: Int): Boolean = row.sender != null && page.any {
        it.top > row.top && it.top < height && it.left >= 0 && it.left < width * .45f &&
            it.sender == row.sender && GroupMediaQuestionPolicy.isCancellation(it.text)
    }

    /** A verified @ may use its captured text only after bounded retries and only while
     * the page carries no evidence of a retract, cancellation, duplicate target, or media
     * dependency. A newer @ stays queued for the next turn instead of discarding this one. */
    fun maySendPinnedSnapshot(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
                              expected: AiBubblePolicy.Continuation, now: Long): Boolean {
        if (!expected.pinned(now) || width <= 0 || height <= 0) return false
        val visible = bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f &&
            it.right > it.left && !MessageDescriptionParser.isAutomaticReceipt(it.text) }
        if (bubbles.any { it.text.contains("撤回") }) return false
        if (visible.any { (it.sender == null || it.sender == expected.sender) &&
                GroupMediaQuestionPolicy.isCancellation(it.text) }) return false
        if (visible.any { GroupSpeakerPolicy.sameBody(it.text, expected.incoming) }) return false
        if (GroupMediaQuestionPolicy.reason(expected.incoming, expected.sender,
                visible.map { GroupConversationSamples.Message(it.text, it.sender, now) }) != null) return false
        return true
    }

    /** Keep the selected @ stable while other members speak; only its author can cancel it.
     * Missing or ambiguous targets keep the normal send checks. */
    fun replyEvidence(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
                      expected: AiBubblePolicy.Continuation, names: List<String>,
                      isDirected: (String) -> Boolean = { SelfIdentity.isMe(it, names) },
                      isAssistant: (String) -> Boolean): UnreadMessageSelector.ReplyEvidence {
        val base = UnreadMessageSelector.replyEvidence(bubbles, width, height,
            expected.incoming, expected.previousReply, isAssistant)
        val visible = bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f &&
            it.right > it.left && !MessageDescriptionParser.isAutomaticReceipt(it.text) && !isAssistant(it.text) }
            .sortedBy { it.top }.distinctBy { Triple(it.top / 24, it.text, it.sender) }
        val matching = visible.filter { GroupSpeakerPolicy.sameBody(it.text, expected.incoming) }
        val selected = expected.group && expected.selectedAt != null && expected.previousReply.isEmpty()
        if (expected.group && expected.previousReply.isNotEmpty() &&
            base.visibleOutgoing.any { GroupSpeakerPolicy.sameBody(it, expected.previousReply) }) {
            if (bubbles.any { it.text.contains("撤回") })
                return base.copy(latestIncoming = null, blockReason = "MENTION_RETRACTED：页面出现撤回提示，停止旧目标")
            val cancellation = visible.any { expected.sender != null && it.sender == expected.sender &&
                GroupMediaQuestionPolicy.isCancellation(it.text) }
            return if (cancellation) base.copy(latestIncoming = null,
                blockReason = "MENTION_CANCELLED：目标成员取消，停止续发")
            else base.copy(latestIncoming = expected.incoming)
        }
        if (selected && (System.currentTimeMillis() - expected.selectedAt!! !in 0..30_000L ||
                expected.sender == null || matching.singleOrNull()?.sender != expected.sender ||
                bubbles.any { it.text.contains("撤回") })) return base.copy(latestIncoming = null)
        if ((expected.addressedToMe || expected.sender != null) && matching.isNotEmpty() && (matching.size != 1 ||
                expected.sender != null && matching.first().sender?.let { it != expected.sender } == true))
            return base.copy(latestIncoming = null, blockReason = "MENTION_TARGET_AMBIGUOUS：目标正文重复或发言人冲突")
        val target = matching.singleOrNull() ?: run {
            val now = System.currentTimeMillis()
            if (expected.verifiedMentionAt != null && expected.group && expected.addressedToMe && expected.previousReply.isEmpty()) {
                if (!expected.pinned(now)) return base.copy(latestIncoming = null,
                    blockReason = "MENTION_LEASE_EXPIRED：目标已离屏，15 秒租约已到期")
                if (bubbles.any { it.text.contains("撤回") }) return base.copy(latestIncoming = null,
                    blockReason = "MENTION_RETRACTED：页面出现撤回提示，停止旧目标")
                if (visible.any { (it.sender == null || it.sender == expected.sender) &&
                        GroupMediaQuestionPolicy.isCancellation(it.text) }) return base.copy(latestIncoming = null,
                    blockReason = "MENTION_CANCELLED：目标成员取消或取消者暂不可辨认")
                if (GroupMediaQuestionPolicy.reason(expected.incoming, expected.sender,
                        visible.map { GroupConversationSamples.Message(it.text, it.sender, now) }) != null)
                    return base.copy(latestIncoming = null, blockReason = "MENTION_MEDIA_CONTEXT：问题依赖媒体内容")
                if (base.latestIncoming != null) return base.copy(latestIncoming = expected.incoming)
            }
            return base
        }
        if (expected.verifiedMentionAt != null && bubbles.any { it.text.contains("撤回") })
            return base.copy(latestIncoming = null, blockReason = "MENTION_RETRACTED：页面出现撤回提示，停止旧目标")
        val newerMention = visible.lastOrNull { it.top > target.top && isDirected(it.text) }
        val cancellation = visible.lastOrNull { it.top > target.top && expected.sender != null &&
            it.sender == expected.sender && GroupMediaQuestionPolicy.isCancellation(it.text) }
        val mediaQuestion = GroupMediaQuestionPolicy.reason(expected.incoming, expected.sender,
            visible.map { GroupConversationSamples.Message(it.text, it.sender, 0L) })
        return when {
            // A newer @ waits in the timeline queue; the verified @ already in flight sends first.
            newerMention != null && !expected.addressedToMe ->
                base.copy(latestIncoming = newerMention.text)
            (expected.addressedToMe || selected) && mediaQuestion != null -> base.copy(latestIncoming = null)
            expected.addressedToMe && cancellation != null -> base.copy(latestIncoming = cancellation.text)
            expected.addressedToMe -> base.copy(latestIncoming = target.text)
            selected && visible.any { it.top > target.top &&
                (it.sender == expected.sender || it.sender == null && GroupMediaQuestionPolicy.isCancellation(it.text)) } ->
                base.copy(latestIncoming = null)
            selected -> base.copy(latestIncoming = target.text)
            else -> base
        }
    }
}
