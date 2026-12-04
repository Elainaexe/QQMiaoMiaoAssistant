package com.miaomiao.assistant.service

import android.content.Context
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.*

internal object EditionAgent {
    val serviceClass = AssistantKeepAliveService::class.java
    fun isBridge(s: StartupSettings): Boolean = false
    fun reserveAction(context: Context, target: String): Boolean = BasicDispatchGuard.allowed(context, target)
    fun settings(c: AppConfig) = StartupSettings(c.sleepStandby, c.standbyScanEnabled, c.triggerCurrentPage,
        c.triggerHeartbeat, c.triggerNotification, if (c.replyChannel == "inplace") ReplyChannel.INPLACE else ReplyChannel.JUMP)
    fun restored(context: Context) {}
    fun tick(context: Context) {}
}
