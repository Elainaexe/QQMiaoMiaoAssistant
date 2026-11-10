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
data class ChatMemoryFact(val key: String, val text: String, val at: Long)
data class ChatMemoryContext(
    val messages: List<ChatMemoryMessage> = emptyList(),
    val facts: List<ChatMemoryFact> = emptyList(),
    val enabled: Boolean = false
)

data class ChatMemoryProfile(
    val conversation: ChatMemoryConversation,
    val enabled: Boolean = false,
    val maxMessages: Int = 20,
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
        if (!conversation.isGroup) ChatMemoryPolicy.extractFacts(incoming.take(500), now).forEach { fact ->
            nextFacts = ChatMemoryPolicy.mergeFact(nextFacts, fact)
        }
        return copy(messages = next, facts = nextFacts.takeLast(ChatMemoryPolicy.MAX_FACTS), updatedAt = now.coerceAtLeast(0L))
    }
}

/** 纯 Kotlin 逻辑，便于离线检验会话隔离、容量、迁移归属和敏感内容过滤。 */
object ChatMemoryPolicy {
    const val MAX_CHATS = 100
    const val MAX_FACTS = 16
    const val MAX_CONTEXT_MESSAGES = 20
    private val credentials = Regex("验证码|校验码|动态密码|身份证|银行卡|API\\s*KEY|api[_-]?key|密钥|密码|token|secret|sk-[a-zA-Z0-9]{10,}", RegexOption.IGNORE_CASE)
    private val identityNumber = Regex("(?<!\\d)\\d{17}[\\dXx](?!\\d)")
    private val factPatterns = listOf(
        "称呼" to Regex("^(?:我叫|我的名字是|你可以叫我)\\s*(.{1,24})$"),
        "喜欢" to Regex("^(?:我喜欢|我爱好|我常玩)\\s*(.{1,40})$"),
        "不喜欢" to Regex("^(?:我不喜欢|我讨厌)\\s*(.{1,40})$"),
        "近况" to Regex("^(?:我最近在玩|我最近在做|我正在做)\\s*(.{1,40})$"),
        "身份" to Regex("^(?:我是|我的职业是)\\s*(.{1,32})$")
    )

    fun capacity(value: Int): Int = value.coerceIn(4, 100).let { it - it % 2 }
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
            if (statement.any { it in "“”\"「」『』" } ||
                Regex("(?:吗|么|呢)$|^(?:如果|假如|要是)|我(?:以前|曾经)|我是不是|我叫(?:你|他|她)|我是(?:不是|觉得|说|想|希望)")
                    .containsMatchIn(statement)) return@forEach
            factPatterns.forEach patternLoop@ { (key, pattern) ->
                val match = pattern.find(statement) ?: return@patternLoop
                val value = clean(match.groupValues[1]).trim(' ', '，', ',', '。', '.', '！', '!', '？', '?').take(80)
                if (value.length >= 2 && value !in setOf("什么", "怎么", "哪里", "吗", "呢") && safeText(value)) {
                    result += ChatMemoryFact(key, "$key：$value", now)
                }
            }
        }
        return result.distinctBy { it.key to it.text }
    }

    internal fun mergeFact(existing: List<ChatMemoryFact>, fact: ChatMemoryFact): List<ChatMemoryFact> {
        if (existing.any { it.key.startsWith("手动:${fact.key}:") }) return existing
        val preferences = fact.key in setOf("喜欢", "不喜欢")
        val opposite = if (fact.key == "喜欢") "不喜欢" else "喜欢"
        val value = fact.text.substringAfter('：')
        val merged = existing.filterNot {
            if (preferences) (it.key == fact.key && it.text == fact.text) ||
                (it.key == opposite && it.text.substringAfter('：') == value)
            else it.key == fact.key
        } + fact
        val manual = merged.filter { it.key.startsWith("手动:") }
        return manual + merged.filterNot { it.key.startsWith("手动:") }.takeLast((MAX_FACTS - manual.size).coerceAtLeast(0))
    }

    /** 最近六轮必带；更早的往来只挑和当前正文相关的四轮，保持角色顺序且限制请求体积。 */
    fun relevantMessages(messages: List<ChatMemoryMessage>, incoming: String): List<ChatMemoryMessage> {
        if (messages.size <= MAX_CONTEXT_MESSAGES) return messages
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
            .take(4).map { it.first }
        val indices = (relevant + (recentStart until turns.size)).distinct().sorted()
        return indices.flatMap { turns[it] }.takeLast(MAX_CONTEXT_MESSAGES)
    }

    private fun searchTerms(value: String): Set<String> {
        val parts = Regex("[\\p{L}\\p{N}]+").findAll(value.lowercase()).map { it.value }.toList()
        return parts.flatMap { if (it.length > 1) it.windowed(2) else emptyList() }.toSet() -
            setOf("什么", "怎么", "么样", "怎样", "今天", "你好", "我喜", "喜欢", "你呢", "好吗", "一下", "这个", "那个", "可以", "知道")
    }
}
