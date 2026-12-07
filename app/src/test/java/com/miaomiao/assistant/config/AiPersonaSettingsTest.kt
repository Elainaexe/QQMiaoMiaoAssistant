package com.miaomiao.assistant.config

import android.content.SharedPreferences
import com.miaomiao.assistant.core.PersonaCatalog
import org.junit.Assert.*
import org.junit.Test

class AiPersonaSettingsTest {
    @Test fun missingAndInvalidVoiceKeepShippedDefaultAndExplicitHumanVoiceSurvives() {
        assertEquals("fish", AiPersonaSettings.bigfishVoice(BufferedPreferences(emptyMap<String, Any>())))
        for (voice in listOf("fish", "unknown", ""))
            assertEquals("fish", AiPersonaSettings.bigfishVoice(BufferedPreferences(mapOf(AppConfig.KEY_AI_BIGFISH_VOICE to voice))))
        assertEquals("human", AiPersonaSettings.bigfishVoice(BufferedPreferences(mapOf(AppConfig.KEY_AI_BIGFISH_VOICE to "human"))))
    }
    @Test fun newSettingsUseBigfishIndependentlyOfCatRewritePersona() {
        val preferences = BufferedPreferences(mapOf(AppConfig.KEY_PERSONA to "猫娘"))
        assertEquals("bigfish", AiPersonaSettings.preset(preferences))
        assertFalse(AiPersonaSettings.inheritMain(preferences))
        assertEquals("bigfish", PersonaCatalog.selectedAi("猫娘", AiPersonaSettings.preset(preferences),
            AiPersonaSettings.inheritMain(preferences)).id)
    }

    @Test fun previouslySelectedPersonaAndExplicitInheritanceArePreserved() {
        val preferences = BufferedPreferences(mapOf(AppConfig.KEY_AI_PERSONA_PRESET to "custom:mine",
            AppConfig.KEY_AI_PERSONA_INHERIT_MAIN to true))
        assertEquals("custom:mine", AiPersonaSettings.preset(preferences))
        assertTrue(AiPersonaSettings.inheritMain(preferences))
    }

    @Test fun selectingBigfishFromInheritedCatSavesBothFieldsInOneCommit() {
        val backing = BufferedPreferences(mapOf(AppConfig.KEY_AI_PERSONA_PRESET to "cat",
            AppConfig.KEY_AI_PERSONA_INHERIT_MAIN to true, AppConfig.KEY_PERSONA to "猫娘"))
        var edits = 0
        val preferences = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor { edits++; return backing.edit() }
        }
        AiPersonaSettings.selectIndependent(preferences, "bigfish")
        assertEquals(1, edits)
        assertEquals("bigfish", AiPersonaSettings.preset(preferences))
        assertFalse(AiPersonaSettings.inheritMain(preferences))
        assertEquals("猫娘", preferences.getString(AppConfig.KEY_PERSONA, ""))
    }

    @Test fun choosingACustomCardAlsoDisablesInheritanceImmediately() {
        val preferences = BufferedPreferences(emptyMap<String, Any>())
        AiPersonaSettings.selectIndependent(preferences, "custom:mine")
        assertEquals("custom:mine", AiPersonaSettings.preset(preferences))
        assertFalse(AiPersonaSettings.inheritMain(preferences))
    }
}
