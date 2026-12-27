package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class MentionDetectorTest {
    @Test fun viewportSenderResolvesClippedRowsButNotSeparateRealBadges() {
        val sender = "[有人@我]测试成员"
        assertTrue(MentionDetector.literalSender("[有人@我]测试…", sender))
        assertTrue(MentionDetector.literalSender("$sender: Hey", sender))
        assertFalse(MentionDetector.literalSender("[有人@我]测试员: Hey", sender))
        assertFalse(MentionDetector.literalSender("[有人@我]$sender: @助手", sender))
        assertFalse(MentionDetector.literalSender("[有人@我]", sender))
        assertFalse(MentionDetector.literalSender("甲: @$sender 你好", sender))
    }

    @Test fun splitSenderNodeIsNotAListBadgeEvenWhenPreviewIsClipped() {
        val sender = "[有人@我]测试成员"
        val fields = listOf(sender, ": ", "普通消息")
        for (preview in listOf("$sender: 普通消息", sender.take(8), "[有人@我]: 你好", "有人@我: 你好", "乙: @$sender 在吗")) {
            val evidence = MentionDetector.listEvidence(preview, fields)
            assertFalse(preview, MentionDetector.hasEvidence(evidence, "助手"))
        }
        assertFalse(MentionDetector.hasEvidence(MentionDetector.listEvidence("甲: [有人@我]测试", emptyList()), "助手"))
        assertTrue(MentionDetector.hasEvidence(MentionDetector.listEvidence("$sender: @助手 你好", fields), "助手"))
        assertTrue(MentionDetector.hasEvidence(MentionDetector.listEvidence("[有人@我]$sender: 你好", fields), ""))
        assertTrue(MentionDetector.hasEvidence(MentionDetector.listEvidence("[有人@我]甲: 你好", listOf("甲", ":", "你好")), ""))
    }

    @Test fun nestedAtInNameCannotPoisonAccountLearning() {
        for (name in listOf("[有人@我]测试成员", "有人@我", "[有人＠我]")) {
            val text = "@$name 在吗"
            assertEquals(name, MentionDetector.singleRecipient(text))
            assertEquals(null, MentionDetector.confirmForChat("测试群", text))
            assertFalse(MentionDetector.hasEvidence(text, "助手"))
            assertTrue(MentionDetector.mentionsMe("$text @助手 你好", "助手"))
        }
        assertEquals(null, MentionDetector.singleRecipient("[有人@我]测试成员"))
        assertEquals("助手", MentionDetector.singleRecipient("有人@助手 你好"))
    }

    @Test fun mentionNamesDoNotBecomeIntentButBodyAndEmailSurvive() {
        assertEquals("这是什么喵", AiChatStylePolicy.intentText("@肥肥的鱼 这是什么喵"))
        assertEquals("在吗", AiChatStylePolicy.intentText("在吗 @小鲸鱼"))
        assertEquals("", AiChatStylePolicy.intentText("＠宝宝"))
        assertEquals("你好", AiChatStylePolicy.intentText("@ 小鲸鱼，你好"))
        assertEquals("臭肥鱼", AiChatStylePolicy.intentText("@肥肥的鱼\u2005臭肥鱼"))
        assertEquals("臭肥鱼", AiChatStylePolicy.intentText("@肥肥的鱼\u00a0臭肥鱼"))
        assertEquals("你好", AiChatStylePolicy.intentText("＠\u2005小鲸鱼\u2005你好"))
        assertEquals("邮箱 me@example.com", AiChatStylePolicy.intentText("邮箱 me@example.com"))
    }

    @Test fun detectsWholeNicknameOnly() {
        assertTrue(MentionDetector.mentionsMe("@喵喵 你好", "喵喵"))
        assertTrue(MentionDetector.mentionsMe("@ 喵喵，来一下", "喵喵"))
        assertFalse(MentionDetector.mentionsMe("@喵喵助手 你好", "喵喵"))
        assertFalse(MentionDetector.mentionsMe("@全体成员 你好", "喵喵"))
    }

    @Test fun listMarkerCountsAsMentionEvidence() {
        assertTrue(MentionDetector.hasEvidence("[有人@我]阿宁: 你好", "喵喵"))
        assertTrue(MentionDetector.hasEvidence("阿宁: @喵喵 你好", "喵喵"))
        assertFalse(MentionDetector.hasEvidence("阿宁: @全体成员 你好", "喵喵"))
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
