package com.miaomiao.assistant.chat

import com.miaomiao.assistant.core.PersonaProvider
import org.junit.Assert.*
import org.junit.Test

class DirectChatPolicyTest {
    @Test fun draftAndAttachmentsDoNotTurnAnUnsentConversationIntoAnExistingOne() {
        assertTrue(DirectChatPolicy.isNewConversation(DirectConversation("draft", draft = "保留草稿", draftAttachments = listOf(
            DirectAttachment("a", "photo.jpg", "image/jpeg", 10, "photo.jpg")))))
        assertFalse(DirectChatPolicy.isNewConversation(DirectConversation("sent", messages = listOf(DirectMessage("u", "user", "已发送")))))
    }
    private fun m(id: String, role: String, text: String, status: String = "complete") =
        DirectMessage(id, role, text, reasoning = "不应发回服务的思考", status = status)

    @Test fun onlyCompletePairsFromThisConversationEnterContext() {
        val messages = listOf(m("u1", "user", "成功问题"), m("a1", "assistant", "完整回答"),
            m("u2", "user", "中断问题"), m("a2", "assistant", "半截内容", "stopped"),
            m("u3", "user", "失败问题"), m("a3", "assistant", "失败正文", "error"),
            m("u4", "user", "当前问题"))
        assertEquals(listOf("user" to "成功问题", "assistant" to "完整回答", "user" to "当前问题"),
            DirectChatPolicy.context(messages, "u4"))
    }

    @Test fun regeneratedRequestEndsAtItsUserAndExcludesItsPreviousAnswer() {
        val messages = listOf(m("u", "user", "重新回答这个"), m("a", "assistant", "待替换答案"))
        assertEquals(listOf("user" to "重新回答这个"), DirectChatPolicy.context(messages, "u"))
    }

    @Test fun contextDropsOldPairsAsAWholeAndNeverTruncatesCurrentQuestion() {
        val messages = listOf(m("u1", "user", "旧问题旧问题"), m("a1", "assistant", "旧回答旧回答"),
            m("u2", "user", "新问题"), m("a2", "assistant", "新回答"), m("u3", "user", "当前问题"))
        assertEquals(listOf("user" to "新问题", "assistant" to "新回答", "user" to "当前问题"), DirectChatPolicy.context(messages, "u3", 12))
        assertEquals(listOf("user" to "当前问题"), DirectChatPolicy.context(messages, "u3", 1))
    }

    @Test fun personalityIsOnByDefaultAndCanBeCompletelyDisabledInThePrompt() {
        assertTrue(DirectConversation("id").usePersona)
        val persona = PersonaProvider.AiPersona("测试肥鱼", "会讲故事的鱼", "生动", "鲸", "补充要求", selfName = "本鱼", boundaries = "仅为虚构角色")
        val enabled = DirectChatPolicy.system(persona)
        assertTrue(enabled.contains("测试肥鱼")); assertTrue(enabled.contains("补充要求"))
        assertTrue(enabled.contains("仅为虚构角色")); assertTrue(enabled.contains("本鱼"))
        val disabled = DirectChatPolicy.system(null)
        assertFalse(disabled.contains("测试肥鱼")); assertTrue(disabled.contains("通用 AI 助手"))
        assertFalse(enabled.contains("替用户回复 QQ")); assertFalse(enabled.contains("只输出一条"))
    }

    @Test fun streamParsesReasoningContentUnicodeFinishAndUsageOnlyFrames() {
        assertEquals(DirectChatPolicy.Chunk("你好🐾\n", "思考", null), DirectChatPolicy.chunk(
            """{"choices":[{"delta":{"content":"你好🐾\n","reasoning_content":"思考"},"finish_reason":null}]}"""))
        assertEquals("stop", DirectChatPolicy.chunk("""{"choices":[{"delta":{},"finish_reason":"stop"}]}""").finish)
        assertEquals(DirectChatPolicy.Chunk(), DirectChatPolicy.chunk("""{"choices":[],"usage":{"total_tokens":42}}"""))
        assertEquals("普通 JSON", DirectChatPolicy.chunk("""{"choices":[{"message":{"content":"普通 JSON"}}]}""").content)
    }

    @Test fun serviceErrorBodyIsNeverShownAsAnAnswer() {
        val failure = runCatching { DirectChatPolicy.chunk("""{"error":{"message":"server secret"}}""") }.exceptionOrNull()
        assertNotNull(failure); assertFalse(failure!!.message.orEmpty().contains("secret"))
        assertTrue(DirectChatPolicy.httpError(429).contains("额度"))
        assertTrue(DirectChatPolicy.httpError(402).contains("余额"))
    }

    @Test fun storageLimitRequiresNewChatWithoutDeletingOldMessages() {
        val messages = (1..200).map { m("$it", if (it % 2 == 0) "assistant" else "user", "内容") }
        val conversation = DirectConversation("id", messages = messages)
        assertFalse(DirectChatPolicy.canSend(conversation)); assertEquals(200, conversation.messages.size)
        assertEquals("第一句 第二句", DirectChatPolicy.title("  第一句\n 第二句  "))
        assertEquals(24, DirectChatPolicy.title("长".repeat(80)).length)
    }
}
