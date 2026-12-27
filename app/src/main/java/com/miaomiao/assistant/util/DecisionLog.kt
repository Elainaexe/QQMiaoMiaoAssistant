package com.miaomiao.assistant.util

import android.content.Context
import com.miaomiao.assistant.core.StructuredJson
import com.miaomiao.assistant.core.agent.ActionLedger
import java.io.File

/** Local replay metadata only: no prompts, message bodies, credentials or media URLs. */
object DecisionLog {
    private var dir: File? = null
    /** 结构化回放同样异步落盘，避免主线程在每条来信/决策/发送事件上做 append 与文件轮转。 */
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "miaomiao-decision-writer").apply { isDaemon = true }
    }
    @Synchronized fun init(context: Context) { dir = File(context.noBackupFilesDir, "decisions").apply { mkdirs() } }
    @Synchronized fun event(source: String, conversation: String, action: String, state: String,
                            durationMs: Long = 0, tokens: Long = 0, trace: String = "") {
        if (!HistoryLog.isDebugEnabled()) return
        val folder = dir ?: return
        val line = StructuredJson.encode(mapOf("time" to System.currentTimeMillis(), "source" to source,
            "conversation" to conversation.take(200), "action" to action.take(100), "state" to state.take(160),
            "durationMs" to durationMs, "tokens" to tokens, "trace" to trace.take(100))) + "\n"
        writer.execute {
            runCatching {
                val file = File(folder, "events.jsonl")
                if (file.length() > 2 * 1024 * 1024) {
                    val old = File(folder, "events.previous.jsonl")
                    check(!old.exists() || old.delete()); check(file.renameTo(old))
                }
                file.appendText(line)
            }
        }
    }
    private fun flushWrites() {
        runCatching { writer.submit {}.get(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }
    @Synchronized fun replay(conversation: String? = null): String {
        flushWrites()
        val folder = dir ?: return ""
        return listOf("events.previous.jsonl", "events.jsonl").flatMap { name ->
            File(folder, name).takeIf { it.isFile }?.readLines().orEmpty()
        }.filter { line -> conversation == null || runCatching { StructuredJson.obj(line)["conversation"] == conversation }.getOrDefault(false) }
            .joinToString("\n")
    }
    @Synchronized fun clear() {
        val folder = dir
        writer.execute { folder?.listFiles()?.forEach { it.delete() } }
    }
}

object ActionJournal {
    private var ledger: ActionLedger? = null
    @Synchronized fun get(context: Context): ActionLedger = ledger ?: ActionLedger(
        File(context.noBackupFilesDir, "actions/ledger.jsonl")).also { ledger = it }
    /** UI occurrence timestamps change on reopen. Reuse a durable lease across those paths for ten minutes. */
    @Synchronized fun replyIdentity(context: Context, chat: String, text: String, occurrence: String?): String {
        if (!occurrence.isNullOrBlank() && !occurrence.startsWith("unread:"))
            return ReplyIdentity.key(chat, text, occurrence)
        val preferences = context.getSharedPreferences("reply_intents", 0)
        val now = System.currentTimeMillis()
        val key = ActionLedger.hash(ReplyIdentity.key(chat, text))
        val values = org.json.JSONObject(preferences.getString("leases", "{}")!!)
        val old = values.optJSONObject(key)
        if (old != null && (now < old.optLong("at") || now - old.optLong("at") < ReplyIdentity.FALLBACK_TTL_MS))
            return old.getString("id")
        values.keys().asSequence().toList().filter { item ->
            now - values.getJSONObject(item).optLong("at") >= ReplyIdentity.FALLBACK_TTL_MS
        }.forEach(values::remove)
        check(values.length() < 500) { "待回复实例记录过多" }
        val identity = java.util.UUID.randomUUID().toString()
        values.put(key, org.json.JSONObject().put("id", identity).put("at", now))
        check(preferences.edit().putString("leases", values.toString()).commit()) { "回复实例记录保存失败" }
        return identity
    }
    fun export(context: Context): String = get(context).snapshot(includeArchive = true).joinToString("\n") { e ->
        StructuredJson.encode(mapOf("id" to e.id, "action" to e.action, "conversation" to e.target,
            "time" to e.at, "state" to e.state.name, "messageId" to e.messageId))
    }
}
