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
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.miaomiao.assistant.service.FakeScreenOffService
import com.miaomiao.assistant.ui.dp
import com.miaomiao.assistant.util.HistoryLog
import kotlin.math.abs
import kotlin.random.Random

/** User-started local pet. It never arms QQ replies, restarts on boot, or contacts an AI service. */
class PetService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var pet: PetAnimationView? = null
    private lateinit var layout: WindowManager.LayoutParams
    private var animations = emptyMap<String, PetAssets.Animation>()
    private var sleeping = false
    private var current = PetPolicy.IDLE
    private var screenHidden = false
    private var receiverRegistered = false
    private var finishing = false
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
        if (intent?.action == STOP) { finish("已停止"); return START_NOT_STICKY }
        if (intent?.action != START) { finish("未启动"); return START_NOT_STICKY }
        if (pet != null) return START_NOT_STICKY
        try {
            if (!Settings.canDrawOverlays(this)) { finish("请先开启悬浮窗权限"); return START_NOT_STICKY }
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIFICATION, notification())
            animations = PetAssets.catalog(this).associateBy { it.name }
            require(PetPolicy.IDLE in animations && PetPolicy.SLEEP_LOOP in animations)
            val width = dp(PetPolicy.size(preferences.getInt("size", 240)))
            @Suppress("DEPRECATION")
            val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else WindowManager.LayoutParams.TYPE_PHONE
            layout = WindowManager.LayoutParams(width, width * 9 / 16, type,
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
            view.setOnClickListener {
                if (sleeping) sleep(false) else play(PetPolicy.choose(PetPolicy.clicks, current, Random::nextInt))
            }
            view.setOnLongClickListener { openSettings(); true }
            view.pointer = { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startX = layout.x; startY = layout.y; dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX; val dy = event.rawY - downY
                        if (!dragging && (abs(dx) > dp(6) || abs(dy) > dp(6))) {
                            dragging = true
                            play(PetPolicy.DRAG, true)
                        }
                        if (dragging) {
                            layout.x = startX + dx.toInt(); layout.y = startY + dy.toInt()
                            updatePosition()
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                        savePosition()
                        if (sleeping) play(PetPolicy.SLEEP_LOOP, true) else idle()
                    }
                }
                dragging
            }
            boundPosition()
            wm.addView(view, layout)
            live = this
            status = "运行中 · 点击互动，拖动移动，长按设置"
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screen, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
            refreshVisibility()
            idle()
        } catch (error: Exception) {
            HistoryLog.add("宠物启动失败：${error.javaClass.simpleName}")
            finish("宠物启动失败，请检查悬浮窗权限后重试")
        }
        return START_NOT_STICKY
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
        sleeping = value
        play(if (value) PetPolicy.SLEEP_START else PetPolicy.WAKE, ended = {
            if (sleeping) play(PetPolicy.SLEEP_LOOP, true) else idle()
        })
    }

    fun select(name: String) {
        if (name !in animations) return
        when (name) {
            PetPolicy.SLEEP_START, PetPolicy.SLEEP_LOOP -> sleep(true)
            else -> { sleeping = false; play(name) }
        }
    }

    fun resize(size: Int) {
        preferences.edit().putInt("size", PetPolicy.size(size)).apply()
        layout.width = dp(PetPolicy.size(size)); layout.height = layout.width * 9 / 16
        updatePosition()
        savePosition()
    }

    private fun refreshVisibility() {
        main.removeCallbacks(visibilityTick)
        if (finishing) return
        val hidden = !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(KeyguardManager::class.java).isKeyguardLocked || FakeScreenOffService.isRunning() || settingsVisible
        if (hidden != screenHidden) {
            screenHidden = hidden
            // Pause before hiding: TextureView may tear down its decoder surface when gone.
            pet?.pause(hidden)
            pet?.visibility = if (hidden) View.GONE else View.VISIBLE
        }
        // Screen broadcasts and the two local windows resume us; no polling while hidden.
        if (!hidden) main.postDelayed(visibilityTick, 5_000L)
    }

    @Suppress("DEPRECATION")
    private fun boundPosition() {
        val screen = Point().also { wm.defaultDisplay.getSize(it) }
        layout.x = PetPolicy.bounded(layout.x, screen.x, layout.width)
        layout.y = PetPolicy.bounded(layout.y, (screen.y - dp(48)).coerceAtLeast(0), layout.height)
    }

    private fun updatePosition() {
        boundPosition()
        pet?.let { view -> runCatching { wm.updateViewLayout(view, layout) }.onFailure { finish("宠物小窗已失效，请重新启动") } }
    }

    private fun savePosition() {
        preferences.edit().putInt("x", layout.x).putInt("y", layout.y).apply()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (pet != null) updatePosition()
    }

    private fun openSettings() { startActivity(Intent(this, PetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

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
        pet?.pause(true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        finishing = true
        main.removeCallbacksAndMessages(null)
        if (receiverRegistered) unregisterReceiver(screen)
        pet?.let { view ->
            savePosition()
            view.dispose()
            runCatching { wm.removeViewImmediate(view) }
        }
        pet = null
        live = null
        if (status.startsWith("运行中")) status = "已停止"
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PREFS = "dsh_pet_android"
        private const val CHANNEL = "dsh_pet"
        private const val NOTIFICATION = 6220
        private const val START = "com.miaomiao.assistant.pet.START"
        private const val STOP = "com.miaomiao.assistant.pet.STOP"
        private var live: PetService? = null
        var status: String = "未启动"
            private set
        val running: Boolean get() = live != null
        val isSleeping: Boolean get() = live?.sleeping == true
        val animation: String get() = live?.current.orEmpty()
        var settingsVisible: Boolean = false
            set(value) { field = value; live?.refreshVisibility() }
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
        fun setSize(size: Int) { live?.resize(size) }
        fun visibilityChanged() { live?.refreshVisibility() }
        fun setSleep(value: Boolean) { live?.sleep(value) }
        fun play(name: String) { live?.select(name) }
    }
}
