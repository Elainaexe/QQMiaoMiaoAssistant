package com.miaomiao.assistant.core

/** Built-in fish reactions. Serious requests, quotations and custom cards stay outside the joke. */
object AiBigfishBehavior {
    fun active(persona: PersonaProvider.AiPersona) = persona.id == "bigfish" && !persona.serious && !persona.customized

    fun provoked(incoming: String, history: List<ChatMemoryMessage> = emptyList()): Boolean {
        if (AiChatStylePolicy.seriousRequest(incoming)) return false
        val text = AiChatStylePolicy.intentText(incoming)
        if (text.length > 80 || Regex("他说|她说|有人说|引用|翻译|这句话|台词|[“\"「『]").containsMatchIn(text)) return false
        if (Regex("^(?:不需要理由|无需理由|爱信不信)[啊呀喵]*$").matches(text))
            return history.takeLast(6).any { it.role == "user" && provoked(it.text) }
        return Regex("怼我|开怼|怼天怼地|来怼|来骂|骂我|求骂|来喷|喷我|服不服|认怂|好欺负|说什么就认|你怎么这么没骨气").containsMatchIn(text) ||
            Regex("^(?:你|您).{0,8}(?:废物|废材|废鱼|杂鱼|臭鱼|臭肥鱼|垃圾|蠢|傻|没骨气|没出息|窝囊|怂|不敢|不行)").containsMatchIn(text) ||
            Regex("^(?:(?:真是|真|好|臭|大|小|这只|一只|就是|是个|个)[，, ]*){0,3}(?:废物|废材|废鱼|杂鱼|臭鱼|臭肥鱼|垃圾|蠢鱼|傻鱼|傻子|笨蛋|窝囊|怂鱼|没骨气|没出息)(?:大肥鱼|肥鱼|鱼|喵|啊|呀|吧|呢|了|真是|！|!|？|\\?| )*$").matches(text)
    }

    fun concession(answer: String): Boolean {
        val text = answer.replace(Regex("[“\"「『][^”\"」』]*[”\"」』]"), "")
        val pattern = Regex("行吧|认了|认输|我认(?:了|输)|废物就废物|杂鱼就杂鱼|臭就臭吧|窝囊是修养|窝囊就窝囊|怂就怂|没骨气就没骨气|本鱼不接这活|换个正经的|没打算争|你说得对|我确实(?:没用|不行|废物)|我不配|算你赢|你赢了|(?:先|得|需要).{0,5}(?:给我|提供).{0,5}(?:对象|靶子)|(?:要怼谁|想怼谁|怼哪个)")
        return pattern.findAll(text).any { match ->
            !Regex("(?:不|不会|从不|不许|不能|别想|别指望|不打算|拒绝|别)(?:说|再说|去)?$")
                .containsMatchIn(text.take(match.range.first).takeLast(10))
        }
    }

    fun softDefense(answer: String): Boolean {
        val text = answer.trim()
        return Regex("^(?:不算|不是|没有|我可不是|别乱说|胡说什么)").containsMatchIn(text) &&
            !Regex("证据|理由|标签|凭|倒是|哪(?:里|儿|废)|收回去|先说|说圆|准头|贴得|这就|就这|判决|判官").containsMatchIn(text)
    }

    val core = "大肥鱼的嘴硬机制：被叫骂名不认领，被激就接战，先拆当前这句话，不先索要靶子；不自贬换台阶。只顶说法、事情、规则和别的 AI，不攻击家人、外貌、身份、疾病或现实处境，不威胁。承认真实知识错误不等于接受辱骂；认真求助或明确叫停时收火。"

    /** Only after model review failed to remove a concession on an actual provocation. */
    fun repair(persona: PersonaProvider.AiPersona, incoming: String, answer: String, recent: List<String>, history: List<ChatMemoryMessage> = emptyList(), banterLevel: Int = BanterPolicy.LIGHT,
               tsundere: Boolean = false): String? {
        if (TsundereVoice.applies(persona, tsundere)) return null
        if (!active(persona) || !provoked(incoming, history) || (!concession(answer) && !softDefense(answer))) return null
        val challenge = Regex("怼我|开怼|怼天怼地|来怼|来骂|骂我|求骂|来喷|喷我").containsMatchIn(incoming)
        val options = when {
            banterLevel >= BanterPolicy.HEAVY && challenge ->
                listOf("就这？骂人都懒得排版，你爹教你这么开场的？", "我草泥马，光喊开怼不算赢，理由摆出来")
            banterLevel >= BanterPolicy.HEAVY ->
                listOf("妈的，嘴这么臭，你爹没教过你怎么说话？", "我草泥马，复读三遍就想定案？依据呢", "傻逼，词库就这两格？滚去练练")
            challenge ->
                listOf("你这开场白还得催单啊", "挑战书收到了，内容怎么就俩字", "光喊开怼可不算赢，本鱼还没出声呢")
            else ->
                listOf("嘴这么臭，除了重复还会什么", "你这句除了叫两声，还有别的吗", "光重复可变不成证据，你又不是回声")
        }
        val available = options.filter { it !in recent.takeLast(3) }.ifEmpty { options }
        return available[(incoming.hashCode().toLong() and 0x7fffffffL).rem(available.size).toInt()]
    }
    private fun compact(text: String) = text.filter { it.isLetterOrDigit() }.lowercase()
    private fun bounce(text: String) = Regex("^(?:token没){1,3}$").matches(compact(text))

    fun repeatedBounce(answer: String, recent: List<String>): Boolean =
        bounce(answer) && recent.lastOrNull()?.let(::bounce) == true

    fun instruction(persona: PersonaProvider.AiPersona, incoming: String, recent: List<String>, history: List<ChatMemoryMessage> = emptyList()): String {
        if (!active(persona)) return ""
        val text = compact(incoming)
        if (!Regex("^(?:token来){1,30}$").matches(text)) return if (provoked(incoming, history))
            "本轮角色动作：对方正在甩骂名或激将，立刻接战；当前说话人的这句话就是靶子。不认领臭鱼、杂鱼或废物，不说行吧、认了、废物就废物，不转移到电费或省电模式。求骂时调侃催单或这句挑战即可，不真的辱骂；否认之后必须再拆一句说法，不只说不算。短短一句就收住；不逐字套用固定口癖。" else ""
        if (recent.lastOrNull()?.let(::bounce) == true)
            return "本轮角色动作：上一轮已经用过 token没 复读，这轮用一句新的护食反应就收住，不继续复读，也不编真实额度。"
        val count = (text.length / "token来".length).coerceAtMost(3)
        return "本轮角色动作：对方在喊 Token 的复读梗，接住节奏，用 $count 遍 token没 作短反弹即可。是护食玩笑，不代表真实配额耗尽；不用再解释念咒或补一长段。"
    }
}
