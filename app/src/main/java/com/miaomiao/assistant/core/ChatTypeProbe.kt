package com.miaomiao.assistant.core

/** A settings result belongs to a chat only after returning to that same chat. */
class ChatTypeProbe(val target: String, val startedAt: Long) {
    companion object {
        /** Action context and private-only AI also require type proof when reply scope allows all chats. */
        fun needed(isGroup: Boolean?, scopeRequiresType: Boolean, actionsNeedType: Boolean,
                   aiRequiresPrivateType: Boolean = false): Boolean =
            isGroup == null && (scopeRequiresType || actionsNeedType || aiRequiresPrivateType)
    }
    enum class Page { CHAT, SETTINGS, LIST, OTHER }
    enum class Action { WAIT, TAP_SETTINGS, BACK, CONFIRMED, FAILED }
    data class Step(val action: Action, val type: ChatTypeClassifier.Result? = null)

    private var returning = false
    private var returnStartedAt = 0L
    private var settingsSeenAt: Long? = null
    private var result: ChatTypeClassifier.Result? = null
    private var retriedOpen = false
    private var retriedBack = false

    fun observe(page: Page, chatName: String, settingsType: ChatTypeClassifier.Result?, now: Long): Step {
        if (page == Page.LIST || (page == Page.CHAT && chatName != target)) return Step(Action.FAILED)
        if (returning) {
            if (page == Page.CHAT) return Step(Action.CONFIRMED, result)
            if (now - returnStartedAt >= 4500L) return Step(Action.FAILED)
            if (page == Page.SETTINGS && !retriedBack && now - returnStartedAt >= 1800L) {
                retriedBack = true
                return Step(Action.BACK)
            }
            return Step(Action.WAIT)
        }
        if (page == Page.SETTINGS) {
            if (settingsSeenAt == null) settingsSeenAt = now
            if (settingsType != null && now - settingsSeenAt!! >= 900L) {
                result = settingsType
                returning = true
                returnStartedAt = now
                return Step(Action.BACK)
            }
        }
        if (now - startedAt >= 6000L) {
            if (page == Page.SETTINGS) {
                returning = true
                returnStartedAt = now
                return Step(Action.BACK)
            }
            return Step(Action.FAILED)
        }
        if (page == Page.CHAT && !retriedOpen && now - startedAt >= 1800L) {
            retriedOpen = true
            return Step(Action.TAP_SETTINGS)
        }
        return Step(Action.WAIT)
    }
}
