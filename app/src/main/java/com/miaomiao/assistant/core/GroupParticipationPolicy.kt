package com.miaomiao.assistant.core

import java.text.Normalizer
import java.util.Locale

/** Message evidence decides whether to speak; randomness can only admit a bounded interjection. */
object GroupParticipationPolicy {
    enum class Action { REPLY, FOLLOW, INTERJECT, SKIP }
    data class Decision(val action: Action, val reason: String, val copyText: String? = null)
    private val noise = Regex("^[+＋]?\\d+$")
    fun interjectionGapMs(hotMessages: Int, cooldownSec: Int = 0, floodSec: Int = 0): Long =
        maxOf(if (hotMessages >= 10) 90_000L else 120_000L, cooldownSec * 1000L, floodSec * 1000L)

    fun formationKey(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    fun canCopy(text: String): Boolean {
        val body = text.trim()
        val key = formationKey(body)
        return body.length in 2..1000 && key.length >= 2 && key.any(Char::isLetter) &&
            !noise.matches(body) && !body.contains('@') && !body.contains('＠') &&
            !body.contains("[有人@我]") && MessageDescriptionParser.mediaPreview(body) == null &&
            ChatMemoryPolicy.safeText(body) && !quietScene(body)
    }

    fun quietScene(text: String): Boolean = AiChatStylePolicy.seriousRequest(text) ||
        Regex("别(?:回|说|复读|刷)|不要(?:回|说|复读|刷)|停止|闭嘴|出事|求助|救命|急救|难受|去世|住院|帮我(?:解决|查|修|写)|请(?:问|帮|认真)|怎么(?:办|修|解决)").containsMatchIn(text) ||
        SafetyGuard.isSensitive(text)

    fun decide(text: String, strategy: Int, mentioned: Boolean, addressed: Boolean,
               formation: String?, allowCopy: Boolean, allowInterject: Boolean, quiet: Boolean,
               hotMessages: Int, sinceLastReplyMs: Long, interjectQuota: Boolean, roll: Int,
               interjectGapMs: Long = interjectionGapMs(hotMessages)): Decision {
        if (!AiGroupParticipation.decide(text, true, mentioned).allowed)
            return Decision(Action.SKIP, "媒体占位、系统消息或无内容附和")
        if (mentioned) return Decision(Action.REPLY, "已定位本轮 @，优先回复")
        if (strategy != 0 && allowCopy && formation != null && !quiet)
            return Decision(Action.FOLLOW, "至少两位已确认成员、三次同文，跟一次队形", formation)
        if (addressed) return Decision(Action.REPLY, "正文明确点名助手")
        if (strategy == 2) return Decision(Action.REPLY, "积极参与")
        if (strategy == 0) return Decision(Action.SKIP, "保守参与：没有 @ 或明确点名")
        if (quiet) return Decision(Action.SKIP, "认真、求助或叫停场景，不插话")
        val blocked = when {
            !allowInterject -> "插话未启用或未启用群名单限制"
            hotMessages < 6 -> "热聊不足六条"
            sinceLastReplyMs < interjectGapMs -> "距上次 AI 尚需 ${(interjectGapMs - sinceLastReplyMs + 999) / 1000}s"
            !interjectQuota -> "独立插话冷却或本小时 2/2"
            noise.matches(text.trim()) || !formationKey(text).any(Char::isLetter) -> "数字或装饰不插话"
            roll !in 0..14 -> "插话概率未命中 roll=$roll"
            else -> return Decision(Action.INTERJECT, "90 秒内至少六条新来信，15% 插话命中；独立每小时两次")
        }
        return Decision(Action.SKIP, "无 @ 或明确点名；热聊=$hotMessages 条；$blocked")
    }

    fun addressed(text: String, nickname: String): Boolean {
        val name = GroupSpeakerPolicy.cleanName(nickname) ?: return false
        // A generic “你/?” in a multi-person chat does not identify this assistant.
        return Regex("^(?:${Regex.escape(name)})[，,、：:\\s]+\\S").containsMatchIn(text.trim())
    }

    fun addressed(text: String, nickname: String, persona: PersonaProvider.AiPersona): Boolean {
        val names = listOf(nickname, persona.name, persona.selfName) +
            if (persona.id == "bigfish") listOf("大肥鱼", "臭肥鱼", "肥鱼娘", "看板鲸") else emptyList()
        val body = text.replace(Regex("[「『“\"][^」』”\"]*[」』”\"]"), "")
            .lineSequence().filterNot { it.trimStart().startsWith('>') }.joinToString("\n")
        return names.mapNotNull(GroupSpeakerPolicy::cleanName).filter { it.length >= 2 }.distinct().any { name ->
            addressed(body, name) || Regex("${Regex.escape(name)}[，,、：:\\s]*(?:快出来|出来|在吗|在不在|说话|回我|你在|来聊)")
                .containsMatchIn(body)
        }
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
        val confirmed = same.filter { it.sender != null }
        return incoming.takeIf { confirmed.size >= 3 && confirmed.map { it.sender }.distinct().size >= 2 }
    }

    /** A mention reply can finish after the most recent bubble has changed to +1. */
    fun formationCandidate(chat: String, now: Long): String? = recent(chat, now).takeLast(10)
        .asReversed().firstOrNull { formation(chat, it.text, now) != null }?.text

    fun formationSummary(chat: String, now: Long): String {
        val messages = recent(chat, now).takeLast(10)
        val repeated = messages.filter { GroupParticipationPolicy.canCopy(it.text) }
            .groupBy { GroupParticipationPolicy.formationKey(it.text) }.values.maxByOrNull { it.size }.orEmpty()
        return "样本=${messages.size}；可复制同文=${repeated.size}；已确认=${repeated.count { it.sender != null }}；不同成员=${repeated.mapNotNull { it.sender }.distinct().size}"
    }
}
