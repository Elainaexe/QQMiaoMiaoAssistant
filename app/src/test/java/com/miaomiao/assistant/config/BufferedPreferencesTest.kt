package com.miaomiao.assistant.config

import android.content.SharedPreferences
import com.miaomiao.assistant.core.CustomPersonaCard
import com.miaomiao.assistant.core.CustomPersonaLibrary
import com.miaomiao.assistant.core.RewriteProfileLibrary
import org.junit.Assert.*
import org.junit.Test

class BufferedPreferencesTest {
    private class Store(private val backing: BufferedPreferences) : SharedPreferences by backing {
        constructor(initial: Map<String, *>) : this(BufferedPreferences(initial))
        var edits = 0
        override fun getAll(): Map<String, *> = backing.all
        override fun edit(): SharedPreferences.Editor { edits++; return backing.edit() }
    }

    @Test fun invalidLaterLibraryDoesNotOverwritePreviouslyParsedCardsOrSettings() {
        val original = mapOf("ai_custom_cards" to "[]", "master_enabled" to true, "ai_api_key" to "local-secret")
        val target = Store(original)
        val ok = BufferedPreferences.transaction(target) { staged ->
            val cards = CustomPersonaLibrary.encode(listOf(CustomPersonaCard(name = "新卡片")))
            CustomPersonaLibrary.decode(cards)
            staged.edit().putString("ai_custom_cards", cards).putBoolean("master_enabled", false).apply()
            RewriteProfileLibrary.decode("""[{"id":"broken","name":""}]""")
        }
        assertFalse(ok)
        assertEquals(original, target.all)
        assertEquals(0, target.edits)
    }

    @Test fun successPublishesAllChangesWithOneEditorAndKeepsLocalSecrets() {
        val target = Store(mapOf("ai_api_key" to "local-secret", "rewrite_active_profile" to "old"))
        assertTrue(BufferedPreferences.transaction(target) { staged ->
            staged.edit().putBoolean("ai_enabled", true).apply()
            staged.edit().putString("rewrite_active_profile", "").commit()
            staged.edit().putInt("reply_cooldown_sec", 20).apply()
            assertEquals(mapOf("ai_api_key" to "local-secret", "rewrite_active_profile" to "old"), target.all)
            assertTrue(staged.getBoolean("ai_enabled", false))
            assertEquals("", staged.getString("rewrite_active_profile", "old"))
        })
        assertEquals(1, target.edits)
        assertEquals(mapOf("ai_api_key" to "local-secret", "rewrite_active_profile" to "",
            "ai_enabled" to true, "reply_cooldown_sec" to 20), target.all)
    }

    @Test fun importDoesNotRevertUnrelatedUpdatesMadeWhileItWasBeingParsed() {
        val target = Store(mapOf("restore_at" to 1L, "mode" to "old"))
        assertTrue(BufferedPreferences.transaction(target) { staged ->
            target.edit().putLong("restore_at", 2L).putString("new_key", "new").apply()
            staged.edit().putString("mode", "imported").apply()
        })
        assertEquals(mapOf("restore_at" to 2L, "new_key" to "new", "mode" to "imported"), target.all)
    }

    @Test fun removalClearAndEverySupportedValueTypeReachTheTarget() {
        val target = Store(mapOf("removed" to "old", "cleared" to true))
        assertTrue(BufferedPreferences.transaction(target) { staged ->
            staged.edit().clear().putString("text", "hi").putInt("int", 1).putLong("long", 2L)
                .putFloat("float", 0.5f).putBoolean("bool", false)
                .putStringSet("set", mutableSetOf("a", "b")).apply()
            staged.edit().putString("temporary", "x").apply()
            staged.edit().remove("temporary").putString("removed", null).apply()
            assertEquals(1, staged.getInt("int", 0))
            assertEquals(2L, staged.getLong("long", 0L))
            assertEquals(0.5f, staged.getFloat("float", 0f))
            assertEquals(setOf("a", "b"), staged.getStringSet("set", null))
        })
        assertEquals(mapOf("text" to "hi", "int" to 1, "long" to 2L, "float" to 0.5f,
            "bool" to false, "set" to setOf("a", "b")), target.all)
    }

    @Test fun exceptionAfterBufferedCommitStillLeavesTheTargetUntouched() {
        val target = Store(mapOf("keep" to true))
        assertFalse(BufferedPreferences.transaction(target) { staged ->
            staged.edit().clear().putBoolean("keep", false).commit()
            error("Malformed reply rule")
        })
        assertEquals(mapOf("keep" to true), target.all)
        assertEquals(0, target.edits)
    }

    @Test fun missingValuesUseDefaultsAndStringSetsCannotBeMutatedThroughTheBuffer() {
        val staged = BufferedPreferences(mapOf("set" to setOf("a")))
        staged.getStringSet("set", null)!!.add("b")
        assertEquals(setOf("a"), staged.getStringSet("set", null))
        assertFalse(staged.contains("missing"))
        assertNull(staged.getString("missing", null))
        assertEquals(9, staged.getInt("missing", 9))
        assertTrue(staged.getBoolean("missing", true))
    }
}
