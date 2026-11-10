package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.util.HistoryLog

/** Local proposals and observed action results; a click alone is never a delivery receipt. */
object ProactiveQueue {
    const val MAX_ITEMS = 40
    const val TTL_MS = 2 * 60 * 60_000L
    const val DRAFT_TTL_MS = 24 * 60 * 60_000L
    const val UNCONFIRMED_TTL_MS = 7 * 24 * 60 * 60_000L
    enum class State(val label: String) {
        PENDING("待处理"), PREPARING("准备中"), DRAFT_READY("已填入，等待检查并请求发表"),
        POSTED_VERIFIED("旧版已核验记录（本版不产生）"), POSTED_UNCONFIRMED("可能已点击发表，未核验"),
        PUBLISH_DISPATCHING("正在请求发表，结果未知"),
        FORWARD_DISPATCHING("正在请求转发，结果未知"),
        FORWARDED_UNCONFIRMED("可能已点击转发，未核验"), FORWARDED_VERIFIED("旧版同文回读（不证明发送）"),
        CANCELED("已取消"), EXPIRED("已过期"), INTERRUPTED("准备已中断"), FAILED("准备失败"),
        REVIEWED("已检查，结果未记录")
    }
    data class Item(val id: String, val action: ProactivePolicy.Action, val createdAt: Long,
                    val state: State = State.PENDING, val note: String = "", val updatedAt: Long = createdAt)

    /** Retained dispatch evidence only, including unknown outcomes. The current pre-click item is excluded. */
    fun dispatchedMessageKeys(items: List<Item>, now: Long, excludingId: String = ""): Set<String> = items.filter {
        it.id != excludingId && it.action is ProactivePolicy.Action.Forward && now - it.updatedAt in 0..24 * 60 * 60_000L &&
            it.state in setOf(State.FORWARD_DISPATCHING, State.FORWARDED_UNCONFIRMED, State.FORWARDED_VERIFIED, State.REVIEWED)
    }.flatMap { item -> (item.action as ProactivePolicy.Action.Forward).let { a -> a.texts.map { ProactivePolicy.messageKey(a.sourceChat, it) } } }.toSet()

    fun key(action: ProactivePolicy.Action): String = when (action) {
        is ProactivePolicy.Action.PostMoment -> ProactivePolicy.messageKey("post", action.text)
        is ProactivePolicy.Action.Forward -> ProactivePolicy.messageKey("forward", StructuredJson.encode(listOf(action.sourceChat, action.target, action.texts)))
        ProactivePolicy.Action.None -> ""
    }
    fun add(items: List<Item>, action: ProactivePolicy.Action, now: Long): List<Item> {
        val id = key(action)
        val existing = items.firstOrNull { it.id == id }
        val protected = setOf(State.PENDING, State.PREPARING, State.DRAFT_READY,
            State.PUBLISH_DISPATCHING, State.FORWARD_DISPATCHING, State.POSTED_UNCONFIRMED, State.FORWARDED_UNCONFIRMED)
        if (id.isBlank() || (existing != null && (existing.state in protected ||
                (now - existing.createdAt in 0..24 * 60 * 60_000L &&
                    existing.state !in setOf(State.INTERRUPTED, State.FAILED, State.EXPIRED))))) return items
        val unique = items.filterNot { it.id == id }
        // Preserve active work until its result has been recorded.
        if (unique.size >= MAX_ITEMS && unique.all { it.state in protected }) return items
        val kept = if (unique.size < MAX_ITEMS) unique else unique.toMutableList().apply {
            removeAt(indexOfFirst { it.state !in protected })
        }
        return kept + Item(id, action, now)
    }
    fun age(items: List<Item>, now: Long, recover: Boolean = false): List<Item> = items.map {
        when {
            recover && it.state == State.PUBLISH_DISPATCHING -> it.copy(state = State.POSTED_UNCONFIRMED, updatedAt = now, note = "发表请求期间进程中断，可能已点击；请先检查空间，不自动重试")
            recover && it.state == State.FORWARD_DISPATCHING -> it.copy(state = State.FORWARDED_UNCONFIRMED, updatedAt = now, note = "转发请求期间进程中断，可能已发送；请先检查目标聊天，不自动重试")
            recover && it.state == State.PREPARING -> it.copy(state = State.INTERRUPTED, note = "进程已重启，不自动重做")
            it.state in setOf(State.PENDING, State.PREPARING) && now - it.updatedAt !in 0..TTL_MS ->
                it.copy(state = State.EXPIRED, note = "提议超过两小时或设备时间改变")
            it.state == State.DRAFT_READY && now - it.updatedAt !in 0..DRAFT_TTL_MS ->
                it.copy(state = State.EXPIRED, note = "草稿超过24小时或设备时间改变；QQ 可能已清理，请检查后重新准备")
            it.state in setOf(State.POSTED_UNCONFIRMED, State.FORWARDED_UNCONFIRMED) && now - it.updatedAt > UNCONFIRMED_TTL_MS ->
                it.copy(state = State.EXPIRED, note = "结果仍未核验；超过7天已过期归档，不代表成功，不自动重发")
            else -> it
        }
    }
    fun transition(items: List<Item>, id: String, expected: State, next: State, note: String, now: Long = System.currentTimeMillis()): List<Item> {
        val valid = when (expected) {
            State.PENDING -> next in setOf(State.PREPARING, State.CANCELED)
            State.PREPARING -> next in setOf(State.DRAFT_READY, State.CANCELED, State.INTERRUPTED, State.FAILED,
                State.POSTED_UNCONFIRMED, State.PUBLISH_DISPATCHING, State.FORWARD_DISPATCHING, State.FORWARDED_UNCONFIRMED)
            State.PUBLISH_DISPATCHING -> next in setOf(State.PREPARING, State.POSTED_UNCONFIRMED)
            State.FORWARD_DISPATCHING -> next in setOf(State.PREPARING, State.FORWARDED_UNCONFIRMED)
            State.DRAFT_READY -> next in setOf(State.POSTED_UNCONFIRMED,
                State.CANCELED, State.INTERRUPTED, State.FAILED, State.PREPARING)
            State.POSTED_UNCONFIRMED, State.FORWARDED_UNCONFIRMED -> next in setOf(State.REVIEWED, State.CANCELED)
            State.INTERRUPTED, State.FAILED -> next == State.PENDING
            else -> false
        }
        if (!valid) return items
        return items.map { if (it.id == id && it.state == expected) it.copy(state = next, note = note.take(160), updatedAt = now) else it }
    }
    fun encode(items: List<Item>): String = StructuredJson.encode(mapOf("version" to 1, "items" to items.map { item ->
        val action = when (val a = item.action) {
            is ProactivePolicy.Action.PostMoment -> mapOf("action" to "post_moment", "text" to a.text,
                "usesTodayChat" to a.usesTodayChat, "reason" to a.reason, "confidence" to a.confidence)
            is ProactivePolicy.Action.Forward -> mapOf("action" to "forward", "sourceChat" to a.sourceChat, "target" to a.target,
                "texts" to a.texts, "reason" to a.reason, "confidence" to a.confidence)
            ProactivePolicy.Action.None -> error("不能保存空动作")
        }
        mapOf("id" to item.id, "action" to action, "createdAt" to item.createdAt, "state" to item.state.name, "note" to item.note, "updatedAt" to item.updatedAt)
    }))
    fun decode(json: String): List<Item> {
        if (json.isBlank()) return emptyList()
        val root = StructuredJson.obj(json)
        require(root.number("version") == 1L)
        val values = root["items"] as? List<*> ?: error("缺少提议列表")
        require(values.size <= MAX_ITEMS)
        val items = values.map { raw ->
            val o = StructuredJson.obj(StructuredJson.encode(raw))
            val action = ProactivePolicy.parse(StructuredJson.encode(o["action"]))
            require(action != ProactivePolicy.Action.None)
            require(o.text("id") == key(action) && o.number("createdAt") > 0)
            val updatedAt = if ("updatedAt" in o) o.number("updatedAt") else o.number("createdAt")
            require(updatedAt > 0)
            Item(o.text("id"), action, o.number("createdAt"), State.valueOf(o.text("state")), o.text("note").take(160), updatedAt)
        }
        require(items.distinctBy { it.id }.size == items.size)
        return items
    }
}

/** SharedPreferences commits the small bounded queue atomically; excluded from config exports. */
object ProactiveQueueStore {
    private var recovered = false
    @Synchronized fun items(cfg: AppConfig): List<ProactiveQueue.Item> {
        val loaded = runCatching { ProactiveQueue.decode(cfg.proactiveQueueJson) }.getOrElse {
            HistoryLog.add("主动提议队列：读取失败，保留原始数据，停止新提议入队")
            throw IllegalStateException("提议队列无法读取", it)
        }
        val aged = ProactiveQueue.age(loaded, System.currentTimeMillis(), recover = !recovered)
        if (aged != loaded) {
            require(cfg.storeProactiveQueue(ProactiveQueue.encode(aged))) { "队列保存失败" }
            aged.filter { changed -> loaded.firstOrNull { it.id == changed.id } != changed }.forEach {
                HistoryLog.add("主动提议队列：${it.id.take(8)}；${it.state.label}；${it.note}")
            }
        }
        recovered = true
        return aged
    }
    @Synchronized fun enqueue(cfg: AppConfig, action: ProactivePolicy.Action): Boolean {
        val old = items(cfg)
        val updated = ProactiveQueue.add(old, action, System.currentTimeMillis())
        if (updated == old) {
            if (old.size >= ProactiveQueue.MAX_ITEMS) HistoryLog.add("主动提议队列：已达40条上限，请归档旧记录；本次未新增")
            return false
        }
        if (!cfg.storeProactiveQueue(ProactiveQueue.encode(updated))) return false
        old.filter { item -> updated.none { it.id == item.id } }.forEach {
            HistoryLog.add("主动提议队列：容量整理，移出历史记录=${it.id.take(8)}；${it.state.label}；${it.note}")
        }
        return true
    }
    @Synchronized fun change(cfg: AppConfig, id: String, expected: ProactiveQueue.State, next: ProactiveQueue.State, note: String): Boolean {
        val old = items(cfg)
        val updated = ProactiveQueue.transition(old, id, expected, next, note)
        return updated != old && cfg.storeProactiveQueue(ProactiveQueue.encode(updated))
    }
}
