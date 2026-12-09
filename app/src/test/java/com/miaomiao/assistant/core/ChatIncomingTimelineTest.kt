package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatIncomingTimelineTest {
    @Test fun selectedTextBeforePictureDoesNotGetDuplicatedAtTheEndOfBaseline() {
        val timeline = ChatIncomingTimeline("media")
        timeline.reset("群", listOf("问题", "[图片]"), "问题")
        assertTrue(timeline.capture("群", listOf("问题", "[图片]")).isEmpty())
        assertEquals(listOf("补充文字"), timeline.capture("群", listOf("问题", "[图片]", "补充文字")).map { it.text })
        timeline.reset("群", listOf("旧文"), "通知的新文")
        assertTrue(timeline.capture("群", listOf("旧文", "通知的新文")).isEmpty())
        assertEquals(listOf("又一条"), timeline.capture("群", listOf("通知的新文", "又一条")).map { it.text })
    }
    @Test fun onlyNewSuffixMessagesAreCapturedAcrossRepeatedPageReads() {
        val timeline = ChatIncomingTimeline("test")
        timeline.reset("会话", listOf("旧消息", "当前来信"))

        assertEquals(listOf("新问题"), timeline.capture("会话", listOf("旧消息", "当前来信", "新问题")).map { it.text })
        assertEquals(emptyList<ChatIncomingTimeline.Message>(), timeline.capture("会话", listOf("旧消息", "当前来信", "新问题")))
    }

    @Test fun identicalTextAtANewBubblePositionGetsANewOccurrence() {
        val timeline = ChatIncomingTimeline("test")
        timeline.reset("会话", listOf("上文", "重复内容"))

        val next = timeline.capture("会话", listOf("上文", "重复内容", "重复内容"))
        assertEquals(listOf("重复内容"), next.map { it.text })
        assertEquals("chat:test:1", next.single().occurrenceId)
        assertNotEquals("chat:test:1", timeline.capture("会话", listOf("上文", "重复内容", "重复内容", "重复内容")).single().occurrenceId)
    }

    @Test fun rollingVisibleWindowUsesThePreviousSuffixAsItsAnchor() {
        val timeline = ChatIncomingTimeline("test")
        timeline.reset("会话", listOf("一", "二", "三"))
        assertEquals(listOf("四"), timeline.capture("会话", listOf("二", "三", "四")).map { it.text })
    }

    @Test fun changingConversationEstablishesABaselineWithoutReplayingHistory() {
        val timeline = ChatIncomingTimeline("test")
        timeline.reset("甲", listOf("甲消息"))
        assertEquals(emptyList<ChatIncomingTimeline.Message>(), timeline.capture("乙", listOf("乙历史")))
        assertEquals(emptyList<ChatIncomingTimeline.Message>(), timeline.capture("乙", listOf("乙历史")))
    }

    @Test fun disjointPageSamplesRebaselineWithoutTreatingOldVisibleHistoryAsNew() {
        val timeline = ChatIncomingTimeline("test")
        timeline.reset("会话", listOf("旧屏消息"))
        assertEquals(emptyList<ChatIncomingTimeline.Message>(), timeline.capture("会话", listOf("另一段已加载历史")))
        assertEquals(listOf("真正的新来信"), timeline.capture("会话", listOf("另一段已加载历史", "真正的新来信")).map { it.text })
    }

    @Test fun temporarilyHiddenMessagesDoNotGetNewIdsWhenTheyReappear() {
        val timeline = ChatIncomingTimeline("visibility")
        timeline.reset("会话", listOf("历史", "已经处理的来信", "最新来信"))
        assertTrue(timeline.capture("会话", listOf("历史", "已经处理的来信")).isEmpty())
        assertTrue(timeline.capture("会话", emptyList()).isEmpty())
        assertTrue(timeline.capture("会话", listOf("历史", "已经处理的来信", "最新来信")).isEmpty())
        assertEquals(listOf("真正新问题"), timeline.capture("会话",
            listOf("已经处理的来信", "最新来信", "真正新问题")).map { it.text })
    }
}
