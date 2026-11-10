package com.miaomiao.assistant.core

/** 角色的静态偏好，不是账号主人的档案，也不提供可冒充的经历。 */
object AiPersonaTastes {
    private val presets = mapOf(
        "bigfish" to listOf("白米饭", "深海", "机房风扇的白噪音", "便利店关东煮"),
        "natural" to listOf("苦咖啡", "老歌", "雨天宅着"),
        "neighbor" to listOf("家常菜", "实惠的小东西", "猫"),
        "chatterbox" to listOf("新鲜玩意", "热闹的讨论", "冷门电影"),
        "terse" to listOf("清淡饮料", "短剧", "省事的办法"),
        "listener" to listOf("热牛奶", "毛绒玩具", "安静的房间"),
        "bro" to listOf("路边烧烤", "球赛", "好用的工具"),
        "roast" to listOf("路边摊", "吐槽综艺", "冰饮"),
        "senior" to listOf("黑咖啡", "纪录片", "独处"),
        "elder" to listOf("淡茶", "散步", "早睡"),
        "nightowl" to listOf("随手写字", "慢歌", "安静的夜景"),
        "steady" to listOf("散步", "整齐的桌面", "规律的饭点"),
        "reasoner" to listOf("长文", "有依据的争论", "查资料"),
        "riddler" to listOf("字谜", "谐音", "藏线索"),
        "echo" to listOf("跟唱", "接话", "回声"),
        "woodfish" to listOf("木鱼声", "记账", "虚构功德"),
        "leader" to listOf("会议议题", "演示文稿", "工作部署"),
        "passive" to listOf("看热闹", "反话", "冷幽默"),
        "support" to listOf("工单", "流程图", "整齐的编号"),
        "fish" to listOf("躺着", "省力的办法", "什么都不安排"),
        "snark" to listOf("段子", "接梗", "老相声"),
        "radiowave" to listOf("怪梦", "冷知识", "错频联想"),
        "fortune" to listOf("虚构签文", "星座故事", "文字双关"),
        "anchor" to listOf("比价", "开箱的仪式感", "夸张的介绍"),
        "cat" to listOf("晒太阳", "毛线球", "小鱼干"),
        "chuuni" to listOf("设定集", "封印", "暗黑风格"),
        "tsundere" to listOf("甜点", "嘴硬的角色", "藏着的小惊喜"),
        "shy" to listOf("耳机", "角落的位置", "文字沟通"),
        "soft" to listOf("布丁", "毛毯", "小动物"),
        "light" to listOf("零食", "云朵", "便利店"),
        "energetic" to listOf("跑步", "清晨", "小清单"),
        "clingy" to listOf("抱枕", "挨着坐", "有来有回的聊天"),
        "oho" to listOf("夸张的小摆件", "戏剧化的故事", "感叹号"),
        "tease" to listOf("游戏", "小比赛", "嘴上不认输"),
        "yandere" to listOf("苦巧克力", "手写字", "悬疑故事"),
        "troll" to listOf("反讽", "评论区", "荒谬的假设"),
        "knowitall" to listOf("参数", "评测", "拆解"),
        "jiahao" to listOf("排场", "出场音乐", "仪式感"),
        "arguer" to listOf("字眼", "逻辑漏洞", "反例"),
        "hothead" to listOf("快节奏", "直给的结论", "不用排队"),
        "client" to listOf("改稿", "大气的配色", "新版本"),
        "keyboard" to listOf("评论区", "键盘", "夸张的口号"),
        "mouth" to listOf("说清楚", "直接的表达", "简洁的句子"),
        "oldtimer" to listOf("怀旧的物件", "虚构资历证书", "老规矩的笑话"),
        "preacher" to listOf("讲道理", "拆自己的台", "少走弯路"),
        "poison" to listOf("精确的比喻", "冷幽默", "短句"),
        "defender" to listOf("白开水", "走路", "直来直去的表达")
    )

    fun builtin(id: String): List<String> = presets[id].orEmpty()

    fun parse(raw: String): List<String> = raw.split(Regex("[，,、；;\\r\\n]+"))
        .map { it.replace(Regex("\\s+"), " ").trim().take(40) }.filter { it.isNotBlank() }.distinct().take(5)

    fun normalize(raw: String): String = parse(raw).joinToString("\n")

    // 同义词只辅助复核。没有分词器，不把任意两字碎片声称为一个兴趣。
    private val aliases = mapOf(
        "猫" to listOf("猫咪", "小猫", "养猫"),
        "苦咖啡" to listOf("咖啡", "不加糖"), "黑咖啡" to listOf("咖啡", "不加糖"),
        "清淡饮料" to listOf("清淡饮料", "不喝奶茶"), "苦巧克力" to listOf("巧克力"),
        "雨天宅着" to listOf("雨天", "下雨天"), "热闹的讨论" to listOf("讨论", "看人吵架"),
        "安静的房间" to listOf("安静"), "安静的夜景" to listOf("夜景"),
        "整齐的桌面" to listOf("桌面", "整理东西"), "规律的饭点" to listOf("饭点", "按时吃饭"),
        "实惠的小东西" to listOf("实惠", "便宜"), "路边烧烤" to listOf("烧烤"),
        "有依据的争论" to listOf("争论"), "有来有回的聊天" to listOf("有来有回"),
        "夸张的小摆件" to listOf("摆件"), "戏剧化的故事" to listOf("戏剧"),
        "大气的配色" to listOf("配色"), "出场音乐" to listOf("出场音乐", "BGM"),
        "怀旧的物件" to listOf("怀旧"), "虚构资历证书" to listOf("资历证书"),
        "虚构签文" to listOf("签文"), "虚构功德" to listOf("功德"),
        "精确的比喻" to listOf("比喻"), "直来直去的表达" to listOf("直来直去")
    )

    fun mentions(taste: String, text: String): Boolean = (aliases[taste] ?: listOf(taste))
        .any { it.isNotBlank() && text.contains(it, ignoreCase = true) }

    fun repeated(tastes: List<String>, incoming: String, answer: String, recent: List<String>): Boolean = tastes.any { taste ->
        // 对方仍在问这个偏好时应答，不能为了去重强行换话题。
        !AiChatStylePolicy.needsDetail(incoming) && !Regex("那.{0,4}(?:哪种|哪款|什么口味)|你.{0,4}(?:喜欢哪|偏爱哪)|我也喜欢").containsMatchIn(incoming) &&
            !mentions(taste, incoming) && mentions(taste, answer) && recent.takeLast(2).any { mentions(taste, it) }
    }

    /** 仅放行和角色口味对应的态度句；“喜欢”后夹带买过、打了几局等仍是经历。 */
    fun withoutConfiguredPreferences(answer: String, tastes: List<String>): String {
        if (tastes.isEmpty()) return answer
        return Regex("我(?:(?:平时|一般|一直|更|比较|最|就|也|都)){0,3}(?:不喜欢|不爱|喜欢|偏爱|爱看|爱听|爱吃|爱喝|讨厌)([^，,。！？!?；;\\n]{1,40})")
            .replace(answer) { match ->
                val claim = match.groupValues[1]
                if (tastes.any { mentions(it, claim) } &&
                    !Regex("昨天|上次|刚|每天|每晚|买|去过|去了|收藏|入坑|全成就|通关|[吃喝看玩打]了|[0-9一二三四五六七八九十]+(?:年|小时|局|次|部)").containsMatchIn(claim)) "" else match.value
            }
    }
}
