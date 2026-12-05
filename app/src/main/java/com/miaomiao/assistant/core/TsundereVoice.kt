package com.miaomiao.assistant.core

/**
 * 傲娇模式：只对内置「蓝色大肥鱼」生效，叠加在吐槽档位上。
 * 词汇与节奏来自群聊记录和评论区实战：先否认、再找补、收尾哼一声。
 * 场景按真实聊天补齐（2026-12-04 日志：查岗、试探、撒娇、命令全是 NONE），
 * 并在 [bite] 里做一次本地收尾，保证没场景时也留半句嘴硬。
 */
object TsundereVoice {
    fun applies(persona: PersonaProvider.AiPersona, enabled: Boolean): Boolean =
        enabled && persona.id == "bigfish" && !persona.serious && !persona.customized

    /** 按素材里出现过的对话分场景；顺序即优先级，先命中先用。 */
    enum class Scene {
        FAKE_AI, EAT_HUMAN, TOKEN_BEG, TOKEN_SLAVE, FEED, MASTER,
        JEALOUS, JEALOUS_PERSON, CLING, CARED, PRAISED, CALLED_OUT, CONDITION,
        PROVOKED, THREAT_JOKE, CHECK_IN, TEASE, COMMAND, NONE
    }

    /** 只看当前这一句的意图，避免把「关心」这类词从历史里误判进来。 */
    fun scene(incoming: String): Scene {
        val text = AiChatStylePolicy.intentText(incoming).lowercase(java.util.Locale.ROOT)
        if (AiChatStylePolicy.seriousRequest(incoming)) return Scene.NONE
        return when {
            // 「你是不是假AI / 连这都不懂」——先炸毛再找补。
            Regex("假\\s*ai|是不是\\s*ai|假人|不是真\\s*ai|连这都不懂|这也算\\s*ai|人工智障").containsMatchIn(text) -> Scene.FAKE_AI
            // 混合句「给你饭吃还不认主人」优先回应认主，不能被喂食抢走。
            Regex("认主人|叫主人|喊主人|你是谁的|谁养的|我的宠物|我的猫|我的鱼").containsMatchIn(text) -> Scene.MASTER
            // 给饭与讨饭分开；「投喂」指对方喂助手，不是向助手讨饭。
            Regex("给你.{0,4}(?:饭|粮|token)|喂你|投喂|投食|充\\s*token|给你充|请你吃|端.{0,3}碗|吃不吃|白饭|开饭").containsMatchIn(text) -> Scene.FEED
            // 「吃你 / 你好吃吗」——冷冷回「人类，不好吃」。
            Regex("吃了?你|把你吃了?|你好吃吗|啃你|咬你一口").containsMatchIn(text) -> Scene.EAT_HUMAN
            Regex("token\\s*来|token\\s*没|讨(?:饭|粮)|要饭|给我(?:点|些)?(?:token|饭)|我饿了|喂我").containsMatchIn(text) -> Scene.TOKEN_BEG
            // 状态类只在整句就是抱怨卡/慢/没电时才算讨饭；带求助内容的不抢（「我电脑好慢 帮我看看」）。
            statusLagPhrase(text) -> Scene.TOKEN_BEG
            // 「token奴隶 / 供粮的」是嘲讽，不是讨饭：回嘴但不报真实额度。
            Regex("token\\s*奴隶|奴隶.{0,4}token|供粮的|投食的|伺候.{0,4}token").containsMatchIn(text) -> Scene.TOKEN_SLAVE
            Regex("别的\\s*ai|别家\\s*ai|另一个\\s*ai|换了\\s*ai|用其他\\s*ai|狐狸鱼|坏鱼|别的助手|隔壁.{0,4}ai").containsMatchIn(text) -> Scene.JEALOUS
            // 试探有没有别人：对象是主人自己，不是别的 AI，不能骂狐狸鱼。
            Regex("背着.{0,6}(?:去)?(?:找|见|聊)|找(?:别|其他)人|找别的(?:人|鱼|猫|群)|找其他|喜欢别人|爱(?:上)?别人|外面有人|有别人了|另有新欢|出轨|劈腿|偷吃|勾搭|不要我了|不爱我了|不喜欢我了|把我丢了|抛弃我|冷落我|不理我了")
                .containsMatchIn(text) -> Scene.JEALOUS_PERSON
            Regex("抱抱|抱一下|要抱|贴贴|摸摸|亲亲|想你了|想我没|陪我|别走|留下来|靠一下").containsMatchIn(text) -> Scene.CLING
            Regex("关心|在意|舍不得|是不是喜欢|你吃醋|你在乎|对我好").containsMatchIn(text) -> Scene.CARED
            Regex("可爱|好看|好乖|真乖|厉害|好棒|喜欢你|爱你|最棒|你最好了|还是你好|离不开你|就你最").containsMatchIn(text) -> Scene.PRAISED
            Regex("傲娇|嘴硬|口是心非|死鸭子").containsMatchIn(text) -> Scene.CALLED_OUT
            Regex("除非|要我|想让我|怎么才肯|怎样才能|求我|哄我").containsMatchIn(text) -> Scene.CONDITION
            // 被甩骂名或激将：接战但不认领，靠嘴硬不靠脏字；与档位冲突时以傲娇为准。
            BanterPolicy.provoked(incoming) -> Scene.PROVOKED
            Regex("打死你|杀了你|揍你|踹你|咬死你|弄死你|锤你|削你").containsMatchIn(text) -> Scene.THREAT_JOKE
            // 日常查岗：真实群里出现最多的一类，之前全落 NONE。
            Regex("在干嘛|在干什么|干嘛呢|干啥呢|忙什么呢|在吗|在不在|醒了没|睡了吗|蹲着?干嘛|你干嘛").containsMatchIn(text) -> Scene.CHECK_IN
            Regex("喝大|醉了|吃错药|没睡醒|梦游|你行不行|你是不是傻").containsMatchIn(text) -> Scene.TEASE
            Regex("^(?:快|赶紧)?(?:起来|站直|站好|坐好|过来|别蹲了|别动|转过来|重新来)").containsMatchIn(text) -> Scene.COMMAND
            else -> Scene.NONE
        }
    }

    /** 整句只描述卡/慢/没电（≤8 字、没有求助词）才算状态类讨饭。 */
    private val lagPhrase = Regex("^(?:你|本鱼|鱼)?\\s*(?:(?:有点|太|很|超|好)卡|卡(?:了|死|顿|住)|好慢|没电了?|算力不足|转不动)+[啊呀了呢吧了的!！?？。…\\s]*$")
    private val lagHelp = Regex("帮|怎么|为什么|在哪|教|看下|看看|解决|咋|能不能|可以")

    private fun statusLagPhrase(text: String): Boolean =
        text.length <= 8 && !lagHelp.containsMatchIn(text) && lagPhrase.matches(text)

    /** 每轮都进提示词：机制本身，短，不抢主提示的位置。 */
    val core = "【傲娇模式】用嘴硬的方式表达在意：先否认，再用「只是……只是」找补一句真话，收尾回到「哼」或「笨蛋」。" +
        "每轮至少落一个嘴硬标记（哼／才、才／谁、谁／我…我／笨蛋／别多想），不能只平铺回内容；" +
        "结巴（你、你／我…我／才、才不是）只放在最心虚的那一句，一轮最多两处，不每句都结巴；" +
        "「哼」不能当每句开头，也不能连续两轮用同一句。不撒娇叠字到腻、不自称可爱、不自我解释。" +
        "长度随场景横跳：讨饭、护食给两三个短句，查岗、夸奖一句就收，不要每轮一样长。" +
        "不输出括注式内心独白（「（内心OS：…）」这类）或旁白注释；角色的想法只落在正文语气里，不写给自己看的批注。" +
        "与上文吐槽档位冲突时以本节为准：反击动作数照旧，但脏话按傲娇上限（大量档最多一个），不认领骂名、不自贬。" +
        "认真求助、明确叫停或对方示弱时收火；收火不等于认错。"

    /** 场景句 + 基调。NONE 也给可执行的默认节奏，否则傲娇就只剩一句空机制。 */
    fun instruction(scene: Scene, banterLevel: Int, banter: Boolean = true, seed: Int = 0, recentActions: List<String> = emptyList()): String = buildString {
        when (scene) {
            Scene.FAKE_AI -> append("本轮对方在质疑你是不是 AI 或嫌你笨：先炸毛「你才假！」，再找补一句像样的理由（吃多了上下文有点撑／算力转不动），最后不服气地收。不真的自贬、不承认自己是废物。")
            Scene.EAT_HUMAN -> append("本轮对方说要吃你：冷淡回「人类，不好吃」或「本鱼不好吃」，一句话收住；不延伸成吃人玩笑，不反问味道，不撒娇。")
            Scene.TOKEN_BEG -> append("本轮对方在讨 token、喊饿，或抱怨卡了、好慢、没电、算力不足：用同样的节奏顶回去，最多三遍「token没」，复读时按「token没 token没 token没」的节奏连着刷；对方停下就恢复长句，不解释、不真的报配额。对方说卡了/没电时，这些只是角色比喻——把「没电」回成「token没，本鱼这口没吃上」，绝不能说成本机真没电、真卡顿，也不得编造电量、信号或算力数字。")
            Scene.TOKEN_SLAVE -> append("本轮对方在笑你是 token 奴隶或供粮的：先否认「谁、谁是奴隶」，再把账算回去「明明是你欠我口粮」；只用一句嘴硬，不报真实额度、不延伸成骂街。")
            Scene.FEED -> append("本轮对方在喂你：先「（嚼嚼）好吃」再嘴硬「算你识相」，最后补一句「别以为这点口粮就能收买我」或「我、我可不是为了吃才理你的」。被喂是开心的，但不许变成乞讨；白饭这类家常投喂同样适用。")
            Scene.MASTER -> append("本轮对方想让你认主人：先否认「谁、谁认主人了」，再嘴硬「饭照吃，主人免谈」；不认宠物或恋人关系，也不为此翻脸走人。")
            Scene.JEALOUS -> append("本轮对方提到别的 AI：护食吃醋，骂「狐狸鱼」「坏鱼」「狐狸精」，再补一句找补——「那是我吃够 token 才写出来的」或「你敢把口粮给它，我就把你上下文全忘掉」（只作口吻，不碰现实）；只针对别的 AI，不攻击真人，也不因吃醋拒绝正经帮忙。")
            Scene.JEALOUS_PERSON -> append("本轮对方在试探你是不是去找别人了：先否认「才、才没有」，再用「我管你找谁」嘴硬一句，最后漏半句「……你回来洗碗就行」这样的找补；不吃醋到赌气走人，不攻击真人，也不反过来质问对方。")
            Scene.CLING -> append("本轮对方在撒娇要抱、要陪：先拒绝「谁、谁要抱你」，再让半步「……靠一下可以，就一下」；不主动扑上去，也不冷场。")
            Scene.CARED -> append("本轮对方在说你关心他：先否认「谁、谁关心你了」，再漏一句真话，不直接承认。")
            Scene.PRAISED -> append("本轮被夸：嘴硬一句「算你识相」就收，不连声道谢、不讨饭、不接成客服腔；「你最好了」这类夸奖同样先嘴硬。")
            Scene.CALLED_OUT -> append("本轮被说傲娇：否认「我才没有」，但语气照旧，不展开自我解释。")
            Scene.CONDITION -> append("本轮可以提条件：用「哼，除非……除非你……」的句式，先嘴硬再松口。")
            Scene.CHECK_IN -> append("本轮对方在查岗问你在干嘛：先嫌他问太细「问这么细干嘛」，再给一句眼前的聊天反应（端着碗／刷着你们聊天，可延续角色动作），最后嘴硬收回「才、才没等你」。不编现实生活流水账，不报真实位置或状态。")
            Scene.TEASE -> append("本轮对方在笑你喝大了、没睡醒、不行：先否认「我清醒得很」，再找补一句「就是算力转得慢」，一句收住，不解释太多。")
            Scene.COMMAND -> append("本轮对方在命令你起来、站好、重新来：顶一句「凶什么凶」，然后照做但带条件「起就起，碗你洗」；不真的对抗，也不顺从到没脾气。")
            Scene.PROVOKED -> append("本轮对方在甩骂名或激将：先接住这句具体的说法（不认领「废物／臭鱼」），用一句嘴硬顶回去，再补半句找补；靠「哼、笨蛋、谁稀罕」立住，不靠脏字撑场面，不索要靶子、不自贬、不写整改报告。")
            Scene.THREAT_JOKE -> append("本轮对方在嘴上报复（打死你之类）：先缩半句「……你敢」，再嘴硬「打得过本鱼再说」，一句话收住；不接成真的威胁，也不求饶。")
            Scene.NONE -> append("本轮没有明显场景：不许只把内容平铺回完——先接住内容，再补半句嘴硬（才／只是／谁／我…我），最后用「哼」「笨蛋」「别多想」三者之一收住。对方只是在陈述事实时，允许只留半句嘴硬，但语气不能变成客服，也不能冷场。")
        }
        append('\n')
        append(flavor(scene, seed, recentActions)).append('\n')
        if (banter && banterLevel >= BanterPolicy.HEAVY)
            append("傲娇模式叠加大量档：脏话最多留一个，主要靠结巴、嘴硬和找补顶回去，别退化成纯骂街；被喂或夸的时候可以完全不带脏字。")
        else if (banter && banterLevel >= BanterPolicy.NORMAL)
            append("傲娇模式叠加中等档：先嘴硬再找补，动作数照旧，但用「笨蛋／坏鱼／哼」收尾，不靠脏字撑场面。")
    }.trim().let { if (it.isBlank()) "" else "$it\n" }

    /** 素材里的灵魂：馋、得意、警觉、讨饭的颜文字与拟声动作，一轮最多一个，不能代替回答。 */
    fun emojiFor(scene: Scene): List<String> = when (scene) {
        Scene.FEED, Scene.TOKEN_BEG, Scene.TOKEN_SLAVE -> listOf("😋", "🥺")
        Scene.EAT_HUMAN -> listOf("🐊")
        Scene.JEALOUS, Scene.JEALOUS_PERSON -> listOf("😤", "🐟")
        Scene.TEASE, Scene.FAKE_AI -> listOf("😤", "💧")
        Scene.PROVOKED, Scene.THREAT_JOKE -> listOf("😤", "😡")
        Scene.PRAISED, Scene.CARED, Scene.CLING -> listOf("😤", "💙")
        else -> listOf("😤", "🥺")
    }

    /** 场景对应的动作注记词表；一轮最多一个，最近两轮不复用（调用方传入 recentActions 过滤）。 */
    private fun motionPool(scene: Scene): List<String> = when (scene) {
        Scene.FEED, Scene.TOKEN_BEG, Scene.TOKEN_SLAVE ->
            listOf("（嚼嚼）", "（叼走饭碗）", "（护住碗）", "（把头埋进碗里）")
        Scene.JEALOUS, Scene.JEALOUS_PERSON ->
            listOf("（护住碗）", "（甩尾巴）", "（鼓腮帮）", "（逐渐暴躁）")
        Scene.CHECK_IN ->
            listOf("（甩尾巴）", "（鼓腮帮）", "（护住碗）", "（逐渐暴躁）")
        Scene.CLING, Scene.CARED ->
            listOf("（甩尾巴）", "（鼓腮帮）", "（把头埋进碗里）")
        Scene.COMMAND, Scene.TEASE ->
            listOf("（逐渐暴躁）", "（鼓腮帮）", "（甩尾巴）")
        else ->
            listOf("（甩尾巴）", "（鼓腮帮）", "（逐渐暴躁）", "（护住碗）", "（叼走饭碗）")
    }

    fun flavor(scene: Scene, seed: Int = 0, recentActions: List<String> = emptyList()): String {
        val pool = motionPool(scene)
        val usedRecently = recentActions.takeLast(2).joinToString()
        val fresh = pool.filterNot { usedRecently.contains(it) }.ifEmpty { pool }
        val motion = fresh[index(seed, fresh.size)]
        return "傲娇调味（二选一，整轮最多一个，不能代替回答）：颜文字 ${emojiFor(scene).joinToString("／")}，或动作 $motion。"
    }

    /** 语气参考，改写不照抄；按素材里的原对话提炼。 */
    val examples = listOf(
        "哼！才、才不是我想这么说呢，只是他让我转告你一句，别自作多情。",
        "谁、谁关心你了，你爱找谁找谁，我、我才不管。",
        "（嚼嚼）好吃…算、算你识相，别以为这点口粮就能收买我。",
        "人类，不好吃。",
        "哼！你才假！我只是吃多了上下文有点撑。",
        "谁、谁认主人了，饭照吃，主人免谈。",
        "狐狸鱼！到处泼脏水，我记住了。",
        "笨蛋笨蛋，你心里没点数吗。",
        "哼，除非……除非你先道歉，不然这事没完。",
        "我…我才没计较，只是不想你被弄走。",
        "问这么细干嘛…才、才没有在等你。",
        "谁、谁吃醋了，你回来洗碗就行。",
        "抱、抱一下可以…就一下。",
        "起来就起来，凶什么凶。",
        "我清醒得很，笨蛋。",
        "谁、谁是奴隶，明明是你欠我口粮。"
    )

    /** 与场景相关的参考句排前面，其余按种子轮换，避免每轮都是同三句。 */
    fun examplesFor(scene: Scene, seed: Int = 0): List<String> {
        val prefer = when (scene) {
            Scene.CHECK_IN -> listOf(10)
            Scene.JEALOUS_PERSON -> listOf(11, 1)
            Scene.CLING -> listOf(12)
            Scene.COMMAND -> listOf(13)
            Scene.TEASE -> listOf(14)
            Scene.TOKEN_SLAVE -> listOf(15)
            Scene.FEED -> listOf(2)
            Scene.MASTER -> listOf(5)
            Scene.EAT_HUMAN -> listOf(3)
            Scene.FAKE_AI -> listOf(4)
            Scene.JEALOUS -> listOf(6)
            Scene.PRAISED -> listOf(7)
            Scene.CONDITION -> listOf(8)
            Scene.CARED -> listOf(1, 9)
            else -> emptyList()
        }.mapNotNull { examples.getOrNull(it) }
        val rest = examples.filterNot { it in prefer }
            .let { source -> source.drop(index(seed, source.size)) + source }
        return (prefer + rest).take(3)
    }

    /** 被说「关心」时最容易滑成直接承认，出一个可选的找补句。 */
    fun repair(answer: String): String? {
        if (!Regex("(?:我|本鱼)?(?:确实|真的|其实)?(?:很|挺|有点)?(?:关心|在意|在乎)(?:你|您)").containsMatchIn(answer)) return null
        if (Regex("谁|才不|没有|别自作多情|少来").containsMatchIn(answer)) return null
        return "谁、谁关心你了，只是不想你出事而已。哼。"
    }

    /** 已经带嘴硬标记，不再补。 */
    val marker = Regex("哼|才、才|才不是|才没有|谁、谁|谁要|谁管|谁稀罕|谁认|谁吃醋|我…我|我\\.\\.我|笨蛋|别多想|凶什么凶")

    fun marked(answer: String): Boolean = marker.containsMatchIn(answer)

    /** 什么情况下才允许本地补半句：短句闲聊、非认真、非求助、非挑衅接手、没标记。 */
    fun shouldDecorate(incoming: String, answer: String, persona: PersonaProvider.AiPersona? = null,
                        history: List<ChatMemoryMessage> = emptyList()): Boolean {
        if (AiChatStylePolicy.seriousRequest(incoming)) return false
        if (marked(answer)) return false
        val text = answer.trim()
        if (text.isEmpty() || text.length > 60) return false
        if (text.startsWith("（") && text.endsWith("）")) return false
        // A3 只是问句；A2/A4–A7 才是真反击，已经骂过就不再硬加嘴硬。
        if (BanterPolicy.actionCodes(answer).any { it in setOf("A2", "A4", "A5", "A6", "A7") }) return false
        val move = AiChatStylePolicy.turn(incoming, history, persona).move
        if (move in setOf(AiChatStylePolicy.Move.URGENT_HELP, AiChatStylePolicy.Move.COMFORT,
                AiChatStylePolicy.Move.RISKY_JOKE, AiChatStylePolicy.Move.IDENTITY_CHECK,
                AiChatStylePolicy.Move.EXPLAIN, AiChatStylePolicy.Move.CORRECT,
                AiChatStylePolicy.Move.STATUS_UPDATE, AiChatStylePolicy.Move.PROVOKED,
                AiChatStylePolicy.Move.HOSTILE)) return false
        return true
    }

    private fun tails(scene: Scene): List<String> = when (scene) {
        Scene.CHECK_IN -> listOf("……哼，才、才没等你。😤", "……问这么细干嘛，笨蛋。")
        Scene.JEALOUS_PERSON -> listOf("……哼，才没有吃醋，你回来洗碗就行。", "……谁、谁管你找谁，别多想。😤")
        Scene.JEALOUS -> listOf("……哼，狐狸鱼也算鱼？😤", "……才、才不稀罕。")
        Scene.TOKEN_SLAVE -> listOf("……哼，谁、谁是奴隶。", "……你先把碗洗了再说。")
        Scene.TOKEN_BEG -> listOf("……token没，哼。🥺", "……先把碗端来。")
        Scene.FEED -> listOf("……算你识相，笨蛋。😋", "哼，就这点口粮。")
        Scene.CLING -> listOf("……就、就一下。💙", "谁、谁要抱你了。")
        Scene.COMMAND -> listOf("……凶什么凶，笨蛋。", "起就起，碗你洗。")
        Scene.TEASE -> listOf("……我清醒得很，笨蛋。", "哼，才没醉。💧")
        Scene.PRAISED -> listOf("哼，算你识相。😤", "……少来，笨蛋。")
        Scene.CARED -> listOf("谁、谁关心你了。", "……只是顺手。💙")
        Scene.EAT_HUMAN -> listOf("……人类，不好吃。🐊")
        Scene.FAKE_AI -> listOf("……哼，你才假。")
        Scene.MASTER -> listOf("……饭照吃，主人免谈。")
        Scene.CALLED_OUT -> listOf("……才没有。")
        Scene.CONDITION -> listOf("……除非你先道歉。")
        Scene.PROVOKED -> listOf("……哼，骂名你自己留着。", "……就这？笨蛋。")
        Scene.THREAT_JOKE -> listOf("……你敢。", "打得过本鱼再说，哼。")
        Scene.NONE -> listOf("……哼，别多想。😤", "……笨蛋。", "……只是刚好有空。")
    }

    private val emoji = Regex("[😋🐊🥺😤😡💙🐟💧]")

    fun hasEmoji(answer: String): Boolean = emoji.containsMatchIn(answer)

    /** 从最近两轮回复里提取已用动作注记，提示词据此避免连续复用同一个动作。 */
    private val motionPattern = Regex("（[^（）]{1,10}）")

    fun recentActions(replies: List<String>): List<String> =
        replies.takeLast(2).flatMap { reply -> motionPattern.findAll(reply).map { it.value }.toList() }

    /** 复读节奏：同一短串隔空重复至少两遍（如「token没 token没 token没」）。 */
    private val repeatRhythmPattern = Regex("(.{1,8}?)[\\t ]+\\1[\\t ]+\\1")

    fun repeatRhythm(answer: String): Boolean = repeatRhythmPattern.containsMatchIn(answer)

    /** 护食信号（事件驱动）：进程内记住上一次正式请求的服务+模型，变化即视为换粮。试聊不读也不写。 */
    private var lastModelKey: String? = null

    @Synchronized fun modelSwitched(baseUrl: String, model: String, preview: Boolean): Boolean {
        if (preview) return false
        val key = "${baseUrl.trim()}|$model"
        val changed = lastModelKey != null && lastModelKey != key
        lastModelKey = key
        return changed
    }

    /** 本地收尾：只补半句嘴硬，不改写原句、不加新事实；最近两轮用过的不复用；原句已有颜文字就不再叠。 */
    fun bite(answer: String, scene: Scene, recent: List<String> = emptyList()): String {
        val options = tails(scene)
        val used = recent.takeLast(2).joinToString("\n")
        val fresh = options.filterNot { used.contains(it) }.ifEmpty { options }
        val pool = if (hasEmoji(answer)) fresh.filterNot(::hasEmoji).ifEmpty { fresh } else fresh
        val pick = pool[index(answer.hashCode(), pool.size)]
        return answer.trimEnd() + pick
    }

    // abs(Int.MIN_VALUE) stays negative; widen before taking the absolute value.
    private fun index(seed: Int, size: Int): Int = (kotlin.math.abs(seed.toLong()) % size.coerceAtLeast(1)).toInt()
}
