package com.miaomiao.assistant.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AssistantSentMessageCacheTest {
    @Before
    fun reset() {
        AssistantSentMessageCache.clear()
    }

    @Test
    fun truncatedPreviewMatchesRecentAssistantMessage() {
        AssistantSentMessageCache.record("彳亍", "刚忙完手头的事，正瘫着呢。你呢？", now = 1_000L)

        assertTrue(AssistantSentMessageCache.isLikelyAssistantMessage("刚忙完手头的事", "彳亍", now = 2_000L))
        assertFalse(AssistantSentMessageCache.isLikelyAssistantMessage("吃饭中", "彳亍", now = 2_000L))
    }

    @Test
    fun oldMessageExpiresAndDifferentChatDoesNotMatch() {
        AssistantSentMessageCache.record("彳亍", "这句只属于一个聊天", now = 1_000L)

        assertFalse(AssistantSentMessageCache.isLikelyAssistantMessage("这句只属于一个聊天", "猫娘", now = 2_000L))
        assertFalse(
            AssistantSentMessageCache.isLikelyAssistantMessage(
                "这句只属于一个聊天", "彳亍", now = 10 * 60_000L + 1_001L
            )
        )
    }

    @Test
    fun aVisibleReplyStaysProtectedAfterMoreThanEightBubblesWereSent() {
        repeat(20) { AssistantSentMessageCache.record("测试", "第${it}条助手消息", now = 1_000L + it) }
        assertTrue(AssistantSentMessageCache.isLikelyAssistantMessage("第0条助手消息", "测试", now = 2_000L))
        assertFalse(AssistantSentMessageCache.isLikelyAssistantMessage("真正新来信", "测试", now = 2_000L))
    }

    @Test
    fun nonMessagePrefixOnOwnSentBubbleStillCountsAsAssistantMessage() {
        val chat = "Steam🐟🐉混杂游戏群"
        AssistantSentMessageCache.record(chat, "影之心2、格兰蒂亚、异度装甲，这几个都比较老。够冷吗", now = 1_000L)

        assertTrue(AssistantSentMessageCache.isLikelyAssistantMessage(
            "【QQ非正文节点，不作为来信】影之心2、", chat, now = 2_000L
        ))
        assertTrue(AssistantSentMessageCache.isLikelyAssistantMessage(
            "【QQ非正文节点，不作为来信】影之心2、格兰蒂亚、异度装甲，这几个都比较老。够冷吗", chat, now = 2_000L
        ))
        assertFalse(AssistantSentMessageCache.isLikelyAssistantMessage(
            "【QQ非正文节点，不作为来信】别人说的话", chat, now = 2_000L
        ))
    }
}
