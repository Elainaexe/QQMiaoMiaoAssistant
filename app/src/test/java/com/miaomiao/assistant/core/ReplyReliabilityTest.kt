package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ReplyReliabilityTest {
    private val persona = AiPersonaCatalog.resolve("natural")

    @Test fun onlyConfirmedNewIncomingCarriesAnUnsentDraftToTheNextTurn() {
        val store = InterruptedReplyStore()
        assertEquals(2, store.remember("甲", false, 8, persona, listOf("未发第一段", "未发第二段"), "INCOMING_CHANGED：新来信", 1000))
        assertEquals("未发第一段\n未发第二段", store.peek("甲", false, 8, persona, 2000))
        assertNull(store.peek("乙", false, 8, persona, 2000))
        assertNull(store.peek("甲", true, 8, persona, 2000))
        assertEquals(0, store.remember("乙", false, 8, persona, listOf("旧草稿"), "INCOMING_UNREADABLE", 1000))
        assertNull(store.peek("乙", false, 8, persona, 2000))
    }

    @Test fun draftsExpireAndDoNotCrossRestartOrPersonaChange() {
        for (change in listOf("time", "restart", "persona", "clock")) {
            val store = InterruptedReplyStore()
            store.remember("甲", false, 8, persona, listOf("未发"), "INCOMING_CHANGED", 1000)
            val draft = store.peek("甲", false, if (change == "restart") 9 else 8,
                if (change == "persona") persona.copy(style = "已修改") else persona,
                when (change) { "time" -> 121001; "clock" -> 999; else -> 2000 })
            assertNull(change, draft)
            assertNull(store.peek("甲", false, 8, persona, 2000))
        }
    }

    @Test fun draftPromptIsMarkedUnsentAndFinalUserCancellationStaysFinal() {
        val messages = AiPromptBuilder.messages("角色", emptyList(), "别发了", unsentDraft = "我马上去做这件事")
        assertEquals("user" to "别发了", messages.last())
        assertTrue(messages.any { it.first == "system" && it.second.contains("不是已发生的往来") && it.second.contains("过时") })
        assertTrue(messages.any { it.first == "assistant" && it.second.startsWith("【未发送草稿】") })
    }

    @Test fun anOlderVisibleIncomingBubbleIsNotTreatedAsANewMessageAfterOurReply() {
        val bubbles = listOf(UnreadMessageSelector.Bubble("更早的历史", 300, 60, 350),
            UnreadMessageSelector.Bubble("刚发出的第一条", 600, 700, 1000))
        val evidence = UnreadMessageSelector.replyEvidence(bubbles, 1080, 2000, "本轮来信", "刚发出的第一条") { false }
        assertNull(evidence.latestIncoming)
        val newer = UnreadMessageSelector.replyEvidence(bubbles + UnreadMessageSelector.Bubble("新问题", 900, 60, 350),
            1080, 2000, "本轮来信", "刚发出的第一条") { false }
        assertEquals("新问题", newer.latestIncoming)
    }

    @Test fun evidenceRetriesAreBoundedAndNeverRetryConfirmedChanges() {
        assertEquals(listOf(500L, 500L, 500L, 1000L, null), (0..4).map { AiBubblePolicy.evidenceRetryDelay("INCOMING_UNREADABLE", it) })
        assertEquals(500L, AiBubblePolicy.evidenceRetryDelay("PREVIOUS_REPLY_UNREADABLE", 0))
        assertNull(AiBubblePolicy.evidenceRetryDelay("INCOMING_CHANGED", 0))
        assertNull(AiBubblePolicy.evidenceRetryDelay("PERSONA_CHANGED", 0))
    }

    @Test fun providerBalanceAndDailyBudgetDoNotCountAsFailuresOrAllowCannedFallback() {
        for (failure in listOf(AiFailurePolicy.Failure(402), AiFailurePolicy.Failure(-2, AiFailurePolicy.DAILY_BUDGET_EXHAUSTED))) {
            assertFalse(failure.permitsFallback)
            assertFalse(failure.countsAsServiceFailure)
        }
        assertTrue(AiFailurePolicy.Failure(-1).countsAsServiceFailure)
        assertEquals("没有可发送正文", AiFailurePolicy.Failure(200, "没有可发送正文").reason)
        assertFalse(AiFailurePolicy.Failure(200, "只返回推理内容").reason.contains("网络"))
    }

    @Test fun hardBudgetBlockCannotFallThroughToRulesOrFallbackButRuleFirstStillWorks() {
        for (matched in listOf(false, true)) {
            val input = ReplyInput(ruleMatched = matched, aiReady = true, fallbackEnabled = true,
                mode = 3, aiHardBlockReason = "今日预算不足")
            assertEquals(ReplySource.NONE, ReplyPipeline.decide(input).source)
        }
        val ruleFirst = ReplyInput(ruleMatched = true, aiReady = true, mode = 2, aiHardBlockReason = "预算不足")
        assertEquals(ReplySource.RULE, ReplyPipeline.decide(ruleFirst).source)
        assertEquals(ReplySource.NONE, ReplyPipeline.decide(ruleFirst.copy(ruleMatched = false, fallbackEnabled = true)).source)
    }

    @Test fun cleanCasualDraftSkipsReviewButKnownIssuesAndContentReviewsStay() {
        assertFalse(AiReviewPolicy.shouldReview(false, true, AiChatStylePolicy.Move.RESPOND, false))
        assertTrue(AiReviewPolicy.shouldReview(true, false, AiChatStylePolicy.Move.RESPOND, false))
        assertTrue(AiReviewPolicy.shouldReview(false, true, AiChatStylePolicy.Move.EXPLAIN, false))
        assertTrue(AiReviewPolicy.shouldReview(false, true, AiChatStylePolicy.Move.RESPOND, true))
    }
}
