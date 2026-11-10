package com.miaomiao.assistant.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.miaomiao.assistant.core.FakeScreenOff

/**
 * 开机自愈：如果上次假息屏因进程被杀 / 直接关机没来得及恢复亮度（落盘标记残留），
 * 开机后补一次恢复，避免「亮度 0 + 全局沉浸」一直残留。
 * 仅监听系统开机广播，不做其它动作。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            FakeScreenOff.recoverIfNeeded(context)
        }
    }
}