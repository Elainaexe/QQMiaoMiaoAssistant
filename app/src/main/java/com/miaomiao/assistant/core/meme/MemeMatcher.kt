package com.miaomiao.assistant.core.meme

/** 一次命中：命中词、位置与长度，供日志与排序使用。 */
data class MemeHit(val entry: MemeEntry, val alias: String, val at: Int, val length: Int)

/**
 * 最长别名优先匹配：同一位置只取最长，已覆盖区间不再重复命中，同一条梗只出一次。
 * 实现是朴素扫描（别名几百条时每轮一万次比较、微秒级）；以后过千再换 Aho–Corasick，接口不变。
 */
class MemeMatcher(entries: List<MemeEntry>) {
    private val keys: List<Pair<String, MemeEntry>> = entries
        .flatMap { entry -> entry.keys.map { key -> key to entry } }
        .sortedByDescending { (key, _) -> key.length }

    fun match(text: String, limit: Int = 2): List<MemeHit> {
        if (text.isBlank() || limit <= 0) return emptyList()
        val source = text.lowercase(java.util.Locale.ROOT)
        val hits = ArrayList<MemeHit>()
        val covered = ArrayList<IntRange>()
        val candidates = ArrayList<MemeHit>()
        for ((key, entry) in keys) {
            var from = 0
            while (from <= source.length - key.length) {
                val at = source.indexOf(key, from)
                if (at < 0) break
                if (singleCharBoundary(source, at, key.length)) candidates += MemeHit(entry, key, at, key.length)
                from = at + 1
            }
        }
        for (candidate in candidates.sortedWith(compareBy({ it.at }, { -it.length }))) {
            if (hits.size >= limit) break
            if (hits.any { it.entry.id == candidate.entry.id }) continue
            val range = candidate.at until candidate.at + candidate.length
            if (covered.none { it.first <= range.last && range.first <= it.last }) {
                hits += candidate
                covered += range
            }
        }
        return hits
    }

    /** 单字梗必须前后都不是字母数字，避免「字典」命中「典」、「孝敬」命中「孝」。 */
    private fun singleCharBoundary(text: String, at: Int, length: Int): Boolean {
        if (length > 1) return true
        val before = text.getOrNull(at - 1)?.isLetterOrDigit() ?: false
        val after = text.getOrNull(at + length)?.isLetterOrDigit() ?: false
        return !before && !after
    }
}
