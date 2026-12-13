package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

/** 无障碍目前没有提供 QQ 会话 ID；只做类型 + 完整标题的精确匹配，不猜测长名称前缀。 */
data class ChatMemoryConversation(val name: String, val isGroup: Boolean) {
    val key: String get() = (if (isGroup) "group:" else "private:") + name
    val label: String get() = "${if (isGroup) "群聊" else "私聊"} · $name"

    companion object {
        fun of(name: String, isGroup: Boolean?): ChatMemoryConversation? {
            if (isGroup == null) return null
            val normalized = ReplyIdentity.normalizeChat(name)
            if (normalized.isBlank()) return null
            return ChatMemoryConversation(normalized, isGroup)
        }
    }
}

data class ChatMemoryMessage(val role: String, val text: String, val at: Long)
data class ChatMemoryFact(val key: String, val text: String, val at: Long, val source: String = "")
data class ChatMemoryContext(
    val messages: List<ChatMemoryMessage> = emptyList(),
    val facts: List<ChatMemoryFact> = emptyList(),
    val enabled: Boolean = false
)

data class ChatMemoryProfile(
    val conversation: ChatMemoryConversation,
    val enabled: Boolean = false,
    val maxMessages: Int = ChatMemoryPolicy.DEFAULT_MESSAGES,
    val messages: List<ChatMemoryMessage> = emptyList(),
    val facts: List<ChatMemoryFact> = emptyList(),
    val updatedAt: Long = 0L
) {
    fun resized(limit: Int): ChatMemoryProfile {
        val capacity = ChatMemoryPolicy.capacity(limit)
        return copy(maxMessages = capacity, messages = messages.takeLast(capacity))
    }

    fun cleared(): ChatMemoryProfile = copy(messages = emptyList(), facts = emptyList(), updatedAt = 0L)

    fun remember(incoming: String, reply: String, now: Long): ChatMemoryProfile {
        if (!enabled || !ChatMemoryPolicy.safeText(incoming) || !ChatMemoryPolicy.safeText(reply)) return this
        val user = ChatMemoryPolicy.clean(incoming)
        val assistant = ChatMemoryPolicy.clean(reply)
        val next = (messages + ChatMemoryMessage("user", user, now) +
            ChatMemoryMessage("assistant", assistant, now)).takeLast(ChatMemoryPolicy.capacity(maxMessages))
        var nextFacts = if (conversation.isGroup) emptyList() else facts
        if (!conversation.isGroup) ChatMemoryPolicy.extractFacts(incoming.take(4000), now).forEach { fact ->
            nextFacts = ChatMemoryPolicy.mergeFact(nextFacts, fact)
        }
        return copy(messages = next, facts = nextFacts.takeLast(ChatMemoryPolicy.MAX_FACTS), updatedAt = now.coerceAtLeast(0L))
    }
}

/** 纯 Kotlin 逻辑，便于离线检验会话隔离、容量、迁移归属和敏感内容过滤。 */
object ChatMemoryPolicy {
    const val MAX_CHATS = 100
    const val MAX_FACTS = 128
    const val DEFAULT_MESSAGES = 300
    const val MAX_MESSAGES = 1000
    const val MAX_CONTEXT_FACTS = 12
    const val MAX_FACT_TEXT = 160
    const val MAX_CONTEXT_MESSAGES = 30
    const val PRIVATE_CONTEXT_MESSAGES = 64
    private const val PRIVATE_CONTEXT_CHARS = 8000
    fun defaultCapacity(group: Boolean) = if (group) DEFAULT_MESSAGES else MAX_MESSAGES

    // 本地话题索引仅用于排序，不推断联系人属性，也不上传标签。
    private val topics = mapOf(
        "学业" to "期末|考试|复习|备考|成绩|挂科|考研",
        "课程" to "上课|作业|选课|老师|课程",
        "毕业" to "论文|毕业|答辩|毕设",
        "求职" to "简历|面试|找工作|招聘|入职|实习",
        "工作" to "加班|同事|老板|上班|下班|开会",
        "开发" to "编程|代码|开发|调试|报错|程序|bug",
        "设备" to "电脑|手机|平板|显卡|耳机|键盘",
        "游戏" to "开黑|游戏|上分|排位|组队|联机",
        "影音" to "电影|追剧|番剧|动漫|动画片",
        "音乐" to "听歌|歌单|音乐|演唱会|吉他|钢琴",
        "阅读" to "看书|小说|读书|漫画",
        "创作" to "画画|绘画|写作|摄影|剪辑",
        "运动" to "跑步|健身|游泳|打球|锻炼",
        "出行" to "旅游|旅行|机票|酒店|高铁|出差",
        "饮食" to "吃饭|晚餐|午饭|早餐|外卖|做饭|火锅|忌口",
        "饮品" to "奶茶|咖啡|饮料|果茶",
        "作息" to "失眠|睡觉|熬夜|早起|睡眠",
        "日程" to "安排|计划|约好|打算|行程",
        "纪念日" to "生日|纪念日|礼物",
        "居住" to "租房|搬家|宿舍|房租",
        "宠物" to "养猫|养狗|猫粮|狗粮|宠物"
    ).mapValues { Regex(it.value, RegexOption.IGNORE_CASE) }

    internal fun topicTags(text: String): Set<String> = topics.filterValues { it.containsMatchIn(text) }.keys

    /** 输入已经按会话隔离、过滤敏感轮次并裁过换话题边界。优先保留连续近况。 */
    fun privateContext(messages: List<ChatMemoryMessage>, incoming: String): List<ChatMemoryMessage> {
        val turns = messages.chunked(2).filter { it.size == 2 && it[0].role == "user" && it[1].role == "assistant" }
        val recent = (turns.size - 20).coerceAtLeast(0)
        val selected = sortedSetOf<Int>()
        var remaining = PRIVATE_CONTEXT_CHARS
        fun include(index: Int): Boolean {
            val cost = turns[index].sumOf { it.text.length }
            if (cost > remaining || selected.size >= PRIVATE_CONTEXT_MESSAGES / 2) return false
            selected.add(index)
            remaining -= cost
            return true
        }
        for (i in turns.lastIndex downTo recent) if (!include(i)) break
        if (recent > 0 && remaining > 0 && recent in selected) {
            val terms = searchTerms(incoming.take(1000))
            val tags = topicTags(incoming.take(1000))
            val ranked = (0 until recent).mapNotNull { i ->
                val text = turns[i].first().text
                val hits = if (terms.size < 12) terms.count { text.contains(it, ignoreCase = true) }
                    else searchTerms(text).count { it in terms }
                val related = tags.count { topics.getValue(it).containsMatchIn(text) }
                val score = hits * 3 + related * 2
                if (score == 0) null else i to score
            }.sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenByDescending { it.first })
            for ((i, _) in ranked) {
                if (selected.size >= PRIVATE_CONTEXT_MESSAGES / 2) break
                include(i)
            }
        }
        return selected.flatMap { turns[it] }
    }
    private val credentials = Regex("验证码|校验码|动态密码|身份证|银行卡|API\\s*KEY|api[_-]?key|密钥|密码|token|secret|sk-[a-zA-Z0-9]{10,}", RegexOption.IGNORE_CASE)
    private val identityNumber = Regex("(?<!\\d)\\d{17}[\\dXx](?!\\d)")
    private val factPatterns = listOf(
        "称呼" to Regex("^(?:我叫|我的名字是|你可以叫我)\\s*(.{1,24})$"),
        "喜欢" to Regex("^(?:我喜欢|我爱好|我常玩)\\s*(.{1,40})$"),
        "不喜欢" to Regex("^(?:我不喜欢|我讨厌)\\s*(.{1,40})$"),
        "不喜欢" to Regex("^我(?:已经)?不再喜欢\\s*(.{1,40})$"),
        "喜欢" to Regex("^我(?:现在|其实|最)喜欢\\s*(.{1,40})$"),
        "近况" to Regex("^(?:我最近在玩|我最近在做|我正在做)\\s*(.{1,40})$"),
        "学习" to Regex("^(?:我最近在学|我正在学|我在学|我学的专业是|我的专业是)\\s*(.{1,60})$"),
        "项目" to Regex("^(?:我的项目是|我的项目叫|我正在开发|我在开发|我正在研究)\\s*(.{1,80})$"),
        "计划" to Regex("^(?:我计划|我打算|我的目标是)\\s*(.{1,80})$"),
        "饮食" to Regex("^我(?:(?:不吃|不能吃).{1,40}|对.{1,24}过敏)$"),
        "生日" to Regex("^(?:我的生日是|我生日是)\\s*(.{1,24})$"),
        "身份" to Regex("^(?:我是|我的职业是)\\s*(.{1,32})$")
    )

    fun capacity(value: Int): Int = value.coerceIn(4, MAX_MESSAGES).let { it - it % 2 }
    fun clean(value: String): String = value.replace('\u0000', ' ').trim().replace(Regex("\\s+"), " ").take(500)
    fun safeText(value: String): Boolean = value.isNotBlank() && !SafetyGuard.isSensitive(value) &&
        !credentials.containsMatchIn(value) && !identityNumber.containsMatchIn(value) &&
        !MessageDescriptionParser.isSystemInteraction(value) && !MessageDescriptionParser.isFileTransferStatus(value)

    fun context(
        profiles: Map<String, ChatMemoryProfile>,
        conversation: ChatMemoryConversation?,
        masterEnabled: Boolean,
        paused: Boolean = false
    ): ChatMemoryContext {
        if (!masterEnabled || paused || conversation == null) return ChatMemoryContext()
        val profile = profiles[conversation.key] ?: return ChatMemoryContext()
        if (!profile.enabled) return ChatMemoryContext()
        return ChatMemoryContext(profile.messages, if (conversation.isGroup) emptyList() else profile.facts, true)
    }

    fun legacyConversation(selected: String, owner: String): ChatMemoryConversation? {
        val chat = ChatMemoryConversation.of(selected, false) ?: return null
        val actualOwner = ReplyIdentity.normalizeChat(owner)
        return chat.takeIf { actualOwner.isBlank() || actualOwner == chat.name }
    }

    /** Existing choices and explicit removal always take precedence over defaults. */
    fun discoveredGroup(conversation: ChatMemoryConversation, existing: ChatMemoryProfile?,
                        masterEnabled: Boolean, paused: Boolean, excluded: Boolean, profileCount: Int): ChatMemoryProfile? =
        if (existing == null && conversation.isGroup && masterEnabled && !paused && !excluded && profileCount < MAX_CHATS)
            ChatMemoryProfile(conversation, enabled = true) else null

    /** 配置导入只改开关和容量，不能用备份里的数据覆盖手机上已保存的正文。 */
    fun restoreSettings(existing: ChatMemoryProfile, enabled: Boolean, maxMessages: Int): ChatMemoryProfile =
        existing.copy(enabled = enabled).resized(maxMessages)

    internal fun extractFacts(user: String, now: Long): List<ChatMemoryFact> {
        // 引号可能跨逗号和多句，不能把中间没有引号的一句误当成当前人的陈述。
        if (user.any { it in "“”\"「」『』" } ||
            Regex("(?:他|她|别人|对方)说[：:]?|(?:转述|举例|假设)[：:]?").containsMatchIn(user)) return emptyList()
        val result = mutableListOf<ChatMemoryFact>()
        // 只认独立的第一人称陈述；问句、引述、假设和别人的话仍留在近期往来，不能升级为事实。
        Regex("[^，,。！？!?\\n]+[，,。！？!?]?").findAll(user).forEach { sentence ->
            val raw = sentence.value.trim()
            if (raw.endsWith('？') || raw.endsWith('?')) return@forEach
            val statement = raw.trimEnd('，', ',', '。', '.', '！', '!').trim()
                .replace(Regex("^(?:请)?(?:帮我)?记住[：:，,]?\\s*"), "")
            if (statement.any { it in "“”\"「」『』" } ||
                Regex("(?:吗|么|呢)$|^(?:如果|假如|要是)|我(?:以前|曾经|可能|也许|大概|好像)|我是不是|我叫(?:你|他|她)|我是(?:不是|觉得|说|想|希望)")
                    .containsMatchIn(statement)) return@forEach
            factPatterns.forEach patternLoop@ { (key, pattern) ->
                val match = pattern.find(statement) ?: return@patternLoop
                val value = (if (key == "饮食") statement.removePrefix("我") else clean(match.groupValues[1]))
                    .trim(' ', '，', ',', '。', '.', '！', '!', '？', '?').take(MAX_FACT_TEXT)
                if (value.length >= (if (key == "称呼") 1 else 2) && value !in setOf("什么", "怎么", "哪里", "吗", "呢") && safeText(value)) {
                    result += ChatMemoryFact(key, "$key：$value", now, clean(statement))
                }
            }
        }
        return result.distinctBy { it.key to it.text }
    }

    internal fun mergeFact(existing: List<ChatMemoryFact>, fact: ChatMemoryFact): List<ChatMemoryFact> {
        if (existing.any { it.key.startsWith("手动:${fact.key}:") }) return existing
        val multiple = fact.key in setOf("喜欢", "不喜欢", "学习", "项目", "计划", "饮食")
        val opposite = if (fact.key == "喜欢") "不喜欢" else "喜欢"
        val value = fact.text.substringAfter('：')
        val merged = existing.filterNot {
            if (multiple) (it.key == fact.key && it.text == fact.text) ||
                (fact.key in setOf("喜欢", "不喜欢") && it.key == opposite && it.text.substringAfter('：') == value)
            else it.key == fact.key
        } + fact
        val manual = merged.filter { it.key.startsWith("手动:") }
        val core = merged.filter { it.key in setOf("称呼", "身份", "生日") }
            .takeLast((MAX_FACTS - manual.size).coerceAtLeast(0))
        return manual + core + merged.filterNot { it.key.startsWith("手动:") || it in core }
            .takeLast((MAX_FACTS - manual.size - core.size).coerceAtLeast(0))
    }

    /** 保存容量与请求预算独立：核心身份少量常驻，其余按本轮话题检索。 */
    fun relevantFacts(facts: List<ChatMemoryFact>, incoming: String): List<ChatMemoryFact> {
        val safe = facts.filter { safeText(it.text) }
        val terms = searchTerms(incoming)
        val categories = mapOf(
            "称呼" to listOf("名字", "叫什么", "称呼"), "身份" to listOf("职业", "身份", "工作"),
            "喜欢" to listOf("爱好", "兴趣", "喜欢"), "不喜欢" to listOf("讨厌", "不喜欢"),
            "学习" to listOf("学习", "专业", "学什么", "学的"), "项目" to listOf("项目", "开发", "进展"),
            "计划" to listOf("计划", "打算", "目标"), "饮食" to listOf("饮食", "吃什么", "忌口", "过敏"),
            "生日" to listOf("生日", "出生")
        ).filterValues { words -> words.any(incoming::contains) }.keys
        val core = safe.filter { it.key == "称呼" || it.key == "身份" ||
            it.key.startsWith("手动:称呼:") || it.key.startsWith("手动:身份:") }.takeLast(3)
        val ranked = safe.filter { it !in core }.map { fact ->
            val category = if (fact.key.startsWith("手动:")) fact.key.substringAfter(':').substringBefore(':') else fact.key
            val score = searchTerms(fact.text + " " + fact.source).intersect(terms).size + if (category in categories) 2 else 0
            fact to score
        }.filter { it.second > 0 }.sortedWith(compareByDescending<Pair<ChatMemoryFact, Int>> { it.second }
            .thenByDescending { it.first.key.startsWith("手动:") }.thenByDescending { it.first.at }).map { it.first }
        val fallback = safe.filter { it !in core && it !in ranked }
            .sortedWith(compareByDescending<ChatMemoryFact> { it.key.startsWith("手动:") }.thenByDescending { it.at }).take(3)
        var budget = 1200
        return (core + ranked + fallback).distinct().take(MAX_CONTEXT_FACTS).filter {
            if (it.text.length > budget) false else { budget -= it.text.length; true }
        }
    }

    /** 最近六轮必带；更早的往来按话题检索，总计最多三十条消息。 */
    fun relevantMessages(messages: List<ChatMemoryMessage>, incoming: String): List<ChatMemoryMessage> {
        if (messages.size <= 12) return messages
        // 存储正常情况下是成对消息；残缺的旧存档保守地只取末尾。
        if (messages.size % 2 != 0 || messages.chunked(2).any { it[0].role != "user" || it[1].role != "assistant" }) {
            return messages.takeLast(MAX_CONTEXT_MESSAGES)
        }
        val turns = messages.chunked(2)
        val recentStart = (turns.size - 6).coerceAtLeast(0)
        val terms = searchTerms(incoming)
        val relevant = turns.take(recentStart).mapIndexed { index, turn ->
            // 检索依据是对方实际说过的话，不能让 AI 自己反复提的话题抬高权重。
            index to searchTerms(turn.first().text).intersect(terms).size
        }.filter { it.second >= 1 }.sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenByDescending { it.first })
            .take((MAX_CONTEXT_MESSAGES - 12) / 2).map { it.first }
        val indices = (relevant + (recentStart until turns.size)).distinct().sorted()
        return indices.flatMap { turns[it] }.takeLast(MAX_CONTEXT_MESSAGES)
    }

    private fun searchTerms(value: String): Set<String> {
        val parts = Regex("[\\p{L}\\p{N}]+").findAll(value.lowercase()).map { it.value }.toList()
        return parts.flatMap { if (it.length > 1) it.windowed(2) else emptyList() }.toSet() -
            setOf("什么", "怎么", "么样", "怎样", "今天", "你好", "我喜", "喜欢", "你呢", "好吗", "一下", "这个", "那个", "可以", "知道")
    }
}
