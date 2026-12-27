package com.miaomiao.assistant.core

/** 群聊规则和固定备用话术共用的名单／@ 闸门。 */
object GroupReplyPolicy {
    /** A positive QQ/account mention wins; an unverified @ must not become a call to us. */
    fun addressedElsewhere(text: String, mentioned: Boolean, nickname: String): Boolean =
        !mentioned && !MentionDetector.mentionsMe(text, nickname) && MentionDetector.recipients(text).isNotEmpty()

    fun addressedElsewhere(text: String, mentioned: Boolean, selfNames: List<String>): Boolean =
        !mentioned && !SelfIdentity.isMe(text, selfNames) && MentionDetector.recipients(text).isNotEmpty()

    /** A plain follow-up from the same member can still belong to their immediately preceding @. */
    fun continuesOtherMention(messages: List<GroupConversationSamples.Message>, text: String,
                              sender: String?, selfNames: List<String>, now: Long): Boolean {
        if (sender == null || SelfIdentity.isMe(text, selfNames) || MentionDetector.recipients(text).isNotEmpty()) return false
        val current = messages.indices.filter { !messages[it].outgoing && messages[it].sender == sender &&
            GroupSpeakerPolicy.sameBody(messages[it].text, text) }.singleOrNull() ?: return false
        if (current <= 0) return false
        val previous = messages[current - 1]
        val currentMessage = messages[current]
        if (previous.outgoing || now - previous.at !in 0..15_000L ||
            currentMessage.at - previous.at !in 0..15_000L || !addressedElsewhere(previous.text, false, selfNames)) return false
        // A short acknowledgment by the named recipient also belongs to that exchange.
        return previous.sender == sender || (previous.sender != null &&
            MentionDetector.singleRecipient(previous.text)?.equals(sender, ignoreCase = true) == true &&
            shortReaction.matches(text.trim()))
    }

    private val shortReaction = Regex("^(?:可别|别吧|别了|确实|也是|是的|对啊|对的|行吧|好吧|算了|不要|嗯+|哦+|哈{2,})[。！!？?~～]*$")

    const val UNRESTRICTED = 3
    /** Free chat follows its participation strategy; unrestricted ignores that strategy. */
    fun formationModeAllowed(mode: Int, participation: Int): Boolean =
        mode == UNRESTRICTED || (mode == 2 && participation != 0)
    fun restrictToWhitelist(mode: Int, configured: Boolean): Boolean = configured && mode != UNRESTRICTED
    fun modeLabel(mode: Int): String = when (mode) {
        0 -> "关闭"
        1 -> "只回复 @"
        2 -> "自由陪聊（按参与策略）"
        UNRESTRICTED -> "无限制（所有群普通文字）"
        else -> "未知"
    }

    /** Unrestricted opens group scope/participation, not non-text content or send/cost limits. */
    fun unrestrictedTurn(text: String, mentioned: Boolean): GroupParticipationPolicy.Decision {
        val content = AiGroupParticipation.decide(text, true, true)
        return when {
            !content.allowed || text.isBlank() -> GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.SKIP, content.reason.ifBlank { "无聊天正文" })
            !mentioned && !GroupParticipationPolicy.formationKey(text).any(Char::isLetterOrDigit) ->
                GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.SKIP, "纯表情或装饰，无限范围仍不猜图")
            else -> GroupParticipationPolicy.Decision(GroupParticipationPolicy.Action.REPLY,
                if (mentioned) "已确认 @，无限制模式优先回复" else "无限制：所有群普通文字均可回复")
        }
    }
    /** Known groups only; rules can remain independent when their mode is zero. */
    fun listSkipReason(chat: String, aiReady: Boolean, aiMode: Int, rulesMode: Int,
                       whitelistOnly: Boolean, whitelist: List<String>, blacklist: List<String>,
                       mentioned: Boolean, aiWhite: Boolean = restrictToWhitelist(aiMode, whitelistOnly),
                       aiBlack: Boolean = true, rulesEnabled: Boolean = true): String? {
        val gate = AiGroupGate()
        val access = gate.blacklistDecision(chat, if (aiBlack) blacklist else emptyList()).takeUnless { it.allowed }
            ?: gate.whitelistDecision(chat, whitelist, aiWhite).takeUnless { it.allowed }
        // A missing list preview cannot rule out an @ inside the chat.
        val aiAllowed = aiReady && aiMode > 0 && access == null && (aiMode != 1 || mentioned || !rulesEnabled)
        val rules = check(chat, true, rulesMode, whitelistOnly, whitelist, blacklist, mentioned)
        if (aiAllowed || (rulesEnabled && rules.allowed)) return null
        val aiReason = when {
            !aiReady -> "AI 未就绪，请检查联网与模型配置"
            aiMode == 0 -> "AI 群聊已关闭，群内 @ 也不回复"
            access != null -> access.reason
            else -> "群聊未 @ 我"
        }
        return if (rulesEnabled) "$aiReason；规则未放行（${rules.reason}）" else aiReason
    }

    fun check(chat: String, isGroup: Boolean?, mode: Int, whitelistOnly: Boolean,
              whitelist: List<String>, blacklist: List<String>, mentioned: Boolean): AiGroupGate.Decision {
        if (isGroup == false || mode == 0) return AiGroupGate.Decision(true, "规则与备用话术独立运行")
        if (isGroup == null) return AiGroupGate.Decision(false, "会话类型未确认，先核对群聊策略")
        val gate = AiGroupGate()
        val blocked = gate.blacklistDecision(chat, blacklist)
        if (!blocked.allowed) return blocked
        val allowed = gate.whitelistDecision(chat, whitelist, whitelistOnly)
        if (!allowed.allowed) return allowed
        if (mode == 2 && !mentioned) return AiGroupGate.Decision(false, "群聊规则与备用话术未 @ 我")
        return allowed
    }
}

/** Suppress repeated diagnostics per chat/reason; changing a decision is still reported immediately. */
class GroupDiagnosticThrottle {
    private data class Entry(val reason: String, val at: Long)
    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized fun shouldLog(chat: String, reason: String, now: Long): Boolean {
        val old = entries[chat]
        if (old != null && old.reason == reason && now - old.at in 0 until 30_000L) return false
        entries[chat] = Entry(reason, now)
        while (entries.size > 50) entries.remove(entries.keys.first())
        return true
    }

    @Synchronized fun clear() { entries.clear() }
}
