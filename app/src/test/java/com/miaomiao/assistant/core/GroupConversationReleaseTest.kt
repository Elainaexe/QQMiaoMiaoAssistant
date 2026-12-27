package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupConversationReleaseTest {
    private fun bubble(text: String, sender: String?, top: Int = 800) = UnreadMessageSelector.Bubble(text, top, 80, 700, sender)
    private fun decide(text: String = "这游戏好玩", strategy: Int = 1, mentioned: Boolean = false,
                       addressed: Boolean = false, formation: String? = null, copy: Boolean = true,
                       interject: Boolean = true, quiet: Boolean = false, hot: Int = 6,
                       gap: Long = 300_000, quota: Boolean = true, roll: Int = 0) =
        GroupParticipationPolicy.decide(text, strategy, mentioned, addressed, formation, copy, interject, quiet, hot, gap, quota, roll)
    private fun check(gate: AiGroupGate, now: Long, max: Int = 2) =
        gate.check("猫娘", emptyList(), emptyList(), false, now, 0, 0, max)

    @Test fun truncatedListPreviewLocatesTheCompleteOlderMessageInsteadOfPlusOne() {
        val full = "卡猫娘千万不要玩命运吧唧，这是一条完整消息"
        val found = GroupMentionPolicy.locate("[有人@我]墨水: 卡猫娘千万不要玩命运…",
            listOf(bubble(full, "墨水"), bubble("+1", "乙", 1000)), 1080, 2344)
        assertEquals(full, found?.text)
        assertEquals("墨水", found?.sender)
        assertTrue(MentionDetector.forMessage(full, "[有人@我]墨水: 卡猫娘千万不要玩命运…", "", "本鱼"))
        assertFalse(MentionDetector.forMessage("+1", "[有人@我]墨水: 1", "", "本鱼"))
    }

    @Test fun olderShortMentionRequiresTheRightSpeakerAndAmbiguousLongCopiesAreRejected() {
        assertNull(GroupMentionPolicy.locate("[有人@我]甲: 1", listOf(bubble("1", null)), 1080, 2344))
        assertNull(GroupMentionPolicy.locate("[有人@我]甲: 1", listOf(bubble("1", "乙")), 1080, 2344))
        assertEquals("甲", GroupMentionPolicy.locate("[有人@我]甲: 1", listOf(bubble("1", "甲")), 1080, 2344)?.sender)
        assertNull(GroupMentionPolicy.locate("[有人@我]甲: 今天一起玩游戏", listOf(
            bubble("今天一起玩游戏", null), bubble("今天一起玩游戏", null, 1100)), 1080, 2344))
    }

    @Test fun prefixMatchDoesNotTreatAShortDigitAsAnyOtherMessage() {
        assertFalse(GroupMentionPolicy.matches("1", "11"))
        assertFalse(GroupMentionPolicy.matches("+1", "1"))
        assertFalse(GroupMentionPolicy.matches("一起玩", "一起玩游戏"))
        assertTrue(GroupMentionPolicy.matches("今天一起玩游戏...", "今天一起玩游戏吧"))
        assertFalse(GroupMentionPolicy.matches("", "来聊天"))
    }

    @Test fun latestSameTextHasPositionalSpeakerEvidenceWhileHistoricalMatchingStaysConservative() {
        val bubbles = listOf(bubble("1", "甲"), bubble("1", "乙", 1000))
        assertEquals("乙", GroupSpeakerPolicy.resolveLatest("1", true, bubbles, 1080, 2344))
        assertNull(GroupSpeakerPolicy.resolve("1", true, bubbles, 1080, 2344, "甲: 1"))
        assertTrue(GroupMentionPolicy.matches("原始长消息的正文…", "@本鱼 原始长消息的正文还没有结束"))
        assertTrue(MentionDetector.mentionsMe("@全体成员 @本鱼 你好", "本鱼"))
    }

    @Test fun pendingMentionSurvivesReadBadgeButOnlyRetriesOnceWithinAMinute() {
        val pending = PendingGroupMentions()
        pending.offer("群", "甲: 原文", "[有人@我]", 1000)
        assertTrue(pending.failed("群", 2000))
        assertNull(pending.ready("群", 3000))
        assertTrue(pending.waiting("群", "甲: 原文", 3000))
        assertFalse(pending.waiting("群", "乙: 新消息", 3000))
        assertNotNull(pending.ready("群", 7000))
        pending.offer("群", "甲: 原文", "[有人@我]", 7000)
        assertFalse(pending.failed("群", 8000))
        assertNull(pending.ready("群", 15_000))
        assertNull(pending.ready("群", 61_001))
        assertTrue(pending.waiting("群", "甲: 原文", 61_001)) // Pending expires; failed-search cache remains.
    }

    @Test fun newMentionReplacesAnExhaustedPendingAnchor() {
        val pending = PendingGroupMentions()
        pending.offer("群", "甲: 旧文", "@", 1000)
        pending.failed("群", 2000); pending.failed("群", 7000)
        assertEquals(0, pending.offer("群", "乙: 新文", "@", 8000).attempts)
        pending.remove("群")
        assertNull(pending.ready("群", 8000))
    }

    @Test fun currentMentionWinsOverFormationAndInterjection() {
        assertEquals(GroupParticipationPolicy.Action.REPLY, decide("11", mentioned = true, formation = "队形").action)
        assertEquals(GroupParticipationPolicy.Action.REPLY, decide(strategy = 0, mentioned = true).action)
        assertEquals(GroupParticipationPolicy.Action.FOLLOW, decide(formation = "这游戏好玩").action)
        assertEquals("这游戏好玩", decide(formation = "这游戏好玩").copyText)
    }

    @Test fun standardDoesNotAnswerPlusOneOrOrdinaryChatOnEveryUnread() {
        for (text in listOf("1", "+1", "11", "？", "大家在说什么"))
            assertEquals(text, GroupParticipationPolicy.Action.SKIP, decide(text, hot = 0).action)
        assertEquals(GroupParticipationPolicy.Action.REPLY, decide(strategy = 2, hot = 0).action)
    }

    @Test fun conservativeDisablesCopyAndInterjectButAcceptsExplicitAddressing() {
        assertEquals(GroupParticipationPolicy.Action.SKIP, decide(strategy = 0, formation = "这游戏好玩").action)
        assertEquals(GroupParticipationPolicy.Action.REPLY, decide(strategy = 0, addressed = true).action)
        assertTrue(GroupParticipationPolicy.addressed("本鱼，来聊聊", "本鱼"))
        assertFalse(GroupParticipationPolicy.addressed("你觉得呢？", "本鱼"))
        assertFalse(GroupParticipationPolicy.addressed("本鱼助手，来聊聊", "本鱼"))
    }

    @Test fun interjectionHasProbabilityGapAndQuotaAndSceneGates() {
        assertEquals(GroupParticipationPolicy.Action.INTERJECT, decide().action)
        for (d in listOf(decide(roll = 15), decide(gap = 59_999), decide(hot = 5), decide(quota = false),
            decide(interject = false), decide(quiet = true))) assertEquals(GroupParticipationPolicy.Action.SKIP, d.action)
        assertEquals(GroupParticipationPolicy.Action.SKIP, decide(copy = false, formation = "队形", interject = false).action)
    }

    @Test fun copyRejectsNumbersEmojiMentionsAndSeriousRequests() {
        for (text in listOf("1", "+1", "＋1", "11", "123456", "🐋", "[动画表情]", "!!!", "@本鱼 你好", "别复读了", "帮我解决这个错误"))
            assertFalse(text, GroupParticipationPolicy.canCopy(text))
        assertTrue(GroupParticipationPolicy.canCopy("卡猫娘千万不要玩命运"))
        assertEquals(GroupParticipationPolicy.formationKey("一起玩！ＡＢＣ"), GroupParticipationPolicy.formationKey("一起玩 abc"))
    }

    @Test fun threeDistinctPeopleSupplyFormationAndRepeatedSamplingDoesNotInflateActivity() {
        val samples = GroupConversationSamples()
        val page = listOf(bubble("卡猫娘千万不要玩命运", "甲"), bubble("卡猫娘千万不要玩命运", "乙", 950),
            bubble("卡猫娘千万不要玩命运", "丙", 1100))
        samples.observe("群", page, 1080, 2344, 1000, 3)
        repeat(10) { samples.observe("群", page, 1080, 2344, 2000 + it.toLong(), 3) }
        assertEquals(3, samples.recent("群", 3000).size)
        assertEquals(page.last().text, samples.formation("群", page.last().text, 3000))
        assertNull(samples.formation("群", page.last().text, 122_000))
        assertNull(samples.formation("其他群", page.last().text, 3000))
    }

    @Test fun onePersonRepeatingAndUnknownAvatarsDoNotSupplyThreePeople() {
        for (names in listOf(listOf("甲", "甲", "甲"), listOf(null, null, null), listOf("甲", "乙", null))) {
            val samples = GroupConversationSamples()
            samples.observe("群", names.mapIndexed { i, n -> bubble("一起玩游戏", n, 600 + i * 150) }, 1080, 2344, 1000, 3)
            assertNull(samples.formation("群", "一起玩游戏", 1000))
        }
    }

    @Test fun justObservedMessagesStillCountWhenTheTickClockIsSlightlyBehind() {
        val samples = GroupConversationSamples()
        val page = listOf(bubble("一起玩游戏", "甲"), bubble("一起玩游戏", "乙", 900), bubble("一起玩游戏", "丙", 1000))
        samples.observe("群", page, 1080, 2344, 1000, 3)
        assertEquals(3, samples.recent("群", 900).size)
        assertEquals("一起玩游戏", samples.formation("群", "一起玩游戏", 900))
    }

    @Test fun openingHistoryWithoutUnreadOrScrollingDisjointPagesDoesNotInventNewMessages() {
        val samples = GroupConversationSamples()
        samples.observe("群", listOf(bubble("旧消息", "甲")), 1080, 2344, 1000)
        samples.observe("群", listOf(bubble("更旧消息", "乙")), 1080, 2344, 2000)
        assertTrue(samples.recent("群", 2000).isEmpty())
        samples.observe("群", listOf(bubble("更旧消息", "乙"), bubble("新来信", "丙", 1000)), 1080, 2344, 3000)
        assertEquals(listOf("新来信"), samples.recent("群", 3000).map { it.text })
    }

    @Test fun firstPageOnlyCountsTheExplicitUnreadSuffix() {
        val samples = GroupConversationSamples()
        samples.observe("群", listOf(bubble("过去", "甲"), bubble("刚来", "乙", 1000)), 1080, 2344, 1000, 1)
        assertEquals(listOf("刚来"), samples.recent("群", 1000).map { it.text })
        assertFalse(samples.recent("群", 1000).single().liveAppend)
    }

    @Test fun quotaRoundTripKeepsHoursAndDoesNotSavePlaintextGroupNames() {
        val gate = AiGroupGate()
        gate.markSent("猫娘", 1000); gate.markSent("猫娘", 2000)
        val encoded = gate.encode(3000)
        assertFalse(encoded.contains("猫娘"))
        val restored = AiGroupGate()
        assertEquals(1, restored.restore(encoded, 3000))
        assertEquals(AiGroupGate.Gate.HOURLY, check(restored, 3000).gate)
        assertTrue(check(restored, 3000, max = 3).allowed)
        assertEquals(1000L, restored.sinceLastSent("猫娘", 3000))
        assertTrue(check(restored, 3_602_000).allowed)
    }

    @Test fun clockRollbackRetainsUsedQuotaAndDoesNotCreateANegativeGap() {
        val gate = AiGroupGate()
        gate.markSent("猫娘", 100_000); gate.markSent("猫娘", 101_000)
        val restored = AiGroupGate()
        restored.restore(gate.encode(102_000), 10_000)
        assertFalse(check(restored, 10_000).allowed)
        assertEquals(0L, restored.sinceLastSent("猫娘", 10_000))
        assertTrue(check(restored, 3_610_000).allowed)
    }

    @Test fun anInterjectionUpdatesSharedCooldownWithoutSpendingMentionQuota() {
        val regular = AiGroupGate(); val interject = AiGroupGate()
        regular.markSent("猫娘", 1000, countQuota = false)
        interject.markSent("猫娘", 1000)
        assertTrue(check(regular, 2000, 1).allowed)
        assertFalse(check(interject, 2000, 1).allowed)
        assertEquals(1000L, regular.sinceLastSent("猫娘", 2000))
    }

    @Test fun expiredQuotaIsPrunedAndMalformedStateCannotPartiallyReplaceAValidGate() {
        val gate = AiGroupGate(); gate.markSent("猫娘", 1000)
        val restored = AiGroupGate()
        assertEquals(0, restored.restore(gate.encode(1000), 3_601_000))
        try { gate.restore("[[\"broken\",123,[]]]", 2000); fail("must reject invalid hash") } catch (_: IllegalArgumentException) { }
        assertFalse(check(gate, 2000, 1).allowed)
    }

    @Test fun quoteTextAndNicknameAcrossNewlinesCannotBypassMentionCooldown() {
        assertFalse(MentionDetector.mentionsMe("他说「@本鱼 你好」", "本鱼"))
        assertFalse(MentionDetector.mentionsMe("> @本鱼 旧消息\n我没叫你", "本鱼"))
        assertFalse(MentionDetector.mentionsMe("@\n本鱼 你好", "本鱼"))
        assertTrue(MentionDetector.mentionsMe("＠本鱼 你好", "本鱼"))
        assertTrue(MentionDetector.mentionsMe("@本鱼 认真说", "本鱼"))
    }

    @Test fun quotedAccessibilitySubtreeIsNotACurrentIncomingBubble() {
        val nodes = listOf(
            ChatPageReader.Node(ChatPageReader.Bounds(100, 100, 500, 180), text = "群"),
            ChatPageReader.Node(ChatPageReader.Bounds(80, 600, 800, 900), leaf = false, resourceId = "qq:id/reply_source"),
            ChatPageReader.Node(ChatPageReader.Bounds(100, 700, 700, 800), text = "@本鱼 旧内容", parentIndex = 1),
            ChatPageReader.Node(ChatPageReader.Bounds(100, 1000, 700, 1100), text = "现在没叫你"),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 2000, 900, 2100), editable = true))
        val page = ChatPageReader.read(nodes, 1080, 2344)!!
        assertEquals("现在没叫你", page.latestText)
        assertFalse(page.bubbles.any { it.text.contains("旧内容") })
    }

    @Test fun nestedAvatarHasAnExplainableEvidenceSource() {
        val nodes = listOf(
            ChatPageReader.Node(ChatPageReader.Bounds(0, 650, 1080, 1050), leaf = false),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 700, 120, 820), parentIndex = 0, leaf = false),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 700, 120, 820), parentIndex = 1, description = "墨水的头像"),
            ChatPageReader.Node(ChatPageReader.Bounds(150, 800, 700, 950), parentIndex = 0, text = "你好"))
        val result = GroupSpeakerPolicy.pageSenderEvidence(nodes.last(), "你好", nodes, 1080, 2344, false, nodes.groupBy { it.parentIndex })
        assertEquals("墨水", result.name)
        assertEquals("avatar", result.source)
    }

    @Test fun speakerPrefixBudgetAlwaysKeepsTheCompleteLatestShortBody() {
        val burst = IncomingBurst(List(5) { "正文".repeat(10) }, evidence = "page", complete = true, missing = 0,
            senders = List(5) { "名字".repeat(10) })
        assertTrue(burst.memoryText().endsWith(burst.latest))
        assertTrue(burst.memoryText(300).endsWith(burst.latest))
        assertTrue(burst.memoryText().length <= 500)
    }
}
