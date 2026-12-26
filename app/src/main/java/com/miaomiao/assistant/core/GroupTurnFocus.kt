package com.miaomiao.assistant.core

/** Select evidence for one group turn without changing the stored conversation. */
object GroupTurnFocus {
    data class Selection(val snapshot: GroupObservedContext.Snapshot, val history: List<ChatMemoryMessage>,
                         val reason: String, val currentOnly: Boolean = false)

    private val recall = Regex("还记得|还记着|上次|之前说|以前聊")
    private val continuation = Regex("^(?:接着|继续|再说|刚才|上面|这个|那个|那你|为什么这样|为啥这样|你说的|按前面|基于|然后|还有|补充|那如果)|上一条|刚刚|前面说|接上文|刚说的")
    private val request = Regex("为什么|如何|怎么|请问|帮我|解释|分析|证明|计算|写一|生成|[?？]")
    private val correction = Regex("没问你|没让你|没说过|不是这个意思|答非所问|你.{0,4}(?:说错|搞错|认错|胡说|瞎编|乱编)|别扯|不是我说|串台|跑题|你嘴好臭|别骂了")
    private val reference = Regex("上述|这段|上题|那段|这道|刚才|之前|其中|前文|刚发|上一个|上一道|刚给|刚提|上面的|前面那|这几个|这几句|这几条|这句|这句话|这些词|这些|那些|这个词|这词|那个词|那词|那句|那几句|那几个|哪几个|哪些词|哪个词|什么词|啥词|这个|那个")
    private val interrupted = Regex("^(?:断了|没发完|没说完|没打完|接着说|继续|然后呢)[啊呀呢吧。！!？?]*$")
    private val ambiguous = Regex("哪张图|哪个图|什么意思|啥意思|哪里来的|哪来的|你确定|真的假的|你在说什么")

    fun correcting(incoming: String) = correction.containsMatchIn(AiGroupParticipation.body(incoming))

    /** Only messages that refer back to prior chat need an extra history pre-read. */
    fun needsPreRead(incoming: String): Boolean {
        val body = AiGroupParticipation.body(incoming).trim()
        if (body.isEmpty()) return false
        if (recall.containsMatchIn(body) || follows(body) || reference.containsMatchIn(body)) return true
        return body.length <= 16 && (request.containsMatchIn(body) || body.endsWith("呢") ||
            body.endsWith("吗") || body.endsWith("嘛"))
    }

    private fun follows(body: String) = continuation.containsMatchIn(body) || interrupted.matches(body) || correction.containsMatchIn(body)

    /** A continuation belongs to us only when the same member's turn surrounds our recent reply. */
    fun directFollowUp(incoming: String, sender: String?, messages: List<GroupConversationSamples.Message>,
                       now: Long): Boolean {
        if (sender == null || !follows(AiGroupParticipation.body(incoming))) return false
        val index = messages.indices.singleOrNull { !messages[it].outgoing && messages[it].sender == sender &&
            GroupSpeakerPolicy.sameBody(messages[it].text, incoming) } ?: return false
        if (index < 2 || index != messages.lastIndex) return false
        val reply = messages[index - 1]
        val before = (index - 2 downTo 0).firstOrNull { !messages[it].outgoing }?.let(messages::get) ?: return false
        return reply.outgoing && now - reply.at in 0..30_000L && before.sender == sender &&
            before.at <= reply.at && reply.at <= messages[index].at && messages[index].at <= now
    }

    private fun boundary(text: String): String? {
        val body = AiGroupParticipation.body(text)
        return AiConversationPolicy.currentReason(body, "") ?: if (body.length >= 24 && request.containsMatchIn(body) &&
            !recall.containsMatchIn(body) && !follows(body) && !reference.containsMatchIn(body)) "独立长问题" else null
    }

    fun select(incoming: String, raw: GroupObservedContext.Snapshot, history: List<ChatMemoryMessage>, now: Long): Selection {
        val body = AiGroupParticipation.body(incoming)
        val recalling = recall.containsMatchIn(body)
        val follow = follows(body)
        boundary(incoming)?.let { return Selection(raw.copy(messages = emptyList()), emptyList(), it, true) }

        val sender = raw.sender
        val screenStart = if (recalling || sender == null) -1 else raw.messages.indexOfLast {
            !it.outgoing && it.sender == sender && boundary(it.text) != null
        }
        val window = raw.messages.drop(screenStart.coerceAtLeast(0))
        val same = window.indices.filter { sender != null && !window[it].outgoing && window[it].sender == sender }
        val keep = same.takeLast(3).toSet()
        val adjacent = if ((follow || body.length <= 10) && same.isEmpty()) 8 else 6
        val focused = window.filterIndexed { index, _ ->
            index >= window.size - adjacent || index in keep ||
                (index - 1 in keep && window[index].outgoing)
        }.takeLast(8)
        val snapshot = raw.copy(messages = focused)
        // Don't let another member's exchange set the tone, answer a recall or supply a personal fact.
        val turns = history.windowed(2).filter { (user, reply) ->
            sender != null && user.role == "user" && reply.role == "assistant" &&
                GroupObservedContext.memorySpeaker(user.text) == sender && user.at <= reply.at && reply.at <= now
        }
        val historyStart = if (recalling) -1 else turns.indexOfLast { (user, _) ->
            boundary(GroupObservedContext.memoryBody(user.text)) != null
        }
        val candidates = if (screenStart >= 0 && (historyStart < 0 || !GroupSpeakerPolicy.sameBody(
            GroupObservedContext.memoryBody(turns[historyStart].first().text), window.first().text))) emptyList()
            else turns.drop(historyStart.coerceAtLeast(0)).flatten()
        val selected = GroupObservedContext.history(candidates, incoming, sender, snapshot.takeIf { it.hasLaterMessages }, now)
        return Selection(snapshot, selected, when {
            raw.hasLaterMessages -> "较早来信，不带后续记忆"
            sender == null -> "发言人未知，仅看相邻上文"
            turns.isEmpty() -> "无同成员往来"
            selected.isEmpty() -> "同成员往来超窗"
            recalling -> "同成员追忆"
            else -> "同成员近期往来"
        })
    }

    fun guidance(incoming: String): String = buildString {
        val text = AiGroupParticipation.body(incoming)
        append("群名、梗库、人格示例只能帮助理解口气，不能证明具体事实。你自己先前说过的也可能错，不可反过来当证据。新问题独立回答，不在结尾回扣旧梗或比较前一道题。不要自己加 @ 前缀。")
        if (correction.containsMatchIn(text)) append("对方正在纠错，先核对是谁说的，认错并撤回无依据的部分，不嘴硬、不反咬，也不把解释当挑衅。")
        if (interrupted.matches(text)) append("先看是否在接上一段未完内容，有依据就从断点续说；不确定就简短确认断在哪里，不声称掉线、发过多遍或重复文件限制。")
        if (ambiguous.containsMatchIn(text)) append("核对是否在追问你上一句的依据。专名可能有多种含义，不能凭群名猜地图、地点或玩法；证据不足就说明不确定或只问一个澄清问题。")
    }
}
