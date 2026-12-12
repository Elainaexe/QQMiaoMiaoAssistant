package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.meme.MemeScope

/** Derived from one chat's existing records. No extra archive, raw quotes or cross-chat lookup. */
object GroupMemberHints {
    data class Hints(val tags: List<String> = emptyList(), val topics: Set<MemeScope> = emptySet(),
                     val plain: Boolean = false, val adjacent: Boolean = false, val recall: Boolean = false) {
        fun instruction(): String = when {
            recall && tags.isEmpty() -> "\n没有能确认的兴趣自述，不从群名、昵称或提问猜喜好。"
            recall -> "\n本群同昵称曾明确提及喜欢的方向：${tags.joinToString("、")}。仅说曾提过，不猜具体作品、水平或当前状态，不编原话。"
            plain -> "\n该成员要求正常说话，直接回答，不用梗或调侃。"
            tags.isEmpty() -> ""
            else -> "\n本群同昵称近期相关话题：${tags.joinToString("、")}。仅作语气参考，不认定爱好或身份，不提标签，不转话题；梗接不上就正常回答。"
        }
    }
    private val signals = linkedMapOf(
        "游戏" to Regex("游戏|排位|开黑|上号|开一把|打本|组队|卡拉彼丘|火影手游|无畏契约|双排|掉分"),
        "动漫" to Regex("动漫|动画片|追番|新番|二次元|漫画|番剧|波奇酱"),
        "编程" to Regex("代码|编程|程序开发|写程序|编译|调试|程序员|Python|Kotlin", RegexOption.IGNORE_CASE),
        "音乐" to Regex("听歌|音乐|吉他|弹琴|唱歌|歌单"),
        "运动" to Regex("跑步|健身|打球|羽毛球|篮球|骑行"),
        "绘画" to Regex("画画|绘画|插画|板绘|临摹"),
        "摄影" to Regex("摄影|拍照|拍风景|修图"))
    private val scopes = mapOf("游戏" to MemeScope.GAME, "动漫" to MemeScope.ACG, "编程" to MemeScope.TECH)
    private val positive = Regex("^我(?:最近|平时|一直|最|很|特别)?(?:喜欢|爱好|爱玩|爱)")
    private val negative = Regex("不喜欢|讨厌|不爱|不玩|不听|不看|没兴趣|不再|别提|退坑|不想")
    private val quoted = Regex("[：:「『“\"？?]|^>|^回复|他说|她说|有人说|你说|转发")
    private val plain = Regex("别玩梗|不要玩梗|别用梗|正常说话|别开玩笑|认真点")
    private val allow = Regex("可以玩梗|来个梗|接个梗|讲个梗")
    private val interestQuestion = Regex("我(?:最|平时|之前|以前)?(?:喜欢|爱玩|爱好是|有什么爱好|有啥爱好)(?:干|做|玩|看|听)?(?:什么|啥|哪些|吗|[?？]|$)")
    private val follow = Regex("^(?:那|这|刚才|然后|继续|笑死|哈哈|确实|对啊|啥意思|什么意思|接个梗|来个梗)")

    fun derive(incoming: String, group: GroupObservedContext.Snapshot, archive: List<ChatMemoryMessage>, now: Long): Hints {
        val sender = GroupSpeakerPolicy.cleanName(group.sender) ?: return Hints()
        val body = AiGroupParticipation.body(incoming)
        if (group.hasLaterMessages || GroupAutomationPolicy.bot(sender)) return Hints(plain = plain.containsMatchIn(body))
        val previous = archive.asReversed().asSequence().filter { it.role == "user" && now - it.at in 0..30L * 86_400_000 &&
            GroupObservedContext.memorySpeaker(it.text) == sender }.take(40).map { GroupObservedContext.memoryBody(it.text) }.toList().asReversed()
        val nearby = group.messages.filter { !it.outgoing && it.sender == sender && now - it.at in 0..120_000 }.map { it.text }
        val counts = mutableMapOf<String, MutableSet<String>>()
        val explicit = mutableSetOf<String>()
        var noJokes = false
        for (text in previous + nearby + incoming) {
            val line = AiGroupParticipation.body(text).trim().trimEnd('。', '.', '！', '!')
            if (line.length !in 2..100 || !ChatMemoryPolicy.safeText(line) || quoted.containsMatchIn(line) ||
                interestQuestion.containsMatchIn(line) || line.endsWith("吗") || line.contains("我朋友")) continue
            if (plain.containsMatchIn(line)) noJokes = true else if (allow.containsMatchIn(line)) noJokes = false
            for ((tag, pattern) in signals) if (pattern.containsMatchIn(line)) {
                if (negative.containsMatchIn(line)) {
                    counts.remove(tag)
                    explicit.remove(tag)
                } else {
                    counts.getOrPut(tag) { mutableSetOf() }.add(line)
                    if (positive.containsMatchIn(line) && line.none { it in "但，,。；;" }) explicit.add(tag)
                }
            }
        }
        if (interestQuestion.containsMatchIn(body)) return Hints(explicit.take(3), plain = true, recall = true)
        val adjacent = follow.containsMatchIn(body) && body.length <= 16
        val subject = if (adjacent) nearby.lastOrNull().orEmpty() + " " + body else body
        val tags = signals.keys.filter { (it in explicit || (counts[it]?.size ?: 0) >= 2) && signals.getValue(it).containsMatchIn(subject) }
        return Hints(tags.take(2), tags.mapNotNull(scopes::get).toSet(), noJokes || plain.containsMatchIn(body), adjacent)
    }
}
