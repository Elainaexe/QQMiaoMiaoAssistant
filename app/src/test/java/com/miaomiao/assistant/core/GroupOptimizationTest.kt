package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupOptimizationTest {
    private val now = 50_000L
    private val follow = GroupTurnSelector.Turn("那你为什么这样说？", "甲", "current", now,
        GroupTurnSelector.Kind.ORDINARY)
    private val other = follow.copy(text = "今晚几点集合？", sender = "乙", id = "other")
    private fun message(text: String, sender: String? = "甲", at: Long = now, outgoing: Boolean = false) =
        GroupConversationSamples.Message(text, sender, at, outgoing = outgoing)
    private val exchange get() = listOf(message("之前的问题", at = now - 2000),
        message("先前的回答", null, now - 1000, true), message(follow.text))
    private fun plan(text: String, count: Int = 1, busy: Boolean = false, roll: Int = 0) =
        AiBubblePolicy.replyPlan(true, count, false, roll, group = true, incoming = text, busy = busy)
    private fun window(cache: GroupTurnSelector.Abstentions, turns: List<GroupTurnSelector.Turn> = listOf(follow, other),
                       context: List<GroupConversationSamples.Message> = exchange,
                       chat: String = "群一", generation: Long = 1, model: String = "test-model") =
        cache.window(chat, generation, listOf("https://example.test", model), turns, context)

    @Test fun sameMemberFollowingOurReplyUsesLocalSelection() {
        assertEquals(follow, GroupTurnSelector.localFollowUp(listOf(other, follow), exchange, now))
    }

    @Test fun anotherMembersConversationCannotBecomeOurFollowUp() {
        assertNull(GroupTurnSelector.localFollowUp(listOf(other, follow),
            exchange.mapIndexed { i, m -> if (i == 0) m.copy(sender = "乙") else m }, now))
        assertFalse(GroupTurnFocus.directFollowUp(follow.text, null, exchange, now))
    }

    @Test fun interveningIncomingAndLaterDiscussionNeedRemoteSelection() {
        assertNull(GroupTurnSelector.localFollowUp(listOf(other, follow),
            exchange.dropLast(1) + message("插入的消息", "乙") + exchange.last(), now))
        assertNull(GroupTurnSelector.localFollowUp(listOf(other, follow), exchange + message(other.text, "乙"), now))
    }

    @Test fun duplicateBodyEvidenceCannotSelectTheWrongOccurrence() {
        assertNull(GroupTurnSelector.localFollowUp(listOf(other, follow), listOf(message(follow.text, at = 1)) + exchange, now))
        assertNull(GroupTurnSelector.localFollowUp(listOf(follow, follow.copy(id = "duplicate")), exchange, now))
    }

    @Test fun multipleOwnBubblesStillBelongToTheSameMemberExchange() {
        val multi = exchange.take(2) + message("第二条回答", null, now - 500, true) + exchange.last()
        assertEquals(follow, GroupTurnSelector.localFollowUp(listOf(other, follow), multi, now))
    }

    @Test fun staleFutureAndReorderedEvidenceCannotBypassSelection() {
        assertNull(GroupTurnSelector.localFollowUp(listOf(follow.copy(at = now - 30_001)), exchange, now))
        assertNull(GroupTurnSelector.localFollowUp(listOf(follow.copy(at = now + 1)), exchange, now))
        for (time in listOf(now - 30_001, now + 1)) {
            assertFalse(GroupTurnFocus.directFollowUp(follow.text, "甲", exchange.mapIndexed { i, m ->
                if (i == 1) m.copy(at = time) else m }, now))
        }
        assertFalse(GroupTurnFocus.directFollowUp(follow.text, "甲", exchange.mapIndexed { i, m ->
            if (i == 0) m.copy(at = now) else m }, now))
    }

    @Test fun mentionsAndCallsKeepPriorityOverLocalFollowUp() {
        for (kind in listOf(GroupTurnSelector.Kind.MENTION, GroupTurnSelector.Kind.CALL)) {
            assertNull(GroupTurnSelector.localFollowUp(listOf(other.copy(kind = kind), follow), exchange, now))
        }
    }

    @Test fun ordinaryIndependentQuestionIsNeverAssumedToAddressUs() {
        assertNull(GroupTurnSelector.localFollowUp(listOf(other),
            exchange.dropLast(1) + message(other.text, "乙"), now))
    }

    @Test fun onlySuccessfulExplicitZeroCanPopulateAbstentionCache() {
        assertTrue(GroupTurnSelector.abstained(200, " 0\n"))
        for (code in listOf(-4, -1, 0, 400, 429, 500)) assertFalse(GroupTurnSelector.abstained(code, "0"))
        for (output in listOf(null, "", "旁听", "0，因为不需要回复", "1", "00"))
            assertFalse(GroupTurnSelector.abstained(200, output))
    }

    @Test fun repeatedViewportMayReuseAbstentionUntilExactExpiry() {
        val cache = GroupTurnSelector.Abstentions()
        val key = window(cache)
        assertFalse(cache.contains(key, now))
        cache.remember(key, now)
        assertTrue(cache.contains(window(cache, turns = listOf(follow.copy(id = "scan2", at = now + 1), other)), now + 1))
        assertTrue(cache.contains(key, now + 9999))
        assertFalse(cache.contains(key, now + 10_000))
    }

    @Test fun conversationGenerationAndServiceChangesInvalidateAbstention() {
        val cache = GroupTurnSelector.Abstentions()
        cache.remember(window(cache), now)
        for (key in listOf(window(cache, chat = "群二"), window(cache, generation = 2), window(cache, model = "other"),
            window(cache).copy(service = listOf("https://other.test", "test-model")))) {
            assertFalse(cache.contains(key, now + 1))
        }
    }

    @Test fun newContentSenderOrFreshSameTextObservationInvalidatesAbstention() {
        val cache = GroupTurnSelector.Abstentions()
        cache.remember(window(cache), now)
        val changed = listOf(window(cache, turns = listOf(follow.copy(text = "继续解释这个"), other)),
            window(cache, turns = listOf(follow.copy(sender = "丙"), other)),
            window(cache, context = exchange + message("新消息", "乙")),
            window(cache, context = exchange.dropLast(1) + exchange.last().copy(at = now + 1)),
            window(cache, context = exchange.dropLast(1) + exchange.last().copy(outgoing = true)),
            window(cache, turns = listOf(follow.copy(kind = GroupTurnSelector.Kind.MENTION), other)))
        changed.forEach { assertFalse(cache.contains(it, now + 1)) }
    }

    @Test fun cacheIsBoundedAndClearedAndRejectsBackwardClock() {
        val cache = GroupTurnSelector.Abstentions(capacity = 2)
        val keys = (1..3).map { window(cache, chat = "群$it") }
        keys.forEach { cache.remember(it, now) }
        assertFalse(cache.contains(keys[0], now))
        assertTrue(cache.contains(keys[1], now))
        assertFalse(cache.contains(keys[1], now - 1))
        cache.clear()
        assertFalse(cache.contains(keys[2], now))
    }

    @Test fun cacheSnapshotsMutableInputs() {
        val cache = GroupTurnSelector.Abstentions()
        val turns = mutableListOf(follow, other)
        val messages = exchange.toMutableList()
        val key = window(cache, turns, messages)
        cache.remember(key, now)
        turns.clear()
        messages.clear()
        assertTrue(cache.contains(window(cache), now))
    }

    @Test fun shortGroupResponsesNeverPadEvenWithHighRandomRoll() {
        for (roll in 0..99) {
            for (text in listOf("收到", "好啊", "谢谢啦", "今天挺开心的")) {
                assertEquals(1, plan(text, roll = roll).targetCount)
                assertTrue(plan(text, roll = roll).flexible)
            }
        }
    }

    @Test fun busyGroupCapsOrdinaryBatchAndRetainsRoomForExplicitExplanation() {
        assertEquals(1, plan("今天挺开心的", 5, busy = true, roll = 99).targetCount)
        assertEquals(2, plan("帮我分析这份需求", 5, busy = true, roll = 99).targetCount)
        assertEquals(3, plan("请详细解释原理和步骤", 5, roll = 99).targetCount)
        assertEquals(2, plan("好啊", 5, roll = 99).targetCount)
    }

    @Test fun disabledModeInterjectionsAndUserBubbleLimitRemainEffective() {
        assertEquals(1, AiBubblePolicy.replyPlan(false, 5, false, 99, group = true, incoming = "详细解释").targetCount)
        assertEquals(1, AiBubblePolicy.replyPlan(true, 5, true, 99, group = true, incoming = "详细解释").targetCount)
        assertEquals(2, AiBubblePolicy.replyPlan(true, 5, false, 99, maxBubbles = 2,
            group = true, incoming = "详细解释").targetCount)
    }

    @Test fun privateReplyDistributionStaysUnchanged() {
        for (count in 1..5) for (roll in 0..99) {
            assertEquals(AiBubblePolicy.plan(true, count, roll),
                AiBubblePolicy.replyPlan(true, count, false, roll, incoming = "收到", busy = true))
        }
    }

    @Test fun completeShortGroupAnswerDoesNotCauseCountOnlyReview() {
        val group = plan("详细解释", 5, roll = 99)
        assertNull(AiBubblePolicy.countIssue("确认了，明天十点开始", group))
        assertNull(AiBubblePolicy.countIssue("先安装依赖\n再启动服务", group))
        val prompt = AiBubblePolicy.instruction(group)
        assertTrue(prompt.contains("最多回复 3 条"))
        assertTrue(prompt.contains("不为凑数量补追问"))
        assertTrue(prompt.contains("不省略关键答案"))
        assertNotNull(AiBubblePolicy.countIssue("确认了", AiBubblePolicy.plan(true, 5, 99)))
    }

    @Test fun activityMeasurementUsesObservedPeopleAndFreshIncomingOnly() {
        val busy = (0..5).map { message("消息$it", "成员${it % 3}", now - it) }
        assertTrue(GroupAudience.measure(busy, now).busy)
        assertFalse(GroupAudience.measure(busy.map { it.copy(sender = "同一人") }, now).busy)
        assertFalse(GroupAudience.measure(busy.map { it.copy(outgoing = true) }, now).busy)
        assertFalse(GroupAudience.measure(busy.map { it.copy(at = now - 120_001) }, now).busy)
    }

    @Test fun singleBubblePreservesCodeListsAndLinksWithoutFlattening() {
        val samples = listOf("```python\nif ready:\n    run()\n```", "1. 准备材料\n2. 执行检查",
            "https://example.test/a\n这是链接的说明")
        val single = plan("收到")
        val disabled = AiBubblePolicy.replyPlan(false, 1, false, group = true)
        for (p in listOf(single, disabled)) for (sample in samples) {
            assertEquals(sample, AiBubblePolicy.clean(sample, p))
            assertEquals(listOf(sample), AiBubblePolicy.split(sample, p.enabled, p.targetCount))
        }
        assertEquals("收到 谢谢", AiBubblePolicy.clean("收到\n谢谢", single))
    }
}
