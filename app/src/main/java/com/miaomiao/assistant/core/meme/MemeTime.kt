package com.miaomiao.assistant.core.meme

import java.util.Calendar
import java.util.Locale

/** 时间档判定：yyyy-MM 解析失败一律按最近处理，宁可少判过期。 */
object MemeTime {
    private val pattern = Regex("^([0-9]{4})-([0-9]{2})$")

    fun month(raw: String): Int? {
        val match = pattern.find(raw.trim()) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        if (year !in 1..9999 || month !in 1..12) return null
        return year * 12 + (month - 1)
    }

    fun nowMonth(nowMs: Long): Int = Calendar.getInstance().apply { timeInMillis = nowMs }.let {
        it.get(Calendar.YEAR) * 12 + it.get(Calendar.MONTH)
    }

    /** until 已过 → STALE；since 在 18 个月内 → RECENT；其余 AGING。 */
    fun freshness(entry: MemeEntry, nowMs: Long): MemeFreshness {
        val now = nowMonth(nowMs)
        val until = month(entry.until)
        if (until != null && until < now) return MemeFreshness.STALE
        val since = month(entry.since)
        if (since != null && now - since <= 18) return MemeFreshness.RECENT
        return MemeFreshness.AGING
    }

    /** 展示用：把 freshness 翻成中文，日志里用。 */
    fun label(freshness: MemeFreshness): String = when (freshness) {
        MemeFreshness.RECENT -> "近期"
        MemeFreshness.AGING -> "还在用"
        MemeFreshness.STALE -> "过期"
    }

    fun normalize(raw: String): String = raw.trim().lowercase(Locale.ROOT)
}
