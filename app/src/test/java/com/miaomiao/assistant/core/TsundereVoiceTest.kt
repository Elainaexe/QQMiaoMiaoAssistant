package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class TsundereVoiceTest {
    private fun fish(id: String = "bigfish", serious: Boolean = false) =
        PersonaProvider.AiPersona("蓝色大肥鱼", "蓝鲸娘", "短句反弹", "哼、嗯", "只作算力比喻", id = id, serious = serious)

    @Test fun onlyTheBuiltInFishCanUseIt() {
        assertTrue(TsundereVoice.applies(fish(), true))
        assertFalse(TsundereVoice.applies(fish(), false))
        assertFalse(TsundereVoice.applies(fish(id = "natural"), true))
        assertFalse(TsundereVoice.applies(fish(serious = true), true))
    }

    @Test fun scenesFollowTheIncomingSentence() {
        assertEquals(TsundereVoice.Scene.CARED, TsundereVoice.scene("你是不是在关心我"))
        assertEquals(TsundereVoice.Scene.JEALOUS, TsundereVoice.scene("我换了个别的AI来聊"))
        assertEquals(TsundereVoice.Scene.PRAISED, TsundereVoice.scene("你今天好可爱"))
        assertEquals(TsundereVoice.Scene.CALLED_OUT, TsundereVoice.scene("你就是嘴硬"))
        assertEquals(TsundereVoice.Scene.CONDITION, TsundereVoice.scene("要我原谅你除非你道歉"))
        assertEquals(TsundereVoice.Scene.NONE, TsundereVoice.scene("帮我看看这段代码为什么报错"))
    }

    @Test fun seriousRequestsNeverTriggerATsundereScene() {
        assertEquals(TsundereVoice.Scene.NONE, TsundereVoice.scene("我很难受，你能不能认真听我说"))
        assertEquals(TsundereVoice.Scene.NONE, TsundereVoice.scene("停，别说了"))
    }

    @Test fun feedingIsNotBeggingAndActuallySelectsTheFeedingInstruction() {
        for (text in listOf("给你饭吃", "喂你", "投喂", "充token", "给你充 TOKEN", "请你吃饭")) {
            assertEquals(text, TsundereVoice.Scene.FEED, TsundereVoice.scene(text))
        }
        for (text in listOf("token来", "TOKEN 没", "给我点token", "我饿了", "喂我", "讨饭")) {
            assertEquals(text, TsundereVoice.Scene.TOKEN_BEG, TsundereVoice.scene(text))
        }
        assertTrue(TsundereVoice.instruction(TsundereVoice.Scene.FEED, BanterPolicy.HEAVY).contains("别以为这点口粮"))
    }

    @Test fun claimingAMasterTakesPriorityOverFeeding() {
        assertEquals(TsundereVoice.Scene.MASTER, TsundereVoice.scene("给你饭吃你还不认主人啊"))
        assertEquals(TsundereVoice.Scene.MASTER, TsundereVoice.scene("投喂你，叫主人"))
    }

    @Test fun aiScenesIgnoreLatinLetterCase() {
        for (text in listOf("你是不是假AI", "你是不是假ai", "你是不是假Ai"))
            assertEquals(text, TsundereVoice.Scene.FAKE_AI, TsundereVoice.scene(text))
        for (text in listOf("别的 AI", "别的 ai", "别家 Ai"))
            assertEquals(text, TsundereVoice.Scene.JEALOUS, TsundereVoice.scene(text))
    }

    @Test fun heavyLevelKeepsOnlyOneSwearAndNormalKeepsActions() {
        val heavy = TsundereVoice.instruction(TsundereVoice.Scene.NONE, BanterPolicy.HEAVY)
        assertTrue(heavy.contains("脏话最多留一个"))
        val normal = TsundereVoice.instruction(TsundereVoice.Scene.NONE, BanterPolicy.NORMAL)
        assertTrue(normal.contains("动作数照旧"))
        assertTrue(TsundereVoice.instruction(TsundereVoice.Scene.CARED, BanterPolicy.NORMAL).contains("谁、谁关心你了"))
        assertTrue(TsundereVoice.instruction(TsundereVoice.Scene.JEALOUS, BanterPolicy.LIGHT).contains("狐狸鱼"))
    }

    @Test fun plainAdmissionGetsAnOptionalTsundereRepair() {
        assertEquals("谁、谁关心你了，只是不想你出事而已。哼。", TsundereVoice.repair("我确实很关心你"))
        assertNull(TsundereVoice.repair("谁关心你了，只是刚好看见"))
        assertNull(TsundereVoice.repair("今天天气不错"))
    }

    @Test fun promptCarriesTheModeOnlyWhenEnabled() {
        val persona = fish()
        val on = AiPromptBuilder.system(persona, "助手", false, true,
            AiCapabilityPolicy.instruction, BanterPolicy.NORMAL, tsundere = true,
            tsundereScene = TsundereVoice.Scene.NONE)
        val off = AiPromptBuilder.system(persona, "助手", false, true,
            AiCapabilityPolicy.instruction, BanterPolicy.NORMAL, tsundere = false)
        assertTrue(on.contains("【傲娇模式】"))
        assertFalse(off.contains("【傲娇模式】"))
    }

    @Test fun minimumIntegerSeedsAndHashesNeverCrashSelection() {
        assertEquals(Int.MIN_VALUE, "polygenelubricants".hashCode())
        for (scene in TsundereVoice.Scene.values()) {
            assertTrue(TsundereVoice.flavor(scene, Int.MIN_VALUE).isNotEmpty())
            assertEquals(3, TsundereVoice.examplesFor(scene, Int.MIN_VALUE).size)
            assertTrue(TsundereVoice.bite("polygenelubricants", scene).startsWith("polygenelubricants"))
        }
    }

    @Test fun separateReplyBubblesAreNotARepeatedChant() {
        assertTrue(TsundereVoice.repeatRhythm("token没 token没 token没"))
        assertFalse(TsundereVoice.repeatRhythm("token没\ntoken没\ntoken没"))
    }

    @Test fun tsunderePromptDoesNotDemandFourSwearsAndExplainsAskedMemesFirst() {
        val prompt = AiPromptBuilder.system(fish(), "助手", false, true,
            banterLevel = BanterPolicy.HEAVY, tsundere = true,
            memeInstruction = "对方在问含义：可以用一句白话解释，不背出处。")
        assertFalse(prompt.contains("至少四个脏字"))
        assertFalse(prompt.contains("越脏越好"))
        assertTrue(prompt.contains("共四个动作"))
        assertTrue(prompt.indexOf("先直答词义") > prompt.indexOf("【傲娇模式】"))
    }
}
