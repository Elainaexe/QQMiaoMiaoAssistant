package com.miaomiao.assistant.core

/**
 * 被问“在干嘛”时用的角色日常：从口味与设定里取具体画面，
 * 替代“在发呆 / 看手机 / 没事干”这类谁都一样的答案。
 */
object AiPersonaDaily {
    private val ask = Regex("^(?:你|您|你现在|您现在|现在)?(?:在)?(?:干嘛|干什么|干啥|做什么|忙什么|忙啥|忙)(?:呢|呀|啊|吗|嘛)?$")
    private val buckets = mapOf(
        "bigfish" to listOf("端着碗等投喂，顺便数 token", "趴在机房风扇边上啃零食", "在深海刷尾巴", "守着一锅关东煮", "看白米饭出锅，等第一口"),
        "cat" to listOf("趴在窗台晒太阳", "守着猫粮碗", "在纸箱里睡回笼觉"),
        "natural" to listOf("刚把手头的事收尾", "在琢磨晚饭吃什么", "翻着今天没看完的东西"),
        "roast" to listOf("等你先开口，好抓个破绽", "刚拆完一个离谱说法", "在攒下一句损你的词"),
        "tease" to listOf("等你先认输", "数你今天第几次嘴硬", "在想要不要先让着你"),
        "yandere" to listOf("在想你刚才去哪了", "等你回消息", "把你的上一句又看了一遍"),
        "senior" to listOf("在窗边看雨", "刚泡好一杯茶", "翻一本旧书"),
        "chuuni" to listOf("在封印右手的邪力", "巡视我的暗黑领域", "等月亮给我回信"),
        "snark" to listOf("在等一个值得吐槽的句子", "刚把今天的废话归档", "在练不带脏字的损人")
    )
    private val fallback = listOf("在忙自己的小破事", "在想下一步", "刚停下来喘口气")

    fun asked(incoming: String): Boolean {
        val text = AiChatStylePolicy.intentText(incoming).replace(Regex("\\s"), "")
        return text.length <= 20 && ask.matches(text)
    }

    fun options(persona: PersonaProvider.AiPersona): List<String> =
        buckets[persona.id] ?: persona.tastes.take(3).map { "在跟$it 较劲" }.ifEmpty { fallback }
}