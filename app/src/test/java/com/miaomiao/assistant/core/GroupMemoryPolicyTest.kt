package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupMemoryPolicyTest {
    private fun msg(sender: String?, text: String, at: Long, outgoing: Boolean = false) =
        GroupMemoryPolicy.TempMessage(sender, text, at, outgoing)

    @Test fun temporaryMemoryKeepsTenMinuteWindowAndDeduplicates() {
        val now = 1_000_000L
        val old = GroupMemoryPolicy.TempGroup(listOf(msg("甲", "十分钟前的消息", now - 600_001L)), refreshedAt = now)
        val merged = GroupMemoryPolicy.merge(old, listOf(
            msg("甲", "喜欢玩原神的消息", now - 60_000L),
            msg("甲", "喜欢玩原神的消息", now - 60_000L),
            msg("甲", "[图片]", now - 30_000L),
            msg("乙", "你好呀", now - 10_000L, outgoing = true)
        ), now)
        assertEquals(listOf("喜欢玩原神的消息", "你好呀"), merged.messages.map { it.text })
        assertTrue(merged.messages.any { it.outgoing })
        assertFalse(GroupMemoryPolicy.dueRefresh(merged, now))
        assertTrue(GroupMemoryPolicy.dueRefresh(merged, now + GroupMemoryPolicy.REFRESH_MS))
    }

    @Test fun extractsInterestsFromExplicitStatementsAndRepeatedTopics() {
        val now = 2_000_000L
        val messages = listOf(
            msg("甲", "我喜欢玩原神", now - 30_000L),
            msg("甲", "我在学画画", now - 20_000L),
            msg("乙", "今天游戏真好玩", now - 15_000L),
            msg("乙", "又在看游戏攻略", now - 14_000L),
            msg("乙", "游戏太肝了", now - 13_000L),
            msg("丙", "你喜欢玩什么游戏？", now - 10_000L),
            msg("助手", "我也喜欢玩原神", now - 5_000L, outgoing = true)
        )
        val extracted = GroupMemoryPolicy.extract(messages, now)
        assertTrue(extracted["甲"].orEmpty().any { it.key == "喜欢" && it.text.contains("玩原神") })
        assertTrue(extracted["甲"].orEmpty().any { it.text.contains("画画") })
        assertTrue(extracted["乙"].orEmpty().any { it.key == "兴趣" && it.text.contains("游戏") })
        assertNull(extracted["丙"])
        assertNull(extracted["助手"])
    }

    @Test fun memberBriefPrefersInterestsAndStaysShort() {
        val facts = listOf(
            GroupMemoryPolicy.MemberFact("近况", "近况：在健身", 1_000L),
            GroupMemoryPolicy.MemberFact("喜欢", "喜欢：玩原神", 900L),
            GroupMemoryPolicy.MemberFact("兴趣", "常聊游戏", 800L),
            GroupMemoryPolicy.MemberFact("计划", "计划：考试", 700L)
        )
        val brief = GroupMemoryPolicy.brief(facts, max = 2)
        assertTrue(brief.contains("喜欢：玩原神") && brief.contains("常聊游戏"))
        assertFalse(brief.contains("计划：考试"))
        assertTrue(brief.contains("永久记忆"))
    }

    @Test fun linkInvitesAndUnpromptedApologiesAreRejected() {
        assertNotNull(GroupReplyQuality.skipReason("888:/火影忍者#【abc】,复制链接打开游戏,和我切磋吧", false, false, 5))
        assertNotNull(GroupReplyQuality.skipReason("https://example.com/a", false, true, 5))
        assertTrue(GroupReplyQuality.awkwardSelfTalk("我不是啊", "哦 那我认错人了喵"))
        assertTrue(GroupReplyQuality.awkwardSelfTalk("我是盐城人", "盐城人呀 那确实认错了 抱歉抱歉"))
        assertFalse(GroupReplyQuality.awkwardSelfTalk("你认错人了", "抱歉抱歉，我刚才认错了"))
    }
}
