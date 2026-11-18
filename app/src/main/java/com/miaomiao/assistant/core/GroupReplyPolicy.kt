package com.miaomiao.assistant.core

/** 群聊规则、固定备用话术和打招呼共用的名单／@ 闸门。 */
object GroupReplyPolicy {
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
