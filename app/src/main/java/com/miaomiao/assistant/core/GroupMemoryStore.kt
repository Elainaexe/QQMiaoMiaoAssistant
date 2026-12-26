package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.ReplyIdentity
import org.json.JSONArray
import org.json.JSONObject

/** 群聊临时记忆（10 分钟滚动窗口）与成员兴趣永久记忆的本地存储。 */
object GroupMemoryStore {
    private data class State(
        val cfg: AppConfig,
        val temp: LinkedHashMap<String, GroupMemoryPolicy.TempGroup>,
        val members: LinkedHashMap<String, LinkedHashMap<String, List<GroupMemoryPolicy.MemberFact>>>,
        val persistedTempAt: HashMap<String, Long>
    )

    private var cache: State? = null

    @Synchronized
    private fun state(cfg: AppConfig): State {
        val current = cache
        if (current != null && current.cfg === cfg) return current
        val temp = LinkedHashMap<String, GroupMemoryPolicy.TempGroup>()
        runCatching {
            val root = JSONObject(cfg.aiGroupTempMemoryJson)
            root.keys().forEach { key ->
                val item = root.optJSONObject(key) ?: return@forEach
                val arr = item.optJSONArray("messages") ?: JSONArray()
                val messages = (0 until arr.length()).mapNotNull { index ->
                    val m = arr.optJSONObject(index) ?: return@mapNotNull null
                    val text = m.optString("t")
                    val at = m.optLong("a", 0L)
                    if (text.isBlank() || at <= 0L) null else GroupMemoryPolicy.TempMessage(
                        m.optString("s").takeIf { it.isNotBlank() }, text, at, m.optBoolean("o", false))
                }.takeLast(GroupMemoryPolicy.MAX_TEMP_MESSAGES)
                temp[key] = GroupMemoryPolicy.TempGroup(messages, item.optLong("refreshedAt", 0L))
            }
        }
        val members = LinkedHashMap<String, LinkedHashMap<String, List<GroupMemoryPolicy.MemberFact>>>()
        runCatching {
            val root = JSONObject(cfg.aiGroupMemberMemoryJson)
            root.keys().forEach { groupKey ->
                val group = root.optJSONObject(groupKey) ?: return@forEach
                val map = LinkedHashMap<String, List<GroupMemoryPolicy.MemberFact>>()
                group.keys().forEach { member ->
                    val arr = group.optJSONArray(member) ?: return@forEach
                    val facts = (0 until arr.length()).mapNotNull { index ->
                        val f = arr.optJSONObject(index) ?: return@mapNotNull null
                        val key = f.optString("k")
                        val text = f.optString("t")
                        if (key.isBlank() || text.isBlank()) null else GroupMemoryPolicy.MemberFact(
                            key, text, f.optLong("a", 0L), f.optString("src"))
                    }
                    if (facts.isNotEmpty()) map[member] = facts.takeLast(GroupMemoryPolicy.MAX_FACTS_PER_MEMBER)
                }
                members[groupKey] = map
            }
        }
        val fresh = State(cfg, temp, members, HashMap())
        cache = fresh
        return fresh
    }

    @Synchronized
    fun observe(cfg: AppConfig, chat: String, messages: List<GroupConversationSamples.Message>, now: Long) {
        if (!cfg.aiMemoryEnabled || cfg.silentMode || cfg.emergencyStop) return
        val groupKey = ReplyIdentity.normalizeChat(chat)
        if (groupKey.isBlank()) return
        val incoming = messages.map {
            GroupMemoryPolicy.TempMessage(GroupSpeakerPolicy.cleanName(it.sender), it.text,
                if (it.at > 0) it.at else now, it.outgoing)
        }
        val state = state(cfg)
        val old = state.temp[groupKey] ?: GroupMemoryPolicy.TempGroup()
        val merged = GroupMemoryPolicy.merge(old, incoming, now)
        if (GroupMemoryPolicy.dueRefresh(old, now)) {
            val extracted = GroupMemoryPolicy.extract(old.messages + incoming, now)
            if (extracted.isNotEmpty()) {
                val groupFacts = state.members.getOrPut(groupKey) { LinkedHashMap() }
                extracted.forEach { (member, facts) ->
                    groupFacts[member] = GroupMemoryPolicy.mergeFacts(groupFacts[member].orEmpty(), facts)
                }
                while (groupFacts.size > GroupMemoryPolicy.MAX_MEMBERS_PER_GROUP) groupFacts.remove(groupFacts.keys.first())
                saveMembers(cfg, state)
                HistoryLog.add("群聊永久记忆[$chat]：从临时记忆提取 ${extracted.size} 位成员的 " +
                    "${extracted.values.sumOf { it.size }} 条兴趣/近况")
            }
            state.temp[groupKey] = merged.copy(refreshedAt = now)
            while (state.temp.size > GroupMemoryPolicy.MAX_GROUPS) state.temp.remove(state.temp.keys.first())
            saveTemp(cfg, state, groupKey)
        } else {
            state.temp[groupKey] = merged
            if (now - (state.persistedTempAt[groupKey] ?: 0L) >= 20_000L) saveTemp(cfg, state, groupKey)
        }
    }

    /** 首进群优先用的临时上文；排除当前屏已经看到的消息，避免重复。 */
    @Synchronized
    fun tempContext(cfg: AppConfig, chat: String, now: Long,
                    exclude: List<GroupConversationSamples.Message> = emptyList()): List<GroupConversationSamples.Message> {
        if (!cfg.aiMemoryEnabled || cfg.silentMode || cfg.emergencyStop) return emptyList()
        val state = state(cfg)
        val group = state.temp[ReplyIdentity.normalizeChat(chat)] ?: return emptyList()
        val excluded = exclude.map { Triple(it.sender, it.text.trim(), it.outgoing) }.toSet()
        return group.messages
            .filter { now - it.at in 0..GroupMemoryPolicy.TEMP_TTL_MS && !it.outgoing && it.sender != null &&
                Triple(it.sender, it.text.trim(), it.outgoing) !in excluded }
            .takeLast(20)
            .map { GroupConversationSamples.Message(it.text, it.sender, it.at, liveAppend = false,
                outgoing = it.outgoing, isNew = false) }
    }

    @Synchronized
    fun memberBrief(cfg: AppConfig, chat: String, member: String?): String {
        if (!cfg.aiMemoryEnabled || cfg.silentMode || cfg.emergencyStop) return ""
        val name = GroupSpeakerPolicy.cleanName(member) ?: return ""
        val facts = state(cfg).members[ReplyIdentity.normalizeChat(chat)]?.get(name).orEmpty()
        return GroupMemoryPolicy.brief(facts)
    }

    @Synchronized
    fun clearAll(cfg: AppConfig) {
        cache = null
        cfg.aiGroupTempMemoryJson = "{}"
        cfg.aiGroupMemberMemoryJson = "{}"
    }

    @Synchronized
    fun forgetGroup(cfg: AppConfig, chat: String) {
        val key = ReplyIdentity.normalizeChat(chat)
        val state = state(cfg)
        state.temp.remove(key)
        state.members.remove(key)
        saveTemp(cfg, state, key)
        saveMembers(cfg, state)
    }

    private fun saveTemp(cfg: AppConfig, state: State, changedKey: String) {
        val root = JSONObject()
        state.temp.forEach { (key, group) ->
            root.put(key, JSONObject()
                .put("refreshedAt", group.refreshedAt)
                .put("messages", JSONArray(group.messages.map { JSONObject()
                    .put("s", it.sender ?: "").put("t", it.text).put("a", it.at).put("o", it.outgoing) })))
        }
        cfg.aiGroupTempMemoryJson = root.toString()
        state.persistedTempAt[changedKey] = System.currentTimeMillis()
    }

    private fun saveMembers(cfg: AppConfig, state: State) {
        val root = JSONObject()
        state.members.forEach { (groupKey, members) ->
            root.put(groupKey, JSONObject().apply {
                members.forEach { (member, facts) ->
                    put(member, JSONArray(facts.map { JSONObject()
                        .put("k", it.key).put("t", it.text).put("a", it.at).put("src", it.source) }))
                }
            })
        }
        cfg.aiGroupMemberMemoryJson = root.toString()
    }
}
