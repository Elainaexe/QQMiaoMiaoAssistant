package com.miaomiao.assistant.core

/** Priority is based on actual @ evidence, never an unrelated old question. */
object GroupIncomingScorer {
    fun pick(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
             names: List<String>, alreadyReplied: (String) -> Boolean): UnreadMessageSelector.Bubble? =
        bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f && it.right > it.left &&
            !MessageDescriptionParser.isAutomaticReceipt(it.text) && !AiGroupParticipation.isMediaOnly(it.text) &&
            SelfIdentity.isMe(it.text, names) && !alreadyReplied(it.text) }
            .distinctBy { Triple(it.top / 24, it.text, it.sender) }.minByOrNull { it.top }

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
        val target = visible.filter { GroupSpeakerPolicy.sameBody(it.text, expected.incoming) &&
            (expected.sender == null || it.sender == null || it.sender == expected.sender) }.singleOrNull() ?: return base
        val newerMention = visible.lastOrNull { it.top > target.top && SelfIdentity.isMe(it.text, names) }
        val cancellation = visible.lastOrNull { it.top > target.top && expected.sender != null &&
            it.sender == expected.sender && GroupMediaQuestionPolicy.isCancellation(it.text) }
        val mediaQuestion = GroupMediaQuestionPolicy.reason(expected.incoming, expected.sender,
            visible.map { GroupConversationSamples.Message(it.text, it.sender, 0L) })
        return when {
            expected.addressedToMe && mediaQuestion != null -> base.copy(latestIncoming = null)
            expected.addressedToMe && cancellation != null -> base.copy(latestIncoming = cancellation.text)
            expected.addressedToMe -> base.copy(latestIncoming = target.text)
            newerMention != null -> base.copy(latestIncoming = newerMention.text)
            else -> base
        }
    }
}
