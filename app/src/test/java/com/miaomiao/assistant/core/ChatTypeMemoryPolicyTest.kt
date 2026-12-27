package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTypeMemoryPolicyTest {
    @Test fun legacyBooleanMemoryIsNotStrongEnoughForListPreFilter() {
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence(null))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence(""))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("page"))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("page:group"))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("page:private"))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("members:125"))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("page:group:v2"))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("page:private:v2"))
        assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("page:group:senders:v3"))
    }

    @Test fun concretePageEvidenceCanPreFilter() {
        assertTrue(ChatTypeMemoryPolicy.isStrongEvidence("members:125:v3"))
        assertTrue(ChatTypeMemoryPolicy.isStrongEvidence("page:group:header:v3"))
        assertTrue(ChatTypeMemoryPolicy.isStrongEvidence("page:private:status:v3"))
        assertTrue(ChatTypeMemoryPolicy.isStrongEvidence("page:private:settings:v2"))
        assertTrue(ChatTypeMemoryPolicy.isStrongEvidence("user"))
    }

    @Test fun invalidMemberCountsCannotAuthorizeListFiltering() {
        for (count in listOf(0, 1, 2, 10001, 99999)) {
            assertFalse(ChatTypeMemoryPolicy.isStrongEvidence("members:$count:v3"))
        }
    }

    @Test fun automaticEvidenceRequiresRecentNonFutureTimestamp() {
        val now = 2_000_000_000L
        val evidence = "members:302:v3"
        assertNull(ChatTypeMemoryPolicy.verdict(true, evidence, null, now))
        assertNull(ChatTypeMemoryPolicy.verdict(true, evidence, 0, now))
        assertNull(ChatTypeMemoryPolicy.verdict(true, evidence, now + 1, now))
        assertNull(ChatTypeMemoryPolicy.verdict(true, evidence, now - ChatTypeMemoryPolicy.MAX_AGE_MS - 1, now))
        assertEquals(true, ChatTypeMemoryPolicy.verdict(true, evidence, now - ChatTypeMemoryPolicy.MAX_AGE_MS, now))
        assertEquals(false, ChatTypeMemoryPolicy.verdict(false, "page:private:status:v3", now - 100, now))
    }

    @Test fun evidenceCannotBeReusedForOppositeType() {
        val now = 2_000_000_000L
        assertNull(ChatTypeMemoryPolicy.verdict(false, "members:302:v3", now, now))
        assertNull(ChatTypeMemoryPolicy.verdict(true, "page:private:status:v3", now, now))
        assertNull(ChatTypeMemoryPolicy.verdict(false, "page:private:v2", now, now))
        assertEquals(false, ChatTypeMemoryPolicy.verdict(false, "page:private:settings:v2", now, now))
        assertEquals(false, ChatTypeMemoryPolicy.verdict(false, "user", null, now))
    }

    @Test fun weakGroupMemoryCanBeRecheckedAndRepairedWithoutTreatingUnknownAsPrivate() {
        val now = 2_000_000_000L
        assertNull(ChatTypeMemoryPolicy.verdict(true, "page:group:v2", now, now))
        assertEquals(false, ChatTypeMemoryPolicy.verdict(false, "page:private:status:v3", now, now))
    }

    @Test fun nameLookupRejectsShortPrefixesAndAmbiguousTruncation() {
        assertNull(ChatTypeMemoryPolicy.lookupKey("彳", setOf("阿宁")))
        assertNull(ChatTypeMemoryPolicy.lookupKey("阿宁", setOf("阿宁群")))
        val prefix = "这是一个很长的群聊会话名称用于验证"
        assertEquals(prefix + "一", ChatTypeMemoryPolicy.lookupKey(prefix, setOf(prefix + "一")))
        assertNull(ChatTypeMemoryPolicy.lookupKey(prefix, setOf(prefix + "一", prefix + "二")))
        assertEquals(prefix, ChatTypeMemoryPolicy.lookupKey(prefix, setOf(prefix, prefix + "一")))
    }
}
