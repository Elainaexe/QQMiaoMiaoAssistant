package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class BasicDispatchBackoffTest {
    @Test fun threeFailuresPauseOnlyUntilThePerChatWindowExpires() {
        val now = 1_000_000L
        val failures = listOf(now - 20_000, now - 10_000, now)
        assertFalse(BasicDispatchBackoff.allowed(now, failures))
        assertTrue(BasicDispatchBackoff.allowed(now + BasicDispatchBackoff.WINDOW_MS, failures))
        assertTrue(BasicDispatchBackoff.allowed(now, listOf(now - 20_000, now - 10_000)))
    }

    @Test fun staleFailuresExpireAndClockRollbackKeepsRecentFailures() {
        val now = 1_000_000L
        assertTrue(BasicDispatchBackoff.allowed(now, List(3) { now - BasicDispatchBackoff.WINDOW_MS }))
        assertFalse(BasicDispatchBackoff.allowed(now, listOf(now + 1, now + 2, now + 3)))
    }
}
