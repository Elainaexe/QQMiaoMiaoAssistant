package com.miaomiao.assistant.core

import java.util.UUID

/**
 * 一套可保存多个的「自定义改写」方案。
 *
 * 这里只保存用户填写的原文，不保存解析后的 [com.miaomiao.assistant.config.ReplacementRule]：
 * 编辑页需要原样显示注释、空行和 regex: 前缀，解析放在应用方案时做。
 */
data class RewriteProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val rulesText: String = "",
    val suffixesText: String = "",
    val emojisText: String = "",
    val phrasesText: String = "",
    val updatedAt: Long = System.currentTimeMillis()
) {
    val key get() = id

    fun problem(): String? = when {
        name.length !in 1..12 || name.none { it.isLetterOrDigit() } -> "方案名需为 1～12 字，不能只有标点"
        rulesText.length > 8_000 -> "替换规则最多 8000 字"
        suffixesText.length > 2_000 -> "语气词最多 2000 字"
        emojisText.length > 4_000 -> "颜文字最多 4000 字"
        phrasesText.length > 4_000 -> "小剧场最多 4000 字"
        rulesText.length + suffixesText.length + emojisText.length + phrasesText.length > 12_000 ->
            "整套方案最多 12000 字，请拆成多套"
        else -> null
    }

    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id, "name" to name, "rulesText" to rulesText,
        "suffixesText" to suffixesText, "emojisText" to emojisText,
        "phrasesText" to phrasesText, "updatedAt" to updatedAt
    )

    companion object {
        fun from(o: Map<String, Any?>) = RewriteProfile(
            id = o.text("id").ifBlank { UUID.randomUUID().toString() },
            name = o.text("name"),
            rulesText = o.text("rulesText"),
            suffixesText = o.text("suffixesText"),
            emojisText = o.text("emojisText"),
            phrasesText = o.text("phrasesText"),
            updatedAt = o.number("updatedAt", System.currentTimeMillis())
        )
    }
}

object RewriteProfileLibrary {
    const val MAX_PROFILES = 30

    fun decode(raw: String): List<RewriteProfile> {
        if (raw.isBlank()) return emptyList()
        val values = StructuredJson.parse(raw) as? List<*> ?: error("改写方案需要数组")
        val profiles = values.map {
            RewriteProfile.from(it as? Map<String, Any?> ?: error("无效改写方案"))
                .also { profile -> require(profile.problem() == null) { profile.problem().orEmpty() } }
        }
        require(profiles.size <= MAX_PROFILES) { "最多保存 $MAX_PROFILES 套改写方案" }
        require(profiles.map { it.id }.distinct().size == profiles.size) { "改写方案 ID 重复" }
        require(profiles.map { it.name }.distinct().size == profiles.size) { "改写方案名称重复" }
        return profiles
    }

    fun encode(profiles: List<RewriteProfile>): String =
        StructuredJson.encode(profiles.map { it.toMap() })

    fun save(profiles: List<RewriteProfile>, profile: RewriteProfile): List<RewriteProfile> {
        require(profile.problem() == null) { profile.problem().orEmpty() }
        require(profiles.none { it.id != profile.id && it.name == profile.name }) { "方案名已存在" }
        val result = profiles.filterNot { it.id == profile.id } + profile.copy(updatedAt = System.currentTimeMillis())
        require(result.size <= MAX_PROFILES) { "最多保存 $MAX_PROFILES 套改写方案" }
        return result.sortedByDescending { it.updatedAt }
    }

    fun uniqueName(base: String, profiles: List<RewriteProfile>): String {
        val clean = base.ifBlank { "自定义方案" }.take(12)
        if (profiles.none { it.name == clean }) return clean
        for (n in 2..99) {
            val suffix = " $n"
            val candidate = clean.take((12 - suffix.length).coerceAtLeast(1)) + suffix
            if (profiles.none { it.name == candidate }) return candidate
        }
        error("方案名已满")
    }
}