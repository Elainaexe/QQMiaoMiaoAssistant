package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AiConversationPolicyTest {
    private val now = 10_000_000L
    private fun turn(user: String, reply: String, at: Long = now - 1000L) =
        listOf(ChatMemoryMessage("user", user, at), ChatMemoryMessage("assistant", reply, at))
    private val old = turn("文件收到了吗", "收到了，等会看看")

    @Test fun currentStateQuestionsDoNotLoadTheOldFileConversationInEitherMemoryMode() {
        for (persistent in listOf(false, true)) {
            for (text in listOf("在干嘛呀", "你在干嘛？", "你现在忙什么呢", "在吗", "你在做什么", "忙吗")) {
                val context = AiConversationPolicy.context(text, old, persistent, now)
                assertTrue(text, context.currentOnly)
                assertTrue(text, context.messages.isEmpty())
            }
        }
    }

    @Test fun identityCorrectionAndExplicitNewTopicDiscardTheOldConversation() {
        for (text in listOf("我就是彳亍啊", "你认错人了", "换个话题吧", "不聊这个了", "早上好")) {
            assertTrue(text, AiConversationPolicy.context(text, old, true, now, contact = "彳亍").currentOnly)
        }
    }

    @Test fun shortFollowUpsAndActualQuestionsAboutFilesStillHaveContext() {
        for (text in listOf("那当然了", "你呢", "然后呢", "为什么", "文件里面写了什么", "在干嘛这个说法是什么意思", "我就是想问刚才那件事", "我就是喜欢看文件啊")) {
            val context = AiConversationPolicy.context(text, old, false, now)
            assertFalse(text, context.currentOnly)
            assertEquals(old, context.messages)
        }
    }

    @Test fun followUpCannotResurrectTheTopicBeforeTheStateQuestion() {
        val after = turn("在干嘛呀", "在听你说话呀")
        val history = old + after
        for (persistent in listOf(false, true)) {
            assertEquals(after, AiConversationPolicy.context("那当然了", history, persistent, now).messages)
        }
        assertEquals(4, history.size) // 本地资料未删除
    }

    @Test fun explicitRecallCanCrossTheTopicBoundary() {
        val history = old + turn("你好", "嗨")
        assertEquals(history, AiConversationPolicy.context("还记得上次说的文件吗", history, true, now).messages)
    }

    @Test fun nicknameCorrectionUsesAnExactEscapedPrivateChatName() {
        val name = "小明(๑•̀ㅂ•́)"
        assertTrue(AiConversationPolicy.context("我是${name}啊", old, false, now, name).currentOnly)
        assertFalse(AiConversationPolicy.context("我就是喜欢看书啊", old, false, now, name).currentOnly)
    }

    @Test fun boundaryIsAppliedBeforeRetrievalEvenWhenItIsOutsideTheLastSixTurns() {
        val earlier = old + turn("换个话题吧", "好呀，聊聊露营")
        val history = earlier + (1..12).flatMap { turn("露营细节$it", "回答$it") }
        val result = AiConversationPolicy.context("文件怎么说", history, true, now)
        assertFalse(result.messages.any { it.text == "文件收到了吗" })
        assertEquals(history.takeLast(12), result.messages)
    }

    @Test fun persistentRecallStillRetrievesAnOlderUserGroundedTopicBeforeLimitingSize() {
        val history = old + (1..20).flatMap { turn("别的话题$it", "回答$it") }
        val result = AiConversationPolicy.context("还记得之前聊的文件吗", history, true, now)
        assertTrue(result.messages.any { it.text == "文件收到了吗" })
        assertEquals(history.takeLast(12), result.messages.takeLast(12))
        assertTrue(result.messages.size <= ChatMemoryPolicy.MAX_CONTEXT_MESSAGES)
    }

    @Test fun temporaryHistoryExpiresButPersistentRecallRemainsAvailable() {
        val earlier = turn("我想去露营", "可以先看天气", now - AiConversationPolicy.SESSION_GAP_MS - 1)
        assertTrue(AiConversationPolicy.context("去哪里比较好", earlier, false, now).messages.isEmpty())
        assertEquals(earlier, AiConversationPolicy.context("上次说的露营", earlier, true, now).messages)
    }

    @Test fun legacyTransferReceiptsAndOrphanedAssistantMessagesAreNotLoaded() {
        val history = listOf(ChatMemoryMessage("assistant", "旧的孤立回复", now)) +
            turn("对方已成功接收文件\"miaomiao_history_20261015.txt\"", "昨天文件里聊过") + old
        assertEquals(old, AiConversationPolicy.context("说说看", history, true, now).messages)
    }

    @Test fun olderStoredSystemCardAndItsGeneratedAnswerCannotPolluteTheNextTurn() {
        val polluted = turn("你们连续聊天7天，获得畅聊之火icon", "哦，还有这成就，火苗挺好看的")
        val actual = turn("你今天是怎么了", "没事，刚刚那句说岔了")
        assertEquals(actual, AiConversationPolicy.context("不干嘛", polluted + actual, true, now).messages)
        assertEquals(actual, AiConversationPolicy.context("不干嘛", polluted + actual, false, now).messages)
    }

    @Test fun defaultThreeSecondMinimumDoesNotFlattenAllShortReplyVariation() {
        val delays = (1..40).map { AiConversationPolicy.replyDelayMs("好的", 3, Random(it)) }
        assertTrue(delays.distinct().size > 20)
        assertTrue(delays.all { it in 3001L..4000L })
    }

    @Test fun consecutiveQuestionsTriggerPauseButAStatementResetsIt() {
        assertTrue(AiConversationPolicy.pauseQuestions(listOf("你呢？", "想聊什么呀？")))
        assertTrue(AiConversationPolicy.pauseQuestions(listOf("你呢", "说说看。")))
        assertFalse(AiConversationPolicy.pauseQuestions(listOf("你呢？")))
        assertFalse(AiConversationPolicy.pauseQuestions(listOf("你呢？", "我觉得可以")))
        assertFalse(AiConversationPolicy.endsWithQuestion("好的！"))
    }

    @Test fun randomLengthIncludesVeryShortRepliesAndIsBiasedTowardShort() {
        val random = Random(42)
        val plans = List(1000) { AiConversationPolicy.lengthPlan("random", random) }
        assertTrue(plans.any { it.maxTokens == 64 })
        assertTrue(plans.any { it.maxTokens == 320 })
        assertTrue(plans.count { it.maxTokens <= 96 } > 550)
        assertTrue(plans.count { it.maxTokens == 320 } < 150)
    }

    @Test fun delayKeepsZeroAndUserMinimumAndScalesWithMessageLength() {
        assertEquals(0L, AiConversationPolicy.replyDelayMs("字".repeat(100), 0, Random(1)))
        assertTrue(AiConversationPolicy.replyDelayMs("好的", 30, Random(1)) >= 30_000L)
        assertTrue(AiConversationPolicy.replyDelayMs("字".repeat(80), 1, Random(1)) >
            AiConversationPolicy.replyDelayMs("好的", 1, Random(1)))
    }

    @Test fun cleaningPreservesPunctuationQuestionsAndEmoji() {
        assertEquals("收到！！ 😊", AiConversationPolicy.cleanReply("  收到！！\n😊  "))
        assertEquals("怎么了？", AiConversationPolicy.cleanReply("怎么了？"))
        assertEquals("等等。。。", AiConversationPolicy.cleanReply("等等。。。"))
    }
}
