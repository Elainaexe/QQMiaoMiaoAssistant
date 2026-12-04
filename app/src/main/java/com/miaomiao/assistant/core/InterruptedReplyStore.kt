package com.miaomiao.assistant.core

/** Unsent drafts are context for a fresh reply, never an instruction to replay an old send. */
class InterruptedReplyStore(
    private val onDiscard: (String, String, Int) -> Unit = { _, _, _ -> },
    private val onCountChanged: (Int) -> Unit = {}
) {
    private data class Draft(val generation: Long, val persona: PersonaProvider.AiPersona,
                             val text: String, val at: Long, val count: Int)
    private val drafts = LinkedHashMap<String, Draft>()
    private fun key(chat: String, isGroup: Boolean?) = "$isGroup:$chat"

    @Synchronized fun remember(chat: String, isGroup: Boolean?, generation: Long,
                               persona: PersonaProvider.AiPersona, remaining: List<String>,
                               reason: String?, now: Long): Int {
        if (reason?.startsWith("INCOMING_CHANGED") != true || remaining.isEmpty()) return 0
        val text = remaining.joinToString("\n").take(800).let {
            if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it
        }
        drafts[key(chat, isGroup)] = Draft(generation, persona, text, now, remaining.size)
        while (drafts.size > 50) discard(drafts.keys.first(), "缓存达到50个会话上限")
        changed()
        return remaining.size
    }

    @Synchronized fun peek(chat: String, isGroup: Boolean?, generation: Long,
                           persona: PersonaProvider.AiPersona, now: Long): String? {
        val key = key(chat, isGroup)
        val draft = drafts[key] ?: return null
        val reason = when {
            generation != draft.generation -> "助手已停止或重新启动"
            persona != draft.persona -> "人格已改变"
            now < draft.at -> "系统时间回退"
            now - draft.at > 120_000L -> "上一轮剩余草稿已超过2分钟"
            else -> null
        }
        if (reason != null) {
            discard(key, reason)
            changed()
            return null
        }
        return draft.text
    }

    private fun changed() = onCountChanged(drafts.values.sumOf { it.count })
    private fun discard(key: String, reason: String) {
        val removed = drafts.remove(key) ?: return
        onDiscard(key.substringAfter(':'), reason, removed.count)
    }
    @Synchronized fun clear(chat: String, isGroup: Boolean?, reason: String? = null) {
        if (reason == null) drafts.remove(key(chat, isGroup)) else discard(key(chat, isGroup), reason)
        changed()
    }
    @Synchronized fun clearAll(reason: String? = null) {
        if (reason == null) drafts.clear() else drafts.keys.toList().forEach { discard(it, reason) }
        changed()
    }
}
