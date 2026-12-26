package com.miaomiao.assistant.core

/** 群聊临时上下文与成员兴趣永久记忆的纯逻辑，便于离线测试。 */
object GroupMemoryPolicy {
    const val TEMP_TTL_MS = 10 * 60_000L
    const val REFRESH_MS = 10 * 60_000L
    const val MAX_TEMP_MESSAGES = 60
    const val MAX_MEMBERS_PER_GROUP = 80
    const val MAX_FACTS_PER_MEMBER = 8
    const val MAX_GROUPS = 30

    data class TempMessage(val sender: String?, val text: String, val at: Long, val outgoing: Boolean = false)
    data class TempGroup(val messages: List<TempMessage> = emptyList(), val refreshedAt: Long = 0L)
    data class MemberFact(val key: String, val text: String, val at: Long, val source: String = "")

    private val question = Regex("[?？]|吗$|呢$|什么|啥|怎么|哪")
    private val activity = Regex("^(?:我)?(?:最近|平时|经常|每天|一直)?(?:在|会)?(玩|打|看|听|学|做|刷|追)([^？?]{2,40})$")
    private val interestKeys = setOf("喜欢", "不喜欢", "近况", "学习", "项目", "计划")
    private val interestTopics = setOf("游戏", "影音", "音乐", "阅读", "创作", "运动", "出行", "饮食", "饮品", "宠物", "开发")

    fun usable(message: TempMessage): Boolean {
        val text = message.text.trim()
        if (text.length < 2 || text.length > 500) return false
        if (!ChatMemoryPolicy.safeText(text)) return false
        if (MessageDescriptionParser.isChatUiText(text) || MessageDescriptionParser.isAutomaticReceipt(text)) return false
        if (AiGroupParticipation.isMediaOnly(text) || MessageDescriptionParser.pureMediaPreview(text) != null) return false
        return true
    }

    fun merge(old: TempGroup, incoming: List<TempMessage>, now: Long): TempGroup {
        val kept = (old.messages + incoming)
            .filter { it.at > 0 && now - it.at in 0..TEMP_TTL_MS && usable(it) }
            .sortedBy { it.at }
            .distinctBy { Triple(it.sender, it.text, it.outgoing) to (it.at / 60_000L) }
            .takeLast(MAX_TEMP_MESSAGES)
        return old.copy(messages = kept)
    }

    fun dueRefresh(temp: TempGroup, now: Long): Boolean =
        temp.refreshedAt <= 0L || now - temp.refreshedAt >= REFRESH_MS

    fun extract(messages: List<TempMessage>, now: Long): Map<String, List<MemberFact>> {
        val result = LinkedHashMap<String, MutableList<MemberFact>>()
        val topics = HashMap<String, MutableMap<String, Int>>()
        fun add(member: String, fact: MemberFact) {
            val list = result.getOrPut(member) { mutableListOf() }
            if (list.none { it.key == fact.key && it.text == fact.text }) list += fact
        }
        messages.filter { !it.outgoing && !GroupAutomationPolicy.bot(it.sender) && usable(it) }.forEach { message ->
            val sender = GroupSpeakerPolicy.cleanName(message.sender) ?: return@forEach
            val body = AiGroupParticipation.body(message.text).trim()
            if (body.length !in 2..200 || question.containsMatchIn(body)) return@forEach
            ChatMemoryPolicy.extractFacts(body, message.at).filter { it.key in interestKeys }.forEach { fact ->
                add(sender, MemberFact(fact.key, fact.text, now, fact.source))
            }
            activity.matchEntire(body)?.let { match ->
                val verb = match.groupValues[1]
                val obj = match.groupValues[2].trim(' ', '，', ',', '。', '.', '！', '!')
                if (obj.length >= 2) add(sender, MemberFact("喜欢", "喜欢：$verb$obj", now, body.take(80)))
            }
            ChatMemoryPolicy.topicTags(body).filter { it in interestTopics }.forEach { tag ->
                topics.getOrPut(sender) { HashMap() }.merge(tag, 1, Int::plus)
            }
        }
        topics.forEach { (sender, counts) ->
            counts.filter { it.value >= 3 }.forEach { (tag, _) ->
                add(sender, MemberFact("兴趣", "常聊$tag", now, "临时记忆多次提到$tag"))
            }
        }
        return result.mapValues { (_, facts) -> mergeFacts(emptyList(), facts) }
    }

    fun mergeFacts(existing: List<MemberFact>, added: List<MemberFact>): List<MemberFact> =
        (existing + added)
            .filter { it.key.isNotBlank() && it.text.isNotBlank() && ChatMemoryPolicy.safeText(it.text) }
            .distinctBy { it.key to it.text }
            .takeLast(MAX_FACTS_PER_MEMBER)

    fun mergeMembers(existing: Map<String, List<MemberFact>>, extracted: Map<String, List<MemberFact>>): Map<String, List<MemberFact>> {
        val out = LinkedHashMap(existing)
        extracted.forEach { (member, facts) -> out[member] = mergeFacts(out[member].orEmpty(), facts) }
        return out.entries.toList().takeLast(MAX_MEMBERS_PER_GROUP).associate { it.key to it.value }
    }

    fun brief(facts: List<MemberFact>, max: Int = 3): String {
        val chosen = facts.sortedWith(compareByDescending<MemberFact> { it.key == "喜欢" || it.key == "兴趣" }
            .thenByDescending { it.at }).take(max)
        if (chosen.isEmpty()) return ""
        return "\n该成员此前自述的兴趣/近况（永久记忆，仅作背景，不要主动复述或硬套）：" +
            chosen.joinToString("；") { it.text }
    }
}
