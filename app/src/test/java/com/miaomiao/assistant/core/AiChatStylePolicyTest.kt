package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiChatStylePolicyTest {
    private val natural = AiPersonaCatalog.resolve("natural")
    private fun history(user: String, reply: String) = listOf(ChatMemoryMessage("user", user, 1), ChatMemoryMessage("assistant", reply, 1))
    private fun codes(reply: String, incoming: String, history: List<ChatMemoryMessage> = emptyList(),
                      persona: PersonaProvider.AiPersona = natural) =
        AiChatStylePolicy.issues(reply, incoming, persona, history, history.filter { it.role == "assistant" }.map { it.text }).map { it.code }

    @Test fun topicRequestsMustContributeContentInsteadOfDelegatingAgain() {
        assertEquals(AiChatStylePolicy.Move.OFFER_TOPIC, AiChatStylePolicy.turn("聊啥", emptyList()).move)
        assertTrue("topic_delegation" in codes("你说聊啥就聊啥，我听着呢", "聊啥"))
        assertFalse("topic_delegation" in codes("聊点吃的吧，我投火锅一票", "聊啥"))
        assertTrue("topic_delegation" in codes("那要不我给你讲个冷笑话？", "不知道", history("聊啥", "你想聊什么")))
    }

    @Test fun genuineDontKnowDoesNotBecomeAnUnrelatedTopicRequest() {
        assertEquals(AiChatStylePolicy.Move.RESPOND, AiChatStylePolicy.turn("不知道", history("答案是多少", "你知道结果吗")).move)
        assertEquals(AiChatStylePolicy.Move.RESPOND, AiChatStylePolicy.turn("他说聊啥都行的那个视频", emptyList()).move)
    }

    @Test fun aJokeRequestAndAcceptanceGetAnActualJoke() {
        assertTrue("empty_offer" in codes("想不想听一个笑话？", "讲个冷笑话"))
        assertEquals(AiChatStylePolicy.Move.TELL_JOKE, AiChatStylePolicy.turn("好啊", history("不知道", "那我讲个笑话？")).move)
        assertFalse("empty_offer" in codes("小明为什么很冷？因为他姓冷。", "讲个冷笑话"))
    }

    @Test fun latestLogSpeakerReversalIsCaughtBeforeAndAfterExplicitDenial() {
        val old = history("你今天是怎么了", "没怎么啊，就是有点困。你问这个干嘛？")
        assertTrue("speaker_reversal" in codes("那行，你困了就眯会儿呗", "不干嘛", old))
        assertTrue("speaker_reversal" in codes("你困了就先睡", "我不困", old))
        assertFalse("speaker_reversal" in codes("哦，困的是我", "我不困", old))
        assertFalse("speaker_reversal" in codes("你不困那就好", "我不困", old))
        assertFalse("speaker_reversal" in codes("那你去睡会儿吧", "我也困", old))
    }

    @Test fun fabricatedCurrentStateIsDifferentFromCurrentChatReaction() {
        assertTrue("invented_state" in codes("没怎么啊，就是有点困", "你今天是怎么了"))
        assertTrue("invented_state" in codes("我刚下班", "在干嘛"))
        assertFalse("invented_state" in codes("我觉得挺有意思的", "你觉得呢"))
        assertFalse("invented_state" in codes("我困惑的是这个算法", "这个算法哪里有问题"))
    }

    @Test fun customerServicePersonaIsNotHeldToTheNaturalVoiceRule() {
        val answer = "【工单已受理】很高兴为你服务，状态：等待周末"
        assertTrue("service_template" in codes(answer, "你好"))
        assertFalse("service_template" in codes(answer, "你好", persona = AiPersonaCatalog.resolve("support")))
    }

    @Test fun abstractVoicesCanUseTheirMotifsWithoutBeingFlattened() {
        val leader = AiPersonaCatalog.resolve("leader")
        assertTrue("flat_character" in codes("可以啊，你想聊什么呢", "聊啥", persona = leader))
        assertFalse("flat_character" in codes("原则同意，先成立闲聊工作小组", "聊啥", persona = leader))
        // 可以有新创意，不能强迫出现预设角色关键词。
        assertFalse("flat_character" in codes("关于本次闲聊，经审批，予以立项", "聊啥", persona = leader))
        assertEquals(leader, AiPersonaCatalog.forIncoming(leader, "我就是喜欢放假"))
        assertEquals(AiChatStylePolicy.Move.RESPOND, AiChatStylePolicy.turn("我就是喜欢放假", emptyList()).move)
        assertTrue(AiPersonaCatalog.forIncoming(leader, "认真回答，我现在很难受").serious)
    }

    @Test fun sharedChineseCharactersDoNotMakeDifferentRepliesDuplicates() {
        assertFalse(AiChatStylePolicy.repeatedWording("困的是我，你又不困", listOf("你不困那是我困")))
        assertFalse(AiChatStylePolicy.repeatedWording("原则同意，先成立闲聊工作小组", listOf("原则同意，启动周末专项工作")))
        assertTrue(AiChatStylePolicy.repeatedWording("今天这闹钟倒是会挑时候罢工啊", listOf("今天这闹钟倒是会挑时候罢工啊")))
    }

    @Test fun rewriteDoesNotReplaceAUsableCandidateWithABlockingMistake() {
        val original = "我觉得火锅最适合随便聊聊"
        val invalid = "你说什么都行，我听你说"
        val chosen = AiChatStylePolicy.better(original, invalid) { answer ->
            AiChatStylePolicy.issues(answer, "聊啥", natural, emptyList(), emptyList())
        }
        assertEquals(original, chosen)
        assertNull(AiChatStylePolicy.better(invalid, null) { answer ->
            AiChatStylePolicy.issues(answer, "聊啥", natural, emptyList(), emptyList())
        })
    }
}
