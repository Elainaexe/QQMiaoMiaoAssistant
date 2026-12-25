package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupFloodRegressionTest {
    private fun bubble(text: String, top: Int, sender: String? = "甲") =
        UnreadMessageSelector.Bubble(text, top, 100, 500, sender)
    private fun message(text: String, sender: String? = "甲") =
        GroupConversationSamples.Message(text, sender, 1000)

    @Test fun nicknameCallSurvivesOrdinaryChatterButDoesNotOutrankMention() {
        val cat = PersonaCatalog.selectedAi("猫娘", "cat", false).ai
        val self = SelfIdentity.names("肥肥的鱼", "群", cat)
        fun identity(vararg others: String) = GroupTurnSelector.Identity(self, cat, emptyList(), others.toList())
        val who = identity()
        val rows = listOf("大肥鱼你觉得呢", "几点集合？", "@肥肥的鱼 在吗", "还有谁来？").mapIndexed { i, body ->
            GroupTurnSelector.Turn(body, "成员$i", "id$i", 1000L, who.kind(body))
        }
        assertEquals(rows[0], GroupTurnSelector.direct(rows.take(2)))
        assertEquals(rows[2], GroupTurnSelector.direct(rows))
        assertEquals(1000L, rows[0].burst().selectedAt)
        assertNull(rows[0].burst().verifiedMentionAt)
        for (body in listOf("说的是大肥鱼", "大肥鱼今天被提到了", "@别人 大肥鱼", "> 大肥鱼 在吗"))
            assertEquals(body, GroupTurnSelector.Kind.ORDINARY, who.kind(body))
        assertEquals(GroupTurnSelector.Kind.ORDINARY, identity("大肥鱼").kind("大肥鱼 在吗"))
    }

    @Test fun unreadPreviewIncludesSubsequentArrivalsButStopsAtOwnBubble() {
        val page = listOf(bubble("之前的话", 100), bubble("我的回复", 200).copy(left = 700, right = 900),
            bubble("旧话题", 300), bubble("大肥鱼在吗", 400), bubble("几点集合？", 500, "乙"),
            bubble("我还没出门", 600), bubble("屏外消息", 3000))
        val rows = GroupTurnSelector.unread(page, 1080, 2344, 2, "乙: 几点集合？")
        assertEquals(page.subList(3, 6), rows)
        assertEquals(page.subList(2, 6), GroupTurnSelector.unread(page, 1080, 2344, 99, ""))
        assertTrue(GroupTurnSelector.unread(page, 1080, 2344, 0, "").isEmpty())
    }

    @Test fun choiceUsesOnlyStrictMessageNumbersAndDoesNotExposeSenderFields() {
        val rows = (1..15).map {
            GroupTurnSelector.Turn("第$it 场几点开会？", "昵称${it % 2}", "secret$it", 42, GroupTurnSelector.Kind.ORDINARY)
        }
        val options = GroupTurnSelector.candidates(rows + listOf("@他人 你呢", "[图片]", "接个梗", "别回了").map { rows[0].copy(text = it) })
        assertEquals(rows.takeLast(12), options)
        val prompt = GroupTurnSelector.prompt(options).last().second
        assertFalse(prompt.contains("昵称"))
        assertFalse(prompt.contains("secret"))
        assertEquals(options.first(), GroupTurnSelector.choice(options, " 1\n"))
        assertEquals(options.last(), GroupTurnSelector.choice(options, "12"))
        for (bad in listOf(null, "0", "-1", "13", "01", "+1", "1 2", "选1", "1\n回答", "999999999999"))
            assertNull(GroupTurnSelector.choice(options, bad))
    }

    @Test fun groupChoicePromptCarriesRecentContextAsDataButOnlyCandidatesAreSelectable() {
        val turns = listOf(GroupTurnSelector.Turn("几点见", "甲", "id1", 1000, GroupTurnSelector.Kind.ORDINARY))
        val context = listOf(GroupConversationSamples.Message("先把时间定下来", "乙", 900))
        val prompt = GroupTurnSelector.prompt(turns, context).last().second
        assertTrue(prompt.contains("近期上下文"))
        assertTrue(prompt.contains("先把时间定下来"))
        assertTrue(prompt.contains("候选来信"))
        assertTrue(prompt.contains("几点见"))
        assertEquals(turns.single(), GroupTurnSelector.choice(turns, "1"))
        assertNull(GroupTurnSelector.choice(turns, "0"))
    }

    @Test fun queuedMentionKeepsOriginalObservationTimeAndNotificationsDoNotInventIt() {
        val queue = DeferredIncoming()
        queue.offerChat("群", true, "@鱼 在吗", 1000, occurrenceId = "a", sender = "甲", priority = true, verified = true)
        queue.offerChat("群", true, "@鱼 还有我", 1100, occurrenceId = "b", priority = true)
        repeat(80) { queue.offerChat("群", true, "新消息$it", 1200L + it) }
        val first = queue.peekBatch("群", true, 32000) { it.startsWith("@鱼") }!!
        assertEquals(1000L, first.verifiedMentionAt)
        queue.consumeSelected("群", true, first, 32000)
        val next = queue.peekBatch("群", true, 32000) { it.startsWith("@鱼") }!!
        assertEquals("@鱼 还有我", next.latest)
        assertNull(next.verifiedMentionAt)
        assertTrue(queue.groupWindow("另一个群", 32000).isEmpty())
    }

    @Test fun selectedOrdinaryTurnStaysBoundToOneVisibleSpeakerUntilInterrupted() {
        val now = System.currentTimeMillis()
        val target = bubble("几点集合？", 200)
        val other = bubble("今天天气不错", 400, "乙")
        fun latest(page: List<UnreadMessageSelector.Bubble>, at: Long = now) =
            GroupIncomingScorer.replyEvidence(page, 1080, 2344, AiBubblePolicy.Continuation(
                target.text, "", false, sender = "甲", group = true, selectedAt = at), listOf("鱼")) { false }.latestIncoming
        assertEquals(target.text, latest(listOf(target, other)))
        assertNull(latest(listOf(target, other), now - 31_000))
        assertNull(latest(listOf(other)))
        assertNull(latest(listOf(target.copy(sender = "乙"))))
        assertNull(latest(listOf(target, other.copy(text = target.text))))
        assertNull(latest(listOf(target, bubble("不用回了", 400))))
        assertNull(latest(listOf(target, bubble("改时间了", 400))))
        assertEquals("@鱼 等等", latest(listOf(target, other.copy(text = "@鱼 等等"))))
    }

    @Test fun pickingIgnoresOnlyTheCancelledAuthorsRequest() {
        val target = bubble("@鱼 在吗", 200)
        val next = bubble("@鱼 还有我", 400, "乙")
        fun pick(sender: String) = GroupIncomingScorer.pick(
            listOf(target, next, bubble("@鱼 别回了", 600, sender)), 1080, 2344, listOf("鱼")) { false }
        assertEquals(next, pick("甲"))
        assertEquals(target, pick("乙"))
        assertEquals(target, pick("丙"))
    }

    @Test fun selectedMentionSurvivesFloodOfOtherMembersIncludingNewMentionsAndVideo() {
        val target = bubble("@肥肥的鱼 在吗", 300, "孙笑")
        val page = listOf(target, bubble("@肥肥的鱼 新问题", 500, "大肥鱼"),
            bubble("其他话题", 800), bubble("[图片]", 1000), bubble("[视频]", 1300))
        val turn = AiBubblePolicy.Continuation(target.text, "", false, true, target.sender, true)
        val evidence = GroupIncomingScorer.replyEvidence(page, 1080, 2344, turn, listOf("肥肥的鱼")) { false }
        assertEquals(target.text, evidence.latestIncoming)
        assertNull(AiBubblePolicy.continuationBlockReason(turn, evidence.latestIncoming, evidence.visibleOutgoing))
    }

    @Test fun temporarilyUnreadableSenderDoesNotInvalidateUniqueBodyButConflictingSenderDoes() {
        val turn = AiBubblePolicy.Continuation("@鱼 你好", "", false, true, "甲", true)
        for (sender in listOf(null, "甲", "乙")) {
            val evidence = GroupIncomingScorer.replyEvidence(listOf(bubble(turn.incoming, 300, sender),
                bubble("普通话", 600)), 1080, 2344, turn, listOf("鱼")) { false }
            assertEquals(sender != "乙", evidence.latestIncoming == turn.incoming)
        }
    }

    @Test fun onlySelectedAuthorsExplicitCancellationStopsTheMention() {
        val turn = AiBubblePolicy.Continuation("@鱼 回我", "", false, true, "甲", true)
        for ((text, sender, stopped) in listOf(Triple("别回了", "甲", true),
            Triple("@鱼 不用回复了", "甲", true), Triple("别回了", "乙", false),
            Triple("@鱼 新的问题", "乙", false), Triple("别回头看", "甲", false))) {
            val evidence = GroupIncomingScorer.replyEvidence(listOf(bubble(turn.incoming, 300),
                bubble(text, 600, sender)), 1080, 2344, turn, listOf("鱼")) { false }
            assertEquals(text, stopped, evidence.latestIncoming != turn.incoming)
        }
    }

    @Test fun newPictureArrivingDuringGenerationBlocksDeicticQuestionAtSendTime() {
        val turn = AiBubblePolicy.Continuation("@鱼 这是什么？", "", false, true, "甲", true)
        val page = listOf(bubble(turn.incoming, 300), bubble("[图片]", 600))
        val evidence = GroupIncomingScorer.replyEvidence(page, 1080, 2344, turn, listOf("鱼")) { false }
        assertNull(evidence.latestIncoming)
        assertNotNull(AiBubblePolicy.continuationBlockReason(turn, evidence.latestIncoming, evidence.visibleOutgoing))
    }

    @Test fun mediaQuestionsAreSkippedEvenWhenMentionedAndWithoutVisiblePlaceholder() {
        for (text in listOf("@肥肥的鱼 图里是什么", "这个视频讲了什么", "这张照片里是谁？", "看一下这张图",
            "图片上面的字读出来", "你看这图好笑吗", "分析视频内容", "截图里面这个什么意思", "[图片]这是什么", "[视频]这是谁？"))
            assertNotNull(text, GroupMediaQuestionPolicy.reason(text))
    }

    @Test fun ordinaryTextQuestionsAboutMediaFeaturesRemainAnswerable() {
        for (text in listOf("图片怎么发送", "视频怎么压缩", "怎么发截图", "这是什么算法？", "今天吃啥", "我发了一张图"))
            assertNull(text, GroupMediaQuestionPolicy.reason(text))
    }

    @Test fun deicticQuestionsRequireAdjacentMediaFromSameOrUnknownSpeaker() {
        val text = "@鱼 这是谁？"
        assertNotNull(GroupMediaQuestionPolicy.reason(text, "甲", listOf(message("[图片]"), message(text))))
        assertNotNull(GroupMediaQuestionPolicy.reason(text, "甲", listOf(message(text), message("[视频]"))))
        assertNull(GroupMediaQuestionPolicy.reason(text, "甲", listOf(message("[图片]", "乙"), message(text))))
        assertNull(GroupMediaQuestionPolicy.reason(text, "甲", listOf(message("[图片]"), message("其他说明"), message(text))))
        assertNull(GroupMediaQuestionPolicy.reason(text, "甲", listOf(message("[图片]").copy(outgoing = true), message(text))))
    }

    @Test fun deferredMentionIsRetainedAcrossMoreThanFiveNewMessagesAndConsumedIndividually() {
        val queue = DeferredIncoming()
        queue.offerChat("群", true, "@鱼 回我", 1000, occurrenceId = "mention", sender = "甲", priority = true)
        repeat(80) { queue.offerChat("群", true, "普通$it", 1001L + it, occurrenceId = "ordinary:$it") }
        val selected = queue.peekBatch("群", true, 2000) { it.startsWith("@鱼") }!!
        assertEquals(listOf("@鱼 回我"), selected.texts)
        assertEquals(listOf("甲"), selected.senders)
        assertEquals("priority_mention", selected.evidence)
        queue.consumeSelected("群", true, selected, 2000)
        assertEquals((75..79).map { "普通$it" }, queue.peekBatch("群", true, 2000)!!.texts)
    }

    @Test fun groupNoReplyCooldownIgnoresChatterAndReleasesOnFreshMentionOrExpiry() {
        GroupReplyRuntime.clearMentionPriority()
        try {
            GroupReplyRuntime.noteNoReply("冷却群", 1_000, mentioned = true)
            assertTrue(GroupReplyRuntime.noReplyCooling("冷却群", 2_000, true))
            assertTrue(GroupReplyRuntime.noReplyCooling("冷却群", 10_999, true))
            assertFalse(GroupReplyRuntime.noReplyCooling("冷却群", 11_000, true))
            GroupReplyRuntime.noteNoReply("冷却群", 30_000, mentioned = false)
            assertTrue(GroupReplyRuntime.noReplyCooling("冷却群", 31_000, false))
            assertFalse(GroupReplyRuntime.noReplyCooling("冷却群", 32_000, true))
            GroupReplyRuntime.noteNoReply("冷却群", 40_000, mentioned = true)
            assertTrue(GroupReplyRuntime.noReplyCooling("冷却群", 41_000, false))
            assertFalse(GroupReplyRuntime.noReplyCooling("冷却群", 42_000, true))
        } finally { GroupReplyRuntime.clearMentionPriority() }
    }

    @Test fun copyPasteFollowsUnrestrictedModeButKeepsConservativeFreeChatOff() {
        assertTrue(GroupReplyPolicy.formationModeAllowed(GroupReplyPolicy.UNRESTRICTED, 0))
        assertTrue(GroupReplyPolicy.formationModeAllowed(GroupReplyPolicy.UNRESTRICTED, 1))
        assertTrue(GroupReplyPolicy.formationModeAllowed(2, 1))
        assertFalse(GroupReplyPolicy.formationModeAllowed(2, 0))
        assertFalse(GroupReplyPolicy.formationModeAllowed(1, 1))
        assertFalse(GroupReplyPolicy.formationModeAllowed(0, 1))
    }

    @Test fun timelineDoesNotDropEarlyMentionInLargeAppend() {
        val timeline = ChatIncomingTimeline("flood")
        timeline.reset("群", listOf("基线"))
        val appended = listOf("@鱼 回我") + (1..10).map { "其他$it" } + "[图片]"
        assertEquals(appended, timeline.capture("群", listOf("基线") + appended).map { it.text })
        assertTrue(timeline.capture("群", listOf("基线") + appended).isEmpty())
    }

    @Test fun deferralsAreBoundedScopedAndExpireWithoutRenewalOnLookup() {
        val state = GroupMentionDeferrals()
        state.defer("群(2条新消息)", "@鱼 回我", 1000)
        assertTrue(state.contains("群", " @鱼  回我 ", 2000))
        assertFalse(state.contains("其他群", "@鱼 回我", 2000))
        assertTrue(state.contains("群", "@鱼 回我", 60999))
        assertFalse(state.contains("群", "@鱼 回我", 61000))
        repeat(101) { state.defer("群", "消息$it", 62000) }
        assertFalse(state.contains("群", "消息0", 62001))
        state.clear()
        assertFalse(state.contains("群", "消息100", 62001))
    }

    @Test fun lostAvatarDoesNotCreateDuplicateContextOrLoseTheKnownSender() {
        val samples = GroupConversationSamples()
        val page = listOf(bubble("上文", 300), bubble("@鱼 在吗", 500), bubble("其他话", 700, "乙"))
        samples.observe("群", page, 1080, 2344, 1000)
        repeat(3) { index ->
            val observed = if (index % 2 == 0) page.map { it.copy(sender = null) } else page
            samples.observe("群", observed, 1080, 2344, 2000L + index)
            val context = samples.context("群", 2000L + index)
            assertEquals(3, context.size)
            assertEquals("甲", context[1].sender)
            assertEquals(listOf("上文"), GroupObservedContext.snapshot(context, "@鱼 在吗", "甲", 2000L + index).messages.map { it.text })
        }
    }

    @Test fun learningPreviouslyMissingSenderEnrichesContextWithoutDuplicatingTheAnchor() {
        val samples = GroupConversationSamples()
        val page = listOf(bubble("上文", 300, null), bubble("@鱼 在吗", 500, null))
        samples.observe("群", page, 1080, 2344, 1000)
        samples.observe("群", page.map { it.copy(sender = "甲") }, 1080, 2344, 2000)
        assertEquals(listOf("甲", "甲"), samples.context("群", 2000).map { it.sender })
    }

    @Test fun confirmedDifferentSpeakersDoNotShareAnAnchorDespiteIdenticalBody() {
        val samples = GroupConversationSamples()
        val page = listOf(bubble("@鱼 在吗", 300, "甲"))
        samples.observe("群", page, 1080, 2344, 1000)
        samples.observe("群", page.map { it.copy(sender = null) }, 1080, 2344, 2000)
        samples.observe("群", page.map { it.copy(sender = "乙") }, 1080, 2344, 3000)
        assertEquals(listOf("甲"), samples.context("群", 3000).map { it.sender })
    }

    @Test fun mediaSizeAndDurationAreMetadataButOrdinarySentencesAreNot() {
        for (text in listOf("24MB", "1.5 MB", "00:35", "01:02:30")) assertTrue(text, GroupMediaQuestionPolicy.isMetadata(text))
        for (text in listOf("24MB也能笑", "10:30见", "图片怎么压缩", "2026")) assertFalse(text, GroupMediaQuestionPolicy.isMetadata(text))
    }
}
