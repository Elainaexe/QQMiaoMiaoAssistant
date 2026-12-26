package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.ModeLists
import org.junit.Assert.*
import org.junit.Test

class GroupTurnFocusTest {
    private fun msg(body: String, name: String = "甲") = GroupConversationSamples.Message(body, name, 900)
    private val page = GroupObservedContext.Snapshot(listOf(msg("旧问题")), sender = "甲")
    private fun turn(name: String, text: String = "刚才的报告") = listOf(
        ChatMemoryMessage("user", GroupSpeakerPolicy.memoryText(text, name), 800),
        ChatMemoryMessage("assistant", "回复$name", 900))

    @Test fun singleLongQuestionKeepsConstraintsAtEnd() {
        val input = "请分析" + "材料".repeat(400) + "只答最后一问"
        val last = AiPromptBuilder.messages("系统", emptyList(), input, groupContext = page).last().second
        assertTrue(last.startsWith("请分析") && last.endsWith("只答最后一问") && last.length <= 500)
    }

    @Test fun onlySameSpeakerCanCarryOverSavedTurns() {
        val selection = GroupTurnFocus.select("继续", page, turn("甲") + turn("乙"), 1000)
        assertEquals(turn("甲"), selection.history)
    }

    @Test fun unknownSpeakerCannotBorrowPersonalHistory() {
        val selection = GroupTurnFocus.select("上次说了什么", page.copy(sender = null), turn("甲"), 1000)
        assertTrue(selection.history.isEmpty())
        assertEquals(page.messages, selection.snapshot.messages)
    }

    @Test fun independentQuestionDropsOldReportAndScreen() {
        val selection = GroupTurnFocus.select("@助手 为什么相同长度的两段程序在不同设备上的运行时间会差这么多？", page, turn("甲"), 1000)
        assertTrue(selection.currentOnly)
        assertTrue(selection.snapshot.messages.isEmpty())
        assertTrue(selection.history.isEmpty())
    }

    @Test fun explicitFollowUpKeepsOriginalRequest() {
        val focus = GroupTurnFocus.select("继续帮我分析之前这份报告中每一个表格的数据应该怎么写？", page, turn("甲"), 1000)
        assertFalse(focus.currentOnly)
        assertEquals(turn("甲"), focus.history)
    }

    @Test fun demonstrativeQuestionKeepsScreenContextAndRequestsPreRead() {
        val incoming = "河南话好有意思呀……不过这几个词是夸人的意思吗？感觉不太像呢"
        val screen = page.copy(messages = listOf(msg("河南话里这几个词挺有意思"), msg(incoming, "星萦草")))
        val focus = GroupTurnFocus.select(incoming, screen.copy(sender = "星萦草"), emptyList(), 1000)
        assertFalse(focus.currentOnly)
        assertTrue(focus.snapshot.messages.any { it.text == "河南话里这几个词挺有意思" })
        assertTrue(GroupTurnFocus.needsPreRead(incoming))
        assertFalse(GroupTurnFocus.needsPreRead("好冷冷冷冷"))
    }

    @Test fun shortContinuationCannotReviveTopicBeforeLastQuestion() {
        val question = "请问为什么同一个程序分别在两台设备上执行会有很大的速度差异？"
        val screen = page.copy(messages = listOf(msg("旧问题"), msg(question)))
        val history = turn("甲", "旧问题") + turn("甲", question)
        val focus = GroupTurnFocus.select("继续", screen, history, 1000)
        assertEquals(turn("甲", question), focus.history)
        assertEquals(listOf(msg(question)), focus.snapshot.messages)
        assertEquals(history, GroupTurnFocus.select("还记得上次说的吗", screen, history, 1000).history)
    }

    @Test fun correctionsAreDistinctFromUnrelatedConversation() {
        assertTrue(GroupTurnFocus.correcting("@助手 本来也没问你要报告"))
        assertTrue(GroupTurnFocus.correcting("你嘴好臭"))
        assertFalse(GroupTurnFocus.correcting("我今天认错路了"))
    }

    @Test fun topicResetAlsoDropsObservations() {
        assertTrue(GroupTurnFocus.select("换个话题", page, turn("甲"), 1000).snapshot.messages.isEmpty())
    }

    @Test fun sameSpeakerSurvivesBusyPageWithoutReordering() {
        val messages = listOf(msg("前半句")) + (1..12).map { msg("旁人$it", "乙") }
        val focus = GroupTurnFocus.select("然后呢", page.copy(messages = messages), emptyList(), 1000)
        assertEquals(listOf(messages.first()) + messages.takeLast(6), focus.snapshot.messages)
    }

    @Test fun oldMentionNeverReadsNewerAnswers() {
        assertTrue(GroupTurnFocus.select("再说说", page.copy(hasLaterMessages = true), turn("甲"), 1000).history.isEmpty())
    }

    @Test fun mixedSpeakerArchiveIsNotAttributedToFirstAuthor() {
        val mixed = turn("甲", "问题一\n" + GroupSpeakerPolicy.memoryText("问题二", "乙"))
        assertTrue(GroupTurnFocus.select("继续", page, mixed, 1000).history.isEmpty())
    }

    @Test fun quotedMemberNeedsEvidence() {
        val rows = StructuredJson.parse(GroupObservedContext.data(page.copy(messages = listOf(
            msg("回复 甲：下一句", "乙"), msg("回复 未知：正文", "乙"))))) as List<*>
        assertEquals("甲", (rows[0] as Map<*, *>)["to"])
        assertNull((rows[1] as Map<*, *>)["to"])
    }

    @Test fun correctionAndAmbiguityGetSpecificInstructions() {
        assertTrue(GroupTurnFocus.guidance("本来也没问你要报告").contains("纠错"))
        assertTrue(GroupTurnFocus.guidance("这是哪张图").contains("地图"))
        assertTrue(GroupTurnFocus.guidance("@助手 断了").contains("断点"))
    }

    @Test fun onlyGeneratedSensitiveContentTriggersBlockedReview() {
        assertTrue(SafetyGuard.generatedReplyIssue("讲个故事", "突然出事")!!.blocking)
        assertNull(SafetyGuard.generatedReplyIssue("讲个故事", "从前有座山"))
        assertNull(SafetyGuard.generatedReplyIssue("出事了", "出事"))
    }

    @Test fun transientPageRecheckNeverRetriesDifferentMessage() {
        assertEquals(450L, AiBubblePolicy.beforeFillRetry("当前已不是聊天页", 1))
        assertNull(AiBubblePolicy.beforeFillRetry("当前已不是聊天页", 2))
        assertNull(AiBubblePolicy.beforeFillRetry("INCOMING_CHANGED", 0))
        assertNull(AiBubblePolicy.evidenceRetryDelay("当前已不是聊天页", 0))
    }

    @Test fun allModesHaveDistinctKeysAndLegacyDefaults() {
        assertEquals(8, ModeLists.keys.distinct().size)
        for (mode in 0..4) assertEquals(ModeLists.BOTH, ModeLists.defaults(false, mode, false))
        assertEquals(ModeLists(false, true), ModeLists.defaults(true, 3, true))
        assertEquals(ModeLists.BOTH, ModeLists.defaults(true, 1, true))
        assertEquals(ModeLists(false, true), ModeLists.defaults(true, 2, false))
    }

    @Test fun disablingOneListDoesNotDisableTheOther() {
        val names = listOf("甲")
        assertTrue(ModeLists(false, true).blocks(names, "甲说", "乙"))
        assertTrue(ModeLists(false, true).allows(names, "乙"))
        assertFalse(ModeLists(true, false).blocks(names, "甲说", "乙"))
        assertFalse(ModeLists(true, false).allows(names, "乙"))
    }

    @Test fun groupModesRespectOverridesAndIndependentRules() {
        fun skip(white: Boolean, black: Boolean, rules: Boolean = false) = GroupReplyPolicy.listSkipReason(
            "甲", true, 3, 0, false, emptyList(), listOf("甲"), false, white, black, rules)
        assertNotNull(skip(true, false))
        assertNotNull(skip(false, true))
        assertNull(skip(false, false))
        assertNull(skip(true, true, true))
    }
}
