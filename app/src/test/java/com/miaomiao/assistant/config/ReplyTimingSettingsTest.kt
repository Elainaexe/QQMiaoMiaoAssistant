package com.miaomiao.assistant.config

import org.junit.Assert.*
import org.junit.Test

class ReplyTimingSettingsTest {
    @Test fun savedOldDefaultsUpgradeTogetherForExistingInstallations() {
        val preferences = BufferedPreferences(mapOf<String, Any>(
            AppConfig.KEY_REPLY_COOLDOWN to 60,
            AppConfig.KEY_AI_GROUP_COOLDOWN_SEC to 3,
            AppConfig.KEY_AI_GROUP_FLOOD_GUARD_SEC to 180,
            AppConfig.KEY_AI_GROUP_MAX_PER_HOUR to 10,
            AppConfig.KEY_AI_MAX_PER_HOUR to 20,
            AppConfig.KEY_AI_REPLY_DELAY_SEC to 3,
            AppConfig.KEY_AI_COOLDOWN_MIN to 15,
            AppConfig.KEY_RATE_LIMIT to 15,
            AppConfig.KEY_MIN_DELAY to 800L,
            AppConfig.KEY_MAX_DELAY to 2500L
        ))
        ReplyTimingSettings.migrate(preferences)
        assertEquals(3, preferences.getInt(AppConfig.KEY_REPLY_COOLDOWN, -1))
        assertEquals(3, preferences.getInt(AppConfig.KEY_AI_GROUP_COOLDOWN_SEC, -1))
        assertEquals(3, preferences.getInt(AppConfig.KEY_AI_GROUP_FLOOD_GUARD_SEC, -1))
        assertEquals(1000, preferences.getInt(AppConfig.KEY_AI_GROUP_MAX_PER_HOUR, -1))
        assertEquals(2000, preferences.getInt(AppConfig.KEY_AI_MAX_PER_HOUR, -1))
        assertEquals(0, preferences.getInt(AppConfig.KEY_AI_REPLY_DELAY_SEC, -1))
        assertEquals(5, preferences.getInt(AppConfig.KEY_AI_COOLDOWN_SEC, -1))
        assertEquals(120, preferences.getInt(AppConfig.KEY_RATE_LIMIT, -1))
        assertEquals(100L, preferences.getLong(AppConfig.KEY_MIN_DELAY, -1))
        assertEquals(300L, preferences.getLong(AppConfig.KEY_MAX_DELAY, -1))
        assertFalse(preferences.contains(AppConfig.KEY_AI_COOLDOWN_MIN))
    }

    @Test fun differentSavedValuesAndUnrelatedSettingsArePreserved() {
        val preferences = BufferedPreferences(mapOf(AppConfig.KEY_REPLY_COOLDOWN to 9,
            AppConfig.KEY_AI_GROUP_MAX_PER_HOUR to 99, AppConfig.KEY_AI_MAX_PER_HOUR to 0,
            AppConfig.KEY_AI_GROUP_FLOOD_GUARD_SEC to 0, AppConfig.KEY_MIN_DELAY to 600L,
            AppConfig.KEY_AI_COOLDOWN_MIN to 2, AppConfig.KEY_AI_GROUP_WHITELIST_ONLY to true))
        ReplyTimingSettings.migrate(preferences)
        assertEquals(9, preferences.getInt(AppConfig.KEY_REPLY_COOLDOWN, -1))
        assertEquals(99, preferences.getInt(AppConfig.KEY_AI_GROUP_MAX_PER_HOUR, -1))
        assertEquals(0, preferences.getInt(AppConfig.KEY_AI_MAX_PER_HOUR, -1))
        assertEquals(0, preferences.getInt(AppConfig.KEY_AI_GROUP_FLOOD_GUARD_SEC, -1))
        assertEquals(600L, preferences.getLong(AppConfig.KEY_MIN_DELAY, -1))
        assertEquals(120, preferences.getInt(AppConfig.KEY_AI_COOLDOWN_SEC, -1))
        assertTrue(preferences.getBoolean(AppConfig.KEY_AI_GROUP_WHITELIST_ONLY, false))
    }

    @Test fun migrationRunsOnceSoLaterChoicesEqualToOldDefaultsStaySaved() {
        val preferences = BufferedPreferences(emptyMap<String, Any>())
        ReplyTimingSettings.migrate(preferences)
        preferences.edit().putInt(AppConfig.KEY_REPLY_COOLDOWN, 60).apply()
        ReplyTimingSettings.migrate(preferences)
        assertEquals(60, preferences.getInt(AppConfig.KEY_REPLY_COOLDOWN, -1))
    }

    @Test fun secondsSettingWinsOverLegacyMinutesAndConversionDoesNotOverflow() {
        val preferences = BufferedPreferences(mapOf(AppConfig.KEY_AI_COOLDOWN_SEC to 7,
            AppConfig.KEY_AI_COOLDOWN_MIN to 15))
        ReplyTimingSettings.migrate(preferences)
        assertEquals(7, preferences.getInt(AppConfig.KEY_AI_COOLDOWN_SEC, -1))
        assertEquals(120, ReplyTimingSettings.legacyMinutesToSeconds(2))
        assertEquals(60, ReplyTimingSettings.legacyMinutesToSeconds(0))
        assertEquals(Int.MAX_VALUE, ReplyTimingSettings.legacyMinutesToSeconds(Int.MAX_VALUE))
    }
}
