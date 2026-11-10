package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiPersonaCatalogTest {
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
