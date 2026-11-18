package com.miaomiao.assistant.config

import android.content.SharedPreferences

/** 默认值只用于尚未保存的选项；保留已有的人格卡和明确的继承选择。 */
internal object AiPersonaSettings {
    const val DEFAULT_PRESET = "bigfish"
    fun preset(preferences: SharedPreferences): String =
        preferences.getString(AppConfig.KEY_AI_PERSONA_PRESET, DEFAULT_PRESET).orEmpty()

    fun inheritMain(preferences: SharedPreferences): Boolean =
        preferences.getBoolean(AppConfig.KEY_AI_PERSONA_INHERIT_MAIN, false)

    fun selectIndependent(preferences: SharedPreferences, preset: String) {
        preferences.edit().putString(AppConfig.KEY_AI_PERSONA_PRESET, preset)
            .putBoolean(AppConfig.KEY_AI_PERSONA_INHERIT_MAIN, false).apply()
    }
}
