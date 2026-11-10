package com.miaomiao.assistant.core

/** Local intent hints never choose a recipient, identify an image, or count as a dispatch receipt. */
object QqActionIntentPolicy {
    private fun compact(text: String) = text.replace(Regex("[\\s，,。.!！?？~～]"), "")
    private val negative = Regex("不要|别|不许|不用|不能|不想|取消|停止|别再|不是让|如果|假如|要是|假设|比如|例如|他说|她说|引用|能不能|可以.*吗|能.*吗|[“”\"「」『』]")
    private const val prefix = "(?:你倒是发啊)?(?:那|现在)?(?:你)?(?:给我|帮我|请)?(?:随便|随机)?"
    private val favorite = Regex("^${prefix}(?:发|来|整)(?:一张|一个|个|张)?(?:随机|随便)?(?:收藏)?表情(?:包)?(?:来|给我)?(?:看看|看一下|试试|试一下)?(?:吧|呗|啊|呀|喵|呢)*$")
    private val moment = Regex("^${prefix}(?:发|发布|发表|整)(?:一条|一个|条|个)?(?:空间)?说说(?:来|给我)?(?:看看|看一下|试试|试一下)?(?:吧|呗|啊|呀|呢)*$")
    private val followup = Regex("^(?:那)?(?:你)?(?:就)?发(?:一下|一条|个|吧)(?:我|给我)?(?:看一下|看看)?(?:呢|吧|呗|啊)*$")

    fun anyFavoriteRequested(incoming: String): Boolean = !negative.containsMatchIn(incoming) && favorite.matches(compact(incoming))

    fun momentRequested(incoming: String, recentIncoming: List<String> = emptyList()): Boolean {
        if (negative.containsMatchIn(incoming)) return false
        val value = compact(incoming)
        if (moment.matches(value)) return true
        if (!followup.matches(value)) return false
        // Resolve only the immediately preceding user turn. A sticker topic cancels the earlier moment topic.
        val previous = recentIncoming.lastOrNull().orEmpty()
        return previous.contains("说说") && !Regex("表情|图片|转发|聊天记录|不要|别发|取消").containsMatchIn(previous)
    }
}
