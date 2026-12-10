package com.miaomiao.assistant.core

/** 群聊规则和固定备用话术共用的名单／@ 闸门。 */
object GroupReplyPolicy {
    /** A positive QQ/account mention wins; an unverified @ must not become a call to us. */
    fun addressedElsewhere(text: String, mentioned: Boolean, nickname: String): Boolean =
        !mentioned && !MentionDetector.mentionsMe(text, nickname) && MentionDetector.recipients(text).isNotEmpty()

    fun addressedElsewhere(text: String, mentioned: Boolean, selfNames: List<String>): Boolean =
        !mentioned && !SelfIdentity.isMe(text, selfNames) && MentionDetector.recipients(text).isNotEmpty()

    const val UNRESTRICTED = 3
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
                       mentioned: Boolean): String? {
        val gate = AiGroupGate()
        val access = gate.blacklistDecision(chat, blacklist).takeUnless { it.allowed }
            ?: gate.whitelistDecision(chat, whitelist, restrictToWhitelist(aiMode, whitelistOnly)).takeUnless { it.allowed }
        val aiAllowed = aiReady && aiMode > 0 && access == null && (aiMode != 1 || mentioned)
        val rules = check(chat, true, rulesMode, whitelistOnly, whitelist, blacklist, mentioned)
        return if (aiAllowed || rules.allowed) null else access?.reason ?: "AI 与规则都不会回复"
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
