package com.miaomiao.assistant.core

/** No vision input is available: skip questions requiring media content before any reply path. */
object GroupMediaQuestionPolicy {
    fun isMetadata(text: String): Boolean = Regex("^(?:\\d+(?:\\.\\d+)?\\s*(?:[KMGT]i?B)|\\d{1,2}:\\d{2}(?::\\d{2})?)$", RegexOption.IGNORE_CASE).matches(text.trim())
    private val explicit = Regex("(?:图(?:片)?|照片|截图|视频|录像)(?:里(?:面)?|中|上(?:面)?|内容)|(?:这|那|上|下)(?:一)?(?:张图(?:片)?|张照片|张截图|段视频)|(?:这|那)(?:个)?(?:视频|图片|照片|截图)|(?:这图|那图)|(?:看看|看下|看一下|分析|识别|解读)(?:这|那)?(?:个)?(?:图片|照片|截图|视频)")
    private val question = Regex("什么|啥|谁|哪|几|多少|怎么|为啥|为什么|好看|好笑|看懂|看得懂|意思|内容|讲了|说了|评价|分析|识别|解读|描述|翻译|读一下|读出来|看看|看下|看一下|[?？]")
    private val deictic = Regex("^(?:你看|帮我看|看看|看下|看一下)?[，,：:\\s]*(?:这|那|这个|那个|这里|那里|里面|上面|下面|刚才那个).{0,24}(?:什么|啥|谁|怎么|意思|好看|好笑|[?？]).*$")
    private val mediaReaction = Regex("^(?:怎么样|好看吗|好笑吗|看懂了吗|有谁能告诉我)[。！!？?~～]*$")
    private val cancel = Regex("^(?:(?:[@＠][^\\s@＠]+)\\s+)*(?:先)?(?:别回(?:复)?(?:了)?|不用回(?:复)?(?:了)?|不要回(?:复)?(?:了)?|算了|取消|停一下|停止回复)[。！!，,\\s]*$")

    fun isCancellation(text: String): Boolean = cancel.matches(text.trim())

    fun reason(incoming: String, sender: String? = null,
               context: List<GroupConversationSamples.Message> = emptyList()): String? {
        val text = AiGroupParticipation.body(incoming).replace(Regex("\\s+"), " ")
        val caption = text.replace(Regex("\\[(?:图片|视频|照片|动画表情)(?:[:：][^\\]]*)?\\]"), "").trim()
        if (caption != text && (deictic.matches(caption) || mediaReaction.matches(caption)))
            return "媒体占位附带画面提问，当前没有视觉输入，整条静默跳过"
        if (explicit.containsMatchIn(text) && question.containsMatchIn(text))
            return "询问图片／视频画面内容，当前没有视觉输入，整条静默跳过"
        if (!deictic.matches(text)) return null
        val anchors = context.indices.filter { !context[it].outgoing &&
            GroupSpeakerPolicy.sameBody(context[it].text, incoming) &&
            (sender == null || context[it].sender == null || context[it].sender == sender) }
        val anchor = anchors.singleOrNull() ?: return null
        val adjacent = listOfNotNull(context.getOrNull(anchor - 1), context.getOrNull(anchor + 1))
        if (adjacent.any { !it.outgoing && MessageDescriptionParser.pureMediaPreview(it.text) != null &&
                (sender == null || it.sender == null || it.sender == sender) })
            return "紧邻同发言人的媒体占位，指代问题需要画面，整条静默跳过"
        return null
    }
}
