package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ChatMemoryPolicyTest {
    @Test fun newGroupDefaultsRespectPrivateChoicePauseRemovalAndCapacity() {
        val group = ChatMemoryConversation("群", true)
        fun discover(existing: ChatMemoryProfile? = null, master: Boolean = true, paused: Boolean = false,
                     excluded: Boolean = false, count: Int = 0) =
            ChatMemoryPolicy.discoveredGroup(group, existing, master, paused, excluded, count)
        val created = discover()!!
        assertTrue(created.enabled)
        assertEquals(300, created.maxMessages)
        assertNull(discover(ChatMemoryProfile(group, enabled = false, maxMessages = 40)))
        assertNull(discover(master = false))
        assertNull(discover(paused = true))
        assertNull(discover(excluded = true))
        assertNull(discover(count = ChatMemoryPolicy.MAX_CHATS))
        assertNull(ChatMemoryPolicy.discoveredGroup(group.copy(isGroup = false), null, true, false, false, 0))
    }
    @Test fun assistantOnlyTopicsCannotPullOldMessagesBackIntoContext() {
        val old = listOf(ChatMemoryMessage("user", "你好呀", 1L),
            ChatMemoryMessage("assistant", "还在想那个文件", 1L))
        val other = (0..12).flatMap { listOf(ChatMemoryMessage("user", "别的话题$it", it + 2L),
            ChatMemoryMessage("assistant", "别的回复$it", it + 2L)) }
        val selected = ChatMemoryPolicy.relevantMessages(old + other, "文件说了什么")
        assertFalse(selected.any { it.text == "还在想那个文件" })
        assertEquals(other.takeLast(12), selected)
    }

    @Test fun fileTransferReceiptsCannotBeSavedAsChatMemory() {
        val profile = ChatMemoryProfile(ChatMemoryConversation("甲", false), enabled = true)
        assertEquals(profile, profile.remember("对方已成功接收文件\"test.txt\"", "收到就好", 1L))
    }

    private fun privateChat(name: String) = ChatMemoryConversation.of(name, false)!!

    @Test fun eachChatReadsOnlyItsOwnMessagesAndFacts() {
        val a = privateChat("甲")
        val b = privateChat("乙")
        val pa = ChatMemoryProfile(a, enabled = true).remember("我喜欢烤肉", "好呀，下次聊", 1L)
        val pb = ChatMemoryProfile(b, enabled = true).remember("我喜欢游泳", "一起聊游泳", 2L)
        val profiles = mapOf(a.key to pa, b.key to pb)
        val actual = ChatMemoryPolicy.context(profiles, a, true)
        assertEquals(pa.messages, actual.messages)
        assertEquals(listOf("喜欢：烤肉"), actual.facts.map { it.text })
        assertFalse(actual.messages.any { it.text.contains("游泳") })
    }

    @Test fun groupAndPrivateWithSameNameStaySeparate() {
        val private = privateChat("猫娘")
        val group = ChatMemoryConversation.of("猫娘", true)!!
        assertNotEquals(private.key, group.key)
        val profile = ChatMemoryProfile(private, enabled = true).remember("我喜欢烤肉", "我记住啦", 1L)
        assertFalse(ChatMemoryPolicy.context(mapOf(private.key to profile), group, true).enabled)
    }

    @Test fun similarLongNamesNeverShareMemory() {
        val a = privateChat("这是一个很长的聊天名称用于测试甲")
        val b = privateChat("这是一个很长的聊天名称用于测试乙")
        val truncated = privateChat("这是一个很长的聊天名称用于测试")
        val profile = ChatMemoryProfile(a, enabled = true).remember("今天好开心", "怎么啦", 1L)
        val profiles = mapOf(a.key to profile)
        assertTrue(ChatMemoryPolicy.context(profiles, b, true).messages.isEmpty())
        assertTrue(ChatMemoryPolicy.context(profiles, truncated, true).messages.isEmpty())
    }

    @Test fun aggregateNotificationTitleUsesSameConversation() {
        assertEquals(privateChat("甲").key, privateChat(" 甲（3条新消息） ").key)
        assertNull(ChatMemoryConversation.of("", false))
        assertNull(ChatMemoryConversation.of("猫娘", null))
    }

    @Test fun masterSwitchPauseKeepsPerChatSelectionAndContent() {
        val chat = privateChat("甲")
        val profile = ChatMemoryProfile(chat, enabled = true).remember("你好呀", "你好", 1L)
        val profiles = mapOf(chat.key to profile)
        assertFalse(ChatMemoryPolicy.context(profiles, chat, false).enabled)
        assertFalse(ChatMemoryPolicy.context(profiles, chat, true, paused = true).enabled)
        assertEquals(profile.messages, ChatMemoryPolicy.context(profiles, chat, true).messages)
        assertTrue(profile.enabled)
    }

    @Test fun disabledChatDoesNotReadOrWrite() {
        val chat = privateChat("甲")
        val profile = ChatMemoryProfile(chat)
        assertEquals(profile, profile.remember("我喜欢烤肉", "好啊", 1L))
        assertFalse(ChatMemoryPolicy.context(mapOf(chat.key to profile), chat, true).enabled)
    }

    @Test fun groupRecentDialogueDoesNotCreatePersonalFacts() {
        val group = ChatMemoryConversation.of("猫娘", true)!!
        val profile = ChatMemoryProfile(group, enabled = true)
            .remember("小甲: 我喜欢烤肉", "听起来不错", 1L)
            .remember("小乙: 我喜欢游泳", "有空再聊", 2L)
        assertEquals(4, profile.messages.size)
        assertTrue(profile.facts.isEmpty())
    }

    @Test fun capacityDropsWholeOldTurnsAndEachProfileHasOwnLimit() {
        var a = ChatMemoryProfile(privateChat("甲"), true, 4)
        var b = ChatMemoryProfile(privateChat("乙"), true, 20)
        repeat(6) { i ->
            a = a.remember("话题$i", "回答$i", i.toLong())
            b = b.remember("话题$i", "回答$i", i.toLong())
        }
        assertEquals(listOf("话题4", "回答4", "话题5", "回答5"), a.messages.map { it.text })
        assertEquals(12, b.messages.size)
        assertEquals(4, ChatMemoryPolicy.capacity(5))
        assertEquals(4, ChatMemoryPolicy.capacity(1))
        assertEquals(998, ChatMemoryPolicy.capacity(999))
        assertEquals(1000, ChatMemoryPolicy.capacity(10001))
    }

    @Test fun preferencesAccumulateAndOppositeStatementCorrectsTheSameItem() {
        var profile = ChatMemoryProfile(privateChat("甲"), enabled = true)
        profile = profile.remember("我喜欢烤肉", "好呀", 1L).remember("我喜欢游泳", "可以啊", 2L)
        assertEquals(listOf("喜欢：烤肉", "喜欢：游泳"), profile.facts.map { it.text })
        profile = profile.remember("我不喜欢烤肉", "好的", 3L)
        assertEquals(listOf("喜欢：游泳", "不喜欢：烤肉"), profile.facts.map { it.text })
        repeat(ChatMemoryPolicy.MAX_FACTS + 4) { profile = profile.remember("我喜欢话题$it", "好的", 4L + it) }
        assertEquals(ChatMemoryPolicy.MAX_FACTS, profile.facts.size)
    }

    @Test fun namesAndCurrentActivitiesReplaceTheOldValue() {
        val profile = ChatMemoryProfile(privateChat("甲"), enabled = true)
            .remember("我叫小甲，我最近在玩原神", "好的", 1L)
            .remember("你可以叫我阿甲\n我最近在玩鸣潮", "好呀", 2L)
        assertEquals(listOf("称呼：阿甲", "近况：鸣潮"), profile.facts.map { it.text })
    }

    @Test fun questionsQuotesAndHypotheticalsNeverBecomeLongTermFacts() {
        val profile = ChatMemoryProfile(privateChat("甲"), enabled = true)
        for (text in listOf("我喜欢烤肉吗？", "我喜欢烤肉么", "他说我喜欢烤肉", "如果我喜欢烤肉呢？",
            "“我喜欢烤肉”是他讲的", "他说：“我叫小甲，我喜欢烤肉，我最近在玩原神”",
            "他说：我叫小甲，我喜欢烤肉", "我是觉得烤肉不错", "我叫你不要说话")) {
            assertTrue(text, profile.remember(text, "聊聊看", 1L).facts.isEmpty())
        }
    }

    @Test fun systemInteractionsDoNotPolluteChatMemory() {
        val profile = ChatMemoryProfile(privateChat("甲"), enabled = true)
        for (text in listOf("甲戳了戳你", "你与甲已完成“摸摸头”，获得摸摸头icon，查看详情")) {
            assertEquals(profile, profile.remember(text, "收到啦", 1L))
        }
    }

    @Test fun manualCorrectionsSurviveAutomaticExtractionAndCapacityPressure() {
        val manual = ChatMemoryFact("手动:称呼:123", "称呼：阿甲", 1L)
        var profile = ChatMemoryProfile(privateChat("甲"), enabled = true, facts = listOf(manual))
        profile = profile.remember("我叫小甲", "你好", 2L)
        assertEquals(listOf(manual), profile.facts)
        repeat(ChatMemoryPolicy.MAX_FACTS + 4) { profile = profile.remember("我喜欢话题$it", "好的", 3L + it) }
        assertTrue(manual in profile.facts)
        assertEquals(ChatMemoryPolicy.MAX_FACTS, profile.facts.size)
    }

    @Test fun topicRetrievalBringsBackOlderRelevantTurnAndKeepsLatestSixTurns() {
        var profile = ChatMemoryProfile(privateChat("甲"), enabled = true, maxMessages = 100)
        profile = profile.remember("上次烤肉特别好吃", "下次再去吃烤肉", 1L)
        repeat(20) { profile = profile.remember("消息$it", "回复$it", 2L + it) }
        val selected = ChatMemoryPolicy.relevantMessages(profile.messages, "上次烤肉怎么样")
        assertTrue(selected.any { it.text == "上次烤肉特别好吃" })
        assertEquals(profile.messages.takeLast(12), selected.takeLast(12))
        assertTrue(selected.size <= ChatMemoryPolicy.MAX_CONTEXT_MESSAGES)
        assertTrue(selected.chunked(2).all { it[0].role == "user" && it[1].role == "assistant" })
    }

    @Test fun unrelatedQueryDoesNotLoadEveryStoredMessage() {
        val messages = (0..20).flatMap { listOf(ChatMemoryMessage("user", "话题$it", it.toLong()),
            ChatMemoryMessage("assistant", "回复$it", it.toLong())) }
        assertEquals(messages.takeLast(12), ChatMemoryPolicy.relevantMessages(messages, "天气晴朗"))
        assertEquals(messages.takeLast(12), ChatMemoryPolicy.relevantMessages(messages, ""))
    }

    @Test fun clearRemovesMessagesAndFactsWhilePreservingSettings() {
        val old = ChatMemoryProfile(privateChat("甲"), true, 40).remember("我叫小甲", "你好呀", 9L)
        val cleared = old.cleared()
        assertTrue(cleared.messages.isEmpty())
        assertTrue(cleared.facts.isEmpty())
        assertEquals(0L, cleared.updatedAt)
        assertTrue(cleared.enabled)
        assertEquals(40, cleared.maxMessages)
        assertTrue(ChatMemoryPolicy.context(mapOf(cleared.conversation.key to cleared), cleared.conversation, true).enabled)
    }

    @Test fun legacyOwnerMismatchNeverMigratesAnotherChatContent() {
        assertNull(ChatMemoryPolicy.legacyConversation("乙", "甲"))
        assertEquals(privateChat("甲"), ChatMemoryPolicy.legacyConversation("甲", ""))
        assertEquals(privateChat("甲"), ChatMemoryPolicy.legacyConversation("甲", "甲（2条消息）"))
    }

    @Test fun settingsImportPreservesLocalContentAndTimestamp() {
        val old = ChatMemoryProfile(privateChat("甲"), true, 20).remember("我喜欢烤肉", "好呀", 9L)
        val restored = ChatMemoryPolicy.restoreSettings(old, false, 40)
        assertEquals(old.messages, restored.messages)
        assertEquals(old.facts, restored.facts)
        assertEquals(9L, restored.updatedAt)
        assertFalse(restored.enabled)
        assertEquals(40, restored.maxMessages)
    }

    @Test fun sensitiveAndCredentialContentsNeverEnterMemory() {
        val old = ChatMemoryProfile(privateChat("甲"), enabled = true)
        for (text in listOf("给我转账", "验证码是123456", "我的密码是abcd", "API key: abcdef", "我的身份证是123456199901012345")) {
            assertEquals(text, old, old.remember(text, "收到啦", 1L))
            assertEquals(text, old, old.remember("你好", text, 1L))
        }
    }
}
