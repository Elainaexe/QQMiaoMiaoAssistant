package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupOffscreenMentionRegressionTest {
    @Test fun clippedPreviewVariantsSharePendingAttemptsAndFailedSearchBudget() {
        val pending = PendingGroupMentions()
        val short = "[有人@我]甲：低"
        val long = "甲: 低温蜡烛的破碎: [动画…"
        val item = pending.offer("群", short, "[有人@我]", 1000)
        assertTrue(pending.failed("群", 2000))
        assertTrue(pending.waiting("群", long, 3000))
        assertSame(item, pending.offer("群", long, "[有人@我]", 7000))
        assertFalse(pending.failed("群", 8000))
        assertTrue(pending.searchSuppressed("群", long, 61_001))
        assertTrue(pending.searchSuppressed("群", short, 61_001))
        assertFalse(pending.searchSuppressed("群", "甲: 全新问题", 61_001))
        assertFalse(pending.searchSuppressed("群", "乙: 低温蜡烛的破碎", 61_001))
        assertFalse(pending.searchSuppressed("另一个群", long, 61_001))
    }

    @Test fun similarCompletePreviewsAndDifferentRecipientsRemainIndependent() {
        assertTrue(GroupMentionPolicy.sameSearchPreview("甲: 你好这是原…", "甲：你好这是原来的内容"))
        assertFalse(GroupMentionPolicy.sameSearchPreview("甲: 今天吃饭", "甲: 今天吃饭了吗"))
        assertFalse(GroupMentionPolicy.sameSearchPreview("甲: @乙 在吗…", "甲: @丙 在吗"))
        assertFalse(GroupMentionPolicy.sameSearchPreview("未知", "未知的人"))
    }

    @Test fun nativeAndKnownNicknameSearchesRemainAvailableWithClippedOrMediaPreviews() {
        for (preview in listOf("甲: 低", "甲: ", "甲: [动画表情]", "甲: [图片]", "只有标题")) {
            assertNotNull(preview, GroupMentionPolicy.unsearchableReason(preview, ""))
            assertNull(GroupMentionPolicy.unsearchableReason(preview, "助手"))
        }
        assertNull(GroupMentionPolicy.unsearchableReason("甲: @助手 在吗", ""))
        assertNull(GroupMentionPolicy.unsearchableReason("甲: 完整可比对的正文", ""))
        // A short exact body remains usable when visible and attributed to the same sender.
        assertEquals("低", GroupMentionPolicy.locate("甲: 低", listOf(bubble("低")), 1080, 2344)?.text)
        assertNull(GroupMentionPolicy.locate("甲: 低", listOf(bubble("低", "乙")), 1080, 2344))
    }

    @Test fun freshMentionSignalResetsEvenTheFirstAttemptAndKeepsOtherChatsIsolated() {
        val pending = PendingGroupMentions()
        pending.observeListSignal("群", "[有人@我]", 1, 1000)
        pending.offer("群", "甲: 低", "[有人@我]", 1000)
        pending.failed("群", 2000)
        pending.observeListSignal("群", "[有人@我]", 2, 3000)
        assertFalse(pending.waiting("群", "甲: 低", 3000))
        assertEquals(0, pending.offer("群", "甲: 低", "[有人@我]", 3000).attempts)
    }

    @Test fun formationDiagnosticThrottleIsPerChatAndReasonAndResetsOnStop() {
        val throttle = GroupDiagnosticThrottle()
        assertTrue(throttle.shouldLog("甲群", "未启用", 1000))
        assertFalse(throttle.shouldLog("甲群", "未启用", 2000))
        assertTrue(throttle.shouldLog("乙群", "未启用", 2000))
        assertFalse(throttle.shouldLog("甲群", "未启用", 30_999))
        assertTrue(throttle.shouldLog("甲群", "未启用", 31_000))
        assertTrue(throttle.shouldLog("甲群", "队形可跟", 31_001))
        throttle.clear()
        assertTrue(throttle.shouldLog("甲群", "队形可跟", 31_002))
    }

    @Test fun failedSearchOutlivesPendingButExpiresAndDoesNotBlockOtherPreviews() {
        val pending = PendingGroupMentions()
        pending.offer("群", "甲: 原文", "[有人@我]", 1000)
        pending.failed("群", 2000)
        pending.failed("群", 8000)
        assertTrue(pending.searchSuppressed("群", "甲: 原文", 61_001))
        assertTrue(pending.waiting("群", "甲: 原文", 61_001))
        assertFalse(pending.searchSuppressed("别的群", "甲: 原文", 61_001))
        assertFalse(pending.searchSuppressed("群", "乙: 新文", 61_001))
        assertFalse(pending.searchSuppressed("群", "甲: 原文", 608_001))
    }

    @Test fun staleBadgeDoesNotResetFailureButNewBadgeEdgeOrUnreadIncreaseDoes() {
        fun failed(): PendingGroupMentions = PendingGroupMentions().apply {
            observeListSignal("群", "[有人@我]", 1, 1000)
            offer("群", "甲: 原文", "[有人@我]", 1000)
            failed("群", 2000); failed("群", 8000)
        }
        val pending = failed()
        pending.observeListSignal("群", "[有人@我]", 1, 10_000)
        assertTrue(pending.searchSuppressed("群", "甲: 原文", 10_000))
        pending.observeListSignal("群", "", 0, 11_000)
        pending.observeListSignal("群", "[有人@我]", 1, 12_000)
        assertFalse(pending.searchSuppressed("群", "甲: 原文", 12_000))
        val increased = failed()
        increased.observeListSignal("群", "[有人@我]", 2, 10_000)
        assertFalse(increased.searchSuppressed("群", "甲: 原文", 10_000))
        increased.clear()
        assertFalse(increased.waiting("群", "甲: 原文", 10_000))
    }
    private fun bubble(text: String, sender: String? = "甲", top: Int = 312) =
        UnreadMessageSelector.Bubble(text, top, 135, 800, sender)

    @Test fun copiedPreviewCannotConsumeNativeOffscreenMention() {
        val text = "卡猫娘千万不要玩命运吧唧，之前就有小猫娘因为好奇去玩了"
        val copy = bubble(text, "乙", 1500)
        assertTrue(QqMentionJumpPolicy.needsNativeNavigation(true, copy,
            "[有人@我]乙: 卡猫娘千万不要玩命运", "助手"))
        assertTrue(QqMentionJumpPolicy.needsNativeNavigation(true, null, "[有人@我]甲: 11", "助手"))
        assertFalse(QqMentionJumpPolicy.needsNativeNavigation(false, copy, "[有人@我]乙: 卡猫娘千万不要玩命运", "助手"))
        // Even the same sender's later repeated text cannot identify the earlier @.
        assertTrue(QqMentionJumpPolicy.needsNativeNavigation(true, bubble("11"), "[有人@我]甲: 11", "助手"))
    }

    @Test fun actualVisibleInlineMentionStillAvoidsUnnecessaryNavigation() {
        val actual = bubble("@助手\u2005在干嘛")
        assertFalse(QqMentionJumpPolicy.needsNativeNavigation(true, actual, "[有人@我]甲: @助手 在干", ""))
        assertFalse(QqMentionJumpPolicy.needsNativeNavigation(true, actual, "[有人@我]甲: 其他预览", "助手"))
        assertTrue(QqMentionJumpPolicy.needsNativeNavigation(true, actual.copy(text = "@乙 在干嘛"),
            "[有人@我]甲: @助手 在干", "助手"))
    }

    @Test fun nativeLandedMessageSurvivesTopTimestampGapAndQqSpaces() {
        val after = listOf(bubble("@助手\u2005别被刷走了", top = 520), bubble("+1", "乙", 1500))
        assertEquals(after.first(), QqMentionJumpPolicy.landed(after, 1080, 2344, 250, "old-page", "旧昵称"))
        assertNull(QqMentionJumpPolicy.landed(after, 1080, 2344, 250, QqMentionJumpPolicy.signature(after), "助手"))
        assertNull(QqMentionJumpPolicy.landed(listOf(bubble("11", top = 520)), 1080, 2344, 250, "old", "助手"))
    }

    @Test fun nativeRequirementSurvivesThePendingRetryWithoutGivingItsBadgeToACopy() {
        val pending = PendingGroupMentions()
        pending.offer("群", "乙: 复读的一段话", "[有人@我]", 1000)
        pending.requireNative("群")
        assertTrue(pending.failed("群", 2000))
        assertTrue(pending.hasPending("群", 3000))
        assertNull(pending.ready("群", 3000))
        assertTrue(pending.ready("群", 7000)!!.nativeRequired)
        assertTrue(pending.requiresNative("群", 7000))
        assertFalse(pending.failed("群", 8000))
        assertFalse(pending.hasPending("群", 9000))
        assertFalse(pending.requiresNative("群", 61_001))
    }

    @Test fun scrolledActualMentionBeatsStaleCopyPreviewAndSkipsAnsweredOrOtherRecipients() {
        val old = bubble("@助手 请回答这个问题", "甲", 300)
        val fresh = bubble("@助手 别被其他消息刷走", "乙", 700)
        val page = listOf(old, fresh, bubble("@丙 别被刷走", "甲", 1000), bubble("+1", "乙", 1600))
        assertEquals(fresh, GroupMentionPolicy.locateInline(page, 1080, 2344, "助手") { it == old.text })
        assertNull(GroupMentionPolicy.locateInline(page, 1080, 2344, "") { false })
        assertNull(GroupMentionPolicy.locateInline(page, 1080, 2344, "助手") { true })
        assertEquals(old, GroupMentionPolicy.locateInline(page, 1080, 2344, "助手") { false })
    }

    private fun messagePage(): List<ChatPageReader.Node> {
        val nodes = mutableListOf(
            ChatPageReader.Node(ChatPageReader.Bounds(140, 150, 700, 210), text = "群"),
            ChatPageReader.Node(ChatPageReader.Bounds(0, 250, 1080, 2050), leaf = false, className = "androidx.recyclerview.widget.RecyclerView"),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 2080, 900, 2190), editable = true))
        for ((i, sender) in listOf("甲", "乙", "甲").withIndex()) {
            val top = 140 + i * 560
            val row = nodes.size
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(0, top, 1080, top + 520), parentIndex = 1, leaf = false)
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(20, maxOf(260, top + 10), 115, maxOf(350, top + 100)), description = "${sender}的资料卡", parentIndex = row)
            val body = nodes.size
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(135, top + 70, 880, top + 510),
                text = "这是一整段复制粘贴的队形，保持标点！\n第二行也要保持。", parentIndex = row, leaf = false, resourceId = "com.tencent.mobileqq:id/mjn")
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(135, maxOf(260, top + 80), 400, maxOf(320, top + 140)),
                text = "子节点碎片", parentIndex = body)
        }
        return nodes
    }

    @Test fun clippedAndNonLeafQqMessagesSupplyWholeCopiesAndLocalSpeakersExactlyOnce() {
        val page = ChatPageReader.read(messagePage(), 1080, 2344)!!
        assertEquals(3, page.bubbles.size)
        assertEquals(listOf("甲", "乙", "甲"), page.bubbles.map { it.sender })
        assertEquals(250, page.bubbles.first().top)
        assertTrue(page.bubbles.all { it.text.contains("第二行也要保持。") })
        assertFalse(page.bubbles.any { it.text == "子节点碎片" })
        val samples = GroupConversationSamples()
        samples.observe("群", page.bubbles, 1080, 2344, 1000, 9)
        assertEquals(page.bubbles.first().text, samples.formationCandidate("群", 1000))
        assertTrue(samples.formationSummary("群", 1000).contains("不同成员=2"))
    }

    @Test fun offscreenBodyOutsideConfirmedListAndUnrelatedClippedTextAreNeverRescued() {
        val nodes = messagePage()
        val first = nodes.first { it.resourceId == "com.tencent.mobileqq:id/mjn" }
        assertEquals(2, ChatPageReader.read(nodes.map { if (it == first) it.copy(parentIndex = -1) else it }, 1080, 2344)!!.bubbles.size)
        assertEquals(2, ChatPageReader.read(nodes.map { if (it == first) it.copy(bounds = it.bounds.copy(top = -900, bottom = 100)) else it }, 1080, 2344)!!.bubbles.size)
    }

    @Test fun formationSurvivesMentionReplyAndNewerPlusOneWithoutInflatingRepeatedPageReads() {
        val samples = GroupConversationSamples()
        val text = "卡猫娘千万不要玩命运吧唧，之前就有小猫娘因为好奇去玩了"
        val copies = listOf(bubble(text, "甲", 500), bubble(text, "乙", 800), bubble(text, "甲", 1100))
        samples.observe("群", copies, 1080, 2344, 1000, 3)
        val next = copies + bubble("+1", "乙", 1500)
        repeat(10) { samples.observe("群", next, 1080, 2344, 2000, 0) }
        assertEquals(4, samples.recent("群", 2000).size)
        assertNull(samples.formation("群", "+1", 2000))
        assertEquals(text, samples.formationCandidate("群", 2000))
        val mentioned = GroupParticipationPolicy.decide("@助手 在吗", 1, true, false, text, true, true, false, 10, 300_000, true, 0)
        assertEquals(GroupParticipationPolicy.Action.REPLY, mentioned.action)
        assertEquals(text, samples.formationCandidate("群", 2000))
        assertNull(samples.formationCandidate("群", 123_000))
    }

    @Test fun longMultilineCopiesAreKeptButNumbersMentionsAndStopRequestsStillDoNotQualify() {
        val text = "群里复制一整段文字，保留标点和换行。\n".repeat(20).trim()
        assertTrue(GroupParticipationPolicy.canCopy(text))
        val samples = GroupConversationSamples()
        samples.observe("群", listOf(bubble(text, "甲", 500), bubble(text, "乙", 900), bubble(text, "甲", 1300)), 1080, 2344, 1000, 3)
        assertEquals(text, samples.formationCandidate("群", 1000))
        for (bad in listOf("+1", "11", "@助手 来跟队形", "别复读了", "文字".repeat(501)))
            assertFalse(bad.take(20), GroupParticipationPolicy.canCopy(bad))
    }

    @Test fun newMentionBlocksSecondaryParticipationAtFinalGateButKeepsMentionRepliesAndOtherGroups() {
        GroupReplyRuntime.clearMentionPriority()
        try {
            GroupReplyRuntime.noteMentionPriority("群甲", true)
            assertNotNull(GroupReplyRuntime.participationBlock("群甲", GroupParticipationPolicy.Action.INTERJECT))
            assertNotNull(GroupReplyRuntime.participationBlock("群甲", GroupParticipationPolicy.Action.FOLLOW))
            assertNull(GroupReplyRuntime.participationBlock("群甲", GroupParticipationPolicy.Action.REPLY))
            assertNull(GroupReplyRuntime.participationBlock("群乙", GroupParticipationPolicy.Action.INTERJECT))
            GroupReplyRuntime.noteMentionPriority("群甲", false)
            assertNull(GroupReplyRuntime.participationBlock("群甲", GroupParticipationPolicy.Action.INTERJECT))
        } finally { GroupReplyRuntime.clearMentionPriority() }
    }
}
