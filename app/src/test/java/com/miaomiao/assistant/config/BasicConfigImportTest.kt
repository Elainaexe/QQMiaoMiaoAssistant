package com.miaomiao.assistant.config

import com.miaomiao.assistant.core.BasicEditionPolicy
import org.junit.Assert.*
import org.junit.Test

class BasicConfigImportTest {
    @Test fun cleanupRemovesStoredAndImportedEditionKeysBeforePublishing() {
        val target = BufferedPreferences(mapOf("bridge_token" to "old", "ai_api_key" to "local-secret"))
        assertTrue(BufferedPreferences.transaction(target) { staged ->
            staged.edit().putBoolean("proactive_enabled", true).putString("astrbot_path", "old")
                .putBoolean("ai_enabled", true).putInt("reply_cooldown_sec", 20).apply()
            BasicEditionMigration.sanitize(staged)
            assertFalse(staged.all.keys.any(BasicEditionPolicy::forbiddenKey))
            assertTrue(target.contains("bridge_token"))
        })
        assertFalse(target.all.keys.any(BasicEditionPolicy::forbiddenKey))
        assertEquals("local-secret", target.getString("ai_api_key", null))
        assertTrue(target.getBoolean("ai_enabled", false))
        assertEquals(20, target.getInt("reply_cooldown_sec", 0))
    }

    @Test fun laterFailureDoesNotPublishCleanupOrPartialImportedSettings() {
        val initial = mapOf("bridge_token" to "old", "ai_enabled" to false)
        val target = BufferedPreferences(initial)
        assertFalse(BufferedPreferences.transaction(target) { staged ->
            BasicEditionMigration.sanitize(staged)
            staged.edit().putBoolean("ai_enabled", true).apply()
            error("invalid import")
        })
        assertEquals(initial, target.all)
    }
}
