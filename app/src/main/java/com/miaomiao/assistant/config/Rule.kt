package com.miaomiao.assistant.config

import org.json.JSONArray
import org.json.JSONObject

/**
 * 替换规则：把输入文本里的词（或正则）替换成另一个词。
 * 例：pattern="你" replacement="主人"；或 useRegex=true pattern="你{2,}" replacement="你你"
 */
data class ReplacementRule(
    val id: String,
    val pattern: String,
    val replacement: String,
    val useRegex: Boolean = false,
    val enabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("pattern", pattern)
        put("replacement", replacement)
        put("useRegex", useRegex)
        put("enabled", enabled)
    }

    companion object {
        fun fromJson(o: JSONObject): ReplacementRule = ReplacementRule(
            id = o.optString("id", System.nanoTime().toString()),
            pattern = o.optString("pattern", ""),
            replacement = o.optString("replacement", ""),
            useRegex = o.optBoolean("useRegex", false),
            enabled = o.optBoolean("enabled", true)
        )
    }
}

/** 自动回复的匹配方式 */
enum class MatchMode { CONTAINS, EQUALS, STARTS_WITH }

/**
 * 自动回复规则：命中任一关键词 → 从 replies 里随机挑一条回复。
 * 例：keywords=["晚安","睡觉了"] replies=["晚安喵~", "好梦喵~"]
 */
data class ReplyRule(
    val id: String,
    val keywords: List<String>,
    val replies: List<String>,
    val enabled: Boolean = true,
    val mode: MatchMode = MatchMode.CONTAINS,
    /** Null means this rule is shared by every persona. */
    val personaTag: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("keywords", JSONArray(keywords))
        put("replies", JSONArray(replies))
        put("enabled", enabled)
        put("mode", mode.name)
        if (!personaTag.isNullOrBlank()) put("personaTag", personaTag)
    }

    companion object {
        fun fromJson(o: JSONObject): ReplyRule = ReplyRule(
            id = o.optString("id", System.nanoTime().toString()),
            keywords = jsonArrayToStringList(o.optJSONArray("keywords")),
            replies = jsonArrayToStringList(o.optJSONArray("replies")),
            enabled = o.optBoolean("enabled", true),
            mode = runCatching { MatchMode.valueOf(o.optString("mode", "CONTAINS")) }
                .getOrDefault(MatchMode.CONTAINS),
            personaTag = o.optString("personaTag", "").trim().ifBlank { null }
        )

        private fun jsonArrayToStringList(a: JSONArray?): List<String> {
            val out = mutableListOf<String>()
            if (a != null) {
                for (i in 0 until a.length()) out.add(a.optString(i))
            }
            return out
        }
    }
}

/**
 * 人设：一组默认的替换规则 + 句末语气词池 + 颜文字池 + 随机小剧场文案池。
 * 内置多套（当前包含 20 套风格），用户可在设置里叠加自定义规则。
 */
data class Persona(
    val name: String,
    val short: String,          // 悬浮球上显示的简称（1 个字）
    val desc: String,           // 一句话风格描述（人设详情弹窗用）
    val suffixPool: List<String>,
    val emojiPool: List<String>,
    val phrasePool: List<String>, // 句末随机追加的小剧场文案
    val defaultRules: List<ReplacementRule>
)
