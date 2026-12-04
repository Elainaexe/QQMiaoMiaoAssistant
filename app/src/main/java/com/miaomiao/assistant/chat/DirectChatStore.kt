package com.miaomiao.assistant.chat

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One atomic file per conversation; credentials stay in the existing config vault. */
class DirectChatStore(context: Context) {
    private val directory = File(context.filesDir, "direct_chat").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("direct_chat_ui", Context.MODE_PRIVATE)
    var warning: String? = null
        private set
    var activeId: String
        get() = prefs.getString("active", "").orEmpty()
        set(value) { prefs.edit().putString("active", value).apply() }
    var defaultPersona: Boolean
        get() = prefs.getBoolean("persona", true)
        set(value) { prefs.edit().putBoolean("persona", value).apply() }
    private fun file(id: String): File {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false))
        return File(directory, "$id.json")
    }

    fun list(): List<DirectConversation> {
        warning = null
        // Include AtomicFile backups so a killed write can be recovered even if the base is absent.
        val ids = directory.listFiles().orEmpty().map { it.name.removeSuffix(".bak") }
            .filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.distinct()
        return ids.mapNotNull { id ->
            runCatching { read(id) }.getOrElse { warning = "有一份对话记录无法读取，原文件已保留"; null }
        }.sortedByDescending { it.updatedAt }
    }

    private fun read(id: String): DirectConversation {
        val bytes = AtomicFile(file(id)).readFully()
        require(bytes.size <= 4_000_000)
        val obj = JSONObject(bytes.toString(Charsets.UTF_8))
        require(obj.getString("id") == id)
        val array = obj.getJSONArray("messages")
        require(array.length() <= DirectChatPolicy.MAX_MESSAGES)
        val messages = (0 until array.length()).map { index ->
            val m = array.getJSONObject(index)
            val status = m.optString("status", "complete")
            DirectMessage(m.getString("id"), m.getString("role"), m.optString("text"), m.optString("reasoning"),
                if (status == "generating") "stopped" else status,
                if (status == "generating") "上次生成已中断，可重新生成" else m.optString("label"), m.optLong("at"),
                attachments(m.optJSONArray("attachments")),
                m.optJSONArray("sources")?.let { a -> (0 until a.length()).mapNotNull { n ->
                    val source = a.optJSONObject(n) ?: return@mapNotNull null
                    DirectSources.read(mapOf("url" to source.optString("url"), "title" to source.optString("title"),
                        "snippet" to source.optString("snippet"), "site_name" to source.optString("site_name"),
                        "published_at" to source.optString("published_at")))
                } }.orEmpty(), m.optString("server_tools"), m.optInt("feedback"))
        }
        require(messages.all { it.role in setOf("user", "assistant") })
        return DirectConversation(id, obj.optString("title", "新对话"), obj.optBoolean("persona", true),
            obj.optString("thinking", "follow"), obj.optString("draft"), messages, obj.optLong("updated"),
            obj.optBoolean("pinned"), obj.optBoolean("search"), attachments(obj.optJSONArray("draft_attachments")), obj.optBoolean("custom_title"))
    }

    fun save(conversation: DirectConversation) {
        val obj = JSONObject().put("id", conversation.id).put("title", conversation.title)
            .put("persona", conversation.usePersona).put("thinking", conversation.thinking)
            .put("draft", conversation.draft).put("updated", conversation.updatedAt)
            .put("pinned", conversation.pinned).put("search", conversation.search)
            .put("custom_title", conversation.customTitle)
            .put("draft_attachments", attachmentJson(conversation.draftAttachments))
        obj.put("messages", JSONArray().apply {
            conversation.messages.forEach { m -> put(JSONObject().put("id", m.id).put("role", m.role)
                .put("text", m.text).put("reasoning", m.reasoning).put("status", m.status).put("label", m.label).put("at", m.at)
                .put("attachments", attachmentJson(m.attachments)).put("server_tools", m.serverToolCalls).put("feedback", m.feedback)
                .put("sources", JSONArray().apply { m.sources.forEach { put(JSONObject().put("title", it.title).put("url", it.url)
                    .put("snippet", it.snippet).put("site_name", it.site).put("published_at", it.publishedAt)) } })) }
        })
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= 4_000_000)
        val atomic = AtomicFile(file(conversation.id))
        val stream = atomic.startWrite()
        try { stream.write(bytes); atomic.finishWrite(stream) }
        catch (e: Exception) { atomic.failWrite(stream); throw e }
    }

    fun delete(id: String) = AtomicFile(file(id)).delete()

    private fun attachments(array: JSONArray?): List<DirectAttachment> = array?.let { a ->
        (0 until a.length()).map { index -> a.getJSONObject(index).let { m ->
            DirectAttachment(m.getString("id"), m.getString("name"), m.getString("mime"), m.getLong("size"),
                m.getString("local"), m.optString("remote"), m.optString("scope"), m.optLong("expires"))
        } }.take(DirectChatPolicy.MAX_ATTACHMENTS)
    }.orEmpty()

    private fun attachmentJson(items: List<DirectAttachment>) = JSONArray().apply { items.forEach { a ->
        put(JSONObject().put("id", a.id).put("name", a.name).put("mime", a.mime).put("size", a.size)
            .put("local", a.localName).put("remote", a.remoteId).put("scope", a.remoteScope).put("expires", a.expiresAt))
    } }
}
