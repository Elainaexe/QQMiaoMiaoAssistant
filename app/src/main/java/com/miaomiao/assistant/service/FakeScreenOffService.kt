package com.miaomiao.assistant.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.annotation.SuppressLint
import android.os.PowerManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AssistantRuntime
import com.miaomiao.assistant.core.AchievementTracker
import com.miaomiao.assistant.core.FakeScreenOff
import com.miaomiao.assistant.core.ShizukuBridge
import com.miaomiao.assistant.util.HistoryLog

/**
 * 假息屏服务：前台服务 + 全屏黑罩 + 亮度压 0 组合出「真前台、假熄屏」。
 *
 * 流程：拉起后先 3 秒倒计时（黑罩上显示数字，轻触可退出）→ 真正把亮度压到 0 →
 * 到点自动恢复亮度并收起。亮度控制走 Shizuku（shell 权限）；缺少权限时拒绝启动。
 *
 * 安全出口（任一条都能立即恢复）：轻触屏幕 / 下拉通知点「退出」/ 到期自动恢复。
 */
class FakeScreenOffService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var overlay: TextView? = null

    /** 遮罩的布局参数（改触摸穿透时要 updateViewLayout，必须留着） */
    private var overlayLp: WindowManager.LayoutParams? = null

    /** 触摸穿透的自动恢复任务：**无论如何**都会把遮罩恢复成"吃掉触摸"，避免穿透状态卡住 */
    private var passthroughReset: Runnable? = null

    /** 进入时的原始亮度 / 模式，退出时恢复用 */
    private var originalBrightness = ""
    private var originalMode = ""

    /** 是否已经把亮度压到 0（用于幂等恢复） */
    private var darkened = false

    /** 亮度恢复已尝试次数（失败要重试，成功才清「待恢复」标记） */
    private var restoreAttempts = 0

    /** 倒计时/加黑流程是否已启动（防止重复 onStartCommand 把已压黑的亮度当成原亮度） */
    private var started = false

    /** 结束后是否自动锁屏（来自 intent 或配置） */
    private var autoLockOnFinish = false

    /** 持续性息屏挂机：压黑后不自动结束，持续到手动退出 */
    private var persistent = false

    /** 息屏挂机：点一下屏幕只锁定（吃掉触摸，不会误退出），必须长按 3 秒才解除退出 */
    private var tapLock = false

    /** 黑屏是否已进入锁定态 */
    private var locked = false

    /** 防止把用户主动退出误判成服务异常停止。 */
    private var exitRequested = false

    /** 长按解除的计时任务 */
    private var holdRunnable: Runnable? = null

    /** 长按开始时间：系统/遮罩产生 ACTION_CANCEL 时仍可把剩余时间计完。 */
    private var holdStartedAt = 0L

    /** 压黑期间持有部分唤醒锁，防止黑屏后 Doze 把定时任务（跳转/回复/回主页）冻结 */
    private var wakeLock: PowerManager.WakeLock? = null

    /** 实体电源键/锁屏补救：假息屏期间一旦屏幕熄灭，立即退出并恢复亮度，避免亮屏后仍是黑屏 */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                HistoryLog.add("假息屏：检测到锁屏或按了电源键，已取消假息屏并恢复亮度")
                exit()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        live = this
        com.miaomiao.assistant.pet.PetService.visibilityChanged()
        exitRequested = false
        FakeScreenOff.recoverIfNeeded(this)   // 先自愈上次因进程被杀残留的压黑，再开始本服务
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            }
        }
        createChannel()
        startAsForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXIT) {
            exitRequested = true
            exit()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY   // 已在运行，忽略重复启动（避免读错亮度）
        started = true
        val sec = (intent?.getIntExtra(EXTRA_SECONDS, 30) ?: 30).coerceIn(1, 600)
        autoLockOnFinish = if (intent != null && intent.hasExtra(EXTRA_AUTO_LOCK))
            intent.getBooleanExtra(EXTRA_AUTO_LOCK, false)
        else
            AppConfig(this).autoLockAfterFakeOff
        persistent = intent?.getBooleanExtra(EXTRA_PERSISTENT, false) ?: false
        tapLock = if (intent != null && intent.hasExtra(EXTRA_TAP_LOCK))
            intent.getBooleanExtra(EXTRA_TAP_LOCK, false)
        else
            AppConfig(this).sleepTapLock
        if (!Settings.canDrawOverlays(this)) {
            HistoryLog.add("假息屏失败：没有悬浮窗权限")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!ShizukuBridge.hasShellPower()) {
            HistoryLog.add("假息屏失败：Shizuku 未启动或未授权 shell 权限，已停止本次运行")
            stopSelf()
            return START_NOT_STICKY
        }
        // 先记住当前亮度（在倒计时窗口内异步完成即可）
        ShizukuBridge.runShellAsync(
            "settings get system screen_brightness; settings get system screen_brightness_mode"
        ) { r ->
            if (r.ok) {
                val lines = r.output.lines()
                if (lines.isNotEmpty()) originalBrightness = lines[0].trim()
                if (lines.size > 1) originalMode = lines[1].trim()
                HistoryLog.add("假息屏：已记下原来的亮度 ${originalBrightness.orEmpty()} 和模式 ${originalMode.orEmpty()}")
            }
        }
        beginCountdown(sec)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // 持续挂机依赖这个服务持有黑色遮罩。如果系统/OEM 单独杀掉服务，
        // 无障碍服务仍可能继续运行并把 QQ 拉到前台，造成“屏幕亮了但按钮还显示退出挂机”。
        // 运行态和“下次是否息屏”的配置分开。遮罩异常结束只停止本次助手，保留用户选择。
        if (persistent && AssistantRuntime.settings?.keepScreenOff == true && !exitRequested) {
            AchievementTracker.stopRun(this, AppConfig(this))
            AssistantRuntime.stop()
            QQAccessibilityService.instance?.stopAssistantPilot()
            HistoryLog.add("假息屏：遮罩服务意外结束，已停止这次助手；黑屏设置保留")
        }
        if (live === this) live = null
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenOffReceiver) }
        restoreBrightness()
        hideOverlay()
        com.miaomiao.assistant.pet.PetService.visibilityChanged()
        releaseWakeLock()
        super.onDestroy()
    }

    // ---- 倒计时与加黑 ----

    private fun beginCountdown(sec: Int) {
        showOverlay("3 秒后进入假息屏（把屏幕调到最暗）· 轻触退出")
        if (overlay == null) {
            // 没有实际遮罩就不能进入挂机流程；onDestroy 会同步清除持久化的挂机开关。
            stopSelf()
            return
        }
        HistoryLog.add("假息屏：开始 3 秒倒计时（黑屏 ${sec} 秒）")
        handler.postDelayed({ setCountdown(2, sec) }, 1000L)
    }

    private fun setCountdown(remaining: Int, sec: Int) {
        val ov = overlay ?: return   // 已被退出则不再继续
        if (remaining <= 0) {
            ov.text = ""
            darken(sec)
        } else {
            ov.text = "$remaining 秒后进入假息屏（把屏幕调到最暗）· 轻触退出"
            handler.postDelayed({ setCountdown(remaining - 1, sec) }, 1000L)
        }
    }

    private fun darken(sec: Int) {
        if (darkened) return
        if (!ShizukuBridge.hasShellPower()) {
            HistoryLog.add("假息屏：倒计时期间 Shizuku 权限失效，取消本次假息屏")
            exit()
            return
        }
        darkened = true
        acquireWakeLock()
        // 落盘原亮度/模式并打「待恢复」标记：即使进程随后被杀，下次启动也能自恢复
        val c = AppConfig(this)
        c.fakeOffOrigBrightness = originalBrightness.ifBlank { "128" }
        c.fakeOffOrigMode = originalMode.ifBlank { "0" }
        c.fakeOffNeedsRestore = true
        c.fakeOffNeedsRestoreAt = System.currentTimeMillis()
        c.fakeOffRestoreNoticeAt = 0L
        ShizukuBridge.runShellAsync(
            "settings put system screen_brightness_mode 0; settings put system screen_brightness 0; settings put global policy_control immersive.full=*"
        ) { r ->
            HistoryLog.add("假息屏：亮度已调到最暗并全屏沉浸（${if (r.ok) "成功" else r.output}）")
        }
        if (persistent) {
            overlay?.setTextColor(Color.GRAY)
            if (tapLock) {
                overlay?.text = "黑屏自动回复中 · 长按 3 秒退出"
                HistoryLog.add("黑屏自动回复：已进入持续假息屏（屏幕最暗），点屏幕只锁定，长按 3 秒退出")
            } else {
                overlay?.text = "黑屏自动回复中 · 点我退出"
                HistoryLog.add("黑屏自动回复：已进入持续假息屏（屏幕最暗），点屏幕或通知可退出")
            }
        } else {
            handler.postDelayed({ finishDark() }, sec * 1000L)
        }
    }

    private fun finishDark() {
        if (autoLockOnFinish) {
            // 屏幕还在黑屏状态，先锁屏（电源键），避免亮度恢复瞬间闪一下
            ShizukuBridge.runShellAsync("input keyevent 26") { r ->
                HistoryLog.add("假息屏：黑屏结束，接下来会自动锁屏（${if (r.ok) "成功" else r.output}）")
            }
            handler.postDelayed({ exit() }, 600L)
        } else {
            exit()
        }
    }

    private fun restoreBrightness() {
        if (!darkened) return
        darkened = false
        releaseWakeLock()
        restoreAttempts = 0
        val b = originalBrightness.ifBlank { "128" }
        val m = originalMode.ifBlank { "0" }
        // 「待恢复」标记必须落盘，且只有命令真正成功才允许清掉。
        // 原来是无条件先清标记再异步恢复：Shizuku 没通过「无线调试」启动时 runShell 会直接失败，
        // 于是亮度停在 0，而 BootReceiver / 冷启动两条自愈路径看到标记已是 false 就再也不重试 —— 屏幕永久黑。
        AppConfig(this).apply {
            fakeOffOrigBrightness = b
            fakeOffOrigMode = m
            fakeOffNeedsRestore = true
            fakeOffNeedsRestoreAt = System.currentTimeMillis()
            fakeOffRestoreNoticeAt = 0L
        }
        applyRestore(b, m)
    }

    /** 下发恢复命令；失败则保留「待恢复」标记并有限重试，成功后才清标记 */
    private fun applyRestore(b: String, m: String) {
        ShizukuBridge.runShellAsync(
            "settings put system screen_brightness $b; settings put system screen_brightness_mode $m; settings put global policy_control null"
        ) { r ->
            if (r.ok) {
                restoreAttempts = 0
                AppConfig(this).apply {
                    fakeOffNeedsRestore = false
                    fakeOffNeedsRestoreAt = 0L
                    fakeOffRestoreNoticeAt = 0L
                }
                HistoryLog.add("假息屏：亮度已恢复 $b，已退出全屏沉浸（成功）")
            } else {
                restoreAttempts++
                if (restoreAttempts < MAX_RESTORE_TRIES) {
                    HistoryLog.add(
                        "假息屏：亮度没恢复（${r.output}），${RESTORE_RETRY_MS / 1000} 秒后重试" +
                            "（第 ${restoreAttempts + 1}/$MAX_RESTORE_TRIES 次）"
                    )
                    handler.postDelayed({ applyRestore(b, m) }, RESTORE_RETRY_MS)
                } else {
                    HistoryLog.add(
                        "⚠ 假息屏：亮度连续 $MAX_RESTORE_TRIES 次都没恢复（${r.output}）——" +
                            "已记下「待恢复」，下次开机或重新打开 App 会自动补恢复；也可以先让 Shizuku 生效"
                    )
                }
            }
        }
    }

    private fun exit() {
        exitRequested = true
        started = false
        if (persistent) {
            // 手动退出只停止本次运行，不清掉下次启动时是否息屏的选择。
            AchievementTracker.stopRun(this, AppConfig(this))
            AssistantRuntime.stop()
            QQAccessibilityService.instance?.stopAssistantPilot()
            persistent = false
        }
        restoreBrightness()
        hideOverlay()
        stopSelf()
    }

    // ---- 遮罩 ----

    private fun showOverlay(txt: String) {
        if (overlay != null) {
            overlay?.text = txt
            return
        }
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val v = TextView(this).apply {
            setBackgroundColor(Color.BLACK)
            setTextColor(Color.DKGRAY)
            textSize = 16f
            gravity = Gravity.CENTER
            isClickable = true
            text = txt
            // 触摸全部自己处理：没开 tapLock 时轻触即退出；开了则点屏只锁定、长按 3 秒才退出
            setOnTouchListener { _, ev -> onOverlayTouch(ev) }
        }
        @Suppress("DEPRECATION")
        val overlayType = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, // 压黑期间保持屏幕常亮，防止睡眠超时提前结束/挂机掉线
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }
        runCatching { wm.addView(v, lp) }.onSuccess {
            overlay = v
            overlayLp = lp
        }.onFailure { t ->
            HistoryLog.add("假息屏：黑色遮罩建不出来（${t.javaClass.simpleName}：${t.message}）")
        }
    }

    /**
     * 临时让遮罩"不接触摸"（加 FLAG_NOT_TOUCHABLE），好让无障碍服务用 dispatchGesture
     * 注入的真实触摸能落到下面的 QQ 上 —— 否则触摸会被我们这层黑遮罩自己吃掉。
     *
     * 安全设计：无论调用方后续是否回调，[AUTO_RESTORE_MS] 后一定自动恢复，
     * 保证不会出现"黑屏遮罩失效、肉眼看到 QQ"的状态卡住。
     */
    private fun setTouchPassthrough(on: Boolean) {
        val v = overlay ?: return
        val lp = overlayLp ?: return
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        lp.flags = if (on) {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        runCatching { wm.updateViewLayout(v, lp) }
    }

    /** 触摸穿透的自动恢复 */
    private fun schedulePassthroughRestore() {
        passthroughReset?.let { handler.removeCallbacks(it) }
        val r = Runnable { setTouchPassthrough(false) }
        passthroughReset = r
        handler.postDelayed(r, AUTO_RESTORE_MS)
    }

    /** 锁定态只在「息屏挂机 + 已压黑 + 开了点屏锁定」时生效；倒计时阶段轻触照样能取消 */
    private fun lockActive(): Boolean = tapLock && persistent && darkened

    /** 黑屏遮罩的触摸：拦截掉一切，避免误触退出或漏到下面的 QQ */
    private fun onOverlayTouch(ev: MotionEvent): Boolean {
        if (!lockActive()) {
            if (ev.actionMasked == MotionEvent.ACTION_UP) exit()
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> startHold()
            MotionEvent.ACTION_UP -> cancelHold(fromCancel = false)
            // 系统面板、窗口焦点变化或轻微触摸竞争可能发 ACTION_CANCEL。不要在这里
            // 直接取消计时，否则用户明明按住了 3 秒却永远退不出去。
            MotionEvent.ACTION_CANCEL -> cancelHold(fromCancel = true)
        }
        return true
    }

    /** 按下开始计时：够 3 秒就解除锁定并退出挂机 */
    private fun startHold() {
        if (holdRunnable != null) return
        if (!locked) {
            locked = true
            HistoryLog.add("黑屏自动回复：黑屏已锁定，点一下没用；长按 3 秒退出")
        }
        holdStartedAt = SystemClock.uptimeMillis()
        val r = Runnable {
            holdRunnable = null
            holdStartedAt = 0L
            HistoryLog.add("黑屏自动回复：长按满 3 秒，已退出")
            exit()
        }
        holdRunnable = r
        handler.postDelayed(r, HOLD_RELEASE_MS)
    }

    private fun cancelHold(fromCancel: Boolean) {
        val r = holdRunnable ?: return
        val elapsed = (SystemClock.uptimeMillis() - holdStartedAt).coerceAtLeast(0L)
        if (elapsed >= HOLD_RELEASE_MS) {
            handler.removeCallbacks(r)
            holdRunnable = null
            holdStartedAt = 0L
            HistoryLog.add("黑屏自动回复：长按满 3 秒，已退出")
            exit()
            return
        }
        if (fromCancel) {
            // ACTION_CANCEL 后继续等待剩余时间；此时通常已经失去触摸焦点，反而更需要
            // 计时器成为唯一的退出通道。ACTION_UP 仍会取消普通短按。
            handler.removeCallbacks(r)
            handler.postDelayed(r, HOLD_RELEASE_MS - elapsed)
            return
        }
        handler.removeCallbacks(r)
        holdRunnable = null
        holdStartedAt = 0L
    }

    private fun hideOverlay() {
        passthroughReset?.let { handler.removeCallbacks(it) }
        passthroughReset = null
        holdRunnable?.let { handler.removeCallbacks(it) }
        holdRunnable = null
        holdStartedAt = 0L
        overlay?.let {
            runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        }
        overlay = null
        overlayLp = null
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Miaomiao:fakeoff").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (t: Throwable) {
            HistoryLog.add("假息屏：保持运行失败（${t.javaClass.simpleName}）")
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {
        }
        wakeLock = null
    }

    // ---- 前台通知 ----

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "假息屏（屏幕最暗）", NotificationManager.IMPORTANCE_LOW)
                )
        }
    }

    private fun startAsForeground() {
        val exitPi = PendingIntent.getService(
            this, 1,
            Intent(this, FakeScreenOffService::class.java).setAction(ACTION_EXIT),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val n = builder
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("假息屏（屏幕最暗）进行中")
            .setContentText("点这里退出 · 黑屏自动回复时长按 3 秒也能退出")
            .setContentIntent(exitPi)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (t: Throwable) {
            HistoryLog.add("假息屏：前台通知启动出错（${t.javaClass.simpleName}：${t.message}）")
            // 兜底：老式 2 参数再试一次（老系统 / 未声明类型）
            try {
                @Suppress("DEPRECATION")
                startForeground(NOTIF_ID, n)
            } catch (t2: Throwable) {
                HistoryLog.add("假息屏：前台通知还是启动不了（${t2.javaClass.simpleName}：${t2.message}）")
            }
        }
    }

    companion object {
        const val EXTRA_SECONDS = "seconds"
        const val EXTRA_AUTO_LOCK = "auto_lock"
        const val EXTRA_PERSISTENT = "persistent"
        const val EXTRA_TAP_LOCK = "tap_lock"

        /** 长按多久解除黑屏锁定（毫秒） */
        const val HOLD_RELEASE_MS = 3000L

        /** 亮度恢复最多尝试几次（含首次），仍是失败就保留「待恢复」标记交给开机/冷启动自愈 */
        const val MAX_RESTORE_TRIES = 3

        /** 两次亮度恢复尝试之间的间隔（毫秒） */
        const val RESTORE_RETRY_MS = 2000L

        /** 触摸穿透的兜底自动恢复时间：不管调用方有没有回调，到点一定恢复（毫秒） */
        const val AUTO_RESTORE_MS = 800L

        /** 当前存活的实例（只有它才持有遮罩视图，能改触摸穿透） */
        @Volatile
        private var live: FakeScreenOffService? = null

        /**
         * 让黑屏遮罩临时"不接触摸"，好让 dispatchGesture 注入的真实触摸落到 QQ 上。
         * 遮罩不存在（没在假息屏）时什么都不做 —— 这种触摸本来就是通的。
         */
        fun beginTouchPassthrough() {
            val s = live ?: return
            val enable = {
                s.setTouchPassthrough(true)
                s.schedulePassthroughRestore()
            }
            if (Looper.myLooper() == Looper.getMainLooper()) enable() else s.handler.post(enable)
        }

        /** 手势注入结束后立刻恢复遮罩吃掉触摸（比等 AUTO_RESTORE_MS 更及时） */
        fun endTouchPassthrough() {
            val s = live ?: return
            val disable = {
                s.passthroughReset?.let { s.handler.removeCallbacks(it) }
                s.passthroughReset = null
                s.setTouchPassthrough(false)
            }
            if (Looper.myLooper() == Looper.getMainLooper()) disable() else s.handler.post(disable)
        }

        /** 是否仍有黑屏服务实例持有遮罩。用于挂机心跳检测服务/遮罩被系统单独回收。 */
        fun isAlive(): Boolean = live?.overlay?.isAttachedToWindow == true

        /** 服务实例仍在运行（倒计时或遮罩创建中的短窗口也算运行）。 */
        fun isRunning(): Boolean = live != null
        const val ACTION_EXIT = "com.miaomiao.assistant.action.EXIT_FAKE_OFF"
        private const val CHANNEL_ID = "miaomiao_fakeoff"
        private const val NOTIF_ID = 1002
    }
}
