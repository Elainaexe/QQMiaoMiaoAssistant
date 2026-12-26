package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupAddressingRegressionTest {
    private fun bubble(text: String, top: Int, sender: String? = "甲", left: Int = 100) =
        UnreadMessageSelector.Bubble(text, top, left, left + 250, sender)
    private val fish get() = PersonaCatalog.selectedAi("猫娘", "bigfish", false).ai

    @Test fun loggedBadgesAreRecognizedButLevelQuestionsRemainText() {
        for (text in listOf("LV10 聚变质子", "LV41 防未虑元", "LV100 彩1", "Lv.49 主任", "19级 发芽中"))
            assertTrue(text, GroupBadgePolicy.isBadge(text))
        for (text in listOf("LV100 怎么升", "LV10 是什么等级", "我10级了", "19级了", "等级牌刷起来了", "LV10 聚变质子？"))
            assertFalse(text, GroupBadgePolicy.isBadge(text))
    }

    @Test fun arbitraryStickerNamesAreStillMediaPlaceholders() {
        assertTrue(AiGroupParticipation.isMediaOnly("表情[啊]"))
        assertNotNull(MessageDescriptionParser.pureMediaPreview("表情[啊]"))
        assertFalse(AiGroupParticipation.decide("表情[啊]", true, false).allowed)
        assertFalse(AiGroupParticipation.decide("表情[啊]", true, true).allowed)
    }

    @Test fun zeroWidthMentionSeparatorsAndNormalizedChatKeysAgree() {
        MentionDetector.clearConfirmedNames()
        try {
            assertEquals("肥肥的鱼", MentionDetector.confirmForChat(" 甲群(2条新消息) ", "@肥肥的鱼\u200b发句语音"))
            assertEquals("肥肥的鱼", MentionDetector.nicknameForChat("甲群", ""))
            assertTrue(MentionDetector.mentionsInChat("@肥肥的鱼\u2060你好", "甲群", ""))
            assertEquals("", MentionDetector.nicknameForChat("乙群", ""))
        } finally { MentionDetector.clearConfirmedNames() }
    }

    @Test fun longerChineseNicknameDoesNotMatchItsPrefix() {
        assertFalse(MentionDetector.mentionsMe("@肥肥的鱼同学 你好", "肥肥的鱼"))
        assertFalse(MentionDetector.mentionsMe("@肥肥的鱼2 你好", "肥肥的鱼"))
        assertFalse(MentionDetector.mentionsMe("有人说“@肥肥的鱼 你好”", "肥肥的鱼"))
        assertTrue(MentionDetector.mentionsMe("@肥肥的鱼？！鱼鱼！？", "肥肥的鱼"))
    }

    @Test fun fishAliasCanLocateLoggedCallWithoutLearningItAcrossGroups() {
        val names = SelfIdentity.names("", "群", fish).allNames
        assertTrue(SelfIdentity.isMe("@肥肥的鱼 ？！鱼鱼！？", names))
        assertFalse(GroupReplyPolicy.addressedElsewhere("@肥肥的鱼 ？！鱼鱼！？", false, names))
        assertFalse(SelfIdentity.isMe("@塚野 在吗", names))
        val collided = SelfIdentity.names("", "群", fish, visibleSpeakers = listOf("肥肥的鱼")).allNames
        assertFalse(SelfIdentity.isMe("@肥肥的鱼 在吗", collided))
    }

    @Test fun confirmedGroupCardIsNotReusedAsAnotherGroupsAccountName() {
        MentionDetector.clearConfirmedNames()
        try {
            MentionDetector.confirmForChat("甲群", "@专属群名片 你好")
            assertTrue(SelfIdentity.isMe("@专属群名片 你好", SelfIdentity.names("", "甲群", fish).allNames))
            assertFalse(SelfIdentity.isMe("@专属群名片 你好", SelfIdentity.names("", "乙群", fish).allNames))
        } finally { MentionDetector.clearConfirmedNames() }
    }

    @Test fun configuredAccountAndLearnedLocalCardBothParticipateInAddressing() {
        MentionDetector.clearConfirmedNames()
        try {
            MentionDetector.confirmForChat("群", "@群内名片 你好")
            val names = SelfIdentity.names("账号昵称", "群", fish).allNames
            assertTrue(SelfIdentity.isMe("@账号昵称 你好", names))
            assertTrue(SelfIdentity.isMe("@群内名片 你好", names))
        } finally { MentionDetector.clearConfirmedNames() }
    }

    @Test fun multipleOtherRecipientsDoNotMakeAnUnrestrictedTurnAddressUs() {
        assertTrue(GroupReplyPolicy.addressedElsewhere("@乙 @丙 你好", false, listOf("肥肥的鱼")))
        assertFalse(GroupReplyPolicy.addressedElsewhere("@乙 @肥肥的鱼 你好", false, listOf("肥肥的鱼")))
        assertFalse(GroupReplyPolicy.addressedElsewhere("他说“@乙 @丙 你好”", false, listOf("肥肥的鱼")))
    }

    @Test fun visibleMentionWinsOverNewerTextOtherRecipientAndMedia() {
        val page = listOf(bubble("@肥肥的鱼 发句语音我听听", 500, "沙湖"),
            bubble("普通消息", 700, "乙"), bubble("@别人 你好", 900), bubble("[图片]", 1100))
        assertEquals("沙湖", GroupIncomingScorer.pick(page, 1080, 2344, listOf("肥肥的鱼")) { false }?.sender)
        assertNull(GroupIncomingScorer.pick(page, 1080, 2344, listOf("肥肥的鱼")) { true })
        assertNull(GroupIncomingScorer.pick(listOf(bubble("@肥肥的鱼 自己发的", 500, left = 700)),
            1080, 2344, listOf("肥肥的鱼")) { false })
    }

    @Test fun ordinaryAppendAndAnotherMembersMentionDoNotCancelVisibleMention() {
        val target = bubble("@肥肥的鱼 在吗", 500, "沙湖")
        val expected = AiBubblePolicy.Continuation(target.text, "", false, true, "沙湖", true)
        val page = listOf(target, bubble("其他人的话", 700), bubble("[动画表情]", 900))
        val kept = GroupIncomingScorer.replyEvidence(page, 1080, 2344, expected, listOf("肥肥的鱼")) { false }
        assertEquals(target.text, kept.latestIncoming)
        assertNull(AiBubblePolicy.continuationBlockReason(expected, kept.latestIncoming, kept.visibleOutgoing))
        val newer = GroupIncomingScorer.replyEvidence(page + bubble("@肥肥的鱼 先别回了", 1100, "乙"),
            1080, 2344, expected, listOf("肥肥的鱼")) { false }
        assertNull(AiBubblePolicy.continuationBlockReason(expected, newer.latestIncoming, newer.visibleOutgoing))
        val cancelled = GroupIncomingScorer.replyEvidence(page + bubble("先别回了", 1100, "沙湖"),
            1080, 2344, expected, listOf("肥肥的鱼")) { false }
        assertTrue(AiBubblePolicy.continuationBlockReason(expected, cancelled.latestIncoming, cancelled.visibleOutgoing)!!.startsWith("INCOMING_CHANGED"))
    }

    @Test fun newerMentionDoesNotCancelVerifiedMentionAlreadyInFlight() {
        val now = System.currentTimeMillis()
        val target = bubble("@肥肥的鱼 奖励他看凡人修仙传", 500, "甲")
        val next = bubble("@肥肥的鱼 你是谁家的肥鱼呀", 900, "乙")
        val expected = AiBubblePolicy.Continuation(target.text, "", false, true, "甲", true,
            verifiedMentionAt = now)
        val visible = GroupIncomingScorer.replyEvidence(listOf(target, next), 1080, 2344, expected,
            listOf("肥肥的鱼")) { false }
        assertEquals(target.text, visible.latestIncoming)
        assertNull(AiBubblePolicy.continuationBlockReason(expected, visible.latestIncoming, visible.visibleOutgoing))
        val scrolled = GroupIncomingScorer.replyEvidence(listOf(next), 1080, 2344, expected,
            listOf("肥肥的鱼")) { false }
        assertEquals(target.text, scrolled.latestIncoming)
        assertNull(AiBubblePolicy.continuationBlockReason(expected, scrolled.latestIncoming, scrolled.visibleOutgoing))
        assertTrue(GroupIncomingScorer.maySendPinnedSnapshot(listOf(next), 1080, 2344, expected, now))
    }

    @Test fun missingOrWrongSpeakerTargetCannotReceiveMentionCancellationExemption() {
        val expected = AiBubblePolicy.Continuation("@鱼 在吗", "", false, true, "沙湖", true)
        for (page in listOf(listOf(bubble("别人的话", 700)),
            listOf(bubble("@鱼 在吗", 500, "乙"), bubble("别人的话", 700)))) {
            val evidence = GroupIncomingScorer.replyEvidence(page, 1080, 2344, expected, listOf("鱼")) { false }
            assertNotNull(AiBubblePolicy.continuationBlockReason(expected, evidence.latestIncoming, evidence.visibleOutgoing))
        }
    }

    @Test fun newMentionInMiddleOfOrdinaryAppendCancelsOrdinaryReply() {
        val expected = AiBubblePolicy.Continuation("旧普通消息", "", false, group = true)
        val page = listOf(bubble(expected.incoming, 500), bubble("@鱼 你看这里", 700, "乙"), bubble("[图片]", 900))
        val evidence = GroupIncomingScorer.replyEvidence(page, 1080, 2344, expected, listOf("鱼")) { false }
        assertEquals("@鱼 你看这里", evidence.latestIncoming)
        assertNotNull(AiBubblePolicy.continuationBlockReason(expected, evidence.latestIncoming, evidence.visibleOutgoing))
    }

    @Test fun sentReplyContinuationFinishesDespiteNewerMessagesButStopsOnAuthorCancellation() {
        val target = bubble("旧普通消息", 300, "甲")
        val sent = bubble("已发出的第一句", 700, "助手", left = 700)
        val expected = AiBubblePolicy.Continuation(target.text, "已发出的第一句", false, group = true, sender = "甲")
        val page = listOf(target, sent, bubble("新来的话", 1100, "乙"))
        val evidence = GroupIncomingScorer.replyEvidence(page, 1080, 2344, expected, listOf("鱼")) { it == "已发出的第一句" }
        assertEquals(target.text, evidence.latestIncoming)
        assertNull(AiBubblePolicy.continuationBlockReason(expected, evidence.latestIncoming, evidence.visibleOutgoing))
        val cancelled = GroupIncomingScorer.replyEvidence(page + bubble("先别回了", 1300, "甲"),
            1080, 2344, expected, listOf("鱼")) { it == "已发出的第一句" }
        assertNotNull(AiBubblePolicy.continuationBlockReason(expected, cancelled.latestIncoming, cancelled.visibleOutgoing))
        val hidden = GroupIncomingScorer.replyEvidence(listOf(target, bubble("新来的话", 1100, "乙")),
            1080, 2344, expected, listOf("鱼")) { false }
        assertNotNull(AiBubblePolicy.continuationBlockReason(expected, hidden.latestIncoming, hidden.visibleOutgoing))
    }

    @Test fun manualMentionUsesSenderInsteadOfTheMentionedAccount() {
        assertEquals("@沙湖 语音发不了，这边只能敲字", GroupMentionReply.apply("语音发不了，这边只能敲字", "沙湖", true,
            listOf("肥肥的鱼")).text)
        assertEquals("你好", GroupMentionReply.apply("你好", "沙湖", false).text)
        assertEquals("@沙湖 你好", GroupMentionReply.apply("@沙湖 你好", "沙湖", true).text)
        assertEquals("@沙湖 你好", GroupMentionReply.apply("@别人 你好", "沙湖", true).text)
        assertEquals("@沙 湖 你好", GroupMentionReply.apply("＠沙 湖 @乙，你好", "沙 湖", true).text)
    }

    @Test fun manualMentionPreservesFullNamesAndCleansMistakenPronounMention() {
        val result = GroupMentionReply.apply("@我干嘛 有事直说", "甲".repeat(24) + "？", true)
        assertEquals("@" + "甲".repeat(24) + "？ 我干嘛 有事直说", result.text)
        assertEquals("@甲？ 你好", GroupMentionReply.apply("你好", "甲？", true).text)
    }

    @Test fun olderMentionWithUnknownSenderCannotBorrowLatestPreviewSender() {
        val target = bubble("@鱼 在吗", 500, null)
        assertNull(GroupSpeakerPolicy.selectedSender(target, false, "乙: 普通新消息"))
        assertEquals("沙湖", GroupSpeakerPolicy.selectedSender(target, false, "沙湖: @鱼 在吗"))
        assertNull(GroupSpeakerPolicy.selectedSender(target, true, "沙湖: @鱼 在吗"))
        assertEquals("甲", GroupSpeakerPolicy.selectedSender(target.copy(sender = "甲"), false, "乙: 普通新消息"))
    }

    @Test fun noUnverifiedMentionOrEmptyReplyEscapes() {
        for (sender in listOf(null, "我", "全体成员", "甲@乙", "助手")) {
            assertEquals("明天见", GroupMentionReply.apply("@丙 ＠乙，明天见", sender, true, listOf("助手")).text)
            assertEquals("", GroupMentionReply.apply("＠丙", sender, true).text)
        }
        assertEquals("", GroupMentionReply.apply("@沙 湖", "沙 湖", true).text)
        // 未点名时统一清掉模型自加的 @ 前缀，不再原样保留。
        assertEquals("明天见", GroupMentionReply.apply("@丙 明天见", null, false).text)
    }

    @Test fun unknownUnsafeOrOwnSenderCannotBeManuallyMentioned() {
        for (name in listOf(null, "", "甲\n乙", "甲".repeat(41), "肥肥的鱼")) {
            assertEquals(name, "你好", GroupMentionReply.apply("你好", name, true, listOf("肥肥的鱼")).text)
        }
        val bounded = GroupMentionReply.apply("你好呀".repeat(10), "沙湖", true, maxChars = 10)
        assertEquals(10, bounded.text.length)
        assertTrue(bounded.text.startsWith("@沙湖 "))
        assertNull(GroupMentionReply.apply("你好", "长名字", true, maxChars = 3).appliedName)
    }

    @Test fun backlogExpiresWithoutPersistentBadgeRenewalAndNewSignalsCanReturn() {
        val pending = GroupMentionBacklog()
        pending.offer("甲群(2条新消息)", "沙湖: @鱼 在吗", 1000)
        assertEquals("甲群", pending.other("乙群", 2000))
        assertNull(pending.other("甲群", 2000))
        pending.offer("甲群", "沙湖: @鱼 在吗", 60000)
        assertNull(pending.other("乙群", 61001))
        pending.offer("甲群", "沙湖: @鱼 在吗", 62000)
        assertNull(pending.other("乙群", 62000))
        pending.noSignal("甲群")
        pending.offer("甲群", "沙湖: @鱼 在吗", 63000)
        assertEquals("甲群", pending.other("乙群", 63000))
    }

    @Test fun successForOlderMentionCannotClearNewerQueuedMention() {
        val pending = GroupMentionBacklog()
        pending.offer("群", "甲: @鱼 新问题", 1000)
        pending.replied("群", "@鱼 旧问题")
        assertTrue(pending.has("群", 2000))
        pending.replied("群", "@鱼 新问题")
        assertFalse(pending.has("群", 2000))
    }

    @Test fun exhaustedSearchStopsCrossChatPriorityWithoutClearingNewerMention() {
        val pending = GroupMentionBacklog()
        val oldPreview = "甲: @鱼 旧问题"
        val clippedPreview = "甲: @鱼 旧…"
        pending.offer("甲群(2条新消息)", oldPreview, 1000)
        pending.searchExhausted("甲群", clippedPreview)
        assertNull(pending.other("乙群", 2000))

        pending.offer("甲群", oldPreview, 3000)
        assertNull(pending.other("乙群", 4000))
        pending.offer("甲群", "乙: @鱼 新问题", 5000)
        pending.searchExhausted("甲群", clippedPreview)
        assertEquals("甲群", pending.other("乙群", 6000))
    }

    @Test fun consumingPriorityOccurrenceKeepsLaterOrdinaryAndMediaQueued() {
        val pending = DeferredIncoming()
        pending.offerChat("群", true, "@鱼 在吗", 1000, occurrenceId = "a", sender = "沙湖")
        pending.offerChat("群", true, "普通消息", 1100, occurrenceId = "b", sender = "乙")
        pending.offerChat("群", true, "[图片]", 1200, occurrenceId = "c", sender = "乙")
        pending.consumeSelected("群", true, IncomingBurst(listOf("@鱼 在吗"), listOf("a"), "priority_mention", true, 0), 2000)
        val rest = pending.peekBatch("群", true, 2000)!!
        assertEquals(listOf("普通消息", "[图片]"), rest.texts)
        assertEquals(listOf("b", "c"), rest.occurrenceIds)
    }

    @Test fun disjointViewportRebuildsContextWithoutNewTrafficOrFutureMessages() {
        val samples = GroupConversationSamples()
        samples.observe("群(2条新消息)", listOf(bubble("旧屏话题", 500)), 1080, 2344, 1000)
        val page = listOf(bubble("刚才的问题", 500), bubble("这是我的回答", 700, left = 700),
            bubble("@鱼 为什么", 900, "沙湖"), bubble("后来普通话", 1100, "乙"))
        assertTrue(samples.observe("群", page, 1080, 2344, 2000).rebuilt)
        assertTrue(samples.recent("群", 2000).isEmpty())
        val context = GroupObservedContext.snapshot(samples.context("群", 2000), "@鱼 为什么", "沙湖", 2000)
        assertEquals(listOf("刚才的问题", "这是我的回答"), context.messages.map { it.text })
        assertTrue(context.messages.last().outgoing)
        assertTrue(context.hasLaterMessages)
        assertTrue(context.messages.none { it.isNew })
    }

    @Test fun landedMentionPageCanSupplyContextWithoutPretendingItsOldMessagesAreLive() {
        val samples = GroupConversationSamples()
        samples.observe("群", listOf(bubble("最新聊天页", 900)), 1080, 2344, 1000)
        samples.observe("群", listOf(bubble("旧问题的前文", 500), bubble("@鱼 回我", 700, "沙湖")),
            1080, 2344, 2000, contextOnly = true)
        assertTrue(samples.recent("群", 2000).isEmpty())
        assertEquals(listOf("旧问题的前文"), GroupObservedContext.snapshot(samples.context("群", 2000),
            "@鱼 回我", "沙湖", 2000).messages.map { it.text })
        assertTrue(GroupObservedContext.snapshot(samples.context("群", 2000), "另一条", null, 2000).messages.isEmpty())
    }
}
