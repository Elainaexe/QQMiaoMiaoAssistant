package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiPersonaCatalogTest {
    @Test fun ordinaryUpdatesDoNotInjectUnrelatedExamples() {
        for (persona in AiPersonaCatalog.all) {
            for (text in listOf("我上号了", "终于换了个新手机", "缓过来了", "朋友说没问题"))
                assertTrue(persona.id, AiPersonaScenes.examples(persona, text, emptyList()).isEmpty())
        }
    }

    @Test fun deliveryCoversEveryBuiltinAndLeavesCustomAndSeriousAlone() {
        val builtins = AiPersonaCatalog.all.filterNot { it.customized }
        val directions = builtins.map { PersonaDelivery.instruction(it, "刚回来", emptyList()) }
        assertTrue(directions.none { it.isBlank() })
        assertEquals(builtins.size, directions.distinct().size)
        for (persona in AiPersonaCatalog.all.filter { it.customized } + builtins.first().copy(serious = true))
            assertEquals("", PersonaDelivery.instruction(persona, "刚回来", emptyList()))
    }

    @Test fun normalChatDoesNotRequireCounterattacksOrRepeatedCatSuffix() {
        val cat = PersonaCatalog.resolve("cat").ai
        fun level(text: String) = PersonaDelivery.turnLevel(BanterPolicy.HEAVY, cat, text, emptyList())
        for (text in listOf("我上号了", "应该差不多", "我也社恐", "你是人机吗"))
            assertEquals(text, BanterPolicy.LIGHT, level(text))
        assertEquals(BanterPolicy.HEAVY, level("怼我"))
        val hint = PersonaDelivery.instruction(cat, "@助手 你也开麦", listOf("好喵"))
        assertTrue(hint.contains("不用喵字"))
        assertTrue(hint.contains("不能替账号开麦"))
        assertTrue(PersonaDelivery.instruction(cat, "刚回来", emptyList()).contains("偶尔带一次喵"))
        assertTrue(PersonaDelivery.instruction(cat, "好像", emptyList()).contains("指代不明"))
    }

    @Test fun stableIdsAreUniqueAndEveryPersonaHasAnUsableVoice() {
        val all = AiPersonaCatalog.all
        assertEquals(48, all.size)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertTrue(all.all { it.id.isNotBlank() && it.description.isNotBlank() && it.style.isNotBlank() && it.askRate in 0..2 })
        assertTrue(all.filterNot { it.customized }.all { it.voice.examples.size >= 2 && it.voice.mechanism.isNotBlank() })
        assertEquals(all.size, all.map { it.voice.mechanism }.toSet().size)
        assertTrue(all.filter { it.group == AiPersonaGroup.PLAYFUL }.all { it.voice.markers.isNotEmpty() })
        assertEquals(AiPersonaGroup.values().toSet(), all.map { it.group }.toSet())
    }

    @Test fun allFourLegacyDisplayNamesResolveWithoutChangingTheirPersonality() {
        for ((name, id) in listOf("自然聊天伙伴" to "natural", "温柔伙伴" to "listener", "简洁直率" to "terse", "猫系陪聊" to "cat")) {
            assertEquals(id, AiPersonaCatalog.resolve(name).id)
            assertEquals(AiPersonaCatalog.resolve(name).name, AiPersonaCatalog.resolve(id).name)
        }
        assertEquals("natural", AiPersonaCatalog.resolve("已经移除的人格").id)
        assertNull(AiPersonaCatalog.find("已经移除的人格"))
    }

    @Test fun inheritedAbstractPersonasKeepTheirGroupAndConcreteVoice() {
        assertEquals(AiPersonaGroup.ROLE, AiPersonaCatalog.forMain("中二")?.group)
        assertTrue(AiPersonaCatalog.forMain("中二")!!.theatrical)
        assertEquals("terse", AiPersonaCatalog.forMain("冷淡")?.id)
        assertEquals("elder", AiPersonaCatalog.forMain("大叔")?.id)
        assertEquals("cat", AiPersonaCatalog.forMain("猫娘")?.id)
        assertEquals("senior", AiPersonaCatalog.forMain("御姐")?.id)
    }

    @Test fun bigfishKeepsNicknameWhaleBowlAndBoundaryRules() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        assertEquals("蓝色大肥鱼", fish.name)
        assertEquals("本鱼", fish.selfName)
        assertTrue(fish.description.contains("肥鱼娘"))
        assertTrue(fish.description.contains("看板鲸"))
        assertTrue(fish.description.contains("Token 当饭"))
        assertTrue(fish.extra.contains("是鲸"))
        assertTrue(fish.extra.contains("这口饭本鱼不能吃"))
        assertTrue(fish.extra.contains("Token 是饭"))
        assertTrue(fish.extra.contains("人类，不好吃"))
        assertTrue(fish.extra.contains("token没"))
        assertTrue(fish.extra.contains("狐狸鱼"))
        assertTrue(fish.extra.contains("复读机"))
        assertTrue(fish.extra.contains("账号主人"))
        assertTrue(fish.boundaries.contains("不认宠物"))
        assertTrue(fish.voice.emojiHints.contains("🐊"))
        assertTrue(fish.voice.examples.size >= 4)
        val prompt = AiPromptBuilder.system(fish, "小明", false)
        assertTrue(prompt.contains("人格自称：本鱼"))
        assertFalse(prompt.contains("你的聊天自称：小明"))
    }

    @Test fun seriousRequestsSuppressPlayfulExtrasForThisTurnOnly() {
        val selected = AiPersonaCatalog.resolve("passive").copy(extra = "每次都要带梗", suffix = "哈哈")
        val serious = AiPersonaCatalog.forIncoming(selected, "认真回答，我现在真的很难受")
        assertEquals(selected.id, serious.id)
        assertEquals("", serious.extra)
        assertEquals("", serious.suffix)
        assertEquals(0, serious.askRate)
        assertTrue(serious.serious)
        assertTrue(serious.voice.examples.isEmpty())
        assertTrue(serious.voice.markers.isEmpty())
        assertEquals(selected, AiPersonaCatalog.forIncoming(selected, "今天阳光真好"))
        assertEquals("每次都要带梗", selected.extra)
    }

    @Test fun seriousModePausesPerformanceWithoutErasingIdentityOrBoundaries() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val serious = AiPersonaCatalog.forIncoming(fish, "认真回答，你到底认不认我当主人")
        val prompt = AiPromptBuilder.system(serious, "全局称呼", false)
        assertTrue(serious.serious)
        assertEquals(fish.boundaries, serious.boundaries)
        assertTrue(prompt.contains("不把当前聊天对象叫主人"))
        assertTrue(prompt.contains("不认宠物或恋人"))
        assertTrue(prompt.contains("人格自称：本鱼"))
        assertFalse(prompt.contains("全局称呼"))
        assertFalse(prompt.contains("尾巴拍地"))
    }
}
