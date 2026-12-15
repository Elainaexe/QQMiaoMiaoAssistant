package com.miaomiao.assistant.core

/** One bounded, ordered utterance. Repeated text at different positions is deliberately preserved. */
data class IncomingBurst(val texts: List<String>, val occurrenceIds: List<String> = texts.map { "" },
                         val evidence: String, val complete: Boolean, val missing: Int?,
                         val senders: List<String?> = emptyList(), val verifiedMentionAt: Long? = null,
                         val selectedAt: Long? = null) {
    init {
        require(texts.isNotEmpty() && texts.size <= 5 && texts.all { it.isNotBlank() } && occurrenceIds.size == texts.size)
        require(if (complete) missing == 0 else missing == null || missing > 0)
        require(senders.isEmpty() || senders.size == texts.size)
    }
    val latest: String get() = texts.last()
    /** Media appended to an observed text batch must not swallow its last text. */
    fun textTurn(): IncomingBurst {
        val end = texts.indexOfLast { !UnreadMessageSelector.trailingMedia(it) }
        if (end < 0 || end == texts.lastIndex) return this
        return copy(texts = texts.take(end + 1), occurrenceIds = occurrenceIds.take(end + 1),
            senders = if (senders.isEmpty()) emptyList() else senders.take(end + 1), complete = false, missing = null)
    }
    fun excluding(excluded: (String) -> Boolean): IncomingBurst? {
        val kept = texts.indices.filterNot { excluded(texts[it]) }
        if (kept.isEmpty()) return null
        if (kept.size == texts.size) return this
        return copy(texts = kept.map { texts[it] }, occurrenceIds = kept.map { occurrenceIds[it] },
            senders = if (senders.isEmpty()) emptyList() else kept.map { senders[it] },
            complete = false, missing = null)
    }
    fun identified(prefix: String) = copy(occurrenceIds = texts.indices.map { "$prefix:$it" })

    companion object {
        fun compact(text: String, max: Int = 500): String {
            if (text.length <= max) return text
            if (max < 10) return ""
            val head = (max - 1) / 2
            fun start(n: Int) = text.take(if (n > 0 && text[n - 1].isHighSurrogate()) n - 1 else n)
            val tail = max - head - 1
            val tailStart = text.length - tail
            return start(head) + "…" + text.substring(if (text[tailStart].isLowSurrogate()) tailStart + 1 else tailStart)
        }
    }

    /** Keep the newest message and its ending, then spend the remaining budget on earlier messages. */
    fun promptTexts(maxChars: Int = 500): List<String> {
        val latestText = compact(latest, minOf(maxChars, if (texts.size > 1) 300 else 500))
        var budget = maxChars - latestText.length
        val older = texts.dropLast(1).asReversed().mapNotNull { value ->
            val shortened = compact(value, minOf(120, budget))
            if (shortened.isBlank()) null else shortened.also { budget -= it.length }
        }.asReversed()
        return older + latestText
    }
    fun memoryText(maxChars: Int = 500): String {
        require(maxChars >= 100)
        val reserved = senders.sumOf { GroupSpeakerPolicy.memoryText("", it).length } + texts.size - 1
        val parts = promptTexts((maxChars - reserved).coerceAtLeast(100))
        val joined = parts.mapIndexed { index, text ->
            GroupSpeakerPolicy.memoryText(text, senders.getOrNull(texts.size - parts.size + index))
        }.joinToString("\n")
        val start = (joined.length - maxChars).coerceAtLeast(0)
        return joined.substring(if (start < joined.length && joined[start].isLowSurrogate()) start + 1 else start)
    }
}
