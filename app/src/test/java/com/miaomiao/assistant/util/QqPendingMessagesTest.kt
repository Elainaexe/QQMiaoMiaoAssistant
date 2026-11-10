package com.miaomiao.assistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QqPendingMessagesTest {
    @Test fun sameSourceKeepsFiveOrderedMessagesAndAmbiguousSourcesNeverMerge() {
        val title = "通知批量测试"
        try {
            repeat(6) { QqPendingMessages.mark(title, "来信$it", source = "one") }
            assertEquals(listOf("来信1", "来信2", "来信3", "来信4", "来信5"), QqPendingMessages.peekTexts(title))
            QqPendingMessages.mark(title, "来信5", source = "one")
            assertEquals(5, QqPendingMessages.peekTexts(title).size)
            QqPendingMessages.mark(title, "另一个来源", source = "two")
            assertTrue(QqPendingMessages.peekTexts(title).isEmpty())
        } finally { QqPendingMessages.clear(title) }
    }
    @Test fun shortNamesRequireExactMatch() {
        QqPendingMessages.mark("彳亍", "在干嘛")
        try {
            assertTrue(QqPendingMessages.matches("彳亍"))
            assertFalse(QqPendingMessages.matches("彳"))
            assertFalse(QqPendingMessages.matches("彳亍群"))
            assertEquals("在干嘛", QqPendingMessages.takeText("彳亍"))
        } finally {
            QqPendingMessages.clear("彳亍")
        }
    }

    @Test fun longListNameMayBeTruncated() {
        val title = "一个很长很长很长的测试会话名称后半段"
        QqPendingMessages.mark(title, "新消息")
        try {
            assertTrue(QqPendingMessages.matches(title.take(16)))
            assertFalse(QqPendingMessages.matches("一个很长"))
            assertEquals("新消息", QqPendingMessages.takeText(title.take(16)))
        } finally {
            QqPendingMessages.clear(title)
        }
    }

    @Test fun inspectionDoesNotConsumePendingContentBeforeTypeIsConfirmed() {
        QqPendingMessages.mark("类型未知会话", "喵喵")
        try {
            assertEquals("喵喵", QqPendingMessages.peekText("类型未知会话"))
            assertEquals("喵喵", QqPendingMessages.peekText("类型未知会话"))
            assertTrue(QqPendingMessages.matches("类型未知会话"))
            assertEquals("喵喵", QqPendingMessages.takeText("类型未知会话"))
            assertFalse(QqPendingMessages.matches("类型未知会话"))
        } finally {
            QqPendingMessages.clear("类型未知会话")
        }
    }

    @Test fun ambiguousTruncatedNameCannotSelectOneOfTwoNotifications() {
        val prefix = "这是一个很长的测试会话名称用于验证"
        QqPendingMessages.mark(prefix + "一", "第一条")
        QqPendingMessages.mark(prefix + "二", "第二条")
        try {
            assertNull(QqPendingMessages.peekText(prefix))
            assertNull(QqPendingMessages.takeText(prefix))
            assertFalse(QqPendingMessages.matches(prefix))
            assertFalse(QqPendingMessages.isNewerThan(prefix, 0L))
            assertEquals("第一条", QqPendingMessages.takeText(prefix + "一"))
            assertEquals("第二条", QqPendingMessages.takeText(prefix + "二"))
        } finally {
            QqPendingMessages.clear(prefix)
        }
    }

    @Test fun onlyNotificationReceivedAfterCooldownCanRequestAnEarlyRetry() {
        val now = System.currentTimeMillis()
        QqPendingMessages.mark("冷却测试", "喵喵", now - 100)
        try {
            assertTrue(QqPendingMessages.isNewerThan("冷却测试", now - 200))
            assertFalse(QqPendingMessages.isNewerThan("冷却测试", now - 100))
            assertFalse(QqPendingMessages.isNewerThan("冷却测试", now - 50))
            QqPendingMessages.mark("冷却测试", "新的喵喵", now)
            assertTrue(QqPendingMessages.isNewerThan("冷却测试", now - 50))
            assertEquals("新的喵喵", QqPendingMessages.peekText("冷却测试"))
        } finally {
            QqPendingMessages.clear("冷却测试")
        }
    }

    @Test fun aggregateTitleSharesTheListConversationKey() {
        QqPendingMessages.mark("彳亍(3条新消息)", "喵喵")
        try {
            assertEquals("喵喵", QqPendingMessages.takeText("彳亍"))
        } finally {
            QqPendingMessages.clear("彳亍")
        }
    }

    @Test fun sameNamedChatAndChannelNotificationsCannotReleaseTheChatCooldown() {
        val title = "同名私聊与频道"
        val now = System.currentTimeMillis()
        QqPendingMessages.mark(title, "私聊消息", now - 100, "private-notification")
        QqPendingMessages.mark(title, "频道新消息", now, "channel-notification")
        try {
            assertFalse(QqPendingMessages.matches(title))
            assertFalse(QqPendingMessages.isNewerThan(title, now - 50))
            assertNull(QqPendingMessages.peekText(title))
            assertNull(QqPendingMessages.takeText(title))
            assertTrue(QqPendingMessages.titles().contains(title))
        } finally {
            QqPendingMessages.clear(title)
        }
    }

    @Test fun updatesFromOneNotificationSourceStillTriggerNormally() {
        val title = "单个通知来源"
        val now = System.currentTimeMillis()
        QqPendingMessages.mark(title, "旧消息", now - 100, "private-notification")
        QqPendingMessages.mark(title, "新消息", now, "private-notification")
        QqPendingMessages.mark(title, "迟到的旧消息", now - 200, "private-notification")
        try {
            assertTrue(QqPendingMessages.matches(title))
            assertTrue(QqPendingMessages.isNewerThan(title, now - 50))
            assertEquals("新消息", QqPendingMessages.takeText(title))
            assertFalse(QqPendingMessages.matches(title))
        } finally {
            QqPendingMessages.clear(title)
        }
    }
}
