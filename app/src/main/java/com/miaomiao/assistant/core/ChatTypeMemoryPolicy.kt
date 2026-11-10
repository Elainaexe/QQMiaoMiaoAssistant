package com.miaomiao.assistant.core

/** Evidence rules for persisted chat-type classifications. */
object ChatTypeMemoryPolicy {
    const val CLASSIFIER_VERSION = 7
    const val MAX_AGE_MS = 14 * 24 * 60 * 60_000L
    /**
     * A persisted type may be used before opening a chat only when the page that
     * produced it supplied a concrete signal. Legacy boolean-only entries are
     * deliberately weak so a past misclassification cannot permanently suppress
     * a private chat in private-only mode.
     */
    fun isStrongEvidence(evidence: String?): Boolean {
        val value = evidence?.trim().orEmpty()
        return value == "user" || value == "page:group:header:v3" ||
            value == "page:private:status:v3" ||
            value == "page:private:settings:v2" || value == "page:group:settings:v1" ||
            Regex("^members:(\\d{1,5}):v3$").matchEntire(value)?.groupValues?.get(1)
                ?.toIntOrNull()?.let { it in 3..10_000 } == true
    }

    fun verdict(isGroup: Boolean, evidence: String?, at: Long?, now: Long): Boolean? {
        if (!isStrongEvidence(evidence)) return null
        val source = evidence?.trim().orEmpty()
        if (source != "user" && isGroup != !source.startsWith("page:private:")) return null
        if (evidence?.trim() != "user" &&
            (at == null || at <= 0L || at > now || now - at > MAX_AGE_MS)) return null
        return isGroup
    }

    /** Long truncated names may match only when there is a single possible chat. */
    fun lookupKey(name: String, names: Set<String>): String? {
        val key = name.trim()
        if (key.isBlank()) return null
        if (key in names) return key
        return names.filter {
            minOf(it.length, key.length) >= 16 && (key.startsWith(it) || it.startsWith(key))
        }.singleOrNull()
    }
}
