package com.miaomiao.assistant.core.usage

import android.app.*
import android.content.Intent
import android.os.Build
import android.content.pm.PackageManager
import com.miaomiao.assistant.MainActivity
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog

/** Private device reminders, independent of AI services, persona settings and the chat recipient. */
object AiBudgetAlerts {
    private val configurationChecks = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task,"ai-budget-config-alert").apply { isDaemon = true }
    }
    /** Explicit successful configuration writes trigger one check away from the UI thread. */
    fun configurationChanged(cfg: AppConfig) {
        configurationChecks.execute { check(cfg) }
    }
    private const val CHANNEL = "ai_money_budget"
    private const val ID = 24081
    @Synchronized fun check(cfg: AppConfig) {
        runCatching {
            val d = AiBudgetPolicy.meter(cfg).today()
            val limit = AiBudgetPolicy.limit(cfg)
            val occupied = d.costMicros + d.uncertainMicros + d.reserved
            val level = AiMoneyNoticePolicy.level(occupied,limit)
            val context = cfg.applicationContext
            val prefs = context.getSharedPreferences("ai_usage_alerts",0)
            val key = "${d.date}:$limit"
            if (limit == 0L || prefs.getString("key",null) != key) context.getSystemService(NotificationManager::class.java).cancel(ID)
            val delivered = if (prefs.getString("key",null) == key) prefs.getInt("delivered",0) else 0
            if (!AiMoneyNoticePolicy.shouldNotify(level,delivered)) return
            val stored = prefs.getString("key",null) == key && prefs.getInt("shown",0) == level
            val message = if (stored) prefs.getString("message","").orEmpty() else {
                val scene = when (level) { 100 -> AiMoneyCopy.Scene.EMPTY; 95 -> AiMoneyCopy.Scene.VERY_LOW; else -> AiMoneyCopy.Scene.LOW }
                AiMoneyCopy.pick(scene) +
                    "\n已结算 ${AiPriceTable.money(d.costMicros)}，待确认预留 ${AiPriceTable.money(d.uncertainMicros + d.reserved)}，每日上限 ${AiPriceTable.money(limit)}，剩余 ${AiPriceTable.money((limit-occupied).coerceAtLeast(0))}喵。" +
                    AiUsageDisplay.tokenText(d.prompt, d.completion, d.total).takeIf { it.isNotBlank() }
                        ?.let { "\n今日已用 $it。" }.orEmpty()
            }
            if (!stored) {
                if (!prefs.edit().putString("key",key).putInt("shown",level).putInt("delivered",delivered).putString("message",message).commit()) return
                HistoryLog.notice("AI 金额限额：$message")
            }
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val manager = context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) return
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL,"AI 饭钱提醒喵",NotificationManager.IMPORTANCE_DEFAULT))
                if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return
            }
            val open = PendingIntent.getActivity(context,ID,Intent(context,MainActivity::class.java)
                .putExtra("open_ai_usage",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context,CHANNEL) else {
                @Suppress("DEPRECATION") Notification.Builder(context)
            }
            manager.notify(ID,builder.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("QQ喵喵助手 · AI 金额提醒")
                .setContentText(message.substringBefore('\n')).setStyle(Notification.BigTextStyle().bigText(message))
                .setContentIntent(open).setAutoCancel(true).build())
            prefs.edit().putInt("delivered",level).commit()
        }
    }
    fun latest(cfg: AppConfig): String? = runCatching {
        val d = AiBudgetPolicy.meter(cfg).today(); val cap = AiBudgetPolicy.limit(cfg)
        val prefs = cfg.applicationContext.getSharedPreferences("ai_usage_alerts",0)
        if (cap > 0 && prefs.getString("key",null) == "${d.date}:$cap") prefs.getString("message",null) else null
    }.getOrNull()
    fun clear(cfg: AppConfig) {
        cfg.applicationContext.getSharedPreferences("ai_usage_alerts",0).edit().clear().apply()
        cfg.applicationContext.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
