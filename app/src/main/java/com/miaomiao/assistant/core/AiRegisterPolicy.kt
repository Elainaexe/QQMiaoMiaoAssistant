package com.miaomiao.assistant.core

import kotlin.math.ceil

/** 只从本轮已有的来信计算表达习惯，不保存画像，不把 AI 回复当成真人语料。 */
object AiRegisterPolicy {
    data class Profile(val samples: Int, val medianChars: Int, val p90Chars: Int,
                       val terminalRate: Double, val commaRate: Double, val emojiRate: Double,
                       val periodRate: Double = 0.0)
    data class Plan(val instruction: String = "", val targetChars: Int? = null,
                    val reviewAboveChars: Int? = null, val profile: Profile? = null)

    fun casual(persona: PersonaProvider.AiPersona): Boolean = !persona.customized && !persona.serious &&
        !persona.theatrical && (persona.group in setOf(AiPersonaGroup.NATURAL, AiPersonaGroup.ROLE) || persona.id == "roast")

    fun chars(value: String): Int = value.codePoints().filter { !Character.isWhitespace(it) }.count().toInt()
    fun commas(value: String): Int = value.count { it == '，' || it == ',' }
    fun terminal(value: String): Boolean = value.trimEnd().lastOrNull()?.let { it in "。！？!?；;" } == true
    enum class TerminalKind { NONE, PERIOD, EXCLAMATION, QUESTION, WAVE, SEMICOLON }
    fun terminalKind(value: String): TerminalKind {
        val text = value.trimEnd().trimEnd('”', '」', '』', '"', '\'').trimEnd()
        val last = text.lastOrNull() ?: return TerminalKind.NONE
        return when (last) {
            '。', '．' -> TerminalKind.PERIOD
            '.' -> if (text.endsWith("...") || Regex("https?://").containsMatchIn(text)) TerminalKind.NONE else TerminalKind.PERIOD
            '！', '!' -> TerminalKind.EXCLAMATION
            '？', '?' -> TerminalKind.QUESTION
            '～', '~' -> TerminalKind.WAVE
            '；', ';' -> TerminalKind.SEMICOLON
            else -> TerminalKind.NONE
        }
    }
    private fun emoji(value: String): Boolean = value.codePoints().anyMatch { it in 0x1F000..0x1FAFF || it in 0x2600..0x27BF }
    private fun sample(value: String): String? {
        val text = value.trim().replace(Regex("^(?:[@＠][^@＠\\s]+[\\s\\u2005]+)+"), "").trim()
        return text.takeIf { chars(it) in 1..120 && ChatMemoryPolicy.safeText(it) &&
            !Regex("^(?:表情)?\\[(?:动画表情|表情|图片|文件|视频|语音)\\]$").matches(it) }
    }

    fun profile(messages: List<String>): Profile? {
        val texts = messages.mapNotNull(::sample).takeLast(12)
        if (texts.size < 4) return null // 一条短来信不能代表这个人一贯的习惯。
        val lengths = texts.map(::chars).sorted()
        fun rate(test: (String) -> Boolean) = texts.count(test).toDouble() / texts.size
        return Profile(texts.size, lengths[(lengths.size - 1) / 2], lengths[ceil(lengths.size * 0.9).toInt() - 1],
            rate(::terminal), rate { commas(it) > 0 }, rate(::emoji), rate { terminalKind(it) == TerminalKind.PERIOD })
    }

    fun plan(persona: PersonaProvider.AiPersona, incoming: String, history: List<ChatMemoryMessage>,
             isGroup: Boolean?, mode: String = "short", now: Long = System.currentTimeMillis(),
             groupRhythm: AiGroupRhythm.Snapshot? = null, banterLevel: Int = BanterPolicy.LIGHT): Plan {
        if (persona.theatrical && !persona.serious && !AiChatStylePolicy.needsDetail(incoming, history)) {
            val limit = if (isGroup == true) minOf(25, groupRhythm?.let { ceil(it.p90Chars * 1.5).toInt().coerceAtLeast(12) } ?: 25) else 40
            return Plan("整活也要紧凑：普通闲聊参考 $limit 字以内，保留角色机制，抓一个反差就收住，不给自己的梗写注释。", limit, limit)
        }
        if (!casual(persona)) return Plan()
        // 群消息没有稳定的成员 ID；不能把整个群的说话习惯冒充当前成员画像。
        val peer = if (isGroup == false) profile(history.filter { it.role == "user" &&
            now - it.at in 0..AiConversationPolicy.SESSION_GAP_MS }.map { it.text } + incoming) else null
        if (AiChatStylePolicy.needsDetail(incoming, history)) return Plan(
            "本轮需要交付内容、解释或认真求助，先把问题答完整；不按来信字数限制答案，也不为模仿短句省略必要信息。", profile = peer)
        val currentChars = sample(incoming)?.let(::chars) ?: chars(incoming)
        if (currentChars > 40 || mode == "long") return Plan(
            "按当前内容和所选长度展开，避免客套开场和重复总结；对方提了多件事就分别回应，不强压成几个字。", profile = peer)
        val base = when (mode) { "tiny" -> 8; "medium" -> 28; "random" -> 20; else -> 15 }
        val reference = (peer?.medianChars ?: groupRhythm?.takeIf { isGroup == true }?.medianChars)
            ?.let { ceil(it * 1.5).toInt().coerceIn(8, 28) } ?: base
        val target = minOf(base, maxOf(reference, currentChars.coerceAtMost(28)))
        // 大量档要装得下“否认→拆漏洞→冷收尾”，否则模型只能写半句防守。
        val budget = when {
            banterLevel >= BanterPolicy.HEAVY -> minOf(target + 20, 45)
            banterLevel == BanterPolicy.NORMAL -> minOf(target + 10, 35)
            else -> target
        }
        val brief = buildString {
            append("表达节奏：围绕当前最值得回应的一个点说完就停，不固定拼接应答、建议、总结和反问。短句、半句都可以，不用为完整而多补一句。")
            append("这轮普通闲聊参考不超过 $budget 字，是表达目标而非截断线；问题有必要内容就说全。")
            append("不要习惯性用逗号拼接两三个意思；一句通常至多一个逗号，也可以自然断开或省略停顿，不机械删标点。")
            peer?.let {
                append("当前私聊近期来信 ${it.samples} 条：字数中位 ${it.medianChars}，P90 ${it.p90Chars}；仅参考表达节奏，不模仿身份、情绪或事实。")
                if (it.periodRate <= 0.25) append("对方常省略句末句号，可以随口收住；有必要的问号、感叹号、停顿和数字标点保留。")
                if (it.commaRate <= 0.25) append("不把多个独立意思用逗号串成一段文案。")
                if (it.emojiRate == 0.0) append("这轮以文字为主，不额外装饰 emoji；角色语气词仍可自然使用。")
            }
        }
        return Plan(brief, budget, maxOf(24, budget * 2), peer)
    }

    /** 标点只是疑似堆话的线索，交给重写；不删逗号、不截掉后半句，也不硬判整条不可用。 */
    fun issues(answer: String, plan: Plan, banterLevel: Int = BanterPolicy.LIGHT): List<AiChatStylePolicy.Issue> {
        val above = plan.reviewAboveChars ?: return emptyList()
        val size = chars(answer)
        val commaLimit = if (banterLevel >= BanterPolicy.HEAVY) 3 else 2
        val terminalLimit = if (banterLevel >= BanterPolicy.HEAVY) 4 else 3
        return buildList {
            if (size > above) add(AiChatStylePolicy.Issue("chat_overexplained",
                "这轮是短闲聊，删掉重复铺垫和总结，参考 ${plan.targetChars} 字留住真正回应的内容；不要机械截断，也不能只剩嗯或那就好。", weight = 3))
            if (size >= 18 && (commas(answer) >= commaLimit || answer.count { it in "。；;！!？?" } >= terminalLimit))
                add(AiChatStylePolicy.Issue("clause_piling", "检查是否把确认、建议、预测和总结串在一起。保留一个有内容的反应，必要的条件、转折和数字完整保留，不靠删除标点掩盖堆话。", weight = if (banterLevel >= BanterPolicy.HEAVY) 1 else 3))
        }
    }
}
