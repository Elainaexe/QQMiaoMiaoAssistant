package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyPipelineTest {
    @Test fun ruleWinsInRuleFirstModes() {
        assertEquals(ReplySource.RULE, ReplyPipeline.decide(ReplyInput(true, mode = 0)).source)
        assertEquals(ReplySource.RULE, ReplyPipeline.decide(ReplyInput(true, mode = 2, aiReady = true)).source)
    }

    @Test fun aiPriorityUsesAiBeforeRule() {
        assertEquals(ReplySource.AI, ReplyPipeline.decide(ReplyInput(true, mode = 3, aiReady = true)).source)
    }

    @Test fun aiPriorityFallsBackToMatchedRuleWhenAiUnavailable() {
        assertEquals(
            ReplySource.RULE,
            ReplyPipeline.decide(ReplyInput(true, mode = 3, aiReady = false, fallbackEnabled = true)).source
        )
    }

    @Test fun ruleOnlyDoesNotUseFallbackText() {
        assertEquals(
            ReplySource.NONE,
            ReplyPipeline.decide(ReplyInput(false, mode = 0, fallbackEnabled = true)).source
        )
    }

    @Test fun forcedFallbackStillWorksForNonTextPrivateMessage() {
        assertEquals(
            ReplySource.FALLBACK,
            ReplyPipeline.decide(ReplyInput(false, mode = 0, fallbackEnabled = true, fallbackForced = true)).source
        )
    }

    @Test fun aiFailureCanFallBack() {
        assertEquals(ReplySource.FALLBACK, ReplyPipeline.decide(ReplyInput(false, mode = 2, fallbackEnabled = true)).source)
        assertEquals(ReplySource.NONE, ReplyPipeline.decide(ReplyInput(false, mode = 1, fallbackEnabled = true)).source)
    }

    @Test fun scopeAndCooldownAlwaysWin() {
        assertEquals(ReplySource.NONE, ReplyPipeline.decide(ReplyInput(true, scopeOk = false, mode = 2)).source)
        assertEquals(ReplySource.NONE, ReplyPipeline.decide(ReplyInput(true, cooldownOk = false, mode = 2)).source)
    }

    @Test fun groupRulePolicyCanBlockMatchedRule() {
        assertEquals(
            ReplySource.NONE,
            ReplyPipeline.decide(
                ReplyInput(
                    ruleMatched = true,
                    mode = 1,
                    groupRulesAllowed = false,
                    groupRulesReason = "AI 群白名单未命中"
                )
            ).source
        )
    }

    @Test fun blockedRuleCanYieldToReadyAiInRuleFirstMode() {
        assertEquals(
            ReplySource.AI,
            ReplyPipeline.decide(
                ReplyInput(
                    ruleMatched = true,
                    mode = 2,
                    aiReady = true,
                    groupRulesAllowed = false
                )
            ).source
        )
    }
}
