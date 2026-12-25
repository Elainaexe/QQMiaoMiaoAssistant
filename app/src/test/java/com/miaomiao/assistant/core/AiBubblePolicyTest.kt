package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiBubblePolicyTest {
    @Test fun countDistributionUsesOneObservedBatchAndClampsOnlyAtOneAndSeven() {
        val counts = (0..99).map { AiBubblePolicy.plan(true, 3, it).targetCount }.groupingBy { it }.eachCount()
        assertEquals(mapOf(4 to 60, 2 to 30, 5 to 10), counts)
        assertEquals(1, AiBubblePolicy.plan(true, 1, 60).targetCount)
        assertEquals(2, AiBubblePolicy.plan(true, 1, 0).targetCount)
        assertEquals(3, AiBubblePolicy.plan(true, 1, 99).targetCount)
        assertEquals(7, AiBubblePolicy.plan(true, 5, 99).targetCount)
        assertEquals(1, AiBubblePolicy.plan(false, 5, 99).targetCount)
        // Unread badges and missing-page counts must never inflate observed input.
        assertEquals(5, AiBubblePolicy.plan(true, 1000, 99).incomingCount)
    }

    @Test fun naturalSplittingAppliesToGroupAndPrivateRepliesButNotInterjections() {
        assertEquals(AiBubblePolicy.plan(true, 3, 0), AiBubblePolicy.replyPlan(true, 3, false, 0))
        assertEquals(AiBubblePolicy.plan(true, 1, 99), AiBubblePolicy.replyPlan(true, 1, false, 99))
        assertEquals(1, AiBubblePolicy.replyPlan(true, 3, true, 0).targetCount)
        assertEquals(1, AiBubblePolicy.replyPlan(false, 3, false, 0).targetCount)
    }

    @Test fun modelLinesSurviveCleanupAndDispatchForThreeToSevenBubbles() {
        for (incoming in 1..5) {
            val plan = AiBubblePolicy.plan(true, incoming, 99)
            val expected = (1..plan.targetCount).map { "第${it}个不同的回复🐋" }
            val cleaned = AiBubblePolicy.clean(expected.joinToString("  \r\n\r\n  "), plan)
            assertEquals(expected, AiBubblePolicy.split(cleaned, true, plan.targetCount))
            assertNull(AiBubblePolicy.countIssue(cleaned, plan))
        }
    }

    @Test fun shortRepliesNoLongerNeedTwentyFourCharactersOrSentenceFinalPunctuation() {
        val answer = "本鱼在这\n今天想吃点啥"
        assertEquals(listOf("本鱼在这", "今天想吃点啥"), AiBubblePolicy.split(answer, true, 2))
        val punctuation = "是鲸。你这标签本鱼不收。"
        assertEquals(listOf("是鲸。", "你这标签本鱼不收。"), AiBubblePolicy.split(punctuation, true, 2))
    }

    @Test fun naturalContentShortfallDoesNotFabricateBubblesAndProtectedContentStaysWhole() {
        val plan = AiBubblePolicy.plan(true, 5, 99)
        assertEquals(listOf("今天就先这样"), AiBubblePolicy.split("今天就先这样", true, plan.targetCount))
        assertNotNull(AiBubblePolicy.countIssue("今天就先这样", plan))
        val samples = listOf("链接 https://example.com\n这是说明", "```kotlin\nval value = 3\n```",
            "他说“第一行\n第二行”", "1. 第一项\n2. 第二项")
        samples.forEach { assertEquals(listOf(it), AiBubblePolicy.split(it, true, 7)) }
    }

    @Test fun excessModelLinesAreBoundedWithoutDroppingContentAndDisabledModeIsSingle() {
        val answer = (1..9).joinToString("\n") { "独立的第${it}个意思" }
        val parts = AiBubblePolicy.split(answer, true, 3)
        assertEquals(3, parts.size)
        assertEquals(answer.replace("\n", ""), parts.joinToString("").replace("\n", ""))
        assertEquals(listOf(answer), AiBubblePolicy.split(answer, false, 3))
        assertFalse(AiBubblePolicy.clean(answer, AiBubblePolicy.plan(false, 3, 0)).contains('\n'))
    }

    @Test fun multiBubblePromptKeepsFinalCancellationAndDoesNotAskForASingleReply() {
        val burst = IncomingBurst(listOf("先帮我解释", "算了别解释了"), evidence = "page", complete = true, missing = 0)
        val plan = AiBubblePolicy.plan(true, burst.texts.size, 0)
        val messages = AiPromptBuilder.messages("角色设定", emptyList(), burst.latest, burst = burst, replyPlan = plan)
        assertEquals("user" to burst.latest, messages.last())
        assertEquals(burst.texts, messages.filter { it.first == "user" }.map { it.second })
        val instructions = messages.filter { it.first == "system" }.joinToString("\n") { it.second }
        assertTrue(instructions.contains("目标回复 3 条"))
        assertTrue(instructions.contains("最后一条为准"))
        assertFalse(instructions.contains("只回一条"))
        val review = AiPromptBuilder.reviewMessages(messages, "一条草稿", AiBubblePolicy.instruction(plan))
        assertTrue(review.last().second.contains("每条独占一行"))
    }

    @Test fun mergedFirstReplyChecksIncomingEvenWhenMultiBubbleIsOff() {
        val first = AiBubblePolicy.Continuation("你还骗人 臭肥鱼", "", requiresMultiBubble = false)
        assertNull(AiBubblePolicy.settingsBlockReason(false, true, 2, false, first))
        assertNull(AiBubblePolicy.continuationBlockReason(first, "你还骗人 臭肥鱼", emptyList()))
        assertTrue(AiBubblePolicy.continuationBlockReason(first, "别发了", emptyList())!!.startsWith("INCOMING_CHANGED"))
        val second = AiBubblePolicy.Continuation(first.incoming, "上一条回复")
        assertTrue(AiBubblePolicy.settingsBlockReason(false, true, 2, false, second)!!.startsWith("MULTI_BUBBLE_DISABLED"))
    }

    @Test fun cancellationReasonsDistinguishRealSettingsChanges() {
        assertTrue(AiBubblePolicy.settingsBlockReason(true, true, 2, false, null)!!.startsWith("PERSONA_CHANGED"))
        assertTrue(AiBubblePolicy.settingsBlockReason(false, false, 2, false, null)!!.startsWith("AI_DISABLED"))
        assertTrue(AiBubblePolicy.settingsBlockReason(false, true, 1, false, null)!!.startsWith("REPLY_MODE_CHANGED"))
        assertNull(AiBubblePolicy.settingsBlockReason(false, true, 2, true, AiBubblePolicy.Continuation("来信", "前条")))
    }
    @Test fun shorterTwoSentenceReplyCanSplitButStillNeedsCompleteBoundaries() {
        val answer = "这个需求昨天不是才刚改过吗？怎么今天又换一套，日历都追不上。"
        val parts = AiBubblePolicy.split(answer, true)
        assertEquals(2, parts.size)
        assertEquals(answer, parts.joinToString(""))
        assertTrue(parts.all { it.length >= 8 })
    }
    @Test fun secondBubbleRequiresBothTheSameIncomingAndTheFirstOutgoingBubble() {
        val expected = AiBubblePolicy.Continuation("要怎么改", "先把需求定下来。")
        assertNull(AiBubblePolicy.continuationBlockReason(expected, "要怎么改", listOf("先把需求定下来。")))
        assertNotNull(AiBubblePolicy.continuationBlockReason(expected, "别发了，我改主意了", listOf("先把需求定下来。")))
        assertTrue(AiBubblePolicy.continuationBlockReason(expected, "别发了，我改主意了", emptyList())!!
            .startsWith("INCOMING_CHANGED"))
        assertTrue(AiBubblePolicy.continuationBlockReason(expected, null, listOf("先把需求定下来。"))!!
            .startsWith("INCOMING_UNREADABLE"))
        assertNotNull(AiBubblePolicy.continuationBlockReason(expected, "要怎么改", listOf("另一轮旧回复")))
    }
    @Test fun splitsTwoCompleteSentencesWithoutAddingOrLosingText() {
        val answer = "这项目最离谱的是需求还没写完就催上线。先把必须做的那几项定下来，别让截止日期替你写需求。"
        val parts = AiBubblePolicy.split(answer, true)
        assertEquals(2, parts.size)
        assertEquals(answer, parts.joinToString(""))
        assertTrue(parts.first().endsWith("。"))
        assertEquals(listOf(answer), AiBubblePolicy.split(answer, false))
    }
    @Test fun keepsLinksCodeAndQuotedSentencesTogether() {
        val samples = listOf("没标点的长回复".repeat(12),
            "这个参考链接 https://example.com/a?b=c 先收好，后面的操作等你看完再说。别着急，我先把刚刚没讲清的地方补上。",
            "他说“这项目最离谱的是需求还没写完就催上线。先把必须做的那几项定下来别乱跑”然后就走了",
            "```val value = 3```，这个例子仅供参考。先把必须做的那几项定下来，别让截止日期替你写需求。")
        samples.forEach { assertEquals(it, listOf(it), AiBubblePolicy.split(it, true)) }
    }
    @Test fun neverCutsRepeatedPunctuationOrLeavesTinyTrailingBubble() {
        val answer = "这项目的需求不是昨天才刚刚改过一轮吗？！怎么今天又变成另一套了，这日历翻得都没需求快。"
        val parts = AiBubblePolicy.split(answer, true)
        assertEquals(answer, parts.joinToString(""))
        assertTrue(parts.size <= 2)
        assertTrue(parts.all { it.length >= 16 })
        assertFalse(parts.last().startsWith("！"))
    }
}
