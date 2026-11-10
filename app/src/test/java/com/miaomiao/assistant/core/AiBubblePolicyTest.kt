package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiBubblePolicyTest {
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
        assertNotNull(AiBubblePolicy.continuationBlockReason(expected, null, listOf("先把需求定下来。")))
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
    @Test fun keepsShortRepliesLinksCodeAndQuotedSentencesTogether() {
        val samples = listOf("是鲸。你这标签本鱼不收。", "没标点的长回复".repeat(12),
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
