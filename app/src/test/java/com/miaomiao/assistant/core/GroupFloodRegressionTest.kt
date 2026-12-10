package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupFloodRegressionTest {
    private fun bubble(text: String, top: Int, sender: String? = "甲") =
        UnreadMessageSelector.Bubble(text, top, 100, 500, sender)
    private fun message(text: String, sender: String? = "甲") =
        GroupConversationSamples.Message(text, sender, 1000)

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
