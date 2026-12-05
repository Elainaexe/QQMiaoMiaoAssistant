package com.miaomiao.assistant.config

import android.content.Context
import com.miaomiao.assistant.core.BasicEditionPolicy
import com.miaomiao.assistant.util.HistoryLog
import java.io.File

/** One-time migration of state left by the full edition; never runs in an AppConfig constructor. */
object BasicEditionMigration {
    @Volatile private var attempted = false

    /** Also used on the private import buffer, before any settings reach disk. */
    internal fun sanitize(preferences: android.content.SharedPreferences) {
        val keys = preferences.all.keys.filter(BasicEditionPolicy::forbiddenKey)
        if (keys.isNotEmpty()) check(preferences.edit().apply { keys.forEach(::remove) }.commit()) {
            "无法清理旧接管配置"
        }
    }

    @Synchronized
    fun run(context: Context) {
        if (attempted) return
        attempted = true
        val app = context.applicationContext
        val preferences = runCatching { app.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE) }.getOrElse {
            HistoryLog.add("基础版迁移：无法打开旧配置，未清理（${it.javaClass.simpleName}）")
            return
        }
        val keys = runCatching {
            BasicEditionPolicy.migrationPlan(preferences.all.keys, emptySet()).forbiddenKeys
        }.getOrElse {
            HistoryLog.add("基础版迁移：无法读取旧接管配置，未清理（${it.javaClass.simpleName}）")
            return
        }
        if (keys.isNotEmpty()) {
            val saved = runCatching {
                preferences.edit().apply { keys.forEach(::remove) }.commit()
            }.getOrDefault(false)
            if (!saved) {
                HistoryLog.add("基础版迁移：${keys.size} 项旧接管配置未能清理；旧记录保留，重启后会重试")
                attempted = false
                return
            }
        }
        val existing = runCatching { BasicEditionPolicy.legacyFiles.filter { File(app.filesDir, it).isFile } }.getOrElse {
            HistoryLog.add("基础版迁移：无法检查旧队列文件（${it.javaClass.simpleName}）")
            return
        }
        val removed = existing.count { runCatching { File(app.filesDir, it).delete() }.getOrDefault(false) }
        val failed = existing.size - removed
        if (keys.isNotEmpty() || removed > 0 || failed > 0) {
            HistoryLog.add("基础版迁移：已清理 ${keys.size} 项旧接管配置、${removed} 个队列文件" +
                if (failed > 0) "；${failed} 个旧队列文件未能删除" else "")
        }
        if (failed > 0) attempted = false
    }
}
