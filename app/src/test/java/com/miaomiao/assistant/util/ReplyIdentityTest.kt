package com.miaomiao.assistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyIdentityTest {
    @Test fun distinctUnreadOccurrencesCanShareTheSameText() {
        val first = ReplyIdentity.key("彳亍", "你好", "unread:100:0")
        val second = ReplyIdentity.key("彳亍", "你好", "unread:100:1")
        assertNotEquals(first, second)
        assertEquals(first, ReplyIdentity.key("彳亍", "你好", "unread:100:0"))
    }

    @Test fun ambiguousTextEvidenceExpires() {
        val now = 1_000_000L
        assertTrue(ReplyIdentity.isFresh(now - ReplyIdentity.FALLBACK_TTL_MS, now))
        assertFalse(ReplyIdentity.isFresh(now - ReplyIdentity.FALLBACK_TTL_MS - 1, now))
        assertFalse(ReplyIdentity.isFresh(now + 1, now))
    }

    @Test fun aggregateNotificationAndRowUseSameChatKey() {
        assertEquals("彳亍", ReplyIdentity.normalizeChat("彳亍（2条新消息）"))
        assertEquals("彳亍", ReplyIdentity.normalizeChat("彳亍(1条通知)"))
    }

    @Test fun whitespaceAndZeroWidthVariantsShareOneChatKey() {
        assertEquals("群名 二次元の游戏殿堂", ReplyIdentity.normalizeChat("群名\n \u200B二次元の游戏殿堂"))
        assertEquals("群名 二次元の游戏殿堂", ReplyIdentity.normalizeChat("群名   二次元の游戏殿堂"))
        assertEquals("群名 二次元の游戏殿堂", ReplyIdentity.normalizeChat("  群名\u2060\t二次元の游戏殿堂  "))
    }

    @Test fun sameTextInDistinctUnreadOccurrencesGetsDistinctIdentity() {
        assertNotEquals(
            ReplyIdentity.key("会话", "重复来信", "unread:100:latest"),
            ReplyIdentity.key("会话", "重复来信", "unread:200:latest")
        )
    }

    @Test fun reprocessingTheSameObservedOccurrenceKeepsItsActionIdentity() {
        assertEquals(
            ReplyIdentity.key("会话", "重复来信", "chat:session:4"),
            ReplyIdentity.key("会话", "重复来信", "chat:session:4")
        )
    }
}
