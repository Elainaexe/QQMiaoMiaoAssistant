package com.miaomiao.assistant.config

import android.content.SharedPreferences

/** 两版共用的快速回复初始值；只迁移旧默认值，保留其它已保存设置。 */
internal object ReplyTimingSettings {
    const val REPLY_COOLDOWN_SEC = 3
    const val GROUP_COOLDOWN_SEC = 3
    const val GROUP_FLOOD_GUARD_SEC = 3
    const val GROUP_MAX_PER_HOUR = 1000
    const val MAX_PER_HOUR = 2000
    const val AI_REPLY_DELAY_SEC = 0
    const val AI_FAILURE_PAUSE_SEC = 5
    const val RATE_PER_MINUTE = 120
    const val MIN_DELAY_MS = 100L
    const val MAX_DELAY_MS = 300L
    private const val MIGRATED = "reply_timing_fast_defaults_v1"

    fun legacyMinutesToSeconds(minutes: Int): Int = (minutes.toLong().coerceAtLeast(1) * 60L)
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    @Synchronized fun migrate(preferences: SharedPreferences) {
        if (preferences.getBoolean(MIGRATED, false)) return
        val edit = preferences.edit()
        val oldInts = listOf(
            Triple(AppConfig.KEY_REPLY_COOLDOWN, 60, REPLY_COOLDOWN_SEC),
            Triple(AppConfig.KEY_AI_GROUP_FLOOD_GUARD_SEC, 180, GROUP_FLOOD_GUARD_SEC),
            Triple(AppConfig.KEY_AI_GROUP_MAX_PER_HOUR, 10, GROUP_MAX_PER_HOUR),
            Triple(AppConfig.KEY_AI_MAX_PER_HOUR, 20, MAX_PER_HOUR),
            Triple(AppConfig.KEY_AI_REPLY_DELAY_SEC, 3, AI_REPLY_DELAY_SEC),
            Triple(AppConfig.KEY_RATE_LIMIT, 15, RATE_PER_MINUTE)
        )
        oldInts.forEach { (key, old, value) ->
            if (preferences.contains(key) && preferences.getInt(key, old) == old) edit.putInt(key, value)
        }
        for ((key, old, value) in listOf(Triple(AppConfig.KEY_MIN_DELAY, 800L, MIN_DELAY_MS),
                Triple(AppConfig.KEY_MAX_DELAY, 2500L, MAX_DELAY_MS))) {
            if (preferences.contains(key) && preferences.getLong(key, old) == old) edit.putLong(key, value)
        }
        if (!preferences.contains(AppConfig.KEY_AI_COOLDOWN_SEC) && preferences.contains(AppConfig.KEY_AI_COOLDOWN_MIN)) {
            val old = preferences.getInt(AppConfig.KEY_AI_COOLDOWN_MIN, 15)
            edit.putInt(AppConfig.KEY_AI_COOLDOWN_SEC,
                if (old == 15) AI_FAILURE_PAUSE_SEC else legacyMinutesToSeconds(old))
        }
        edit.remove(AppConfig.KEY_AI_COOLDOWN_MIN).putBoolean(MIGRATED, true).apply()
    }
}
