package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.AssistantSentMessageCache
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Replays the 2026-11-24 failure: a sent whole-row bubble was queued as incoming. */
class ReplyEchoRegressionTest {
    private val chat = "测试会话"
    private var now = 1_000L
    private fun own(text: String) = AssistantSentMessageCache.isLikelyAssistantMessage(text, chat, now)
    private fun bubble(text: String, top: Int) = UnreadMessageSelector.Bubble(text, top, 40, 1042)
    private fun visible(bubbles: List<UnreadMessageSelector.Bubble>) =
        UnreadMessageSelector.visibleIncomingTexts(bubbles, 1080, 2400)

    @Before fun reset() { AssistantSentMessageCache.clear() }

    @Test fun wholeRowSentBubblesCannotStartAnotherAiTurnAndTheChatCanBeLeft() {
        val timeline = ChatIncomingTimeline("regression")
        val queue = DeferredIncoming()
        val handoff = ReplyHandoffPolicy()
        val initial = listOf(bubble("你好", 500), bubble("在干嘛", 700), bubble("第三条来信", 900))
        timeline.reset(chat, visible(initial))
        var page = initial
        var aiTurnsStartedFromEcho = 0
        val replies = listOf("正在看你的消息", "今天过得怎么样", "可以接着聊")

        replies.forEach { reply ->
            now += 1_000
            AssistantSentMessageCache.record(chat, reply, now)
            // QQ reports a sent message with left=40 and right=1042, just like
            // the incoming nodes. Screen position alone cannot identify it.
            page = page + bubble(reply, page.last().top + 100)
            val evidence = UnreadMessageSelector.replyEvidence(page, 1080, 2400, ::own)
            assertEquals("第三条来信", evidence.latestIncoming)
            assertTrue(evidence.visibleOutgoing.contains(reply))
            assertNull(AiBubblePolicy.continuationBlockReason(
                AiBubblePolicy.Continuation("第三条来信", reply), evidence.latestIncoming, evidence.visibleOutgoing))
            repeat(3) {
                timeline.capture(chat, visible(page), ::own).forEach {
                    queue.offerChat(chat, false, it.text, now, "第三条来信", it.occurrenceId)
                }
                queue.discard(chat, false, ::own)
                if (queue.takeBatch(chat, false, now) != null) aiTurnsStartedFromEcho++
            }
        }
        assertEquals(0, aiTurnsStartedFromEcho)
        assertFalse(handoff.canLeave(false, queue.hasBatch(chat, false, now), now))
        now += 1_500
        assertTrue(handoff.canLeave(false, queue.hasBatch(chat, false, now), now))
    }

    @Test fun queueCapturedBeforeSendCacheWasUpdatedDropsEchoAndRetainsRealFollowup() {
        val queue = DeferredIncoming()
        queue.offerChat(chat, false, "助手刚发出的回复", now, "第一条来信", "chat:echo:1")
        queue.offerChat(chat, false, "紧接着来的新问题", now, "第一条来信", "chat:user:2")
        AssistantSentMessageCache.record(chat, "助手刚发出的回复", now)
        queue.discard(chat, false, ::own)
        val next = queue.takeBatch(chat, false, now)!!
        assertEquals(listOf("紧接着来的新问题"), next.texts)
        assertEquals(listOf("chat:user:2"), next.occurrenceIds)
    }

    @Test fun actualIncomingInterruptsOldBubblesAndRepeatedIncomingStillQueuesOnlyOnce() {
        val timeline = ChatIncomingTimeline("followup")
        val queue = DeferredIncoming()
        var page = listOf(bubble("第一条来信", 500))
        timeline.reset(chat, visible(page))
        AssistantSentMessageCache.record(chat, "第一轮回复", now)
        page = page + bubble("第一轮回复", 700)
        assertTrue(timeline.capture(chat, visible(page), ::own).isEmpty())

        page = page + bubble("下一条问题", 900)
        val evidence = UnreadMessageSelector.replyEvidence(page, 1080, 2400, ::own)
        assertTrue(AiBubblePolicy.continuationBlockReason(
            AiBubblePolicy.Continuation("第一条来信", "第一轮回复"),
            evidence.latestIncoming, evidence.visibleOutgoing)!!.startsWith("INCOMING_CHANGED"))
        val first = timeline.capture(chat, visible(page), ::own).single()
        queue.offerChat(chat, false, first.text, now, "第一条来信", first.occurrenceId)
        val turn = queue.takeBatch(chat, false, now)!!
        assertEquals(listOf("下一条问题"), turn.texts)

        now += 4_000
        AssistantSentMessageCache.record(chat, "第二轮回复", now)
        page = page + bubble("第二轮回复", 1100)
        assertTrue(timeline.capture(chat, visible(page), ::own).isEmpty())
        page = page + bubble("下一条问题", 1300)
        val repeated = timeline.capture(chat, visible(page), ::own).single()
        assertNotEquals(first.occurrenceId, repeated.occurrenceId)
        assertTrue(queue.offerChat(chat, false, repeated.text, now, "下一条问题", repeated.occurrenceId))
        assertTrue(timeline.capture(chat, visible(page), ::own).isEmpty())
        assertEquals(listOf("下一条问题"), queue.takeBatch(chat, false, now)!!.texts)
    }

    @Test fun mixedBatchKeepsRealMessagesAndAnEchoOnlyBatchIsDiscarded() {
        AssistantSentMessageCache.record(chat, "助手回复", now)
        val mixed = IncomingBurst(listOf("真正来信", "助手回复", "另一条来信"),
            listOf("user:1", "echo:2", "user:3"), "observed_during_send", true, 0)
        val clean = mixed.excluding(::own)!!
        assertEquals(listOf("真正来信", "另一条来信"), clean.texts)
        assertEquals(listOf("user:1", "user:3"), clean.occurrenceIds)
        assertFalse(clean.complete)
        assertNull(mixed.copy(texts = listOf("助手回复"), occurrenceIds = listOf("echo:2")).excluding(::own))
    }

    @Test fun sendGuardAlsoReadsBubblesUnderOwnScreenOffOverlay() {
        val nodes = listOf(
            ChatPageReader.Node(ChatPageReader.Bounds(168, 158, 718, 211), text = chat, visible = false),
            ChatPageReader.Node(ChatPageReader.Bounds(40, 800, 1042, 900), text = "对方来信", visible = false),
            ChatPageReader.Node(ChatPageReader.Bounds(40, 1000, 1042, 1100), text = "助手回复", visible = false),
            ChatPageReader.Node(ChatPageReader.Bounds(30, 2000, 800, 2130), editable = true, visible = false)
        )
        AssistantSentMessageCache.record(chat, "助手回复", now)
        val page = ChatPageReader.read(nodes, 1080, 2344, ChatPageReader.Environment(true, true, true))!!
        val evidence = UnreadMessageSelector.replyEvidence(page.bubbles, 1080, 2344, ::own)
        assertNull(AiBubblePolicy.continuationBlockReason(AiBubblePolicy.Continuation("对方来信", "助手回复"),
            evidence.latestIncoming, evidence.visibleOutgoing))
    }
}
