package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AiBigfishVoiceTest {
    @Test fun humanVoiceDropsFishCatchphrasesAndHeavyLines() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val human = AiPersonaCatalog.bigfishVoice(fish, AiPersonaCatalog.VOICE_HUMAN)
        assertFalse(human.extra.contains("Token 是饭"))
        assertFalse(human.extra.contains("复读机"))
        assertTrue(human.extra.contains("晚安"))
        assertTrue(human.extra.contains("这话我记下了"))
        assertTrue(human.style.contains("口语"))
        assertTrue(human.style.contains("单字"))
        assertEquals("", human.selfName)
        assertFalse(human.description.contains("傲娇护食"))
    }

    @Test fun fishVoiceKeepsTheOriginalPersonaUntouched() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        assertSame(fish, AiPersonaCatalog.bigfishVoice(fish, AiPersonaCatalog.VOICE_FISH))
        assertSame(fish, AiPersonaCatalog.bigfishVoice(fish, "unknown"))
        assertEquals("本鱼", fish.selfName)
        assertTrue(fish.extra.contains("Token 是饭"))
    }

    @Test fun otherPersonasIgnoreTheSetting() {
        val natural = AiPersonaCatalog.resolve("natural")
        assertSame(natural, AiPersonaCatalog.bigfishVoice(natural, AiPersonaCatalog.VOICE_HUMAN))
    }
}
