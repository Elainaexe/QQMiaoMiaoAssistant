package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyPipelineTest {
    @Test fun pureAiNeverFallsBackAcrossConfigurationBudgetAndCircuitFailures() {
        for (matched in listOf(false, true)) for (ready in listOf(false, true))
            for (budget in listOf(false, true)) for (circuit in listOf(false, true)) {
                val plan = ReplyPipeline.decide(ReplyInput(matched, mode = ReplyModePolicy.AI_ONLY,
                    aiReady = ready, aiBudgetOk = budget, aiCircuitOpen = circuit,
                    fallbackEnabled = true, fallbackForced = true, groupRulesAllowed = false))
                assertEquals(if (ready && budget && !circuit) ReplySource.AI else ReplySource.NONE, plan.source)
            }
        for (cost in listOf(null, "预算不足")) for (hard in listOf(null, "名单拒绝")) {
            if (cost == null && hard == null) continue
            val plan = ReplyPipeline.decide(ReplyInput(true, mode = 4, aiReady = true,
                aiCostBlockReason = cost, aiHardBlockReason = hard, fallbackEnabled = true))
            assertEquals(ReplySource.NONE, plan.source)
        }
    }

    @Test fun offNeverSendsEvenWithForcedFallbackOrReadyAi() {
        for (matched in listOf(false, true)) assertEquals(ReplySource.NONE,
            ReplyPipeline.decide(ReplyInput(matched, mode = 5, aiReady = true,
                fallbackEnabled = true, fallbackForced = true)).source)
    }

    @Test fun modeChangeCancelsQueuedWorkAndDoesNotDisableLegacyRewrite() {
        org.junit.Assert.assertNotNull(ReplyModePolicy.changed(4, 1))
        org.junit.Assert.assertNotNull(ReplyModePolicy.changed(3, 4))
        org.junit.Assert.assertNull(ReplyModePolicy.changed(4, 4))
        for (mode in 0..3) org.junit.Assert.assertTrue(ReplyModePolicy.allowsSendRewrite(mode))
        org.junit.Assert.assertFalse(ReplyModePolicy.allowsSendRewrite(4))
        org.junit.Assert.assertFalse(ReplyModePolicy.allowsSendRewrite(5))
        org.junit.Assert.assertFalse(ReplyModePolicy.allowsRewrite(5))
        org.junit.Assert.assertFalse(ReplyModePolicy.usesAi(5))
    }
    @Test fun rejectedGroupPolicyCannotBecomeFallbackEvenWithoutAMatchingRule() {
        for (mode in 0..3) for (matched in listOf(false, true)) for (forced in listOf(false, true)) {
            val plan = ReplyPipeline.decide(ReplyInput(ruleMatched = matched, mode = mode,
                aiReady = false, fallbackEnabled = true, fallbackForced = forced,
                groupRulesAllowed = false, groupRulesReason = "AI 群名单未命中"))
            assertEquals("mode=$mode matched=$matched forced=$forced", ReplySource.NONE, plan.source)
            assertEquals("AI 群名单未命中", plan.reason)
        }
    }

    @Test fun groupRestrictionsStillBlockFallbackWhenAiBudgetOrCircuitIsUnavailable() {
        for (budget in listOf(false, true)) for (circuit in listOf(false, true)) {
            if (budget && !circuit) continue
            val plan = ReplyPipeline.decide(ReplyInput(ruleMatched = false, mode = 3, aiReady = true,
                aiBudgetOk = budget, aiCircuitOpen = circuit, fallbackEnabled = true,
                groupRulesAllowed = false, groupRulesReason = "群聊未 @ 我"))
            assertEquals(ReplySource.NONE, plan.source)
        }
    }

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
