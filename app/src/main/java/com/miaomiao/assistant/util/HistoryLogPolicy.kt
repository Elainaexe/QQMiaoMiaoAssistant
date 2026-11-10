package com.miaomiao.assistant.util

/** 内存、导出和滚动清理共用的容量策略；按 UTF-8 字节计数，不能把中文字数当文件大小。 */
object HistoryLogPolicy {
    const val MEMORY_ENTRIES = 5000
    const val DISK_ENTRIES = 20000
    const val FILE_HIGH_BYTES = 8 * 1024 * 1024L
    const val FILE_KEEP_BYTES = 4 * 1024 * 1024L
    const val ENTRY_CHARACTERS = 4096
    const val PAGE_ENTRIES = 300

    fun line(text: String): String {
        val single = text.replace(Regex("[\\r\\n]+"), " ↵ ")
        if (single.length <= ENTRY_CHARACTERS) return single
        val end = if (single[ENTRY_CHARACTERS - 1].isHighSurrogate()) ENTRY_CHARACTERS - 1 else ENTRY_CHARACTERS
        return single.take(end) + "…（单条日志过长，已截短）"
    }

    /** 单次流式扫描，只在内存保留受限的尾部，异常长的一行也不会清空全部历史。 */
    fun tail(lines: Sequence<String>, maxEntries: Int = DISK_ENTRIES, maxBytes: Long = FILE_KEEP_BYTES): List<String> {
        if (maxEntries <= 0 || maxBytes <= 0) return emptyList()
        val kept = ArrayDeque<Pair<String, Int>>()
        var bytes = 0L
        for (raw in lines) {
            val text = line(raw)
            val size = text.toByteArray(Charsets.UTF_8).size + 1
            if (size > maxBytes) continue
            kept.addLast(text to size)
            bytes += size
            while (kept.size > maxEntries || bytes > maxBytes) bytes -= kept.removeFirst().second
        }
        return kept.map { it.first }
    }

    /** 页号 0 为最近一页；页内仍按时间先后排列。 */
    fun page(lines: List<String>, page: Int): List<String> {
        val lastPage = (lines.size - 1).coerceAtLeast(0) / PAGE_ENTRIES
        val end = (lines.size - page.coerceIn(0, lastPage) * PAGE_ENTRIES).coerceAtLeast(0)
        return lines.subList((end - PAGE_ENTRIES).coerceAtLeast(0), end)
    }
}
