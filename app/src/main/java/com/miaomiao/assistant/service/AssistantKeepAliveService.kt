package com.miaomiao.assistant.service

import android.app.*
import android.app.job.*
import android.content.*
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.miaomiao.assistant.MainActivity
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.*
import com.miaomiao.assistant.util.*

/** Restores only a session explicitly started by the user and not subsequently stopped. */
object SessionRecovery {
    private var app: Context? = null
    private const val JOB = 6203
    fun init(context: Context) { app = context.applicationContext }
    fun isArmed(context: Context): Boolean = context.getSharedPreferences("assistant_session", 0).getBoolean("armed", false)
    fun arm(context: Context): Boolean {
        app = context.applicationContext
        if (runCatching { ActionJournal.get(context) }.isFailure) {
            HistoryLog.add("动作账本不可读取，已保留原始文件，停止启动；请先导出检查")
            return false
        }
        val settings = AssistantRuntime.settings ?: return false
        val snapshot = org.json.JSONObject().put("keepScreenOff", settings.keepScreenOff).put("scan", settings.standbyScanEnabled)
            .put("current", settings.triggerCurrentPage).put("heartbeat", settings.triggerHeartbeat).put("notification", settings.triggerNotification)
            .put("channel", settings.replyChannel.name).put("bridge", EditionAgent.isBridge(settings))
        if (!context.getSharedPreferences("assistant_session", 0).edit().putBoolean("armed", true).putString("settings", snapshot.toString()).commit()) return false
        return runCatching { schedule(context); ContextCompat.startForegroundService(context, Intent(context, EditionAgent.serviceClass)); true }
            .getOrElse { disarm(); HistoryLog.add("系统未允许启动后台会话，请从前台重试"); false }
    }
    fun disarm() {
        val context = app ?: return
        context.getSharedPreferences("assistant_session", 0).edit().putBoolean("armed", false).commit()
        context.getSystemService(JobScheduler::class.java).cancel(JOB)
        context.stopService(Intent(context, EditionAgent.serviceClass))
    }
    fun restore(context: Context): Boolean {
        app = context.applicationContext
        if (!context.getSharedPreferences("assistant_session", 0).getBoolean("armed", false)) return false
        val cfg = AppConfig(context)
        if (cfg.emergencyStop) {
            HistoryLog.add("后台恢复停止：紧急停止已开启")
            disarm(); return false
        }
        if (!AssistantRuntime.running) {
            val snapshot = runCatching { org.json.JSONObject(context.getSharedPreferences("assistant_session", 0).getString("settings", "{}")!!) }
                .getOrElse { disarm(); HistoryLog.add("后台恢复停止：启动快照损坏，请重新启动助手"); return false }
            val baseline = EditionAgent.settings(cfg)
            if (EditionAgent.isBridge(baseline) != snapshot.optBoolean("bridge", false)) {
                HistoryLog.add("后台恢复停止：当前 AI 通道与启动时不同，请重新启动助手")
                disarm(); return false
            }
            val settings = baseline.copy(keepScreenOff = snapshot.optBoolean("keepScreenOff", false),
                standbyScanEnabled = snapshot.optBoolean("scan", false), triggerCurrentPage = snapshot.optBoolean("current", false),
                triggerHeartbeat = snapshot.optBoolean("heartbeat", false), triggerNotification = snapshot.optBoolean("notification", false),
                replyChannel = runCatching { ReplyChannel.valueOf(snapshot.optString("channel")) }.getOrDefault(baseline.replyChannel))
            val decision = StartupPlan.decide(settings)
            if (decision.blocker != null) {
                HistoryLog.add("后台恢复停止：启动条件不满足（${decision.blocker}）")
                disarm(); return false
            }
            if (runCatching { ActionJournal.get(context) }.isFailure) {
                HistoryLog.add("后台恢复停止：账本不可读取，原始数据保留")
                disarm(); return false
            } // recover in-flight actions before enabling any dispatcher
            AssistantRuntime.start(settings, decision)
            HistoryLog.add("后台恢复：恢复用户上次启动的会话；未知结果不补发，历史消息不重放")
            if (settings.keepScreenOff && !FakeScreenOff.start(context, cfg.fakeOffDurationSec, persistent = true, tapLock = cfg.sleepTapLock)) {
                HistoryLog.add("后台恢复失败：假息屏窗口启动失败；会话未开始自动操作")
                AssistantRuntime.stop(); return false
            }
            EditionAgent.restored(context)
        }
        return true
    }
    fun schedule(context: Context) {
        // JobScheduler is the platform fallback (15 min minimum), including across device reboot.
        context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(JOB,
            ComponentName(context, RecoveryJobService::class.java)).setPeriodic(15 * 60_000L).setPersisted(true).build())
    }
}

open class AssistantKeepAliveService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val restored = runCatching { SessionRecovery.restore(this@AssistantKeepAliveService) }.getOrElse { problem ->
                HistoryLog.add("后台恢复异常：保活服务阶段=${problem.javaClass.simpleName}")
                DecisionLog.event("service", "", "restore", problem.javaClass.simpleName)
                SessionRecovery.disarm(); false
            }
            if (!restored) { stopSelf(); return }
            val wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "$packageName:assistant-tick")
            wake.acquire(6_000)
            try {
                val svc = QQAccessibilityService.instance
                if (AssistantRuntime.decision?.startHeartbeat == true) svc?.ensureAssistantPilot()
                EditionAgent.tick(this@AssistantKeepAliveService)
            } catch (problem: Exception) {
                DecisionLog.event("service", "", "heartbeat", problem.javaClass.simpleName)
            } finally { if (wake.isHeld) wake.release() }
            main.postDelayed(this, 30_000)
        }
    }
    override fun onCreate() {
        super.onCreate()
        HistoryLog.init(this)
        SessionRecovery.init(this)
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("assistant_session", "助手后台运行", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 6203, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        startForeground(6203, NotificationCompat.Builder(this, "assistant_session").setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("喵喵助手运行中").setContentText("后台检查已启用；可在首页停止").setContentIntent(open).setOngoing(true).build())
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        main.removeCallbacks(tick); main.post(tick)
        return START_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy() }
}

class RecoveryJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (SessionRecovery.isArmed(this)) runCatching {
            ContextCompat.startForegroundService(this, Intent(this, EditionAgent.serviceClass))
        }.onFailure { DecisionLog.event("service", "", "recovery", "OS_START_RESTRICTED") }
        return false
    }
    override fun onStopJob(params: JobParameters): Boolean = true
}
