package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class CustomPersonaCardTest {
    private val base = AiPersonaCatalog.resolve("cat")
    @Test fun derivedCardsRetainVoiceExamplesAndTastesAfterEditingMechanism() {
        val card = CustomPersonaCard.derive(base, "新猫猫").copy(mechanism = "先轻轻顶一句再接话")
        assertNull(card.problem())
        val persona = card.persona()
        assertEquals(card.key, persona.id)
        assertEquals(card.mechanism, persona.voice.mechanism)
        assertEquals(base.voice.examples.take(3), persona.voice.examples)
        assertEquals(base.tastes, persona.tastes)
        assertTrue(persona.customized)
        assertTrue(AiPromptBuilder.system(persona, "", false).contains(card.mechanism))
    }

    @Test fun blankCardUsesNaturalVoiceWhileKeepingItsStableSelectionKey() {
        val card = CustomPersonaCard(name = "小白")
        assertEquals(card.key, card.persona().id)
        assertEquals("小白", card.persona().name)
        assertEquals(AiPersonaCatalog.resolve("natural").voice.mechanism, card.persona().voice.mechanism)
    }

    @Test fun derivedIdentityIsEditableAndItsBoundariesSurviveSeriousMode() {
        val card = CustomPersonaCard.derive(AiPersonaCatalog.resolve("bigfish"), "我的鱼")
        assertEquals("本鱼", card.selfCall)
        assertTrue(card.avoid.contains("不把当前聊天对象叫主人"))
        val edited = card.copy(selfCall = "小鲸", avoid = "不讨论账号主人的隐私").persona()
        val prompt = AiPromptBuilder.system(AiPersonaCatalog.forIncoming(edited, "认真回答"), "全局名", false)
        assertTrue(prompt.contains("人格自称：小鲸"))
        assertTrue(prompt.contains("不讨论账号主人的隐私"))
        assertFalse(prompt.contains("全局名"))
        assertFalse(prompt.contains("不认主人"))
    }

    @Test fun allBuiltinsCanBeDerivedIntoAValidCard() {
        AiPersonaCatalog.all.filter { it.id != "custom" }.forEach {
            val card = CustomPersonaCard.derive(it, it.name.take(12))
            assertNull(it.id + ": " + card.problem(), card.problem())
        }
    }

    @Test fun multipleCardsRoundTripAndReplacementDoesNotCreateANewCard() {
        val first = CustomPersonaCard.derive(base, "猫一")
        val second = CustomPersonaCard.derive(AiPersonaCatalog.resolve("bigfish"), "鱼二")
        val cards = listOf(first, second)
        val decoded = CustomPersonaLibrary.decode(CustomPersonaLibrary.encode(cards))
        assertEquals(cards, decoded)
        val updated = CustomPersonaLibrary.save(decoded, first.copy(mechanism = "直说"))
        assertEquals(2, updated.size)
        assertEquals("直说", updated.first { it.id == first.id }.mechanism)
    }

    @Test fun invalidCardsDuplicatesAndOverflowCannotOverwriteLibrary() {
        val valid = CustomPersonaCard(name = "甲", mechanism = "直接说")
        for (invalid in listOf(valid.copy(name = "!!!"), valid.copy(role = "长".repeat(41)),
            valid.copy(examples = List(4) { AiVoiceExample("问", "答") }),
            valid.copy(examples = listOf(AiVoiceExample("问", ""))), valid.copy(avoid = "边".repeat(121)))) {
            assertNotNull(invalid.problem())
            assertTrue(runCatching { CustomPersonaLibrary.save(emptyList(), invalid) }.isFailure)
        }
        assertTrue(runCatching { CustomPersonaLibrary.decode(CustomPersonaLibrary.encode(listOf(valid, valid))) }.isFailure)
        assertTrue(runCatching { CustomPersonaLibrary.save(listOf(valid), valid.copy(id = "new")) }.isFailure)
        val full = List(20) { CustomPersonaCard(name = "卡$it") }
        assertTrue(runCatching { CustomPersonaLibrary.save(full, valid) }.isFailure)
        assertEquals(20, CustomPersonaLibrary.save(full, full.first().copy(role = "改")).size)
    }

    @Test fun roleIdentityAndBanterAreIndependentFromHumanImpersonation() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        assertTrue(fish.aiSelfAware)
        assertTrue(fish.voice.examples.size >= 3)
        assertTrue(AiPersonaScenes.examples(fish, "你是人机吗", emptyList()).isNotEmpty())
        val prompt = AiPromptBuilder.system(fish, "", false)
        assertTrue(prompt.contains("如实承认"))
        assertTrue(prompt.contains("不冒充真人"))
        val card = CustomPersonaCard.derive(fish, "安静鱼").copy(allowBanter = false, allowSelfDisclosure = false)
        assertFalse(card.persona().allowBanter)
        assertFalse(card.persona().aiSelfAware)
        assertTrue(AiPromptBuilder.system(card.persona(), "", false).contains("不自证真人或否认自动回复"))
    }
}

