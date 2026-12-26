package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** 本地档案按“类型 + 完整会话标题”隔离，群聊只记近期往来，不建立成员个人档案。 */
object ChatMemoryStore {
    private const val MAX_KNOWN_CHATS = 200

    @Synchronized
    fun prepare(cfg: AppConfig) {
        if (cfg.aiMemoryMigrated) return
        val profiles = readProfiles(cfg)
        // 第一版 owner 与选中聊天不一致时不能挪用旧正文。
        val legacy = ChatMemoryPolicy.legacyConversation(cfg.aiMemoryChat, cfg.aiMemoryOwner)
        if (legacy != null && legacy.key !in profiles && profiles.size < ChatMemoryPolicy.MAX_CHATS) {
            val content = parseLegacy(cfg.aiMemoryJson)
            profiles[legacy.key] = ChatMemoryProfile(
                legacy, enabled = true, messages = content.first, facts = content.second,
                updatedAt = cfg.aiMemoryUpdatedAt.coerceAtLeast(0L)
            )
        }
        cfg.completeAiMemoryMigration(encodeProfiles(profiles).toString())
    }

    @Synchronized
    fun context(cfg: AppConfig, chat: String, isGroup: Boolean? = false): ChatMemoryContext {
        prepare(cfg)
        return ChatMemoryPolicy.context(
            readProfiles(cfg), ChatMemoryConversation.of(chat, isGroup), cfg.aiMemoryEnabled,
            cfg.silentMode || cfg.emergencyStop
        )
    }

    /** 用户可纠正/补充长期信息；不会修改开关或近期消息，也不创建群成员档案。 */
    @Synchronized
    fun saveFact(cfg: AppConfig, conversation: ChatMemoryConversation, original: ChatMemoryFact?, text: String): Boolean {
        if (conversation.isGroup || text.trim().length !in 2..ChatMemoryPolicy.MAX_FACT_TEXT || !ChatMemoryPolicy.safeText(text)) return false
        prepare(cfg)
        val profiles = readProfiles(cfg)
        val old = profiles[conversation.key] ?: run {
            if (profiles.size >= ChatMemoryPolicy.MAX_CHATS) return false
            ChatMemoryProfile(conversation)
        }
        if (original != null && original !in old.facts) return false
        val nextFacts = old.facts.filterNot { it == original }
        if (nextFacts.size >= ChatMemoryPolicy.MAX_FACTS && nextFacts.all { it.key.startsWith("手动:") }) return false
        // 已编辑的自动事实变为手动条目，后续自动提取不能覆盖用户的修正。
        val newKey = original?.key?.takeIf { it.startsWith("手动:") } ?: "手动:${original?.key ?: "备注"}:${UUID.randomUUID()}"
        profiles[conversation.key] = old.copy(facts = ChatMemoryPolicy.mergeFact(nextFacts, ChatMemoryFact(newKey,
            ChatMemoryPolicy.clean(text), System.currentTimeMillis(), "用户手动确认")), updatedAt = System.currentTimeMillis())
        writeProfiles(cfg, profiles)
        HistoryLog.add("聊天记忆[${conversation.label}]：已保存一条用户确认的长期信息")
        return true
    }

    @Synchronized
    fun removeFact(cfg: AppConfig, conversation: ChatMemoryConversation, fact: ChatMemoryFact) {
        prepare(cfg)
        val profiles = readProfiles(cfg)
        val old = profiles[conversation.key] ?: return
        if (fact !in old.facts) return
        profiles[conversation.key] = old.copy(facts = old.facts.filterNot { it == fact }, updatedAt = System.currentTimeMillis())
        writeProfiles(cfg, profiles)
    }

    @Synchronized
    fun appendTurn(
        cfg: AppConfig, chat: String, incoming: String, reply: String,
        isGroup: Boolean? = false, now: Long = System.currentTimeMillis()
    ) {
        if (!cfg.aiMemoryEnabled || cfg.silentMode || cfg.emergencyStop) return
        val conversation = ChatMemoryConversation.of(chat, isGroup) ?: return
        prepare(cfg)
        val profiles = readProfiles(cfg)
        val old = profiles[conversation.key] ?: return
        val next = old.remember(incoming, reply, now)
        if (next == old) return
        profiles[conversation.key] = next
        writeProfiles(cfg, profiles)
        HistoryLog.add("聊天记忆[${conversation.label}]：已保存 ${next.messages.size} 条往来、${next.facts.size} 条长期信息")
    }

    /** Only selected memories may ingest observed history; no fact extraction from historical snippets. */
    @Synchronized fun appendObserved(cfg: AppConfig, conversation: ChatMemoryConversation, message: ChatMemoryMessage) {
        if (!cfg.aiMemoryEnabled || cfg.silentMode || cfg.emergencyStop || message.role !in setOf("user", "assistant") ||
            message.at <= 0 || !ChatMemoryPolicy.safeText(message.text)) return
        prepare(cfg)
        val profiles = readProfiles(cfg)
        val old = profiles[conversation.key]?.takeIf { it.enabled } ?: return
        if (old.messages.any { it.role == message.role && it.text == message.text && kotlin.math.abs(it.at - message.at) < 60_000 }) return
        profiles[conversation.key] = old.copy(messages = (old.messages + message.copy(text = ChatMemoryPolicy.clean(message.text)))
            .sortedBy { it.at }.takeLast(ChatMemoryPolicy.capacity(old.maxMessages)), updatedAt = System.currentTimeMillis())
        writeProfiles(cfg, profiles)
    }

    /** 各聊天的选择独立于总开关；暂停总开关不删除勾选或正文。 */
    @Synchronized
    fun isSelected(cfg: AppConfig, conversation: ChatMemoryConversation): Boolean {
        prepare(cfg)
        return readProfiles(cfg)[conversation.key]?.enabled == true
    }

    @Synchronized
    fun configure(cfg: AppConfig, conversation: ChatMemoryConversation, enabled: Boolean, maxMessages: Int): Boolean {
        prepare(cfg)
        val profiles = readProfiles(cfg)
        val existing = profiles[conversation.key]
        if (existing == null && profiles.size >= ChatMemoryPolicy.MAX_CHATS) return false
        profiles[conversation.key] = (existing ?: ChatMemoryProfile(conversation))
            .copy(enabled = enabled).resized(maxMessages)
        writeProfiles(cfg, profiles)
        noteChat(cfg, conversation.name, conversation.isGroup)
        return true
    }

    @Synchronized
    fun profile(cfg: AppConfig, conversation: ChatMemoryConversation): ChatMemoryProfile {
        prepare(cfg)
        return readProfiles(cfg)[conversation.key] ?: ChatMemoryProfile(conversation, maxMessages = ChatMemoryPolicy.defaultCapacity(conversation.isGroup))
    }

    @Synchronized
    fun allProfiles(cfg: AppConfig): List<ChatMemoryProfile> {
        prepare(cfg)
        return readProfiles(cfg).values.toList()
    }

    @Synchronized
    fun clearChat(cfg: AppConfig, conversation: ChatMemoryConversation) {
        prepare(cfg)
        val profiles = readProfiles(cfg)
        profiles[conversation.key]?.let { profiles[conversation.key] = it.cleared() }
        writeProfiles(cfg, profiles)
        GroupMemoryStore.forgetGroup(cfg, conversation.name)
        AiReply.forgetConversation(conversation)
        HistoryLog.add("聊天记忆[${conversation.label}]：已清空")
    }

    @Synchronized
    fun clearAll(cfg: AppConfig) {
        prepare(cfg)
        writeProfiles(cfg, readProfiles(cfg).mapValues { it.value.cleared() })
        GroupMemoryStore.clearAll(cfg)
        AiReply.forgetAllConversations()
        HistoryLog.add("聊天记忆：已清空全部聊天内容，保留各聊天开关")
    }

    /** 删除档案以释放容量；候选仍可保留，未来可以重新开启。 */
    @Synchronized
    fun removeChat(cfg: AppConfig, conversation: ChatMemoryConversation) {
        prepare(cfg)
        val profiles = readProfiles(cfg)
        profiles.remove(conversation.key)
        writeProfiles(cfg, profiles)
        cfg.aiMemoryAutoExcluded = cfg.aiMemoryAutoExcluded + conversation.key
        GroupMemoryStore.forgetGroup(cfg, conversation.name)
        AiReply.forgetConversation(conversation)
        HistoryLog.add("聊天记忆[${conversation.label}]：已移除档案")
    }

    fun updatedLabel(profile: ChatMemoryProfile): String {
        if (profile.messages.isEmpty() && profile.facts.isEmpty()) return "还没有记忆内容"
        val time = if (profile.updatedAt > 0L) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(profile.updatedAt))
        } else "未知"
        return "已记住 ${profile.messages.size}/${profile.maxMessages} 条消息 · 长期信息 ${profile.facts.size} 条\n最近更新 $time"
    }

    /** New confirmed groups default to local dialogue memory; private chats stay opt-in. */
    @Synchronized
    fun noteChat(cfg: AppConfig, chat: String, isGroup: Boolean?) {
        val conversation = ChatMemoryConversation.of(chat, isGroup) ?: return
        prepare(cfg)
        val profiles = readProfiles(cfg)
        ChatMemoryPolicy.discoveredGroup(conversation, profiles[conversation.key], cfg.aiMemoryEnabled,
            cfg.silentMode || cfg.emergencyStop, conversation.key in cfg.aiMemoryAutoExcluded, profiles.size)?.let {
            profiles[conversation.key] = it
            writeProfiles(cfg, profiles)
            HistoryLog.add("聊天记忆[${conversation.label}]：新群默认开启，最多 ${it.maxMessages} 条往来；可在管理页关闭或清空")
        }
        val old = readKnown(cfg)
        if (conversation in old) return
        cfg.aiMemoryKnownConversationsJson = JSONArray((old + conversation).takeLast(MAX_KNOWN_CHATS)
            .map { JSONObject().put("name", it.name).put("isGroup", it.isGroup) }).toString()
    }

    @Synchronized
    fun selectionCandidates(cfg: AppConfig): List<ChatMemoryConversation> {
        prepare(cfg)
        val configured = readProfiles(cfg).values.map { it.conversation }
        val known = readKnown(cfg)
        val inferred = cfg.chatTypeMemory.keys.mapNotNull { name ->
            // 过期或弱证据不作为已确认类型；可以先进入 QQ 会话重新识别。
            ChatMemoryConversation.of(name, cfg.chatTypeOf(name))
        }
        return (configured + known +
            cfg.manualPrivates.mapNotNull { ChatMemoryConversation.of(it, false) } +
            cfg.manualGroups.mapNotNull { ChatMemoryConversation.of(it, true) } + inferred)
            .distinctBy { it.key }
    }

    /** 分享备份只含开关和容量，绝不包含 messages / facts。 */
    @Synchronized
    fun exportSettings(cfg: AppConfig): JSONObject {
        prepare(cfg)
        return JSONObject().apply {
            readProfiles(cfg).values.forEach { profile ->
                put(profile.conversation.key, JSONObject()
                    .put("name", profile.conversation.name).put("isGroup", profile.conversation.isGroup)
                    .put("enabled", profile.enabled).put("maxMessages", profile.maxMessages))
            }
        }
    }

    @Synchronized
    fun importSettings(cfg: AppConfig, imported: JSONObject) {
        prepare(cfg)
        val profiles = readProfiles(cfg)
        imported.keys().forEach { key ->
            val settings = imported.optJSONObject(key) ?: return@forEach
            val conversation = decodeConversation(key, settings) ?: return@forEach
            val existing = profiles[conversation.key]
            if (existing == null && profiles.size >= ChatMemoryPolicy.MAX_CHATS) return@forEach
            profiles[conversation.key] = ChatMemoryPolicy.restoreSettings(
                existing ?: ChatMemoryProfile(conversation),
                settings.optBoolean("enabled", existing?.enabled ?: false),
                settings.optInt("maxMessages", existing?.maxMessages ?: ChatMemoryPolicy.DEFAULT_MESSAGES)
            )
        }
        writeProfiles(cfg, profiles)
    }

    private fun readKnown(cfg: AppConfig): List<ChatMemoryConversation> {
        val typed = runCatching {
            val arr = JSONArray(cfg.aiMemoryKnownConversationsJson)
            (0 until arr.length()).mapNotNull { i ->
                val item = arr.optJSONObject(i) ?: return@mapNotNull null
                if (!item.has("isGroup")) return@mapNotNull null
                ChatMemoryConversation.of(item.optString("name"), item.optBoolean("isGroup"))
            }
        }.getOrDefault(emptyList())
        val legacy = cfg.aiMemoryKnownChats.mapNotNull { ChatMemoryConversation.of(it, false) }
        return (legacy + typed).distinctBy { it.key }.takeLast(MAX_KNOWN_CHATS)
    }

    private fun readProfiles(cfg: AppConfig): LinkedHashMap<String, ChatMemoryProfile> {
        val result = LinkedHashMap<String, ChatMemoryProfile>()
        val root = runCatching { JSONObject(cfg.aiMemoryProfilesJson) }.getOrDefault(JSONObject())
        root.keys().forEach { key ->
            val item = root.optJSONObject(key) ?: return@forEach
            val conversation = decodeConversation(key, item) ?: return@forEach
            if (result.size >= ChatMemoryPolicy.MAX_CHATS) return@forEach
            val max = ChatMemoryPolicy.capacity(item.optInt("maxMessages", ChatMemoryPolicy.DEFAULT_MESSAGES))
            // 兼容本轮最初的 name -> {json: "..."} 结构。
            val content = if (item.has("json")) parseLegacy(item.optString("json")) else
                parseContent(item, max, conversation.isGroup)
            result[conversation.key] = ChatMemoryProfile(
                conversation, item.optBoolean("enabled", false), max,
                content.first.takeLast(max), if (conversation.isGroup) emptyList() else content.second,
                item.optLong("updatedAt", 0L).coerceAtLeast(0L)
            )
        }
        return result
    }

    private fun decodeConversation(key: String, item: JSONObject): ChatMemoryConversation? {
        val group = when {
            key.startsWith("group:") -> true
            key.startsWith("private:") -> false
            item.has("isGroup") -> item.optBoolean("isGroup")
            else -> false // 旧版只有私聊
        }
        val name = if (key.startsWith("group:") || key.startsWith("private:")) key.substringAfter(':')
            else item.optString("name", key)
        return ChatMemoryConversation.of(name, group)
    }

    private fun parseLegacy(raw: String): Pair<List<ChatMemoryMessage>, List<ChatMemoryFact>> = runCatching {
        val root = if (raw.trim().startsWith("[")) JSONObject().put("messages", JSONArray(raw)) else JSONObject(raw)
        parseContent(root, 20, false)
    }.getOrDefault(emptyList<ChatMemoryMessage>() to emptyList())

    private fun parseContent(root: JSONObject, max: Int, group: Boolean): Pair<List<ChatMemoryMessage>, List<ChatMemoryFact>> {
        val messages = root.optJSONArray("messages") ?: JSONArray()
        val parsedMessages = (0 until messages.length()).mapNotNull { i ->
            val item = messages.optJSONObject(i) ?: return@mapNotNull null
            val role = item.optString("role")
            val raw = item.optString("text")
            if (role !in setOf("user", "assistant") || !ChatMemoryPolicy.safeText(raw)) return@mapNotNull null
            ChatMemoryMessage(role, ChatMemoryPolicy.clean(raw), item.optLong("at", 0L).coerceAtLeast(0L))
        }.takeLast(max)
        val facts = if (group) JSONArray() else root.optJSONArray("facts") ?: JSONArray()
        val parsedFacts = (0 until facts.length()).mapNotNull { i ->
            val item = facts.optJSONObject(i) ?: return@mapNotNull null
            val key = ChatMemoryPolicy.clean(item.optString("key")).take(100)
            val raw = item.optString("text")
            if (key.isBlank() || !ChatMemoryPolicy.safeText(raw)) return@mapNotNull null
            val source = item.optString("source").takeIf { ChatMemoryPolicy.safeText(it) }.orEmpty()
            ChatMemoryFact(key, ChatMemoryPolicy.clean(raw).take(ChatMemoryPolicy.MAX_FACT_TEXT),
                item.optLong("at", 0L).coerceAtLeast(0L), ChatMemoryPolicy.clean(source))
        }.distinctBy { it.key to it.text }.takeLast(ChatMemoryPolicy.MAX_FACTS)
        return parsedMessages to parsedFacts
    }

    private fun encodeProfiles(profiles: Map<String, ChatMemoryProfile>): JSONObject = JSONObject().apply {
        profiles.values.forEach { profile ->
            put(profile.conversation.key, JSONObject()
                .put("version", 4)
                .put("name", profile.conversation.name).put("isGroup", profile.conversation.isGroup)
                .put("enabled", profile.enabled).put("maxMessages", profile.maxMessages)
                .put("updatedAt", profile.updatedAt)
                .put("messages", JSONArray(profile.messages.map { JSONObject()
                    .put("role", it.role).put("text", it.text).put("at", it.at) }))
                .put("facts", JSONArray(profile.facts.map { JSONObject()
                    .put("key", it.key).put("text", it.text).put("at", it.at).put("source", it.source) })))
        }
    }

    private fun writeProfiles(cfg: AppConfig, profiles: Map<String, ChatMemoryProfile>) {
        cfg.aiMemoryProfilesJson = encodeProfiles(profiles).toString()
    }
}
