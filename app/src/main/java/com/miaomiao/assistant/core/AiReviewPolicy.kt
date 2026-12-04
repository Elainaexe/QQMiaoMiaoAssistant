package com.miaomiao.assistant.core

/** Keep content/safety reviews; a clean short chat need not pay for a second request. */
object AiReviewPolicy {
    fun shouldReview(hasIssues: Boolean, hasReviewHint: Boolean, move: AiChatStylePolicy.Move,
                     heavyBanter: Boolean): Boolean = hasIssues || (hasReviewHint &&
        (heavyBanter || move in setOf(AiChatStylePolicy.Move.TELL_JOKE, AiChatStylePolicy.Move.EXPLAIN,
            AiChatStylePolicy.Move.IDENTITY_CHECK, AiChatStylePolicy.Move.CORRECT,
            AiChatStylePolicy.Move.COMFORT, AiChatStylePolicy.Move.RISKY_JOKE)))
}
