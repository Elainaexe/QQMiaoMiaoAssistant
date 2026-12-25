package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupReplyRhythmTest {
    private fun ready(now: Long = 10_000L) = GroupReplyRhythm().apply { sent("群", now) }
    private fun GroupReplyRhythm.feed(now: Long, vararg texts: String) =
        observe("群", now, texts.map { GroupReplyRhythm.Incoming(it, "甲", false) })

    @Test fun coolingStartsAfterTheTriggeringThirdMessageAndAllowsThatMessage() {
        val rhythm = ready()
        val now = 10_000L
        val trigger = rhythm.feed(now, "一", "二", "三")
        assertEquals(now + GroupReplyRhythm.LOW_REPLY_MS, trigger.lowUntil)
        assertTrue(rhythm.allow("群", now, false, "三", "甲"))
        rhythm.feed(now, "四", "五", "六", "七")
        assertFalse(rhythm.allow("群", now, false, "四", "甲"))
        assertFalse(rhythm.allow("群", now, false, "五", "甲"))
        assertFalse(rhythm.allow("群", now, false, "六", "甲"))
        assertTrue(rhythm.allow("群", now, false, "七", "甲"))
        rhythm.sent("群", now + 1_000)
        assertFalse(rhythm.allow("群", now + 1_000, false, "七", "甲"))
    }

    @Test fun directedMessageClearsCoolingAndRestoresNormalReplies() {
        val rhythm = ready()
        val now = 10_000L
        rhythm.feed(now, "一", "二", "三")
        val resumed = rhythm.observe("群", now + 1_000,
            listOf(GroupReplyRhythm.Incoming("点名", "乙", directed = true)))
        assertTrue(resumed.resumed)
        assertTrue(rhythm.allow("群", now + 1_000, false, "四", "甲"))
    }

    @Test fun coolingExpiresAfterTwoMinutes() {
        val rhythm = ready()
        val now = 10_000L
        rhythm.feed(now, "一", "二", "三", "四")
        assertFalse(rhythm.allow("群", now, false, "四", "甲"))
        assertFalse(rhythm.allow("群", now + GroupReplyRhythm.LOW_REPLY_MS - 1, false, "四", "甲"))
        assertTrue(rhythm.allow("群", now + GroupReplyRhythm.LOW_REPLY_MS, false, "四", "甲"))
    }

    @Test fun mediaAndCancellationsDoNotAdvanceTheCounter() {
        val rhythm = ready()
        val now = 10_000L
        rhythm.observe("群", now, listOf(
            GroupReplyRhythm.Incoming("[图片]", "甲", false),
            GroupReplyRhythm.Incoming("表情[动画表情]", "甲", false),
            GroupReplyRhythm.Incoming("别回了", "甲", false),
            GroupReplyRhythm.Incoming("一", "甲", false),
            GroupReplyRhythm.Incoming("二", "甲", false)))
        assertTrue(rhythm.allow("群", now, false, "二", "甲"))
    }
}
