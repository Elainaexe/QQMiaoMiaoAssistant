package com.miaomiao.assistant.core

/** 所选组合真正依赖的权限；可选的保活提醒不参与启动阻断。 */
data class StartupRequirements(
    val accessibility: Boolean,
    val overlay: Boolean,
    val shizuku: Boolean,
    val notificationAccess: Boolean,
    val notificationAccessBlocking: Boolean
) {
    companion object {
        fun of(decision: StartupDecision, autoReply: Boolean, rewrite: Boolean, sendRewrite: Boolean, backgroundMessages: Boolean): StartupRequirements {
            val automatic = autoReply && (decision.startHeartbeat || decision.allowCurrentPage ||
                decision.allowNotification || decision.scanList)
            // 通知是唯一有效发现方式时，缺通知使用权不能假装已经启动成功。
            val notificationOnly = autoReply && decision.allowNotification &&
                !decision.scanList && !decision.allowCurrentPage && !decision.allowHeartbeat
            return StartupRequirements(
                accessibility = automatic || rewrite,
                overlay = decision.keepScreenOff || sendRewrite,
                shizuku = decision.keepScreenOff,
                notificationAccess = (autoReply && decision.allowNotification) || backgroundMessages,
                notificationAccessBlocking = notificationOnly
            )
        }
    }
}
