package com.miaomiao.assistant.core

/** 群聊规则和固定备用话术共用的名单／@ 闸门。 */
object GroupReplyPolicy {
    /** Known groups only; rules can remain independent when their mode is zero. */
    fun listSkipReason(chat: String, aiReady: Boolean, aiMode: Int, rulesMode: Int,
                       whitelistOnly: Boolean, whitelist: List<String>, blacklist: List<String>,
                       mentioned: Boolean): String? {
        val gate = AiGroupGate()
        val access = gate.blacklistDecision(chat, blacklist).takeUnless { it.allowed }
            ?: gate.whitelistDecision(chat, whitelist, whitelistOnly).takeUnless { it.allowed }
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
