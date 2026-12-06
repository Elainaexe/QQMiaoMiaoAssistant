package com.miaomiao.assistant.pet

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Process
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.VelocityTracker
import android.view.Choreographer
import android.widget.FrameLayout
import android.widget.TextView
import android.graphics.Color
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.miaomiao.assistant.service.FakeScreenOffService
import com.miaomiao.assistant.ui.dp
import com.miaomiao.assistant.util.HistoryLog
import kotlin.math.abs
import kotlin.random.Random

/** User-started local pet. It never arms QQ replies, restarts on boot, or contacts an AI service. */
class PetService : Service() {
    // This thread owns the complete overlay ViewRoot: input, vsync, player callbacks and teardown.
    // QQ accessibility Binder scans must not block pet gestures or animation transitions.
    private val windowThread = HandlerThread("pet-window", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val windowHandler = Handler(windowThread.looper)
    private lateinit var wm: WindowManager
    private var pet: PetAnimationView? = null
    private var container: FrameLayout? = null
    private var hud: TextView? = null
    private var velocity: VelocityTracker? = null
    private var lastMoveAt = 0L
    private var scoredGrab = false
    private var flight: PetPhysics.State? = null
    private var previousFrame = 0L
    private var lastImpactAt = 0L
    private var scoreUntil = 0L
    private var totalScore = 0L
    private var lastGain = 0
    private val framePolicy = PetFramePolicy()
    private var lastWindowX = Int.MIN_VALUE
    private var lastWindowY = Int.MIN_VALUE
    private var lastWindowWidth = 0
    private var lastWindowHeight = 0
    private var screenBounds = Point()
    private val density: Float get() = resources.displayMetrics.density
    private val hideScore = Runnable { if (flight == null) hud?.visibility = View.INVISIBLE }
    private val motionFrame = object : Choreographer.FrameCallback {
        override fun doFrame(time: Long) {
            val state = flight ?: return
            if (finishing || screenHidden || dragging) { stopFlight(); return }
            val bounds = screenBounds
            val delta = if (previousFrame == 0L) 1f / 60f else (time - previousFrame) / 1_000_000_000f
            previousFrame = time
            val step = PetPhysics.step(state, delta,
                (bounds.x - layout.width).coerceAtLeast(0) / density,
                (bounds.y - layout.height).coerceAtLeast(0) / density)
            flight = step.state
            layout.x = (step.state.x * density).toInt(); layout.y = (step.state.y * density).toInt()
            updatePosition()
            if (finishing) return
            updateHud(step.state.speed)
            if (step.impact >= 400 && !current.startsWith("碰撞回应-") && SystemClock.uptimeMillis() - lastImpactAt >= 400) {
                lastImpactAt = SystemClock.uptimeMillis()
                val impacts = animations.keys.filter { it.startsWith("碰撞回应-") }
                if (impacts.isNotEmpty()) play(PetPolicy.choose(impacts, current, Random::nextInt))
            }
            if (step.resting) { stopFlight(); savePosition(); idle() }
            else if (!finishing && flight != null) Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private lateinit var layout: WindowManager.LayoutParams
    private var animations = emptyMap<String, PetAssets.Animation>()
    @Volatile private var sleeping = false
    @Volatile private var current = PetPolicy.IDLE
    private var screenHidden = false
    private var receiverRegistered = false
    @Volatile private var finishing = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private val preferences by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { refreshVisibility() }
    }
    private val visibilityTick = object : Runnable {
        override fun run() {
            if (finishing) return
            if (!Settings.canDrawOverlays(this@PetService)) { finish("悬浮窗权限已关闭，宠物已停止"); return }
            refreshVisibility()
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "大肥鱼宠物", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null); enableVibration(false)
            })
    }

    @android.annotation.SuppressLint("RtlHardcoded") // Saved positions and drag deltas use physical left/top coordinates in every locale.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START) {
            windowHandler.post { if (!finishing) finish(if (intent?.action == STOP) "已停止" else "未启动") }
            return START_NOT_STICKY
        }
        // Meet the foreground-service deadline on the lifecycle thread before loading any assets.
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIFICATION, notification())
            windowHandler.post { if (!finishing && pet == null) createOverlay() }
        } catch (_: Exception) {
            windowHandler.post { if (!finishing) finish("系统未允许启动，请返回宠物设置重试") }
        }
        return START_NOT_STICKY
    }

    @android.annotation.SuppressLint("RtlHardcoded")
    private fun createOverlay() {
        try {
            if (!Settings.canDrawOverlays(this)) { finish("请先开启悬浮窗权限"); return }
            animations = PetAssets.catalog(this).associateBy { it.name }
            require(PetPolicy.IDLE in animations && PetPolicy.SLEEP_LOOP in animations)
            screenBounds = screenSize()
            val width = petWidth()
            @Suppress("DEPRECATION")
            val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else WindowManager.LayoutParams.TYPE_PHONE
            layout = WindowManager.LayoutParams(width, width * 9 / 16 + dp(36), type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = preferences.getInt("x", 0)
                y = preferences.getInt("y", dp(220))
                title = "大肥鱼宠物"
            }
            val view = PetAnimationView(this)
            pet = view
            view.failed = { failure ->
                if (failure == PetAnimationView.Failure.RENDERER) finish("透明动画渲染失败，宠物已停止，请重新启动")
                else if (current == PetPolicy.IDLE) finish("待机动画无法读取，宠物已停止，请更新应用")
                else {
                    HistoryLog.add("宠物动画无法读取，已回到待机")
                    animations = animations - current
                    sleeping = false
                    play(PetPolicy.IDLE, true)
                }
            }
            val root = FrameLayout(this)
            container = root
            root.addView(view, FrameLayout.LayoutParams(width, width * 9 / 16))
            hud = TextView(this).apply {
                textSize = 12f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                setBackgroundColor(0xCC263238.toInt()); visibility = View.INVISIBLE
                // A rapidly changing score is not a chat/window change for the reply scanner.
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { root.addView(it, FrameLayout.LayoutParams(-1, dp(36), Gravity.BOTTOM)) }
            view.setOnClickListener {
                if (!scoredGrab) { if (sleeping) sleep(false) else play(PetPolicy.choose(PetPolicy.clicks, current, Random::nextInt)) }
            }
            view.setOnLongClickListener {
                dragging = true; sleeping = false
                view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                play(PetPolicy.DRAG, true)
                true
            }
            view.pointer = { event ->
                val wasDraggingAtEvent = dragging
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val speed = flight?.speed ?: 0f
                        val points = PetPhysics.score(speed, layout.width / density)
                        scoredGrab = points > 0
                        if (scoredGrab) {
                            lastGain = points
                            totalScore += points
                            scoreUntil = SystemClock.uptimeMillis() + 2200L
                            hud?.text = getString(com.miaomiao.assistant.R.string.pet_score_hit, points, totalScore, speed.toInt())
                            hud?.visibility = View.VISIBLE
                        }
                        stopFlight()
                        velocity?.recycle(); velocity = VelocityTracker.obtain()
                        trackVelocity(event)
                        downX = event.rawX; downY = event.rawY
                        startX = layout.x; startY = layout.y; dragging = false
                        lastMoveAt = event.eventTime
                    }
                    MotionEvent.ACTION_MOVE -> {
                        trackVelocity(event)
                        val dx = event.rawX - downX; val dy = event.rawY - downY
                        if (!dragging && (abs(dx) > dp(6) || abs(dy) > dp(6))) {
                            dragging = true; sleeping = false
                            play(PetPolicy.DRAG, true)
                        }
                        if (dragging) {
                            layout.x = startX + dx.toInt(); layout.y = startY + dy.toInt()
                            updatePosition()
                            lastMoveAt = event.eventTime
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasDragging = dragging
                        if (wasDragging) {
                            trackVelocity(event)
                            velocity?.computeCurrentVelocity(1000)
                            val thrown = if (event.actionMasked == MotionEvent.ACTION_UP && event.eventTime - lastMoveAt < 150L)
                                PetPhysics.release(layout.x / density, layout.y / density,
                                    (velocity?.xVelocity ?: 0f) / density, (velocity?.yVelocity ?: 0f) / density) else null
                            savePosition()
                            if (thrown != null) startFlight(thrown) else { if (sleeping) play(PetPolicy.SLEEP_LOOP, true) else idle() }
                        }
                        velocity?.recycle(); velocity = null
                        // Return the old drag state to suppress the synthetic click after releasing.
                        dragging = false
                    }
                }
                // UP needs to remember movement even though the next gesture is already reset.
                if (event.actionMasked == MotionEvent.ACTION_UP) wasDraggingAtEvent else dragging
            }
            boundPosition()
            wm.addView(root, layout)
            rememberWindowBounds()
            live = this
            status = "运行中 · 抓住甩动，碰边反弹；飞行时点击身体计分；通知可管理"
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screen, filter, null, windowHandler, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
            refreshVisibility()
            idle()
        } catch (error: Exception) {
            HistoryLog.add("宠物启动失败：${error.javaClass.simpleName}")
            finish("宠物启动失败，请检查悬浮窗权限后重试")
        }
    }

    private fun idle() {
        if (finishing) return
        val pool = if (preferences.getBoolean("random", true)) PetPolicy.idlePool.filter { it in animations } else listOf(PetPolicy.IDLE)
        play(PetPolicy.choose(pool, current, Random::nextInt))
    }

    private fun play(name: String, repeat: Boolean = false, ended: (() -> Unit)? = null) {
        if (finishing) return
        if (name !in animations) sleeping = false
        val animation = animations[name] ?: animations[PetPolicy.IDLE] ?: return
        current = animation.name
        pet?.play(animation, repeat, ended ?: { if (sleeping) play(PetPolicy.SLEEP_LOOP, true) else idle() })
    }

    private fun sleep(value: Boolean) {
        stopFlight()
        sleeping = value
        play(if (value) PetPolicy.SLEEP_START else PetPolicy.WAKE, ended = {
            if (sleeping) play(PetPolicy.SLEEP_LOOP, true) else idle()
        })
    }

    fun select(name: String) {
        if (finishing || pet == null) return
        stopFlight()
        if (name !in animations) return
        when (name) {
            PetPolicy.SLEEP_START, PetPolicy.SLEEP_LOOP -> sleep(true)
            else -> { sleeping = false; play(name) }
        }
    }

    fun resize(size: Int) {
        if (finishing || pet == null) return
        stopFlight()
        screenBounds = screenSize()
        preferences.edit().putInt("size", PetPolicy.size(size)).apply()
        layout.width = petWidth(); layout.height = layout.width * 9 / 16 + dp(36)
        pet?.layoutParams = FrameLayout.LayoutParams(layout.width, layout.width * 9 / 16)
        updatePosition()
        savePosition()
    }

    private fun startFlight(state: PetPhysics.State) {
        stopFlight()
        flight = state; previousFrame = 0L
        Choreographer.getInstance().postFrameCallback(motionFrame)
    }

    private fun trackVelocity(event: MotionEvent) {
        // Local coordinates move with the overlay; estimate velocity in screen coordinates.
        val sample = MotionEvent.obtain(event)
        sample.offsetLocation(event.rawX - event.x, event.rawY - event.y)
        velocity?.addMovement(sample)
        sample.recycle()
    }

    private fun stopFlight() {
        flight = null; previousFrame = 0L
        Choreographer.getInstance().removeFrameCallback(motionFrame)
        windowHandler.removeCallbacks(hideScore)
        if (!finishing) windowHandler.postDelayed(hideScore, 2200L)
    }

    private fun updateHud(speed: Float) {
        if (!framePolicy.updateHud(SystemClock.uptimeMillis())) return
        if (SystemClock.uptimeMillis() >= scoreUntil) hud?.text = getString(com.miaomiao.assistant.R.string.pet_score_live, totalScore, speed.toInt())
        else hud?.text = getString(com.miaomiao.assistant.R.string.pet_score_hit, lastGain, totalScore, speed.toInt())
        hud?.visibility = View.VISIBLE
    }

    private fun petWidth(): Int = dp(PetPolicy.size(preferences.getInt("size", 240)))
        .coerceAtMost(screenBounds.x.coerceAtLeast(1))
        .coerceAtMost(((screenBounds.y - dp(36)).coerceAtLeast(1) * 16 / 9).coerceAtLeast(1))

    private fun refreshVisibility() {
        windowHandler.removeCallbacks(visibilityTick)
        if (finishing) return
        val hidden = !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked || FakeScreenOffService.isRunning() || settingsVisible
        if (hidden != screenHidden) {
            screenHidden = hidden
            // Pause before hiding: TextureView may tear down its decoder surface when gone.
            if (hidden) {
                stopFlight(); dragging = false; velocity?.recycle(); velocity = null
                windowHandler.removeCallbacks(hideScore)
                hud?.visibility = View.INVISIBLE
                savePosition()
            }
            pet?.pause(hidden)
            container?.visibility = if (hidden) View.GONE else View.VISIBLE
        }
        // Screen broadcasts and the two local windows resume us; no polling while hidden.
        if (!hidden) windowHandler.postDelayed(visibilityTick, 5_000L)
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Point = Point().also { wm.defaultDisplay.getSize(it); it.y = (it.y - dp(48)).coerceAtLeast(0) }

    private fun boundPosition() {
        val screen = screenBounds
        layout.x = PetPolicy.bounded(layout.x, screen.x, layout.width)
        layout.y = PetPolicy.bounded(layout.y, screen.y, layout.height)
    }

    private fun updatePosition() {
        boundPosition()
        if (layout.x == lastWindowX && layout.y == lastWindowY && layout.width == lastWindowWidth && layout.height == lastWindowHeight) return
        container?.let { view -> runCatching { wm.updateViewLayout(view, layout); rememberWindowBounds() }
            .onFailure { finish("宠物小窗已失效，请重新启动") } }
    }

    private fun rememberWindowBounds() {
        lastWindowX = layout.x; lastWindowY = layout.y
        lastWindowWidth = layout.width; lastWindowHeight = layout.height
    }

    private fun savePosition() {
        preferences.edit().putInt("x", layout.x).putInt("y", layout.y).apply()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        windowHandler.post { if (!finishing && pet != null) resize(preferences.getInt("size", 240)) }
    }

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, NOTIFICATION, Intent(this, PetActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, NOTIFICATION, Intent(this, PetService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder.setSmallIcon(android.R.drawable.ic_menu_view).setContentTitle("大肥鱼宠物运行中")
            .setContentText("点击管理宠物，或点停止关闭悬浮小窗").setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止宠物", stop).build()
    }

    private fun finish(message: String) {
        status = message
        finishing = true
        stopFlight()
        pet?.pause(true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finishing = true
        // Never touch the overlay from the service's main-thread lifecycle callback.
        val disposed = java.util.concurrent.CountDownLatch(1)
        val started = android.os.SystemClock.elapsedRealtime()
        windowHandler.post {
            try { disposeOverlay() } finally { disposed.countDown(); windowThread.quitSafely() }
        }
        val completed = try { disposed.await(200, java.util.concurrent.TimeUnit.MILLISECONDS) }
            catch (_: InterruptedException) { Thread.currentThread().interrupt(); false }
        com.miaomiao.assistant.util.HistoryLog.add("宠物窗口销毁：${android.os.SystemClock.elapsedRealtime() - started}ms；${if (completed) "已完成" else "后台线程继续收尾"}")
        super.onDestroy()
    }

    private fun disposeOverlay() {
        stopFlight()
        velocity?.recycle(); velocity = null
        windowHandler.removeCallbacksAndMessages(null)
        if (receiverRegistered) unregisterReceiver(screen)
        pet?.let { view ->
            savePosition()
            view.dispose()
            container?.let { runCatching { wm.removeViewImmediate(it) } }
        }
        pet = null; container = null; hud = null
        if (live === this) {
            live = null
            if (status.startsWith("运行中")) status = "已停止"
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PREFS = "dsh_pet_android"
        private const val CHANNEL = "dsh_pet"
        private const val NOTIFICATION = 6220
        private const val START = "com.miaomiao.assistant.pet.START"
        private const val STOP = "com.miaomiao.assistant.pet.STOP"
        @Volatile private var liveRef = java.lang.ref.WeakReference<PetService>(null)
        private var live: PetService?
            get() = liveRef.get()
            set(value) { liveRef = java.lang.ref.WeakReference(value) }
        @Volatile var status: String = "未启动"
            private set
        val running: Boolean get() = live?.let { !it.finishing } == true
        val isSleeping: Boolean get() = live?.sleeping == true
        val animation: String get() = live?.current.orEmpty()
        @Volatile var settingsVisible: Boolean = false
            set(value) { field = value; dispatch { refreshVisibility() } }
        private fun dispatch(action: PetService.() -> Unit) {
            val service = live ?: return
            service.windowHandler.post { if (!service.finishing) service.action() }
        }
        fun start(context: Context) {
            if (running) return
            status = "正在启动…"
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PetService::class.java).setAction(START)) }
                .onFailure { status = "系统未允许启动，请返回宠物设置重试" }
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, PetService::class.java))
            status = "已停止"
        }
        fun setSize(size: Int) { dispatch { resize(size) } }
        fun visibilityChanged() { dispatch { refreshVisibility() } }
        fun setSleep(value: Boolean) { dispatch { sleep(value) } }
        fun play(name: String) { dispatch { select(name) } }
    }
}
