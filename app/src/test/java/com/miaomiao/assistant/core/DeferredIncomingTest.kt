package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class DeferredIncomingTest {
    private val private = ChatMemoryConversation.of("猫娘", false)!!

    @Test fun originalInFlightMessageAndRepeatedSnapshotsDoNotQueueAgain() {
        val queue = DeferredIncoming()
        assertFalse(queue.offer(private, "原消息", 1L, "原消息"))
        assertTrue(queue.offer(private, "上次烤肉怎么样", 2L, "原消息"))
        assertFalse(queue.offer(private, "上次烤肉怎么样", 3L, "原消息"))
        assertEquals("上次烤肉怎么样", queue.take(private, 4L)?.text)
        assertNull(queue.take(private, 5L))
    }

    @Test fun latestNewMessageReplacesEarlierOneWithoutUnboundedQueue() {
        val queue = DeferredIncoming()
        queue.offer(private, "上一句", 1L)
        queue.offer(private, "最新一句", 2L)
        assertEquals("最新一句", queue.take(private, 3L)?.text)
    }

    @Test fun productionBatchRetainsEarlierMessagesAndUnknownTypesWithoutCrossingChats() {
        val queue = DeferredIncoming()
        queue.offerChat("测试", null, "发个说说", 10)
        queue.offerChat("测试", null, "别发", 11)
        assertEquals(listOf("发个说说", "别发"), queue.takeBatch("测试", null, 12)?.texts)
        queue.offerChat("测试", null, "未知类型", 13)
        assertNull(queue.takeBatch("测试", false, 14))
        assertNull(queue.takeBatch("测试", null, 15))
    }

    @Test fun batchCapsAtFiveAndKeepsLatestCancellation() {
        val queue = DeferredIncoming()
        repeat(6) { queue.offer(private, "来信$it", it + 1L) }
        queue.offer(private, "别发了", 8)
        assertEquals(listOf("来信2", "来信3", "来信4", "来信5", "别发了"), queue.takeBatch(private.name, false, 9)?.texts)
    }

    @Test fun switchingChatOrTypeDiscardsThePendingText() {
        val queue = DeferredIncoming()
        queue.offer(private, "来信", 1L)
        assertNull(queue.take(ChatMemoryConversation.of("猫娘", true), 2L))
        assertNull(queue.take(private, 3L))
    }

    @Test fun expiredStoppedOrUnknownConversationIsDiscarded() {
        val queue = DeferredIncoming()
        assertFalse(queue.offer(null, "来信", 1L))
        queue.offer(private, "来信", 1L)
        assertNull(queue.take(private, 60_002L))
        queue.offer(private, "来信", 60_003L)
        queue.clear()
        assertNull(queue.take(private, 60_004L))
    }

    @Test fun distinctObservedOccurrencesKeepRepeatedTextAndTheirOwnIds() {
        val queue = DeferredIncoming()
        assertTrue(queue.offer(private, "重复来信", 10L, "重复来信", "chat:one:1"))
        assertTrue(queue.offer(private, "重复来信", 11L, "重复来信", "chat:one:2"))
        assertFalse(queue.offer(private, "重复来信", 12L, "重复来信", "chat:one:2"))
        val batch = queue.takeBatch(private.name, false, 13L)!!
        assertEquals(listOf("重复来信", "重复来信"), batch.texts)
        assertEquals(listOf("chat:one:1", "chat:one:2"), batch.occurrenceIds)
    }

    @Test fun unknownChatQueueAlsoKeepsRepeatedObservedOccurrences() {
        val queue = DeferredIncoming()
        assertTrue(queue.offerChat("待识别会话", null, "重复来信", 20L, "重复来信", "chat:unknown:1"))
        assertTrue(queue.offerChat("待识别会话", null, "重复来信", 21L, "重复来信", "chat:unknown:2"))
        assertFalse(queue.offerChat("待识别会话", null, "重复来信", 22L, "重复来信", "chat:unknown:2"))
        val batch = queue.takeBatch("待识别会话", null, 23L)!!
        assertEquals(listOf("重复来信", "重复来信"), batch.texts)
        assertEquals(listOf("chat:unknown:1", "chat:unknown:2"), batch.occurrenceIds)
    }
}
