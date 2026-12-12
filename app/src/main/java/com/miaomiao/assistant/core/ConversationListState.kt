package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

/** 列表没有 QQ ID；至少把同名频道和真正会话分开，不能相互覆盖快照或解除冷却。 */
class ConversationListState {
    data class Row(val name: String, val preview: String, val channel: Boolean = false,
                   val mentioned: Boolean = false, val unread: Int = 0) {
        val key: String get() = key(name, channel)
        val content: String get() = "${preview.trim().replace(Regex("\\s+"), " ")}\u0001$mentioned\u0001${if (mentioned) unread else 0}"
    }
    data class Cooldown(val startedAt: Long, val until: Long, val content: String?)
    data class Decision(val cooling: Boolean, val contentChanged: Boolean = false)
    private val snapshots = LinkedHashMap<String, String>()
    private val cooldowns = LinkedHashMap<String, Cooldown>()

    companion object {
        fun key(name: String, channel: Boolean = false): String =
            (if (channel) "channel:" else "chat:") + ReplyIdentity.normalizeChat(name)
    }

    fun remember(row: Row) {
        snapshots[row.key] = row.content
        while (snapshots.size > 200) snapshots.remove(snapshots.keys.first())
    }

    fun changed(row: Row): Boolean = snapshots[row.key]?.let { it != row.content } == true

    fun seed(row: Row) {
        if (row.key !in snapshots) remember(row)
    }

    fun forget(name: String) { snapshots.remove(key(name)) }

    fun postpone(key: String, now: Long, duration: Long, content: String? = null) {
        cooldowns[key] = Cooldown(now, now + duration, content)
        while (cooldowns.size > 100) cooldowns.remove(cooldowns.keys.first())
    }

    fun cooling(row: Row, now: Long, hasNewNotification: (Long) -> Boolean = { false }): Decision {
        val previous = cooldowns[row.key] ?: return Decision(false)
        val changed = previous.content != null && previous.content != row.content
        if (now >= previous.until || changed || hasNewNotification(previous.startedAt)) {
            cooldowns.remove(row.key)
            return Decision(false, changed)
        }
        if (previous.content == null) cooldowns[row.key] = previous.copy(content = row.content)
        return Decision(true)
    }

    fun clearBaseline() = snapshots.clear()
    fun clear() {
        snapshots.clear()
        cooldowns.clear()
    }
}
