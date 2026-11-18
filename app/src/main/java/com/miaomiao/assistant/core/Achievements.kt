package com.miaomiao.assistant.core

import java.util.Locale
import com.miaomiao.assistant.config.ReplyRule

enum class AchievementGroup(val title: String) {
    NEWBIE("初来乍到"),
    TIME("陪伴时长"),
    REPLY("回复功力"),
    CUSTOM("个性定制"),
    GUARD("群聊与守护"),
    HIDDEN("隐藏成就")
}

data class Achievement(
    val id: String,
    val emoji: String,
    val name: String,
    val group: AchievementGroup,
    val hidden: Boolean,
    val condition: String,
    val hint: String,
    val unlockText: String,
    val target: Int = 1
) {
    /** 点亮提示与成就墙共用同一条文案。 */
    fun unlockedMessage(selfName: String): String =
        unlockText.replace("{self}", selfName.ifBlank { "我" })
}

data class AchievementStats(
    val firstOpenAt: Long = 0L,
    val startCount: Int = 0,
    val totalRunMs: Long = 0L,
    val runStartedAt: Long = 0L,
    val lastCheckpointAt: Long = 0L,
    val streakDays: Int = 0,
    val lastActiveDay: Long = -1L,
    val totalReplies: Int = 0,
    val ruleReplies: Int = 0,
    val aiReplies: Int = 0,
    val sessionReplies: Int = 0,
    val burstMax: Int = 0,
    val takeoverCount: Int = 0,
    val selfHealCount: Int = 0,
    val awayStage: Int = 0,
    val nightBlocked: Int = 0,
    val politeReplies: Int = 0,
    val nightVisitor: Boolean = false,
    val personasUsed: Set<String> = emptySet(),
    val pagesVisited: Set<String> = emptySet(),
    val ballTapTimes: List<Long> = emptyList(),
    val namedOnce: Boolean = false,
    val miaoKaomojiSeen: Boolean = false,
    val genshinLaunched: Boolean = false,
    val fromLauncher: Boolean = false,
    val todayKey: Long = -1L,
    val todayReplies: Int = 0,
    val quietDayQualified: Boolean = false
)

data class AchievementInputs(
    val customKaomojiCount: Int = 0,
    val replyRulesCount: Int = 0,
    val whitelistGroups: Int = 0,
    val aiConfigured: Boolean = false,
    val permissionsReady: Boolean = false,
    /** 临时统计：当天已经点亮的成就数，不写入成就存档。 */
    val todayUnlockedCount: Int = 0,
    /** 临时统计：除 all_hidden 自身外已经点亮的隐藏成就数。 */
    val hiddenUnlockedCount: Int = 0,
    /** 用于有时间边界的成就，避免直接读取系统时间导致测试和展示不一致。 */
    val nowMs: Long = 0L
)

data class AchievementProgress(val current: Int, val target: Int)

object AchievementCatalog {
    const val GENSHIN_SECRET_MESSAGE = "这是一个很隐秘的成就喵，无可奉告喵，自己去猜喵。"
    /** 原神隐藏成就第一次点亮时要显示的真实解锁文案。 */
    const val GENSHIN_UNLOCK_MESSAGE = "原神启动!!!!!"

    const val BUILTIN_PERSONA_COUNT = 20
    const val TOTAL_COUNT = 40
    const val HIDDEN_COUNT = 19
    const val HOUR_MS = 60 * 60 * 1000L

    val all: List<Achievement> = listOf(
        Achievement("first_open", "🐾", "喵的一声出现了", AchievementGroup.NEWBIE, false,
            "第一次打开喵喵助手", "", "欢迎回家喵～这里以后就是你的猫窝。"),
        Achievement("first_start", "▶️", "第一次自动运行", AchievementGroup.NEWBIE, false,
            "第一次点「一键启动」", "", "从今天起，你的手指可以歇着了喵。"),
        Achievement("ready", "✅", "权限全通", AchievementGroup.NEWBIE, false,
            "无障碍、通知、电池优化都就绪", "", "该给的都给了，喵可以开工了。"),
        Achievement("named", "🏷️", "有名字的喵", AchievementGroup.NEWBIE, false,
            "改过一次助手昵称", "", "叫我「{self}」，记住了喵。"),

        Achievement("run_1h", "⏱️", "一小时陪聊", AchievementGroup.TIME, false,
            "累计自动运行满 1 小时", "", "一小时了，你还在，我也在。"),
        Achievement("run_8h", "🌙", "一整夜", AchievementGroup.TIME, false,
            "累计自动运行满 8 小时", "", "你睡了，我醒着，替你盯着消息。", 8),
        Achievement("run_50h", "🧱", "五十小时", AchievementGroup.TIME, false,
            "累计自动运行满 50 小时", "", "五十小时，够绕操场好多圈了喵。", 50),
        Achievement("streak_7", "🔥", "一周不断电", AchievementGroup.TIME, false,
            "连续 7 天启动过助手", "", "七天都在，喵已经习惯每天见你了。", 7),

        Achievement("reply_1", "💬", "第一次开口", AchievementGroup.REPLY, false,
            "累计自动回复 1 条", "", "第一句话送出去了喵，有点紧张。"),
        Achievement("reply_50", "🗣️", "顺手了", AchievementGroup.REPLY, false,
            "累计自动回复 50 条", "", "五十条了，手速开始上来了喵。", 50),
        Achievement("reply_500", "⚡", "手速惊人", AchievementGroup.REPLY, false,
            "累计自动回复 500 条", "", "五百条！你确定不是把我挂在群里当客服？", 500),
        Achievement("burst_50", "🚀", "一口气五十条", AchievementGroup.REPLY, false,
            "一次自动运行里回复满 50 条", "", "一口气回五十条，喵有点喘。", 50),
        Achievement("ai_50", "🧠", "AI 上身", AchievementGroup.REPLY, false,
            "AI 生成的回复累计 50 条", "", "五十条都是现想现说的，不是复制粘贴喵。", 50),

        Achievement("ai_ready", "🔑", "会说话的猫", AchievementGroup.CUSTOM, false,
            "配好 AI，并成功发出过 1 条 AI 回复", "", "联网成功，喵开始有自己的想法了。"),
        Achievement("kaomoji_5", "(๑˃̵ᴗ˂̵)", "颜文字收藏家", AchievementGroup.CUSTOM, false,
            "自定义颜文字满 5 条", "", "五个表情，够笑一整晚了喵。", 5),
        Achievement("persona_all", "🎭", "二十面喵", AchievementGroup.CUSTOM, false,
            "20 套内置人设都成功回复过", "", "二十种性格，哪一个才是真的我喵。", BUILTIN_PERSONA_COUNT),
        Achievement("rule_10", "📜", "规则大师", AchievementGroup.CUSTOM, false,
            "自定义回复规则满 10 条", "", "十条规矩，喵都记在心上。", 10),

        Achievement("wl_3", "👥", "群里的喵", AchievementGroup.GUARD, false,
            "AI 群白名单里配了 3 个群", "", "三个群都盯着了，一个都不落。", 3),
        Achievement("polite", "🙇", "只在该说话时说话", AchievementGroup.GUARD, false,
            "在白名单群且被 @ 时成功回复过", "", "被叫到才开口，这是礼貌喵。"),
        Achievement("night_guard", "🛡️", "守夜人", AchievementGroup.GUARD, false,
            "夜间免打扰挡下过至少 1 条消息", "", "半夜的消息我替你压着了，睡吧。"),
        Achievement("give_way_10", "🤝", "让开大师", AchievementGroup.GUARD, false,
            "你操作手机时我让开 10 次", "", "你说话的时候我闭嘴，这是规矩喵。", 10),

        Achievement("from_launcher", "🐾", "猫爪印", AchievementGroup.HIDDEN, true,
            "从桌面快捷入口来看我", "有人从桌面那头来看我。", "老大真的从桌面来看我了喵 🐾"),
        Achievement("pat_10", "👋", "摸头杀", AchievementGroup.HIDDEN, true,
            "10 秒内连点悬浮球 10 次", "点点我，我不疼的。", "喵呜——好舒服，再来一次嘛。", 10),
        Achievement("night_visitor", "🌚", "深夜访客", AchievementGroup.HIDDEN, true,
            "03:00–04:00 之间打开设置页", "三点钟的猫在想什么？", "这么晚还不睡，那我陪你喵。"),
        Achievement("say_miao", "🐱", "喵语十级", AchievementGroup.HIDDEN, true,
            "在自定义颜文字里填过「喵喵喵」", "试着用我的语言说一次话。", "你说的我都懂喵，比我还会说。"),
        Achievement("away_3", "🚪", "离开一下", AchievementGroup.HIDDEN, true,
            "触发过离开提醒彩蛋第一阶段", "你走开的时候，我在数时间。", "才三分钟，就想你了喵。"),
        Achievement("away_20", "⏳", "找了四次", AchievementGroup.HIDDEN, true,
            "离开彩蛋走到第四阶段", "久到我会亲自去找你。", "提醒了四次，终于把你找回来了喵。"),
        Achievement("list_lost", "🧭", "列表考古学家", AchievementGroup.HIDDEN, true,
            "触发过一次列表停滞自愈", "有时候我会在很下面迷路。", "自己爬回顶上来了，没丢下你喵。"),
        Achievement("all_pages", "🏠", "逛遍喵窝", AchievementGroup.HIDDEN, true,
            "所有 8 个设置页都打开过", "每个角落都逛过的人。", "整个猫窝你都走了一遍，熟门熟路喵。", 8),
        Achievement("quiet_day", "🤫", "安静的一天", AchievementGroup.HIDDEN, true,
            "累计自动运行满 24 小时，且今天没有自动回复", "什么都不做，也是一种成就。", "今天风平浪静，什么都没发生喵。"),
        Achievement("wall_lit", "🏮", "满墙灯火", AchievementGroup.HIDDEN, true,
            "点亮 20 个成就", "等灯一盏一盏亮起来。", "一整面墙都亮了，喵好开心。", 20),
        Achievement("genshin_start", "✨", "原神启动！！！！！", AchievementGroup.HIDDEN, true,
            "自动运行时启动原神", GENSHIN_SECRET_MESSAGE, GENSHIN_UNLOCK_MESSAGE),
        Achievement("half_and_half", "🌓", "一半靠想，一半靠背", AchievementGroup.HIDDEN, true,
            "规则回复和 AI 回复各满 50 条", "你听到的话，一半是我背下来的，一半是我现想的。", "背的、想的，现在都归你。", 50),
        Achievement("polite_50", "🙇", "五十次都答应了", AchievementGroup.HIDDEN, true,
            "被 @ 后成功回复 50 次", "被叫到五十次，一次都没落下。", "你叫我，我就应。", 50),
        Achievement("night_guard_100", "🛡️", "替你挡了一百条", AchievementGroup.HIDDEN, true,
            "夜间免打扰挡下 100 条消息", "你睡着的时候，我替你挡了一百次。", "放心睡，这儿有我。", 100),
        Achievement("self_heal_20", "🧭", "摔了二十次都站起来了", AchievementGroup.HIDDEN, true,
            "列表停滞后自愈 20 次", "摔倒了二十次，每次都自己爬起来了。", "坏掉这件事，我没学会。", 20),
        Achievement("give_way_100", "🤝", "让了一百次路", AchievementGroup.HIDDEN, true,
            "用户接管时让开 100 次", "你一来，我就让开，让了一百次。", "你的手比我的快。", 100),
        Achievement("zero_for_week", "🫥", "你也太淡定了", AchievementGroup.HIDDEN, true,
            "首次打开满 7 天，除首次打开外没有点亮其他成就", "装了我一个星期，一颗都没点亮。", "……你是真的不急。"),
        Achievement("five_a_day", "🎉", "今天大丰收", AchievementGroup.HIDDEN, true,
            "同一天新点亮至少 5 个成就", "今天一下子捡到五颗，运气不错喵。", "今天怎么这么热闹。", 5),
        Achievement("all_hidden", "🔐", "你连藏起来的都找到了", AchievementGroup.HIDDEN, true,
            "点亮其他 18 个隐藏成就", "连藏起来的都被你翻出来了。", "好啦，没有秘密了喵。", HIDDEN_COUNT - 1)
    )

    /** 内置语料会被写入同一个规则列表，成就只统计用户自己新增的规则。 */
    fun customReplyRuleCount(rules: List<ReplyRule>): Int = rules.count {
        !it.id.startsWith("b_") && !it.id.startsWith("b2_")
    }

    fun progress(id: String, stats: AchievementStats, inputs: AchievementInputs, unlockedCount: Int): AchievementProgress {
        val current = when (id) {
            "first_open" -> if (stats.firstOpenAt > 0) 1 else 0
            "first_start" -> stats.startCount
            "ready" -> if (inputs.permissionsReady) 1 else 0
            "named" -> if (stats.namedOnce) 1 else 0
            "run_1h" -> (stats.totalRunMs / HOUR_MS).toInt()
            "run_8h" -> (stats.totalRunMs / HOUR_MS).toInt()
            "run_50h" -> (stats.totalRunMs / HOUR_MS).toInt()
            "streak_7" -> stats.streakDays
            "reply_1", "reply_50", "reply_500" -> stats.totalReplies
            "burst_50" -> stats.burstMax
            "ai_50" -> stats.aiReplies
            "ai_ready" -> if (inputs.aiConfigured && stats.aiReplies > 0) 1 else 0
            "kaomoji_5" -> inputs.customKaomojiCount
            "persona_all" -> stats.personasUsed.size
            "rule_10" -> inputs.replyRulesCount
            "wl_3" -> inputs.whitelistGroups
            "polite" -> if (stats.politeReplies > 0) 1 else 0
            "night_guard" -> stats.nightBlocked
            "give_way_10" -> stats.takeoverCount
            "from_launcher" -> if (stats.fromLauncher) 1 else 0
            "pat_10" -> stats.ballTapTimes.size
            "night_visitor" -> if (stats.nightVisitor) 1 else 0
            "say_miao" -> if (stats.miaoKaomojiSeen) 1 else 0
            "away_3" -> if (stats.awayStage >= 1) 1 else 0
            "away_20" -> if (stats.awayStage >= 4) 1 else 0
            "list_lost" -> stats.selfHealCount
            "all_pages" -> stats.pagesVisited.size
            "quiet_day" -> if (stats.quietDayQualified) 1 else 0
            "wall_lit" -> unlockedCount
            "genshin_start" -> if (stats.genshinLaunched) 1 else 0
            "half_and_half" -> minOf(stats.ruleReplies, stats.aiReplies)
            "polite_50" -> stats.politeReplies
            "night_guard_100" -> stats.nightBlocked
            "self_heal_20" -> stats.selfHealCount
            "give_way_100" -> stats.takeoverCount
            "zero_for_week" -> if (
                stats.firstOpenAt > 0L && inputs.nowMs > 0L &&
                    inputs.nowMs - stats.firstOpenAt >= 7 * 24 * HOUR_MS && unlockedCount <= 1
            ) 1 else 0
            "five_a_day" -> inputs.todayUnlockedCount
            "all_hidden" -> inputs.hiddenUnlockedCount
            else -> 0
        }
        val target = all.firstOrNull { it.id == id }?.target ?: 1
        return AchievementProgress(current.coerceAtLeast(0), target)
    }

    fun newlyEligible(
        stats: AchievementStats,
        inputs: AchievementInputs,
        unlockedIds: Set<String>,
        individualStats: Map<String, AchievementStats> = emptyMap()
    ): List<Achievement> {
        val working = unlockedIds.toMutableSet()
        val newly = mutableListOf<Achievement>()
        all.forEach { achievement ->
            if (achievement.id in working) return@forEach
            val todayCount = inputs.todayUnlockedCount + newly.count { it.id !in unlockedIds && it.id != achievement.id }
            val hiddenCount = inputs.hiddenUnlockedCount + newly.count {
                it.hidden && it.id != "all_hidden" && it.id !in unlockedIds && it.id != achievement.id
            }
            val p = progress(
                achievement.id,
                individualStats[achievement.id] ?: stats,
                inputs.copy(todayUnlockedCount = todayCount, hiddenUnlockedCount = hiddenCount),
                working.size
            )
            if (p.current >= p.target) {
                working += achievement.id
                newly += achievement
            }
        }
        return newly
    }
}

object GamePackageMatcher {
    /**
     * 返回游戏启动提示。前五款保留专属梗文案，系统将应用标记为游戏时用应用名兜底，
     * 这样新游戏和不同渠道包也能得到提示，不必每次都更新包名表。
     */
    fun announcement(packageName: String, appLabel: String = "", isGame: Boolean = false): String? {
        val key = "$packageName $appLabel".lowercase(Locale.ROOT)
        return when {
            isGenshin(packageName, appLabel) -> "原神，启动！！！！！"
            key.contains("hkrpg") || key.contains("starrail") ||
                appLabel.contains("星穹铁道") || appLabel.contains("星穹鐵道") -> "崩坏：星穹铁道，启动！"
            key.contains("mihoyo.nap") || key.contains("hoyoverse.nap") || key.contains("zenless") ||
                appLabel.contains("绝区零") || appLabel.contains("絕區零") -> "绝区零，启动！"
            key.contains("wuthering") || appLabel.contains("鸣潮") || appLabel.contains("鳴潮") -> "鸣潮，启动！"
            key.contains("hottagames.nte") || key.contains("hotta.nte") ||
                key.contains("yihuan") ||
                appLabel.contains("异环") || appLabel.contains("異環") ||
                key.contains("neverness") -> "异环，启动！"
            isGame && appLabel.isNotBlank() -> "$appLabel，启动！"
            else -> null
        }
    }

    fun isGenshin(packageName: String, appLabel: String): Boolean {
        val key = "$packageName $appLabel".lowercase(Locale.ROOT)
        return key.contains("yuanshen") || key.contains("genshin") || appLabel.contains("原神")
    }
}
