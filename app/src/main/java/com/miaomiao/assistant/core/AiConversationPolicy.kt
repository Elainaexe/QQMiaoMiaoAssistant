package com.miaomiao.assistant.core

import kotlin.random.Random

/** 生成前整理上下文；只影响本次请求，不删除用户保存的记忆。 */
object AiConversationPolicy {
    const val SESSION_GAP_MS = 30 * 60_000L
    data class Context(val messages: List<ChatMemoryMessage>, val currentOnly: Boolean, val reason: String)

    internal fun currentReason(incoming: String, contact: String): String? {
        val text = AiChatStylePolicy.intentText(incoming)
        val correctingName = contact.isNotBlank() &&
            Regex("^我(?:就是|才是|是)\\s*${Regex.escape(contact)}[啊呀呢喵]*$").matches(text)
        return when {
            Regex("^(?:你)?(?:现在|这会儿|今天)?(?:在干[嘛吗啥]|在做什么|忙什么|干[嘛吗啥]|在忙(?:什么|啥|吗|嘛|么)?|忙[吗么嘛]|忙不忙|有空[吗么]|在不在|在吗)[呀啊呢吗嘛么喵哇啦哦着了\\s]{0,5}$").matches(text) -> "回应当前状态"
            Regex("^(?:你好|哈[喽啰]|嗨|早上好|早安|晚上好|晚安|中午好|下午好|好久不见)[呀啊呢喵~～]*$").matches(text) -> "新一轮招呼"
            Regex("^(?:换个话题|换一个话题|不聊这个|不说这个|先不聊|先不说|聊点别的|说点别的)").containsMatchIn(text) -> "对方明确换话题"
            correctingName || Regex("^(?:我(?:就是|才是|是)本人|你认错人|你搞错人)|^(?:不是他|不是她)[，,]?是我").containsMatchIn(text) -> "优先处理身份纠正"
            else -> null
        }
    }

    fun context(incoming: String, history: List<ChatMemoryMessage>, persistent: Boolean, now: Long, contact: String = ""): Context {
        currentReason(incoming, contact)?.let { return Context(emptyList(), true, it) }
        // 残缺角色对、系统回执和敏感旧轮次不参与生成，包括旧版本已经存下来的污染。
        val turns = mutableListOf<List<ChatMemoryMessage>>()
        var index = 0
        while (index < history.size - 1) {
            val user = history[index]
            val reply = history[index + 1]
            if (user.role == "user" && reply.role == "assistant") {
                if (ChatMemoryPolicy.safeText(user.text) && ChatMemoryPolicy.safeText(reply.text) &&
                    (persistent || (user.at > 0 && now - user.at in 0..SESSION_GAP_MS))) {
                    turns += listOf(user, reply)
                }
                index += 2
            } else index++
        }
        // 新话题必须在后续短回复中继续生效，不能本轮切走、下轮又把旧话题带回来。
        // 对方明确追忆以前的聊天时才跨越这个边界，档案本身不删除。
        val recalling = Regex("还记得|还记着|我(?:之前|上次|昨天).{0,20}(?:说|提)|(?:上次|之前|以前)(?:说|聊|提)").containsMatchIn(incoming)
        val boundary = if (recalling) -1 else turns.indexOfLast { currentReason(it.first().text, contact) != null }
        val selected = if (boundary >= 0) turns.drop(boundary) else turns
        val messages = selected.flatten()
        // 先从完整档案找边界再检索，防止边界恰好没被检索出来而带回更旧的污染话题。
        val relevant = if (persistent && contact.isNotBlank()) ChatMemoryPolicy.privateContext(messages, incoming)
            else if (persistent) ChatMemoryPolicy.relevantMessages(messages, incoming)
            else messages.takeLast(ChatMemoryPolicy.MAX_CONTEXT_MESSAGES)
        return Context(relevant, false,
            if (boundary >= 0) "从最近一次新话题承接" else "按需承接近期往来")
    }

    fun endsWithQuestion(text: String): Boolean {
        val tail = text.trim().trimEnd('”', '」', '』', '"', '~', '～')
        return tail.endsWith('?') || tail.endsWith('？') ||
            Regex("(?:你呢|你觉得呢|说说看|说来听听|告诉我呗|[吗么]呀?|还是.{0,20}呢)[。！!~～]*$").containsMatchIn(tail)
    }

    fun pauseQuestions(recent: List<String>): Boolean =
        recent.size >= 2 && recent.takeLast(2).all(::endsWithQuestion)

    fun askInstruction(askRate: Int, recent: List<String>): String = when {
        pauseQuestions(recent) -> "最近已经连续两次追问，这次把回应说完就停，不再追加反问、二选一或让对方继续交代。"
        askRate == 0 -> "以直接回应为主，不主动追加问题；只有缺少必要信息时才澄清。"
        askRate == 1 -> "偶尔确实需要了解时才问一句，大部分回复说完就停。"
        else -> "可以自然追问，但不必每轮提问，也不要反复让对方做二选一。"
    }

    data class LengthPlan(val instruction: String, val maxTokens: Int, val temperature: Double, val mode: String = "short")
    fun lengthPlan(raw: String, random: Random = Random.Default, persona: PersonaProvider.AiPersona? = null,
                   incoming: String = "", history: List<ChatMemoryMessage> = emptyList()): LengthPlan {
        if (incoming.isNotBlank() && AiChatStylePolicy.needsDetail(incoming, history)) {
            return LengthPlan("先完整交付当前要求的内容、数量或解释，按问题需要展开；不把短来信等同于短答案，不凑篇幅。保留所选人格，严重求助先认真帮助。", 320, 0.80, "content")
        }
        val playful = persona?.let { it.theatrical && !it.serious && !it.customized } == true
        if (playful) {
            val selected = if (raw == "random") when (random.nextInt(100)) {
                in 0..44 -> "short"
                in 45..89 -> "medium"
                else -> "long"
            } else raw
            return when (selected) {
                "tiny" -> LengthPlan("用一个紧凑角色梗回应，参考 12～24 字；短也要有角色反差，不退成普通回答加口头禅。", 96, 0.9)
                "short" -> LengthPlan("用一小段角色表达讲完包袱，参考 25～45 字；不为铺陈而拖长。", 160, 0.9)
                "long" -> LengthPlan("可以铺开一段角色戏，参考上限 80～150 字；铺垫后要有反差，再收在眼前这件事上。", 480, 0.85)
                else -> LengthPlan("把角色设定、反差和落点连起来，参考上限 40～80 字；简单承接仍可很短。", 256, 0.9)
            }.copy(mode = selected)
        }
        val selected = if (raw == "random") when (random.nextInt(100)) {
            in 0..57 -> "tiny"
            in 58..82 -> "short"
            in 83..94 -> "medium"
            else -> "long"
        } else raw
        return when (selected) {
            "tiny" -> LengthPlan("优先随手回几个字，一般不超过 8 字；信息不足以回答时可以稍长，不凑字数。", 64, 0.85)
            "medium" -> LengthPlan("普通闲聊参考 16～28 字，简单承接照样可以几个字；有实际内容再展开，不凑字数。", 160, 0.85)
            "long" -> LengthPlan("有内容时可以聊到 40～80 字；简单问题照样简短回答，不为了长度补剧情或追问。", 320, 0.80)
            else -> LengthPlan("像随手回一句，普通闲聊参考 9～15 字；可以更短，有必要信息再说全，不补总结凑字数。", 96, 0.85)
        }.copy(mode = selected)
    }

    /** 用户设置仍是下限；0 保留立即发送的含义，守护设置仍由发送层执行。 */
    fun replyDelayMs(text: String, minimumSeconds: Int, random: Random = Random.Default): Long {
        if (minimumSeconds <= 0) return 0L
        val extra = ((250L + 45L * text.codePointCount(0, text.length).coerceAtMost(120)) *
            (0.65 + random.nextDouble() * 0.7)).toLong().coerceAtMost(6000L)
        // 下限之后加增量，而不是取 max 抹平短消息的全部抖动；不压低用户已设置的下限。
        return minimumSeconds.toLong() * 1000L + extra
    }

    /** 只规范模型返回的布局，不机械删标点、截句或随机加表情。 */
    fun cleanReply(text: String): String = text.replace(Regex("\\s+"), " ").trim()
}
