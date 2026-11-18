package com.miaomiao.assistant.ui

/** Display-only filtering. Stored labels, radio values and editable/user text stay unchanged. */
object AnnotationText {
    fun withoutParentheticalNotes(text: String): String {
        val ranges = mutableListOf<IntRange>()
        val stack = mutableListOf<Char>()
        var start = -1
        text.forEachIndexed { index, char ->
            when (char) {
                '(', '（' -> {
                    if (stack.isEmpty()) start = index
                    stack += char
                }
                ')', '）' -> {
                    val expected = if (char == ')') '(' else '（'
                    if (stack.lastOrNull() == expected) {
                        stack.removeAt(stack.lastIndex)
                        if (stack.isEmpty()) ranges += start..index
                    } else {
                        stack.clear()
                        start = -1
                    }
                }
            }
        }
        if (ranges.isEmpty()) return text
        val result = buildString {
            var cursor = 0
            ranges.forEach { range ->
                append(text, cursor, range.first)
                cursor = range.last + 1
            }
            append(text, cursor, text.length)
        }.replace(Regex("[ \\t]{2,}"), " ").trim()
        return result.ifBlank { text }
    }
}
