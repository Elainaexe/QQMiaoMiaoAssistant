package com.miaomiao.assistant.core

/** Filters QQ group level/rank badges (e.g. "LV10 聚变质子") from incoming message text. */
object GroupBadgePolicy {
    private val prefixPattern = Regex("^\\s*(?:[LlＬ][VvＶ]\\.?\\s*\\d{1,3}|\\d{1,3}\\s*级)")
    private val fullPattern = Regex(
        "^\\s*(?:[LlＬ][VvＶ]\\.?\\s*\\d{1,3}|\\d{1,3}\\s*级)[\\s\\u2005\\u00a0]*[^\\s\\u2005\\u00a0]{0,16}\\s*$"
    )
    private val clauseWords = Regex("怎么|如何|多少|几级|什么|为啥|为什么|吗|呢|呀|吧|嘛|可以|能不能|是不是|要不要|了$")

    fun isBadge(text: String): Boolean {
        val body = text.trim()
        if (body.length > 24 || !fullPattern.matches(body)) return false
        val rest = prefixPattern.replaceFirst(body, "").trim()
        if (rest.any { it in "，。！？、,.!?~～：:;；" }) return false
        return !clauseWords.containsMatchIn(rest) && !Regex("^\\d{1,3}\\s*级\\s*了$").matches(body)
    }
}
