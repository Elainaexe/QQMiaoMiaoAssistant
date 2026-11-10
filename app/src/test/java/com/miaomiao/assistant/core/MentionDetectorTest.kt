package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MentionDetectorTest {
    @Test fun detectsWholeNicknameOnly() {
        assertTrue(MentionDetector.mentionsMe("@喵喵 你好", "喵喵"))
        assertTrue(MentionDetector.mentionsMe("@ 喵喵，来一下", "喵喵"))
        assertFalse(MentionDetector.mentionsMe("@喵喵助手 你好", "喵喵"))
        assertFalse(MentionDetector.mentionsMe("@全体成员 你好", "喵喵"))
    }

    @Test fun listMarkerCountsAsMentionEvidence() {
        assertTrue(MentionDetector.hasEvidence("[有人@我]彳亍: 你好", "喵喵"))
        assertTrue(MentionDetector.hasEvidence("彳亍: @喵喵 你好", "喵喵"))
        assertFalse(MentionDetector.hasEvidence("彳亍: @全体成员 你好", "喵喵"))
    }

    @Test fun oldBubblesAreIgnoredWithoutUnreadCount() {
        val bubbles = listOf(
            UnreadMessageSelector.Bubble("@喵喵 旧消息", 100, 20, 400)
        )
        assertFalse(MentionDetector.hasRecentIncomingEvidence(0, bubbles, 1080, "喵喵"))
    }

    @Test fun recentUnreadIncomingBubbleCountsAsEvidence() {
        val bubbles = listOf(
            UnreadMessageSelector.Bubble("普通消息", 100, 20, 400),
            UnreadMessageSelector.Bubble("@喵喵 看这里", 160, 20, 400)
        )
        assertTrue(MentionDetector.hasRecentIncomingEvidence(2, bubbles, 1080, "喵喵"))
    }
}
