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

    /** Keep the selected @ stable while other members speak; only its author can cancel it.
     * Missing or ambiguous targets keep the normal send checks. */
    fun replyEvidence(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
                      expected: AiBubblePolicy.Continuation, names: List<String>,
                      isAssistant: (String) -> Boolean): UnreadMessageSelector.ReplyEvidence {
        val base = UnreadMessageSelector.replyEvidence(bubbles, width, height,
            expected.incoming, expected.previousReply, isAssistant)
        val visible = bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f &&
            it.right > it.left && !MessageDescriptionParser.isAutomaticReceipt(it.text) && !isAssistant(it.text) }
            .sortedBy { it.top }.distinctBy { Triple(it.top / 24, it.text, it.sender) }
        val matching = visible.filter { GroupSpeakerPolicy.sameBody(it.text, expected.incoming) }
        val selected = expected.group && expected.selectedAt != null && expected.previousReply.isEmpty()
        if (selected && (System.currentTimeMillis() - expected.selectedAt!! !in 0..30_000L ||
                expected.sender == null || matching.singleOrNull()?.sender != expected.sender ||
                bubbles.any { it.text.contains("撤回") })) return base.copy(latestIncoming = null)
        if ((expected.addressedToMe || expected.sender != null) && matching.isNotEmpty() && (matching.size != 1 ||
                expected.sender != null && matching.first().sender?.let { it != expected.sender } == true))
            return base.copy(latestIncoming = null)
        val target = matching.singleOrNull() ?: run {
            val verified = expected.verifiedMentionAt ?: return base
            // The service has already verified the chat title. Only allow a short, ordinary flood.
            if (expected.group && expected.addressedToMe && expected.sender != null && expected.previousReply.isEmpty() &&
                System.currentTimeMillis() - verified in 0..30_000 && SelfIdentity.isMe(expected.incoming, names) &&
                base.latestIncoming != null && bubbles.none { it.text.contains("撤回") } && visible.isNotEmpty() &&
                visible.all { it.sender != null && it.sender != expected.sender && !SelfIdentity.isMe(it.text, names) &&
                    !UnreadMessageSelector.trailingMedia(it.text) && !GroupMediaQuestionPolicy.isCancellation(it.text) })
                return base.copy(latestIncoming = expected.incoming)
            return base
        }
        val newerMention = visible.lastOrNull { it.top > target.top && SelfIdentity.isMe(it.text, names) }
        val cancellation = visible.lastOrNull { it.top > target.top && expected.sender != null &&
            it.sender == expected.sender && GroupMediaQuestionPolicy.isCancellation(it.text) }
        val mediaQuestion = GroupMediaQuestionPolicy.reason(expected.incoming, expected.sender,
            visible.map { GroupConversationSamples.Message(it.text, it.sender, 0L) })
        return when {
            (expected.addressedToMe || selected) && mediaQuestion != null -> base.copy(latestIncoming = null)
            expected.addressedToMe && cancellation != null -> base.copy(latestIncoming = cancellation.text)
            expected.addressedToMe -> base.copy(latestIncoming = target.text)
            newerMention != null -> base.copy(latestIncoming = newerMention.text)
            selected && visible.any { it.top > target.top &&
                (it.sender == expected.sender || it.sender == null && GroupMediaQuestionPolicy.isCancellation(it.text)) } ->
                base.copy(latestIncoming = null)
            selected -> base.copy(latestIncoming = target.text)
            else -> base
        }
    }
}
