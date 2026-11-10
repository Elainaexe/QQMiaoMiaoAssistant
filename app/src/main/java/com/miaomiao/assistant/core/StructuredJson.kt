package com.miaomiao.assistant.core

/** 有边界的严格 JSON 读写器，供模型协议与本地卡片使用；不搜索正文中的伪字段。 */
object StructuredJson {
    fun parse(raw: String): Any? = Reader(raw).readDocument()
    fun obj(raw: String): Map<String, Any?> = parse(raw) as? Map<String, Any?> ?: error("需要 JSON 对象")
    fun encode(value: Any?): String = when (value) {
        null -> "null"
        is String -> buildString {
            append('"')
            value.forEach { c -> append(when (c) {
                '"' -> "\\\""; '\\' -> "\\\\"; '\n' -> "\\n"; '\r' -> "\\r"; '\t' -> "\\t"
                else -> if (c < ' ') "\\u%04x".format(c.code) else c.toString()
            }) }
            append('"')
        }
        is Boolean -> value.toString()
        is Number -> value.toString().also { require(it != "NaN" && !it.contains("Infinity")) }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) -> encode(k as String) + ":" + encode(v) }
        is Iterable<*> -> value.joinToString(",", "[", "]") { encode(it) }
        else -> error("不支持的 JSON 类型")
    }

    private class Reader(private val text: String) {
        private var i = 0
        init { require(text.length <= 262_144) }
        fun readDocument(): Any? { val value = value(0); space(); require(i == text.length); return value }
        private fun space() { while (i < text.length && text[i] in " \r\n\t") i++ }
        private fun take(c: Char): Boolean { space(); return if (i < text.length && text[i] == c) { i++; true } else false }
        private fun value(depth: Int): Any? {
            require(depth < 24); space(); require(i < text.length)
            return when (text[i]) {
                '"' -> string()
                '{' -> {
                    i++; val out = linkedMapOf<String, Any?>()
                    if (!take('}')) {
                        do {
                            space(); val key = string(); require(!out.containsKey(key)); require(take(':'))
                            out[key] = value(depth + 1)
                        } while (take(','))
                        require(take('}'))
                    }
                    out
                }
                '[' -> {
                    i++; val out = mutableListOf<Any?>()
                    if (!take(']')) {
                        do { out += value(depth + 1) } while (take(','))
                        require(take(']'))
                    }
                    out
                }
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> {
                    val match = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?").find(text, i)
                    require(match != null && match.range.first == i)
                    i = match.range.last + 1
                    match.value.toLongOrNull() ?: match.value.toDouble().also { require(it.isFinite()) }
                }
            }
        }
        private fun literal(expected: String, result: Any?): Any? {
            require(text.startsWith(expected, i)); i += expected.length; return result
        }
        private fun string(): String {
            require(i < text.length && text[i++] == '"')
            return buildString {
                while (true) {
                    require(i < text.length)
                    val c = text[i++]
                    if (c == '"') break
                    require(c >= ' ')
                    if (c != '\\') append(c) else {
                        require(i < text.length)
                        append(when (val escaped = text[i++]) {
                            '"', '\\', '/' -> escaped
                            'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; 'b' -> '\b'; 'f' -> '\u000C'
                            'u' -> { require(i + 4 <= text.length); text.substring(i, i + 4).toInt(16).toChar().also { i += 4 } }
                            else -> error("无效转义")
                        })
                    }
                }
            }
        }
    }
}

internal fun Map<String, Any?>.text(key: String, fallback: String = "") = this[key] as? String ?: fallback
internal fun Map<String, Any?>.flag(key: String, fallback: Boolean = false) = this[key] as? Boolean ?: fallback
internal fun Map<String, Any?>.number(key: String, fallback: Long = 0) = (this[key] as? Number)?.toLong() ?: fallback
