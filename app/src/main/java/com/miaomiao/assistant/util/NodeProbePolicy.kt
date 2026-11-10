package com.miaomiao.assistant.util

/** Compact, parent-linked rows keep deep actionable nodes readable without
 * thousands of indentation spaces. Full reports are saved separately. */
object NodeProbePolicy {
    const val MAX_NODES = 1200
    const val PRIMARY_END = "\n=== 当前窗口结束；以下为补充窗口或后续采样，不合并节点树 ===\n"

    fun primary(report: String): String = report.substringBefore(PRIMARY_END)

    fun bundle(samples: List<String>): String {
        require(samples.isNotEmpty())
        return samples.first() + samples.drop(1).mapIndexed { index, sample ->
            "\n=== 后续采样 ${index + 2}/${samples.size} ===\n$sample"
        }.joinToString("")
    }

    fun captureAdvice(report: String): String {
        val primary = primary(report)
        val count = Regex("(?m)^#\\d+ p=").findAll(primary).count()
        return when {
            count == 0 -> "没有读到节点；保留诊断，请重采并配截图"
            primary.contains("达到上限=true") || primary.contains("采集异常=") || Regex("不可读子节点=[1-9]").containsMatchIn(primary) -> "部分节点受限或读取失败，不能当作完整页面"
            count <= 20 -> "当前窗口只有 $count 个节点，可能是独立菜单；已补采可见 QQ 窗口，文件大小不代表失败"
            else -> "当前窗口 $count 个节点；请对照截图确认目标控件是否出现"
        }
    }

    fun field(text: String, limit: Int = 180): String {
        val value = text.replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n")
            .replace("\t", "\\t").replace("\"", "\\\"")
        if (value.length <= limit) return value
        val end = if (value[limit - 1].isHighSurrogate()) limit - 1 else limit
        return value.take(end) + "…"
    }

    /** Every chunk, including its numbered heading, fits HistoryLog's limit.
     * Flatten first because HistoryLog expands newlines before truncating. */
    fun historyChunks(report: String): List<String> {
        val flat = report.replace(Regex("[\\r\\n]+"), " ↵ ")
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < flat.length) {
            var end = (start + 3000).coerceAtMost(flat.length)
            if (end < flat.length && flat[end - 1].isHighSurrogate()) end--
            chunks += flat.substring(start, end)
            start = end
        }
        return chunks
    }
}
