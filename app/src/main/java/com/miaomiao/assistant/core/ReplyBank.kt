package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.config.MatchMode
import com.miaomiao.assistant.config.ReplyRule

/**
 * 内置自动回复语料库：按主题分成多套，作为「种子」首次启动时自动写入用户的回复规则列表，
 * 之后在设置页「回复规则」弹窗里逐条开关 / 编辑 / 删除，与自定义规则统一管理。
 *
 * 注意：这里放的是直接发出去的成品文案（自动回复不再过文本人设引擎），所以自带卖萌语气。
 */
object ReplyBank {

    /** 全部内置规则（多套主题合并，越靠前优先级越高） */
    fun builtinReplyRules(): List<ReplyRule> =
        safetyFirst + greeting + greeting2 + daily + mood + food + study + cute + extra

    /**
     * 首次启动时把内置语料写进用户的回复规则列表（放在已有自定义规则之前，且只做一次）。
     * 之后用户即可在「回复规则」弹窗里逐条开关 / 编辑 / 删除。
     */
    private const val BANK_VERSION = 2

    @Synchronized
    fun seedReplyRules(cfg: AppConfig) {
        val existing = cfg.replyRules
        if (cfg.replyRulesSeeded && cfg.builtinBankVersion >= BANK_VERSION) return
        val existingIds = existing.mapTo(HashSet()) { it.id }
        val missing = builtinReplyRules().filter { it.id !in existingIds }
        cfg.replyRules = missing + existing
        cfg.replyRulesSeeded = true
        cfg.builtinBankVersion = BANK_VERSION
    }

    private fun rule(id: String, keywords: List<String>, replies: List<String>): ReplyRule =
        ReplyRule(id, keywords, replies, enabled = true, mode = MatchMode.CONTAINS)

    private val safetyFirst = listOf(
        rule("b2_safe_money", listOf("借钱", "转账", "汇款", "红包", "验证码", "贷款", "刷单", "中奖"),
            listOf("这种事我不掺和哈，你找本人聊比较好～", "涉及这些的我都不参与哦～")),
        rule("b2_safe_robot", listOf("是机器人", "自动回复", "复读机"),
            listOf("在忙，晚点回你～", "在的，就是手上有点事～"))
    )

    private val extra = listOf(
        rule("b2_noon", listOf("中午好", "午安"), listOf("中午好呀～", "午安，记得午休一下哦～")),
        rule("b2_afternoon", listOf("下午好"), listOf("下午好呀～", "下午茶时间到～")),
        rule("b2_evening", listOf("晚上好"), listOf("晚上好呀，今天累不累呀～", "晚上好～")),
        rule("b2_meal", listOf("吃饭了吗", "吃了吗", "吃饭没", "吃了没"), listOf("吃啦～你吃了没", "正准备吃呢～")),
        rule("b2_where", listOf("你在哪", "在哪里", "到家了吗"), listOf("在这儿呢～", "快到了，怎么啦～")),
        rule("b2_call", listOf("想聊天", "聊聊天", "陪我"), listOf("好呀，想聊什么～", "来呀，我听着呢～"))
    )

    // —— 第一套：问候寒暄 ——
    private val greeting = listOf(
        rule(
            "b_greet_hi",
            listOf("你好", "嗨", "哈喽", "hello"),
            listOf("你好呀喵~", "嗨嗨～", "你好呀，在忙什么呀～")
        ),
        rule(
            "b_greet_morning",
            listOf("早安", "早上好", "早呀", "早安呀"),
            listOf("早安呀～今天也要元气满满哦～", "早安喵～", "早上好，今天也要开开心心～")
        ),
        rule(
            "b_greet_here",
            listOf("在吗", "在不在", "在么", "有人吗"),
            listOf("在呢在呢～", "在呀，怎么啦～", "一直都在哦～")
        ),
        rule(
            "b_greet_doing",
            listOf("在干嘛", "在干啥", "干嘛", "干啥"),
            listOf("在想你呀～", "发呆中～", "等你找我呀～")
        )
    )

    // —— 第二套：告别 / 晚安 ——
    private val greeting2 = listOf(
        rule(
            "b_greet_night",
            listOf("晚安", "睡了", "睡觉", "碎觉", "睡了没"),
            listOf("晚安啦～好梦哦～", "晚安，要梦到我哦～", "快睡吧，乖～")
        ),
        rule(
            "b_greet_bye",
            listOf("再见", "拜拜", "拜拜啦", "886", "88"),
            listOf("拜拜～下次再聊哦～", "拜拜，快点回来哦～")
        )
    )

    // —— 第三套：日常闲聊 / 互动 ——
    private val daily = listOf(
        rule(
            "b_daily_miss",
            listOf("想你", "想你了", "好想你"),
            listOf("我也想你啦～", "想我就来找我呀～")
        ),
        rule(
            "b_daily_like",
            listOf("喜欢你", "好喜欢你", "爱你", "喜欢"),
            listOf("我也喜欢你呀～", "嘿嘿，被你发现啦～", "啾咪～")
        ),
        rule(
            "b_daily_praise",
            listOf("可爱", "好看", "漂亮", "好帅", "真帅", "帅"),
            listOf("谢谢夸奖～", "你才是最好看的～")
        ),
        rule(
            "b_daily_awesome",
            listOf("厉害", "牛逼", "真棒", "好强", "六六六", "666"),
            listOf("嘿嘿，一般般啦～", "低调低调～")
        ),
        rule(
            "b_daily_thanks",
            listOf("谢谢", "感谢", "多谢"),
            listOf("不客气呀～", "小事一桩～")
        ),
        rule(
            "b_daily_sorry",
            listOf("对不起", "抱歉", "不好意思", "原谅我"),
            listOf("没关系啦～", "别放在心上～")
        ),
        rule(
            "b_daily_ok",
            listOf("好的", "好哒", "嗯嗯", "收到", "好滴"),
            listOf("好哒～", "嗯嗯，听你的～")
        ),
        rule(
            "b_daily_hug",
            listOf("抱抱", "摸摸", "贴贴", "亲亲"),
            listOf("蹭蹭你～", "抱紧你～", "啾～")
        )
    )

    // —— 第四套：情绪回应 ——
    private val mood = listOf(
        rule(
            "b_mood_laugh",
            listOf("哈哈", "笑死", "233", "hhhh"),
            listOf("哈哈哈你笑点好低～", "一起笑～")
        ),
        rule(
            "b_mood_sad",
            listOf("难过", "伤心", "不开心", "想哭", "哭了"),
            listOf("别难过啦，抱抱你～", "我陪着你呀～")
        ),
        rule(
            "b_mood_tired",
            listOf("好累", "累死", "好困", "困了", "困死"),
            listOf("那就休息一下呀～", "快去睡一觉吧～")
        ),
        rule(
            "b_mood_angry",
            listOf("生气", "气死", "好烦", "烦死", "无语"),
            listOf("别气啦，我哄你～", "深呼吸，消消气～")
        ),
        rule(
            "b_mood_happy",
            listOf("开心", "高兴", "好爽"),
            listOf("开心就好呀～", "我也替你开心～")
        ),
        rule(
            "b_mood_bored",
            listOf("无聊", "没意思", "好闲"),
            listOf("来聊天呀～", "我给你讲个段子～")
        )
    )

    // —— 第五套：吃吃喝喝 ——
    private val food = listOf(
        rule(
            "b_food_hungry",
            listOf("好饿", "饿了", "吃什么", "吃饭"),
            listOf("我也饿啦，想吃好吃的～", "快去吃饭呀，别饿坏了～")
        ),
        rule(
            "b_food_done",
            listOf("吃完了", "吃了", "吃好了", "吃过了"),
            listOf("吃好喝好呀～", "好吃吗～")
        )
    )

    // —— 第六套：工作 / 学习加油 ——
    private val study = listOf(
        rule(
            "b_study_busy",
            listOf("好忙", "忙死", "加班", "忙死了"),
            listOf("辛苦啦，注意休息～", "忙完记得摸摸鱼哦～")
        ),
        rule(
            "b_study_exam",
            listOf("学习", "考试", "作业", "复习"),
            listOf("加油加油～", "你一定会考好的～")
        )
    )

    // —— 第七套：卖萌补充 ——
    private val cute = listOf(
        rule(
            "b_cute_meow",
            listOf("喵", "猫猫", "猫咪"),
            listOf("喵呜~", "喵喵喵～", "(=^･ω･^=)")
        ),
        rule(
            "b_cute_kawaii",
            listOf("好萌", "萌死", "卡哇伊"),
            listOf("嘿嘿，萌到你啦～", "人家本来就很萌呀～")
        )
    )
}
