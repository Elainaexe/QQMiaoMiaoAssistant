package com.miaomiao.assistant.core

import java.text.Normalizer
import java.util.Locale

/** Message evidence decides whether to speak; randomness can only admit a bounded interjection. */
object GroupParticipationPolicy {
    enum class Action { REPLY, FOLLOW, INTERJECT, SKIP }
    data class Decision(val action: Action, val reason: String, val copyText: String? = null)
    private val noise = Regex("^[+＋]?\\d+$")

    fun formationKey(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    fun canCopy(text: String): Boolean {
        val body = text.trim()
        val key = formationKey(body)
        return body.length in 2..200 && key.length >= 2 && key.any(Char::isLetter) &&
            !noise.matches(body) && !body.contains('@') && !body.contains('＠') &&
            !body.contains("[有人@我]") && MessageDescriptionParser.mediaPreview(body) == null &&
            ChatMemoryPolicy.safeText(body) && !quietScene(body)
    }

    fun quietScene(text: String): Boolean = AiChatStylePolicy.seriousRequest(text) ||
        Regex("别(?:回|说|复读|刷)|不要(?:回|说|复读|刷)|停止|闭嘴|出事|求助|救命|急救|难受|去世|住院|帮我(?:解决|查|修|写)|请(?:问|帮|认真)|怎么(?:办|修|解决)").containsMatchIn(text) ||
        SafetyGuard.isSensitive(text)

    fun decide(text: String, strategy: Int, mentioned: Boolean, addressed: Boolean,
               formation: String?, allowCopy: Boolean, allowInterject: Boolean, quiet: Boolean,
               hotMessages: Int, sinceLastReplyMs: Long, interjectQuota: Boolean, roll: Int): Decision {
        if (!AiGroupParticipation.decide(text, true, mentioned).allowed)
            return Decision(Action.SKIP, "媒体占位、系统消息或无内容附和")
        if (mentioned) return Decision(Action.REPLY, "已定位本轮 @，优先回复")
        if (strategy != 0 && allowCopy && formation != null && !quiet)
            return Decision(Action.FOLLOW, "至少三位不同成员同文，跟一次队形", formation)
        if (addressed) return Decision(Action.REPLY, "正文明确点名助手")
        if (strategy == 2) return Decision(Action.REPLY, "积极参与")
        if (strategy == 0) return Decision(Action.SKIP, "保守参与：没有 @ 或明确点名")
        if (quiet) return Decision(Action.SKIP, "认真、求助或叫停场景，不插话")
        if (allowInterject && hotMessages >= 6 && sinceLastReplyMs >= 300_000 && interjectQuota && roll in 0..14 &&
            !noise.matches(text.trim()) && formationKey(text).any(Char::isLetter))
            return Decision(Action.INTERJECT, "90 秒内至少六条新来信，15% 插话命中；独立每小时两次")
        return Decision(Action.SKIP, "没叫我；热聊=$hotMessages 条，插话冷却或配额未满足／概率未命中")
    }

    fun addressed(text: String, nickname: String): Boolean {
        val name = GroupSpeakerPolicy.cleanName(nickname) ?: return false
        // A generic “你/?” in a multi-person chat does not identify this assistant.
        return Regex("^(?:${Regex.escape(name)})[，,、：:\\s]+\\S").containsMatchIn(text.trim())
    }
}

/** A viewport is observed once. Only an overlapping append or explicit unread suffix supplies new events. */
class GroupConversationSamples {
    data class Message(val text: String, val sender: String?, val at: Long, val liveAppend: Boolean = true)
    private data class Entry(var viewport: List<Pair<String?, String>>, val messages: ArrayDeque<Message>)
    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized fun observe(chat: String, bubbles: List<UnreadMessageSelector.Bubble>, width: Int,
                              height: Int, now: Long, unread: Int = 0) {
        val visible = bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f &&
            it.right > it.left && !MessageDescriptionParser.isChatUiText(it.text) &&
            !MessageDescriptionParser.isAutomaticReceipt(it.text) }
            .sortedBy { it.top }.distinctBy { it.top / 24 to it.text.trim() }.takeLast(12)
            .map { GroupSpeakerPolicy.cleanName(it.sender) to it.text.trim() }
        if (visible.isEmpty()) return
        val old = entries[chat]
        val overlap = if (old == null) 0 else (minOf(old.viewport.size, visible.size) downTo 1)
            .firstOrNull { old.viewport.takeLast(it) == visible.take(it) } ?: 0
        val fresh = when {
            old == null -> visible.takeLast(unread.coerceIn(0, visible.size))
            old.viewport == visible -> emptyList()
            overlap > 0 -> visible.drop(overlap)
            else -> visible.takeLast(unread.coerceIn(0, visible.size)) // A disjoint page may be old history.
        }
        val entry = old ?: Entry(visible, ArrayDeque()).also { entries[chat] = it }
        entry.viewport = visible
        fresh.forEach { (sender, text) -> entry.messages.addLast(Message(text, sender, now, old != null && overlap > 0)) }
        while (entry.messages.isNotEmpty() && now - entry.messages.first().at !in 0..120_000) entry.messages.removeFirst()
        while (entry.messages.size > 60) entry.messages.removeFirst()
        while (entries.size > 50) entries.remove(entries.keys.first())
    }

    @Synchronized fun clear() { entries.clear() }

    @Synchronized fun recent(chat: String, now: Long): List<Message> = entries[chat]?.messages.orEmpty()
        .filter { now - it.at in 0..120_000 }

    fun formation(chat: String, incoming: String, now: Long): String? {
        if (!GroupParticipationPolicy.canCopy(incoming)) return null
        val key = GroupParticipationPolicy.formationKey(incoming)
        val same = recent(chat, now).takeLast(10).filter { GroupParticipationPolicy.formationKey(it.text) == key }
        return incoming.takeIf { same.mapNotNull { it.sender }.distinct().size >= 3 }
    }
}
