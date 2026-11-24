package com.miaomiao.assistant.core

/** One bounded, ordered utterance. Repeated text at different positions is deliberately preserved. */
data class IncomingBurst(val texts: List<String>, val occurrenceIds: List<String> = texts.map { "" },
                         val evidence: String, val complete: Boolean, val missing: Int?) {
    init {
        require(texts.isNotEmpty() && texts.size <= 5 && texts.all { it.isNotBlank() } && occurrenceIds.size == texts.size)
        require(if (complete) missing == 0 else missing == null || missing > 0)
    }
    val latest: String get() = texts.last()
    fun excluding(excluded: (String) -> Boolean): IncomingBurst? {
        val kept = texts.indices.filterNot { excluded(texts[it]) }
        if (kept.isEmpty()) return null
        if (kept.size == texts.size) return this
        return copy(texts = kept.map { texts[it] }, occurrenceIds = kept.map { occurrenceIds[it] },
            complete = false, missing = null)
    }
    fun identified(prefix: String) = copy(occurrenceIds = texts.indices.map { "$prefix:$it" })

    /** Keep the newest message and its ending, then spend the remaining budget on earlier messages. */
    fun promptTexts(): List<String> {
        fun compact(text: String, max: Int): String {
            if (text.length <= max) return text
            if (max < 10) return ""
            val head = (max - 1) / 2
            fun start(n: Int) = text.take(if (n > 0 && text[n - 1].isHighSurrogate()) n - 1 else n)
            val tail = max - head - 1
            val tailStart = text.length - tail
            return start(head) + "…" + text.substring(if (text[tailStart].isLowSurrogate()) tailStart + 1 else tailStart)
        }
        val latestText = compact(latest, if (texts.size > 1) 300 else 500)
        var budget = 500 - latestText.length
        val older = texts.dropLast(1).asReversed().mapNotNull { value ->
            val shortened = compact(value, minOf(120, budget))
            if (shortened.isBlank()) null else shortened.also { budget -= it.length }
        }.asReversed()
        return older + latestText
    }
    fun memoryText(): String {
        val joined = promptTexts().joinToString("\n")
        val start = (joined.length - 500).coerceAtLeast(0)
        return joined.substring(if (start < joined.length && joined[start].isLowSurrogate()) start + 1 else start)
    }
}
