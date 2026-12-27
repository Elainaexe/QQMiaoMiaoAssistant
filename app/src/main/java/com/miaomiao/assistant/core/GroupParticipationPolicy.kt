package com.miaomiao.assistant.core

import java.text.Normalizer
import java.util.Locale

/** Message evidence decides whether to speak; randomness can only admit a bounded interjection. */
object GroupParticipationPolicy {
    enum class Action { REPLY, FOLLOW, INTERJECT, SKIP }
    enum class Address { PREFIX, CALL, STATE, META_COMPLAINT }
    data class Decision(val action: Action, val reason: String, val copyText: String? = null,
                        val address: Address? = null, val metaKey: String? = null)
    private val noise = Regex("^[+＋]?\\d+$")
    fun interjectionReplyGapMs(cooldownSec: Int = 0, floodSec: Int = 0): Long =
        maxOf(60_000L, cooldownSec * 1000L, floodSec * 1000L)

    const val FORMATION_GAP_MS = 60_000L
    const val FORMATION_TEXT_GAP_MS = 180_000L
    const val MAX_FORMATION_SEND_CHARS = 80
    fun formationBlock(text: String, sinceFormationMs: Long, sinceTextMs: Long): String? = when {
        text.codePointCount(0, text.length) > MAX_FORMATION_SEND_CHARS -> "原文超过 80 字，不截断队形"
        sinceFormationMs < FORMATION_GAP_MS -> "距上次队形 ${sinceFormationMs / 1000}s < ${FORMATION_GAP_MS / 1000}s"
        sinceTextMs < FORMATION_TEXT_GAP_MS -> "同文三分钟内已跟"
        else -> null
    }

    fun aliases(raw: String): List<String> = raw.lineSequence().mapNotNull(GroupSpeakerPolicy::cleanName)
        .filter { it.length >= 2 && it.none { ch -> ch in "@＠" } }.distinct().take(3).toList()

    private fun unquoted(text: String): String = text.replace(Regex("[「『“\"][^」』”\"]*[」』”\"]"), "")
        .lineSequence().filterNot { it.trimStart().startsWith('>') }.joinToString("\n").trim()

    private val call = "(?:快出来|出来|在吗|在不在|说话|回我|你在|来聊|你好|早上好|晚上好)"
    private val ending = "[啊呀呢嘛吧哟喵~～!！?？。…\\s]*"
    private fun names(nickname: String, persona: PersonaProvider.AiPersona, extra: List<String>): List<String> =
        (extra + listOf(nickname, persona.name, persona.selfName) +
            (if (SelfIdentity.normalizeName(nickname) in setOf("肥肥的鱼", "肥肥鱼")) listOf("大肥鱼") else emptyList()) +
            if (persona.id == "bigfish") listOf("大肥鱼", "小肥鱼", "肥鱼", "肥鱼鱼", "鱼鱼", "臭肥鱼",
                "傻肥鱼", "笨蛋肥鱼", "肥鱼娘", "本鱼", "看板鲸", "大鲸鱼", "蓝鲸") else emptyList())
            .mapNotNull(GroupSpeakerPolicy::cleanName).filter { it.length >= 2 }.distinct()
    fun address(text: String, nickname: String, persona: PersonaProvider.AiPersona,
                extra: List<String> = emptyList()): Address? {
        val body = unquoted(text)
        // Inline @ of another recipient is not an address to this assistant.
        if (body.contains('@') || body.contains('＠')) return null
        for (name in names(nickname, persona, extra)) {
            val n = Regex.escape(name)
            if (Regex("^(?:喂[，,、：:\\s]*)?$n(?:生气了?|破防了?|睡着了?|醒了?|呢|干嘛|在干嘛)$ending$").matches(body)) return Address.STATE
            if (Regex("^(?:喂[，,、：:\\s]*)?$n$ending$").matches(body) ||
                Regex("^(?:喂[，,、：:\\s]*)?(?:$call[，,、：:\\s]*$n|$n[，,、：:\\s]*$call)$ending$").matches(body)) return Address.CALL
            if (addressed(body, name) || Regex("^(?:喂[，,、：:\\s]*)?$n[，,、：:\\s]*(?:$call|你(?:觉得|知道|能不能|怎么|会不会|在|说)|帮我)").containsMatchIn(body)) return Address.PREFIX
        }
        // Single-character built-in names require an explicit call verb, never ordinary discussion.
        if (persona.id == "bigfish" && Regex("^[鱼鲸]$call$ending$").matches(body)) return Address.CALL
        return null
    }

    fun playfulAddress(text: String, nickname: String, persona: PersonaProvider.AiPersona,
                       extra: List<String> = emptyList()): Boolean {
        if (persona.serious || persona.customized || address(text, nickname, persona, extra) == null) return false
        val body = unquoted(text).replace(Regex("^喂[，,、：:\\s]*"), "")
        val name = names(nickname, persona, extra).sortedByDescending { it.length }.firstOrNull { body.startsWith(it) }
            ?: return false
        val payload = body.removePrefix(name).trimStart('，', ',', '、', '：', ':', ' ')
        return !AiChatStylePolicy.hostileIncoming(payload) && !AiChatStylePolicy.seriousRequest(payload) &&
            !Regex("骂我|求骂|来喷|来怼|开怼|怼我").containsMatchIn(payload)
    }

    fun metaComplaint(text: String): Boolean = Regex(
        "^(?:怎么(?:不理(?:我|人)|不回(?:我|话|消息)?)|为什么不(?:理我|理人|说话|回我)|人呢|装死|哑巴了|在不在)$ending$"
    ).matches(unquoted(text))

    fun metaBlock(sinceReplyMs: Long, sinceSameComplaintMs: Long): String? = when {
        sinceSameComplaintMs < 300_000L -> "同句元对话五分钟内已回"
        sinceReplyMs < 30_000L -> "元对话距上次回复尚需 ${(30_000L - sinceReplyMs + 999) / 1000}s"
        else -> null
    }

    /** A bare complaint needs a recent call from this same confirmed speaker, not another pair's chat. */
    fun metaDirected(text: String, sender: String?, recent: List<GroupConversationSamples.Message>, now: Long,
                     nickname: String, persona: PersonaProvider.AiPersona, extra: List<String> = emptyList()): Boolean =
        metaComplaint(text) && sender != null && recent.any {
            it.sender == sender && now - it.at in 0..120_000 &&
                (address(it.text, nickname, persona, extra) != null || MentionDetector.mentionsMe(it.text, nickname))
        }

    fun formationKey(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    fun canCopy(text: String, memberNames: Collection<String> = emptyList()): Boolean {
        val body = text.trim()
        val key = formationKey(body)
        return body.length in 2..1000 && key.length >= 2 && key.any(Char::isLetter) &&
            memberNames.none { formationKey(it) == key } &&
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
               interjectGapMs: Long = interjectionReplyGapMs(),
               sinceLastInterjectMs: Long = Long.MAX_VALUE): Decision {
        if (!AiGroupParticipation.decide(text, true, mentioned).allowed)
            return Decision(Action.SKIP, "媒体占位、系统消息或无内容附和")
        if (mentioned) return Decision(Action.REPLY, "已定位本轮 @，优先回复")
        if (addressed) return Decision(Action.REPLY, "正文明确点名助手")
        if (strategy != 0 && allowCopy && formation != null && !quiet)
            return Decision(Action.FOLLOW, "至少两位已确认成员、三次同文，跟一次队形", formation)
        if (strategy == 2) return Decision(Action.REPLY, "积极参与")
        if (strategy == 0) return Decision(Action.SKIP, "保守参与：没有 @ 或明确点名")
        if (quiet) return Decision(Action.SKIP, "认真、求助或叫停场景，不插话")
        val blocked = when {
            !allowInterject -> "插话未启用或未启用群名单限制"
            hotMessages < 6 -> "热聊不足六条"
            sinceLastReplyMs < interjectGapMs -> "距上次 AI 尚需 ${(interjectGapMs - sinceLastReplyMs + 999) / 1000}s"
            sinceLastInterjectMs < 90_000L -> "距上次插话尚需 ${(90_000L - sinceLastInterjectMs + 999) / 1000}s"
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

    fun addressed(text: String, nickname: String, persona: PersonaProvider.AiPersona): Boolean =
        address(text, nickname, persona) != null
}

/** A viewport is observed once. Only an overlapping append or explicit unread suffix supplies new events. */
class GroupConversationSamples {
    data class Message(val text: String, val sender: String?, val at: Long, val liveAppend: Boolean = true,
                       val outgoing: Boolean = false, val isNew: Boolean = true)
    private data class Entry(var viewport: List<Pair<String?, String>>, val messages: ArrayDeque<Message>,
                             val context: ArrayDeque<Message> = ArrayDeque(), var observedAt: Long = 0L,
                             var contextViewport: List<Triple<String?, String, Boolean>> = emptyList(),
                             var rebuilt: Boolean = false)
    private val entries = LinkedHashMap<String, Entry>()
    data class Observation(val bubbles: Int, val visible: Int, val rejected: Map<String, Int>,
                           val cached: Int, val rebuilt: Boolean = false,
                           val incoming: List<Message> = emptyList()) {
        val summary: String get() = "气泡=$bubbles；有效=$visible；过滤=" +
            rejected.entries.joinToString("/") { "${it.key}${it.value}" }.ifEmpty { "无" } +
            "；缓存=$cached" + if (rebuilt) "；观察窗重建=屏内快照" else ""
    }

    @Synchronized fun observe(chat: String, bubbles: List<UnreadMessageSelector.Bubble>, width: Int,
                              height: Int, now: Long, unread: Int = 0,
                              ignoredSenders: List<String> = emptyList(), contextOnly: Boolean = false,
                              isAssistant: (UnreadMessageSelector.Bubble) -> Boolean = { false }): Observation {
        if (width <= 0 || height <= 0) return Observation(bubbles.size, 0, mapOf("屏幕尺寸无效" to bubbles.size), 0)
        val rejected = linkedMapOf<String, Int>()
        val visible = bubbles.filter {
            val reason = when {
                it.top !in 0 until height || it.left < 0 || it.left >= width * .45f ||
                    it.right <= it.left || it.right > width * 1.08f -> "非左侧可见气泡"
                isAssistant(it) -> "助手已发送"
                it.text.isBlank() || MessageDescriptionParser.isChatUiText(it.text) -> "界面文字"
                MessageDescriptionParser.isAutomaticReceipt(it.text) -> "系统回执"
                !ChatMemoryPolicy.safeText(it.text) -> "敏感内容"
                else -> GroupAutomationPolicy.reason(it.text, it.sender, ignoredSenders)
            }
            if (reason != null) rejected[reason] = (rejected[reason] ?: 0) + 1
            reason == null
        }.sortedWith(compareBy<UnreadMessageSelector.Bubble> { it.top }.thenBy { it.left })
            .distinctBy { it.top / 24 to it.text.trim() }.takeLast(24)
            .map { GroupSpeakerPolicy.cleanName(it.sender) to it.text.trim() }
        // Context includes our own visible turns: otherwise a reaction such as
        // '太贪吃了' loses the very reply it reacts to. These NEVER count as incoming traffic.
        val contextVisible = bubbles.filter {
            it.top in 0 until height && it.left >= 0 && it.right > it.left && it.right <= width * 1.08f &&
                (it.left < width * .45f || it.left > width * .55f || isAssistant(it)) &&
                it.text.isNotBlank() && ChatMemoryPolicy.safeText(it.text) &&
                !MessageDescriptionParser.isChatUiText(it.text) && !MessageDescriptionParser.isAutomaticReceipt(it.text) &&
                GroupAutomationPolicy.reason(it.text, it.sender, ignoredSenders) == null
        }.sortedBy { it.top }.distinctBy { it.top / 24 to it.text.trim() }.takeLast(32).map {
            val outgoing = it.left > width * .55f || isAssistant(it)
            Triple(if (outgoing) null else GroupSpeakerPolicy.cleanName(it.sender), it.text.trim(), outgoing)
        }
        if (contextVisible.isEmpty()) return Observation(bubbles.size, 0, rejected, context(chat, now).size)
        val key = com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)
        val old = entries[key]
        // scanMessages may already have observed this page after the heartbeat's
        // start timestamp. A second observe must not delete that newer sample as
        // future data or give appended messages an earlier timestamp.
        val observedAt = maxOf(now, old?.observedAt ?: now)
        fun sameIncoming(a: Pair<String?, String>, b: Pair<String?, String>): Boolean =
            a.second == b.second && (a.first == b.first || a.first == null || b.first == null)
        val sameViewport = old != null && old.viewport.size == visible.size &&
            old.viewport.zip(visible).all { sameIncoming(it.first, it.second) }
        val overlap = if (old == null) 0 else (minOf(old.viewport.size, visible.size) downTo 1)
            .firstOrNull { count -> old.viewport.takeLast(count).zip(visible.take(count))
                .all { sameIncoming(it.first, it.second) } } ?: 0
        val fresh = if (contextOnly) emptyList() else when {
            old == null -> visible.takeLast(unread.coerceIn(0, visible.size))
            sameViewport -> emptyList()
            overlap > 0 -> visible.drop(overlap)
            else -> visible.takeLast(unread.coerceIn(0, visible.size)) // A disjoint page may be old history.
        }
        val entry = old ?: Entry(visible, ArrayDeque()).also { entries[key] = it }
        // A first viewport supplies context even without a numeric unread badge, but
        // must not count as live traffic or satisfy participation/formation thresholds.
        val prior = entry.contextViewport
        fun compatible(a: Triple<String?, String, Boolean>, b: Triple<String?, String, Boolean>): Boolean =
            a.second == b.second && a.third == b.third && (a.first == b.first || a.first == null || b.first == null)
        // QQ can hide a row's avatar while typing. A missing sender is not a second copy of the message.
        val sameContext = prior.size == contextVisible.size && prior.zip(contextVisible).all { compatible(it.first, it.second) }
        val contextOverlap = (minOf(prior.size, contextVisible.size) downTo 1)
            .firstOrNull { count -> prior.takeLast(count).zip(contextVisible.take(count)).all { compatible(it.first, it.second) } } ?: 0
        val shouldRebuild = old != null && contextOverlap == 0 && prior != contextVisible &&
            (contextVisible.size >= 3 || contextOnly || unread > 0)
        val contextFresh = when {
            old == null -> contextVisible
            sameContext -> emptyList()
            contextOverlap > 0 -> contextVisible.drop(contextOverlap)
            shouldRebuild -> contextVisible
            else -> emptyList() // A partial disjoint page cannot replace the known context.
        }
        val previousContext = entry.context.toList()
        val aged = previousContext.mapIndexed { index, message ->
            val viewportIndex = index - (previousContext.size - prior.size)
            val observed = contextVisible.getOrNull(viewportIndex)
            val enriched = if (sameContext && message.sender == null && observed != null &&
                message.text == observed.second && message.outgoing == observed.third) observed.first else message.sender
            message.copy(sender = enriched, isNew = sameContext && message.isNew)
        }
        entry.context.clear()
        if (!shouldRebuild) aged.forEach { entry.context.addLast(it) }
        entry.rebuilt = shouldRebuild || (sameContext && entry.rebuilt)
        contextFresh.forEach { (sender, text, outgoing) ->
            val known = if (shouldRebuild) previousContext.filter {
                it.sender == sender && it.text == text && it.outgoing == outgoing
            }.singleOrNull() else null
            entry.context.addLast(known?.copy(isNew = false) ?: Message(text, sender, observedAt, false, outgoing,
                isNew = !shouldRebuild && (old == null || contextOverlap > 0)))
        }
        entry.contextViewport = when {
            sameContext -> contextVisible.mapIndexed { index, value ->
                Triple(value.first ?: prior[index].first, value.second, value.third)
            }
            old == null || contextOverlap > 0 || shouldRebuild -> contextVisible
            else -> prior
        }
        while (entry.context.isNotEmpty() && observedAt - entry.context.first().at !in 0..120_000) entry.context.removeFirst()
        while (entry.context.size > 60) entry.context.removeFirst()
        if (!contextOnly) entry.viewport = visible
        entry.observedAt = observedAt
        fresh.forEach { (sender, text) -> entry.messages.addLast(Message(text, sender, observedAt, old != null && overlap > 0)) }
        while (entry.messages.isNotEmpty() && observedAt - entry.messages.first().at !in 0..120_000) entry.messages.removeFirst()
        while (entry.messages.size > 60) entry.messages.removeFirst()
        while (entries.size > 50) entries.remove(entries.keys.first())
        return Observation(bubbles.size, visible.size, rejected, entry.context.size, shouldRebuild,
            fresh.map { (sender, text) -> Message(text, sender, observedAt, old != null && overlap > 0) })
    }

    /** Merge only at a verified page boundary, without changing the live viewport or traffic. */
    @Synchronized internal fun prependHistory(chat: String, history: List<Message>): Int {
        val entry = entries[com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)] ?: return 0
        val current = entry.context.toList()
        val prior = current.dropLast(entry.contextViewport.size)
        val common = (minOf(prior.size, history.size) downTo 1).firstOrNull { n ->
            prior.takeLast(n).zip(history.takeLast(n)).all { (a, b) ->
                a.text == b.text && a.sender == b.sender && a.outgoing == b.outgoing
            }
        } ?: 0
        if (common != prior.size) return 0
        val added = history.dropLast(common).takeLast((60 - current.size).coerceAtLeast(0))
        added.asReversed().forEach { entry.context.addFirst(it.copy(at = current.firstOrNull()?.at ?: it.at,
            isNew = false, liveAppend = false)) }
        return added.size
    }

    @Synchronized fun isRebuilt(chat: String): Boolean = entries[com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)]?.rebuilt == true

    @Synchronized fun clear() { entries.clear() }

    /** Clearing memory also clears its transient observations; the current page may be observed afresh. */
    @Synchronized fun forget(chat: String) { entries.remove(com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)) }

    @Synchronized fun context(chat: String, now: Long): List<Message> = entries[com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)]?.context.orEmpty()
        .filter { now - it.at in -10_000..120_000 }

    @Synchronized fun recent(chat: String, now: Long): List<Message> = entries[com.miaomiao.assistant.util.ReplyIdentity.normalizeChat(chat)]?.messages.orEmpty()
        .filter { now - it.at in -10_000..120_000 }

    fun formation(chat: String, incoming: String, now: Long): String? {
        if (!GroupParticipationPolicy.canCopy(incoming, memberNames(chat, now))) return null
        val key = GroupParticipationPolicy.formationKey(incoming)
        val same = recent(chat, now).takeLast(10).filter { GroupParticipationPolicy.formationKey(it.text) == key }
        val confirmed = same.filter { it.sender != null }
        return incoming.takeIf { confirmed.size >= 3 && confirmed.map { it.sender }.distinct().size >= 2 }
    }

    /** A mention reply can finish after the most recent bubble has changed to +1. */
    fun formationCandidate(chat: String, now: Long): String? = recent(chat, now).takeLast(10)
        .asReversed().firstOrNull { formation(chat, it.text, now) != null }?.text

    private fun memberNames(chat: String, now: Long): List<String> =
        (recent(chat, now) + context(chat, now)).mapNotNull { it.sender }.distinct()

    fun formationSummary(chat: String, now: Long): String {
        val messages = recent(chat, now).takeLast(10)
        val names = memberNames(chat, now)
        val nameCopies = messages.count { GroupParticipationPolicy.canCopy(it.text) &&
            !GroupParticipationPolicy.canCopy(it.text, names) }
        val repeated = messages.filter { GroupParticipationPolicy.canCopy(it.text, names) }
            .groupBy { GroupParticipationPolicy.formationKey(it.text) }.values.maxByOrNull { it.size }.orEmpty()
        return "样本=${messages.size}；可复制同文=${repeated.size}；已确认=${repeated.count { it.sender != null }}；不同成员=${repeated.mapNotNull { it.sender }.distinct().size}；排除昵称同文=$nameCopies"
    }
}
