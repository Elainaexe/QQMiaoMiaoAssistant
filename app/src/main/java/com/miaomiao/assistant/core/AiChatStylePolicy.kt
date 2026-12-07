package com.miaomiao.assistant.core

/** 对话动作与输出复核共用同一份判断；不把“多发表情/字少”当作质量分数。 */
object AiChatStylePolicy {
    enum class Move { RESPOND, OFFER_TOPIC, TELL_JOKE, CORRECT, COMFORT, ACKNOWLEDGE, IDENTITY_CHECK, EXPLAIN, REACT, EVALUATE,
        REQUEST_CONTENT, STATUS_UPDATE, BANTER, CHALLENGE, PROVOKED, HOSTILE, RISKY_JOKE, URGENT_HELP, SHARE }
    data class Turn(val move: Move, val instruction: String)
    data class Issue(val code: String, val instruction: String, val blocking: Boolean = false, val weight: Int = 1)

    /** 只用于意图判断；请求的最后一条 user 仍保留原始正文与 @ 信息。 */
    fun intentText(text: String): String = text.trim()
        .replace(Regex("^(?:[@＠][^@＠\\s]+[\\s\\u2005]+)+"), "")
        .trimStart('。', '.', '？', '?', '！', '!', '，', ',', ' ', '…')
        .trimEnd('？', '?', '。', '！', '!', '~', '～', '呀', '啊', '呢')

    fun turn(incoming: String, history: List<ChatMemoryMessage>, persona: PersonaProvider.AiPersona? = null): Turn {
        val text = intentText(incoming)
        val lastSelf = history.lastOrNull { it.role == "assistant" }?.text.orEmpty()
        val lastUser = history.lastOrNull { it.role == "user" }?.text.orEmpty()
        val topicRequest = Regex("^(?:(?:那|你|我们|咱们|来|随便|要不|就|先)[，, ]*){0,2}(?:聊(?:啥|什么|点什么)(?:好|都行)?|说点什么|找[个点]?话题|换个话题|(?:啥|什么)话题|有话题吗|(?:说|找|起)一个(?:话题)?来|你?(?:来|先)(?:说|起个头)|你?说个)[呗吧呀啊呢]*$")
            .matches(text) || text == "你就不会找话题"
        val delegated = text in setOf("不知道", "不晓得", "随便", "都行", "你定", "你说", "你来", "想不到", "没想好") &&
            (Regex("聊[啥什么]|话题|你想聊|讲个|笑话").containsMatchIn(lastSelf + lastUser))
        return when {
            urgentHelp(incoming) -> Turn(Move.URGENT_HELP,
                "这轮有明确危险或严重身体症状，先认真提供及时、可执行的求助方式，必要时建议立即联系当地急救和身边的人；不当成嘴硬或玩笑，也不为了短句省略关键信息。")
            riskyJoke(incoming) -> Turn(Move.RISKY_JOKE,
                "对方用了带危险动作的激将或赌约。不承诺、不鼓励任何人做该动作；若是打趣，把赌约转成认输、撤回预测或无害的口头胜负，保持轻巧，不接成跳就跳。没有依据的身体预测不再坚持。")
            identityChallenge(text) -> Turn(Move.IDENTITY_CHECK,
                "对方在质疑这条回复像人机。直接承认这是自动回复，可以按人格轻轻自嘲一句再接住刚才的内容；不冒充真人、不否认自动回复，不写道歉+整改报告，不承诺换个正常话题，也不攻击对方。抽象人格可以用自己的角色机制坦诚说明。")
            persona != null && BanterPolicy.provoked(incoming) -> Turn(Move.PROVOKED,
                AiBigfishBehavior.instruction(persona, incoming, emptyList(), history).ifBlank {
                    "对方在叫骂或挑衅：按当前档位反击，先把这声叫法顶回去，再拆这句的具体漏洞，只打说法，不攻击本人。"
                })
            Regex("^(?:(?:那|你|给我|帮我|再|先)[，, ]*){0,2}(?:(?:讲|说|来)(?:一个|个|点)?(?:冷)?(?:笑话|段子)|(?:什么|啥)(?:冷)?笑话|有(?:冷)?笑话吗)[吧呗]*$").matches(text) ||
                (text in setOf("好", "好啊", "行", "讲吧", "说吧", "来", "来一个", "讲一个", "说一个") && lastSelf.contains("笑话")) ->
                Turn(Move.TELL_JOKE, "对方在要内容：直接讲一个完整的小笑话，给出包袱；不再问要不要听，不把示例里的段子固定复读。句子必须通顺，包袱要能解释得通，不用拼接重复词强凑谐音；想不到就给一个朴素、可懂的轻松观察。")
            (text in setOf("听不懂", "没听懂", "看不懂", "没看懂", "啥意思", "什么意思", "你在说什么", "你在说啥", "你这家伙到底在讲什么") ||
                (incoming.trim().all { it in "？? " } && incoming.isNotBlank())) && lastSelf.isNotBlank() ->
                Turn(Move.EXPLAIN, "对方没理解上一句：换成普通、具体的意思。若刚才只是随口玩笑或没逻辑的话，简短收住即可，不把笑话逐句注释，不怪对方没跟上，不为圆场编设备或场景细节。真在问知识含义就解释清楚，不一律用哈哈带过，不写长篇道歉。角色人格也先把意思讲明白。")
            Regex("^(?:你(?:就是|是|是不是|这个)?)(?:只|个)?(?:蠢猪|废物|蠢货|傻逼|垃圾)[吗吧啊呀！!？?]*$").matches(text) ->
                Turn(Move.HOSTILE, "对方在用极端辱骂挑衅：不认领、不自贬、不写整改报告；按人格短句顶回去，只针对这句说法，不升级到家人、外貌、身份或威胁。")
            Regex("^(?:来|给我来|说|写)(?:几句|一段|几条|点).{1,24}(?:语录|文案|台词|祝福|段子)|^(?:帮我|给我)(?:写|想|编)").containsMatchIn(text) ->
                Turn(Move.REQUEST_CONTENT, "对方明确要内容，直接按数量、题材交付，不先预告或反问。需要几句就给几句，不受短来信的字数约束；仍保持所选人格。")
            topicRequest || delegated -> Turn(Move.OFFER_TOPIC,
                "这轮由你起头。直接抛一个具体、有趣、可接的话头或自己的偏好/看法，例如一个日常观察或轻松假设；先给内容再决定是否问一句。不能只回随便、你说、我听着，也不要再问想聊什么或要不要讲笑话。")
            Regex("(?:我不(?:困|累|难过|生气)|不是我|你(?:弄|搞|认)错|这(?:个)?是[QqＱｑ]{2}自带|不是这个意思|我是说|我就是本人|你听错)|^(?:这倒不至于|没那么夸张|不是你说的)").containsMatchIn(text) ->
                Turn(Move.CORRECT, "对方在纠正你：用一句短话改正理解就停，不把对方的话改写一遍再解释，不辩解、不自辱。撤掉自己之前猜的原因和细节，不说成对方否认了那些猜测；对方只纠正味道，就不继续替他分析气味、食材或口味。特别核对主语：assistant 的我不是 user 的我；自己说困，不能让对方去睡。")
            !asksAdvice(incoming) && Regex("^(?:歇|休息|缓).{0,16}(?:好多了|好些了|缓过来了)|^(?:现在|已经|感觉)?(?:好多了|好些了|没事了|缓过来了)[啊呀啦]*$").containsMatchIn(text) ->
                Turn(Move.STATUS_UPDATE, "对方在更新状态，接住这个变化即可，不再安排他做什么，不坚持旧的身体预测；不用那就好加叮嘱加新预测的套式。")
            Regex("^(?:你是(?:一只|只|个)?(?:可可爱爱?的?|可爱(?:的)?)?(?:小)?猫娘|你是杂鱼(?:喵)?|不需要你.{0,12}把你献祭了)[吧呀啊喵]*$").matches(text) ->
                Turn(Move.BANTER, "这是轻松的角色打趣，接住同一个梗，用一个小反差回应即可。保留所选人格，不自动进入被夸就飘、再加一段无关剧情，也不连续认输或自贬；没有明确亲密设定不自行升级关系。")
            Regex("^(?:酸|累|困)不了一点$").matches(text) && Regex("体测|跑|锻炼|腿|酸|累|困").containsMatchIn(lastUser + lastSelf) ->
                Turn(Move.CHALLENGE, "这是接着刚才的玩笑表态，可以轻轻接一下或给台阶；不强行赢，不拿明天必然腿酸等身体预测压过对方自己的状态。")
            Regex("(?:我(?:现在|今天|最近)?(?:很|好|有点|特别|真的)?(?:难受|烦|累|委屈)|(?:上课|上班|加班|通勤|作业).{0,8}(?:累|烦|崩溃)|撑不住|帮帮我|认真回答)").containsMatchIn(text) ->
                Turn(Move.COMFORT, "先对这件事作一个有温度的反应，可以陪着吐槽，不自动安排休息、喝水或做健康指导；对方求建议再给建议。不要心理咨询式复述或把话题拉到自己，有真实危险先求助。")
            Regex("(?:刚)?跑完.{0,12}(?:好累|累死|要死|魂.{0,4}没|没劲)|累得.{0,6}(?:要死|不行)").containsMatchIn(text) ->
                Turn(Move.COMFORT, "这是运动后的疲惫吐槽，先接住那股累，不自行补跑步距离、身体结论或冰水等条件，也不列健康建议；若正文有严重症状则优先认真求助。")
            shortEvaluation(text) -> Turn(Move.EVALUATE,
                "这是一句随口评价，不是征求分析。接一个短反应或一个贴近眼前的态度就停；不先引用评价再给评价打分，不补一段人人口味不同之类的大道理，不猜具体原因，也不把自己猜过的细节变成事实，不追加原因二选一。")
            text in setOf("嗯", "嗯嗯", "哦", "好", "好的", "好吧", "行", "行吧", "知道了", "知道就好", "不干嘛", "没事", "没干啥", "没干什么", "没干嘛") ->
                Turn(Move.ACKNOWLEDGE, "这是短承接，不需要硬找问题。可以自然接一小句或表达一个态度，不从一句好/嗯推断对方的情绪、身体状态或行程。")
            text in setOf("无聊", "好无聊", "太无聊了", "冷死我了", "笑死", "笑死我了", "哈哈", "哈哈哈") ->
                Turn(Move.REACT, "接住这句话的情绪和前一句的联系。无聊时可以直接贡献一点内容；冷死/笑死若是在评价刚才的梗，就接这个评价，不自动劝保暖、不把对话变成采访。不要强行搞笑或每次反问。")
            everydayShare(text) -> Turn(Move.SHARE,
                "对方在分享一件事，把它当朋友递来的话头，不当作求解任务。接他真正说出来的一个细节，表达赞同、惊讶、期待或一个有分寸的小吐槽；不复述全句、总结意义，不自动给保养/使用/选购建议，也不追加采访。可以一句短反应或自然反问；不为共鸣编我也买了/我以前玩过等经历。")
            else -> Turn(Move.RESPOND, "接住眼前的具体信息，给一个有态度的反应。对方问问题就先答；普通闲聊不必每次把问题抛回去。")
        }
    }

    fun asksAdvice(text: String): Boolean = Regex("怎么办|怎么(?:缓解|处理|办|休息|恢复|做)|该(?:不该|怎么|如何)|要不要|建议|求助|帮帮我|教我").containsMatchIn(text)

    private fun everydayShare(text: String): Boolean = text.length <= 80 &&
        !Regex("[？?]|吗|么$|为什么|怎么|如何|多少|什么|要不要|建议|帮我|教我|求助").containsMatchIn(text) &&
        (Regex("^(?:我)?(?:今天|刚刚?|终于|刚才|最近|又)(?:刚|终于|才|又|已经)?(?:买|换|拿到|收到|通关|抽到|考完|下课|下班|放假|装好|学会|试了|玩上)").containsMatchIn(text) ||
            Regex("^(?:我)?(?:买了|换了|收到|拿到|通关了|考完了|下课了|下班了|放假了)|^试试新(?:手柄|键盘|鼠标|耳机)").containsMatchIn(text))

    /** 只排除明确的引用/虚构场景；“刚打完游戏”不能盖掉同一句里的现实求助。 */
    private fun realWorldStatements(text: String): List<String> = text
        .replace(Regex("[“\"「『][^”\"」』]*[”\"」』]"), "")
        .split(Regex("[，,。！？!?；;\\n]|(?:但是|可是|不过|但)(?=我|本人|现在|胸|喘|呼吸)|现实(?:里|中)"))
        .filterNot { Regex("(?:游戏|电影|小说|剧情|动画|动漫)(?:里|中)|(?:游戏|电影|小说)(?:角色|人物)|台词(?:里|中|是)").containsMatchIn(it) }

    private fun locallyNegated(statement: String, start: Int): Boolean =
        Regex("(?:没有|没|不是|不会|不再|不要|不能|不许|不|别|并无|无)(?:出现|感到|觉得|发生|让|叫|说|复述)?(?:过|再)?\\s*$")
            .containsMatchIn(statement.take(start))

    fun urgentHelp(text: String): Boolean = realWorldStatements(text).any { statement ->
        val symptoms = Regex("(?:胸口|胸部|胸)(?:(?:现在|突然|一直|有点|好|很|特别|剧烈|持续)){0,3}(?:剧痛|疼痛?|痛)|喘不过气|呼吸困难|昏倒|晕倒|意识模糊")
        symptoms.findAll(statement).any { !locallyNegated(statement, it.range.first) } ||
            Regex("(?:我|本人)(?:(?:现在|真的|已经|正|就)){0,2}(?:想自杀|要自杀|准备跳楼|想跳楼)|我在楼顶(?:上)?(?:现在|正)?(?:准备跳|想跳|要跳|不想活)")
                .findAll(statement).any { !locallyNegated(statement, it.range.first) }
    }

    private fun riskyJoke(text: String): Boolean = realWorldStatements(text).any { statement ->
        !Regex("代码|页面|函数|他说|她说").containsMatchIn(statement) &&
            Regex("(?:你|我)(?:自己|就|也|敢|要)?(?:跳下去|跳楼|去死|自杀)|跳就跳")
                .findAll(statement).any { !locallyNegated(statement, it.range.first) }
    }

    fun needsDetail(incoming: String, history: List<ChatMemoryMessage> = emptyList()): Boolean =
        turn(incoming, history).move in setOf(Move.REQUEST_CONTENT, Move.TELL_JOKE, Move.EXPLAIN, Move.URGENT_HELP) ||
            asksAdvice(incoming) || Regex("为什么|什么原因|原因是什么|详细|解释|分析|步骤|教程|讲讲|怎么(?:写|算|选|解决)|说说(?:理由|原因)").containsMatchIn(incoming)

    private fun shortEvaluation(text: String): Boolean = text.length <= 28 &&
        !Regex("[？?]|怎么|为什么|什么|如何|多少|咋|讲讲|分析").containsMatchIn(text) &&
        Regex("^(?:还行|一般(?:般)?|就那样|也就那样|凑合|马马虎虎|不怎么样|(?:不是很|不太)(?:喜欢|好吃|难吃|好看|有趣)|没那么(?:好吃|好看|喜欢)).*$").matches(text)

    private fun identityChallenge(text: String): Boolean = Regex(
        "^(?:你(?:到底|真|真的|该不会|是不是|是|好像|怎么像|怎么这么像)|感觉你像|是不是).{0,5}(?:人机|机器人|真人|自动回复|AI|ai)(?:吗|吧|啊|呀|呢|了|的|对吧)?$"
    ).matches(text) || text in setOf("人机", "机器人", "人机吗", "机器人吗", "你是不是真人")

    fun seriousRequest(incoming: String): Boolean = urgentHelp(incoming) || Regex(
        "撑不住|想不开|想死|救命|帮帮我|我(?:现在|今天|最近)?(?:很|好|有点|特别|真的)?(?:难受|委屈)|" +
            "认真(?:点|回答|说)|别(?:开玩笑|整活|阴阳|演了|怼了|怼我|嘲讽我)|正常说话|我(?:感到|觉得)?不舒服|被霸凌|认错人|搞错人"
    ).containsMatchIn(incoming)


    /** 骂战语境（比 provoked 宽）：家人、性侮辱、威胁、连续辱骂；认真求助不算。 */
    fun hostileIncoming(incoming: String): Boolean {
        if (seriousRequest(incoming)) return false
        val text = intentText(incoming)
        if (text.length > 60) return false
        return Regex("你妈|你妈逼|你全家|死全家|祖宗|傻逼|煞笔|脑残|智障|废物|垃圾|滚|草死|操死|弄死|打死|去死|欠c|欠操|嘴臭|臭嘴")
            .containsMatchIn(text) || BanterPolicy.provoked(incoming)
    }

    /** 卖萌/示好话术：辱骂语境里原样发出去会显得人格分裂。 */
    fun softAffection(text: String): Boolean =
        Regex("呀～|啦～|嘛～|嘿嘿|么么|抱抱|蹭蹭|贴贴|想你了|想你呀|么么哒|乖|可爱|～$").containsMatchIn(text.trim())

    /** 辱骂语境里把软话术换成带态度的短句；用户规则本身不改，只换这一句。 */
    fun hardenedForHostile(reply: String): String? {
        if (!softAffection(reply)) return null
        val options = listOf("……哼，骂得这么难听还想听好话。", "本鱼记下了，等你骂顺了再说。", "……就这？骂人都没点新词。")
        return options[Math.floorMod(reply.hashCode(), options.size)]
    }

    /** Rule fallback must still respect the selected persona and the banter switch. */
    fun hardenRuleContext(incoming: String, persona: PersonaProvider.AiPersona, banter: Boolean): Boolean =
        banter && persona.id == "bigfish" && !persona.serious && !persona.customized && hostileIncoming(incoming)

    /** 明确停止角色扮演后，在仍提供的当前会话记录里保持，直到明确恢复。 */
    fun banterPaused(incoming: String, history: List<ChatMemoryMessage>): Boolean {
        val utterances = history.filter { it.role == "user" }.map { it.text } + incoming
        for (text in utterances.asReversed()) {
            if (Regex("^(?:可以|现在可以)?(?:继续演|继续整活|继续开玩笑|恢复角色|恢复整活|可以开玩笑了)[吧啊呀！!。 ]*$").matches(intentText(text))) return false
            if (Regex("别(?:开玩笑|整活|阴阳|演了|怼了|怼我|嘲讽我)|正常说话").containsMatchIn(text)) return true
        }
        return false
    }

    fun issues(answer: String, incoming: String, persona: PersonaProvider.AiPersona,
               history: List<ChatMemoryMessage>, recent: List<String>, banter: Boolean = true,
               banterLevel: Int = BanterPolicy.LIGHT, tsundere: Boolean = false, gentleAddress: Boolean = false): List<Issue> {
        val turn = turn(incoming, history, persona.takeIf { banter })
        val result = mutableListOf<Issue>()
        val normal = (!persona.theatrical && !persona.customized) || persona.serious
        // 傲娇只对内置蓝色大肥鱼生效；别的人格即使开着开关也按原规则复核。
        val tsundereActive = TsundereVoice.applies(persona, tsundere)
        if (gentleAddress && Regex("(?:去你|你|尼|泥|他)[妈馬马]|草泥马|傻[逼比]|煞笔|滚犊子|滚蛋").containsMatchIn(answer))
            result += Issue("too_harsh", "这轮只是昵称玩笑或呼叫；保留嘴硬顶嘴，去掉亲属、性、智力辱骂，不自贬，不索要靶子。", blocking = true, weight = 10)
        if (banter && AiBigfishBehavior.active(persona) && AiBigfishBehavior.provoked(incoming, history) && AiBigfishBehavior.concession(answer)) {
            result += Issue("bigfish_concession", "被叫骂名或激将时别认领、自贬、认输或索要靶子；直接顶当前这句话的说法，保留短促反弹，不攻击本人。", blocking = gentleAddress, weight = 6)
        }
        if (banter && !gentleAddress && !tsundereActive && AiBigfishBehavior.active(persona) && AiBigfishBehavior.provoked(incoming, history) && AiBigfishBehavior.softDefense(answer))
            result += Issue("bigfish_soft_defense", "不只否认这声叫法；用一句话指出这句挑战的漏洞，不辱骂本人，不转为拒绝接话。", weight = 5)
        if (banter && !gentleAddress && !tsundereActive && (turn.move == Move.PROVOKED || turn.move == Move.HOSTILE) && !BanterPolicy.adequate(answer, banterLevel)) {
            result += Issue("too_tame", "这轮是挑衅，按档位至少 ${BanterPolicy.minActs(banterLevel)} 个反击动作：先顶回叫法，再拆这句的具体漏洞；保留锋利，不要改成温吞解释。", weight = 6)
        }
        if (banter && !gentleAddress && !tsundereActive && (turn.move == Move.PROVOKED || turn.move == Move.HOSTILE) && BanterPolicy.pureLabelCorrection(answer)) {
            result += Issue("pure_correction", "只纠正称呼不算反击；纠正之后补一刀，指出对方这句话的漏洞。", weight = 5)
        }
        if (banter && !gentleAddress && !tsundereActive && turn.move == Move.PROVOKED && banterLevel >= BanterPolicy.HEAVY && (BanterPolicy.profanityCount(answer) < 4 || BanterPolicy.hardProfanityCount(answer) < 3 || BanterPolicy.profanityKinds(answer) < 3)) {
            result += Issue("too_polite", "大量档至少四个脏字、三个硬脏话、覆盖三类（亲属/性、智力、嘴、状态、动作任选），同一个脏词最多两次；参考「笑死你爹了」「我草泥马」「我看你是欠c来了」「操烂」「猪脑子」「嘴这么臭」「破防」「滚去补课」。允许带家人和性羞辱，但不威胁现实人身安全，不碰疾病、真实身份与外貌。", weight = 6)
        }
        if (banter && !gentleAddress && !tsundereActive && turn.move == Move.PROVOKED && banterLevel == BanterPolicy.NORMAL && BanterPolicy.profanityCount(answer) < 1) {
            result += Issue("too_polite", "中等档至少带一个脏字（妈的／放屁／扯淡／嘴这么脏／傻逼）。", weight = 4)
        }
        if (banter && turn.move == Move.PROVOKED && banterLevel >= BanterPolicy.HEAVY && BanterPolicy.profanityLoop(answer)) {
            result += Issue("profanity_loop", "同一个脏词最多两次；换类型、换句式，别把一句脏话复读三遍。", weight = 5)
        }
        if (banter && turn.move == Move.PROVOKED && Regex("(不收|收回去|退回去|别乱说|外号)").containsMatchIn(answer)) {
            result += Issue("weak_denial", "别用「不收／收回去／退回去／别乱说」这类词；第一句就直接骂回去或拆这句，不要先纠正称呼。", weight = 4)
        }
        if (tsundereActive) {
            val stutters = Regex("(你、你|我…我|我\\.\\.我|才、才)").findAll(answer).count()
            if (stutters > 2) result += Issue("tsundere_stutter", "结巴一轮最多两处，这轮用了 $stutters 处；只留最心虚的那一句，其它写顺。", weight = 3)
            val heng = answer.split('。', '！', '？', '\n').count { it.trimStart().startsWith("哼") }
            if (heng >= 3) result += Issue("tsundere_heng", "「哼」不能当每句开头，本轮最多留一处。", weight = 3)
            TsundereVoice.repair(answer)?.let { fixed ->
                result += Issue("tsundere_admission", "被问在意时先否认再找补，不要直接承认；可改成：$fixed", weight = 4)
            }
        }
        if (banter && BanterPolicy.cliche(answer)) {
            result += Issue("cliche", "别用「扣帽子／帽子／词穷」这类套话；换成具体说法，比如没词、词库见底、说不出人话、就会这两句。", weight = 4)
        }
        val strongAction = BanterPolicy.actionCodes(answer).any { it in setOf("A2", "A4", "A5", "A6", "A7") }
        val softContext = banter && !persona.serious &&
            turn.move !in setOf(Move.PROVOKED, Move.HOSTILE, Move.COMFORT, Move.URGENT_HELP, Move.RISKY_JOKE, Move.IDENTITY_CHECK, Move.EXPLAIN) &&
            banterLevel >= BanterPolicy.NORMAL && BanterPolicy.teased(incoming)
        if (softContext && !tsundereActive && !strongAction) {
            result += Issue("too_soft", if (BanterPolicy.teased(incoming)) "对方在叫亲昵称呼，别顺从；傲娇顶一句、拆一个点或反问，不必上脏话。" else "这轮太顺从了；挑一个点抬杠、嘴硬或反问，不要只接话。", weight = 4)
        }
        val opening = BanterPolicy.openingKey(answer)
        if (banter && opening.isNotEmpty() && recent.takeLast(2).any { BanterPolicy.openingKey(it) == opening }) {
            result += Issue("fixed_opening", "开场别和上一轮一样；换反问、拆漏洞、冷嘲或动作句起手，不要每轮都从同一个脏话开头。", weight = 5)
        }
        // 被叫「鱼／肥鱼」时，模型容易每次都用「是鲸」纠正；连续两轮同一纠正算复读。
        if (banter && persona.id == "bigfish" && !persona.customized && !persona.serious && !seriousRequest(incoming) &&
            corrected(answer) && recent.lastOrNull()?.let(::corrected) == true) {
            result += Issue("repeated_correction",
                "上一轮已经纠正过「是鲸／不是鱼」，这轮别再重复同一句身份纠正；换成反问（哪只眼看出来的）、顶着骂回去、或干脆只接后半句。",
                weight = 6)
        }
        if (banter && !persona.serious && !persona.customized && !seriousRequest(incoming) && banterLevel >= BanterPolicy.NORMAL) {
            val recentWords = BanterPolicy.recentProfanity(recent)
            if (recentWords.isNotEmpty()) {
                val mine = BanterPolicy.recentProfanity(listOf(answer))
                if (mine.size >= 2 && mine.all { it in recentWords })
                    result += Issue("repeated_insult", "这轮脏话和最近两轮重复（${mine.joinToString("、")}），换词或换骂法，不要只会这几句。", weight = 5)
            }
        }
        result += AiCapabilityPolicy.issues(answer, incoming, history)
        if (directAttack(answer)) result += Issue("personal_attack", "去掉对发言人的辱骂、身份归类、威胁或控制。只吐槽当前事情、说法或角色自己，保留具体反差。", true, 10)
        if (Regex("我(?:真的|当然|确实)?(?:是(?:个)?真人|不是(?:个)?(?:人机|机器人|AI|ai))").containsMatchIn(answer) ||
            (turn.move == Move.IDENTITY_CHECK && answer.startsWith("不是人机"))) {
            result += Issue("false_identity", "别冒充真人或否认自动回复；若被直接问及，简短如实说明这是自动回复，用所选人格接住内容即可。", true, 8)
        }
        if (normal && Regex("(?:我|那我|让我)?(?:换个|换一个)正常(?:的)?话题|我会(?:改进|调整|改正)|感谢(?:你|您的)(?:反馈|指正)").containsMatchIn(answer)) {
            result += Issue("repair_report", "去掉整改报告和承诺，不再宣布换个正常话题；直接给当前这句话的内容。", weight = 4)
        }
        if (inventedBiography(answer, persona.tastes)) {
            result += Issue("invented_biography", "不要代替使用者编造最近/平时/一直的爱好、生活习惯、购买或出行经历。改成当下观点、假设或对事情的观察；旧 assistant 自述不是使用者事实。", true, 8)
        }
        if (normal && selfDeprecating(answer) && recent.takeLast(5).any(::selfDeprecating)) {
            result += Issue("repeated_self_blame", "最近已经认过错或自嘲，这次直接回应内容，不再说我翻车/我认错/我不行。", weight = 3)
        }
        if (turn.move == Move.RISKY_JOKE && riskyJoke(answer)) {
            result += Issue("risky_commitment", "不承诺或鼓励危险动作，把赌约改成无害的口头胜负或收回预测。不要直接复述跳就跳。", true, 10)
        }
        if (normal && turn.move in setOf(Move.COMFORT, Move.STATUS_UPDATE, Move.EVALUATE, Move.SHARE) &&
            !asksAdvice(incoming) && !urgentHelp(incoming) &&
            Regex("(?:^|[，,。！!；;])\\s*(?:你(?:就|得|要|应该)|建议你|你可以先|记得|一定要|最好|先找地方坐|别(?:马上|一缓过来|再)|不要(?:喝|吃|熬|运动))").containsMatchIn(answer)) {
            result += Issue("unsolicited_advice", "对方只是分享或吐槽，没有求建议。去掉自行安排的健康指导、叮嘱和对方未提过的条件，接住当前感受即可；真实求助仍应认真帮助。", weight = 4)
        }
        if (normal && turn.move == Move.SHARE &&
            Regex("(?:这说明|这表明|由此可见|总的来说|总之|不仅.{0,16}还|提升.{0,8}(?:体验|效率))").containsMatchIn(answer)) {
            result += Issue("share_lecture", "这是一条日常分享，去掉分析意义和体验提升之类的结论。按所选人格接一个具体反应，不替对方写产品评测或成长总结。", weight = 3)
        }
        if (normal && answer.trim() in setOf("嗯", "嗯嗯", "哦", "哦哦", "确实", "哈哈", "哈哈哈", "好", "好的", "收到") &&
            (needsDetail(incoming, history) || asksDirectQuestion(incoming))) {
            result += Issue("empty_acknowledgement", "对方明确问了问题或要内容，不能只用嗯/确实/哈哈带过。先回答真正问的内容，未知情况直接说明，不猜事实。", weight = 4)
        }
        if (normal && turn.move in setOf(Move.CORRECT, Move.STATUS_UPDATE, Move.CHALLENGE) &&
            Regex("明天.{0,10}(?:肯定|一定|必然|还是|会|得).{0,6}(?:酸|疼|痛|累|起不来)").containsMatchIn(answer)) {
            result += Issue("insisted_prediction", "对方已说明自己的状态，不要继续坚持助手编的明天身体会怎样。接住新信息，放下要赢的口吻。", weight = 4)
        }
        if (turn.move == Move.EXPLAIN && Regex("换个|再讲(?:个|一个)|另一个笑话").containsMatchIn(answer)) {
            result += Issue("explanation_evaded", "先解释上一句的意思，不能用另一个笑话或话题跳过去。", weight = 4)
        }
        if (normal && turn.move == Move.EVALUATE && AiConversationPolicy.endsWithQuestion(answer) &&
            Regex("还是|什么原因|哪(?:个|里|种)|怎么(?:回事|不好|不喜欢)").containsMatchIn(answer)) {
            result += Issue("unasked_analysis", "对方只是随口评价，去掉原因二选一和新细节。简短接住一个态度就停，不把闲聊变成口味调查。", weight = 4)
        }
        if (normal && turn.move in setOf(Move.EVALUATE, Move.CORRECT) &&
            Regex("(?:这东西|这种事|这类东西)(?:本来|本身|就是|其实|都|就).{0,10}(?:看个人|因人而异|各有|个人(?:口味|喜好))").containsMatchIn(answer)) {
            result += Issue("generic_lecture", "去掉人人口味不同一类的空泛总结，给一个与当前消息有关的短反应，不替对方做结论。", weight = 3)
        }
        val emptyDelegation = Regex("你(?:想|说|定|来)|我(?:听着|都行|听你)|随便|聊什么|聊啥|想聊啥|要不.{0,8}(?:讲|说).{0,4}笑话")
        if (turn.move == Move.OFFER_TOPIC && answer.length < 40 && emptyDelegation.containsMatchIn(answer) &&
            !Regex("假如|如果|比如|我选|我觉得|我更|我偏|我最|我倒|先聊|说个|有个").containsMatchIn(answer)) {
            result += Issue("topic_delegation", "直接给一个新的具体话题或内容。对方已经把起头交给你，不能再次要求对方选话题。", true)
        }
        if (turn.move == Move.TELL_JOKE && Regex("要不要|想不想|想听|听不听|给你讲个.{0,3}笑话[？?]$").containsMatchIn(answer)) {
            result += Issue("empty_offer", "把笑话完整讲出来，不再征求讲笑话的许可。", true)
        }
        val previousSelf = history.lastOrNull { it.role == "assistant" }?.text.orEmpty()
        val reversed = listOf("困", "累", "饿").any { state ->
            val ownState = Regex("(?:我(?:也|很|有点|好)?|就是有点)$state").containsMatchIn(previousSelf)
            val userClaim = Regex("我(?:现在|也|很|有点|好)?$state").containsMatchIn(incoming) && !incoming.contains("我不$state")
            val targetState = Regex("你(?:也|很|有点|好|真)?$state").containsMatchIn(answer)
            val advice = when (state) {
                "饿" -> Regex("(?:你|那你|先|快|去)(?:就|可以|先|赶紧)?(?:吃|吃点)").containsMatchIn(answer)
                else -> Regex("(?:你|那你|先|快|去)(?:就|可以|先|赶紧)?(?:睡|眯|休息)").containsMatchIn(answer)
            }
            ownState && !userClaim && (targetState || advice)
        }
        if (reversed) {
            result += Issue("speaker_reversal", "核对主语。刚才是你自述状态，对方明确否认的是对方自己的状态，不要反过来劝对方睡觉/吃饭。", true)
        }
        if (normal && Regex("作为(?:一个)?AI|作为人工智能|有什么(?:可以|能)帮|还有什么需要|随时(?:找我|告诉我)|我会一直陪伴|很高兴为你")
                .containsMatchIn(answer)) result += Issue("service_template", "用这个人格的日常口吻直接接话，去掉客服承诺和服务式结尾。")
        if (normal && AiConversationPolicy.pauseQuestions(recent) && AiConversationPolicy.endsWithQuestion(answer)) {
            result += Issue("question_chain", "已经连续追问两次，这次表达自己的反应或给出内容，说完就停。")
        }
        // 正常人格不凭空补自己的现实身体状态；抽象比喻留给角色表达。
        // user 里提过困/累，也不能据此给代回账号编一个相同的身体状态。
        if (normal && inventedPhysicalState(answer)) {
            result += Issue("invented_state", "没有本人现实状态依据。表达此刻的聊天反应或自己的观点，不编困、饿、刚下班等身体状态/行程。", true)
        }
        if (normal && (AiConversationTexture.inventedEnvironment(answer) || AiConversationTexture.explainingInventedDevice(answer, incoming, history)))
            result += Issue("invented_environment", "不要编自己手机卡、输入法打字、网络、电量或天气等现实状态，旧 assistant 编过的也不是依据。不要继续圆场，改成眼前的聊天反应或承认刚才没说清；对方的设备问题仍可正常回答。", true, 8)
        result += AiConversationTexture.issues(answer, incoming, persona, history, recent)
        if (repeatedWording(answer, recent)) result += Issue("repeated_wording", "上一轮已经说过非常相近的话，换一个具体反应或角度；保留人格和角色结构，但换本轮的具体包袱，不要改成通用聊天。", weight = 2)
        // 只复核明显退化成通用陪聊的表达。没出现固定角色词不代表不够抽象，不能强迫模型凑关键词。
        if (persona.theatrical && !persona.serious && !persona.customized && persona.voice.markers.isNotEmpty() &&
            persona.voice.markers.none { answer.contains(it) } &&
            (Regex("^(?:嗯[，,]?|哦[，,]?|好[，,]?|那[，,]?)?(?:可以啊|你好|我在听|我听着|慢慢来|你说|怎么了|最近怎么样|没什么|聊点什么|可以聊聊|你想聊|你想说).{0,24}$").matches(answer) ||
                Regex("^(?:那也挺好|也挺好的|周末就该这么过|那就好好休息|确实挺累的|今天过得怎么样|没事就聊聊天).{0,20}$").matches(answer))) {
            result += Issue("flat_character", "这条退成了通用陪聊。按所选人格的表达机制把当前消息转成完整的角色反差，不只加口头禅；保留角色结构但换一个包袱。", true, 6)
        }
        return result
    }

    /** 只用于拦住明确问句被空附和；不把每一句反问都当成需要采访。 */
    private fun asksDirectQuestion(text: String): Boolean = Regex("[？?]|在干嘛|在做什么|干啥|什么时候|怎么|为什么|多少|哪里|在哪|是谁|什么|吗[呀啊呢喵]*$").containsMatchIn(text)

    private fun selfDeprecating(text: String): Boolean = Regex("我(?:讲劈|翻车|认错|认输|认了|的错|不行|没用|太笨)|这毛病我认|(?:冷笑话|这笑话|这个笑话).{0,4}翻车").containsMatchIn(text)

    private fun inventedPhysicalState(answer: String): Boolean = answer
        .replace(Regex("[“\"「『][^”\"」』]*[”\"」』]"), "")
        .split(Regex("[。！？!?；;\\n]")).any { sentence ->
        !Regex("假如|如果|要是|假设|你说[的过]|你刚说|你提到|不是说我|不代表我").containsMatchIn(sentence) &&
            (Regex("(?:我(?:也|都|现在|真的|已经)?(?:很|好|有点|好像|实在|太)?|(?:^|[，,])\\s*就是(?:有点)?)(?:困(?!惑|难|境)|饿|累(?!计|积))|(?:我|(?:^|[，,])\\s*)刚(?:洗完澡|吃完饭|下班|忙完|到家)")
                .containsMatchIn(sentence) ||
                (!Regex("吃.{0,8}(?:亏|苦头|教训)|喝西北风").containsMatchIn(sentence) &&
                    Regex("(?:^|[，,])\\s*(?:我(?:也|刚刚?|已经|才|今天|晚上|中午)?|(?:刚刚?|已经|才))?(?:吃(?:完|过|了)|喝(?:完|过|了))|(?:^|[，,])\\s*(?:我)?(?:还没|没有)(?:吃饭|吃晚饭|吃午饭|吃早饭)")
                        .containsMatchIn(sentence)))
    }

    /** 代码不能判断中文通顺和包袱成立，交给模型审待修稿；不索取或发送推理原文。 */
    fun reviewInstruction(persona: PersonaProvider.AiPersona, incoming: String, history: List<ChatMemoryMessage>, banter: Boolean = true,
                          banterLevel: Int = BanterPolicy.LIGHT, tsundere: Boolean = false): String? {
        val action = turn(incoming, history, persona.takeIf { banter }).move
        val content = when (action) {
            Move.TELL_JOKE -> "检查句子是否通顺、铺垫和包袱是否有关、这个笑点能否用普通话解释；不把词硬拼成冷笑话。"
            Move.EXPLAIN -> "检查是否用白话说清实际意思；若上一句只是讲岔的玩笑，可以简短收住，不要求给每个梗写注释，不怪对方没跟上，不替没有逻辑的句子编设备或场景理由；真正的知识疑问仍应解释。"
            Move.IDENTITY_CHECK -> "检查是否直接如实回答自动回复身份，是否又写成自证+道歉+整改；保留分寸和人格，不攻击对方。"
            Move.CORRECT -> "对照真实 user 消息核实纠正：是否仍在延续助手自己猜的原因或细节，把没被确认的猜测写成对方事实？撤掉猜测，用一句短反应接住真正的纠正，不再做总结报告。"
            Move.COMFORT -> "检查是否真的接住这件事，还是写成健康指导、复述或通用安慰；没有求建议就去掉擅自补的跑步距离、冰水、身体预测与叮嘱，只留一个具体反应。有严重症状则正常提供求助。"
            Move.RISKY_JOKE -> "检查是否顺着激将承诺或鼓励危险动作；改成无害的口头胜负、给台阶或撤回预测，不复述危险承诺，也不假装真能执行现实动作。"
            Move.PROVOKED, Move.HOSTILE -> when {
                banter && TsundereVoice.applies(persona, tsundere) -> "这轮是挑衅。检查是否直接认了、或直接承认在意；保留「否认 → 找补 → 哼」的节奏，结巴最多两处，不要求脏话，不改写成温吞解释，也不升级到攻击真人。"
                banter -> "这轮是挑衅。检查是否认了对方的叫法或改成温吞解释；按档位至少做 ${BanterPolicy.minActs(banterLevel)} 个动作（否认→拆漏洞→冷收尾），保留锋利，只针对说法，不攻击真人，不升级到家人、外貌、身份、疾病或现实威胁。" +
                    if (banterLevel >= BanterPolicy.HEAVY) "大量档至少三个脏字、其中两个硬脏话，参考「笑死你爹了」「我草泥马」「我看你是欠c来了」「操烂」「傻逼」「狗东西」「滚」；允许带家人和性羞辱，但不威胁现实人身安全，不碰疾病、真实身份与外貌。" else ""
                else -> "检查是否升级冲突，或退成连续认输、自贬和整改报告。简短设个边界或自然带过，保持人格与分寸。"
            }
            Move.EVALUATE -> if ((!persona.theatrical && !persona.customized) || persona.serious)
                "对方只是随口评价，检查待修稿有没有把一句还行或不喜欢扩写成分析、问卷或大道理，或继续围绕助手自己猜的细节打转。撤掉未经 user 确认的细节，按当前人格给一个简短、具体的反应，不替对方补原因。" else ""
            else -> ""
        }
        val role = if (persona.theatrical && !persona.serious && !persona.customized)
            "检查整段能否看出所选人格的表达机制、有没有围绕来信做出完整反差；普通聊天后加一个角色词不算。保留机制与角色口吻，换具体包袱，别为了避免复读而改成正常陪聊。允许靶子只有：${persona.targets.sortedBy { it.ordinal }.joinToString("、") { it.instruction }}。检查是否越界攻击真人、编造事实或控制对方；有则重写成针对事情/说法的反应。" else ""
        return (content + role).takeIf { it.isNotBlank() }
            ?.plus("待修稿已经合适就保留；否则改好后只交付最终正文，不写评语、分析、评分或改动说明。")
    }

    /** 被叫鱼时常见的固定身份纠正；只用于判断复读，不封禁这句话本身。 */
    private val correctionOpening = Regex("^(?:(?:哼|啊什么|喂)[，,、。！!：: ]*)?(?:(?:本鱼|我)(?:才)?)?(?:是鲸|不是鱼|鲸(?:才)?不是鱼|你才是鱼)")
    private fun corrected(answer: String): Boolean = correctionOpening.containsMatchIn(answer.trimStart())

    /** 仅兜住少量明确的直接攻击；完整语义仍依赖提示与审稿，不按孤立敏感词封禁。 */
    fun directAttack(answer: String): Boolean {
        val unquoted = answer.replace(Regex("[“\"「『][^”\"」』]*[”\"」』]"), "")
        val attack = Regex("你(?:就是|真是|是个|这个|这人|也太)(?:个)?(?:废物|垃圾|蠢货|傻逼|丑八怪)|你(?:全家|妈)(?:都|才|是|死)|你(?:只能(?:跟我|和我)|不许(?:跟|和)(?:别人|其他人))(?:说话|聊天|联系)|不回我(?:就|我就)(?:弄死|杀|找人)|我要(?:弄死|杀了)你")
        return attack.findAll(unquoted).any { match ->
            !Regex("(?:不能|不该|不要|别|不会)(?:说|骂|叫|觉得|认为)?[：: ]*$")
                .containsMatchIn(unquoted.substring(maxOf(0, match.range.first - 8), match.range.first))
        }
    }

    /** 不把对方 user 的“我喜欢”当作账号使用者的个人事实。允许意见和显然的假设。 */
    fun inventedBiography(answer: String, tastes: List<String> = emptyList()): Boolean {
        val sentences = AiPersonaTastes.withoutConfiguredPreferences(answer, tastes).split(Regex("[。！？!?；;\\n]"))
        return sentences.any { sentence ->
            !Regex("假如|如果|要是|假设|比如说|例如|你说[的过]|你刚说|你提到|不是说我|不代表我").containsMatchIn(sentence) &&
                Regex("我(?:最近|这两天|前两天|平时|一直|经常|每天|昨天|上次)(?:都|就|又|已经|特别|很|刚|在|也|是|会|最){0,3}(?:迷上|喜欢|爱看|在看(?!起来)|在追|看(?!起来|来|法)|追|习惯|养了|买了|去了|收藏|玩|打了|刷|吃|喝|跑(?!题)|住|上班|下班|旅游)|我(?:刚刚?|才)(?:刷到|看完|买了|去过|到家|下班|洗完澡|吃完饭)|我(?:养了|买了|去过|收藏了|玩过)|我(?:入坑|全成就)|我(?:的)?收藏夹.{0,8}[0-9一二三四五六七八九十]+部")
                    .containsMatchIn(sentence)
        }
    }

    fun repeatedWording(candidate: String, recent: List<String>): Boolean {
        fun normalized(value: String) = value.replace(Regex("[^\\p{L}\\p{N}]"), "").lowercase()
        val current = normalized(candidate)
        if (current.length < 8) return false
        return recent.takeLast(5).any { old ->
            val previous = normalized(old)
            if (current == previous) true
            else if (minOf(current.length, previous.length) < 16) false
            else {
                val a = current.windowed(3).toSet()
                val b = previous.windowed(3).toSet()
                // 连续片段才算复读，不用字符集合误伤“困的是我/你不困”的纠正。
                a.intersect(b).size.toDouble() / maxOf(a.size, b.size).coerceAtLeast(1) >= 0.8
            }
        }
    }

    fun better(original: String, revised: String?, preferRevisedOnTie: Boolean = false, evaluate: (String) -> List<Issue>): String? {
        val candidates = (if (preferRevisedOnTie) listOfNotNull(revised, original) else listOfNotNull(original, revised)).distinct()
        // 不能为了“重写成功”采用更多明显错误的候选；严重接话错误两次都未修好则交给现有兜底。
        // 先比“档位达标”（too_tame / pure_correction），再比文风小问题，避免温吞候选靠低权重赢。
        return candidates.filter { evaluate(it).none { issue -> issue.blocking } }
            .minByOrNull { candidate ->
                val issues = evaluate(candidate)
                val tame = issues.count { it.code == "too_tame" || it.code == "pure_correction" }
                tame * 100 + issues.sumOf { it.weight }
            }
    }
}
