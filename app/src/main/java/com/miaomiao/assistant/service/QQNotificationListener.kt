package com.miaomiao.assistant.service

import android.app.Notification
import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AssistantRuntime
import com.miaomiao.assistant.core.ReplyChannel
import com.miaomiao.assistant.core.TriggerMatrix
import com.miaomiao.assistant.core.TriggerSource
import com.miaomiao.assistant.ui.FloatingWindow
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.QqSignal
import com.miaomiao.assistant.util.QqPendingMessages

/**
 * QQ 通知监听职责：
 *  1. 诊断：每条 QQ 通知都记录一行（标题/正文/action 数），便于排查「收没收到、为何跳过」；
 *  2. C：QQ 在**前台**时，自动跳到对应会话并回复（不抢走用户、不切到其它 App）；
 *  3. D：QQ 在**后台**时，悬浮球亮提醒，点球才跳回会话（绝不自动切）；
 *  4. 息屏挂机：**只记录，不做任何导航与回复**。
 *
 * 关于第 4 点（重要）：挂机的导航与回复由挂机心跳（QQAccessibilityService.sleepPilotRun
 * → ChatMonitor.sleepTick）**单独负责**。以前这里也抢着做一遍——跳会话、回复、再按 HOME，
 * 两套驱动互相打架；而且那一下 HOME 会把 QQ 踢到后台，心跳里的前台判定随即为假、整个挂机永久停摆。
 * 这就是历史上反复修不好的那个"回了一条之后再也不动"。现在挂机期间这条路只写日志。
 */
class QQNotificationListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())

    /** 已经自检过的非 QQ 包名，避免刷屏（每个 App 进程内只打一次） */
    private val seenPackages = mutableSetOf<String>()

    /** 已提示过「通知文本为空」（QQ 隐藏消息预览时只提示一次，避免刷屏） */
    private var warnedEmptyPreview = false

    /** 已提示过「聚合通知被跳过」（多条连发被 QQ 合并成一条） */
    private var warnedAggregate = false

    /** 防重复：同一条消息 QQ 有时连发两条相同通知，短时间窗口内只处理第一条 */
    private val recentNotifs = LinkedHashMap<String, Long>()
    private val DEDUP_MS = 3000L


    override fun onListenerConnected() {
        HistoryLog.init(this)
        HistoryLog.add("通知监听已连接（能收到 QQ 通知了）")
        // 挂机可能在通知监听重连前就已经启动，QQ 之前发出的通知不会再次触发 onPosted。
        // 只有启用了挂机列表扫描时，才把通知交给心跳的待处理队列。
        // 息屏本身不再吞掉通知触发；“息屏 + 通知”可以独立运行。
        if (AssistantRuntime.decision?.scanList == true) {
            runCatching {
                activeNotifications.orEmpty()
                    .filter { QQAccessibilityService.isQQPackage(it.packageName) }
                    .forEach { sbn ->
                        val extras = sbn.notification.extras
                        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString())
                            .orEmpty().trim()
                        if (title.isNotBlank() && text.isNotBlank() &&
                            !text.contains("条新消息") && !text.contains("条通知")) {
                            QqPendingMessages.mark(title, text, sbn.postTime, sbn.key)
                            HistoryLog.add("通知检查：恢复已有 QQ 通知 标题=\"${title.take(16)}\" 内容=\"${text.take(24)}\"")
                        }
                    }
            }.onFailure { HistoryLog.add("通知检查：读取已有 QQ 通知失败（可能没给通知使用权）") }
        }
    }

    /** 系统把通知监听断开时记录一行：这正是「息屏挂机收不到消息」最容易被误判为代码问题的地方 */
    override fun onListenerDisconnected() {
        HistoryLog.add("⚠ 通知监听已断开：系统把监听关掉了，后台自动回复和自动回复都收不到 QQ 通知（请把本 App 加入省电白名单，再重新开关一次通知使用权）")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (!QQAccessibilityService.isQQPackage(pkg)) {
            // 一次性自检：证明通知监听能收到本机其它 App 的通知
            if (seenPackages.add(pkg)) HistoryLog.add("通知检查：收到其它 App 的通知（监听正常）")
            return
        }

        val cfg = AppConfig(this)
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString())
            .orEmpty().trim()
        val actionCount = sbn.notification.actions?.size ?: 0

        // 关键诊断：每条 QQ 通知都无条件记一行（标题/正文/action 数），一眼看清「收到没、收到什么、为何跳过」
        HistoryLog.add("收到 QQ 通知：标题=\"${title.take(16)}\" 内容=\"${text.take(24)}\"（${actionCount} 个按钮）")

        if (title.isBlank() || text.isBlank()) {
            if (!warnedEmptyPreview) {
                warnedEmptyPreview = true
                HistoryLog.add("QQ 通知里没有内容：可能是 QQ 隐藏了消息预览，去 QQ 设置 → 消息通知 → 打开「通知显示消息详情」")
            }
            return
        }
        // 聚合/无关通知跳过
        if (text.contains("条新消息") || text.contains("条通知") ||
            title == "QQ" || title == "QQ通知") {
            if (!warnedAggregate) {
                warnedAggregate = true
                HistoryLog.add("QQ 把多条消息合并成一条通知了，看不到具体内容，跳过")
            }
            return
        }

        // 记录心跳：最近收到 QQ 通知（供首页显示 + 自检提醒）
        QqSignal.mark(title)

        // 防重复：同一条消息 QQ 有时连发两条相同通知，短窗口内只处理第一条
        if (isDuplicate(sbn.key, title, text)) return

        if (!AssistantRuntime.running) {
            HistoryLog.add("QQ 通知[$title]：助手没启动，只记录不处理")
            return
        }

        val contentIntent: PendingIntent? = sbn.notification.contentIntent
        val qqForeground = QQAccessibilityService.isQQForeground()

        // 后台消息日志（独立开关，只记录）
        if (cfg.backgroundReplyEnabled) {
            HistoryLog.add("后台消息[$title]（只记录）：${text.take(40)}")
        }

        // 基础开关：急停 / 自动回复总开关 / 演示模式，对所有模式统一生效。
        // silentMode = 演示模式，UI 上承诺"只记录日志、不改写也不自动回复"，所以这里也必须拦：
        // 以前它只在改写入口生效，自动回复这条线完全没查，"演示模式下照样自动回复"。
        if (cfg.emergencyStop || !cfg.autoReplyEnabled || cfg.silentMode) {
            HistoryLog.add(
                "自动回复跳过：紧急停止 ${if (cfg.emergencyStop) "已开启" else "没开"}，总开关 ${if (cfg.autoReplyEnabled) "已开启" else "没开"}" +
                    "演示模式 ${if (cfg.silentMode) "已开启" else "没开"}，助手 ${if (AssistantRuntime.running) "在运行" else "没运行"}"
            )
            return
        }

        // 息屏挂机：导航与回复**全部交给挂机心跳**（QQAccessibilityService.sleepPilotRun → ChatMonitor.sleepTick）。
        //
        // 这里以前是第二个驱动源：发 contentIntent 跳会话 → 等 QQ 到前台 → 回复 → 3.5 秒后按 HOME(keyevent 3)。
        // 两套驱动必然互相打架；更致命的是最后那一下 HOME 会把 QQ 踢到后台，而心跳里
        // isQQForeground() 随即为假 → 整个挂机永久停摆。日志表现就是"回了一条之后再也不动"，
        // 正是 git 上多轮「息屏挂机」提交一直没能根治的那个现象。
        // 只有启用了挂机列表扫描时，这条通道才只记录；否则通知按自己的触发配置处理。
        // 这样“息屏 + 通知”不会因为屏幕行为被静默吞掉，同时列表扫描仍只有一个导航驱动源。
        if (AssistantRuntime.decision?.scanList == true) {
            QqPendingMessages.mark(title, text, sbn.postTime, sbn.key)
            HistoryLog.add("自动回复·扫描[$title]（只记录，跳转和回复由后台定时检查统一负责）：${text.take(30)}")
            return
        }

        if (AssistantRuntime.settings?.triggerNotification != true) {
            HistoryLog.add("QQ 通知[$title]：通知触发已关闭，只记录不跳转")
            return
        }

        // QQ 不在前台：只做 D 悬浮球提醒（不自动跳转回复）
        if (!qqForeground) {
            if (cfg.backgroundBadgeEnabled) FloatingWindow.markBackgroundMessage(this, title, contentIntent)
            return
        }

        if (AssistantRuntime.settings?.replyChannel == ReplyChannel.JUMP &&
            TriggerMatrix.allowed(TriggerSource.NOTIFICATION, ReplyChannel.JUMP)
        ) {
                // C：跳到对应会话，稍后触发一次自动回复（仅 QQ 前台；QQ 打开慢会轮询重试）
                if (contentIntent == null || runCatching { contentIntent.send(this, 0, null) }.isFailure) {
                    HistoryLog.add("QQ内跳转回复取消：这条通知点不开对应会话")
                    return
                }
                HistoryLog.add("QQ内跳转回复[$title]：${text.take(30)}")
                waitForChat(
                    maxAttempts = 8,
                    onTimeout = { HistoryLog.add("QQ内跳转回复取消：没能确认对应的聊天页") },
                    tryReady = { finalAttempt ->
                        val svc = QQAccessibilityService.instance
                        val current = AppConfig(this)
                        if (!AssistantRuntime.running || !current.autoReplyEnabled || current.emergencyStop || current.silentMode) true
                        else svc?.tryNotificationReply(text, title, "notification:${sbn.key}:${sbn.postTime}", finalAttempt) == true
                    }
                )
        } else {
            // 就地回复交给当前聊天页的 ChatMonitor；通知不会抢走用户当前页面。
            HistoryLog.add("前台模式[$title]（直接在当前聊天里回复，不跳转）：${text.take(30)}")
        }
    }

    /** 同一通知来源的重复消息：同名会话不能互相吞掉通知。 */
    private fun isDuplicate(source: String, title: String, text: String): Boolean {
        val key = "$source|$title|$text"
        val now = System.currentTimeMillis()
        recentNotifs.entries.removeAll { now - it.value > DEDUP_MS }
        val last = recentNotifs[key]
        if (last != null && now - last < DEDUP_MS) return true
        recentNotifs[key] = now
        while (recentNotifs.size > 50) recentNotifs.remove(recentNotifs.keys.first())
        return false
    }

    /** Foreground alone does not establish that the intended chat has opened. */
    private fun waitForChat(maxAttempts: Int, onTimeout: () -> Unit, tryReady: (Boolean) -> Boolean) {
        val runnable = object : Runnable {
            var attempt = 0
            override fun run() {
                attempt++
                if (QQAccessibilityService.isQQForeground() && tryReady(attempt >= maxAttempts)) return
                if (attempt >= maxAttempts) { onTimeout(); return }
                handler.postDelayed(this, 800L)
            }
        }
        handler.postDelayed(runnable, 800L)
    }
}
