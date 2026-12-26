package com.miaomiao.assistant.core.meme

import com.miaomiao.assistant.core.StructuredJson
import java.util.Locale

/** 梗的适用圈层；只用于筛选与统计，不影响注入格式。 */
enum class MemeScope { GENERAL, ACG, GAME, TECH, WORK, LOCAL }

/** 敏感度；SENSITIVE 默认不进提示词。 */
enum class MemeRisk { SAFE, EDGY, SENSITIVE }

/** 时效档：过期梗优先级最低（有人问才解释）。 */
enum class MemeFreshness(val rank: Int) { RECENT(0), AGING(1), STALE(2) }

/**
 * 一条梗词条。内容由 assets/meme/catalog.json 或用户导入提供，代码里不硬编码梗。
 * [id] 稳定，导入合并按它去重；[aliases] 为空时用 [title] 命中。
 */
data class MemeEntry(
    val id: String,
    val title: String,
    val aliases: List<String> = emptyList(),
    val meaning: String,
    val usage: String = "",
    val avoid: String = "",
    val example: String = "",
    val scope: MemeScope = MemeScope.GENERAL,
    val risk: MemeRisk = MemeRisk.SAFE,
    val since: String = "",
    val until: String = "",
    val source: String = "",
    val avoidWords: List<String> = emptyList()
) {
    /** 命中词：标题 + 别名，去空去重，统一小写。 */
    val keys: List<String>
        get() = (listOf(title) + aliases)
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
}

/** 目录解码：字段缺失或没有 id/title/meaning 的词条直接跳过，不抛异常。 */
object MemeCatalog {
    const val MAX_BYTES = 262_144
    const val MAX_ENTRIES = 500

    /** Import is all-or-nothing. Unknown risk/scope values must never silently become SAFE. */
    fun validate(raw: String): List<MemeEntry> {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "梗库不能超过 256 KiB" }
        val root = StructuredJson.parse(raw) as? Map<*, *> ?: error("需要 JSON 目录对象")
        require(text(root["version"]).matches(Regex("[A-Za-z0-9._-]{1,32}"))) { "缺少有效 version" }
        val rows = root["entries"] as? List<*> ?: error("缺少 entries 数组")
        require(rows.size <= MAX_ENTRIES) { "梗库最多 500 条" }
        val ids = HashSet<String>()
        for (item in rows) {
            val row = item as? Map<*, *> ?: error("词条需要是对象")
            val id = text(row["id"])
            require(id.matches(Regex("[A-Za-z0-9_-]{1,64}")) && ids.add(id)) { "id 无效或重复：${id.take(64)}" }
            for ((key, max) in mapOf("title" to 24, "meaning" to 60, "usage" to 80, "avoid" to 80, "example" to 60, "source" to 200)) {
                val value = row[key]
                require(value == null || value is String) { "$id 的 $key 必须是文字" }
                val content = text(value)
                require(content.length <= max && content.none { it.isISOControl() }) { "$id 的 $key 过长或包含控制字符" }
                if (key in setOf("title", "meaning", "usage")) require(content.isNotEmpty()) { "$id 缺少 $key" }
            }
            val aliases = row["aliases"] as? List<*> ?: error("$id 缺少 aliases")
            require(aliases.size in 1..12 && aliases.all { it is String && it.isNotBlank() && it.length <= 32 && it.none(Char::isISOControl) }) { "$id 别名无效" }
            val avoidWords = row["avoidWords"]
            require(avoidWords == null || avoidWords is List<*> && avoidWords.size <= 12 && avoidWords.all {
                it is String && it.trim().length in 2..24 && it.none(Char::isISOControl)
            }) { "$id 的 avoidWords 需为最多 12 个、每个 2–24 字的关键词" }
            require(text(row["scope"]) in MemeScope.values().map { it.name }) { "$id scope 无效" }
            require(text(row["risk"]) in MemeRisk.values().map { it.name }) { "$id risk 无效" }
            for (key in listOf("since", "until")) {
                require(row[key] == null || row[key] is String) { "$id 日期类型无效" }
                require(text(row[key]).isEmpty() || MemeTime.month(text(row[key])) != null) { "$id 日期需要 yyyy-MM" }
            }
            val since = MemeTime.month(text(row["since"]))
            val until = MemeTime.month(text(row["until"]))
            require(since == null || until == null || since <= until) { "$id 截止时间早于开始时间" }
        }
        return decode(raw)
    }

    fun encode(entries: List<MemeEntry>, version: String = "user-1"): String = StructuredJson.encode(mapOf(
        "version" to version, "entries" to entries.map { e -> mapOf(
            "id" to e.id, "title" to e.title, "aliases" to e.aliases.ifEmpty { listOf(e.title) }, "meaning" to e.meaning, "usage" to e.usage,
            "avoid" to e.avoid, "example" to e.example, "scope" to e.scope.name, "risk" to e.risk.name,
            "since" to e.since, "until" to e.until, "source" to e.source, "avoidWords" to e.avoidWords
        ) }
    ))
    fun decode(raw: String): List<MemeEntry> {
        val root = runCatching { StructuredJson.parse(raw) as? Map<*, *> }.getOrNull() ?: return emptyList()
        val list = root["entries"] as? List<*> ?: return emptyList()
        return list.mapNotNull { item ->
            val map = item as? Map<*, *> ?: return@mapNotNull null
            val id = text(map["id"])
            val title = text(map["title"])
            val meaning = text(map["meaning"])
            if (id.isEmpty() || title.isEmpty() || meaning.isEmpty()) return@mapNotNull null
            MemeEntry(
                id = id,
                title = title,
                aliases = strings(map["aliases"]),
                meaning = meaning,
                usage = text(map["usage"]),
                avoid = text(map["avoid"]),
                avoidWords = strings(map["avoidWords"]),
                example = text(map["example"]),
                scope = scope(map["scope"]),
                risk = risk(map["risk"]),
                since = text(map["since"]),
                until = text(map["until"]),
                source = text(map["source"])
            )
        }
    }

    private fun text(value: Any?): String = (value as? String)?.trim().orEmpty()

    private fun strings(value: Any?): List<String> =
        (value as? List<*>)?.mapNotNull { (it as? String)?.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    private fun scope(value: Any?): MemeScope =
        runCatching { MemeScope.valueOf(text(value).uppercase(Locale.ROOT)) }.getOrDefault(MemeScope.GENERAL)

    private fun risk(value: Any?): MemeRisk =
        runCatching { MemeRisk.valueOf(text(value).uppercase(Locale.ROOT)) }.getOrDefault(MemeRisk.SENSITIVE)
}
