package com.miaomiao.assistant.core

/** 只提供可复核的重复片段线索，不假装具备中文名词/独立分句的语义判断能力。 */
object AiConversationTexture {
    /** Only an entire, explicitly allowed short phrase is exempt. A longer
     * copied example containing a catchphrase still goes through review. */
    private fun catchphrase(answer: String, persona: PersonaProvider.AiPersona): Boolean {
        val text = answer.filter { it.isLetterOrDigit() }.lowercase()
        return text.length in 1..24 && persona.voice.catchphrases.any {
            it.filter { c -> c.isLetterOrDigit() }.lowercase() == text
        }
    }

    fun exampleOpening(answer: String, persona: PersonaProvider.AiPersona): Boolean {
        if (catchphrase(answer, persona)) return false
        fun normalized(s: String) = s.filter { it.isLetterOrDigit() }
        val text = normalized(answer)
        return (persona.voice.examples + persona.scenes).any {
            val opening = normalized(it.reply).take(6)
            opening.length >= 5 && text.startsWith(opening)
        }
    }
    /** 与本轮注入的语气演示几乎整句重合，包括多一个字或少一个字的照抄。 */
    fun demoCopy(answer: String, persona: PersonaProvider.AiPersona): Boolean {
        if (catchphrase(answer, persona)) return false
        fun normalized(s: String) = s.filter { it.isLetterOrDigit() }
        val text = normalized(answer)
        if (text.length < 5) return false
        return (persona.voice.examples + persona.scenes).any {
            val demo = normalized(it.reply)
            if (demo.length < 5) return@any false
            text == demo ||
                (text.length in demo.length..(demo.length + 3) && text.contains(demo)) ||
                (demo.length in (text.length + 1)..(text.length + 3) && demo.contains(text) && text.length >= 6) ||
                (minOf(text.length, demo.length) >= 8 && oneEditApart(text, demo))
        }
    }

    /** 只允许一个字的插入、删除或替换，不把相似语气当照抄。 */
    private fun oneEditApart(first: String, second: String): Boolean {
        if (kotlin.math.abs(first.length - second.length) > 1) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < first.length && j < second.length) {
            if (first[i] == second[j]) { i++; j++; continue }
            if (++edits > 1) return false
            if (first.length >= second.length) i++
            if (second.length >= first.length) j++
        }
        return edits + (first.length - i) + (second.length - j) <= 1
    }

    private fun asksForLiteralRepeat(incoming: String): Boolean = Regex(
        "^(?:请|你|帮我|给我)?(?:原样|一字不差地?)(?:重复|复述|输出|发|说)|" +
            "^(?:请|你|帮我|给我)?(?:重复|复述)(?:一下)?(?:这句|这句话|上一句|原句)|" +
            "^(?:请|你|帮我|给我)?把.{1,80}(?:原样|一字不差)(?:重复|复述|输出|发|说)"
    ).containsMatchIn(incoming.trim())

    fun tasteStreak(answer: String, persona: PersonaProvider.AiPersona, recent: List<String>): Int =
        persona.tastes.filter { answer.contains(it) }.maxOfOrNull { taste ->
            1 + recent.takeLastWhile { it.contains(taste) }.size
        } ?: 0
    private val knownMotifs = listOf("排场", "舞台", "观众", "观众席", "独角戏", "剧本", "打卡机", "空椅子", "颁奖", "红毯", "股东", "董事会", "聊天框", "家族谱")
    private val generic = setOf("自动回复", "不知道", "没关系", "没什么", "没事了", "想不到", "说不清", "有意思", "怎么说", "对不起")
    private val glue = "我你他她它的了是在有也都这那就还又把被给让吗呢吧啊呀喵不很没得着和与对来去只会要可但将跟上下"

    fun motifs(persona: PersonaProvider.AiPersona, incoming: String, recent: List<String>,
               history: List<ChatMemoryMessage> = emptyList()): List<String> {
        if (persona.serious || persona.customized || AiChatStylePolicy.needsDetail(incoming) ||
            Regex("继续(?:讲|说|写|这个|刚才)|接着(?:讲|说|写)|再来.{0,4}(?:这个|同一个)").containsMatchIn(incoming)) return emptyList()
        val previous = recent.takeLast(3).map { it.take(500) }
        if (previous.size < 2) return emptyList()
        val candidates = knownMotifs.toMutableSet()
        previous.forEach { text ->
            Regex("[\\p{IsHan}]{3,}").findAll(text).forEach { run ->
                for (size in 3..minOf(6, run.value.length)) candidates += run.value.windowed(size)
            }
        }
        val repeated = candidates.filter { phrase ->
            phrase !in generic && (phrase in knownMotifs || (phrase.first() !in glue && phrase.last() !in glue)) &&
                !incoming.contains(phrase) && history.filter { it.role == "user" }.takeLast(6).none { it.text.contains(phrase) } &&
                previous.count { it.contains(phrase) } >= 2 &&
                persona.voice.markers.none { it.contains(phrase) } &&
                // 角色道具可继续存在，不因为猫说过两次尾巴就强行丢角色。
                !(persona.id == "cat" && phrase in setOf("尾巴", "罐头", "罐罐"))
        }.sortedByDescending { it.length }
        return repeated.filter { phrase -> repeated.none { it.length > phrase.length && it.contains(phrase) } }.take(4)
    }

    fun issues(answer: String, incoming: String, persona: PersonaProvider.AiPersona,
               history: List<ChatMemoryMessage>, recent: List<String>): List<AiChatStylePolicy.Issue> = buildList {
        if (persona.serious || persona.customized) return@buildList
        val literalRepeat = asksForLiteralRepeat(incoming)
        val copiedDemo = !literalRepeat && demoCopy(answer, persona)
        if (!literalRepeat && !copiedDemo && exampleOpening(answer, persona) && recent.takeLast(3).any { exampleOpening(it, persona) })
            add(AiChatStylePolicy.Issue("example_opening_repeat", "最近已经复用了示例开头。本轮从当前消息重新起句，不照抄示例；保留角色语气即可。", weight = 4))
        if (copiedDemo)
            add(AiChatStylePolicy.Issue("demo_copy", "这条几乎照抄了本轮提供的语气演示。回到当前来信，换一个具体说法；保留人格，不复制示例整句。", weight = 5))
        if (!literalRepeat && persona.id == "bigfish" && AiBigfishBehavior.repeatedBounce(answer, recent))
            add(AiChatStylePolicy.Issue("bigfish_repeat", "上一轮已经复读过 token没，本轮换成一句新反应；保留护食语气，不继续同一个复读。", weight = 4))
        val motifs = motifs(persona, incoming, recent, history).filter { answer.contains(it) }
        if (motifs.isNotEmpty()) add(AiChatStylePolicy.Issue("motif_repeat",
            "最近已经反复用了这些自带意象：${motifs.joinToString("、")}。本轮别扩写同一个梗，回到最新来信给直接反应；可以收住，不必再补一个比喻。角色机制保留，具体包袱换掉。", weight = 5))
        if (AiPersonaTastes.repeated(persona.tastes, incoming, answer, recent)) add(AiChatStylePolicy.Issue("taste_repeat",
            "对方没有继续问这个口味，最近也提过了。本轮不再拿同一偏好起话头，直接接最新来信；不靠换一个同义词继续聊自己的爱好。", weight = 2))
        val opening = Regex("^(?:哼|嗯嗯|哈哈哈|哈哈|行吧|不过|其实|好好好|当然)[，,、。！!\\s…]*").find(answer)
            ?.value?.trimEnd('，', ',', '、', '。', '！', '!', ' ', '…')
        if (opening != null && recent.takeLast(3).count { it.startsWith(opening) } >= 2)
            add(AiChatStylePolicy.Issue("same_opening", "最近已两次用同一个开场，直接从当前内容说起，保留人格但换句式，不固定哼加两段话。", weight = 2))
        val confusedComplaint = incoming.trim().all { it in "？? " } ||
            Regex("你.{0,8}(?:到底在|在)(?:讲|说)什么|什么鬼|人机").containsMatchIn(incoming)
        if (!persona.theatrical &&
            Regex("我(?:刚才)?(?:说的(?:是)?|指的是|的意思是)|意思(?:就是|是)|你.{0,4}(?:没跟上|没听懂)").containsMatchIn(answer) &&
            (confusedComplaint || Regex("你.{0,4}(?:没跟上|没听懂)").containsMatchIn(answer)))
            add(AiChatStylePolicy.Issue("self_explanation", "对方在疑惑或吐槽上一句，不要给自己的笑话写注释，更不要怪对方没跟上。简短承认没说清或重新说实际意思；不要圆出新的设备、场景或细节。", weight = 4))
    }

    /** 手机、输入法等被提到本身不是问题，只检查明确的自述/为旧自述补细节。 */
    fun inventedEnvironment(answer: String): Boolean = answer
        .replace(Regex("[“‘\"「『][^”’\"」』]*[”’\"」』]"), "")
        .split(Regex("[。！？!?；;\\n]")).any { sentence ->
            !Regex("假如|如果|要是|假设|比如|你说[的过]|你刚说|你提到|不是说我|不代表我").containsMatchIn(sentence) &&
                (Regex("(?:我(?:的|这边的?)?(?:手机|输入法|网络|电量|信号|系统)|我这边(?:的)?(?:天气|网络|信号))(.{0,12}?)(卡(?!片)|坏了|断了|没电|没信号|更新|下雨|联想|蹦词)").findAll(sentence).any {
                    !Regex("(?:没有|不会|不|没|并未|别)(?:再|在|会|自动)?$").containsMatchIn(it.groupValues[1])
                } || Regex("(?:^|[，,])\\s*(?:刚在|我(?:刚)?在)跟手机较劲").containsMatchIn(sentence) ||
                    Regex("(?:^|[，,])\\s*(?:我(?:这边)?(?:的)?|这边)(?:手机)?(?:没电了|断网了|没信号了|下雨了|在更新系统)").containsMatchIn(sentence))
        }

    fun explainingInventedDevice(answer: String, incoming: String, history: List<ChatMemoryMessage>): Boolean {
        val previous = history.filter { it.role == "assistant" }.takeLast(3).map { it.text }
        return previous.any { inventedEnvironment(it) || it.contains("比我打字还快") } &&
            !Regex("^(?:那|所以)?(?:输入法|手机).{0,8}(?:为什么|怎么|如何)|^(?:为什么|怎么|如何).{0,8}(?:输入法|手机)").containsMatchIn(incoming) &&
            Regex("输入法.{0,8}(?:会联想|自己蹦|自动打字)|手机.{0,8}自己打字|它卡我也卡").containsMatchIn(answer) &&
            !Regex("我(?:没|没有|并没有)|不是|瞎编|乱说|说岔|没说清|比喻").containsMatchIn(answer)
    }
}
