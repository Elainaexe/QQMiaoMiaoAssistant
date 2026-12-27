package com.miaomiao.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.miaomiao.assistant.MainActivity
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AssistantRuntime
import com.miaomiao.assistant.core.AchievementTracker
import com.miaomiao.assistant.core.GamePackageMatcher
import com.miaomiao.assistant.core.ForegroundWindowPolicy
import com.miaomiao.assistant.core.ChatMonitor
import com.miaomiao.assistant.core.FakeScreenOff
import com.miaomiao.assistant.core.ReplyBank
import com.miaomiao.assistant.core.SafetyGuard
import com.miaomiao.assistant.core.ShizukuBridge
import com.miaomiao.assistant.core.TextProcessor
import com.miaomiao.assistant.core.UserTakeoverPolicy
import com.miaomiao.assistant.core.QqPageEvidence
import com.miaomiao.assistant.core.QqMomentDraftRunner
import com.miaomiao.assistant.core.PersonaProvider
import com.miaomiao.assistant.service.FakeScreenOffService
import com.miaomiao.assistant.ui.FloatingWindow
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.NodeProbePolicy
import com.miaomiao.assistant.util.AssistantSentMessageCache
import com.miaomiao.assistant.util.ReplyWatermark
import kotlin.collections.ArrayDeque

/**
 * 核心无障碍服务。
 *
 * 职责：
 *  1. 监听 QQ/QQ 国际版的文本变化、点击、窗口切换事件
 *  2. 找到输入框（com.tencent.mobileqq:id/input，找不到则找任意可编辑控件）
 *  3. 读取当前文本 → TextProcessor 改写 → ACTION_SET_TEXT 写回（含防回显保护）
 *  4. 检测点击发送按钮 → 兜底处理一次
 *  5. 转发事件给 ChatMonitor（新消息检测）→ AutoReplyEngine（自动回复）
 *
 * 注意：QQ 版本升级可能导致节点 ID 变化，若失效请按 README「适配说明」微调。
 */
class QQAccessibilityService : AccessibilityService() {

    private var touchInteractionActive = false
    private var lastTouchInteractionAt = Long.MIN_VALUE
    private var touchInteractionSerial = 0L
    private val recoveryExit = com.miaomiao.assistant.core.QqRecoveryExitPolicy()

    /** Recovery also respects touches inside the normal self-action suppression interval. */
    fun canRecoverQqPage(): Boolean {
        val cfg = config()
        val graceMs = maxOf(1_500L, if (cfg.userTakeoverEnabled) cfg.userTakeoverGraceSec * 1_000L else 0L)
        return !touchInteractionActive &&
            (lastTouchInteractionAt == Long.MIN_VALUE || SystemClock.elapsedRealtime() - lastTouchInteractionAt >= graceMs) &&
            !isUserTakeoverActive() && !isReplyPending() && !com.miaomiao.assistant.core.AutoReplyEngine.isAiPending()
    }

    companion object {
        const val TAG = "MiaomiaoSvc"

        const val PKG_QQ = "com.tencent.mobileqq"
        const val PKG_QQI = "com.tencent.mobileqqi"
        /** 已知 QQ 系包名：普通版 / 国际版 / TIM / 轻聊版，统一用于判断「这通知/前台是不是 QQ」 */
        val QQ_PACKAGES = listOf(
            PKG_QQ,
            PKG_QQI,
            "com.tencent.tim",
            "com.tencent.qqlite"
        )

        /** 判断某包名是否 QQ 系应用 */
        fun isQQPackage(pkg: String?): Boolean = pkg != null && pkg in QQ_PACKAGES
        /**
         * 输入框候选资源 ID（按优先级排列）。
         * QQ 升级后节点 ID 可能变化，失效时在此追加新 ID 即可（旧 ID 保留无害），
         * 若全部未命中会自动降级为"任意可编辑节点"。
         */
        val INPUT_IDS = listOf(
            "$PKG_QQ:id/input",
            "$PKG_QQI:id/input",
            "$PKG_QQ:id/editText",
            "$PKG_QQ:id/aio_input",
            "$PKG_QQ:id/et_input"
        )

        /** 发送按钮候选资源 ID（同样支持按版本追加，全部未命中则按文字/描述兜底） */
        val SEND_IDS = listOf(
            "$PKG_QQ:id/send_btn",
            "$PKG_QQI:id/send_btn",
            "$PKG_QQ:id/iv_send",
            "$PKG_QQ:id/btn_send",
            "$PKG_QQ:id/send"
        )

        /** 底部主导航标签文案：用来判断"当前在消息列表页"（聊天页没有这一栏） */
        val BOTTOM_TABS = listOf("消息", "联系人", "动态")

        const val DEBOUNCE_MS = 500L

        /** 息屏挂机心跳间隔（毫秒） */
        const val SLEEP_PILOT_MS = 700L

        /** 息屏挂机期间 QQ 不在前台超过这么久就重新拉起（毫秒，失败时按倍数退避） */
        const val SLEEP_RELAUNCH_MS = 6000L

        /** 重新拉起 QQ 的退避上限（毫秒）：系统弹窗消失后应在几十秒内恢复扫描 */
        const val SLEEP_RELAUNCH_MAX_MS = 24_000L

        /** 假息屏服务启动/重连宽限期，避免点击挂机后服务尚未完成 onCreate 就被误关。 */
        const val FAKE_OFF_MISSING_GRACE_MS = 8_000L

        /**
         * 心跳超过这么久没跑过一跳 = 已经死了（毫秒）。
         * 取心跳间隔的 ~4 倍：既不会被单次卡顿误判，又能在死掉后几秒内自动重启。
         */
        const val SLEEP_PILOT_DEAD_MS = 5000L

        /** 一次回复流程（含人为随机延迟）最长允许持续多久，超过就不再等（毫秒） */
        const val REPLY_PENDING_MAX_MS = 20_000L
        private const val MISCHIEF_TICK_MS = 5_000L
        private const val MISCHIEF_3_MIN_MS = 3 * 60_000L
        private const val MISCHIEF_5_MIN_MS = 5 * 60_000L
        private const val MISCHIEF_10_MIN_MS = 10 * 60_000L
        private const val MISCHIEF_20_MIN_MS = 20 * 60_000L
        @Volatile
        var instance: QQAccessibilityService? = null
            private set

        /** 判断节点是否输入框：可编辑，或命中任一已知输入框 ID */
        fun isInputNode(n: AccessibilityNodeInfo): Boolean =
            n.isEditable || (n.viewIdResourceName?.let { it in INPUT_IDS } ?: false)

        /** 当前前台是否 QQ 系应用（普通版/国际版/TIM/轻聊版），靠无障碍可见窗口判断，用于"QQ 内跳转回复" */
        fun isQQForeground(): Boolean {
            val svc = instance ?: return false
            return runCatching {
                // windows 里可能同时保留 QQ 和系统通知栏/控制中心。只看 any 会在
                // 下拉系统面板后仍返回 true，随后挂机继续滑动或点击，正是本轮日志里的
                // “com.android.systemui 在前台但仍操作 QQ”。系统窗口优先视为 QQ 不在前台；
                // 自己的黑色遮罩则允许继续操作其下方的 QQ 窗口。
                val activePkg = svc.rootInActiveWindow?.packageName?.toString().orEmpty()
                val visible = svc.windows.mapNotNull { it.root?.packageName?.toString() }
                ForegroundWindowPolicy.canInteractWithQq(activePkg, svc.packageName, visible, QQ_PACKAGES)
            }.getOrDefault(false)
        }
    }

    private var cachedConfig: AppConfig? = null
    private var processing = false
    private var lastSet: String? = null
    private var lastWriteTime = 0L
    private var sleepPilotRunning = false

    /** 亮屏托管时把手机控制权让给正在操作手机的人。 */
    private val userTakeoverPolicy = UserTakeoverPolicy()
    @Volatile private var userTakeoverWasActive = false
    private var lastTakeoverEvent = "未知事件"

    /** 上一次心跳真正跑完的时刻：用来识别"心跳已死"并自动重启（毫秒时间戳） */
    @Volatile
    private var sleepPilotLastTickAt = 0L

    /** 心跳异常日志的节流时刻 */
    private var lastPilotErrorLogAt = 0L

    /** 心跳被应用开关或临时状态挡住时的节流日志。 */
    private var lastPilotPauseReason = ""
    private var lastPilotPauseLogAt = 0L

    /** 是否正在回复（发送）中；供挂机决定"先别离开会话页" */
    @Volatile
    private var replyPending = false

    /** 回复流程开始的时刻（超时兜底用） */
    @Volatile
    private var replyPendingSince = 0L
    @Volatile private var replyBatchSince = 0L
    @Volatile private var replyBatchRunId = -1L

    /** 息屏挂机：QQ 开始"不在前台"的时刻（0 = 在前台），用于超时重新拉起 QQ */
    private var sleepPilotNotForegroundSince = 0L

    /** 息屏挂机：上一次尝试拉起 QQ 的时刻（拉不起来时退避，避免每 6 秒刷一条日志） */
    private var lastRelaunchAttemptAt = 0L

    /** 息屏挂机：失败退避次数（成功或 QQ 回到前台后归零） */
    private var relaunchFailures = 0

    /** 桌面模式开启时，避免对同一个非桌面前台反复记录暂停日志。 */
    private var lastRelaunchSuppressedPackage = ""

    /** 息屏挂机：是否已经提示过"找不到 QQ 启动入口"（只提示一次，避免刷屏） */
    private var warnedNoQqLaunch = false

    /** 息屏挂机：黑屏服务消失后给它一个启动/重连宽限期，超过后自动关闭挂机状态。 */
    private var fakeOffMissingSince = 0L

    /** 息屏挂机：最近一次成功拉起的 QQ 包名（只在变化时打日志） */
    private var lastLaunchedQqPkg = ""

    private val chatMonitor = ChatMonitor()
    // Basic：以下 runner/菜单均为无动作兼容桩，EditionAgent 不调度接管动作。
    // 窗口/取消回调仍可调用但为空操作；动作入口返回禁用，busy/blocksAutomation 固定空闲，不表示功能已激活。
    private val momentDraftRunner = QqMomentDraftRunner(this)
    private val forwardRunner = com.miaomiao.assistant.core.QqForwardRunner(this)
    private val visualForwardMenu = com.miaomiao.assistant.core.QqVisualMenu(this)
    private val favoriteRunner = com.miaomiao.assistant.core.QqFavoriteRunner(this)

    fun maybeSendFavorite(chat: String, isGroup: Boolean?, incoming: String, reply: String, runId: Long, persona: PersonaProvider.AiPersona) {
        // No favourite dispatch in the basic edition.
    }

    @Suppress("UNUSED_PARAMETER")
    fun canSendFavorite(runId: Long, chat: String): Boolean = false

    // Basic boundary: favorite, forward and moment runners are edition stubs; legacy private helpers below are unreachable.
    // Keep them aligned with the full service call graph, but add no new Basic call sites.
    fun favoriteCandidates(chat: String, latestReply: String): List<QqPageEvidence.Node> {
        val pair = currentQqSnapshot() ?: return emptyList()
        return try { com.miaomiao.assistant.core.QqFavoritePolicy.candidates(pair.second, chat, latestReply) }
        finally { pair.first.recycle() }
    }

    private fun favoriteChatMatches(snapshot: QqPageEvidence.Snapshot, chat: String, reply: String): Boolean {
        val page = QqPageEvidence.page(snapshot)
        if (page !in setOf(QqPageEvidence.Page.CHAT, QqPageEvidence.Page.EMOJI_PANEL)) return false
        val visible = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true }
        return visible.filter { it.id == "$PKG_QQ:id/3kc" }.singleOrNull()?.text == chat &&
            visible.none { it.editable && it.text.isNotBlank() } &&
            visible.filter { it.id in setOf("$PKG_QQ:id/mjn", "$PKG_QQ:id/mkj") }
                .maxByOrNull { it.bounds!!.bottom }?.let { it.id == "$PKG_QQ:id/mjn" && it.text == reply } == true
    }

    fun openFavoritePanel(chat: String, reply: String, runId: Long): Boolean {
        if (!canSendFavorite(runId, chat)) return false
        val pair = currentQqSnapshot() ?: return false
        try {
            if (!favoriteChatMatches(pair.second, chat, reply)) return false
            if (QqPageEvidence.page(pair.second) == QqPageEvidence.Page.EMOJI_PANEL) return true
            val control = pair.second.nodes.singleOrNull { it.visible && it.description == "表情" &&
                it.bounds?.hasArea == true && it.bounds.top > windowHeight(pair.first) / 2 } ?: return false
            val b = control.bounds!!
            return tapPoint((b.left + b.right) / 2, (b.top + b.bottom) / 2, "收藏表情：打开已确认的表情入口")
        } finally { pair.first.recycle() }
    }

    fun selectFavoriteTab(chat: String, reply: String, runId: Long): Boolean {
        if (!canSendFavorite(runId, chat)) return false
        val pair = currentQqSnapshot() ?: return false
        try {
            if (!favoriteChatMatches(pair.second, chat, reply)) return false
            val target = QqPageEvidence.targets(pair.second, QqPageEvidence.Action.EMOJI_COLLECTION_TAB).singleOrNull() ?: return false
            if (target.node.selected) return true
            val b = target.node.bounds!!
            return tapPoint((b.left + b.right) / 2, (b.top + b.bottom) / 2, "收藏表情：选择收藏标签")
        } finally { pair.first.recycle() }
    }

    fun clickFavorite(chat: String, reply: String, candidate: QqPageEvidence.Node, imageHash: String, runId: Long): Boolean {
        if (!canSendFavorite(runId, chat) || favoriteCandidates(chat, reply).none { it.bounds == candidate.bounds && it.description == candidate.description }) return false
        val cfg = config()
        val previous = cfg.favoriteDispatchJson
        val now = System.currentTimeMillis()
        val attempts = runCatching { com.miaomiao.assistant.core.QqFavoritePolicy.dispatchAttempts(previous) }
            .getOrElse { HistoryLog.add("收藏表情：派发记录损坏，保留数据且不发送"); return false }
        if (!com.miaomiao.assistant.core.QqFavoritePolicy.mayDispatch(attempts, now)) return false
        val record = com.miaomiao.assistant.core.StructuredJson.encode(mapOf("version" to 1,
            "attempts" to (attempts.filter { now - it < 24 * 60 * 60_000L } + now), "chat" to chat,
            "imageHash" to imageHash, "state" to "UNCONFIRMED"))
        if (!cfg.storeFavoriteDispatch(record)) return false
        val b = candidate.bounds ?: return false
        val clicked = tapPoint((b.left + b.right) / 2, (b.top + b.bottom) / 2, "收藏表情：请求发送已比对两帧的随机收藏")
        if (clicked) SafetyGuard.recordSent()
        else if (cfg.favoriteDispatchJson == record && !cfg.storeFavoriteDispatch(previous)) HistoryLog.add("收藏表情：点击失败，间隔回滚保存失败，保留间隔")
        return clicked
    }

    fun resetForwardMenu() = visualForwardMenu.reset()

    /** Android 11+ accessibility screenshot; only active QQ, never another app or a network upload. */
    fun captureQqScreenshot(runId: Long, callback: (android.graphics.Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !AssistantRuntime.running ||
            AssistantRuntime.generation != runId || isUserTakeoverActive() || !isQQForeground()) { callback(null); return }
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val buffer = result.hardwareBuffer
                    val bitmap = try { runCatching {
                        android.graphics.Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.let { hardware ->
                            try { hardware.copy(android.graphics.Bitmap.Config.ARGB_8888, false) } finally { hardware.recycle() }
                        }
                    }.getOrNull() } finally { buffer.close() }
                    if (!AssistantRuntime.running || AssistantRuntime.generation != runId || isUserTakeoverActive() || !isQQForeground()) {
                        bitmap?.recycle(); callback(null)
                    } else callback(bitmap)
                }
                override fun onFailure(errorCode: Int) { callback(null) }
            })
        } catch (_: Exception) { callback(null) }
    }
    @Volatile private var nodeProbeUntil = 0L
    private var nodeProbeToken = 0L

    fun isNodeProbeActive(): Boolean = SystemClock.elapsedRealtime() < nodeProbeUntil

    fun beginNodeProbe(): Long? {
        if (isNodeProbeActive() || processing || isReplyPending() || com.miaomiao.assistant.core.AutoReplyEngine.isAiPending() ||
            momentDraftRunner.busy || forwardRunner.busy || favoriteRunner.busy) return null
        nodeProbeToken++
        nodeProbeUntil = SystemClock.elapsedRealtime() + 20_000L
        debounceHandler.removeCallbacks(debounceRunnable)
        debounceHandler.removeCallbacks(sendBallRefreshRunnable)
        cancelContentRefresh()
        FloatingWindow.hideAttach(this, "正在采集 QQ 页面")
        HistoryLog.add("QQ 节点探针：暂缓托管导航、改写与自动发送 20 秒上限，防止目标菜单被关闭")
        return nodeProbeToken
    }

    fun endNodeProbe(token: Long) { if (nodeProbeToken == token) nodeProbeUntil = 0L }

    private val debounceHandler = Handler(Looper.getMainLooper())
    private val debounceRunnable = Runnable { runDebouncedProcess() }
    // COMMON-BEGIN: service.content-refresh
    private val contentRefreshSchedule = com.miaomiao.assistant.core.ContentRefreshSchedule()
    private val contentRefreshRunnable = Runnable {
        contentRefreshSchedule.started(SystemClock.elapsedRealtime())
        if (instance === this && !isNodeProbeActive() && !momentDraftRunner.blocksAutomation() &&
            !forwardRunner.blocksAutomation() && !favoriteRunner.busy && isQQActiveWindow()) {
            // Acquire fresh nodes only when work actually runs. Never retain event roots.
            chatMonitor.onContentChanged(this, config(), rootInActiveWindow)
            updateSendBall()
        }
    }

    private fun scheduleContentRefresh() {
        val delay = contentRefreshSchedule.request(SystemClock.elapsedRealtime()) ?: return
        debounceHandler.postDelayed(contentRefreshRunnable, delay)
    }

    private fun cancelContentRefresh() {
        debounceHandler.removeCallbacks(contentRefreshRunnable)
        contentRefreshSchedule.reset()
    }
    // COMMON-END: service.content-refresh
    private val sendBallRefreshRunnable = Runnable {
        // 强制刷新：绕过 300ms 限频，让「键盘开合/重进 QQ」的定点校准都能立刻执行
        lastBallUpdate = 0
        updateSendBall()
    }
    /** 用户停止操作后，即使当前组合没有心跳，也要把接管状态和吸附球恢复回来。 */
    private val takeoverRefreshRunnable = Runnable {
        refreshUserTakeoverState()
        if (isQQActiveWindow()) updateSendBall()
    }
    private var ballSanityRunning = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sleepPilotRunnable = Runnable { sleepPilotRun() }
    private val mischiefRunnable = Runnable { mischiefTick() }
    private var mischiefStartedAt = 0L
    private var mischiefReturnedToQq = false
    private var mischiefStage = 0
    private var lastAnnouncedGamePackage = ""
    private val genshinLaunchCue by lazy { GenshinLaunchCue(this, mainHandler) }
    private var lastBallUpdate = 0L
    private var lastSendDebugKey = ""
    /** 发送时改写按钮的隐藏原因，避免每次无障碍事件都刷同一行日志。 */
    private var lastSendBallHideReason = ""
    private var lastImeVisible: Boolean? = null

    private fun config(): AppConfig {
        if (cachedConfig == null) cachedConfig = AppConfig(this)
        return cachedConfig!!
    }

    /** 给挂机逻辑（ChatMonitor）读配置用：同一份缓存实例，不是每次都新建 */
    fun appConfig(): AppConfig = config()

    fun tryNotificationReply(text: String, chat: String, occurrenceId: String, finalAttempt: Boolean): Boolean =
        if (isNodeProbeActive() || momentDraftRunner.blocksAutomation() || forwardRunner.blocksAutomation() || favoriteRunner.busy) false else
            chatMonitor.tryNotificationReply(this, config(), text, chat, occurrenceId, finalAttempt)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        resetState()
        HistoryLog.init(this)
        ReplyWatermark.init(this)
        ReplyBank.seedReplyRules(config())
        HistoryLog.add("无障碍服务已连接")
        val connectedCfg = config()
        HistoryLog.add(
            "无障碍服务状态：消息改写=${if (connectedCfg.masterEnabled) "开" else "关"}；" +
                "自动回复=${if (connectedCfg.autoReplyEnabled) "开" else "关"}；" +
                "演示模式=${if (connectedCfg.silentMode) "开" else "关"}；" +
                "紧急停止=${if (connectedCfg.emergencyStop) "开" else "关"}"
        )
        Log.d(TAG, "service connected")
        showStatusNotification()
        updateSendBall()
        SessionRecovery.init(this)
        if (SessionRecovery.isArmed(this) && !AssistantRuntime.running) {
            val restored = runCatching { SessionRecovery.restore(this) }.getOrElse { problem ->
                HistoryLog.add("后台恢复异常：无障碍重连阶段=${problem.javaClass.simpleName}；已停止本次恢复")
                com.miaomiao.assistant.util.DecisionLog.event(
                    "service", "", "accessibility_restore", problem.javaClass.simpleName
                )
                AssistantRuntime.stop()
                SessionRecovery.disarm()
                false
            }
            if (restored && AssistantRuntime.running) {
                HistoryLog.add("后台恢复：无障碍服务重连时已立即恢复会话")
                runCatching {
                    androidx.core.content.ContextCompat.startForegroundService(
                        this, Intent(this, EditionAgent.serviceClass)
                    )
                }.onFailure { problem ->
                    HistoryLog.add("后台保活服务未能立即启动：${problem.javaClass.simpleName}；已记录失败原因")
                    com.miaomiao.assistant.util.DecisionLog.event(
                        "service", "", "keepalive_restart", problem.javaClass.simpleName
                    )
                }
            } else if (SessionRecovery.isArmed(this)) {
                HistoryLog.add("后台恢复失败：无障碍重连未恢复会话；保持启动标记，等待后台兜底")
            }
        }
        // 一键启动可能早于系统绑定服务；等真正连接后再开始统计这一轮运行，
        // 避免“无障碍未连接”时提前点亮首次运行成就。
        if (AssistantRuntime.running) AchievementTracker.startRun(this, config())
        // 无障碍服务重连后，如果首页“一键启动”仍在运行，必须把心跳接回来。
        // 以前心跳只在用户点「息屏挂机」那一刻启动一次：服务被系统回收/重启（挂机长时间运行时很常见）
        // 之后就再也不会自己回来 —— 表现为"黑屏还压着，但永远不再回复"，只能靠用户手动重进。
        if (AssistantRuntime.running && AssistantRuntime.decision?.startHeartbeat == true) {
            HistoryLog.add("一键启动：助手还在运行，恢复后台定时检查")
            startAssistantPilot()
        }
        if (AssistantRuntime.running) startMischiefMonitor()
    }

    /** 常驻状态通知（点按打开设置；没授权通知权限则静默跳过） */
    private fun showStatusNotification() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val channelId = "miaomiao_status"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "服务状态", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val n = builder
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentTitle("QQ喵喵助手运行中")
            .setContentText("自动改写 / 自动回复已就绪，点按打开设置")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        runCatching { nm.notify(1001, n) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // 无论事件包名（TYPE_WINDOWS_CHANGED 的 package 常为 null）：只要当前活动窗口已不是 QQ，就收起吸附球，
        // 覆盖 Home 键 / 最近任务切走 / 其它 app 抢占前台等"离开 QQ"场景，避免球残留桌面。
        if (FloatingWindow.isAttachShowing() && !isQQActiveWindow()) {
            FloatingWindow.hideAttach(this, "QQ 不在前台")
        }

        // 键盘(IME)开合检测：键盘的包名不是 QQ，必须放在包名过滤之前才能捕获。
        // 只在窗口类事件上检测，避免打字时文字/内容事件洪水期反复遍历窗口列表（省电）。
        val et = event.eventType
        recordUserInteraction(event)
        if (et == AccessibilityEvent.TYPE_WINDOWS_CHANGED || et == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            momentDraftRunner.onWindowChanged()
        }
        // User interaction is still recorded, but draft actions own QQ until completion/cancellation.
        if (isNodeProbeActive() || momentDraftRunner.blocksAutomation() || forwardRunner.blocksAutomation() || favoriteRunner.busy) return
        if (et == AccessibilityEvent.TYPE_WINDOWS_CHANGED || et == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            detectImeChange()
        }

        val pkg = event.packageName?.toString() ?: return
        // 统一用 isQQPackage：普通版 / 国际版 / TIM / 轻聊版。
        // 以前这里只认前两个，导致 QQ_PACKAGES 里另外两个包"通知侧认、无障碍侧不认"——
        // 装上 TIM 时会静默空转（isQQForeground 说在前台，无障碍却一个事件都收不到）。
        if (!isQQPackage(pkg)) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                // 进入/离开聊天窗口：重置状态，交给消息监听
                cancelContentRefresh()
                resetState()
                FloatingWindow.hidePersonaRing(this)
                chatMonitor.onWindowChanged(this, config(), rootInActiveWindow, event.className?.toString().orEmpty())
                updateSendBall()
                // 重进 QQ（从最近任务回来）时窗口动画未结束，多校准两次，避免球停在旧/过渡坐标
                debounceHandler.removeCallbacks(sendBallRefreshRunnable)
                debounceHandler.postDelayed(sendBallRefreshRunnable, 300)
                debounceHandler.postDelayed(sendBallRefreshRunnable, 700)
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                // 点击发送按钮 → 兜底改写（补漏：打字后立刻点发送、防抖还没触发的情况）
                val source = event.source ?: return
                val vid = source.viewIdResourceName.orEmpty()
                val txt = source.text?.toString().orEmpty()
                val desc = source.contentDescription?.toString().orEmpty()
                if (vid in SEND_IDS || vid.contains("send") || txt == "发送" || desc == "发送") {
                    Log.d(TAG, "点击发送，兜底处理")
                    doProcess()
                }
                source.recycle()
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                onTextChanged()
                updateSendBall()
            }

            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
    // COMMON-BEGIN: service.content-event
                // One queued refresh survives event bursts without repeatedly reading the page.
                scheduleContentRefresh()
    // COMMON-END: service.content-event
            }
        }
    }

    /** 记录真实用户交互；助手自己的手势会由 markSelfAction 短暂屏蔽。 */
    private fun recordUserInteraction(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START ||
            event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END) {
            touchInteractionActive = event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START
            lastTouchInteractionAt = SystemClock.elapsedRealtime()
            touchInteractionSerial++
            recoveryExit.clear()
        }
        val cfg = config()
        if (!cfg.userTakeoverEnabled || cfg.userTakeoverGraceSec <= 0) return
        val eventPackage = event.packageName?.toString().orEmpty()
        // 自己的无障碍动作会产生窗口/文本事件；系统 UI 事件也不代表用户正在 QQ 内操作。
        val touch = event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START ||
            event.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END
        if (!touch && (eventPackage == packageName || eventPackage == "com.android.systemui")) return
        val interaction = when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> true
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> isChatInputEvent(event, eventPackage)
            else -> false
        }
        if (!interaction) {
            refreshUserTakeoverState()
            return
        }
        val eventName = when (event.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> "TYPE_TOUCH_INTERACTION_START"
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> "TYPE_TOUCH_INTERACTION_END"
            AccessibilityEvent.TYPE_VIEW_CLICKED -> "TYPE_VIEW_CLICKED"
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> "TYPE_VIEW_LONG_CLICKED"
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> "TYPE_VIEW_TEXT_CHANGED"
            else -> event.eventType.toString()
        }
        lastTakeoverEvent = "$eventName@${eventPackage.ifBlank { "未知包" }}"
        // 某些设备没有触摸事件，点进聊天编辑框也应立即让出控制权。
        userTakeoverPolicy.onUserActivity(SystemClock.elapsedRealtime(),
            touch = touch || event.eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
        refreshUserTakeoverState()
        debounceHandler.removeCallbacks(takeoverRefreshRunnable)
        val delayMs = cfg.userTakeoverGraceSec.toLong().coerceAtLeast(1L) * 1000L + 120L
        debounceHandler.postDelayed(takeoverRefreshRunnable, delayMs)
    }

    /**
     * 文本变化事件很多并不来自用户正在输入：QQ 刷新会话列表、搜索框同步以及
     * 无障碍树重建都可能发出 TYPE_VIEW_TEXT_CHANGED。只有确认事件源是 QQ 的可编辑
     * 聊天输入框，才让它触发用户接管，避免列表刷新把托管状态无故暂停。
     */
    private fun isChatInputEvent(event: AccessibilityEvent, eventPackage: String): Boolean {
        if (!isQQPackage(eventPackage)) return false
        val source = event.source ?: return false
        return try {
            val sourcePackage = source.packageName?.toString().orEmpty()
            if (sourcePackage.isNotBlank() && !isQQPackage(sourcePackage)) return false
            if (!source.isEditable || isSearchBoxNode(source)) return false

            // Prefer the same resource IDs used by the write path. For QQ variants with
            // different IDs, require an input-like name or a node in the lower chat area.
            val id = source.viewIdResourceName?.lowercase().orEmpty()
            if (source.viewIdResourceName in INPUT_IDS ||
                id.contains("input") || id.contains("edit") ||
                id.contains("aio") || id.contains("reply")
            ) return true

            val bounds = Rect().also { source.getBoundsInScreen(it) }
            val screenHeight = resources.displayMetrics.heightPixels
            bounds.height() > 0 && bounds.top >= (screenHeight * 0.20f).toInt()
        } finally {
            source.recycle()
        }
    }

    private fun refreshUserTakeoverState(): Boolean {
        val cfg = config()
        val state = userTakeoverPolicy.state(
            SystemClock.elapsedRealtime(),
            if (cfg.userTakeoverEnabled) cfg.userTakeoverGraceSec else 0
        )
        // 长按和拖动可能超过恢复倒计时；丢失 END 时保留有界兜底。
        val holding = touchInteractionActive && cfg.userTakeoverEnabled && cfg.userTakeoverGraceSec > 0 &&
            SystemClock.elapsedRealtime() - lastTouchInteractionAt in 0L..60_000L
        if (holding && !state.yielding) return true
        if (state.yielding != userTakeoverWasActive) {
            userTakeoverWasActive = state.yielding
            if (state.yielding) {
                chatMonitor.interruptGroupRead()
                AchievementTracker.recordTakeover(this, cfg)
                HistoryLog.add("你先操作，我先停手（$lastTakeoverEvent）：暂停 ${cfg.userTakeoverGraceSec} 秒")
            } else if (cfg.userTakeoverEnabled && cfg.userTakeoverGraceSec > 0) {
                val idleSec = if (state.lastActivityAt > 0L) {
                    ((SystemClock.elapsedRealtime() - state.lastActivityAt).coerceAtLeast(0L) / 1000.0)
                } else {
                    cfg.userTakeoverGraceSec.toDouble()
                }
                HistoryLog.add("恢复自动运行（你已空闲 ${"%.1f".format(java.util.Locale.US, idleSec)} 秒，继续上一轮）")
            }
            if (isQQActiveWindow()) updateSendBall()
        }
        return state.yielding
    }

    fun isUserTakeoverActive(): Boolean = refreshUserTakeoverState()

    /** 在助手即将执行点击、滑动或发送前设置短暂自操作保护，避免自己的事件触发接管。 */
    fun markSelfAction() {
        val cfg = config()
        if (!cfg.userTakeoverEnabled || cfg.userTakeoverGraceSec <= 0) return
        userTakeoverPolicy.onSelfAction(SystemClock.elapsedRealtime())
    }

    /** 文本变化事件 → 按触发模式决定是否处理 */
    private fun onTextChanged() {
        val cfg = config()
        if (!cfg.masterEnabled) return

        when (cfg.processingMode) {
            // 发送时改写：打字时不碰输入框，只在点击发送那一刻替换（部分 QQ 版本可能失效）
            AppConfig.MODE_SEND -> return

            // 自动改写（推荐）：打字停顿后自动改输入框内容
            else -> {
                debounceHandler.removeCallbacks(debounceRunnable)
                debounceHandler.postDelayed(debounceRunnable, DEBOUNCE_MS)
            }
        }
    }

    /** 停顿后触发：自动改写（打字停顿后自动改） */
    private fun runDebouncedProcess() {
        val cfg = config()
        if (!cfg.masterEnabled) return
        doProcess()
    }

    /** 改写开关与托管开关独立，关闭改写时立即撤掉发送位置的透明覆盖层。 */
    fun refreshRewriteControls() {
        debounceHandler.removeCallbacks(debounceRunnable)
        updateSendBall()
    }

    /** 当前活动窗口是否仍是 QQ 系（用 rootInActiveWindow 包名判断，不依赖事件包名） */
    private fun isQQActiveWindow(): Boolean {
        val root = rootInActiveWindow ?: return false
        return isQQPackage(root.packageName?.toString())
    }

    /** 检测键盘(IME)开合，变化时打一串快速校准点，让吸附球紧跟键盘展开/收起动画 */
    private fun detectImeChange() {
        val imeVisible = runCatching {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }.getOrDefault(false)
        if (lastImeVisible == imeVisible) return
        lastImeVisible = imeVisible
        // 球没显示时只更新状态、不打校准链（球事后出现由事件驱动定位即可）
        if (!FloatingWindow.isAttachShowing()) return
        debounceHandler.removeCallbacks(sendBallRefreshRunnable)
        debounceHandler.postDelayed(sendBallRefreshRunnable, 100)
        debounceHandler.postDelayed(sendBallRefreshRunnable, 260)
        debounceHandler.postDelayed(sendBallRefreshRunnable, 440)
        debounceHandler.postDelayed(sendBallRefreshRunnable, 650)
        debounceHandler.postDelayed(sendBallRefreshRunnable, 880)
    }

    /** QQ 应用窗口的窗口级屏幕矩形（AccessibilityWindowInfo，比节点级坐标稳）。取面积最大的 QQ 窗口（聊天窗恒最大，避开 84x84 迷你窗/过渡态小窗） */
    private fun activeQQWindowRect(): Rect? {
        return runCatching {
            val qqWins = windows.filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                isQQPackage(it.root?.packageName?.toString())
            }
            val win = qqWins.maxByOrNull { w -> val r = Rect(); w.getBoundsInScreen(r); 1L * r.width() * r.height() }
            win ?: return@runCatching null
            val r = Rect()
            win.getBoundsInScreen(r)
            r
        }.getOrNull()
    }

    /** 启动吸附球周期自检（幂等）：即使 Home 键不发无障碍事件，也能在 800ms 内收起残留的球 */
    private fun startBallSanity() {
        if (ballSanityRunning) return
        ballSanityRunning = true
        debounceHandler.post(::ballSanityCheck)
    }

    private fun ballSanityCheck() {
        ballSanityRunning = false
        if (!FloatingWindow.isAttachShowing()) return
        if (QQAccessibilityService.isQQForeground()) {
            ballSanityRunning = true
            // 1.5s 兜底轮询（键盘开合已由 detectImeChange 快速校准，这里只做"没事件时"的兜底，拉长间隔省电）
            debounceHandler.postDelayed(::ballSanityCheck, 1500)
            // 周期重定位：键盘开/关、窗口缩放等过渡动画结束后，把球拉回发送键真实位置，
            // 解决“收起键盘后球停在键盘态旧位置/偏上”的收敛问题
            updateSendBall()
        } else {
            FloatingWindow.hideAttach(this, "QQ 不在前台")
        }
    }

    /**
     * 「发送时改写」模式的吸附球：把悬浮球贴在 QQ 发送按钮上盖住它。
     * 只有 processingMode == MODE_SEND 时启用；不在 QQ 聊天窗口（找不到发送按钮）时隐藏。
     * 用户点"发送"位置 = 点中吸附球 → miaohuaSend()（先改写、再点发送），成功率 100%。
     */
    private fun updateSendBall() {
        val cfg = config()
        val hideReason = when {
            isNodeProbeActive() -> "正在采集 QQ 页面"
            isReplyPending() -> "正在自动回复"
            momentDraftRunner.blocksAutomation() || forwardRunner.busy || favoriteRunner.busy -> "正在执行 QQ 动作"
    // COMMON-BEGIN: service.send-mode-guard
            !com.miaomiao.assistant.core.ReplyModePolicy.allowsSendRewrite(cfg.replyMode) -> "当前回复模式已停用喵化发送（配置保留）"
    // COMMON-END: service.send-mode-guard
            cfg.processingMode != AppConfig.MODE_SEND -> "非发送时改写模式"
            !cfg.masterEnabled -> "消息改写已关闭"
            cfg.silentMode -> "演示模式"
            cfg.emergencyStop -> "紧急停止"
            cfg.nightMode && SafetyGuard.isNightTime(cfg) -> "夜间时段"
            !isQQActiveWindow() -> "QQ 不在前台"
            else -> null
        }
        if (hideReason != null) {
            // 非发送时改写模式 / 紧急停止：隐藏吸附球（人设快捷球由 MainActivity 控制），避免盖住发送按钮
            if (hideReason != lastSendBallHideReason) {
                lastSendBallHideReason = hideReason
                HistoryLog.add("发送时改写：按钮未显示（$hideReason）")
            }
            if (FloatingWindow.isAttachShowing()) FloatingWindow.hideAttach(this, hideReason)
            return
        }
        lastSendBallHideReason = ""
        val now = System.currentTimeMillis()
        if (now - lastBallUpdate < 300) return
        lastBallUpdate = now

        val root = rootInActiveWindow
        if (root == null) {
            FloatingWindow.hideAttach(this, "没有 QQ 界面节点")
            return
        }
        if (announcementEvidence(root) != null) {
            root.recycle()
            FloatingWindow.hideAttach(this, "群公告遮挡聊天页")
            return
        }
        val input = findInputNode(root)
        val inputText = input?.text?.toString().orEmpty()
        val inputIsHint = input != null && Build.VERSION.SDK_INT >= 26 && input.isShowingHintText
        input?.recycle()
        // 输入框为空：隐藏吸附球（没打字时右下角是"+"，别挡住它）
        if (!com.miaomiao.assistant.core.QqInputPolicy.hasText(inputText, inputIsHint)) {
            root.recycle()
            FloatingWindow.hideAttach(this, "输入框为空")
            return
        }
        val send = findSendNode(root)
        val sendRect = Rect()
        if (send != null) send.getBoundsInScreen(sendRect)
        val rootRect = Rect()
        root.getBoundsInScreen(rootRect)
        send?.recycle()
        root.recycle()
        // 退化成过渡态防护：发送节点极小(如 2x1)或窗口极小(如 11x19)时不吸附，避免球糊在错误位置
        if (sendRect.width() < 20 || sendRect.height() < 20 ||
            rootRect.width() < 50 || rootRect.height() < 50) {
            FloatingWindow.hideAttach(this, "没有 QQ 发送按钮或窗口尺寸无效")
            return
        }
        // 窗口级坐标校正：小窗/分屏下，节点级 getBoundsInScreen 与窗口级(WindowManager)差一个固定偏移。
        // 用「窗口级矩形 − 节点级根矩形」算出该偏移再平移发送坐标；全屏时两套坐标基本一致、偏移≈0 自动失效。
        // 不写死任何机型参数，任何设备/自由窗口都能自适应。
        val winRect = activeQQWindowRect()
        var dx = 0
        var dy = 0
        if (winRect != null && winRect.width() > 0 && winRect.height() > 0) {
            val wRatio = rootRect.width() / winRect.width().toFloat()
            val hRatio = rootRect.height() / winRect.height().toFloat()
            // 过渡态判定：节点根与窗口级宽高相差大 = 窗口在缩放/进出场动画中，本次不刷新（保持球在稳定位置），
            // 也顺带缩短“球先出现再动两次才吸附”的抖动过程。
            if (wRatio < 0.92f || wRatio > 1.08f || hRatio < 0.92f || hRatio > 1.08f) {
                return
            }
            dx = winRect.left - rootRect.left
            dy = winRect.top - rootRect.top
            if (dx != 0 || dy != 0) sendRect.offset(dx, dy)
        }

        // FLAG_LAYOUT_IN_SCREEN 已让 overlay 坐标与窗口级(全屏)同坐标系
        FloatingWindow.attachSend(this, sendRect)
        // 周期自检：即使 Home 键等不触发无障碍事件，也能在 800ms 内发现 QQ 已退到后台而收起球
        startBallSanity()
        // 调试（去重）：节点根 vs 窗口级，以及本次应用的平移量
        val winStr = runCatching {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .joinToString("; ") { w ->
                    val r = Rect()
                    w.getBoundsInScreen(r)
                    "${w.root?.packageName?.toString()?.substringAfterLast('.') ?: "?"}(${r.left},${r.top},${r.width()}x${r.height()})"
                }
        }.getOrDefault("无")
        val debugKey = "${rootRect.left},${rootRect.top},${rootRect.width()}x${rootRect.height()}|${winStr}|dx=$dx,dy=$dy|${sendRect.left},${sendRect.top},${sendRect.width()}x${sendRect.height()}"
        if (debugKey != lastSendDebugKey) {
            lastSendDebugKey = debugKey
            HistoryLog.debug("发送按钮定位调试：节点根=(${rootRect.left},${rootRect.top},${rootRect.width()}x${rootRect.height()}) 窗口级=[$winStr] 平移=($dx,$dy) 校正后发送=(${sendRect.left},${sendRect.top},${sendRect.width()}x${sendRect.height()})")
        }
    }

    /** 主处理流程：读取输入框 → 改写 → 写回 */
    private fun doProcess() {
        if (isNodeProbeActive() || processing || replyPending || momentDraftRunner.blocksAutomation() || forwardRunner.busy || favoriteRunner.busy) return
        val cfg = config()
        if (!com.miaomiao.assistant.core.ReplyModePolicy.allowsRewrite(cfg.replyMode) || !cfg.masterEnabled || cfg.silentMode || cfg.emergencyStop) return
        if (cfg.nightMode && SafetyGuard.isNightTime(cfg)) return
        if (!SafetyGuard.canRewrite(cfg)) return

        processing = true
        var node: AccessibilityNodeInfo? = null
        try {
            val root = rootInActiveWindow ?: return
            if (!isQQPackage(root.packageName?.toString()) || classifyPage(root) != Page.CHAT) {
                root.recycle()
                return
            }
            node = findInputNode(root)
            if (node == null) {
                root.recycle()
                return
            }
            val original = node.text?.toString().orEmpty()
            val hint = Build.VERSION.SDK_INT >= 26 && node.isShowingHintText
            root.recycle()

            if (!com.miaomiao.assistant.core.QqInputPolicy.hasText(original, hint)) return

            // 黑名单命中且勾选「连改写一起静默」时，直接跳过
            if (cfg.blacklistAlsoRewrite && SafetyGuard.isBlacklisted(cfg, original, "")) {
                Log.d(TAG, "改写跳过：黑名单命中")
                return
            }

            // 防回显：当前文本 == 我们上次写入的 → 跳过（避免无限循环）
            if (original == lastSet && System.currentTimeMillis() - lastWriteTime < 1500) {
                Log.d(TAG, "写入回显跳过")
                return
            }

            // 先剥掉上次加的，再重新处理，避免越叠越长
            val stripped = TextProcessor.stripAdditions(original, cfg)
            val processed = TextProcessor.process(stripped, cfg)

            if (processed == original) return // 没有变化，不写回

            HistoryLog.add("改写：$original → $processed")
            // ACTION_SET_TEXT 会产生 QQ 的文本事件；这是助手自己的改写，不能触发用户接管。
            markSelfAction()
            if (setText(node, processed)) {
                lastSet = processed
                lastWriteTime = System.currentTimeMillis()
            }
        } finally {
            // 输入框节点必须在所有 return 路径上回收：这是「自动改写」的输入停顿路径，
            // 原来只回收了 root、漏了 node（三条提前 return 也都漏），属于长期节点泄漏。
            node?.recycle()
            processing = false
        }
    }

    /**
     * 自动回复专用：写入文本并模拟点击发送按钮。
     * 切到主线程执行（无障碍节点操作应在主线程），写完等一小会再点发送。
     */
    fun writeAndSend(text: String, expectedChat: String, continuation: com.miaomiao.assistant.core.AiBubblePolicy.Continuation? = null,
                     runId: Long = AssistantRuntime.generation,
                     expectedPersona: PersonaProvider.AiPersona? = null, actionIdentity: String = "", onResult: ((Boolean) -> Unit)? = null) {
        // 以前这两处是静默 return：回复被丢掉时日志里什么都不留，排查时只能看到"消息检测到了但没回"，
        // 完全不知道是「正忙」还是「被限频/夜间/急停挡住」。现在都留痕。
        if (!AssistantRuntime.running || isNodeProbeActive()) {
            HistoryLog.add("自动回复取消[$expectedChat]：${if (isNodeProbeActive()) "正在采集 QQ 页面" else "助手已停止"}")
            markReplyEnd()
            onResult?.invoke(false)
            FloatingWindow.showReplyResult(this, false)
            return
        }
        if (isUserTakeoverActive()) {
            HistoryLog.add("自动回复取消[$expectedChat]：你正在操作手机")
            markReplyEnd()
            onResult?.invoke(false)
            FloatingWindow.showReplyResult(this, false)
            return
        }
        if (processing) {
            HistoryLog.add("自动回复跳过：无障碍服务正忙（上一次改写/发送还没结束），本条未发送")
            markReplyEnd()
            onResult?.invoke(false)
            FloatingWindow.showReplyResult(this, false)
            return
        }
        val cfg = config()
        if (!cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop) {
            HistoryLog.add("自动回复取消：总开关关了、演示模式或已紧急停止")
            markReplyEnd()
            onResult?.invoke(false)
            FloatingWindow.showReplyResult(this, false)
            return
        }
        if (!SafetyGuard.canSend(cfg)) {
            HistoryLog.add(
                "自动回复跳过：发太快或到了夜间时段（每分钟最多 ${cfg.rateLimitPerMinute} 条" +
                    (if (cfg.nightMode) "，夜间模式 ${cfg.nightStart}-${cfg.nightEnd}" else "") + "）"
            )
            markReplyEnd()
            onResult?.invoke(false)
            FloatingWindow.showReplyResult(this, false)
            return
        }

        processing = true
        fillAndSend(text, expectedChat, onResult, 0, continuation, runId, expectedPersona, actionIdentity)
    }

    private fun sendBlockReason(root: AccessibilityNodeInfo, expectedChat: String, text: String,
                                continuation: com.miaomiao.assistant.core.AiBubblePolicy.Continuation? = null,
                                expectedPersona: PersonaProvider.AiPersona? = null): String? {
        continuation?.blockReason = null
        val cfg = config()
        if (isNodeProbeActive()) return "正在采集 QQ 页面，暂缓自动发送"
        if (!AssistantRuntime.running) return "助手已停止"
        if (isUserTakeoverActive()) return "你正在操作手机"
        if (!isQQForeground()) return "QQ 不在前台，点不了"
        if (!cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop) return "总开关关了、演示模式或已紧急停止"
        if (expectedPersona != null) com.miaomiao.assistant.core.AiBubblePolicy.settingsBlockReason(
            PersonaProvider.reply(cfg) != expectedPersona, cfg.aiEnabled, cfg.replyMode, cfg.aiMultiBubble, continuation
        )?.let { return it }
        if (!SafetyGuard.canSend(cfg)) return "现在发太快或到了夜间时段，不能发"
        if (SafetyGuard.replyBlocked(cfg, text, expectedChat) || !SafetyGuard.replyAllowed(cfg, expectedChat)) {
            return "这个会话在黑名单里，或不在你的名单里"
        }
        if (SafetyGuard.isSensitive(text)) return "回复里有敏感词（钱、紧急之类），已拦下"
        chatMonitor.replyTargetVerdict(this, cfg, root, expectedChat)?.let { return it.reason }
        if (continuation != null) {
            val width = windowWidth(root)
            val height = windowHeight(root)
            val page = com.miaomiao.assistant.core.ChatPageReader.read(
                com.miaomiao.assistant.core.ChatPageReader.normalizeForWindow(chatMonitor.captureChatNodes(root), width), width, height,
                com.miaomiao.assistant.core.ChatPageReader.Environment(
                    FakeScreenOffService.isAlive(), isQQForeground(), isQQPackage(root.packageName?.toString())))
    // COMMON-BEGIN: service.mention-send-evidence
            val identity = com.miaomiao.assistant.core.GroupReplyRuntime.turnIdentity(cfg, expectedChat,
                page?.bubbles.orEmpty().mapNotNull { it.sender })
            val isDirected: (String) -> Boolean = {
                com.miaomiao.assistant.core.SelfIdentity.isMe(it, identity.self.allNames) || identity.address(it) != null
            }
            val evidence = if (continuation.group) com.miaomiao.assistant.core.GroupIncomingScorer.replyEvidence(
                page?.bubbles.orEmpty(), width, height, continuation,
                identity.self.allNames, isDirected
            ) { isRecentAssistantMessage(it, expectedChat) } else
                com.miaomiao.assistant.core.UnreadMessageSelector.replyEvidence(
                    page?.bubbles.orEmpty(), width, height, continuation.incoming, continuation.previousReply
                ) { isRecentAssistantMessage(it, expectedChat) }
            val reason = evidence.blockReason ?: com.miaomiao.assistant.core.AiBubblePolicy.continuationBlockReason(
                continuation, evidence.latestIncoming, evidence.visibleOutgoing)
            if (reason != null) {
                if (reason.startsWith("INCOMING_UNREADABLE") && continuation.pinnedUnreadableRetryCount() >= 3 &&
                    com.miaomiao.assistant.core.GroupIncomingScorer.maySendPinnedSnapshot(
                        page?.bubbles.orEmpty(), width, height, continuation,
                        System.currentTimeMillis())) {
                    HistoryLog.add("自动回复[$expectedChat]：@ 租约仍有效、页面没有更新 @ 或撤回证据，重读三次后沿用已核验正文")
                    return null
                }
                continuation.blockReason = reason
                return reason
            }
            continuation.clearPinnedUnreadableRetries()
    // COMMON-END: service.mention-send-evidence
        }
        return null
    }

    /**
     * 写入并发送的实际执行体；[attempt] = 0 直接找输入框，1 = 已经点过一次底部输入条，再找一遍。
     *
     * 为什么要"点一下再找"：QQ 各版本的输入框在无障碍树里表现差别很大，有的版本**输入框没拿到焦点时
     * 根本不出现在树里**（isEditable 节点不存在），于是日志里只有一句 `找不到输入框`、回复永远发不出去。
     * 实测用户的日志从头到尾全是这一句 —— 这是"自动回复从来没成功过"的真正卡点。
     * 所以：第一遍找不到 → 点一次底部输入条（让它获得焦点）→ 600 毫秒后再找一遍。
     * 第二遍还是找不到就导出底部区域节点结构（发给作者可精确定位）。
     */
    private fun fillAndSend(text: String, expectedChat: String, onResult: ((Boolean) -> Unit)?, attempt: Int,
                            continuation: com.miaomiao.assistant.core.AiBubblePolicy.Continuation?, runId: Long,
                            expectedPersona: PersonaProvider.AiPersona?, actionIdentity: String,
                            unreadableRetries: Int = 0, clickRetries: Int = 0) {
        mainHandler.postDelayed(fill@{
            // 只有"真的把点击发送延后执行"了，才由那个延迟任务负责解除"回复中"；
            // 其余所有失败路径都在下面的 finally 里解除。handedOff = 已交给下一轮重试，也不解除。
            var sendClickScheduled = false
            var handedOff = false
            var root: AccessibilityNodeInfo? = null
            try {
                if (!AssistantRuntime.running || AssistantRuntime.generation != runId) {
                    HistoryLog.add("自动回复取消[$expectedChat]：助手已停止")
                    return@fill
                }
                if (isUserTakeoverActive()) {
                    HistoryLog.add("自动回复取消[$expectedChat]：你正在操作手机")
                    return@fill
                }
                root = qqRoot()
                if (root == null) {
                    HistoryLog.add("自动回复失败：拿不到 QQ 的画面（是不是离开会话页了）")
                    return@fill
                }
                sendBlockReason(root, expectedChat, text, continuation, expectedPersona)?.let { reason ->
                    continuation?.blockReason = reason
                    val retryDelay = continuation?.retryDelay(reason, unreadableRetries, beforeFill = true)
                        ?: if (continuation == null) com.miaomiao.assistant.core.AiBubblePolicy.beforeFillRetry(reason, unreadableRetries) else null
                    if (continuation != null && retryDelay != null) {
                        handedOff = true
                        HistoryLog.add("自动回复[$expectedChat]：$reason，${retryDelay} 毫秒后重新核对会话和来信（第 ${unreadableRetries + 1} 次）")
                        mainHandler.postDelayed({
                            fillAndSend(text, expectedChat, onResult, attempt, continuation, runId,
                                expectedPersona, actionIdentity, unreadableRetries + 1, clickRetries)
                        }, retryDelay)
                        return@fill
                    }
                    if (reason.startsWith("INCOMING_UNREADABLE"))
                        HistoryLog.add("自动回复[$expectedChat]：多次重读后仍无法确认来信，停止旧发送，不绕过会话与来信核验")
                    HistoryLog.add("自动回复取消[$expectedChat]：$reason")
                    return@fill
                }
                val node = findInputNode(root)
                if (clickRetries > 0 && node?.text?.toString() != text) {
                    node?.recycle()
                    HistoryLog.add("自动回复取消[$expectedChat]：重试前草稿已变化，停止重复发送")
                    return@fill
                }
                if (node == null && attempt == 0) {
                    val bar = findInputBarCandidate(root)
                    if (bar != null) {
                        if (isUserTakeoverActive()) {
                            bar.recycle()
                            HistoryLog.add("自动回复取消[$expectedChat]：你正在操作手机")
                            return@fill
                        }
                        markSelfAction()
                        bar.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        bar.recycle()
                        HistoryLog.add("自动回复：没找到输入框，已点一次底部输入条，0.6 秒后重试")
                        // 注意：**不解除"回复中"标记**，否则挂机以为发送结束了，会立刻离开会话页
                        handedOff = true
                        fillAndSend(text, expectedChat, onResult, 1, continuation, runId,
                            expectedPersona, actionIdentity, unreadableRetries, clickRetries)
                        return@fill
                    }
                }
                if (node == null) {
                    HistoryLog.add("自动回复失败：找不到输入框（已试过点输入条重试）\n" + inputAreaSummary(root))
                    FloatingWindow.showReplyResult(this, false)
                    return@fill
                }
                if (isUserTakeoverActive()) {
                    node.recycle()
                    HistoryLog.add("自动回复取消[$expectedChat]：你正在操作手机")
                    return@fill
                }
                if (!node.text.isNullOrBlank() && node.text.toString() != text) {
                    node.recycle()
                    HistoryLog.add("自动回复取消[$expectedChat]：输入框已有草稿，保留你的文字")
                    return@fill
                }
                // ACTION_SET_TEXT 会产生 QQ 的文本事件；先登记自操作，避免这次自动回复被判成用户输入。
                markSelfAction()
                val ok = setText(node, text)
                node.recycle()
                if (!ok) {
                    HistoryLog.add("自动回复失败：写不进输入框")
                    FloatingWindow.showReplyResult(this, false)
                    return@fill
                }
                lastSet = text
                lastWriteTime = System.currentTimeMillis()
                // 等文字同步后重新取节点，并再次确认当前会话和范围。
                sendClickScheduled = true
                mainHandler.postDelayed(click@{
                    var sent = false
                    var retryHandoff = false
                    var actionTicket: com.miaomiao.assistant.core.agent.ActionLedger.Entry? = null
                    var clickReturned = false
                    var currentRoot: AccessibilityNodeInfo? = null
                    var send: AccessibilityNodeInfo? = null
                    try {
                        currentRoot = qqRoot()
                        if (currentRoot == null) {
                            HistoryLog.add("自动回复取消[$expectedChat]：发送前已离开 QQ")
                            return@click
                        }
                        if (!AssistantRuntime.running || AssistantRuntime.generation != runId) {
                            clearPendingReplyDraft(currentRoot, text)
                            HistoryLog.add("自动回复取消[$expectedChat]：助手已停止（已清理未发送草稿）")
                            return@click
                        }
                        if (isUserTakeoverActive()) {
                            clearPendingReplyDraft(currentRoot, text)
                            HistoryLog.add("自动回复取消[$expectedChat]：你正在操作手机")
                            return@click
                        }
                        sendBlockReason(currentRoot, expectedChat, text, continuation, expectedPersona)?.let { reason ->
                            continuation?.blockReason = reason
                            val retryDelay = continuation?.retryDelay(reason, unreadableRetries, beforeFill = false)
                                ?: if (continuation == null) com.miaomiao.assistant.core.AiBubblePolicy.evidenceRetryDelay(reason, unreadableRetries) else null
                            if (continuation != null && retryDelay != null) {
                                clearPendingReplyDraft(currentRoot, text)
                                retryHandoff = true
                                HistoryLog.add("自动回复[$expectedChat]：点击前无法确认最新来信，${retryDelay} 毫秒后重读（第 ${unreadableRetries + 1} 次）")
                                mainHandler.postDelayed({
                                    fillAndSend(text, expectedChat, onResult, 0, continuation, runId,
                                        expectedPersona, actionIdentity, unreadableRetries + 1, clickRetries)
                                }, retryDelay)
                                return@click
                            }
                            if (reason.startsWith("INCOMING_UNREADABLE"))
                                HistoryLog.add("自动回复[$expectedChat]：多次重读后仍无法确认来信，停止旧发送，不绕过会话与来信核验")
                            if (continuation != null || reason == "助手已停止" || reason == "你正在操作手机" ||
                                reason == "总开关关了、演示模式或已紧急停止" || reason == "人格或 AI 回复设置已改变"
                            ) {
                                clearPendingReplyDraft(currentRoot, text)
                                HistoryLog.add("自动回复取消[$expectedChat]：$reason（已清理未发送草稿）")
                            } else {
                                HistoryLog.add("自动回复取消[$expectedChat]：$reason")
                            }
                            return@click
                        }
                        val draft = findInputNode(currentRoot)
                        val unchanged = draft?.text?.toString() == text
                        draft?.recycle()
                        if (!unchanged) {
                            HistoryLog.add("自动回复取消[$expectedChat]：发送前输入框已变化，保留当前草稿")
                            return@click
                        }
                        send = findSendNode(currentRoot)
                        if (send == null) {
                            HistoryLog.add("自动回复失败：没找到发送按钮，字已填入输入框")
                        } else {
                            if (isUserTakeoverActive()) {
                                clearPendingReplyDraft(currentRoot, text)
                                HistoryLog.add("自动回复取消[$expectedChat]：你正在操作手机")
                                return@click
                            }
                            markSelfAction()
                            if (!EditionAgent.reserveAction(this, expectedChat)) {
                                HistoryLog.add("自动回复取消[$expectedChat]：发送失败退避生效（3 次 / 10 分钟），或本机退避记录不可读")
                                return@click
                            }
                            val journal = com.miaomiao.assistant.util.ActionJournal.get(this)
                            actionTicket = journal.begin("ui_text_reply", expectedChat, text + "|" + actionIdentity, identity = actionIdentity)
                            if (actionTicket == null) {
                                HistoryLog.add("自动回复取消：相同回复已有派发记录或结果未知，请先检查 QQ")
                                return@click
                            }
                            com.miaomiao.assistant.util.DecisionLog.event("accessibility", expectedChat, "text_reply", "DISPATCHING", trace = actionTicket!!.id)
                            sent = send.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            clickReturned = true
                            journal.finish(actionTicket!!.id, if (sent) com.miaomiao.assistant.core.agent.ActionLedger.State.UNKNOWN
                                else com.miaomiao.assistant.core.agent.ActionLedger.State.FAILED)
                            com.miaomiao.assistant.util.DecisionLog.event("accessibility", expectedChat, "text_reply",
                                if (sent) "UNKNOWN_CLICKED" else "FAILED", trace = actionTicket!!.id)
                            if (sent) {
                                BasicDispatchGuard.succeeded(this, expectedChat)
                                HistoryLog.sent(expectedChat, text)
                                HistoryLog.add("自动回复已点击发送[$expectedChat]（无服务器回执，请核对 QQ）: $text")
                                // 只有点击发送成功后才进入自消息缓存；写入输入框但未发出的草稿不能挡住来信。
                                AssistantSentMessageCache.record(expectedChat, text)
    // COMMON-BEGIN: service.sent-click
                                chatMonitor.onReplyClicked(expectedChat, System.currentTimeMillis())
    // COMMON-END: service.sent-click
                                // 只有真发出去了才计入限频额度，否则失败的那次也占额度
                                SafetyGuard.recordSent()
                            } else {
                                val failureRecorded = BasicDispatchGuard.failed(this, expectedChat)
                                if (!failureRecorded) HistoryLog.add("自动回复：失败退避记录未能保存")
                                if (failureRecorded && clickRetries == 0) {
                                    retryHandoff = true
                                    HistoryLog.add("自动回复[$expectedChat]：点击返回失败，重新核对原草稿和新发送节点后再尝试一次")
                                    mainHandler.postDelayed({
                                        fillAndSend(text, expectedChat, onResult, 0, continuation, runId,
                                            expectedPersona, actionIdentity, unreadableRetries, clickRetries + 1)
                                    }, 400L)
                                } else {
                                    clearPendingReplyDraft(currentRoot, text)
                                    HistoryLog.add("自动回复失败[$expectedChat]：点发送按钮没生效，停止重试")
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        if (actionTicket != null && !clickReturned && !BasicDispatchGuard.failed(this, expectedChat))
                            HistoryLog.add("自动回复：失败退避记录未能保存")
                        actionTicket?.let { ticket ->
                            runCatching { com.miaomiao.assistant.util.ActionJournal.get(this).finish(ticket.id,
                                com.miaomiao.assistant.core.agent.ActionLedger.State.UNKNOWN) }
                            com.miaomiao.assistant.util.DecisionLog.event("accessibility", expectedChat, "text_reply", "UNKNOWN", trace = ticket.id)
                            // A returned successful click still consumes the normal in-process reply watermark.
                            if (!clickReturned) sent = false
                        }
                        HistoryLog.add("自动回复失败：发送时出错（${t.javaClass.simpleName}）")
                    } finally {
                        send?.recycle()
                        currentRoot?.recycle()
                        if (!retryHandoff) {
                            processing = false
                            markReplyEnd()
                            FloatingWindow.showReplyResult(this, sent)
                            onResult?.invoke(sent)
                        }
                    }
                }, 150)
            } catch (t: Throwable) {
                HistoryLog.add("自动回复失败：填写时出错（${t.javaClass.simpleName}）")
            } finally {
                root?.recycle()
                if (!sendClickScheduled && !handedOff) {
                    processing = false
                    markReplyEnd()
                    FloatingWindow.showReplyResult(this, false)
                    onResult?.invoke(false)
                }
            }
        }, if (attempt == 0) 0L else 600L)
    }

    /**
     * 拿到 **QQ 自己的**窗口根节点。
     *
     * 为什么要专门做这件事：假息屏遮罩、悬浮球都是**我们自己 App 的窗口**。
     * `rootInActiveWindow` 返回的是"有输入焦点的那个窗口"，在某些时刻（遮罩刚起来/刚退出、
     * 悬浮球被点到）它会返回我们自己的窗口 —— 于是：
     *   · 扫描还能检测到新消息（扫描用的是无障碍事件给的那个根，是 QQ 的）；
     *   · 但写输入框时在**我们自己的窗口**里找 EditText → 永远 `找不到输入框`。
     * 所以写输入框一律走这里，直取 QQ 窗口。
     */
    private fun qqRoot(logFallback: Boolean = true): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null) {
            if (isQQPackage(active.packageName?.toString().orEmpty())) return active
            // 活动窗口不是 QQ：记一次，然后从可见窗口里找 QQ 的那个
            val pkg = active.packageName?.toString().orEmpty()
            active.recycle()
            if (logFallback) HistoryLog.add("自动回复：当前窗口不是 QQ，改用 QQ 窗口的画面")
        }
        return runCatching {
            windows.firstOrNull { w -> isQQPackage(w.root?.packageName?.toString().orEmpty()) }?.root
        }.getOrNull()
    }

    /**
     * 诊断"QQ 为什么不在前台"：把当前真正在最前面的窗口、可见窗口列表、有没有锁屏写进日志。
     *
     * 三种情况的处理方式完全不同，光看"QQ 不在前台"这句话分不出来：
     *   · **锁屏了** → 怎么拉都拉不起来，应该等解锁（假息屏理论上保持常亮，但系统仍可能锁屏）；
     *   · **被系统弹窗盖住**（实测见过 `com.oplus.safecenter` 这类安全中心弹窗）→ 弹窗关了就好；
     *   · **QQ 被系统杀了、正在冷启动** → 需要给它时间，**重复拉起反而会打断它的启动**。
     */
    private fun topWindowDesc(): String {
        val active = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        val visible = runCatching {
            windows.mapNotNull { it.root?.packageName?.toString() }.distinct().take(5)
        }.getOrDefault(emptyList())
        val locked = runCatching {
            (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        }.getOrDefault(false)
        return "活动窗口=${active.ifEmpty { "未知" }}" +
            " / 锁屏=${if (locked) "是（拉不起来，等解锁）" else "否"}" +
            " / 可见窗口=${if (visible.isEmpty()) "无" else visible.joinToString(",")}"
    }

    /** 窗口宽度：root 边界不可信时退回屏幕宽度 */
    fun windowWidth(root: AccessibilityNodeInfo): Int {
        val r = Rect()
        root.getBoundsInScreen(r)
        return if (r.width() > 0) r.width() else resources.displayMetrics.widthPixels
    }

    /**
     * 底部输入条候选：底部 38% 内、够宽、可点击的最大节点。
     *
     * 用途只有一个：**先点它一下，让 QQ 的输入框获得焦点再重新找一遍** ——
     * 有的 QQ 版本输入框拿不到焦点时不出现在无障碍树里，于是永远 `找不到输入框`。
     * 宽度要求（≥ 屏幕 35%）是为了排除发送按钮之类的小按钮。
     */
    private fun findInputBarCandidate(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val h = windowHeight(root)
        val w = windowWidth(root)
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 400) {
            val n = q.removeFirst()
            visited++
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.width() >= w * 0.35f && r.height() in 40..(h / 4) &&
                r.top >= h * 0.62f && !isSearchBoxNode(n) && n.isClickable
            ) {
                val area = r.width() * r.height()
                if (area > bestArea) {
                    best?.recycle()
                    best = n
                    bestArea = area
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { q.addLast(it) }
            }
        }
        return best
    }

    /**
     * 导出**底部区域**的节点结构（输入框所在的区域）。
     *
     * 只在 `找不到输入框` 时打印。这是"自包含排查"：有了它就能精确定位这台设备上输入框到底是什么
     * 类名/资源 ID/可编辑状态，不必再靠猜版本差异。
     */
    private fun inputAreaSummary(root: AccessibilityNodeInfo): String {
        val h = windowHeight(root)
        val limit = (h * 0.65f).toInt()
        val sb = StringBuilder("  底部区域（y≥${limit}px）节点：\n")
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(root)
        var count = 0
        while (q.isNotEmpty() && count < 30) {
            val n = q.removeFirst()
            val r = Rect()
            n.getBoundsInScreen(r)
            if (r.top >= limit && r.height() > 0) {
                count++
                val cls = n.className?.toString()?.substringAfterLast('.') ?: ""
                val id = n.viewIdResourceName?.substringAfterLast('/') ?: ""
                val txt = (n.text?.toString() ?: "").take(16)
                val hint = if (Build.VERSION.SDK_INT >= 26) (n.hintText?.toString() ?: "").take(12) else ""
                val desc = (n.contentDescription?.toString() ?: "").take(12)
                sb.append(
                    "  [$cls${if (id.isEmpty()) "" else "#$id"}] ${r.toShortString()} " +
                        "editable=${n.isEditable} clickable=${n.isClickable} focusable=${n.isFocusable} " +
                        "text=\"$txt\" hint=\"$hint\" desc=\"$desc\"\n"
                )
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { q.addLast(it) }
            }
        }
        if (count == 0) sb.append("  （底部区域没有任何节点）\n")
        return sb.toString()
    }

    fun dumpQqNodeTree(): String? {
        val root = rootInActiveWindow ?: return null
        return try {
            // Capture the same root that passed the package check. Do not fetch
            // another active window after QQ may have lost the foreground.
            if (isQQPackage(root.packageName?.toString())) nodeTreeReport(root) else null
        } finally { root.recycle() }
    }

    /** Diagnostics only: capture QQ popup and background roots separately, never blend their node IDs. */
    fun captureQqWindows(): String? {
        val active = rootInActiveWindow ?: return null
        try {
            if (!isQQPackage(active.packageName?.toString())) return null
            val primary = nodeTreeReport(active)
            val extra = StringBuilder(NodeProbePolicy.PRIMARY_END)
            extra.append("采集说明：当前窗口与补充窗口分别编号；仅当前窗口参与页面识别。\n")
            val all = runCatching { windows.sortedByDescending { it.layer } }.getOrElse {
                extra.append("窗口枚举异常=${it.javaClass.simpleName}\n"); emptyList()
            }
            var captured = 0
            all.forEach { window ->
                try {
                    val bounds = Rect().also { window.getBoundsInScreen(it) }
                    extra.append("窗口 id=${window.id} layer=${window.layer} type=${window.type} active=${window.isActive} focused=${window.isFocused} b=${bounds.toShortString()}\n")
                    val root = window.root
                    if (root == null) { extra.append("根节点不可用\n"); return@forEach }
                    try {
                        val pkg = root.packageName?.toString().orEmpty()
                        extra.append("包名=${NodeProbePolicy.field(pkg)}\n")
                        if (window.id == active.windowId) extra.append("当前窗口已在文件开头采集\n")
                        else if (isQQPackage(pkg) && captured < 6) {
                            captured++
                            extra.append("--- 补充 QQ 窗口 $captured ---\n").append(nodeTreeReport(root)).append('\n')
                        } else extra.append(if (isQQPackage(pkg)) "达到补充窗口上限\n" else "非 QQ 窗口不采集正文\n")
                    } finally { root.recycle() }
                } catch (e: Exception) {
                    // A disappearing popup must not discard the successfully captured active root.
                    extra.append("窗口采集异常=${e.javaClass.simpleName}；保留其他窗口\n")
                }
            }
            extra.append("补充 QQ 窗口数=$captured；${NodeProbePolicy.captureAdvice(primary)}\n")
            return primary + extra
        } finally { active.recycle() }
    }

    fun requestMomentDraft(id: String): com.miaomiao.assistant.core.QqActionStartResult = com.miaomiao.assistant.core.QqActionStartResult.DISABLED_IN_EDITION

    /** Starts the explicit user-confirmed publish step for a prepared Space draft. */
    fun requestMomentPublish(id: String): com.miaomiao.assistant.core.QqActionStartResult = com.miaomiao.assistant.core.QqActionStartResult.DISABLED_IN_EDITION

    fun requestNativeForward(id: String): com.miaomiao.assistant.core.QqActionStartResult = com.miaomiao.assistant.core.QqActionStartResult.DISABLED_IN_EDITION

    fun isNativeForwardBusy(): Boolean = forwardRunner.busy || favoriteRunner.busy

    fun isMomentAutomationBusy(): Boolean = momentDraftRunner.blocksAutomation() || favoriteRunner.busy

    /** Lightweight draft hold invalidation: query known controls instead of serializing the whole QQ tree. */
    fun hasLeftMomentEditor(): Boolean {
        if (!isQQForeground()) return false
        val root = rootInActiveWindow ?: return false
        try {
            if (root.packageName?.toString() != PKG_QQ) return false
            fun has(suffix: String, match: (AccessibilityNodeInfo) -> Boolean): Boolean {
                val nodes = root.findAccessibilityNodeInfosByViewId("$PKG_QQ:id/$suffix")
                return try { nodes.any { it.isVisibleToUser && match(it) } } finally { nodes.forEach { it.recycle() } }
            }
            if (has("itv") { it.isEditable }) return false
            return has("zng") { true } || has("aua") { true } || has("input") { it.isEditable } ||
                has("ivTitleName") { it.text?.toString() == "动态" }
        } finally { root.recycle() }
    }

    /** Steps returned by the guarded native-forward runner. */
    data class ForwardStep(val kind: Kind, val reason: String = "") {
        enum class Kind { WAIT, ADVANCE, FAIL }
        companion object {
            val WAIT = ForwardStep(Kind.WAIT)
            val ADVANCE = ForwardStep(Kind.ADVANCE)
            val FAIL = ForwardStep(Kind.FAIL, "运行条件已改变或节点证据不足")
            fun fail(reason: String) = ForwardStep(Kind.FAIL, reason)
        }
    }

    private fun currentQqSnapshot(): Pair<AccessibilityNodeInfo, QqPageEvidence.Snapshot>? {
        if (!isQQForeground()) return null
        val root = rootInActiveWindow ?: return null
        if (!isQQPackage(root.packageName?.toString())) { root.recycle(); return null }
        return root to QqPageEvidence.parse(nodeTreeReport(root))
    }

    private fun nodeCenter(node: AccessibilityNodeInfo): Pair<Int, Int>? {
        val r = Rect().also { node.getBoundsInScreen(it) }
        return if (r.width() > 0 && r.height() > 0 && r.left >= -20 && r.top >= 0) {
            (r.left + r.right) / 2 to (r.top + r.bottom) / 2
        } else null
    }

    fun isVerifiedQqVersion(): Boolean =
        runCatching { packageManager.getPackageInfo("com.tencent.mobileqq", 0).versionName }.getOrNull() in
            setOf("9.3.70", "9.3.70.41925")

    private fun canRunNativeForward(runId: Long): Boolean {
        val cfg = config()
        return AssistantRuntime.running && AssistantRuntime.generation == runId && cfg.proactiveEnabled &&
            cfg.proactiveForwardEnabled && cfg.autoReplyEnabled && !cfg.silentMode && !cfg.emergencyStop &&
            !isNodeProbeActive() && !isUserTakeoverActive() && isQQForeground() && isVerifiedQqVersion()
    }

    /** Navigate only from a recognized, empty page, using an exact full-width conversation row. */
    // Basic boundary: native forwarding and queued dispatch are disabled by EditionAgent and their runners.
    fun navigateToForwardSource(source: String, runId: Long, visited: Set<QqPageEvidence.Page>): ForwardStep {
        if (!canRunNativeForward(runId)) return ForwardStep.FAIL
        val pair = currentQqSnapshot() ?: return ForwardStep.WAIT
        val root = pair.first
        try {
            if (QqPageEvidence.chatTitleMatches(pair.second, source)) return ForwardStep.ADVANCE
            val page = QqPageEvidence.page(pair.second)
            if (page in visited) return ForwardStep.fail("导航请求后页面没有改变，不重复点击")
            if (QqPageEvidence.page(pair.second) == QqPageEvidence.Page.CHAT) {
                val input = findInputNode(root) ?: return ForwardStep.FAIL
                val empty = try { input.text.isNullOrBlank() || (Build.VERSION.SDK_INT >= 26 && input.isShowingHintText) } finally { input.recycle() }
                if (!empty) return ForwardStep.FAIL
                return if (performAutomationBack()) ForwardStep(ForwardStep.Kind.WAIT, page.name) else ForwardStep.FAIL
            }
            if (QqPageEvidence.page(pair.second) != QqPageEvidence.Page.MESSAGE_LIST) return ForwardStep.FAIL
            val rows = root.findAccessibilityNodeInfosByViewId("$PKG_QQ:id/aua")
            try {
                val matching = rows.filter { it.isVisibleToUser && it.contentDescription?.toString()?.substringBefore(",")?.trim() == source }
                val row = matching.singleOrNull() ?: return ForwardStep.FAIL
                val b = Rect().also { row.getBoundsInScreen(it) }
                if (b.top < windowHeight(root) / 10 || b.bottom > windowHeight(root) * 9 / 10 || b.width() < windowWidth(root) / 2) return ForwardStep.FAIL
                return if (tapPoint(b.centerX(), b.centerY(), "全自动转发：打开精确来源会话")) ForwardStep(ForwardStep.Kind.WAIT, page.name) else ForwardStep.FAIL
            } finally { rows.forEach { it.recycle() } }
        } finally { root.recycle() }
    }

    /** Long-presses the one visible text bubble matching the guarded source. */
    fun longPressForwardSource(sourceChat: String, text: String, runId: Long): ForwardStep {
        if (!canRunNativeForward(runId)) return ForwardStep.FAIL
        val pair = currentQqSnapshot() ?: return ForwardStep.WAIT
        val root = pair.first
        try {
            if (!QqPageEvidence.chatTitleMatches(pair.second, sourceChat)) return ForwardStep.WAIT
            val input = findInputNode(root) ?: return ForwardStep.fail("无法确认聊天输入框，未长按")
            val empty = try { input.text.isNullOrBlank() || (Build.VERSION.SDK_INT >= 26 && input.isShowingHintText) } finally { input.recycle() }
            if (!empty) return ForwardStep.fail("聊天输入框已有草稿，保留现场，未长按")
            val candidates = ArrayDeque<AccessibilityNodeInfo>()
            val matches = mutableListOf<AccessibilityNodeInfo>()
            candidates.addLast(root)
            while (candidates.isNotEmpty()) {
                val n = candidates.removeFirst()
                val r = Rect().also { n.getBoundsInScreen(it) }
                val value = n.text?.toString().orEmpty().trim()
                val cls = n.className?.toString()?.substringAfterLast('.').orEmpty()
                if (n.isVisibleToUser && !n.isEditable && value == text.trim() && cls == "TextView" &&
                    n.viewIdResourceName == "$PKG_QQ:id/mjn" &&
                    r.top > (windowHeight(root) * .12f).toInt()) {
                    matches += AccessibilityNodeInfo.obtain(n)
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { candidates.addLast(it) }
                if (n !== root) n.recycle()
            }
            // QQ has no stable message ID. Same-text duplicates must never be guessed by position.
            val target = matches.singleOrNull()
            matches.filter { it !== target }.forEach { it.recycle() }
            val point = target?.let { nodeCenter(it) }
            target?.recycle()
            if (matches.size > 1) return ForwardStep.fail("来源聊天可见多条相同正文，无法确定具体消息，未长按")
            if (point == null) return ForwardStep.WAIT
            if (!visualForwardMenu.prepare(runId)) return ForwardStep.WAIT
            return if (longPressPoint(point.first, point.second, "原生转发：长按来源消息")) ForwardStep.ADVANCE else ForwardStep.fail("长按手势被系统拒绝")
        } finally { root.recycle() }
    }

    /** Selects the actual popup item labelled 转发. */
    fun chooseForwardFromMenu(runId: Long, sourceChat: String): ForwardStep {
        if (!canRunNativeForward(runId)) return ForwardStep.FAIL
        // QQ can keep the chat as the active root while putting the real menu
        // in another window. Parse each root independently; never merge trees.
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let { roots += it }
            runCatching {
                windows.sortedByDescending { it.layer }.take(8).forEach { window ->
                    window.root?.let { roots += it }
                }
            }
            val candidates = roots.distinctBy { it.windowId }.filter {
                it.packageName?.toString() == PKG_QQ
            }.flatMap { root ->
                QqPageEvidence.targets(QqPageEvidence.parse(nodeTreeReport(root)), QqPageEvidence.Action.FORWARD_FROM_MENU)
            }.distinctBy { it.node.bounds }
            // Some QQ menus are drawn on canvas and have no semantic nodes.
            // Never infer their position from a bubble or tap without seeing 转发.
            // If the user has already opened the picker, continue from that page.
            if (roots.any { QqPageEvidence.page(QqPageEvidence.parse(nodeTreeReport(it))) == QqPageEvidence.Page.FORWARD_TARGETS })
                return ForwardStep.ADVANCE
            if (candidates.size > 1) return ForwardStep.fail("转发菜单节点不唯一，未点击")
            val target = candidates.singleOrNull() ?: run {
                if (roots.none { QqPageEvidence.chatTitleMatches(QqPageEvidence.parse(nodeTreeReport(it)), sourceChat) }) return ForwardStep.FAIL
                return visualForwardMenu.poll(runId)
            }
            val bounds = target.node.bounds ?: return ForwardStep.WAIT
            if (!canRunNativeForward(runId)) return ForwardStep.FAIL
            return if (tapPoint((bounds.left + bounds.right) / 2, (bounds.top + bounds.bottom) / 2,
                    "原生转发：选择转发")) ForwardStep.ADVANCE else ForwardStep.FAIL
        } finally { roots.forEach { it.recycle() } }
    }

    /** Selects one exact target row (the captured button exposes name + member count). */
    fun chooseForwardTarget(targetName: String, runId: Long): ForwardStep {
        if (com.miaomiao.assistant.core.ProactivePolicy.isBlockedForwardTarget(targetName)) return ForwardStep.FAIL
        if (!canRunNativeForward(runId)) return ForwardStep.FAIL
        val pair = currentQqSnapshot() ?: return ForwardStep.WAIT
        val root = pair.first
        try {
            val snap = pair.second
            if (QqPageEvidence.page(snap) != QqPageEvidence.Page.FORWARD_TARGETS) return ForwardStep.WAIT
            val candidates = QqPageEvidence.targets(snap, QqPageEvidence.Action.FORWARD_TARGET, targetName)
            // The same private chat may appear in both the recent-forward icon
            // strip and the full-width recent-chat list. Prefer the latter;
            // refuse ambiguous rows instead of choosing an arbitrary prefix.
            val fullRows = candidates.filter { (it.node.bounds?.right ?: 0) - (it.node.bounds?.left ?: 0) > windowWidth(root) / 2 }
            val choices = if (fullRows.isNotEmpty()) fullRows else candidates
            if (choices.size > 1) return ForwardStep.fail("可见目标有多个同名会话，未选择")
            val target = choices.singleOrNull()?.node
                ?: return ForwardStep.WAIT
            val point = target.bounds?.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 } ?: return ForwardStep.WAIT
            return if (tapPoint(point.first, point.second, "原生转发：选择目标 ${targetName.take(20)}")) ForwardStep.ADVANCE else ForwardStep.FAIL
        } finally { root.recycle() }
    }

    fun confirmForwardTarget(runId: Long): ForwardStep {
        if (!canRunNativeForward(runId)) return ForwardStep.FAIL
        val pair = currentQqSnapshot() ?: return ForwardStep.WAIT
        val root = pair.first
        try {
            // Single selection goes straight to 发送给. There is no 完成 button
            // in this branch; leave the actual send to the next guarded step.
            if (QqPageEvidence.page(pair.second) == QqPageEvidence.Page.FORWARD_CONFIRM) return ForwardStep.ADVANCE
            val target = QqPageEvidence.targets(pair.second, QqPageEvidence.Action.FORWARD_DONE).singleOrNull()
                ?: return ForwardStep.WAIT
            val point = target.node.bounds?.let { (it.left + it.right) / 2 to (it.top + it.bottom) / 2 } ?: return ForwardStep.WAIT
            return if (tapPoint(point.first, point.second, "原生转发：完成目标选择")) ForwardStep.ADVANCE else ForwardStep.FAIL
        } finally { root.recycle() }
    }

    fun sendForwardText(itemId: String, text: String, targetName: String, runId: Long): ForwardStep {
        if (com.miaomiao.assistant.core.ProactivePolicy.isBlockedForwardTarget(targetName)) return ForwardStep.FAIL
        if (!canRunNativeForward(runId)) return ForwardStep.FAIL
        val pair = currentQqSnapshot() ?: return ForwardStep.WAIT
        val root = pair.first
        try {
            if (QqPageEvidence.page(pair.second) != QqPageEvidence.Page.FORWARD_CONFIRM) return ForwardStep.WAIT
            if (!QqPageEvidence.forwardConfirmTargetMatches(pair.second, targetName)) return ForwardStep.fail("确认页收件人不唯一或与目标不一致，未发送")
            if (!QqPageEvidence.forwardConfirmMatchesText(pair.second, text)) return ForwardStep.fail("确认页不是同一条纯文字正文，未发送")
            val comments = root.findAccessibilityNodeInfosByViewId("$PKG_QQ:id/btb")
            try {
                if (comments.any { it.isVisibleToUser && com.miaomiao.assistant.core.QqInputPolicy.hasText(
                        it.text?.toString().orEmpty(), Build.VERSION.SDK_INT >= 26 && it.isShowingHintText) })
                    return ForwardStep.fail("转发确认页已有真实留言（可能由旧版改写提示语产生），未发送且不清空用户内容")
            } finally { comments.forEach { it.recycle() } }
            val target = QqPageEvidence.targets(pair.second, QqPageEvidence.Action.FORWARD_SEND).singleOrNull()
                ?: return ForwardStep.WAIT
            val candidates = root.findAccessibilityNodeInfosByViewId(target.node.id)
            try {
                val node = candidates.filter {
                    val b = Rect().also { bounds -> it.getBoundsInScreen(bounds) }
                    it.isVisibleToUser && it.isClickable && it.isEnabled &&
                        it.text?.toString().orEmpty() == target.node.text &&
                        target.node.bounds == QqPageEvidence.Bounds(b.left, b.top, b.right, b.bottom)
                }.singleOrNull() ?: return ForwardStep.fail("发送按钮在最终点击前改变或不唯一，未发送")
                val ticket = reserveQueuedDispatch(itemId, text, targetName) ?: return ForwardStep.fail("最终派发护栏或持久记录未通过，未发送（详见处理历史）")
                markSelfAction()
                val clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (!clicked) releaseQueuedDispatch(ticket)
                if (clicked) HistoryLog.add("原生转发：已请求发送，没有可靠结果回执，请人工检查目标聊天")
                return if (clicked) ForwardStep.ADVANCE else ForwardStep.fail("QQ 发送按钮明确返回点击失败，未发送")
            } finally { candidates.forEach { it.recycle() } }
        } finally { root.recycle() }
    }

    /** Last-moment guard and durable cooldown, before any final send/publish side effect. */
    private fun reserveQueuedDispatch(itemId: String, text: String, targetName: String? = null): com.miaomiao.assistant.core.ProactiveDispatchLedger.Ticket? {
        val cfg = config()
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.silentMode || !SafetyGuard.canRewrite(cfg) ||
            isNodeProbeActive() || isUserTakeoverActive() || !isQQForeground() || !isVerifiedQqVersion()) return null
        val item = runCatching { com.miaomiao.assistant.core.ProactiveQueueStore.items(cfg).firstOrNull { it.id == itemId } }.getOrNull()
            ?: return null
        val expected = when (item.action) {
            is com.miaomiao.assistant.core.ProactivePolicy.Action.PostMoment -> {
                if (targetName != null || item.action.text.trim() != text.trim()) return null
                com.miaomiao.assistant.core.ProactiveQueue.State.PUBLISH_DISPATCHING
            }
            is com.miaomiao.assistant.core.ProactivePolicy.Action.Forward -> {
                if (item.action.target != targetName || item.action.texts.singleOrNull()?.trim() != text.trim()) return null
                com.miaomiao.assistant.core.ProactiveQueue.State.FORWARD_DISPATCHING
            }
            else -> return null
        }
        if (item.state != expected) return null
        val guard = com.miaomiao.assistant.core.ProactiveEngine.executionGuard(cfg, item.action)
        if (!guard.allowed) { HistoryLog.add("主动执行：未点击 QQ；${guard.reason}"); return null }
        val reservation = com.miaomiao.assistant.core.ProactiveDispatchStore.reserve(cfg, item.action)
        if (reservation.ticket == null) HistoryLog.add("主动执行：${reservation.reason}")
        return reservation.ticket
    }

    private fun releaseQueuedDispatch(ticket: com.miaomiao.assistant.core.ProactiveDispatchLedger.Ticket) {
        val released = com.miaomiao.assistant.core.ProactiveDispatchStore.release(config(), ticket)
        HistoryLog.add(if (released) "主动执行：QQ 明确返回点击失败，已释放本次派发间隔"
            else "主动执行：QQ 明确返回点击失败，但间隔记录未释放；保留间隔，避免重复派发")
    }

    /** Native forwarding needs a real long press; a short tap opens the wrong menu. */
    private fun longPressPoint(x: Int, y: Int, tag: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || isUserTakeoverActive()) return false
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder().addStroke(
            GestureDescription.StrokeDescription(path, 0L, 720L)
        ).build()
        markSelfAction(); FakeScreenOffService.beginTouchPassthrough()
        val ok = runCatching { dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { markSelfAction(); FakeScreenOffService.endTouchPassthrough() }
            override fun onCancelled(g: GestureDescription?) { markSelfAction(); FakeScreenOffService.endTouchPassthrough() }
        }, null) }.getOrDefault(false)
        if (!ok) FakeScreenOffService.endTouchPassthrough()
        return ok
    }

    /** Click the captured QQ Space publish control after rechecking the editor text. */
    // Basic boundary: moment publishing is not reachable while the edition runner is disabled.
    fun clickMomentPublish(itemId: String, text: String, runId: Long): QqMomentDraftRunner.PublishStep {
        fun wait() = QqMomentDraftRunner.PublishStep(QqMomentDraftRunner.PublishKind.WAIT)
        fun fail(reason: String) = QqMomentDraftRunner.PublishStep(QqMomentDraftRunner.PublishKind.FAILED, reason)
        if (!AssistantRuntime.running || AssistantRuntime.generation != runId || isNodeProbeActive() ||
            isUserTakeoverActive() || !isQQForeground() || !isVerifiedQqVersion()) return fail("最终发表运行条件已改变，未点击")
        val root = rootInActiveWindow ?: return wait()
        try {
            if (!isQQPackage(root.packageName?.toString())) return fail("活动窗口不是 QQ，未发表")
            val snapshot = QqPageEvidence.parse(nodeTreeReport(root))
            if (QqPageEvidence.page(snapshot) != QqPageEvidence.Page.MOMENT_EDITOR) return wait()
            val input = QqPageEvidence.targets(snapshot, QqPageEvidence.Action.MOMENT_INPUT).singleOrNull() ?: return fail("说说输入框不唯一，未发表")
            if (input.node.text.trim() != text.trim()) return fail("发表前草稿正文已变化，未发表")
            val target = QqPageEvidence.targets(snapshot, QqPageEvidence.Action.PUBLISH_MOMENT).singleOrNull() ?: return fail("发表按钮不唯一，未发表")
            val candidates = root.findAccessibilityNodeInfosByViewId(target.node.id)
            try {
                val node = candidates.filter { n ->
                    val b = Rect().also { n.getBoundsInScreen(it) }
                    n.isVisibleToUser && n.isClickable &&
                        n.className?.toString()?.substringAfterLast('.') == target.node.className &&
                        n.text?.toString().orEmpty() == target.node.text &&
                        n.contentDescription?.toString().orEmpty() == target.node.description &&
                        target.node.bounds == QqPageEvidence.Bounds(b.left, b.top, b.right, b.bottom)
                }.singleOrNull() ?: return fail("发表按钮在最终点击前发生变化，未发表")
                val ticket = reserveQueuedDispatch(itemId, text) ?: return fail("最终发表护栏或派发记录未通过，未点击（详见处理历史）")
                markSelfAction()
                val clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (!clicked) releaseQueuedDispatch(ticket)
                return if (clicked) QqMomentDraftRunner.PublishStep(QqMomentDraftRunner.PublishKind.CLICKED)
                    else fail("QQ 发表按钮明确返回点击失败，未发表；不会自动重试")
            } finally { candidates.forEach { it.recycle() } }
        } finally { root.recycle() }
    }

    /** Exact page evidence -> one action -> subsequent readback. Never invokes PUBLISH_MOMENT. */
    fun prepareMomentDraftStep(text: String, allowWrite: Boolean, allowOpen: Boolean, runId: Long, autoNavigate: Boolean = false,
                               visited: Set<QqPageEvidence.Page> = emptySet()): QqMomentDraftRunner.Step {
        fun blocked(reason: String) = QqMomentDraftRunner.Step(QqMomentDraftRunner.Kind.BLOCKED, reason)
        val cfg = config()
        if (!AssistantRuntime.running || AssistantRuntime.generation != runId || !cfg.proactiveEnabled ||
            !cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop || isNodeProbeActive() || isUserTakeoverActive() || !isQQForeground())
            return blocked("运行条件已改变")
        if (!isVerifiedQqVersion()) return blocked("当前 QQ 版本未核验，保留提议")
        val root = rootInActiveWindow ?: return blocked("没有活动窗口")
        try {
            val snapshot = QqPageEvidence.parse(nodeTreeReport(root))
            val page = QqPageEvidence.page(snapshot)
            if (autoNavigate && allowOpen && page in setOf(QqPageEvidence.Page.MESSAGE_LIST, QqPageEvidence.Page.CHAT, QqPageEvidence.Page.DYNAMIC_HOME)) {
                if (page in visited) return blocked("空间导航请求后页面未改变，不重复点击")
                val navigation = when (page) {
                    QqPageEvidence.Page.CHAT -> {
                        val input = findInputNode(root) ?: return blocked("无法确认聊天草稿")
                        val empty = try { input.text.isNullOrBlank() || (Build.VERSION.SDK_INT >= 26 && input.isShowingHintText) } finally { input.recycle() }
                        if (!empty) return blocked("聊天输入框已有草稿，保留现场")
                        return if (performAutomationBack()) QqMomentDraftRunner.Step(QqMomentDraftRunner.Kind.NAVIGATED, page.name) else blocked("返回列表失败")
                    }
                    QqPageEvidence.Page.MESSAGE_LIST -> findBottomTab(root, "动态")
                    else -> {
                        val target = QqPageEvidence.targets(snapshot, QqPageEvidence.Action.OPEN_MOMENT_HOME).singleOrNull()
                            ?: return blocked("空间动态入口不唯一")
                        val nodes = root.findAccessibilityNodeInfosByViewId(target.node.id)
                        try { nodes.singleOrNull { it.isVisibleToUser && it.text?.toString() == "空间动态" }
                            ?.let { nearestClickable(AccessibilityNodeInfo.obtain(it)) } } finally { nodes.forEach { it.recycle() } }
                    }
                } ?: return blocked("无法唯一定位空间导航入口")
                try {
                    markSelfAction()
                    return if (navigation.performAction(AccessibilityNodeInfo.ACTION_CLICK)) QqMomentDraftRunner.Step(QqMomentDraftRunner.Kind.NAVIGATED, page.name)
                        else blocked("空间导航点击失败")
                } finally { navigation.recycle() }
            }
            val action = when (page) {
                QqPageEvidence.Page.MOMENT_HOME -> {
                    if (!allowOpen) return blocked("点击入口后未进入编辑页，不重复点击")
                    QqPageEvidence.Action.OPEN_MOMENT_EDITOR
                }
                QqPageEvidence.Page.MOMENT_EDITOR -> QqPageEvidence.Action.MOMENT_INPUT
                else -> return blocked("请先打开 QQ 空间首页或空白说说编辑页，当前=$page")
            }
            val target = QqPageEvidence.targets(snapshot, action).singleOrNull() ?: return blocked("目标不唯一或页面证据不足")
            val candidates = root.findAccessibilityNodeInfosByViewId(target.node.id)
            try {
                val matches = candidates.filter { n ->
                    val b = Rect().also { n.getBoundsInScreen(it) }
                    n.isVisibleToUser && n.className?.toString()?.substringAfterLast('.') == target.node.className &&
                        n.text?.toString().orEmpty() == target.node.text && n.contentDescription?.toString().orEmpty() == target.node.description &&
                        target.node.bounds == QqPageEvidence.Bounds(b.left, b.top, b.right, b.bottom)
                }
                val node = matches.singleOrNull() ?: return blocked("操作前节点已变化或不能唯一匹配")
                if (action == QqPageEvidence.Action.MOMENT_INPUT) {
                    if (node.text?.toString() == text && !(Build.VERSION.SDK_INT >= 26 && node.isShowingHintText))
                        return QqMomentDraftRunner.Step(QqMomentDraftRunner.Kind.READY)
                    if (!allowWrite) return blocked("写入后的文案回读不一致，不重写")
                    if (!node.text.isNullOrBlank() && !(Build.VERSION.SDK_INT >= 26 && node.isShowingHintText)) return blocked("编辑框已有内容，保留原草稿")
                    if (!node.isEditable || node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT })
                        return blocked("编辑框不支持文本写入")
                    markSelfAction()
                    return if (setText(node, text)) QqMomentDraftRunner.Step(QqMomentDraftRunner.Kind.WROTE)
                        else blocked("写入请求失败，不自动重试")
                }
                if (!node.isClickable || node.actionList.none { it.id == AccessibilityNodeInfo.ACTION_CLICK })
                    return blocked("入口不支持无障碍点击，不尝试固定坐标")
                markSelfAction()
                return if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) QqMomentDraftRunner.Step(QqMomentDraftRunner.Kind.OPENED)
                    else blocked("入口点击失败，不自动重试")
            } finally { candidates.forEach { it.recycle() } }
        } finally { root.recycle() }
    }

    /** Generic snapshot kept for local diagnostics; QQ probes use the checked root above. */
    fun dumpNodeTree(): String {
        val root = rootInActiveWindow ?: return "当前无活动窗口（请先打开 QQ 聊天页再导出）"
        return try { nodeTreeReport(root) } finally { root.recycle() }
    }

    private fun nodeTreeReport(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder("QQ 节点快照 时间=${System.currentTimeMillis()} 包名=${root.packageName}\n")
        val qqVersion = runCatching {
            packageManager.getPackageInfo(root.packageName.toString(), 0).versionName
        }.getOrNull().orEmpty().ifBlank { "未知" }
        sb.append("采集环境 设备=${NodeProbePolicy.field("${Build.MANUFACTURER} ${Build.MODEL}")} ")
            .append("Android=${NodeProbePolicy.field(Build.VERSION.RELEASE)} API=${Build.VERSION.SDK_INT} ")
            .append("QQ版本=${NodeProbePolicy.field(qqVersion)}\n")
        sb.append("节点编号 / 父编号 / 深度；text 与 desc 分开；仅描述节点，不执行动作\n")
        data class Entry(val node: AccessibilityNodeInfo, val index: Int, val parent: Int, val depth: Int)
        val q = ArrayDeque<Entry>()
        q.addLast(Entry(root, 0, -1, 0))
        var assigned = 1
        var count = 0
        var capped = false
        var missingChildren = 0
        var readErrors = 0
        try {
            while (q.isNotEmpty()) {
                val (n, index, parent, depth) = q.removeFirst()
                try {
                    val r = Rect().also { n.getBoundsInScreen(it) }
                    val actions = n.actionList.joinToString(",") { "${it.id}:${it.label?.toString().orEmpty()}" }
                    val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) n.hintText?.toString().orEmpty() else ""
                    val showingHint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && n.isShowingHintText
                    sb.append("#$index p=$parent d=$depth [${n.className?.toString()?.substringAfterLast('.')}] ")
                        .append("id=${NodeProbePolicy.field(n.viewIdResourceName.orEmpty())} ")
                        .append("text=\"${NodeProbePolicy.field(n.text?.toString().orEmpty())}\" ")
                        .append("desc=\"${NodeProbePolicy.field(n.contentDescription?.toString().orEmpty())}\" ")
                        .append("visible=${n.isVisibleToUser} editable=${n.isEditable} clickable=${n.isClickable} ")
                        .append("scrollable=${n.isScrollable} selected=${n.isSelected} b=${r.toShortString()} ")
                        .append("actions=${NodeProbePolicy.field(actions, 600)} ")
                        .append("hint=\"${NodeProbePolicy.field(hint)}\" showingHint=$showingHint children=${n.childCount} window=${n.windowId}\n")
                    count++
                    for (i in 0 until n.childCount) {
                        if (assigned >= NodeProbePolicy.MAX_NODES) { capped = true; break }
                        val child = n.getChild(i)
                        if (child != null) q.addLast(Entry(child, assigned++, index, depth + 1)) else missingChildren++
                    }
                } catch (e: Exception) {
                    readErrors++
                    sb.append("采集异常=#${index}:${e.javaClass.simpleName}\n")
                } finally { if (n !== root) n.recycle() }
            }
        } finally {
            while (q.isNotEmpty()) q.removeFirst().node.let { if (it !== root) it.recycle() }
        }
        sb.append("节点数=$count；达到上限=$capped（上限 ${NodeProbePolicy.MAX_NODES}）\n")
        sb.append("不可读子节点=$missingChildren；读取异常=$readErrors；仅能采集 QQ 暴露给无障碍的内容，自绘图像不自动变成节点\n")
        return sb.toString()
    }

    // COMMON-BEGIN: service.manual-send
    /**
     * 喵化发送（点悬浮球触发）：把输入框内容改写后立即点发送。
     * 关键区别：我们自己控制时序——先改写输入框、再点发送按钮，
     * 而不是等 QQ 点完发送再改写（那个时机抢不过 QQ，成功率低）。
     * 手动操作不受发送限频约束。
     */
    fun miaohuaSend() {
        if (isNodeProbeActive() || momentDraftRunner.blocksAutomation() || forwardRunner.busy || favoriteRunner.busy) return
        if (processing) {
            HistoryLog.add("发送时改写跳过：正忙")
            return
        }
        // 吸附球点击本身会先产生触摸事件；立即登记自操作，避免这次合法发送触发用户让位。
        markSelfAction()
        val cfg = config()
        if (!com.miaomiao.assistant.core.ReplyModePolicy.allowsSendRewrite(cfg.replyMode) || !cfg.masterEnabled || cfg.silentMode || cfg.emergencyStop) return
        if (cfg.nightMode && SafetyGuard.isNightTime(cfg)) return

        processing = true
        mainHandler.post {
            try {
                // 手动改写与托管运行态独立，排队后仍须复核改写开关和前台页面。
                val currentCfg = config()
                if (!com.miaomiao.assistant.core.ReplyModePolicy.allowsSendRewrite(currentCfg.replyMode) || isNodeProbeActive() || !currentCfg.masterEnabled || currentCfg.silentMode || !SafetyGuard.canRewrite(currentCfg)) {
                    HistoryLog.add("发送时改写取消：改写功能关了或正在暂停")
                    return@post
                }
                val root = rootInActiveWindow ?: return@post
                if (!isQQPackage(root.packageName?.toString()) || classifyPage(root) != Page.CHAT) {
                    root.recycle()
                    return@post
                }
                val node = findInputNode(root)
                if (node == null) {
                    root.recycle()
                    HistoryLog.add("发送时改写：找不到输入框")
                    return@post
                }
                val original = node.text?.toString().orEmpty()
                if (!com.miaomiao.assistant.core.QqInputPolicy.hasText(original, Build.VERSION.SDK_INT >= 26 && node.isShowingHintText)) {
                    node.recycle()
                    root.recycle()
                    HistoryLog.add("发送时改写：输入框是空的，先打字再点那个小按钮")
                    return@post
                }
                if (currentCfg.blacklistAlsoRewrite && SafetyGuard.isBlacklisted(currentCfg, original, "")) {
                    node.recycle()
                    root.recycle()
                    HistoryLog.add("发送时改写：在黑名单里，直接跳过")
                    return@post
                }
                val stripped = TextProcessor.stripAdditions(original, currentCfg)
                val processed = TextProcessor.process(stripped, currentCfg)
                // ACTION_SET_TEXT 会产生 QQ 的文本事件；先标记自操作，避免把这次发送误判为用户接管。
                markSelfAction()
                val ok = setText(node, processed)
                node.recycle()
                if (!ok) {
                    root.recycle()
                    HistoryLog.add("发送时改写：写不进输入框")
                    return@post
                }
                // 立刻点发送：ACTION_SET_TEXT 是同步完成的，无需等待，
                // 这样改后的文字在输入框里几乎不会闪现（肉眼看不出来）
                val send = findSendNode(root)
                if (send != null) {
                    markSelfAction()
                    send.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    send.recycle()
                    root.recycle()
                    HistoryLog.add("发送时改写：$original → $processed")
                } else {
                    root.recycle()
                    HistoryLog.add("发送时改写：没找到发送按钮，改好的字已填入输入框，请手动点发送")
                }
                lastSet = processed
                lastWriteTime = System.currentTimeMillis()
            } finally {
                processing = false
            }
        }
    }

    /** 通过 ACTION_SET_TEXT 把文本写进输入框，并把光标移到末尾 */
    // COMMON-END: service.manual-send
    private fun setText(node: AccessibilityNodeInfo, text: String): Boolean {
        if (!node.isEditable) return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, text.length)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, text.length)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
        return ok
    }

    /**
     * 用户接管或停止助手后，只有输入框仍完全等于助手刚写入的文本时才清理草稿。
     * 用户已经继续输入的内容不会被覆盖。
     */
    private fun clearPendingReplyDraft(root: AccessibilityNodeInfo, expectedText: String) {
        val node = findInputNode(root) ?: return
        try {
            if (node.text?.toString() == expectedText) {
                markSelfAction()
                setText(node, "")
            }
        } finally {
            node.recycle()
        }
    }

    // ---------- 节点查找 ----------

    private fun findInputNode(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val node = findInputNode(root)
        root.recycle()
        return node
    }

    fun chatInputEmpty(root: AccessibilityNodeInfo): Boolean {
        val input = findInputNode(root) ?: return false
        return try { input.text.isNullOrBlank() || (Build.VERSION.SDK_INT >= 26 && input.isShowingHintText) }
        finally { input.recycle() }
    }

    private fun findInputNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // Modal forwarding sheets may retain a background chat in the same tree.
        val titles = root.findAccessibilityNodeInfosByViewId("$PKG_QQ:id/kbs")
        val forwarding = try { titles.any { it.isVisibleToUser && it.text?.toString() in setOf("发送给", "分别发送给") } }
            finally { titles.forEach { it.recycle() } }
        if (forwarding) return null
        // 1) 精确 ID 命中也要过「聊天输入框」校验：id/editText 这类通用 ID 可能命中消息列表顶部的搜索框
        for (id in INPUT_IDS) {
            val n = findNodeById(root, id) ?: continue
            // isEditable 必须一起校验：setText() 要求节点可编辑，若放行一个不可编辑的同名容器，
            // 后面 setText 会静默失败（日志里打了"改写: X → Y"却根本没写进去），和下面的兜底分支行为也不一致
            if (n.isEditable && isChatInputLike(n, root)) return n
            n.recycle()
        }
        // QQ 版本间 ID 不固定。一次遍历同时保留宽匹配和普通可编辑候选，避免整页扫描两遍。
        return findRankedNode(root) { n ->
            if (!n.isEditable || !isChatInputLike(n, root)) return@findRankedNode null
            val vid = n.viewIdResourceName?.lowercase().orEmpty()
            if (vid.contains("input") || vid.contains("edit") || vid.contains("aio") || vid.contains("reply")) 0 else 1
        }
    }

    /** 搜索框特征：资源 ID / 描述里带 search、keyword，提示文字或描述写着「搜索」 */
    private fun isSearchBoxNode(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName?.lowercase().orEmpty()
        if (id.contains("search") || id.contains("keyword")) return true
        val desc = n.contentDescription?.toString().orEmpty()
        if (desc.contains("搜索")) return true
        val hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString().orEmpty() else ""
        return hint.contains("搜索")
    }

    /** 窗口高度：root 边界不可信（0 或极小）时退回屏幕高度，避免阈值退化成 0 而放行一切 */
    fun windowHeight(root: AccessibilityNodeInfo): Int {
        val r = Rect()
        root.getBoundsInScreen(r)
        val h = r.bottom - r.top
        return if (h >= 200) h else resources.displayMetrics.heightPixels
    }

    /** 屏幕高度（px）：给 ChatMonitor 判断"上半区/下半区"用，不依赖 root 边界 */
    fun screenHeightPx(): Int = resources.displayMetrics.heightPixels

    /**
     * 当前页面是否是 QQ 消息列表页：底部导航栏同时出现「消息」+「联系人」/「动态」。
     *
     * 这是比"有没有输入框"可靠得多的页面判据 —— 聊天页没有底部标签栏，列表页恒有。
     * 息屏挂机以前只靠"下半区有没有可编辑输入框"区分列表/聊天，一旦 root 边界拿到空值，
     * 阈值会退化成 0，顶部搜索框就会被当成聊天输入框，于是**把列表页误判成聊天页**，
     * 整个状态机从此跑偏（这正是"时好时坏、总修不干净"的来源之一）。
     */
    fun hasBottomTabBar(root: AccessibilityNodeInfo): Boolean {
        var msgTab = false
        var otherTab = false
        for (label in BOTTOM_TABS) {
            val t = findBottomTab(root, label)
            if (t != null) {
                if (label == "消息") msgTab = true else otherTab = true
                t.recycle()
            }
            if (msgTab && otherTab) return true
        }
        return false
    }

    /** 当前页面是否停在消息列表页（内部负责取/回收 root，调用方无需操心） */
    fun isOnMessageListPage(): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            hasBottomTabBar(root)
        } catch (_: Throwable) {
            false
        } finally {
            root.recycle()
        }
    }

    /** QQ 页面类型（息屏挂机状态机的入口判据） */
    enum class Page { LIST, CHAT, MUTED_CHAT, PROFILE, ANNOUNCEMENT, NON_MESSAGE_TAB, UNKNOWN }

    /**
     * 判定当前页面是「消息列表 / 聊天页 / 其它」。
     *
     * 判定顺序有讲究，别随意调换：
     *  1. 已采集个人面板结构优先；其背景可能仍保留聊天输入框或底部导航节点。
     *     底部同时有「消息」+「联系人/动态」→ 列表页；
     *  2. 能找到真正的聊天输入框 → 聊天页。**必须排在 3 之前**：聊天记录里若有一条文字恰好是
     *     「消息」的气泡、又落在屏幕底部，只看标签会把它误判成列表页；
     *  3. 没有聊天输入框、但底部有「消息」标签 → 列表页。这一步是给"用户自定义过底部标签栏"
     *     （把「联系人」「动态」换掉）的情况兜底 —— 没有它，这类用户永远判定不出列表页，
     *     挂机只会在"既不是列表也不是聊天页"里空转；
     *  4. 都不满足 → UNKNOWN，调用方只做导航、**绝不点击任何节点**。
     */
    fun classifyPage(
        root: AccessibilityNodeInfo,
        nodes: List<com.miaomiao.assistant.core.ChatPageReader.Node> = capturePageNodes(root)
    ): Page {
        val width = windowWidth(root)
        val height = windowHeight(root)
        val hasNavigation = runCatching { hasBottomTabBar(root) }.getOrDefault(false)
        val input = findInputNode(root)
        val hasInput = input != null
        input?.recycle()
        if (com.miaomiao.assistant.core.QqProfilePolicy.detect(nodes, width, height, hasInput, hasNavigation,
                FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())) != null)
            return Page.PROFILE
    // COMMON-BEGIN: service.announcement-classification
        // Dialog roots may cover only the panel, while node bounds remain absolute screen coordinates.
        if (com.miaomiao.assistant.core.QqAnnouncementPolicy.detect(nodes, maxOf(width, resources.displayMetrics.widthPixels), maxOf(height, screenHeightPx()),
                FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())) != null)
            return Page.ANNOUNCEMENT
    // COMMON-END: service.announcement-classification
        if (QqPageEvidence.isNonMessageHome(nodes, width, height,
                FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())))
            return Page.NON_MESSAGE_TAB
        if (hasNavigation) return Page.LIST
        if (hasInput) return Page.CHAT
        if (QqPageEvidence.isMutedChat(nodes, width, height,
                FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())))
            return Page.MUTED_CHAT
        val msgTab = runCatching { findBottomTab(root, "消息") }.getOrNull()
        if (msgTab != null) {
            msgTab.recycle()
            return Page.LIST
        }
        return Page.UNKNOWN
    }

    data class RecoveryEvidence(val fingerprint: String, val summary: String)

    /** Bounded diagnostics: no invisible menu nodes, no whole-tree logging. */
    fun pageRecoveryEvidence(root: AccessibilityNodeInfo, profile: Boolean = false): RecoveryEvidence {
        val width = windowWidth(root)
        val height = windowHeight(root)
        val captured = com.miaomiao.assistant.core.ChatPageReader.normalizeForWindow(chatMonitor.captureChatNodes(root), width)
        val nodes = captured
            .filter { it.visible && it.bounds.isOnScreen(width, height) &&
                (it.text.isNotBlank() || it.description.isNotBlank()) }.take(30)
        fun clean(value: String) = value.replace("\n", " ").replace("\r", " ").take(100)
        val summary = nodes.joinToString("\n") {
            "text=\"${clean(it.text)}\" desc=\"${clean(it.description)}\" id=${it.resourceId} b=${it.bounds}"
        }
        val fingerprintText = if (profile) captured.filter { it.resourceId.substringAfterLast('/') in
            setOf("pp5", "pqu", "pqk", "4b_", "ppm") }.joinToString { "${it.resourceId}:${it.bounds}:${it.text}:${it.description}" }
            else summary
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(fingerprintText.toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }
        return RecoveryEvidence(hash, summary)
    }

    fun capturePageNodes(root: AccessibilityNodeInfo): List<com.miaomiao.assistant.core.ChatPageReader.Node> =
        com.miaomiao.assistant.core.ChatPageReader.normalizeForWindow(chatMonitor.captureChatNodes(root), windowWidth(root))

    fun announcementEvidence(
        root: AccessibilityNodeInfo,
        captured: List<com.miaomiao.assistant.core.ChatPageReader.Node> = capturePageNodes(root)
    ): String? {
    // COMMON-BEGIN: service.announcement-evidence
        val width = windowWidth(root)
        if (com.miaomiao.assistant.core.QqProfilePolicy.detect(captured, width, windowHeight(root), true, true,
                FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())) != null) return null
        return com.miaomiao.assistant.core.QqAnnouncementPolicy.detect(captured, maxOf(width, resources.displayMetrics.widthPixels), maxOf(windowHeight(root), screenHeightPx()),
            FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString()))?.evidence
    // COMMON-END: service.announcement-evidence
    }

    /** 普通返回首先走无障碍，无需安装 Shizuku；仅请求被拒绝才用 shell。 */
    fun performAutomationBack(): Boolean {
        val cfg = config()
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop ||
            isUserTakeoverActive() || !isQQForeground()) return false
        markSelfAction()
        if (performGlobalAction(GLOBAL_ACTION_BACK)) return true
        if (!ShizukuBridge.hasShellPower()) return false
        ShizukuBridge.runShellAsync("input keyevent 4") { r ->
            if (!r.ok) HistoryLog.add("自动回复：备用 BACK 请求失败（${r.code}）")
        }
        return true
    }

    /**
     * 是否是「聊天输入框」。
     * 聊天输入框恒在窗口下半区（键盘弹起时也在下半区），消息列表顶部的搜索框恒在上方 ——
     * 这是「别把字打进搜索框」的关键闸门：按 ID 找到的候选项也要过这道闸。
     */
    private fun isChatInputLike(n: AccessibilityNodeInfo, root: AccessibilityNodeInfo): Boolean {
        if (isSearchBoxNode(n) || com.miaomiao.assistant.core.QqInputPolicy.excludedComposer(n.viewIdResourceName.orEmpty())) return false
        val r = Rect()
        n.getBoundsInScreen(r)
        // 阈值取 20%：既能把顶部搜索条（约 3~8%）挡在外面，也不会因为键盘很高而误杀聊天输入框
        return r.top >= (windowHeight(root) * 0.20f).toInt()
    }

    /** 让 QQ 的节点提供器直接按 ID 查找，缺失 ID 不再触发每个 ID 一次整页遍历。 */
    private fun findNodeById(root: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? {
        val matches = root.findAccessibilityNodeInfosByViewId(id)
        val first = matches.firstOrNull()
        matches.drop(1).forEach { it.recycle() }
        return first
    }

    /** 一次遍历按优先级选择节点；返回独立节点，所有临时节点都在提前返回时回收。 */
    private fun findRankedNode(root: AccessibilityNodeInfo, rank: (AccessibilityNodeInfo) -> Int?): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(root)
        var best: AccessibilityNodeInfo? = null
        var bestRank = Int.MAX_VALUE
        try {
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                try {
                    val score = rank(n)
                    if (score != null && score < bestRank) {
                        best?.recycle()
                        best = AccessibilityNodeInfo.obtain(n)
                        bestRank = score
                        if (score == 0) return best
                    }
                    for (i in 0 until n.childCount) n.getChild(i)?.let { queue.addLast(it) }
                } finally {
                    if (n !== root) n.recycle()
                }
            }
            return best
        } catch (e: Exception) {
            best?.recycle()
            throw e
        } finally {
            while (queue.isNotEmpty()) queue.removeFirst().let { if (it !== root) it.recycle() }
        }
    }

    /** 找发送按钮（发送时改写吸附球 + 点击发送共用）；先精确 ID，再优先"可点击"的发送节点，最后退回任意含 send/文案"发送"的节点 */
    private fun findSendNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (id in SEND_IDS) {
            findNodeById(root, id)?.let { return it }
        }
        return findRankedNode(root) { n ->
            val vid = n.viewIdResourceName.orEmpty()
            val text = n.text?.toString().orEmpty()
            val desc = n.contentDescription?.toString().orEmpty()
            val isSend = vid.contains("send") || text == "发送" || desc == "发送"
            if (!isSend) null else if (n.isClickable) 0 else 1
        }
    }

    /** 供息屏挂机心跳取当前窗口根节点（调用方负责 recycle） */
    fun currentRoot(): AccessibilityNodeInfo? {
        if (!isQQForeground()) return null
        val active = rootInActiveWindow
        if (active != null && isQQPackage(active.packageName?.toString())) return active
        val coveredByUs = FakeScreenOffService.isAlive() &&
            (active == null || active.packageName?.toString() == packageName)
        active?.recycle()
        return if (coveredByUs) qqRoot(logFallback = false) else null
    }

    /** Open only the real header control, never a message mentioning settings. */
    fun openChatSettings(root: AccessibilityNodeInfo, touch: Boolean = false): Boolean {
        if (isUserTakeoverActive() || !isQQForeground() || !isQQPackage(root.packageName?.toString())) return false
        val width = windowWidth(root)
        val height = windowHeight(root)
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(root)
        var target: AccessibilityNodeInfo? = null
        try {
            while (q.isNotEmpty()) {
                val node = q.removeFirst()
                try {
                    val bounds = Rect().also { node.getBoundsInScreen(it) }
                    val label = node.contentDescription?.toString()?.trim().orEmpty()
                    val text = node.text?.toString()?.trim().orEmpty()
                    val isSettingsLabel = label in setOf("聊天设置", "聊天信息", "群聊设置") || text == "聊天设置"
                    if (isSettingsLabel && bounds.left >= 0 && bounds.right <= width &&
                        bounds.width() > 0 && bounds.top >= 0 && bounds.height() > 0 &&
                        bounds.bottom <= height / 10) {
                        // QQ often exposes the label on a non-clickable ImageView while
                        // its small clickable parent owns the action.
                        var clickable: AccessibilityNodeInfo? = node
                        var depth = 0
                        while (clickable != null && depth < 3 && !clickable.isClickable) {
                            clickable = clickable.parent
                            depth++
                        }
                        if (clickable != null) {
                            val parentBounds = Rect().also { clickable.getBoundsInScreen(it) }
                            if (parentBounds.left >= 0 && parentBounds.right <= width &&
                                parentBounds.top >= 0 && parentBounds.bottom <= height / 10 &&
                                parentBounds.width() > 0 && parentBounds.height() > 0) {
                                target = AccessibilityNodeInfo.obtain(clickable)
                                break
                            }
                        }
                    }
                    for (i in 0 until node.childCount) node.getChild(i)?.let { q.addLast(it) }
                } finally {
                    if (node !== root) node.recycle()
                }
            }
            val node = target ?: return false
            if (!touch && !isUserTakeoverActive()) {
                markSelfAction()
                if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            if (isUserTakeoverActive()) return false
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            return tapPoint(bounds.centerX(), bounds.centerY(), "核实会话类型：打开聊天设置")
        } finally {
            target?.recycle()
            while (q.isNotEmpty()) q.removeFirst().let { if (it !== root) it.recycle() }
        }
    }

    /** One return only; the probe checks the restored title before it may send. */
    fun returnFromChatSettings(root: AccessibilityNodeInfo): Boolean {
        if (isUserTakeoverActive() || !isQQForeground() || !isQQPackage(root.packageName?.toString())) return false
        if (clickBackArrow(root)) return true
        if (isUserTakeoverActive()) return false
        markSelfAction()
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /** 首页一键启动：清空列表基线并启动心跳。亮屏运行也需要它。 */
    fun ensureAssistantPilot() { if (!sleepPilotRunning) startAssistantPilot() }

    fun startAssistantPilot() {
        AchievementTracker.startRun(this, config())
        // A new run starts with a clean handoff state; activity from the previous
        // run must not suppress the first automated action.
        userTakeoverPolicy.reset()
        userTakeoverWasActive = false
        recoveryExit.clear()
        chatMonitor.resetListBaseline()
        sleepPilotNotForegroundSince = 0L
        lastRelaunchAttemptAt = 0L
        relaunchFailures = 0
        lastRelaunchSuppressedPackage = ""
        warnedNoQqLaunch = false
        val now = System.currentTimeMillis()
        if (sleepPilotRunning) {
            // 标记还是"在跑"，但已经很久没有真正跑过一跳 = 上一轮心跳被异常打断了。
            // 以前这里直接 return，于是心跳一旦死掉就**永久无法重启**：
            // 用户看到的正是"点开息屏挂机后毫无反应、日志一行都没有"，而且重开一次也没用。
            if (now - sleepPilotLastTickAt < SLEEP_PILOT_DEAD_MS) return
            HistoryLog.add(
                "一键启动：上次的后台定时检查已经停了（${(now - sleepPilotLastTickAt) / 1000} 秒没动静），这次重新开始"
            )
        }
        sleepPilotRunning = true
        sleepPilotLastTickAt = now
        HistoryLog.add("一键启动：后台定时检查已启动（间隔 ${SLEEP_PILOT_MS} 毫秒）")
        val pilotCfg = config()
        HistoryLog.add(
            "一键启动开关：消息改写=${if (pilotCfg.masterEnabled) "开" else "关"}；" +
                "自动回复=${if (pilotCfg.autoReplyEnabled) "开" else "关"}；" +
                "演示模式=${if (pilotCfg.silentMode) "开" else "关"}；" +
                "紧急停止=${if (pilotCfg.emergencyStop) "开" else "关"}"
        )
        HistoryLog.add("运行版本=QQ喵喵助手（不含 AI 全自动接管）；AI主动接管／说说／转发／随机收藏=不可用；保留改写、规则和AI文字自动回复")
        val packageInfo = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        HistoryLog.add("运行版本号=${com.miaomiao.assistant.BuildConfig.VERSION_NAME}；构建时间=${com.miaomiao.assistant.BuildConfig.BUILD_TIME_MS}；firstInstallTime=${packageInfo?.firstInstallTime ?: 0}；lastUpdateTime=${packageInfo?.lastUpdateTime ?: 0}；QQ 节点采集=连续3次/多窗口/保留12份；未读处理=最多5条合并；页面恢复=语义返回/拉起/暂停，最多2次")
        // 启动时记录一次 Shizuku 的真实 shell 能力，便于区分“未安装/未授权”和“已授权但
        // 不是 shell uid”。后续亮度恢复、BACK、拉起 QQ 的失败不必再靠猜。
        HistoryLog.add("自动回复·Shizuku 检查：${ShizukuBridge.describe().replace('\n', '；')}")
        mainHandler.post(sleepPilotRunnable)
        startMischiefMonitor()
    }

    /** 游戏提示与离开提醒不依赖 QQ 列表扫描心跳，分别检查各自开关。 */
    fun startMischiefMonitor() {
        genshinLaunchCue.cancel()
        mainHandler.removeCallbacks(mischiefRunnable)
        // 新一轮托管从当前前台游戏重新开始识别，避免上一次停止时的包名记忆吞掉提示。
        lastAnnouncedGamePackage = ""
        mainHandler.post(mischiefRunnable)
    }

    /** 设置变更立即取消旧播报，并在当前会话内重新检查；不会重置彩蛋计时。 */
    fun refreshGameLaunchHint() {
        mainHandler.post {
            genshinLaunchCue.cancel()
            lastAnnouncedGamePackage = ""
            if (AssistantRuntime.running) {
                mainHandler.removeCallbacks(mischiefRunnable)
                mainHandler.post(mischiefRunnable)
            }
        }
    }

    private fun stopMischiefMonitor(reset: Boolean = true) {
        genshinLaunchCue.cancel()
        mainHandler.removeCallbacks(mischiefRunnable)
        if (reset) resetMischiefSession()
    }

    private fun resetMischiefSession() {
        mischiefStartedAt = 0L
        mischiefReturnedToQq = false
        mischiefStage = 0
    }

    private fun mischiefTick() {
        try {
            val cfg = config()
            if (!AssistantRuntime.running) genshinLaunchCue.cancel()
            if (isNodeProbeActive()) return
            if (AssistantRuntime.running) {
                AchievementTracker.checkpoint(this, cfg)
                val activePackage = foregroundApplicationPackage()
                val activeGameLabel = if (activePackage.isNotBlank() && activePackage != packageName) {
                    applicationLabel(activePackage)
                } else ""
                val activeGame = if (activePackage.isNotBlank() && activePackage != packageName) {
                    gameAnnouncement(activePackage, activeGameLabel)
                } else null
                val genshin = activePackage.isNotBlank() && GamePackageMatcher.isGenshin(activePackage, activeGameLabel)
                val canAnnounce = cfg.gameLaunchHintEnabled && !cfg.emergencyStop && !cfg.silentMode
                if (!canAnnounce) {
                    genshinLaunchCue.cancel()
                    lastAnnouncedGamePackage = ""
                } else if (activeGame != null && activePackage != lastAnnouncedGamePackage) {
                    lastAnnouncedGamePackage = activePackage
                    val runId = AssistantRuntime.generation
                    val showAnnouncement = {
                        if (genshin) AchievementTracker.recordGenshinLaunch(this, cfg)
                        Toast.makeText(this, activeGame, Toast.LENGTH_LONG).show()
                        postMischiefNotification(5000 + activePackage.hashCode().and(0x3ff), activeGame,
                            source = "游戏启动提示")
                        HistoryLog.add("游戏启动提示：检测到游戏前台 $activePackage，已显示启动提示")
                    }
                    if (genshin) {
                        genshinLaunchCue.play(allowed = {
                            AssistantRuntime.running && AssistantRuntime.generation == runId &&
                                cfg.gameLaunchHintEnabled && !cfg.emergencyStop && !cfg.silentMode &&
                                foregroundApplicationPackage() == activePackage
                        }, announce = showAnnouncement)
                    } else {
                        genshinLaunchCue.cancel()
                        showAnnouncement()
                    }
                } else if (activeGame == null) {
                    lastAnnouncedGamePackage = ""
                    genshinLaunchCue.cancel()
                }
                // Keep the original achievement conditions, but don't let its first Toast precede the audio.
                if (genshin && !genshinLaunchCue.announcementPending) AchievementTracker.recordGenshinLaunch(this, cfg)
            }
            val decision = AssistantRuntime.decision
            if (!AssistantRuntime.running || !cfg.mischiefEnabled || !cfg.autoReplyEnabled ||
                cfg.emergencyStop || cfg.silentMode || decision?.scanList != false
            ) {
                resetMischiefSession()
                return
            }
            val keyguard = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!keyguard.isInteractive) {
                resetMischiefSession()
                return
            }
            val foreground = foregroundApplicationPackage()
            if (foreground.isBlank()) {
                resetMischiefSession()
                return
            }
            val isQq = isQQPackage(foreground)
            val isOwnApp = foreground == packageName
            val isSystem = foreground == "com.android.systemui" ||
                foreground.startsWith("com.android.permissioncontroller") ||
                isHomePackage(foreground)

            if (isQq) {
                // 被 10 分钟阶段拉回 QQ 后保留本轮计时，让 20 分钟阶段仍能执行。
                if (!mischiefReturnedToQq || isUserTakeoverActive()) resetMischiefSession()
                else advanceMischiefSession(foreground, SystemClock.elapsedRealtime())
                return
            }
            if (isOwnApp || isSystem) {
                if (!mischiefReturnedToQq || (isOwnApp && isUserTakeoverActive())) resetMischiefSession()
                else advanceMischiefSession(foreground, SystemClock.elapsedRealtime())
                return
            }

            val now = SystemClock.elapsedRealtime()
            if (mischiefStartedAt == 0L) {
                mischiefStartedAt = now
                mischiefStage = 0
                HistoryLog.add("离开提醒彩蛋：开始计时")
            }
            advanceMischiefSession(foreground, now)
        } catch (t: Throwable) {
            HistoryLog.add("离开提醒彩蛋：检查出错，稍后重试（${t.javaClass.simpleName}）")
        } finally {
            if (AssistantRuntime.running) mainHandler.postDelayed(mischiefRunnable, MISCHIEF_TICK_MS)
        }
    }

    private fun advanceMischiefSession(foreground: String, now: Long) {
        if (mischiefStartedAt == 0L) return
        val elapsed = now - mischiefStartedAt
        if (mischiefStage < 1 && elapsed >= MISCHIEF_3_MIN_MS) {
            mischiefStage = 1
            AchievementTracker.recordAwayStage(this, config(), mischiefStage)
            postMischiefNotification(3101, "你在做其他事情就不要开着我喵，小心我把你正在使用的 app 划后台喵")
            HistoryLog.add("离开提醒彩蛋：已发送 3 分钟提醒")
        }
        if (mischiefStage < 2 && elapsed >= MISCHIEF_5_MIN_MS) {
            mischiefStage = 2
            postMischiefNotification(3102, "我真的生气了喵，我真把你正在使用的 app 切后台了喵")
            HistoryLog.add("离开提醒彩蛋：已发送 5 分钟提醒")
            mischiefReturnedToQq = true
            markSelfAction()
            if (performGlobalAction(GLOBAL_ACTION_HOME)) {
                HistoryLog.add("离开提醒彩蛋：5 分钟阶段已将当前应用切到后台")
            } else {
                HistoryLog.add("离开提醒彩蛋：5 分钟阶段切后台失败")
            }
        }
        if (mischiefStage < 3 && elapsed >= MISCHIEF_10_MIN_MS) {
            mischiefStage = 3
            mischiefReturnedToQq = true
            postMischiefNotification(3103, "玩了 10 分钟了，要不要休息一下")
            val mayReturnToQq = !config().autoReturnQqHomeOnly || isHomePackage(foreground)
            if (!mayReturnToQq) {
                HistoryLog.add("离开提醒彩蛋：已满 10 分钟，桌面回切模式开着，没打断你正在用的应用")
            } else {
                HistoryLog.add("离开提醒彩蛋：已满 10 分钟，尝试打开 QQ")
                if (launchQQ()) {
                    Toast.makeText(this, "玩了 10 分钟了，要不要休息一下", Toast.LENGTH_LONG).show()
                } else {
                    HistoryLog.add("离开提醒彩蛋：打开 QQ 没成功（你在操作手机，或 QQ 用不了）")
                }
            }
        }
        if (mischiefStage < 4 && elapsed >= MISCHIEF_20_MIN_MS) {
            mischiefStage = 4
            AchievementTracker.recordAwayStage(this, config(), mischiefStage)
            val lockMessage = "我生气了喵"
            if (ShizukuBridge.hasShellPower()) {
                postMischiefNotification(3104, lockMessage)
                HistoryLog.add("离开提醒彩蛋：已满 20 分钟，尝试锁屏")
                ShizukuBridge.runShellAsync("input keyevent KEYCODE_POWER") { result ->
                    HistoryLog.add(if (result.ok) "离开提醒彩蛋：已锁屏" else "离开提醒彩蛋：锁屏失败（${result.output.take(100)}）")
                }
            } else {
                postMischiefNotification(3104, "$lockMessage（Shizuku 还没生效，无法锁屏）")
                HistoryLog.add("离开提醒彩蛋：已满 20 分钟，但 Shizuku 还没生效，没锁屏")
            }
            resetMischiefSession()
        }
    }

    private fun foregroundApplicationPackage(): String = runCatching {
        val appWindow = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { window -> window.root?.packageName?.toString()?.let { it to window.layer } }
            .maxByOrNull { it.second }
            ?.first
        appWindow ?: rootInActiveWindow?.packageName?.toString().orEmpty()
    }.getOrDefault("")

    private fun isHomePackage(pkg: String): Boolean = runCatching {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == pkg
    }.getOrDefault(false)

    private fun applicationLabel(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault("")

    private fun gameAnnouncement(pkg: String, label: String = applicationLabel(pkg)): String? {
        val isSystemGame = runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            (Build.VERSION.SDK_INT >= 26 && info.category == ApplicationInfo.CATEGORY_GAME) ||
                (info.flags and ApplicationInfo.FLAG_IS_GAME) != 0
        }.getOrDefault(false)
        return GamePackageMatcher.announcement(pkg, label, isSystemGame)
    }

    private fun postMischiefNotification(id: Int, text: String, source: String = "离开提醒彩蛋") {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            HistoryLog.add("$source：通知权限未开启，未显示「${text.take(24)}」")
            return
        }
        val channelId = "miaomiao_mischief"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "助手提醒", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = PendingIntent.getActivity(
            this,
            id,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        runCatching {
            manager.notify(id, builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("QQ喵喵助手")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        }.onFailure { HistoryLog.add("$source：通知发布失败（${it.javaClass.simpleName}）") }
    }

    /** 停止助手时取消已经排队的心跳。 */
    fun stopAssistantPilot() {
        recoveryExit.clear()
        momentDraftRunner.cancel()
        forwardRunner.cancel()
        favoriteRunner.cancel()
        visualForwardMenu.reset()
        replyBatchSince = 0L
        replyBatchRunId = -1L
        AchievementTracker.stopRun(this, config())
        sleepPilotRunning = false
        sleepPilotLastTickAt = 0L
        sleepPilotNotForegroundSince = 0L
        fakeOffMissingSince = 0L
        chatMonitor.finishSleepRound()
        mainHandler.removeCallbacks(sleepPilotRunnable)
        stopMischiefMonitor()
        debounceHandler.removeCallbacks(takeoverRefreshRunnable)
        userTakeoverPolicy.reset()
        userTakeoverWasActive = false
        FloatingWindow.hideAttach(this, "助手已停止")
        HistoryLog.add("一键停止：后台定时检查已停止")
    }

    /** 兼容旧悬浮面板或旧进程调用。 */
    @Deprecated("Use startAssistantPilot")
    fun startSleepPilot() = startAssistantPilot()

    /**
     * 息屏挂机心跳。
     *
     * 这里有一个**必须存在**的自愈逻辑：整个挂机流程只在 QQ 处于前台时才推进，
     * 而以前通知监听在挂机期间还会按一次 HOME（keyevent 3），一次通知就能把 QQ 踢到后台，
     * 于是心跳从此再也不推进 —— 日志表现为"点了会话之后十几秒毫无动静 / 永远不回下一个人"，
     * 正是历史提交里反复出现、却一直当成心跳本身问题去修的那个现象。
     * 现在通知监听在挂机期间不再抢导航，这里再加一道"QQ 长时间不在前台就重新拉起"的保险。
     */
    private fun sleepPilotRun() {
        var keepRunning = true
        try {
            val cfg = config()
            if (!AssistantRuntime.running) {
                chatMonitor.finishSleepRound()
                sleepPilotRunning = false
                sleepPilotNotForegroundSince = 0L
                fakeOffMissingSince = 0L
                sleepPilotLastTickAt = 0L
                keepRunning = false
                FloatingWindow.hideAttach(this, "助手已停止")
                return
            }
            sleepPilotLastTickAt = System.currentTimeMillis()
            // 只有选择了息屏时，黑色遮罩才是运行必需品；亮屏组合不应被遮罩检查拦住。
            val now = sleepPilotLastTickAt
            if (isUserTakeoverActive()) {
                sleepPilotNotForegroundSince = 0L
                notePilotPaused("你正在操作手机，我先停手")
                return
            }
            val activeSettings = AssistantRuntime.settings ?: run {
                notePilotPaused("运行设置还没准备好，稍后重试")
                return
            }
            val activeDecision = AssistantRuntime.decision ?: run {
                notePilotPaused("运行计划还没准备好，稍后重试")
                return
            }
            if (activeSettings.keepScreenOff && !FakeScreenOffService.isAlive()) {
                if (fakeOffMissingSince == 0L) {
                    fakeOffMissingSince = now
                    HistoryLog.add("自动回复：没检测到假息屏（把屏幕调到最暗）的遮罩，等待恢复")
                } else if (now - fakeOffMissingSince >= FAKE_OFF_MISSING_GRACE_MS) {
                    // 服务可能是被系统直接杀掉的，来不及执行 onDestroy；补走一次亮度自恢复。
                    FakeScreenOff.recoverIfNeeded(this)
                    // 如果实例还活着但遮罩视图已被系统移除，主动 stopService 让它执行亮度恢复。
                    FakeScreenOff.cancel(this)
                    chatMonitor.finishSleepRound()
                    sleepPilotRunning = false
                    sleepPilotNotForegroundSince = 0L
                    fakeOffMissingSince = 0L
                    keepRunning = false
                    AchievementTracker.stopRun(this, cfg)
                    AssistantRuntime.stop()
                    FloatingWindow.hideAttach(this, "假息屏服务异常，助手已停止")
                    HistoryLog.add("一键启动：假息屏的遮罩没恢复，已停止助手；黑屏设置保留")
                    return
                }
                // 宽限期内暂停所有 QQ 导航与回复，避免遮罩消失后心跳又把 QQ 拉到前台。
                return
            } else {
                fakeOffMissingSince = 0L
            }
            // 总开关关闭时，连扫描和自动回切也暂停，纯手动改写不会被托管导航打断。
            if (!cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop) {
                chatMonitor.finishSleepRound()
                sleepPilotNotForegroundSince = 0L
                notePilotPaused(when {
                    cfg.emergencyStop -> "已紧急停止"
                    cfg.silentMode -> "演示模式开着（演示模式不会自动回复）"
                    else -> "自动回复总开关未开启"
                })
                return
            }
            if (isNodeProbeActive() || momentDraftRunner.blocksAutomation() || forwardRunner.blocksAutomation() || favoriteRunner.busy) return
            if (isQQForeground()) {
                sleepPilotNotForegroundSince = 0L
                relaunchFailures = 0
                // 以前这里把异常吞掉了：一跳出错 → 循环照样继续，但异常本身（以及它导致的
                // "什么都检测不到"）在日志里完全看不到。现在出错必留痕。
                runCatching { chatMonitor.sleepTick(this, cfg) }.onFailure { t ->
                    HistoryLog.add(
                        "自动回复：这一轮出错（后台定时检查继续）：${t.javaClass.simpleName}: ${t.message}"
                    )
                }
            } else {
                // 仅当前页+就地组合不应为了保活强行拉起 QQ。
                chatMonitor.interruptGroupRead()
                if (!activeDecision.pullQqToFront) {
                    notePilotPaused("本次设置没有选择需要自动回到 QQ 的触发方式")
                    return
                }
                val foreground = foregroundApplicationPackage()
                if (recoveryExit.consume(SystemClock.elapsedRealtime(), touchInteractionSerial, isUserTakeoverActive())) {
                    if (chatMonitor.reservePageRecoveryExitCorrection()) {
                        val ok = launchQQ()
                        HistoryLog.add("页面恢复：助手导航后 QQ 离开前台，纠正拉起一次（共用2次预算）；前台=$foreground；请求=$ok")
                    } else notePilotPaused("页面恢复预算已用完，未追加纠正拉起")
                    return
                }
                if (cfg.autoReturnQqHomeOnly && !isHomePackage(foreground)) {
                    // 离开 QQ 后用户进入了其他应用或助手自己的页面时，不抢前台。
                    // 回到桌面后重新开始等待，避免把在其他应用里消耗的时间算成桌面空闲时间。
                    sleepPilotNotForegroundSince = 0L
                    lastRelaunchAttemptAt = 0L
                    relaunchFailures = 0
                    if (lastRelaunchSuppressedPackage != foreground) {
                        lastRelaunchSuppressedPackage = foreground
                        HistoryLog.add("自动回复：桌面回切模式开着，暂停自动拉起 QQ")
                    }
                    return
                }
                lastRelaunchSuppressedPackage = ""
                // 只在 QQ 真在前台时才推进：否则会把自家设置页/别的界面当成 QQ 来扫
                val now = System.currentTimeMillis()
                if (sleepPilotNotForegroundSince == 0L) {
                    sleepPilotNotForegroundSince = now
                    // 【为什么专门记这一行】以前只记"QQ 不在前台"，用户完全无法判断到底是
                    // 锁屏了、被系统弹窗盖住了、还是 QQ 被系统杀了 —— 三种情况处理方式完全不同。
                    // 现在直接把"当前在最前面的是什么 + 有没有锁屏"写进日志。
                    HistoryLog.add("自动回复：QQ 不在前台 —— ${topWindowDesc()}")
                }
                // 退避：只在真正发起下一次拉起时增加失败次数（6→12→24 秒）。
                // 【实测 bug】以前只要 startActivity 没抛异常就记成功、退避清零 → 实测 QQ 被系统杀掉后
                // 正在冷启动（要好几十秒），结果每 6 秒重复"重新拉起"，**每次都在打断上一次的启动**：
                // 日志里连刷 6 条 `QQ 已 6 秒不在前台`，而 QQ 一直起不来。
                // 判据应该是"QQ 有没有真的回到前台"，不是"startActivity 有没有抛异常"。
                val wait = (SLEEP_RELAUNCH_MS shl relaunchFailures.coerceAtMost(4))
                    .coerceAtMost(SLEEP_RELAUNCH_MAX_MS)
                if (now - sleepPilotNotForegroundSince >= wait && now - lastRelaunchAttemptAt >= wait) {
                    val attempt = relaunchFailures + 1
                    if (lastRelaunchAttemptAt > 0L) {
                        relaunchFailures = (relaunchFailures + 1).coerceAtMost(4)
                    }
                    lastRelaunchAttemptAt = now
                    HistoryLog.add(
                        "自动回复：QQ 已经 ${(now - sleepPilotNotForegroundSince) / 1000} 秒不在前台，" +
                            "第 $attempt 次拉起 QQ（下次重试间隔 ${(SLEEP_RELAUNCH_MS shl relaunchFailures.coerceAtMost(4)).coerceAtMost(SLEEP_RELAUNCH_MAX_MS) / 1000} 秒）"
                    )
                    chatMonitor.requireMessageListAfterQqLaunch()
                    val ok = launchQQ()
                    if (!ok) relaunchFailures = (relaunchFailures + 1).coerceAtMost(6)
                }
            }
        } catch (t: Throwable) {
            // 【关键】绝不能让一次异常把整个心跳打死。以前没有任何兜底，
            // 只要任何一跳抛出异常（配置文件读取失败、节点访问异常…），心跳就永久停止，
            // 而 sleepPilotRunning 仍是 true，连重开挂机都启动不起来 ——
            // 表现就是"挂机突然完全没反应，日志里一行都没有"，这是历史提交反复修不掉的那个现象。
            val now = System.currentTimeMillis()
            if (now - lastPilotErrorLogAt >= 5000) {
                lastPilotErrorLogAt = now
                HistoryLog.add("自动回复：后台定时检查出错但已自动恢复：${t.javaClass.simpleName}: ${t.message}")
            }
        } finally {
            if (keepRunning) mainHandler.postDelayed(sleepPilotRunnable, SLEEP_PILOT_MS)
        }
    }

    /** 记录心跳为何暂时不执行，避免“启动成功但完全没动静”只能靠猜。 */
    private fun notePilotPaused(reason: String) {
        val now = System.currentTimeMillis()
        if (reason == lastPilotPauseReason && now - lastPilotPauseLogAt < 10_000L) return
        lastPilotPauseReason = reason
        lastPilotPauseLogAt = now
        HistoryLog.add("自动回复·已暂停：$reason")
    }

    /**
     * 把 QQ 拉到前台。按 QQ_PACKAGES 顺序找已安装的那个（普通版 → 国际版 → TIM → 轻聊版）。
     *
     * 两条路径：
     *  1. 常规：`getLaunchIntentForPackage`。**前提是 AndroidManifest 里声明了 `<queries>`** ——
     *     从 Android 11(targetSdk 30+) 起，未声明可见性的包一律查不到，装了 QQ 也返回 null。
     *     这正是"我确实装了 QQ，但它说找不到"的直接原因。
     *  2. 兜底：Shizuku 执行 `monkey -p <pkg> -c android.intent.category.LAUNCHER 1`。
     *     Shizuku 的 shell 是独立进程，**不受本应用的包可见性限制**，也不需要知道具体 Activity 名。
     *
     * 返回值只表示"常规路径是否已成功发起"；兜底是异步的，效果由心跳下一轮的前台判定体现。
     */
    fun launchQQForAssistantStartup(): Boolean {
        chatMonitor.requireMessageListAfterQqLaunch()
        return launchQQ()
    }

    fun launchQQ(): Boolean {
        if (isUserTakeoverActive()) return false
        markSelfAction()
        val pm = packageManager

        // ---- 路径 1：常规 ----
        var anyVisible = false
        for (p in QQ_PACKAGES) {
            val intent = runCatching { pm.getLaunchIntentForPackage(p) }.getOrNull() ?: continue
            anyVisible = true
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (runCatching { startActivity(intent) }.isSuccess) {
                if (lastLaunchedQqPkg != p) {
                    lastLaunchedQqPkg = p
                    HistoryLog.add("自动回复：已拉起 QQ")
                }
                return true
            }
        }
        if (anyVisible) {
            HistoryLog.add("自动回复：找到了 QQ 的启动入口，但打不开（可能被后台启动限制拦住）")
        }

        // ---- 路径 2：Shizuku 兜底 ----
        if (ShizukuBridge.hasShellPower()) {
            // 先探测设备上到底装了哪些 QQ 系包：Shizuku 的 shell 不受包可见性限制，
            // 这一步不仅能把 QQ 拉起来，还能直接暴露"用户装的是改版 QQ、包名不在我们列表里"的情况 ——
            // 日志里会给出真实包名，照着加进 QQ_PACKAGES 即可。
            ShizukuBridge.runShellAsync("pm list packages | grep -iE 'tencent|\\bqq'" ) { r ->
                val found = r.output.lines()
                    .map { it.removePrefix("package:").trim() }
                    .filter { it.isNotEmpty() }
                HistoryLog.add(
                    "自动回复：用 Shizuku 查设备上装了哪些 QQ（详细列表仅供开发者排查）：" +
                        if (found.isEmpty()) "没找到 QQ 相关的应用" else "\n  " + found.joinToString("\n  ")
                )
            }
            for (p in QQ_PACKAGES) {
                // 先确认这个包真的装了再 monkey，否则 monkey 对不存在的包也可能返回成功，日志会误导人
                ShizukuBridge.runShellAsync(
                    "pm list packages $p | grep -q . && monkey -p $p -c android.intent.category.LAUNCHER 1"
                ) { r ->
                    if (r.ok) HistoryLog.add("自动回复：已用 Shizuku 拉起 QQ")
                }
            }
            HistoryLog.add("自动回复：常规方式打不开 QQ，已交给 Shizuku 再试（结果见后面的日志）")
            return false
        }

        // ---- 两条都不行：给出可操作的原因，别只说"找不到" ----
        if (!warnedNoQqLaunch) {
            warnedNoQqLaunch = true
            HistoryLog.add(
                "⚠ 自动回复：找不到 QQ 的启动入口，请确认 QQ 已安装并能正常打开，" +
                    "Shizuku 也已用「通过无线调试」启动；" +
                    "如果还是不行，把这段排查信息发给开发者。" +
                    "\n" +
                    "：\n"
            )
        }
        return false
    }

    /** 诊断：列出每个候选包名在当前设备上是否可见/可启动（排查"装了却找不到"） */
    fun describeQqPackages(): String {
        val pm = packageManager
        return QQ_PACKAGES.joinToString("\n") { p ->
            val launchable = runCatching { pm.getLaunchIntentForPackage(p) }.getOrNull() != null
            val visible = runCatching { pm.getPackageInfo(p, 0) }.isSuccess
            "  · $p：可启动=$launchable 可见=$visible"
        }
    }

    enum class NavResult { TAPPED_MESSAGE_TAB, TAPPED_BACK, LAUNCHED_QQ, NO_SAFE_ACTION, FAILED, SCHEDULED }

    /** The result describes the requested action, never an unobserved page transition. */
    fun navigateToMessageList(
        allowGlobalBack: Boolean = false,
        recovery: Boolean = false,
        reselectMessageTab: Boolean = false
    ): NavResult {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val generation = AssistantRuntime.generation
            mainHandler.post {
                if (generation == AssistantRuntime.generation) navigateToMessageList(allowGlobalBack, recovery, reselectMessageTab)
            }
            return NavResult.SCHEDULED
        }
        val cfg = config()
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop ||
            isNodeProbeActive() || momentDraftRunner.blocksAutomation() || forwardRunner.blocksAutomation() || favoriteRunner.busy ||
            isUserTakeoverActive() || isReplyPending() ||
            com.miaomiao.assistant.core.AutoReplyEngine.isAiPending() ||
            (recovery && !canRecoverQqPage())) return NavResult.NO_SAFE_ACTION
        val root = currentRoot() ?: return NavResult.NO_SAFE_ACTION
        return try {
            val page = classifyPage(root)
            // Reselecting an already visible list can move its viewport.
            if (page == Page.LIST && !reselectMessageTab) return NavResult.NO_SAFE_ACTION
            val tab = if (page == Page.LIST || page == Page.NON_MESSAGE_TAB) findBottomTab(root, "消息") else null
            if (tab != null) {
                val ok = try {
                    markSelfAction()
                    tab.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } finally { tab.recycle() }
                HistoryLog.add("自动回复：底部「消息」点击${if (ok) "已请求，等待下轮确认页面" else "失败"}")
                if (ok) NavResult.TAPPED_MESSAGE_TAB else NavResult.FAILED
            } else {
                if (recovery) recoveryExit.arm(SystemClock.elapsedRealtime(), touchInteractionSerial)
                when {
                    clickBackArrow(root, allowClose = page == Page.PROFILE || page == Page.UNKNOWN, profileOnly = page == Page.PROFILE) -> {
                        HistoryLog.add("自动回复：页面=$page，已请求语义返回/关闭，等待下轮确认")
                        NavResult.TAPPED_BACK
                    }
                    allowGlobalBack && page == Page.ANNOUNCEMENT && performAutomationBack() -> NavResult.TAPPED_BACK
                    else -> {
                        if (recovery) recoveryExit.clear()
                        NavResult.NO_SAFE_ACTION
                    }
                }
            }
        } catch (t: Throwable) {
            recoveryExit.clear()
            HistoryLog.add("自动回复：返回列表出错：${t.message}")
            NavResult.FAILED
        } finally { root.recycle() }
    }

    fun launchQQForPageRecovery(): NavResult {
        val cfg = config()
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop ||
            !isQQForeground() || !canRecoverQqPage() || isNodeProbeActive() ||
            momentDraftRunner.blocksAutomation() || forwardRunner.blocksAutomation() || favoriteRunner.busy)
            return NavResult.NO_SAFE_ACTION
        return if (launchQQ()) NavResult.LAUNCHED_QQ else NavResult.FAILED
    }

    /**
     * 点会话页左上角的「返回」箭头（纯无障碍，不依赖 Shizuku）。
     * 只在屏幕顶部 15% 区域内找，避免误点正文里出现的"返回"字样。
     */
    fun clickBackArrow(root: AccessibilityNodeInfo, allowClose: Boolean = false, profileOnly: Boolean = false): Boolean {
        if (isUserTakeoverActive()) return false
        val topLimit = (windowHeight(root) * 0.15f).toInt().coerceAtLeast(1)
        val allowOccluded = FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(AccessibilityNodeInfo.obtain(root))
        var visited = 0
        try {
            while (q.isNotEmpty() && visited++ < 400) {
                val n = q.removeFirst()
                try {
                    val r = Rect().also { n.getBoundsInScreen(it) }
                    if ((n.isVisibleToUser || allowOccluded) && r.left >= 0 && r.right <= windowWidth(root) &&
                        r.top >= 0 && r.bottom <= topLimit && r.width() > 0 && r.height() > 0) {
                        val desc = n.contentDescription?.toString().orEmpty()
                        val id = n.viewIdResourceName.orEmpty()
                        val txt = n.text?.toString().orEmpty()
                        val looksBack = Regex("^返回(?:消息|会话)?(?:未读\\s*\\d+)?$").matches(desc) || desc.equals("back", true) ||
                            txt == "返回" || id.endsWith("/back") || id.contains("title_back") ||
                            allowClose && (desc in setOf("关闭", "关闭个人主页", "关闭侧边栏") || txt == "关闭")
                        if (looksBack && (!profileOnly || id == "$PKG_QQ:id/pp5")) {
                            var cur: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(n)
                            var depth = 0
                            try {
                                while (cur != null && depth++ < 3) {
                                    if (cur.isClickable) {
                                        if (isUserTakeoverActive()) return false
                                        markSelfAction()
                                        if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                                        break
                                    }
                                    val parent = cur.parent
                                    cur.recycle()
                                    cur = parent
                                }
                            } finally { cur?.recycle() }
                        }
                    }
                    for (i in 0 until n.childCount) n.getChild(i)?.let { q.addLast(it) }
                } finally { n.recycle() }
            }
        } finally { while (q.isNotEmpty()) q.removeFirst().recycle() }
        return false
    }

    /**
     * 在指定坐标注入一次**真实触摸**（dispatchGesture）。
     *
     * 为什么需要它：QQ 的会话行是全宽的可点 ViewGroup，`ACTION_CLICK` 会返回 true 却毫无反应
     * （自定义触摸处理，实测日志里就是「点击[策略0(行自身, ViewGroup#oah[0,765][1080,952]) → 已发出」
     * 之后界面一点不动）。真实触摸是唯一能点进去的手段，所以作为最后的兜底策略。
     *
     * 黑屏遮罩会吃掉触摸，所以注入前先让遮罩"不接触摸"，注入结束（或超时）立刻恢复。
     */
    fun tapPoint(x: Int, y: Int, tag: String): Boolean {
        if (isUserTakeoverActive()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            HistoryLog.add("自动回复：$tag 这台手机的安卓版本太老，不支持模拟触摸")
            return false
        }
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 50L))
            .build()
        markSelfAction()
        FakeScreenOffService.beginTouchPassthrough()
        val dispatched = runCatching {
            dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    markSelfAction()
                    FakeScreenOffService.endTouchPassthrough()
                }

                override fun onCancelled(g: GestureDescription?) {
                    markSelfAction()
                    FakeScreenOffService.endTouchPassthrough()
                }
            }, null)
        }.getOrDefault(false)
        if (!dispatched) {
            FakeScreenOffService.endTouchPassthrough()
            HistoryLog.add("自动回复：$tag 模拟触摸被系统拒绝（请重开一次无障碍服务）")
        }
        return dispatched
    }

    /**
     * 在指定区域注入一次真实纵向滑动。QQ 的消息列表在部分版本不响应
     * AccessibilityNodeInfo.ACTION_SCROLL_*，所以息屏挂机需要用真实手势兜底。
     */
    fun swipeList(startX: Int, startY: Int, endX: Int, endY: Int, tag: String): Boolean {
        if (isUserTakeoverActive()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            HistoryLog.add("自动回复：$tag 这台手机的安卓版本太老，不支持模拟滑动")
            return false
        }
        val path = Path().apply {
            moveTo(startX.toFloat(), startY.toFloat())
            lineTo(endX.toFloat(), endY.toFloat())
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 420L))
            .build()
        markSelfAction()
        FakeScreenOffService.beginTouchPassthrough()
        val dispatched = runCatching {
            dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    markSelfAction()
                    FakeScreenOffService.endTouchPassthrough()
                }

                override fun onCancelled(g: GestureDescription?) {
                    markSelfAction()
                    FakeScreenOffService.endTouchPassthrough()
                }
            }, null)
        }.getOrDefault(false)
        if (!dispatched) {
            FakeScreenOffService.endTouchPassthrough()
            HistoryLog.add("自动回复：$tag 模拟滑动被系统拒绝（请重开一次无障碍服务）")
        }
        return dispatched
    }

    /** 清掉消息列表顶部搜索框里的残留文字（旧版本误写入留下的），把 QQ 从"搜索态"拉回正常会话列表 */
    private fun clearSearchBoxIfAny(root: AccessibilityNodeInfo) {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(root)
        var visited = 0
        while (q.isNotEmpty() && visited < 400) {
            val n = q.removeFirst()
            visited++
            if (n.isEditable && isSearchBoxNode(n)) {
                val cur = n.text?.toString().orEmpty()
                // 「搜索」是搜索框自带的提示语（placeholder），不是"残留文字"。
                // 以前对它也清空 + 打日志，于是每次回列表都刷一行没用的日志。
                if (cur.isNotEmpty() && cur != "搜索" && cur != "搜索…") {
                    if (isUserTakeoverActive()) return
                    markSelfAction()
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    HistoryLog.add("自动回复：已清掉搜索框里残留的字「${cur.take(10)}」")
                }
                return
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { q.addLast(it) }
            }
        }
    }

    /** 找屏幕底部导航里指定文字的标签（text 或 contentDescription 命中 + 位于屏最下 20%），返回其最近可点击祖先 */
    private fun findBottomTab(root: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        // 用 windowHeight（root 边界不可信时退回屏幕高度）：以前这里 coerceAtLeast(1)，
        // root 边界拿到空值时 screenH=1，"屏最下 20%" 就退化成"任意位置"，顶栏标题「消息」也会被当成底部标签
        val screenH = windowHeight(root)
        val allowOccluded = FakeScreenOffService.isAlive() && isQQForeground() && isQQPackage(root.packageName?.toString())
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.addLast(AccessibilityNodeInfo.obtain(root))
        try {
            while (queue.isNotEmpty()) {
                val n = queue.removeFirst()
                try {
                    val t = n.text?.toString().orEmpty()
                    val d = n.contentDescription?.toString().orEmpty()
                    if ((n.isVisibleToUser || allowOccluded) && (t == label || d == label)) {
                        val r = Rect()
                        n.getBoundsInScreen(r)
                        if (r.width() > 0 && r.height() > 0 && r.top >= (screenH * 0.8f).toInt() && r.bottom <= screenH) {
                            // nearestClickable 会消费传入节点；单独交一份拷贝，保留本轮回收路径。
                            nearestClickable(AccessibilityNodeInfo.obtain(n))?.let { return it }
                        }
                    }
                    for (i in 0 until n.childCount) n.getChild(i)?.let { queue.addLast(it) }
                } finally {
                    n.recycle()
                }
            }
        } finally {
            while (queue.isNotEmpty()) queue.removeFirst().recycle()
        }
        return null
    }

    /** 沿父链上溯到最近的可点击节点；中间不可点击的节点逐级回收 */
    private fun nearestClickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable) return cur
            val p = cur.parent
            cur.recycle()
            cur = p
        }
        return null
    }

    private fun resetState() {
        processing = false
        lastSet = null
        lastWriteTime = 0L
        debounceHandler.removeCallbacks(debounceRunnable)
    }

    /** 供消息监听判断"这条消息是不是我们自己写/发的" */
    fun lastWrittenText(): String? = lastSet

    /** 最近几条真正发送成功的助手消息；列表预览可能只是这些文本的前缀。 */
    fun isRecentAssistantMessage(text: String, chatName: String? = null): Boolean =
        AssistantSentMessageCache.isLikelyAssistantMessage(text, chatName)

    fun recentAssistantMessages(chatName: String? = null, limit: Int = 8): List<String> =
        AssistantSentMessageCache.recent(chatName, limit)

    /**
     * 开始/结束"一次回复流程"（**含发送前的人为随机延迟**）。
     *
     * 为什么需要它：发送是异步的 —— `AutoReplyEngine.sendDelayed` 先随机延迟几秒，
     * 再让主线程去 `writeAndSend`。而挂机在决定回复后会立刻返回消息列表，
     * 等发送线程去找输入框时聊天页已经没了 → 「自动回复失败：找不到输入框」，回复直接丢掉。
     * 有了这个标记，挂机就知道"先别离开会话页"。
     */
    fun markReplyStart() {
        replyPendingSince = System.currentTimeMillis()
        replyPending = true
    }

    fun markReplyEnd() {
        replyPending = false
    }

    fun beginReplyBatch(runId: Long) {
        replyBatchRunId = runId
        replyBatchSince = System.currentTimeMillis()
    }

    fun endReplyBatch(runId: Long) {
        if (replyBatchRunId == runId) { replyBatchSince = 0L; replyBatchRunId = -1L }
    }

    /** 是否正在回复（发送）中；带超时兜底，避免任何异常路径把挂机永久卡在会话页 */
    fun isReplyPending(): Boolean {
        if (replyBatchSince > 0L) {
            if (replyBatchRunId == AssistantRuntime.generation && System.currentTimeMillis() - replyBatchSince <= REPLY_PENDING_MAX_MS)
                return true
            replyBatchSince = 0L
        }
        if (!replyPending) return false
        if (System.currentTimeMillis() - replyPendingSince > REPLY_PENDING_MAX_MS) {
            HistoryLog.add("自动回复：这次回复超过 ${REPLY_PENDING_MAX_MS / 1000} 秒还没结束，不再等")
            replyPending = false
            return false
        }
        return true
    }

    override fun onInterrupt() {
        Log.d(TAG, "interrupted")
    }

    override fun onDestroy() {
        momentDraftRunner.cancel("无障碍服务断开，保留现场")
        forwardRunner.cancel("无障碍服务断开，保留现场")
        favoriteRunner.cancel()
        visualForwardMenu.reset()
        // 服务被系统回收后可能马上重连；保留 AssistantRuntime.running，让 onServiceConnected
        // 重新接回心跳。用户主动停止时由 stopAssistantPilot() 清理运行态。
        sleepPilotRunning = false
        mainHandler.removeCallbacks(sleepPilotRunnable)
        stopMischiefMonitor()
        cancelContentRefresh()
        debounceHandler.removeCallbacks(sendBallRefreshRunnable)
        debounceHandler.removeCallbacks(debounceRunnable)
        debounceHandler.removeCallbacks(takeoverRefreshRunnable)
        FloatingWindow.hide(this)
        runCatching { getSystemService(NotificationManager::class.java).cancel(1001) }
        super.onDestroy()
        if (instance === this) instance = null
    }
}
