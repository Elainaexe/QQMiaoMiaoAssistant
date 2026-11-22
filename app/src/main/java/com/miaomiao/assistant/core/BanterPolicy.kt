package com.miaomiao.assistant.core

/**
 * 吐槽动作的识别与计数：只判断“有没有反击动作、够不够档位”，不评价好不好笑。
 * 提示词、复核与兜底共用这一份动作表，避免三处口径不一。
 */
object BanterPolicy {
    const val OFF = -1
    const val LIGHT = 0
    const val NORMAL = 1
    const val HEAVY = 2

    fun label(level: Int): String = when (level.coerceIn(OFF, HEAVY)) {
        OFF -> "关闭"
        LIGHT -> "轻微"
        NORMAL -> "中等"
        else -> "大量"
    }

    /** 该档位至少要做几个动作。 */
    fun minActs(level: Int): Int = when (level.coerceIn(LIGHT, HEAVY)) {
        LIGHT -> 1
        NORMAL -> 3
        else -> 4
    }

    private val insultWords = listOf("废物", "废材", "废鱼", "杂鱼", "臭鱼", "臭肥鱼", "垃圾",
        "蠢货", "蠢鱼", "傻子", "笨蛋", "窝囊", "怂鱼", "没骨气", "没出息")
    /** 脏话只作语气和火力，不指向家人、外貌、身份、疾病或现实处境。 */
    private val profanityWords = listOf("卧槽泥马", "草泥马", "泥马", "我草", "草你", "操你", "操烂", "干你", "日你", "草你妈", "你妈的", "去你妈的",
        "他妈", "他妈的", "你妈", "妈的", "傻逼", "煞笔", "狗东西", "放屁", "扯淡", "脑子进水", "嘴臭", "欠骂", "找骂", "滚",
        "你爹", "老子", "贱", "欠操", "欠c", "狗日的", "杂种", "傻屌", "装逼", "逼样")
    private val answerProfanity = Regex("卧槽|我草|草泥马|妈的|他妈|傻逼|煞笔|狗东西|滚|放屁|扯淡|脑子进水|嘴(?:这么|那么|真|挺)?臭|欠骂|找骂|去你的|屁话|你爹|老子|草你妈|你妈的|去你妈的|贱|欠操|欠c|狗日的|杂种|傻屌")
    private val leadTokens = Regex("^(?:你|您|这只|一条|一只|就是个|就是|真是|真|好|个)+")
    private val tailTokens = Regex("(?:大肥鱼|肥鱼|鱼|喵|啊|呀|吧|呢|了|的)+$")
    private val directedInsult = Regex("(?:你|您).{0,8}(?:废物|废材|废鱼|杂鱼|臭鱼|臭肥鱼|垃圾|蠢货|蠢鱼|傻子|笨蛋|窝囊|怂鱼|没骨气|没出息)")
    private val taunt = Regex("怼我|开怼|怼天怼地|来怼|来骂|骂我|求骂|来喷|喷我|服不服|认怂|好欺负|就这|退群吧|说什么就认|说什么都认|没脾气|没立场|软骨头|就知道|叫(?:声)?(?:爸爸|爹)|儿子|乖|摸摸头|不哭|宝宝|傲娇|嘴硬")
    private val quoted = Regex("他说|她说|有人说|引用|翻译|这句话|台词|[“\"「『]")

    /** 这轮是不是在贴标签或挑衅。认真求助、叫停、引用与台词不算。 */
    fun provoked(incoming: String): Boolean {
        val text = AiChatStylePolicy.intentText(incoming)
        if (text.isEmpty() || text.length > 80) return false
        if (AiChatStylePolicy.seriousRequest(incoming)) return false
        if (AiChatStylePolicy.urgentHelp(incoming)) return false
        if (quoted.containsMatchIn(text)) return false
        if (taunt.containsMatchIn(text)) return true
        if (onlyProfanity(text) || directedProfanity(text)) return true
        return onlyInsults(text) || directedInsult.containsMatchIn(text)
    }

    /** “滚吧”“卧槽泥马”这种整句只剩脏话的消息。 */
    private fun onlyProfanity(text: String): Boolean {
        if (profanityWords.none { it in text }) return false
        var rest = text.replace(Regex("[\\s，,。！!？?~～、]"), "")
        profanityWords.forEach { rest = rest.replace(it, "") }
        rest = leadTokens.replace(rest, "")
        rest = tailTokens.replace(rest, "")
        rest = rest.replace(Regex("[吧开蛋啊呀嘛]"), "")
        return rest.isEmpty()
    }

    private fun directedProfanity(text: String): Boolean =
        Regex("(?:你|您)").containsMatchIn(text) && profanityWords.any { it in text }

    fun hasProfanity(answer: String): Boolean = answerProfanity.containsMatchIn(answer)

    private val hardProfanity = Regex("草你妈|我草泥马|操烂|操你|干你|日你|他妈|你妈|傻逼|煞笔|狗东西|杂种|傻屌|欠c|欠操|逼样|装逼|滚")

    fun profanityCount(answer: String): Int = answerProfanity.findAll(answer).count()

    fun hardProfanityCount(answer: String): Int = hardProfanity.findAll(answer).count()

    /** “臭肥鱼”“垃圾废鱼”“你真废物”这类整句只剩标签的消息。 */
    private fun onlyInsults(text: String): Boolean {
        if (insultWords.none { it in text }) return false
        var rest = text.replace(Regex("[\\s，,。！!？?~～、]"), "")
        // 先摘标签词，再摘称呼前后缀；顺序反了会把“臭肥鱼”拆成“臭肥”。
        insultWords.forEach { rest = rest.replace(it, "") }
        rest = leadTokens.replace(rest, "")
        rest = tailTokens.replace(rest, "")
        return rest.isEmpty()
    }

    /** A1 否认 / A2 拆漏洞 / A3 反问 / A4 抢定义 / A5 冷嘲 / A6 复读逻辑 / A7 追击。 */
    fun actionCodes(answer: String): Set<String> {
        val text = answer.trim()
        if (text.isEmpty()) return emptySet()
        val codes = linkedSetOf<String>()
        if (Regex("不收|不接|退回|退回去|标签|帽子|别乱贴|少贴|贴标签").containsMatchIn(text)) codes += "A1"
        val onlyAskingForReason = Regex("^(?:理由|依据|证据)[呢吗？?。！!]*$").matches(text)
        if (!onlyAskingForReason && Regex("理由|依据|证据|除了|只会|复读|重复|贴得|练过|卡带|逻辑|双标|命令|装懂|甩锅|阴阳|还有别的|换个|说三遍|喊三遍|哪来|凭什么|词库|见底|口径|售后|对齐|重打|凭据|换.{0,3}词|三个词|正面词|统一|嘴这么臭").containsMatchIn(text)) codes += "A2"
        if (Regex("[？?]|呢$|吗$").containsMatchIn(text)) codes += "A3"
        if (Regex("这叫|你管这叫|定义|按你这说法").containsMatchIn(text)) codes += "A4"
        if (Regex("练过|卡带|挺勤|真勤|专业户|熟练|行家|高手|辛苦|售后|见底|词库").containsMatchIn(text)) codes += "A5"
        if (Regex("照你|按你这|你喊|你说三遍|同样的逻辑|这逻辑").containsMatchIn(text)) codes += "A6"
        if (Regex("还有吗|就这|再来|继续|没别的").containsMatchIn(text)) codes += "A7"
        return codes
    }

    /** 只有一句反问不算达标；至少要有否认、拆漏洞、抢定义、冷嘲或复读之一。 */
    fun adequate(answer: String, level: Int): Boolean {
        val codes = actionCodes(answer)
        if (codes.isEmpty()) return false
        val substantive = codes - "A3"
        if (substantive.isEmpty()) return false
        return codes.size >= minActs(level)
    }

    /** 只纠正称呼（“是鲸/不是/不算”），没有拆漏洞或冷嘲。 */
    fun pureLabelCorrection(answer: String): Boolean {
        val text = answer.trim()
        if (text.isEmpty() || text.length > 24) return false
        if (actionCodes(text).any { it in setOf("A2", "A4", "A5", "A6") }) return false
        return Regex("是鲸|不是|不算|没有|别乱说|胡说什么").containsMatchIn(text)
    }
}