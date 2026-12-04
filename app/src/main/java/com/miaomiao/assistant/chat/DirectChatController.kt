package com.miaomiao.assistant.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.core.AiEndpoint
import com.miaomiao.assistant.core.PersonaProvider
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CancellationException
import android.net.Uri

/** Retained across rotation, with all state changes on the main thread and stale callbacks rejected. */
class DirectChatController(context: Context) {
    private val cfg = AppConfig(context.applicationContext)
    private val store = DirectChatStore(context.applicationContext)
    private val connection = DirectChatConnection(context.applicationContext)
    val attachmentFiles = DirectAttachmentFiles(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    val conversations = store.list().toMutableList()
    var notice: String? = store.warning
        private set
    var activeId = store.activeId.takeIf { id -> conversations.any { it.id == id } } ?: conversations.firstOrNull()?.id.orEmpty()
        private set
    val active: DirectConversation get() = conversations.first { it.id == activeId }
    var busy = false
        private set
    var importing = false
        private set
    var progress = ""
        private set
    var listener: (() -> Unit)? = null
    private var requestId = 0L
    private var client: DirectChatClient? = null
    private var lastCheckpoint = 0L

    init {
        if (conversations.isEmpty()) create()
        attachmentFiles.prune(conversations.flatMap { it.draftAttachments + it.messages.flatMap { m -> m.attachments } }.map { it.localName }.toSet())
    }

    private fun persist(): Boolean = try { store.save(active); store.activeId = activeId; true }
        catch (_: Exception) { notice = "对话暂时无法保存，请检查剩余存储空间"; false }
    private fun replace(value: DirectConversation) {
        val index = conversations.indexOfFirst { it.id == value.id }
        if (index >= 0) conversations[index] = value
    }
    private fun changed() { listener?.invoke() }

    fun create(): Boolean {
        if (busy || importing) return false
        if (conversations.firstOrNull { it.id == activeId }?.let(DirectChatPolicy::isNewConversation) == true) return false
        if (conversations.size >= 50) { notice = "最多保留 50 个对话，请先导出并删除不需要的记录"; changed(); return false }
        if (conversations.isNotEmpty() && !persist()) { changed(); return false }
        val conversation = DirectConversation(UUID.randomUUID().toString(), usePersona = store.defaultPersona)
        conversations.add(0, conversation); activeId = conversation.id
        persist(); changed(); return true
    }

    fun select(id: String) {
        if (id == activeId || busy || conversations.none { it.id == id }) return
        if (!persist()) { changed(); return }
        activeId = id; store.activeId = id; changed()
    }
    fun draft(text: String) { replace(active.copy(draft = text.take(DirectChatPolicy.MAX_INPUT))) }
    fun checkpoint() { if (conversations.isNotEmpty()) persist() }
    fun reloadSettings() {
        val saved = store.list().firstOrNull { it.id == activeId }
        if (saved != null && !busy && !importing) replace(active.copy(usePersona = saved.usePersona))
    }
    fun rename(title: String, id: String = activeId) {
        if (busy || importing) return
        val item = conversations.firstOrNull { it.id == id } ?: return
        val updated = item.copy(title = title.trim().take(48).ifBlank { "新对话" }, customTitle = true)
        try { store.save(updated); replace(updated) } catch (_: Exception) { notice = "无法保存对话名称" }
        changed()
    }
    fun pin(id: String) {
        if (busy || importing) return
        val item = conversations.firstOrNull { it.id == id } ?: return
        val updated = item.copy(pinned = !item.pinned)
        try { store.save(updated); replace(updated) } catch (_: Exception) { notice = "无法保存置顶设置" }
        changed()
    }
    fun delete() {
        deleteMany(setOf(activeId))
    }
    fun deleteMany(ids: Set<String>) {
        if (busy || importing) return
        val removed = mutableListOf<DirectConversation>()
        conversations.filter { it.id in ids }.forEach { conversation ->
            try { store.delete(conversation.id); removed += conversation }
            catch (_: Exception) { notice = "部分对话删除失败，请重试" }
        }
        conversations.removeAll(removed.toSet())
        if (conversations.none { it.id == activeId }) activeId = DirectChatPolicy.ordered(conversations).firstOrNull()?.id.orEmpty()
        releaseFiles(removed.flatMap { it.draftAttachments + it.messages.flatMap { message -> message.attachments } })
        if (conversations.isEmpty()) create() else { store.activeId = activeId; changed() }
    }
    fun persona(enabled: Boolean) {
        if (busy) return
        store.defaultPersona = enabled; replace(active.copy(usePersona = enabled)); persist(); changed()
    }
    fun thinking(mode: String) {
        if (busy || mode !in setOf("follow", "off", "always")) return
        replace(active.copy(thinking = mode)); persist(); changed()
    }
    fun search(enabled: Boolean) {
        if (busy || importing) return
        replace(active.copy(search = enabled)); persist(); changed()
    }
    fun importAttachments(uris: List<Uri>) {
        if (busy || importing) return
        val capacity = DirectChatPolicy.MAX_ATTACHMENTS - active.draftAttachments.size
        if (capacity <= 0) { notice = "每条消息最多 9 个附件"; changed(); return }
        val chatId = activeId
        importing = true; progress = "正在读取附件…"; notice = null; changed()
        Thread({
            val attachments = mutableListOf<DirectAttachment>()
            var error: String? = if (uris.size > capacity) "每条最多 9 个附件，超出部分未添加" else null
            uris.take(capacity).forEach { uri ->
                try { attachments += attachmentFiles.import(uri) }
                catch (e: Exception) { error = e.message?.take(100) ?: "无法读取附件，请重新选择" }
            }
            main.post {
                val conversation = conversations.firstOrNull { it.id == chatId }
                if (conversation != null) {
                    replace(conversation.copy(draftAttachments = (conversation.draftAttachments + attachments).distinctBy { it.id }.take(9)))
                    try { store.save(conversations.first { it.id == chatId }) } catch (_: Exception) { error = "附件未能保存，请检查存储空间" }
                }
                importing = false; progress = ""; notice = error; changed()
            }
        }, "miaomiao-chat-import").start()
    }
    fun addRecent(attachment: DirectAttachment) {
        if (busy || importing || active.draftAttachments.size >= 9) return
        if (active.draftAttachments.any { it.id == attachment.id }) return
        replace(active.copy(draftAttachments = active.draftAttachments + attachment)); persist(); changed()
    }
    fun removeAttachment(id: String) {
        if (busy || importing) return
        val removed = active.draftAttachments.filter { it.id == id }
        replace(active.copy(draftAttachments = active.draftAttachments.filterNot { it.id == id }))
        if (persist()) releaseFiles(removed)
        changed()
    }
    private fun releaseFiles(attachments: List<DirectAttachment>) {
        val used = conversations.flatMap { it.draftAttachments + it.messages.flatMap { m -> m.attachments } }.map { it.localName }.toSet()
        attachments.filter { it.localName !in used }.forEach { runCatching { attachmentFiles.file(it).delete() } }
    }
    fun feedback(id: String, vote: Int) {
        replace(active.copy(messages = active.messages.map { if (it.id == id) it.copy(feedback = if (it.feedback == vote) 0 else vote) else it }))
        persist(); changed()
    }
    fun edit(id: String, text: String): String? {
        if (busy || importing) return "请先结束当前操作"
        readyProblem()?.let { return it }
        if (text.isBlank() || text.length > DirectChatPolicy.MAX_INPUT) return "请输入 1～8000 字"
        val index = active.messages.indexOfFirst { it.id == id && it.role == "user" }
        if (index < 0) return "消息已不存在"
        val before = active
        val discarded = active.messages.drop(index + 1).flatMap { it.attachments }
        replace(active.copy(messages = active.messages.take(index) + active.messages[index].copy(text = text.trim())))
        if (!persist()) { replace(before); changed(); return notice }
        releaseFiles(discarded); start(id); return null
    }

    fun readyProblem(): String? = when {
        !cfg.allowNetwork -> "请先在 AI 服务设置中开启「允许连接 AI 服务」"
        cfg.aiBaseUrl.isBlank() -> "请先填写 AI 服务地址"
        AiEndpoint.connectionProblem(cfg.aiBaseUrl) != null -> AiEndpoint.connectionProblem(cfg.aiBaseUrl)
        AiEndpoint.requiresKey(cfg.aiBaseUrl) && cfg.aiApiKey.isBlank() -> "请先填写当前服务的 API 密钥"
        connection.settings(cfg).model.isBlank() -> "请先填写当前服务的模型名"
        else -> null
    }

    fun send(text: String): String? {
        if (busy || importing) return "请等待当前操作完成"
        readyProblem()?.let { return it }
        val input = text.trim()
        if (input.isEmpty() && active.draftAttachments.isEmpty()) return "先写一句话或选择附件喵"
        if (input.length > DirectChatPolicy.MAX_INPUT) return "每次最多输入 ${DirectChatPolicy.MAX_INPUT} 字"
        if (!DirectChatPolicy.canSend(active)) return "这个对话已达到保存上限，请新建对话继续"
        val before = active
        val model = connection.settings(cfg).model
        if ((active.draftAttachments.isNotEmpty() || active.search) && !DirectChatPolicy.flash(cfg.aiBaseUrl, model))
            return "当前对话模型 $model 不支持官方附件接口，请在侧栏设置中使用 DeepSeek 图片与文件模型"
        val user = DirectMessage(UUID.randomUUID().toString(), "user", input.ifBlank { "请阅读并分析这些附件。" }, attachments = active.draftAttachments)
        replace(active.copy(title = if (active.messages.isEmpty() && active.title == "新对话") DirectChatPolicy.title(input) else active.title,
            draft = "", draftAttachments = emptyList(), messages = active.messages + user, updatedAt = System.currentTimeMillis()))
        if (!persist()) { replace(before); changed(); return notice }
        start(user.id); return null
    }

    fun retry(): String? {
        if (busy || importing) return "请先结束当前操作"
        readyProblem()?.let { return it }
        val user = active.messages.lastOrNull { it.role == "user" } ?: return "还没有可重新生成的消息"
        val index = active.messages.indexOf(user)
        replace(active.copy(messages = active.messages.take(index + 1)))
        start(user.id); return null
    }

    private fun start(userId: String) {
        val selectedPersona = if (active.usePersona) PersonaProvider.ai(cfg) else null
        val settings = connection.settings(cfg).copy(thinking = if (active.thinking == "follow") cfg.aiThinkingMode else active.thinking)
        val turns = DirectChatPolicy.turns(active.messages, userId)
        val search = active.search
        val generateTitle = !active.customTitle && turns.size == 1 && active.title in setOf("新对话", DirectChatPolicy.title(turns.last().text))
        val system = DirectChatPolicy.system(selectedPersona, search = search, files = turns.any { it.attachments.isNotEmpty() })
        val messages = listOf("system" to system) + turns.map { it.role to it.text }
        val answerId = UUID.randomUUID().toString()
        replace(active.copy(messages = active.messages + DirectMessage(answerId, "assistant", status = "generating",
            label = selectedPersona?.name ?: "AI 助手"), updatedAt = System.currentTimeMillis()))
        val token = ++requestId
        val chatId = activeId
        val call = DirectChatClient(budget = { settings, payload, output, extra ->
            com.miaomiao.assistant.core.usage.AiBudgetPolicy.session(cfg,com.miaomiao.assistant.core.usage.AiUsageKind.DIRECT_CHAT,
                settings.base,settings.model,payload,output,extra)
        })
        client = call; busy = true
        if (!persist()) {
            busy = false; client = null
            updateAnswer(answerId) { it.copy(status = "error", label = "对话无法保存，未发起 AI 请求") }
            changed(); return
        }
        progress = "正在生成…"; notice = null; changed()
        Thread({
            val text = StringBuilder(); val reasoning = StringBuilder()
            var sources = emptyList<DirectSource>(); var tools = ""; var title: String? = null
            var lastPublished = 0L
            fun publish(force: Boolean = false) {
                val now = System.nanoTime()
                if (!force && now - lastPublished < 80_000_000L) return
                lastPublished = now
                val content = text.toString(); val thoughts = reasoning.toString(); val references = sources.toList()
                main.post {
                    if (token == requestId && activeId == chatId) {
                        updateAnswer(answerId) { it.copy(text = content, reasoning = thoughts, sources = references) }
                        if (System.currentTimeMillis() - lastCheckpoint >= 2_000L) {
                            lastCheckpoint = System.currentTimeMillis(); persist()
                        }
                        changed()
                    }
                }
            }
            var status = "complete"
            var label = ""
            try {
                val wire = DirectChatPolicy.wire(turns) { attachment ->
                    main.post { if (token == requestId) { progress = "正在上传或解析：${attachment.name}"; changed() } }
                    val uploaded = call.upload(settings, attachment, attachmentFiles.file(attachment), { cfg.allowNetwork })
                    main.post { if (token == requestId) {
                        replace(active.copy(messages = active.messages.map { m -> m.copy(attachments = m.attachments.map { if (it.id == uploaded.id) uploaded else it }) }))
                        persist()
                    } }
                    mapOf("type" to "file", "file_id" to uploaded.remoteId)
                }
                main.post { if (token == requestId) { progress = "正在生成…"; changed() } }
                val finish = call.runWithContent(settings, messages, { cfg.allowNetwork }, onChunk = { chunk ->
                    if (chunk.sources.isNotEmpty()) sources = DirectSources.merge(sources, chunk.sources)
                    chunk.serverToolCalls?.let { tools = it }
                    chunk.title?.let { title = it }
                    chunk.progress?.let { value -> main.post { if (token == requestId) { progress = value; changed() } } }
                    val remaining = DirectChatPolicy.MAX_ANSWER - text.length
                    val thoughtRemaining = DirectChatPolicy.MAX_REASONING - reasoning.length
                    text.append(chunk.content.take(remaining.coerceAtLeast(0)))
                    reasoning.append(chunk.reasoning.take(thoughtRemaining.coerceAtLeast(0)))
                    publish()
                    if (chunk.content.length > remaining || chunk.reasoning.length > thoughtRemaining)
                        throw IllegalStateException("内容达到单次显示上限，已保留收到的部分")
                }, wireMessages = listOf(mapOf("role" to "system", "content" to system)) + wire, search = search, generateTitle = generateTitle)
                if (text.isBlank()) { status = "error"; label = "服务没有返回回答正文，请重试或调整思考设置" }
                else if (finish != "stop") { status = "stopped"; label = if (finish == "length") "已达到输出额度，可重新生成" else "服务结束了生成（${finish.take(24)}）" }
            } catch (_: CancellationException) {
                status = "stopped"; label = "已停止生成"
            } catch (_: SocketTimeoutException) {
                status = "error"; label = "连接超时，已保留收到的部分，可重新生成"
            } catch (e: IllegalArgumentException) {
                status = "error"; label = e.message?.take(120).orEmpty()
            } catch (e: IllegalStateException) {
                status = "error"; label = e.message?.take(120).orEmpty()
            } catch (_: Exception) {
                status = "error"; label = "连接失败或响应格式不兼容，已保留收到的部分，请检查网络和 AI 服务设置"
            }
            val finalStatus = status; val finalLabel = label
            main.post {
                if (token == requestId && activeId == chatId) {
                    updateAnswer(answerId) { it.copy(text = text.toString(), reasoning = reasoning.toString(),
                        status = finalStatus, label = listOf(it.label, finalLabel).filter(String::isNotBlank).joinToString(" · "),
                        sources = sources, serverToolCalls = tools) }
                    if (generateTitle && title?.isNotBlank() == true) replace(active.copy(title = title!!.trim().take(48)))
                    busy = false; client = null; progress = ""; persist(); changed()
                }
            }
        }, "miaomiao-direct-chat").start()
    }

    private fun updateAnswer(id: String, change: (DirectMessage) -> DirectMessage) {
        replace(active.copy(messages = active.messages.map { if (it.id == id) change(it) else it }))
    }

    fun stop() {
        if (!busy) return
        requestId++; client?.cancel(); client = null; busy = false; progress = ""
        replace(active.copy(messages = active.messages.map {
            if (it.status == "generating") it.copy(status = "stopped", label = it.label + " · 已停止生成") else it
        }))
        persist(); changed()
    }

    fun exportText(): String = buildString {
        append(active.title).append("\n\n")
        active.messages.forEach { m ->
            append(if (m.role == "user") "我" else m.label.ifBlank { "AI" }).append("：\n")
            append(m.text).append("\n\n")
            if (m.attachments.isNotEmpty()) append("附件：").append(m.attachments.joinToString("、") { it.name }).append("\n\n")
            m.sources.forEach { append("参考：").append(it.title).append(" ").append(it.url).append('\n') }
        }
    }
}
