package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.GroupConversationSamples.Message
import com.miaomiao.assistant.core.GroupHistoryReader.Step
import com.miaomiao.assistant.core.meme.MemeEntry
import com.miaomiao.assistant.core.meme.MemeHit
import com.miaomiao.assistant.core.meme.MemeLibrary
import org.junit.Assert.*
import org.junit.Test

class GroupHistoryReaderTest {
    private val reader = GroupHistoryReader()
    private fun rows(vararg ids: Int) = ids.map { Message("聊天记录$it", "甲", 500) }
    private fun start(run: Long = 1, name: String = "讨论群", page: List<Message> = rows(6, 7, 8)) =
        reader.begin(run, name, page, "聊天记录8", "甲", 0)

    @Test fun readsOncePerGroupAndRun() {
        assertEquals(Step.OLDER, start())
        reader.stop()
        assertEquals(Step.READY, start())
        assertEquals(Step.OLDER, start(name = "其他群"))
        reader.stop()
        assertEquals(Step.OLDER, start(run = 2))
    }

    @Test fun interruptedFirstReadRetriesOncePerRunThenStops() {
        assertEquals(Step.OLDER, start())
        reader.abandon()
        assertEquals(Step.OLDER, start())
        reader.abandon()
        assertEquals(Step.READY, start())
        reader.stop()
        assertEquals(Step.OLDER, start(run = 2))
    }

    @Test fun enoughPriorRowsAvoidGestureButLaterRowsDoNotCount() {
        assertEquals(Step.READY, start(page = rows(2, 3, 4, 5, 6, 7, 8)))
        assertEquals(Step.OLDER, start(run = 2, page = rows(8, 9, 10, 11, 12, 13, 14)))
    }

    @Test fun twoOverlappingPagesOnlyAugmentContext() {
        val samples = GroupConversationSamples()
        val bubbles = rows(6, 7, 8).mapIndexed { i, m ->
            UnreadMessageSelector.Bubble(m.text, 200 + i * 100, 100, 500, m.sender)
        }
        samples.observe("讨论群", bubbles, 1080, 1920, 500, unread = 1)
        start()
        assertEquals(Step.WAIT, reader.advance(1, "讨论群", rows(6, 7, 8), 200, false))
        assertEquals(Step.RETURN, reader.advance(1, "讨论群", rows(4, 5, 6), 1200, false))
        assertEquals(Step.RETURN, reader.advance(1, "讨论群", rows(4, 5, 6), 2400, false))
        assertEquals(Step.RETURN, reader.advance(1, "讨论群", rows(4, 5, 6), 3600, false))
        assertEquals(Step.READY, reader.advance(1, "讨论群", rows(6, 7, 8), 4800, false))
        assertEquals(2, samples.prependHistory("讨论群", reader.history))
        assertEquals(0, samples.prependHistory("讨论群", reader.history))
        samples.observe("讨论群", bubbles, 1080, 1920, 5500, unread = 1)
        val context = samples.context("讨论群", 5500)
        assertEquals(rows(4, 5, 6, 7, 8).map { it.text }, context.map { it.text })
        assertTrue(context.take(2).none { it.isNew || it.liveAppend })
        assertEquals(listOf("聊天记录8"), samples.recent("讨论群", 5500).map { it.text })
        assertEquals(4, GroupObservedContext.snapshot(context, "聊天记录8", "甲", 5500).messages.size)
    }

    @Test fun disjointHistoryAndDifferentAuthorsCannotConfirmReturn() {
        start()
        assertEquals(Step.RETURN, reader.advance(1, "讨论群", rows(1, 2), 1200, false))
        assertTrue(reader.history.isEmpty())
        val mismatch = rows(6, 7, 8).map { it.copy(sender = "乙") }
        assertEquals(Step.RETURN, reader.advance(1, "讨论群", mismatch, 2400, false))
        assertEquals(Step.RETURN, reader.advance(1, "讨论群", mismatch, 3600, false))
        assertEquals(Step.CANCEL, reader.advance(1, "讨论群", mismatch, 4800, false))
    }

    @Test fun stopOnInteractionTimeoutRunOrChatChange() {
        start()
        assertEquals(Step.CANCEL, reader.advance(1, "讨论群", rows(6, 7, 8), 100, true))
        assertEquals(Step.CANCEL, reader.advance(1, "讨论群", emptyList(), 9100, false))
        assertEquals(Step.CANCEL, reader.advance(2, "讨论群", rows(6, 7, 8), 1200, false))
        assertEquals(Step.CANCEL, reader.advance(1, "另一群", rows(6, 7, 8), 1200, false))
    }

    @Test fun unknownMemesFragmentsAndBadTextStaySilent() {
        for (text in listOf("hyw", "希腊奶", "什么or", "你是or", "@鱼 接一下梗", "表情[群主]", "但是", "乱码\uFFFD"))
            assertNotNull(text, GroupReplyQuality.skipReason(text, false, false))
        for (text in listOf("这个是什么梗？", "hyw 什么意思", "明天几点开会", "SQL", "cpu", "不要玩梗了", "然后呢"))
            assertNull(text, GroupReplyQuality.skipReason(text, false, false))
        assertNull(GroupReplyQuality.skipReason("希腊奶", true, false))
        assertNotNull(GroupReplyQuality.skipReason("表情[群主]", true, true))
    }

    @Test fun onlyCurrentUsableMatchGroundsMeme() {
        val hit = MemeHit(MemeEntry("test", "测试", meaning = "测试"), "测试", 0, 2)
        val ref = MemeLibrary.Reference("资料", listOf(hit), listOf(hit), emptyList())
        assertTrue(GroupReplyQuality.grounded(ref))
        assertFalse(GroupReplyQuality.grounded(ref.copy(windowIds = setOf("test"))))
        assertFalse(GroupReplyQuality.grounded(ref.copy(groupTopic = "测试")))
        assertFalse(GroupReplyQuality.grounded(ref.copy(byTopic = true)))
        assertFalse(GroupReplyQuality.grounded(ref.copy(listing = true)))
        assertFalse(GroupReplyQuality.grounded(ref.copy(selected = emptyList())))
    }

    @Test fun weakContextAndUngroundedGuessesDoNotProduceSmallTalk() {
        assertNotNull(GroupReplyQuality.skipReason("太有生活了", false, false, 1))
        assertNull(GroupReplyQuality.skipReason("太有生活了", false, false, 6))
        assertTrue(GroupReplyQuality.guessesMeaning("xyz", "这仨字母啥意思呀"))
        assertTrue(GroupReplyQuality.guessesMeaning("or", "or是啥 爱迪生打错了吧"))
        assertFalse(GroupReplyQuality.guessesMeaning("怎么理解缩写", "这三个字母是什么意思"))
        assertFalse(GroupReplyQuality.guessesMeaning("几号集合", "周三，还是老地方"))
    }

    @Test fun sparseContextLeavesClearStatementsToTheModelButKeepsVagueOnesSkipped() {
        // 自包含的陈述不再被本地硬跳过，交给 sparseContext 提示约束模型；含糊短评仍本地拦下。
        assertNull(GroupReplyQuality.skipReason("吃得真好", false, false, 1))
        assertNull(GroupReplyQuality.skipReason("刷战锤视频", false, false, 0))
        assertNull(GroupReplyQuality.skipReason("明天几点开会", false, false, 0))
        assertNull(GroupReplyQuality.skipReason("@小鱼 过来", false, true, 0))
        assertNotNull(GroupReplyQuality.skipReason("@小鱼 接个梗", false, true, 0))
        assertNotNull(GroupReplyQuality.skipReason("太有生活了", false, false, 1))
        assertNull(GroupReplyQuality.skipReason("吃得真好", false, false, 2))
        assertNotNull(GroupReplyQuality.skipReason("这几个词是夸人的意思吗？感觉不太像呢", false, false, 1))
        assertNull(GroupReplyQuality.skipReason("这几个词是夸人的意思吗？感觉不太像呢", false, false, 3))
        assertNull(GroupReplyQuality.skipReason("@小鱼 这几个词什么意思", false, true, 0))
        assertTrue(GroupReplyQuality.guidance(directHit = false, sparseContext = true).contains("可核对的上文很少"))
        assertFalse(GroupReplyQuality.guidance(directHit = false).contains("可核对的上文很少"))
    }

    @Test fun ordinaryTargetCannotBorrowSomeoneElsesMessageOrMentionPriority() {
        val expected = AiBubblePolicy.Continuation("在吗", "", sender = "甲", group = true)
        val a = UnreadMessageSelector.Bubble("在吗", 300, 50, 450, "甲")
        val b = a.copy(sender = "乙", top = 600)
        fun latest(vararg rows: UnreadMessageSelector.Bubble) =
            GroupIncomingScorer.replyEvidence(rows.toList(), 1080, 1920, expected, emptyList()) { false }.latestIncoming
        assertNull(latest(b))
        assertNull(latest(a, b))
        assertEquals("在吗", latest(a))
        assertEquals("几点到", latest(a, b.copy(text = "几点到")))
    }
}
