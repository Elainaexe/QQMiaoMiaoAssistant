package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class FallbackReplyTextTest {
    @Test fun oldDefaultCatRepliesBecomeNeutralAndContainNoMasterOrCatSuffix() {
        val legacy = "喵~ 在听呢\n嗯嗯，我在呀\n主人怎么啦\n喵呜~ 别闹啦\n嗷~ 好嘛好嘛"
        assertEquals(FallbackReplyText.DEFAULT, FallbackReplyText.normalizeConfigured(legacy))
        assertEquals(FallbackReplyText.replies(""), FallbackReplyText.replies(legacy.replace("\n", "\r\n")))
        assertFalse(FallbackReplyText.replies(legacy).any { it.contains("喵") || it.contains("主人") })
    }

    @Test fun userWrittenFallbackTextIsPreservedIncludingDeliberateCharacterVoice() {
        val custom = "本鱼先记着\n自定义猫娘也要保留喵\n{name}，等我看看"
        assertEquals(custom, FallbackReplyText.normalizeConfigured(custom))
        assertEquals(custom.lines(), FallbackReplyText.replies(custom))
    }

    @Test fun blankPoolStillHasUsableNeutralReplies() {
        val replies = FallbackReplyText.replies("\r\n  \n")
        assertTrue(replies.isNotEmpty())
        assertTrue(replies.all { it.isNotBlank() })
    }
}
