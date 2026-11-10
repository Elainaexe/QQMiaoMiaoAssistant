package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import java.util.UUID

/** Persisted BEFORE the final QQ click. A request consumes cooldown even if its result is unknown. */
object ProactiveDispatchLedger {
    const val MAX_TARGETS = 256
    data class Ledger(val postAt: Long = 0L, val postText: String = "", val forwards: Map<String, Long> = emptyMap(),
                      val postToken: String = "", val forwardTokens: Map<String, String> = emptyMap())
    data class Ticket(val id: String, val target: String?, val previousAt: Long, val previousText: String = "")
    data class Reservation(val ledger: Ledger? = null, val reason: String = "", val ticket: Ticket? = null)

    fun context(ledger: Ledger, base: ProactivePolicy.Context): ProactivePolicy.Context =
        base.copy(lastPostAtMs = ledger.postAt, lastPostText = ledger.postText, lastForwardAtByTarget = ledger.forwards)

    fun reserve(old: Ledger, action: ProactivePolicy.Action, settings: ProactivePolicy.Settings, now: Long): Reservation {
        if (now <= 0) return Reservation(reason = "设备时间无效")
        return when (action) {
            is ProactivePolicy.Action.PostMoment -> {
                if (!settings.enabled || !settings.postEnabled) Reservation(reason = "说说发表开关关闭")
                else if (old.postAt > 0 && (now < old.postAt || now - old.postAt < settings.postMinIntervalMs))
                    Reservation(reason = "距离上次发表请求不足最短间隔，未核验请求也计入")
                else {
                    val ticket = Ticket(UUID.randomUUID().toString(), null, old.postAt, old.postText)
                    Reservation(old.copy(postAt = now, postText = action.text, postToken = ticket.id), ticket = ticket)
                }
            }
            is ProactivePolicy.Action.Forward -> {
                val last = old.forwards[action.target] ?: 0L
                val kept = old.forwards.filterValues { it > now || now - it < maxOf(settings.forwardMinIntervalMs, 24 * 60 * 60_000L) }
                when {
                    !settings.enabled || !settings.forwardEnabled -> Reservation(reason = "转发开关关闭")
                    ProactivePolicy.isBlockedForwardTarget(action.target) -> Reservation(reason = "该会话禁止作为转发目标")
                    last > 0 && (now < last || now - last < settings.forwardMinIntervalMs) ->
                        Reservation(reason = "同一目标未到转发请求最短间隔，未核验请求也计入")
                    action.target !in kept && kept.size >= MAX_TARGETS -> Reservation(reason = "转发间隔记录已满，未执行")
                    else -> {
                        val ticket = Ticket(UUID.randomUUID().toString(), action.target, last)
                        Reservation(old.copy(forwards = kept + (action.target to now),
                            forwardTokens = old.forwardTokens.filterKeys { it in kept } + (action.target to ticket.id)), ticket = ticket)
                    }
                }
            }
            ProactivePolicy.Action.None -> Reservation(reason = "没有可执行动作")
        }
    }

    /** Only a definite ACTION_CLICK=false may release. Exceptions and process death retain the reservation.
     * Clear the token on release so neither replay nor an older ticket can release subsequent work. */
    fun release(current: Ledger, ticket: Ticket): Ledger? = if (ticket.target == null) {
        if (ticket.id.isBlank() || current.postToken != ticket.id) null
        else current.copy(postAt = ticket.previousAt, postText = ticket.previousText, postToken = "")
    } else {
        if (ticket.id.isBlank() || current.forwardTokens[ticket.target] != ticket.id) null
        else current.copy(forwards = if (ticket.previousAt > 0) current.forwards + (ticket.target to ticket.previousAt)
            else current.forwards - ticket.target, forwardTokens = current.forwardTokens - ticket.target)
    }

    fun encode(ledger: Ledger): String = StructuredJson.encode(mapOf("version" to 2,
        "postAt" to ledger.postAt, "postText" to ledger.postText, "forwards" to ledger.forwards,
        "postToken" to ledger.postToken, "forwardTokens" to ledger.forwardTokens))

    fun decode(json: String): Ledger {
        if (json.isBlank()) return Ledger()
        val root = StructuredJson.obj(json)
        val version = root.number("version")
        require(version in 1L..2L)
        val raw = root["forwards"] as? Map<*, *> ?: error("缺少转发间隔记录")
        require(raw.size <= MAX_TARGETS)
        val forwards = raw.entries.associate { (name, at) ->
            require(name is String && name.isNotBlank() && at is Number && at.toLong() > 0)
            name to at.toLong()
        }
        val postAt = root.number("postAt")
        require(postAt >= 0)
        val tokens = if (version == 1L) emptyMap() else {
            val rawTokens = root["forwardTokens"] as? Map<*, *> ?: error("缺少派发令牌")
            require(rawTokens.size <= MAX_TARGETS)
            rawTokens.entries.associate { (name, token) ->
                require(name is String && name in forwards && token is String && token.isNotBlank())
                name to token
            }
        }
        return Ledger(postAt, root.text("postText"), forwards, root.text("postToken"), tokens)
    }
}

object ProactiveDispatchStore {
    @Synchronized fun context(cfg: AppConfig, base: ProactivePolicy.Context): ProactivePolicy.Context {
        val ledger = ProactiveDispatchLedger.decode(cfg.proactiveDispatchJson)
        return ProactiveDispatchLedger.context(ledger, base)
    }

    /** A ticket means saved. On unreadable storage fail closed, preserving the original bytes. */
    @Synchronized fun reserve(cfg: AppConfig, action: ProactivePolicy.Action, now: Long = System.currentTimeMillis()): ProactiveDispatchLedger.Reservation =
        runCatching {
            val old = ProactiveDispatchLedger.decode(cfg.proactiveDispatchJson)
            val result = ProactiveDispatchLedger.reserve(old, action, ProactivePolicy.settings(cfg), now)
            val next = result.ledger ?: return@runCatching result
            if (cfg.storeProactiveDispatch(ProactiveDispatchLedger.encode(next))) result
            else ProactiveDispatchLedger.Reservation(reason = "发送请求记录保存失败，未点击 QQ")
        }.getOrElse { ProactiveDispatchLedger.Reservation(reason = "发送请求记录读取失败，已保留数据，未点击 QQ") }

    @Synchronized fun release(cfg: AppConfig, ticket: ProactiveDispatchLedger.Ticket): Boolean = runCatching {
        val current = ProactiveDispatchLedger.decode(cfg.proactiveDispatchJson)
        val next = ProactiveDispatchLedger.release(current, ticket) ?: return@runCatching false
        cfg.storeProactiveDispatch(ProactiveDispatchLedger.encode(next))
    }.getOrDefault(false)
}
