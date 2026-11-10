package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class SharedPersonaTest {
    @Test fun allOldRewritePayloadsSurviveSharedCatalog() {
        for (old in TextProcessor.rewriteDefinitions()) {
            val profile = PersonaCatalog.find(old.name)!!
            assertEquals(old.name, profile.ai.name)
            assertEquals(old.defaultRules, profile.rewrite.defaultRules)
            assertEquals(old.suffixPool, profile.rewrite.suffixPool)
            assertEquals(old.emojiPool, profile.rewrite.emojiPool)
            if (profile.id != "custom") assertTrue(profile.ai.voice.examples.size >= 2)
        }
        assertEquals(PersonaCatalog.all.size, PersonaCatalog.all.map { it.name }.toSet().size)
        assertEquals(PersonaCatalog.all.map { it.name }, TextProcessor.builtinPersonas().map { it.name })
    }
    @Test fun independentSlotsAndOptionalFollowUseSameStableIdentities() {
        assertEquals("chuuni", PersonaCatalog.selectedAi("猫娘", "chuuni", false).id)
        assertEquals("chuuni", PersonaCatalog.selectedAi("御姐", "chuuni", false).id)
        assertEquals("cat", PersonaCatalog.selectedAi("猫娘", "chuuni", true).id)
        assertEquals("senior", PersonaCatalog.selectedAi("御姐", "chuuni", true).id)
        assertEquals("cat", PersonaCatalog.resolve("main:猫娘").id)
        assertEquals("cat", PersonaCatalog.resolve("猫系陪聊").id)
    }
    @Test fun eachOrdinaryPersonaGetsOptionalMildBanterButSeriousModeDoesNot() {
        for (profile in PersonaCatalog.all.filter { it.group in setOf(AiPersonaGroup.NATURAL, AiPersonaGroup.ROLE) && !it.ai.theatrical }) {
            assertTrue(AiPromptBuilder.system(profile.ai, "", false).contains("日常人格也要有一点锋芒"))
            assertFalse(AiPromptBuilder.system(profile.ai, "", false, false).contains("日常人格也要有一点锋芒"))
            val serious = AiPersonaCatalog.forIncoming(profile.ai, "我现在很难受，认真回答")
            assertTrue(serious.serious)
            assertFalse(AiPromptBuilder.system(serious, "", false).contains("日常人格也要有一点锋芒"))
        }
    }
    @Test fun targetedPersonaMechanismsDoNotCollapseIntoSameVoice() {
        val ids = listOf("tsundere", "shy", "troll", "knowitall", "arguer", "client", "defender")
        assertEquals(ids.size, ids.map { PersonaCatalog.resolve(it).ai.voice.mechanism }.toSet().size)
        assertEquals(setOf(HumorTarget.SELF), PersonaCatalog.resolve("jiahao").ai.targets)
        assertTrue(PersonaCatalog.resolve("knowitall").ai.voice.mechanism.contains("不能为了角色编"))
    }
    @Test fun explicitStopPersistsThroughSmallTalkUntilExplicitResume() {
        val history = listOf(ChatMemoryMessage("user", "别演了，正常说话", 1), ChatMemoryMessage("assistant", "好", 1))
        assertTrue(AiChatStylePolicy.banterPaused("在干嘛", history))
        assertFalse(AiChatStylePolicy.banterPaused("可以开玩笑了", history))
        assertTrue(AiPersonaCatalog.forIncoming(PersonaCatalog.resolve("chuuni").ai, "在干嘛", true).serious)
        assertFalse(AiChatStylePolicy.seriousRequest("死亡细胞这个游戏好玩"))
    }
    @Test fun attackGuardAllowsQuotesCriticismOfIdeasAndRejectionOfAbuse() {
        assertTrue(AiChatStylePolicy.directAttack("你就是个废物"))
        assertTrue(AiChatStylePolicy.directAttack("你只能跟我聊天"))
        assertFalse(AiChatStylePolicy.directAttack("你这个方案有个逻辑漏洞"))
        assertFalse(AiChatStylePolicy.directAttack("不要说你是个废物"))
        assertFalse(AiChatStylePolicy.directAttack("他说“你是个废物”，这话不应该拿来攻击你"))
    }
}
