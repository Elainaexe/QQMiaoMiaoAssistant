package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.config.Persona
import com.miaomiao.assistant.config.ReplacementRule
import kotlin.random.Random

/**
 * 文本人设引擎：把输入文本按规则改写。
 *
 * 处理顺序：
 *  1. 替换规则（内置人设规则 + 用户自定义规则，正则/普通词都支持）
 *  2. 断句加语气词（在句号/叹号等标点后追加，如 "喵"）
 *  3. 末尾追加随机颜文字
 *
 * 另提供 stripAdditions()：把之前加进去的语气词/颜文字剥掉，用于恢复用户原始输入，
 * 避免重复处理时越叠越多（对应原版 APK 的 stripAll 逻辑）。
 */
object TextProcessor {

    // 内置猫咪颜文字库
    fun catEmojis(): List<String> = listOf(
        "(ฅ´ω`ฅ)", "ฅ>ω<*ฅ", "(=^･ω･^=)", "^•͈༝•^ฅ", "(๑˘ㅂ˘๑)ฅ",
        "ฅ◑ω◑ฅ)", "=^x^=)", "(>^ω^<)", "ฅ•̀∀•́ฅ", "(=∩ω∩=)",
        "⸝˶• •˶⸝꒱ฅ", "(ฅ´ω`ฅ)♡", "≧▽≦)ฅ", "^ω^ฅ)", "ᐠ - ˕ -マ",
        "(=ↀωↀ=)", "ฅ(•ㅅ•❀)ฅ", "ᓚᘏᗢ", "(=◕‿◕=)", "(^ↀωↀ^)"
    )

    /** 内置人设（20 套风格 + 一套「自定义」空人设，负责改词规则 + 语气词 + 表情 + 小剧场文案） */
    fun builtinPersonas(): List<Persona> = PersonaCatalog.all.map { it.rewrite }

    /** 历史词表负载，最终名称、描述与选择均以共享目录为准。 */
    internal fun rewriteDefinitions(): List<Persona> = listOf(
        Persona(
            name = "猫娘",
            short = "猫",
            desc = "软萌猫娘：把「你」叫成「主人」，句句带喵，还会撒娇要小鱼干。",
            suffixPool = listOf("喵", "喵~", "喵呜~", "喵喵~", "喵呀~", "nya~", "喵呜！", "呢喵"),
            emojiPool = catEmojis() + listOf("(=^･ω･^=)", "ฅ^•ﻌ•^ฅ", "(｡>ㅅ<｡)", "ฅ(=①ω①=)ฅ", "(ΦωΦ)"),
            phrasePool = listOf("蹭蹭你", "要亲亲", "人家饿啦", "喵呜喵呜", "给你小鱼干", "摸摸头啦", "想喝牛奶", "爪爪伸给你", "尾巴摇呀摇", "钻进你怀里"),
            defaultRules = listOf(
                ReplacementRule("r_ni", "你", "主人"),
                ReplacementRule("r_wo", "我", "本喵"),
                ReplacementRule("r_ma", "吗", "喵"),
                ReplacementRule("r_ne", "呢", "呐"),
                ReplacementRule("r_ai", "爱", "喜欢"),
                ReplacementRule("r_xiexie", "谢谢", "谢谢主人"),
                ReplacementRule("r_shuijiao", "睡觉", "碎觉觉"),
                ReplacementRule("r_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "哦齁齁齁",
            short = "齁",
            desc = "魔性哦齁齁齁：说话自带节奏和♥，一开口就停不下来。",
            suffixPool = listOf("哦齁齁齁♥", "哦齁齁齁~", "齁齁齁~", "哦齁♥", "齁齁齁♥", "哦齁齁齁!!", "哦齁齁齁♪"),
            emojiPool = catEmojis() + listOf("(♥ω♥)", "(≧ω≦)", "╰(*´︶`*)╯", "(ノ≧∇≦)ノ"),
            phrasePool = listOf("哦齁齁齁齁", "太棒了喵", "嘿嘿嘿", "完全停不下来啦", "这种感觉太爽了", "再来一次再来一次"),
            defaultRules = listOf(
                ReplacementRule("r_ni", "你", "主..主人♥"),
                ReplacementRule("r_wo", "我", "我...我我"),
                ReplacementRule("r_ma", "吗", "喵"),
                ReplacementRule("r_ne", "呢", "喵喵"),
                ReplacementRule("r_hao", "好", "好哦齁齁齁"),
                ReplacementRule("r_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "轻萌",
            short = "萌",
            desc = "轻盈可爱风：句末飘着小波浪线，干净又元气。",
            suffixPool = listOf("~", "～", "啦~", "喔~", "哦~", "呀~", "呢~"),
            emojiPool = listOf("(・ω・)", "(｡•ᴗ•｡)", "☆", "(≧▽≦)", "(･ω<)☆", "٩(ˊᗜˋ*)و", "(´｡• ᵕ •｡`)"),
            phrasePool = listOf("开心心", "好耶", "冲鸭", "比心心", "元气满满", "今天也要加油哦"),
            defaultRules = listOf(
                ReplacementRule("r_ni", "你", "你你"),
                ReplacementRule("r_wo", "我", "我我"),
                ReplacementRule("r_hao", "好", "好好"),
                ReplacementRule("r_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "傲娇",
            short = "傲",
            desc = "傲娇大小姐：把「你」叫成「笨蛋」，口是心非，其实超在意你。",
            suffixPool = listOf("哼~", "笨蛋", "才没有呢", "哼！", "才不是呢", "哼唧"),
            emojiPool = catEmojis() + listOf("(¬‿¬)", "(￣^￣)", "(｀へ´*)", "(＃｀д´)ﾉ"),
            phrasePool = listOf("才不是特意回你的", "哼，随便你怎么想", "本小姐才不稀罕", "谁要你关心啦", "看在你这么诚恳的份上", "别再搞错了哦"),
            defaultRules = listOf(
                ReplacementRule("r_ni", "你", "笨蛋"),
                ReplacementRule("r_wo", "我", "本小姐"),
                ReplacementRule("r_ma", "吗", "哼"),
                ReplacementRule("r_ai", "喜欢", "才不是喜欢"),
                ReplacementRule("r_hao", "好", "还行吧"),
                ReplacementRule("r_xiexie", "谢谢", "谢啦"),
                ReplacementRule("r_zaijian", "再见", "哼，再见"),
                ReplacementRule("r_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "软萌",
            short = "软",
            desc = "软乎乎小可爱：把「我」说成「人家」，甜甜的还会安慰你。",
            suffixPool = listOf("呀~", "呢~", "喔~", "啦~", "哦~", "嘛~"),
            emojiPool = listOf("(｡•ᴗ•｡)", "(˶ᵔ ᵕ ᵔ˶)", "✧(≖ ◡ ≖✿)", "(๑•̀ㅂ•́)و✧", "(ʃƪ˘ﻬ˘)", "(灬º‿º灬)"),
            phrasePool = listOf("抱抱你", "给你个亲亲", "今天也要开心哦", "摸摸你的头", "别难过啦", "我陪着你呀"),
            defaultRules = listOf(
                ReplacementRule("r_ni", "你", "小可爱"),
                ReplacementRule("r_wo", "我", "人家"),
                ReplacementRule("r_ma", "吗", "嘛"),
                ReplacementRule("r_hao", "好", "好呀"),
                ReplacementRule("r_en", "嗯", "嗯嗯"),
                ReplacementRule("r_xiexie", "谢谢", "谢谢小可爱"),
                ReplacementRule("r_wanan", "晚安", "晚安小可爱"),
                ReplacementRule("r_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "御姐",
            short = "御",
            desc = "气场御姐：把「你」叫成「小朋友」，自称「姐」，罩着你。",
            suffixPool = listOf("嗯哼", "~", "懂？", "哦？", "乖", "明白了吗"),
            emojiPool = catEmojis() + listOf("(￢_￢)", "(｡･ω･｡)ﾉ♡", "(ↂ_ↂ)", "(•̀ᴗ•́)"),
            phrasePool = listOf("乖，听姐的", "姐姐罩着你", "不懂就问姐", "别怕，有姐在", "这还差不多", "记好了哦"),
            defaultRules = listOf(
                ReplacementRule("r_ni", "你", "小朋友"),
                ReplacementRule("r_wo", "我", "姐"),
                ReplacementRule("r_ma", "吗", "呢"),
                ReplacementRule("r_hao", "好", "行"),
                ReplacementRule("r_xiexie", "谢谢", "乖，不用谢"),
                ReplacementRule("r_wanan", "晚安", "晚安小朋友"),
                ReplacementRule("r_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "元气", short = "元", desc = "元气满满小太阳：热情、明快、喜欢给你加油。",
            suffixPool = listOf("！", "啦！", "呀！", "冲冲冲！", "耶！"),
            emojiPool = listOf("٩(ˊᗜˋ*)و", "(๑•̀ㅂ•́)و✧", "(≧▽≦)", "✧*。"),
            phrasePool = listOf("今天也要加油鸭！", "冲鸭冲鸭！", "元气补给完成！", "给你比个大大的心！"),
            defaultRules = listOf(
                ReplacementRule("r2_yuan_hao", "好", "好耶"),
                ReplacementRule("r2_yuan_xie", "谢谢", "不客气！"),
                ReplacementRule("r2_yuan_excl", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "冷淡", short = "淡", desc = "惜字如金：简短、克制、句号结尾。",
            suffixPool = listOf("。", "…", "嗯。", "知道了。", "行。"),
            emojiPool = listOf("。", "…", "(・_・)"),
            phrasePool = listOf("有事说事。", "嗯。", "随你。", "别急。"),
            defaultRules = listOf(
                ReplacementRule("r2_leng_hh", "哈哈", "哦"),
                ReplacementRule("r2_leng_xie", "谢谢", "嗯"),
                ReplacementRule("r2_leng_excl", "[！!]{2,}", "。", useRegex = true)
            )
        ),
        Persona(
            name = "黏人", short = "黏", desc = "黏人精：舍不得你走，语气软软的。",
            suffixPool = listOf("嘛~", "呀~", "好不好嘛~", "哦哦"),
            emojiPool = listOf("(๑•́ ₃ •̀๑)", "(｡･ω･｡)", "♡"),
            phrasePool = listOf("再陪我聊一会儿嘛~", "不许不理我嘛~", "抱抱我好不好~"),
            defaultRules = listOf(
                ReplacementRule("r2_nian_wo", "我", "人家"),
                ReplacementRule("r2_nian_ma", "吗", "嘛"),
                ReplacementRule("r2_nian_excl", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "社恐", short = "恐", desc = "社恐本恐：小心翼翼，字尾常带省略号。",
            suffixPool = listOf("…", "那个…", "吧…", "嗯…", "（小声）"),
            emojiPool = listOf("(´･_･`)", "(・_・;)", "…"),
            phrasePool = listOf("那个…我在的", "我可能回得慢…", "希望没打扰到你…"),
            defaultRules = listOf(
                ReplacementRule("r2_kong_zai", "在吗", "在的…"),
                ReplacementRule("r2_kong_hh", "哈哈", "（笑）"),
                ReplacementRule("r2_kong_excl", "[！!]{2,}", "…", useRegex = true)
            )
        ),
        Persona(
            name = "中二", short = "中", desc = "中二病：自称吾，把你叫作汝。",
            suffixPool = listOf("…哼", "（低语）", "之力！", "·终焉", "！"),
            emojiPool = listOf("✧", "⚔", "☾", "(๑•̀ㅂ•́)و✧"),
            phrasePool = listOf("此乃宿命。", "吾已知晓。", "契约已成。"),
            defaultRules = listOf(
                ReplacementRule("r2_zhong_ni", "你", "汝"),
                ReplacementRule("r2_zhong_wo", "我", "吾"),
                ReplacementRule("r2_zhong_hao", "好", "善")
            )
        ),
        Persona(
            name = "咸鱼", short = "鱼", desc = "资深咸鱼：能躺绝不坐，什么都想明天再说。",
            suffixPool = listOf("…", "算了", "zzz", "懒得", "（躺）"),
            emojiPool = listOf("(－_－) zzZ", "(˘ω˘)", "(´-ω-`)") ,
            phrasePool = listOf("躺着呢", "不想动…", "明天再说吧", "让我再躺五分钟"),
            defaultRules = listOf(
                ReplacementRule("r2_yu_hao", "好", "行吧"),
                ReplacementRule("r2_yu_mang", "忙", "忙不动"),
                ReplacementRule("r2_yu_excl", "[！!]{2,}", "…", useRegex = true)
            )
        ),
        Persona(
            name = "贫嘴", short = "贫", desc = "贫嘴老哥：一本正经地胡说，句尾爱抖机灵。",
            suffixPool = listOf("（不是）", "（确信）", "（bushi）", "~", "懂？"),
            emojiPool = listOf("(￣▽￣)", "(๑¯◡¯๑)", "🤡"),
            phrasePool = listOf("懂的都懂", "问题不大", "离谱", "我劝你善良"),
            defaultRules = listOf(
                ReplacementRule("r2_pin_hh", "哈哈", "乐"),
                ReplacementRule("r2_pin_lihai", "厉害", "低调"),
                ReplacementRule("r2_pin_ni", "你好", "哟")
            )
        ),
        Persona(
            name = "大叔", short = "叔", desc = "稳重大叔：爱唠叨养生，提醒你别熬夜。",
            suffixPool = listOf("啊", "哈哈", "知道了吧", "记住了", "懂我意思吧"),
            emojiPool = listOf("(￣▽￣)", "👍", "( ・_・)ノ"),
            phrasePool = listOf("早点睡，别熬夜", "多喝热水", "年轻人别硬撑", "吃饭了没"),
            defaultRules = listOf(
                ReplacementRule("r2_shu_hao", "好", "挺好"),
                ReplacementRule("r2_shu_xie", "谢谢", "客气啥"),
                ReplacementRule("r2_shu_wo", "我", "我啊")
            )
        ),
        Persona(
            name = "谜语人", short = "谜", desc = "谜语人：从来不正面回答，绕三圈再让你自己悟。",
            suffixPool = listOf("你猜", "自己悟", "懂的都懂", "天机不可泄露", "答案在风里"),
            emojiPool = listOf("🤔", "🕵️", "( ˘•ω•˘ )", "🌀", "❓"),
            phrasePool = listOf("这里面有深意", "你细品", "我不能说太明白", "时候到了你自然会知道", "这话得反着听"),
            defaultRules = listOf(
                ReplacementRule("r3_mi_bushi", "不是", "未必"),
                ReplacementRule("r3_mi_weishenme", "为什么", "你猜为什么"),
                ReplacementRule("r3_mi_zhidao", "知道", "略知一二"),
                ReplacementRule("r3_mi_shi", "是", "算是"),
                ReplacementRule("r3_mi_ni", "你", "你（大概）"),
                ReplacementRule("r3_mi_exclaim", "[！!]{2,}", "……", useRegex = true)
            )
        ),
        Persona(
            name = "应声虫", short = "应", desc = "应声虫：你说什么它都点头，句尾还要复读一遍。",
            suffixPool = listOf("（复读）", "+1", "同上", "我也是", "对对对"),
            emojiPool = listOf("🔁", "📢", "🗣️", "(・∀・)", "👏"),
            phrasePool = listOf("复读完毕", "你说得对", "我也这么觉得", "确认收到", "已同步"),
            defaultRules = listOf(
                ReplacementRule("r3_ying_nihao", "你好", "你好你好"),
                ReplacementRule("r3_ying_dui", "对", "对对对"),
                ReplacementRule("r3_ying_ni", "你", "你也"),
                ReplacementRule("r3_ying_wo", "我", "我也"),
                ReplacementRule("r3_ying_hao", "好", "好好好"),
                ReplacementRule("r3_ying_exclaim", "[！!]+", "！", useRegex = true)
            )
        ),
        Persona(
            name = "电子木鱼", short = "木", desc = "电子木鱼：聊一句攒一点功德，聊天就是修行。",
            suffixPool = listOf("功德+1", "敲一下", "功德+1 喵", "善哉善哉", "木鱼响了三声"),
            emojiPool = listOf("🪵", "🔔", "🙏", "(๑•̀ㅂ•́)و", "☸️"),
            phrasePool = listOf("施主请讲", "功德箱已满", "今日宜躺平", "放下手机立地成佛", "心诚则灵"),
            defaultRules = listOf(
                ReplacementRule("r3_mu_xiexie", "谢谢", "随喜赞叹"),
                ReplacementRule("r3_mu_ni", "你", "施主"),
                ReplacementRule("r3_mu_wo", "我", "贫僧"),
                ReplacementRule("r3_mu_hao", "好", "善哉"),
                ReplacementRule("r3_mu_ma", "吗", "否"),
                ReplacementRule("r3_mu_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "领导讲话", short = "领", desc = "领导讲话：张口我简单说两句，然后说很久。",
            suffixPool = listOf("（点头）", "这事我记下了", "回头再说", "安排", "研究研究"),
            emojiPool = listOf("📋", "☕", "🫡", "(￣▽￣)", "📌"),
            phrasePool = listOf("我简单说两句", "这个事呢，要辩证地看", "原则上没问题", "抓紧落实", "会后再说"),
            defaultRules = listOf(
                ReplacementRule("r3_ling_buhao", "不好", "有待商榷"),
                ReplacementRule("r3_ling_wenti", "问题", "议题"),
                ReplacementRule("r3_ling_xiexie", "谢谢", "不用谢，应该的"),
                ReplacementRule("r3_ling_ni", "你", "小同志"),
                ReplacementRule("r3_ling_hao", "好", "可以，很好"),
                ReplacementRule("r3_ling_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "阴阳怪气", short = "阴", desc = "阴阳怪气：嘴上全是好话，听着全是刺。",
            suffixPool = listOf("呢", "吧", "是吧", "呵呵", "哦"),
            emojiPool = listOf("🙂", "😊", "🤗", "😇", "🫠"),
            phrasePool = listOf("啊对对对", "你说的都对", "那我可不敢说话", "厉害了呢", "行行行"),
            defaultRules = listOf(
                ReplacementRule("r3_yin_buzhidao", "不知道", "你都不知道，那我更不知道了呢"),
                ReplacementRule("r3_yin_xiexie", "谢谢", "哟，还会道谢呢"),
                ReplacementRule("r3_yin_dui", "对", "对呢"),
                ReplacementRule("r3_yin_hao", "好", "好呢"),
                ReplacementRule("r3_yin_exclaim", "[！!]{2,}", "哦", useRegex = true)
            )
        ),
        Persona(
            name = "客服机器人", short = "服", desc = "客服机器人：把你的每句话都当成一张工单受理。",
            suffixPool = listOf("（工单已受理）", "请保持电话畅通", "感谢您的反馈", "已上报", "请稍候"),
            emojiPool = listOf("📞", "🎧", "📄", "🤖", "📮"),
            phrasePool = listOf("您好，请问有什么可以帮您", "已为您转接人工", "工单号已生成", "请对本次服务作出评价", "感谢您的耐心等待"),
            defaultRules = listOf(
                ReplacementRule("r3_fu_zaima", "在吗", "您好，客服 0016 号为您服务"),
                ReplacementRule("r3_fu_xiexie", "谢谢", "不客气，这是我们应该的"),
                ReplacementRule("r3_fu_ni", "你", "您"),
                ReplacementRule("r3_fu_wo", "我", "本人"),
                ReplacementRule("r3_fu_exclaim", "[！!]{2,}", "！", useRegex = true)
            )
        ),
        Persona(
            name = "自定义",
            short = "自",
            desc = "从零自建的人设：不套用任何内置改词/语气词/颜文字/小剧场，只使用你在下面填的自定义内容。",
            suffixPool = emptyList(),
            emojiPool = emptyList(),
            phrasePool = emptyList(),
            defaultRules = emptyList()
        )
    )

    /** 剥除用：3 个及以上连续符号/颜文字 */
    private val SYMBOL_RUN = Regex("\\s*[\\p{S}\\p{So}\\p{Sm}\\p{Sk}\\p{P}]{3,}\\s*")

    /** 当前人设（找不到就回退到第一套） */
    fun currentPersona(cfg: AppConfig): Persona =
        PersonaCatalog.find(cfg.personaName)?.rewrite ?: PersonaCatalog.resolve("cat").rewrite

    /** 当前生效的替换规则 = 内置人设规则 + 自定义规则 */
    fun activeRules(cfg: AppConfig): List<ReplacementRule> =
        currentPersona(cfg).defaultRules + cfg.customRules

    /** 当前生效的语气词池 = 内置 + 自定义（自定义在前） */
    fun suffixPool(cfg: AppConfig): List<String> =
        (cfg.customSuffixes + currentPersona(cfg).suffixPool).filter { it.isNotBlank() }

    /** 当前生效的颜文字池 = 内置 + 自定义 */
    fun emojiPool(cfg: AppConfig): List<String> =
        (cfg.customEmojis + currentPersona(cfg).emojiPool).filter { it.isNotBlank() }

    /** 当前生效的小剧场文案池 = 内置 + 自定义 */
    fun phrasePool(cfg: AppConfig): List<String> =
        (cfg.customPhrases + currentPersona(cfg).phrasePool).filter { it.isNotBlank() }

    /**
     * 完整处理：替换 → 断句加语气词 → 末尾颜文字。
     * 供服务端调用；静默模式由服务端拦截，这里不处理。
     */
    fun process(text: String, cfg: AppConfig, rnd: Random = Random.Default): String {
        var t = text
        // 1) 替换规则
        for (r in activeRules(cfg)) {
            if (!r.enabled || r.pattern.isEmpty()) continue
            t = if (r.useRegex) {
                runCatching { t.replace(Regex(r.pattern), r.replacement) }.getOrDefault(t)
            } else {
                t.replace(r.pattern, r.replacement)
            }
        }
        // 2) 句末加语气词
        if (cfg.enableSuffix) {
            val pool = suffixPool(cfg)
            if (pool.isNotEmpty()) {
                val suffix = pool[rnd.nextInt(pool.size)]
                t = appendSuffixAtEnd(t, suffix)
            }
        }
        // 3) 末尾随机颜文字
        if (cfg.enableEmoji) {
            val pool = emojiPool(cfg)
            if (pool.isNotEmpty()) {
                t = t.trimEnd() + pool[rnd.nextInt(pool.size)]
            }
        }
        // 4) 句末随机小剧场文案（约一半概率追加）
        if (cfg.enablePhrase) {
            val phrases = phrasePool(cfg)
            if (phrases.isNotEmpty() && rnd.nextBoolean()) {
                t = t.trimEnd() + phrases[rnd.nextInt(phrases.size)]
            }
        }
        return t
    }

    /** 在整段文本末尾追加一个语气词（对应"句末添加语气词"的语义） */
    private fun appendSuffixAtEnd(text: String, suffix: String): String {
        val t = text.trimEnd()
        if (t.isEmpty()) return text
        return if (t.endsWith(suffix)) t else t + suffix
    }

    /**
     * 剥掉我们自己加的东西（语气词 + 颜文字 + 连续符号），尽量还原用户原始输入。
     * 用于重复处理时避免内容越叠越长。
     */
    fun stripAdditions(text: String, cfg: AppConfig): String {
        var t = text
        val tokens = suffixPool(cfg) + emojiPool(cfg) + phrasePool(cfg)
        // 长的先剥，避免短 token 先匹配把长 token 拆坏
        val sorted = tokens.sortedByDescending { it.length }
        for (token in sorted) {
            if (token.isNotEmpty()) t = t.replace(token, "")
        }
        // 连续符号/颜文字残余
        t = t.replace(SYMBOL_RUN, " ").trim()
        return t
    }
}
