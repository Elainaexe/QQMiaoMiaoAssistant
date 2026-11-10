package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiGroupParticipationTest {
    @Test fun unmentionedClosingResponsesCanRemainSilentWithoutCallingAi() {
        for (text in listOf("嗯", "好", "收到", "哈哈", "喵呜", "😂😂", "/今日老婆"))
            assertFalse(text, AiGroupParticipation.decide(text, true, false).allowed)
    }

    @Test fun directQuestionsNumbersAndShortRequestsAreNeverFilteredByLength() {
        for (text in listOf("？", "???", "嗯？", "谁", "怎么", "发我", "1", "我也是", "救命", "🆘"))
            assertTrue(text, AiGroupParticipation.decide(text, true, false).allowed)
    }

    @Test fun mentionedShortMessagesAndPrivateOrUnknownChatsRemainAvailable() {
        for (text in listOf("嗯", "好", "😂")) {
            assertTrue(text, AiGroupParticipation.decide(text, true, true).allowed)
            assertTrue(text, AiGroupParticipation.decide(text, false, false).allowed)
            assertTrue(text, AiGroupParticipation.decide(text, null, false).allowed)
        }
    }

    @Test fun mediaPlaceholderDoesNotBecomeAnImaginedPhotoEvenWhenMentioned() {
        for (text in listOf("[图片]", "[图片:abc.jpg]", "表情[动画表情]", "[图片] [图片]", "@测试账号\u2005[图片]", "[有人@我] @测试账号 [图片]"))
            assertFalse(text, AiGroupParticipation.decide(text, true, true).allowed)
        assertTrue(AiGroupParticipation.decide("这张[图片]怎么保存", true, false).allowed)
    }
}
