package com.miaomiao.assistant.core

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.service.FakeScreenOffService
import com.miaomiao.assistant.util.HistoryLog

/**
 * 假息屏：3 秒倒计时 → 亮度压 0 模拟息屏 → N 秒后自动恢复（或持续的息屏挂机）。
 *
 * 亮度控制走 Shizuku（shell 权限 `settings put system screen_brightness`）。
 * 悬浮层 + 前台通知双保险：轻触屏幕 / 下拉通知点「退出」都能立即恢复。
 */
object FakeScreenOff {

    /** 显示假黑屏 `seconds` 秒（含 3 秒倒计时；1 ~ 600 秒）。autoLock 为 null 时由服务端读配置。
     *  persistent = true 时：压黑后不自动结束（息屏挂机，持续到手动退出）。
     *  tapLock 为 null 时由服务端读配置；true 表示点屏只锁定、长按 3 秒才退出。 */
    fun start(
        context: Context,
        seconds: Int,
        autoLock: Boolean? = null,
        persistent: Boolean = false,
        tapLock: Boolean? = null
    ): Boolean {
        val missing = when {
            !Settings.canDrawOverlays(context) -> "请先开启悬浮窗权限"
            !ShizukuBridge.hasShellPower() -> "请先启动 Shizuku，并给本应用授权 shell 权限"
            else -> null
        }
        if (missing != null) {
            HistoryLog.add("假息屏没开起来：$missing")
            Toast.makeText(context, "假息屏需要权限：$missing", Toast.LENGTH_LONG).show()
            return false
        }
        val i = Intent(context, FakeScreenOffService::class.java)
            .putExtra(FakeScreenOffService.EXTRA_SECONDS, seconds.coerceIn(1, 600))
        if (autoLock != null) i.putExtra(FakeScreenOffService.EXTRA_AUTO_LOCK, autoLock)
        if (persistent) i.putExtra(FakeScreenOffService.EXTRA_PERSISTENT, true)
        if (tapLock != null) i.putExtra(FakeScreenOffService.EXTRA_TAP_LOCK, tapLock)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
            else context.startService(i)
            true
        }.getOrElse {
            HistoryLog.add("假息屏服务启动失败：${it.javaClass.simpleName}")
            Toast.makeText(context, "假息屏启动失败，请回首页检查权限", Toast.LENGTH_LONG).show()
            false
        }
    }

    /** 立刻取消假黑屏（恢复亮度 + 收起遮罩）。 */
    fun cancel(context: Context) {
        // 走服务自己的退出路径，确保 persistent 遮罩不会把“配置里的息屏选择”误清掉。
        runCatching {
            context.startService(
                Intent(context, FakeScreenOffService::class.java)
                    .setAction(FakeScreenOffService.ACTION_EXIT)
            )
        }.onFailure {
            // 服务已被系统回收时仍需触发 onDestroy 做亮度恢复。
            context.stopService(Intent(context, FakeScreenOffService::class.java))
        }
    }

    /**
     * 自我恢复：若上次假息屏因进程被杀没来得及恢复亮度（落盘标记为 true），
     * 这里用之前记下的原亮度/模式补恢复 + 退出全局沉浸。由 App 冷启动 / 服务重启 / 开机广播调用。
     */
    fun recoverIfNeeded(context: Context) {
        val c = AppConfig(context)
        if (!c.fakeOffNeedsRestore) return
        val b = c.fakeOffOrigBrightness.ifBlank { "128" }
        val m = c.fakeOffOrigMode.ifBlank { "0" }
        ShizukuBridge.runShellAsync(
            "settings put system screen_brightness $b; settings put system screen_brightness_mode $m; settings put global policy_control null"
        ) { r ->
            if (r.ok) {
                // 只有真正恢复成功才清标记；失败就留着，等下次开机/冷启动再补
                c.fakeOffNeedsRestore = false
                c.fakeOffNeedsRestoreAt = 0L
                c.fakeOffRestoreNoticeAt = 0L
                HistoryLog.add("假息屏：自恢复亮度 $b（ok）")
            } else {
                val now = System.currentTimeMillis()
                // A stale marker can be retried by several startup paths. Keep
                // the marker for correctness, but only report the failure once
                // per day unless a new restore attempt is created.
                if (now - c.fakeOffRestoreNoticeAt >= 24 * 60 * 60_000L) {
                    c.fakeOffRestoreNoticeAt = now
                    val age = c.fakeOffNeedsRestoreAt.takeIf { it > 0L }?.let {
                        ((now - it).coerceAtLeast(0L) / 3_600_000L).let { hours ->
                            if (hours > 0) "（约 ${hours} 小时前留下）" else "（刚刚留下）"
                        }
                    }.orEmpty()
                    HistoryLog.add(
                        "假息屏：上次留下的亮度恢复还没完成$age（${r.output}）。" +
                            "不影响正常使用，Shizuku 就绪后会自动补上"
                    )
                }
            }
        }
    }
}
