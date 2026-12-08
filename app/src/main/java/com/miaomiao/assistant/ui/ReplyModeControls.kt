package com.miaomiao.assistant.ui

import android.content.Context
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.core.ReplyModePolicy
import com.miaomiao.assistant.service.QQAccessibilityService

object ReplyModeControls {
    fun switchTo(context: Context, mode: Int) {
        val cfg = AppConfig(context.applicationContext)
        cfg.replyMode = mode
        QQAccessibilityService.instance?.refreshRewriteControls()
        FloatingWindow.refreshPersonaText(context)
        HistoryLog.add("模式已切换：${ReplyModePolicy.label(mode)}（喵化发送=" +
            if (ReplyModePolicy.allowsSendRewrite(mode)) "按原设置，配置保留）" else "停用，配置保留）")
    }
}
