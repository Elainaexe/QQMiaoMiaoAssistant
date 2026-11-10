package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig

/** Text generation has no tool execution receipt. Keep claims tied to the actual connected features. */
object AiCapabilityPolicy {
    const val instruction = "本版是 QQ喵喵助手（不含 AI 全自动接管），只提供文字改写、规则和 AI 文字自动回复、聊天记忆。没有 AI 全自动接管、主动提议或动作队列，不会发表说说、转发消息、发送图片／收藏表情／文件／语音，也没有本轮动作完成回执。对方提出这些操作时可帮写文案或说明限制，不要说已经执行、已经入队、稍后会发送，或让用户去开启接管开关。文本 emoji 不等于表情包。被问时简短如实回答，保留人格。"

    @Suppress("UNUSED_PARAMETER")
    fun instruction(cfg: AppConfig, favoriteAvailable: Boolean? = null): String = instruction

    @Suppress("UNUSED_PARAMETER")
    fun connectedFavoriteIssues(answer: String, incoming: String, available: Boolean): List<AiChatStylePolicy.Issue> = emptyList()

    fun issues(answer: String, incoming: String, history: List<ChatMemoryMessage>): List<AiChatStylePolicy.Issue> {
        val followup = Regex("能不能发|能发吗|能发啊|发了没|发出去|你发啊|能不能啊|能吗|刚那个|那你发|转好了没|排队|入队|队列|好了没|好了吗|怎么样了").containsMatchIn(incoming)
        val context = incoming + if (followup) history.takeLast(4).lastOrNull { it.role == "user" }?.text.orEmpty() else ""
        val action = Regex("说说|空间|转发|聊天记录|表情包|收藏表情|图片").containsMatchIn(context)
        val queueClaim = Regex("(?:已经?|刚刚?|帮你|给你|替你).{0,6}(?:排上队|入队|放[进入]队列|加入队列|排队了)|排上队了|已入队").findAll(answer).any { match ->
            val prefix = answer.substring(0, match.range.first).substringAfterLast('。').substringAfterLast('；')
                .substringAfterLast('，').takeLast(16)
            !Regex("不能说|不要说|别说|不知道|不确定|无法确认|不能确定|没有|尚未|还没|如果|假如|要是|是否|有没有").containsMatchIn(prefix)
        }
        if (action && queueClaim) return listOf(AiChatStylePolicy.Issue("queue_claim",
            "没有队列读取工具和本轮入队回执，不知道队列里是否有条目，不能声称已经排上队或入队。本版没有主动提议队列；可以帮写文案，不能承诺稍后会执行。", blocking = true, weight = 10))
        val claims = Regex("^(?:好[的啊]?|行|当然|可以|没问题|哼|本鱼)?[，, ：:]*能发|(?:已经|刚刚?|马上|这就|正在|帮你|给你)(?:发了|发好|发出|发表|发布|转发|发个|发一)|发出去了|转好了|已发表|已转发|已经发了").containsMatchIn(answer)
        val capabilityQuestion = Regex("能不能|可以|能否|能.*吗|会不会|会.*吗").containsMatchIn(incoming)
        val bareAffirmation = Regex("^(?:能|可以|当然|行|没问题)(?:啊|呀|的|呢|吧)?[！!。.,，~～\\s]*$").matches(answer.trim())
        val emojiAsSticker = Regex("刚(?:刚)?(?:那个|发的|的).{0,10}(?:就是|是)|这(?:个|就是).{0,8}表情包").containsMatchIn(answer) && context.contains("表情包")
        val denial = Regex("(?:不能|没法|无法|不支持|还没|没有).{0,8}(?:自动|发表|发布|转发|发图|发送|发出去)|还(?:要|得|需).{0,6}(?:手动|自己)").containsMatchIn(answer)
        return if (action && !denial && (claims || emojiAsSticker || capabilityQuestion && bareAffirmation)) listOf(AiChatStylePolicy.Issue(
            "capability_claim", "没有模型侧动作工具和完成回执：不能声称本轮已发表、转发或发送图片/表情包；本版不提供说说、转发或媒体发送；可以帮写文案，不能承诺动作完成。文本 emoji 不能冒充表情包。", blocking = true, weight = 10)) else emptyList()
    }

    @Suppress("UNUSED_PARAMETER")
    fun connectedActionIssues(answer: String, incoming: String, postEnabled: Boolean, forwardEnabled: Boolean, autoExecute: Boolean = false): List<AiChatStylePolicy.Issue> = emptyList()
}
