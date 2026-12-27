package com.miaomiao.assistant.core

import com.miaomiao.assistant.BuildConfig
import com.miaomiao.assistant.config.AppConfig
import org.json.JSONObject

/**
 * 正式版 / 测试版之间对齐 AI 表达配置。
 *
 * 只搬运决定回复口吻、思考方式、模型和群聊表达的设置；不包含 API 密钥、聊天记忆、
 * 白黑名单、额度限制和其它运行状态。两版安装包签名不同、本地配置各自保存，所以用同一份
 * 文本在两边复制 / 粘贴即可得到一致的 AI 行为。
 */
object AiProfileAlignment {
    const val FORMAT = "miaomiao-ai-profile"
    const val VERSION = 1

    /** 明确白名单：新增导出项必须先加在这里，避免把密钥、名单或记忆意外带出去。 */
    val KEYS = listOf(
        "persona",
        "ai_base_url", "ai_model", "ai_thinking_mode", "ai_thinking_effort",
        "ai_reply_length", "ai_history_turns", "ai_multi_bubble", "ai_max_bubbles",
        "ai_persona_inherit_main", "ai_persona_preset", "ai_custom_cards", "ai_bigfish_voice",
        "ai_persona_name", "ai_persona_desc", "ai_persona_style", "ai_persona_tastes", "ai_persona_suffix",
        "ai_prompt_extra", "ai_identity_disclosure_enabled",
        "ai_banter_enabled", "ai_banter_level", "ai_tsundere",
        "ai_group_mode", "ai_group_participation", "ai_group_follow_enabled", "ai_group_interject_enabled",
        "ai_group_busy_speakers", "ai_group_busy_messages", "ai_group_busy_window_sec",
        "ai_meme_enabled", "ai_meme_max", "ai_meme_scope"
    )

    fun buildLabel(): String =
        "${if (BuildConfig.DEBUG) "test" else "release"} ${BuildConfig.VERSION_NAME}"

    /** currentFull 是 AppConfig.exportJson() 的结果；只抽取白名单里的键。 */
    fun export(currentFull: JSONObject): JSONObject {
        val settings = JSONObject()
        for (key in KEYS) if (currentFull.has(key)) settings.put(key, currentFull.get(key))
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("build", buildLabel())
            .put("settings", settings)
    }

    /**
     * 把 profile 里的白名单设置合并进 currentFull，返回一份完整配置，交给 AppConfig.importJson。
     * 配置格式或版本不符时不改动任何设置。
     */
    fun merge(currentFull: JSONObject, profile: JSONObject): JSONObject {
        val format = profile.optString("format", "")
        if (format != FORMAT) throw IllegalArgumentException("不是 AI 表达配置")
        val version = profile.optInt("version", 0)
        if (version != VERSION) throw IllegalArgumentException("AI 表达配置版本不支持")
        val settings = profile.optJSONObject("settings") ?: throw IllegalArgumentException("缺少 settings")
        val merged = JSONObject(currentFull.toString())
        for (key in KEYS) if (settings.has(key)) merged.put(key, settings.get(key))
        return merged
    }

    fun summary(profile: JSONObject): String {
        val settings = profile.optJSONObject("settings") ?: return "无设置"
        val persona = settings.optString("ai_persona_preset", "bigfish")
        val inherit = if (settings.optBoolean("ai_persona_inherit_main", false)) "跟随主回复人格" else persona
        val thinking = when (settings.optString("ai_thinking_mode", "follow")) {
            "always" -> "开启/${settings.optString("ai_thinking_effort", "low")}"
            "auto" -> "按需"
            "off" -> "关闭"
            else -> "跟随所选模型/服务"
        }
        return "人格=$inherit；思考=$thinking；模型=${settings.optString("ai_model", "未设置")}；来源=${profile.optString("build", "未知构建")}"
    }
}

/** 导出一份可粘贴到另一版本的 AI 表达配置。 */
fun AppConfig.exportAiProfileJson(): String = AiProfileAlignment.export(
    JSONObject(exportJson()).apply { put("ai_identity_disclosure_enabled", aiIdentityDisclosureEnabled) }
).toString(2)

/** 导入另一版本的 AI 表达配置；只覆盖白名单项，其余本机设置保持原样。 */
fun AppConfig.importAiProfileJson(text: String): Boolean = try {
    val profile = JSONObject(text)
    val merged = AiProfileAlignment.merge(JSONObject(exportJson()), profile)
    val ok = importJson(merged.toString())
    if (ok) profile.optJSONObject("settings")?.let { settings ->
        if (settings.has("ai_identity_disclosure_enabled")) {
            aiIdentityDisclosureEnabled = settings.optBoolean("ai_identity_disclosure_enabled", true)
        }
    }
    ok
} catch (_: Exception) {
    false
}
