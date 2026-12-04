package com.miaomiao.assistant.pet

/** Pure animation choices and screen bounds; shared by both Android editions. */
object PetPolicy {
    const val IDLE = "待机呼吸休闲"
    const val DRAG = "被鼠标拖拽悬空反馈"
    const val SLEEP_START = "睡觉-开始"
    const val SLEEP_LOOP = "睡觉-循环"
    const val WAKE = "睡觉-起来"
    val clicks = listOf("点击回应-开心跃动", "点击回应-害羞惊讶", "点击回应-傲娇生气",
        "点击回应-挠痒咯咯笑", "点击回应-元气挥手")
    val idlePool = listOf(IDLE, "东张西望", "哈欠连天", "女仆屈膝礼仪", "照镜子",
        "原地专心玩魔方", "吃白饭", "鲸鱼吐泡泡特效", "超大伸懒腰")

    fun choose(pool: List<String>, previous: String, index: (Int) -> Int): String {
        val candidates = pool.filter { it != previous }.ifEmpty { pool }
        return if (candidates.isEmpty()) IDLE else candidates[index(candidates.size)]
    }

    fun bounded(value: Int, available: Int, size: Int): Int = value.coerceIn(0, (available - size).coerceAtLeast(0))
    fun size(value: Int): Int = value.coerceIn(160, 400)
    fun category(name: String): String = when {
        name.startsWith("睡觉-") -> "睡觉"
        name.startsWith("点击回应-") || name == DRAG || name.startsWith("碰撞回应-") -> "互动"
        name.startsWith("工作状态-") || name.startsWith("余额-") || name.contains("碎碎念") -> "状态表演"
        name.startsWith("吃") || name.contains("开饭") || name.contains("火锅") || name.contains("零食") -> "吃东西"
        else -> "日常与玩耍"
    }
}
