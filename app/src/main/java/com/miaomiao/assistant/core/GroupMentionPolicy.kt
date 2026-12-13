package com.miaomiao.assistant.core

/** List text is a locator, never a replacement for the actual message body. */
object GroupMentionPolicy {
    private val ws = Regex("[\\s\\u2005\\u00a0]+")
    private fun body(text: String) = text.trim().replace(ws, " ")

    /** A clipped list row can expose a different length on the next visit. Keep its retry budget. */
    fun sameSearchPreview(first: String, second: String): Boolean {
        if (body(first) == body(second)) return true
        val a = GroupSpeakerPolicy.preview(first) ?: return false
        val b = GroupSpeakerPolicy.preview(second) ?: return false
        if (a.sender != b.sender) return false
        val aRecipient = MentionDetector.singleRecipient(a.body)
        val bRecipient = MentionDetector.singleRecipient(b.body)
        if (aRecipient != null && bRecipient != null && aRecipient != bRecipient) return false
        fun prefix(value: String) = body(value).removeSuffix("...").removeSuffix("…").trimEnd()
        val left = prefix(a.body)
        val right = prefix(b.body)
        fun clipped(value: String, prefix: String) = prefix.length <= 1 || value.trimEnd().endsWith("...") || value.trimEnd().endsWith("…")
        return (left.startsWith(right) && clipped(b.body, right)) ||
            (right.startsWith(left) && clipped(a.body, left))
    }

    /** Used only after visible matching and QQ native navigation have had their chance.
     * A known account name still allows searching actual inline @ bubbles, even with a short preview. */
    fun unsearchableReason(preview: String, nickname: String): String? {
        if (nickname.isNotBlank()) return null
        val anchor = GroupSpeakerPolicy.preview(preview) ?: return "预览无可识别发言人且本群昵称未确认"
        if (MentionDetector.singleRecipient(anchor.body) != null) return null
        if (MessageDescriptionParser.mediaPreview(anchor.body) != null) return "预览只有媒体标签且本群昵称未确认"
        if (body(anchor.body).removeSuffix("...").removeSuffix("…").trimEnd().length < 2)
            return "预览正文过短且本群昵称未确认"
        return null
    }

    fun matches(preview: String, incoming: String): Boolean {
        val expected = body(preview).removeSuffix("...").removeSuffix("…").trimEnd()
        // Compare the same representation on both sides. Stripping only the bubble's
        // @ token made even an exact list preview fail. Keep explicit recipients distinct.
        val actual = body(if (expected.contains('@') || expected.contains('＠')) incoming
            else AiGroupParticipation.body(incoming))
        return expected.isNotEmpty() && (actual == expected || expected.length >= 6 && actual.startsWith(expected))
    }

    fun locate(preview: String, bubbles: List<UnreadMessageSelector.Bubble>, width: Int,
               height: Int): UnreadMessageSelector.Bubble? {
        val anchor = GroupSpeakerPolicy.preview(preview) ?: return null
        val candidates = bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f &&
            it.right > it.left && matches(anchor.body, it.text) &&
            GroupSpeakerPolicy.cleanName(it.sender)?.let { name -> name == anchor.sender } != false }
            .distinctBy { it.top / 24 to it.text }
        // A short repeated “1” needs sender evidence, and ambiguous identical bubbles are not guessed.
        return candidates.singleOrNull()?.takeIf {
            it.sender == anchor.sender || anchor.body.trim().length >= 6
        }
    }

    /** QQ may truncate the preview immediately after “sender:”. A single unread
     * message plus that sender and one actual @ token identifies the visible tail.
     * Multiple unread messages, unknown senders and configured other recipients fail closed. */
    fun locateBadgeTail(preview: String, evidence: String, bubbles: List<UnreadMessageSelector.Bubble>,
                        width: Int, height: Int, unread: Int, nickname: String): UnreadMessageSelector.Bubble? {
        if (unread != 1 || !MentionDetector.hasEvidence(preview + " " + evidence, nickname)) return null
        val anchor = GroupSpeakerPolicy.preview(preview)
        // A long card can occupy the entire preview, leaving no separator or body.
        val prefix = preview.trim().removePrefix("[有人@我]").trim().removeSuffix("...").removeSuffix("…")
        if (anchor == null && (prefix.length < 5 || prefix.any { it in ":：@＠" })) return null
        if (anchor != null && anchor.body.isNotBlank()) return null
        val incoming = bubbles.filter { it.top in 0 until height && it.left >= 0 && it.left < width * .45f && it.right > it.left }
            .distinctBy { Triple(it.top / 24, it.text, it.sender) }
        val lastTop = incoming.maxOfOrNull { it.top } ?: return null
        val tail = incoming.filter { it.top == lastTop }.singleOrNull() ?: return null
        val sender = GroupSpeakerPolicy.cleanName(tail.sender) ?: return null
        if (anchor != null && sender != anchor.sender) return null
        if (anchor == null && (!sender.startsWith(prefix) || incoming.any { it.sender != sender && it.sender?.startsWith(prefix) == true })) return null
        if (MentionDetector.singleRecipient(tail.text) == null || GroupAutomationPolicy.bot(sender)) return null
        if (nickname.isNotBlank() && !MentionDetector.mentionsMe(tail.text, nickname)) return null
        return tail
    }

    /** Once the account nickname is known, an actual @ body outranks a stale list preview. */
    fun locateInline(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
                     nickname: String, alreadyReplied: (String) -> Boolean): UnreadMessageSelector.Bubble? =
        GroupIncomingScorer.pick(bubbles, width, height, listOf(nickname), alreadyReplied)

    fun locateInline(bubbles: List<UnreadMessageSelector.Bubble>, width: Int, height: Int,
                     names: List<String>, alreadyReplied: (String) -> Boolean): UnreadMessageSelector.Bubble? =
        GroupIncomingScorer.pick(bubbles, width, height, names, alreadyReplied)
}

/** One retry within a minute, including when entering the page has cleared QQ's unread badge. */
class PendingGroupMentions {
    data class Item(val preview: String, val evidence: String, val createdAt: Long, var attempts: Int = 0,
                    var retryAt: Long = 0, var nativeRequired: Boolean = false)
    private val items = LinkedHashMap<String, Item>()
    private data class Failure(val preview: String, val at: Long)
    private data class Signal(val mentioned: Boolean, val unread: Int)
    private val failures = LinkedHashMap<String, Failure>()
    private val signals = LinkedHashMap<String, Signal>()
    /** A persistent badge is not a fresh mention. Only an observed edge/count increase resets a failed search. */
    @Synchronized fun observeListSignal(chat: String, evidence: String, unread: Int, now: Long) {
        prune(now)
        val signal = Signal(evidence.startsWith("[有人@我]"), unread)
        val previous = signals.put(chat, signal)
        if (previous != null && signal.mentioned && (!previous.mentioned || signal.unread > previous.unread)) {
            failures.remove(chat)
            if ((items[chat]?.attempts ?: 0) > 0) items.remove(chat)
        }
        while (signals.size > 50) signals.remove(signals.keys.first())
    }
    @Synchronized fun searchSuppressed(chat: String, preview: String, now: Long): Boolean {
        prune(now)
        return failures[chat]?.let { GroupMentionPolicy.sameSearchPreview(it.preview, preview) } == true
    }
    @Synchronized fun offer(chat: String, preview: String, evidence: String, now: Long): Item {
        prune(now)
        val old = items[chat]
        if (old != null && GroupMentionPolicy.sameSearchPreview(old.preview, preview)) return old
        return Item(preview, evidence, now).also {
            items[chat] = it
            while (items.size > 50) items.remove(items.keys.first())
        }
    }
    @Synchronized fun ready(chat: String, now: Long): Item? {
        prune(now)
        return items[chat]?.takeIf { it.attempts < 2 && now >= it.retryAt }
    }
    @Synchronized fun failed(chat: String, now: Long): Boolean {
        val item = items[chat] ?: return false
        item.attempts++
        item.retryAt = now + 5000
        if (item.attempts >= 2) {
            failures[chat] = Failure(item.preview, now)
            while (failures.size > 50) failures.remove(failures.keys.first())
        }
        return item.attempts < 2
    }
    @Synchronized fun waiting(chat: String, preview: String, now: Long): Boolean {
        prune(now)
        return failures[chat]?.let { GroupMentionPolicy.sameSearchPreview(it.preview, preview) } == true ||
            (items[chat]?.let { GroupMentionPolicy.sameSearchPreview(it.preview, preview) && (it.attempts >= 2 || now < it.retryAt) } ?: false)
    }
    @Synchronized fun remove(chat: String) { items.remove(chat) }
    @Synchronized fun requireNative(chat: String) { items[chat]?.nativeRequired = true }
    @Synchronized fun requiresNative(chat: String, now: Long): Boolean {
        prune(now)
        return items[chat]?.nativeRequired == true
    }
    @Synchronized fun hasPending(chat: String, now: Long): Boolean {
        prune(now)
        return items[chat]?.let { it.attempts < 2 } == true
    }
    @Synchronized fun clear() { items.clear(); failures.clear(); signals.clear() }
    private fun prune(now: Long) {
        items.entries.removeAll { now - it.value.createdAt !in 0..60_000 }
        failures.entries.removeAll { now - it.value.at !in 0..600_000 }
    }
}
