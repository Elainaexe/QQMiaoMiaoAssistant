package com.miaomiao.assistant.util

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** 成功发送后记录消息实例；没有实例证据时，按文本限时去重。 */
object ReplyWatermark {

    private const val PREFS = "miaomiao_watermark"
    private const val KEY = "replied"
    private const val MAX_ENTRIES = 300
    private var sp: SharedPreferences? = null
    private data class Entry(val key: String, val at: Long)

    fun init(context: Context) {
        if (sp == null) {
            sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    private fun prefs(): SharedPreferences = sp
        ?: throw IllegalStateException("ReplyWatermark 未初始化，请先调用 init(context)")

    /** 已确认未读时传入 occurrenceId，避免新到的同文消息被旧水位线拦住。 */
    @Synchronized
    fun hasReplied(chatKey: String, text: String, occurrenceId: String? = null): Boolean {
        if (text.isBlank()) return true
        if (sp == null) return false
        val now = System.currentTimeMillis()
        val key = ReplyIdentity.key(chatKey, text, occurrenceId)
        val entries = readEntries(now)
        if (entries.any { it.key == key }) return true
        // 没有稳定 occurrenceId 时，QQ 列表可能只给出被截断的前缀；允许它和
        // 已成功记录的完整文本互相匹配，避免同一条消息在两个读取路径间漏重。
        if (occurrenceId.isNullOrBlank()) {
            val prefix = ReplyIdentity.normalizeChat(chatKey) + "\u0001text\u0001"
            val candidate = compact(text)
            if (candidate.length >= 4) {
                return entries.any { entry ->
                    entry.key.startsWith(prefix) &&
                        prefixMatch(candidate, compact(entry.key.removePrefix(prefix)))
                }
            }
        }
        return false
    }

    /** 记录一次回复（线程安全、立即落盘） */
    @Synchronized
    fun markReplied(chatKey: String, text: String, occurrenceId: String? = null) {
        if (sp == null || text.isBlank()) return
        val now = System.currentTimeMillis()
        val entries = readEntries(now).toMutableList()
        val key = ReplyIdentity.key(chatKey, text, occurrenceId)
        entries.removeAll { it.key == key }
        entries.add(Entry(key, now))
        while (entries.size > MAX_ENTRIES) entries.removeAt(0)
        val arr = JSONArray()
        entries.forEach { arr.put(JSONObject().put("key", it.key).put("at", it.at)) }
        prefs().edit().putString(KEY, arr.toString()).apply()
    }

    private fun readEntries(now: Long): List<Entry> {
        val raw = prefs().getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { index ->
                // 旧版只有永久的「会话+文字」字符串，没有时间；不能继续用它拦新消息。
                val item = arr.optJSONObject(index) ?: return@mapNotNull null
                val key = item.optString("key")
                val at = item.optLong("at")
                if (key.isNotBlank() && ReplyIdentity.isFresh(at, now)) Entry(key, at) else null
            }
        }.getOrDefault(emptyList())
    }

    private fun compact(value: String): String =
        value.trim().replace(Regex("\\s+"), "").lowercase(java.util.Locale.ROOT)

    private fun prefixMatch(candidate: String, stored: String): Boolean =
        candidate == stored || (candidate.length >= 4 && stored.startsWith(candidate))
}
