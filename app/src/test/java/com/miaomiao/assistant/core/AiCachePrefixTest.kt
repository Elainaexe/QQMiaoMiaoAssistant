package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiCachePrefixTest {
    private val persona = AiPersonaCatalog.resolve("leader")
    private fun request(chat: String, text: String, time: String, length: String, old: List<Pair<String, String>>): List<Pair<String, String>> {
        val brief = AiPromptBuilder.brief(persona, chat, chat == "测试群", length,
            AiConversationPolicy.Context(emptyList(), false, "当前问题"), emptyList(), emptyList(), text, time)
        return AiPromptBuilder.messages(AiPromptBuilder.system(persona, "喵", false), old, text, brief)
    }

    @Test fun chatTimeLengthAndIntentChangesDoNotChangeFirstSystem() {
        val a = request("甲", "在干嘛", "10:00", "短句", emptyList())
        val b = request("测试群", "聊啥", "11:00", "长一点", listOf("user" to "旧消息", "assistant" to "旧回复"))
        assertEquals(a.first(), b.first())
        assertNotEquals(a[a.lastIndex - 1], b[b.lastIndex - 1])
        assertFalse(a.first().second.contains("10:00"))
        assertFalse(b.first().second.contains("测试群"))
        assertEquals(listOf("system", "user", "assistant", "system", "user"), b.map { it.first })
        assertEquals("user" to "聊啥", b.last())
        assertEquals("user" to "旧消息", b[1])
        assertEquals("assistant" to "旧回复", b[2])
    }

    @Test fun reviewReusesEntireOriginalPrefixAndCannotReplaceTheRealIncoming() {
        val original = request("甲", "@喵 在干嘛", "10:00", "短句", emptyList())
        val review = AiPromptBuilder.reviewMessages(original, "待修稿", "不要编造经历")
        assertEquals(original, review.take(original.size))
        assertEquals("user" to "@喵 在干嘛", review[original.size - 1])
        assertEquals("assistant" to "待修稿", review[original.size])
    }

    @Test fun selectedPersonalityAndBanterSettingDoChangeStablePrompt() {
        val a = AiPromptBuilder.system(persona, "喵", false)
        assertNotEquals(a, AiPromptBuilder.system(AiPersonaCatalog.resolve("cat"), "喵", false))
        assertNotEquals(a, AiPromptBuilder.system(persona, "喵", false, false))
    }

    @Test fun peerProfileAndConversationMoveOnlyChangeTheDynamicBrief() {
        val normal = AiPersonaCatalog.resolve("natural")
        val now = System.currentTimeMillis()
        val history = listOf("嗯", "行", "知道了", "下课了").map { ChatMemoryMessage("user", it, now) }
        val profile = AiRegisterPolicy.plan(normal, "好", history, false, now = now)
        assertNotNull(profile.profile)
        val system = AiPromptBuilder.system(normal, "喵", false)
        val first = AiPromptBuilder.brief(normal, "甲", false, "短句", AiConversationPolicy.Context(emptyList(), true, "当前消息"),
            emptyList(), emptyList(), "好", register = profile)
        val second = AiPromptBuilder.brief(normal, "乙群", true, "按内容展开", AiConversationPolicy.Context(emptyList(), false, "本轮"),
            emptyList(), emptyList(), "来几句语录")
        val a = AiPromptBuilder.messages(system, emptyList(), "好", first)
        val b = AiPromptBuilder.messages(system, emptyList(), "来几句语录", second)
        assertEquals(a.first(), b.first())
        assertFalse(a.first().second.contains("字数中位"))
        assertTrue(a[a.lastIndex - 1].second.contains("字数中位"))
        assertEquals("user" to "好", a.last())
    }
}
