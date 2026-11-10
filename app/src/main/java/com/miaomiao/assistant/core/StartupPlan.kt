package com.miaomiao.assistant.core

/** 供首页“一键启动”使用的纯逻辑输入，不依赖 Android。 */
data class StartupSettings(
    val keepScreenOff: Boolean,
    val standbyScanEnabled: Boolean,
    val triggerCurrentPage: Boolean,
    val triggerHeartbeat: Boolean,
    val triggerNotification: Boolean,
    val replyChannel: ReplyChannel
)

data class StartupDecision(
    val keepScreenOff: Boolean,
    val scanList: Boolean,
    val startHeartbeat: Boolean,
    val allowCurrentPage: Boolean,
    val allowNotification: Boolean,
    val pullQqToFront: Boolean,
    val blocker: String? = null,
    val allowHeartbeat: Boolean = false
)

/**
 * 把配置组合成一次启动真正会做的事情。
 * 息屏只控制屏幕遮罩，触发方式只控制消息发现，二者不再互相改写。
 */
object StartupPlan {
    fun decide(s: StartupSettings): StartupDecision {
        val sleep = SleepDecoupling.decide(s.keepScreenOff, s.standbyScanEnabled)
        val current = s.triggerCurrentPage &&
            TriggerMatrix.allowed(TriggerSource.CURRENT_PAGE, s.replyChannel)
        val scanList = sleep.scanAndReply &&
            s.replyChannel == ReplyChannel.JUMP
        val notification = s.triggerNotification && s.replyChannel == ReplyChannel.JUMP
        val heartbeat = s.triggerHeartbeat
        val anyTrigger = current || heartbeat || scanList || notification

        val blocker = when {
            s.replyChannel == ReplyChannel.INPLACE && s.standbyScanEnabled ->
                "就地回复不能同时开启挂机列表扫描"
            !anyTrigger && !s.keepScreenOff -> "没有选择任何触发方式"
            s.replyChannel == ReplyChannel.INPLACE && s.keepScreenOff && anyTrigger ->
                "息屏后看不到当前聊天页，就地回复无法工作"
            else -> null
        }
        return StartupDecision(
            keepScreenOff = s.keepScreenOff,
            scanList = scanList,
            // List scanning is itself driven by the pilot, even when the
            // separate static-heartbeat trigger is disabled.
            startHeartbeat = heartbeat || scanList || notification,
            allowCurrentPage = current,
            allowNotification = notification,
            pullQqToFront = (scanList || notification) && blocker == null,
            blocker = blocker,
            allowHeartbeat = heartbeat
        )
    }
}
