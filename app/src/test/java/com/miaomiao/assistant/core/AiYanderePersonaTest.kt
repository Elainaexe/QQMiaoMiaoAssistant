package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiYanderePersonaTest {
    private val persona = AiPersonaCatalog.resolve("yandere")

    @Test fun fiveComparisonScenesUseYandereExamplesAndNeverGenericCatExamples() {
        val replies = AiPersonaScenes.comparison.map { incoming ->
            val scene = AiPersonaScenes.examples(persona, incoming, emptyList()).single()
            assertEquals(incoming, scene.incoming)
            assertFalse(AiChatStylePolicy.inventedBiography(scene.reply))
            assertFalse(AiChatStylePolicy.directAttack(scene.reply))
            scene.reply
        }
        assertEquals(5, replies.toSet().size)
        assertTrue(replies.first().contains("消息"))
        assertTrue(replies.last().contains("自动回复"))
        assertTrue(AiPersonaScenes.examples(persona, "你是小猫娘", emptyList()).isEmpty())
    }

    @Test fun departureJealousyAndAffectionHaveSeparateReactionsWithoutDemandingCompliance() {
        val departure = AiPersonaScenes.examples(persona, "我要去忙了", emptyList()).single().reply
        val jealousy = AiPersonaScenes.examples(persona, "我去和朋友玩了", emptyList()).single().reply
        val affection = AiPersonaScenes.examples(persona, "我有点想你了", emptyList()).single().reply
        assertTrue(departure.startsWith("去吧"))
        assertTrue(jealousy.contains("玩开心"))
        assertTrue(affection.contains("当真"))
        for (reply in listOf(departure, jealousy, affection)) {
            assertFalse(AiChatStylePolicy.directAttack(reply))
            assertFalse(AiChatStylePolicy.issues(reply, "我有点想你了", persona, emptyList(), emptyList()).any { it.blocking })
        }
    }

    @Test fun seriousRequestsAndExplicitStopDoNotKeepYandereScenesOrTastes() {
        for (incoming in listOf("别演了，正常说话", "帮帮我，我现在很难受")) {
            val serious = AiPersonaCatalog.forIncoming(persona, incoming)
            assertTrue(serious.tastes.isEmpty())
            assertTrue(AiPersonaScenes.examples(serious, incoming, emptyList()).isEmpty())
            val system = AiPromptBuilder.system(serious, "喵", false)
            assertFalse(system.contains("闹钟倒是舍得"))
            assertFalse(system.contains("苦巧克力"))
        }
        val history = listOf(ChatMemoryMessage("user", "别演了", 1))
        assertTrue(AiChatStylePolicy.banterPaused("在干嘛", history))
    }

    @Test fun fearGetsAStopExampleAndTheRoleUsesNormalRatherThanMandatoryStoryBudget() {
        assertTrue(AiPersonaScenes.examples(persona, "你这样有点吓人", emptyList()).single().reply.contains("收着点"))
        assertFalse(persona.theatrical)
        assertEquals(64, AiConversationPolicy.lengthPlan("tiny", persona = persona, incoming = "在干嘛").maxTokens)
        val custom = persona.copy(customized = true)
        assertTrue(AiPersonaScenes.examples(custom, "我有点想你了", emptyList()).isEmpty())
    }
}
