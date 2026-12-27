package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ReplyHandoffPolicyTest {
    @Test fun immediateFollowupSurvivesCooldownAndRepeatedPageReads() {
        val queue = DeferredIncoming()
        val handoff = ReplyHandoffPolicy()
        val lastReplyAt = 10_000L
        queue.offerChat("测试会话", false, "第二条来信", 10_500L, "第一条来信")
        for (now in listOf(10_500L, 11_500L, 12_999L)) {
            assertTrue(ReplyHandoffPolicy.cooldownRemainingMs(lastReplyAt, 3, now) > 0)
            assertEquals(listOf("第二条来信"), queue.peekBatch("测试会话", false, now)?.texts)
            assertFalse(handoff.canLeave(false, queue.hasBatch("测试会话", false, now), now))
        }
        queue.offerChat("测试会话", false, "还有第三条", 12_000L, "第一条来信")
        assertEquals(0L, ReplyHandoffPolicy.cooldownRemainingMs(lastReplyAt, 3, 13_000L))
        assertEquals(listOf("第二条来信", "还有第三条"), queue.takeBatch("测试会话", false, 13_000L)?.texts)
        assertNull(queue.takeBatch("测试会话", false, 13_001L))
    }

    @Test fun interruptedBubbleSeriesRetainsNewTurnAndDoesNotRequeueTheOldTurn() {
        val queue = DeferredIncoming()
        val handoff = ReplyHandoffPolicy()
        assertFalse(handoff.canLeave(busy = true, pendingIncoming = false, now = 1000))
        assertFalse(queue.offerChat("测试", false, "旧来信", 1001, "旧来信"))
        assertTrue(queue.offerChat("测试", false, "别发了，换个问题", 1100, "旧来信"))
        assertFalse(handoff.canLeave(false, queue.hasBatch("测试", false, 1200), 1200))
        assertEquals(listOf("别发了，换个问题"), queue.takeBatch("测试", false, 1300)?.texts)
        assertFalse(handoff.canLeave(true, false, 1400))
        assertFalse(handoff.canLeave(false, false, 2000))
        assertTrue(handoff.canLeave(false, false, 3500))
    }

    @Test fun nextHeartbeatCanObserveAFollowupBeforeTheNavigationDeadline() {
        val p = ReplyHandoffPolicy()
        assertFalse(p.canLeave(false, false, 1000))
        assertFalse(p.canLeave(false, false, 2200))
        assertFalse(p.canLeave(false, true, 2400))
        assertFalse(p.canLeave(false, false, 3000))
        assertFalse(p.canLeave(false, false, 4499))
        assertTrue(p.canLeave(false, false, 4500))
    }

    @Test fun restartAndClockRollbackRequireFreshQuietPageEvidence() {
        val p = ReplyHandoffPolicy()
        p.canLeave(false, false, 1000)
        p.reset()
        assertFalse(p.canLeave(false, false, 10_000))
        assertFalse(p.canLeave(false, false, 9000))
        assertTrue(p.canLeave(false, false, 10_500))
        assertEquals(0L, ReplyHandoffPolicy.cooldownRemainingMs(null, 3, 1000))
        assertEquals(0L, ReplyHandoffPolicy.cooldownRemainingMs(2000, 3, 1000))
        assertEquals(0L, ReplyHandoffPolicy.cooldownRemainingMs(1000, -1, 2000))
    }

    @Test fun queuedTurnsStillRespectChatTypeExpiryAndStop() {
        val q = DeferredIncoming()
        q.offerChat("测试", null, "新问题", 1000)
        assertNull(q.peekBatch("测试", false, 2000))
        assertNotNull(q.peekBatch("测试", null, 2000))
        assertNull(q.peekBatch("测试", null, 61_001))
        q.offerChat("测试", null, "再问一句", 62_000)
        q.clear()
        assertNull(q.peekBatch("测试", null, 62_001))
    }

    @Test fun successfulClickBetweenHeartbeatsStillStartsTheLeaveTimer() {
        val gate = PostSendLeaveGate()
        assertFalse(gate.ready(false, 1_000L, 1_200L))
        gate.onSent(1_200L)
        assertFalse(gate.ready(false, 1_200L, 1_200L))
        assertFalse(gate.ready(false, 1_800L, 1_200L))
        assertTrue(gate.ready(false, 2_400L, 1_200L))
        gate.reset()
        assertFalse(gate.ready(false, 2_500L, 1_200L))
        assertFalse(gate.hasSent)
    }

    @Test fun postSendGateStaysOpenWhileAnotherReplyIsStillSending() {
        val gate = PostSendLeaveGate()
        gate.onSent(900L)
        assertFalse(gate.ready(true, 1_000L, 1_500L))
        assertFalse(gate.ready(false, 2_000L, 1_500L))
        assertFalse(gate.ready(true, 3_000L, 1_500L))
        assertFalse(gate.ready(false, 3_200L, 1_500L))
        assertFalse(gate.ready(false, 4_600L, 1_500L))
        assertTrue(gate.ready(false, 4_700L, 1_500L))
    }

    @Test fun selectionPassCancelledDraftAndFailedClickNeverCountAsASend() {
        val gate = PostSendLeaveGate()
        assertFalse(gate.ready(true, 1000, 1200))
        assertFalse(gate.ready(false, 2000, 1200))
        assertFalse(gate.ready(false, 10000, 1200))
        assertFalse(gate.hasSent)
    }

    @Test fun alreadyReadDeferredIncomingIsProcessedBeforeLeaving() {
        val gate = PostSendLeaveGate()
        val queue = DeferredIncoming()
        gate.onSent(1000)
        queue.offerChat("测试群", true, "还有一个问题", 1200)
        assertFalse(gate.ready(false, 3000, 1200, queue.hasBatch("测试群", true, 3000)))
        queue.takeBatch("测试群", true, 3100)
        assertFalse(gate.ready(false, 3100, 1200, false))
        assertTrue(gate.ready(false, 4300, 1200, false))
    }

    @Test fun subsequentBubblesRestartTheHoldAndClockRollbackRequiresFreshEvidence() {
        val gate = PostSendLeaveGate()
        gate.onSent(1000)
        gate.onSent(2000)
        assertFalse(gate.ready(false, 2500, 1200))
        assertFalse(gate.ready(false, 1500, 1200))
        assertTrue(gate.ready(false, 2700, 1200))
    }
}
