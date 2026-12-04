package com.miaomiao.assistant.util

/** Redact exported copies only. The original local diagnostic log is never rewritten. */
object HistoryExportPolicy {
    fun redact(text: String): String {
        val names = Regex("(?:收到|发出|准备发送|已点击发送)\\[([^]\\r\\n]+)]")
            .findAll(text).map { it.groupValues[1] }.filter { it.isNotBlank() }.toSet()
        return names.fold(mask(text)) { safe, name ->
            // Match legacy title fields, without replacing a short nickname inside token counts or HTTP labels.
            safe.replace(Regex("([：:（(，,])" + Regex.escape(name) + "(?=[(（,，;；)）\\s]|$)"), "$1[昵称已隐藏]")
        }
    }

    private fun mask(text: String): String = text
        .replace(Regex("https?://[^\\s<>\"']+|www\\.[^\\s<>\"']+", RegexOption.IGNORE_CASE), "[链接已隐藏]")
        .replace(Regex("(?<!\\d)(?:\\+?86[- ]?)?1[3-9]\\d{9}(?!\\d)"), "[手机号已隐藏]")
        .replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[邮箱已隐藏]")
        .replace(Regex("((?:会话|昵称|聊天对象)=)[^；;，,）)\\s]+"), "$1[昵称已隐藏]")
        .replace(Regex("[「『][^」』\\n]*[」』]"), "「内容已隐藏」")
        .replace(Regex("\\[(?!\\d{2}:\\d{2}:\\d{2}\\])[^]\\n]+]"), "[内容已隐藏]")
        .lineSequence().joinToString("\n") { line ->
            val prefix = Regex("^\\[\\d{2}:\\d{2}:\\d{2}]\\s*").find(line)?.value.orEmpty()
            val body = line.removePrefix(prefix)
            prefix + when {
                Regex("收到\\[|发出\\[|准备发送\\[|已点击发送\\[|AI试聊预览|新消息:|最新一条是|新来信已暂存|点进去回复[：:]|列表的样子|免打扰识别|第 ?\\d+ 行|多条未读的位置")
                    .containsMatchIn(body) -> body.substringBefore("：").substringBefore(": ") + "：[聊天内容已隐藏]"
                body.length > 240 && !body.startsWith("AI请求") -> "[长内容已隐藏]"
                else -> body
            }
        }
}
