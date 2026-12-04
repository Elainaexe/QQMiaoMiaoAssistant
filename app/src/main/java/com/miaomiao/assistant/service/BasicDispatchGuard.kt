package com.miaomiao.assistant.service

import android.content.Context
import com.miaomiao.assistant.core.BasicDispatchBackoff
import com.miaomiao.assistant.core.StructuredJson
import java.security.MessageDigest

/** Basic keeps a narrow, per-chat send-failure backoff; hourly autonomous-action budgets stay disabled. */
internal object BasicDispatchGuard {
    private const val PREFS = "basic_dispatch_backoff"
    private fun key(target: String) = "failures:" + MessageDigest.getInstance("SHA-256")
        .digest(target.trim().toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }

    @Synchronized fun allowed(context: Context, target: String, now: Long = System.currentTimeMillis()): Boolean = runCatching {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val failures = (StructuredJson.parse(preferences.getString(key(target), "[]").orEmpty()) as? List<*>)
            ?.mapNotNull { (it as? Number)?.toLong() }.orEmpty()
        BasicDispatchBackoff.allowed(now, failures)
    }.getOrDefault(false)

    @Synchronized fun failed(context: Context, target: String, now: Long = System.currentTimeMillis()): Boolean = runCatching {
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val name = key(target)
        val old = (StructuredJson.parse(preferences.getString(name, "[]").orEmpty()) as? List<*>)
            ?.mapNotNull { (it as? Number)?.toLong() }.orEmpty()
        preferences.edit().putString(name, StructuredJson.encode(BasicDispatchBackoff.recent(now, old) + now)).commit()
    }.getOrDefault(false)

    @Synchronized fun succeeded(context: Context, target: String): Boolean = runCatching {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key(target)).commit()
    }.getOrDefault(false)
}
