package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.AiTokenUsage
import com.miaomiao.assistant.core.StructuredJson
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class AiUsageKind(val label: String) { AUTO_REPLY("自动回复"), REVIEW("审稿/补救"), TRIAL("试聊"), DIRECT_CHAT("独立对话"), OTHER("其他"), CONNECTION_TEST("连接测试") }

data class AiUsageDay(val date: String, val attempts: Long = 0, val requests: Long = 0,
    val prompt: Long = 0, val completion: Long = 0, val total: Long = 0, val cacheHit: Long = 0,
    val cacheUnknown: Long = 0, val costMicros: Long = 0, val uncertainMicros: Long = 0,
    val unpriced: Long = 0, val unknownUsage: Long = 0, val reserved: Long = 0,
    val kinds: Map<String, Long> = emptyMap(), val cacheWriteUnpriced: Long = 0)

/** Atomic journal. The storage callback must durably commit before returning. Never stores bodies or keys. */
class AiUsageMeter(private val read: () -> String?, private val write: (String) -> Boolean,
                   private val clock: () -> Long = System::currentTimeMillis) {
    data class Ticket(val id: String, val date: String, val kind: AiUsageKind, val amount: Long, val price: AiPriceTable.Price?)
    data class Reservation(val ticket: Ticket? = null, val reason: String? = null)
    private data class Pending(val ticket: Ticket, var sent: Boolean = false)
    private val days = linkedMapOf<String, AiUsageDay>()
    private val pending = linkedMapOf<String, Pending>()
    private var loaded = false
    private var fault = false
    private fun date() = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(clock()))
    private fun num(m: Map<*, *>, key: String) = (m[key] as? Number)?.toLong()?.coerceAtLeast(0) ?: 0L

    private fun load() {
        if (loaded) { check(!fault) { AiMoneyCopy.pick(AiMoneyCopy.Scene.LEDGER_BROKEN) }; return }
        loaded = true
        try {
            val raw = read() ?: return
            val root = StructuredJson.obj(raw)
            require((root["version"] as? Number)?.toInt() == 1 && root["days"] is List<*> && root["pending"] is List<*>)
            (root["days"] as? List<*>)?.forEach { value ->
                val m = value as Map<*, *>; val day = m["date"] as String
                require(day.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
                val kinds = (m["kinds"] as? Map<*, *>)?.entries?.associate { it.key as String to (it.value as Number).toLong() }.orEmpty()
                days[day] = AiUsageDay(day, num(m,"attempts"), num(m,"requests"), num(m,"prompt"), num(m,"completion"), num(m,"total"),
                    num(m,"cacheHit"), num(m,"cacheUnknown"), num(m,"cost"), num(m,"uncertain"), num(m,"unpriced"), num(m,"unknown"), kinds = kinds, cacheWriteUnpriced = num(m,"cacheWriteUnpriced"))
            }
            // A process may have died after transmitting. Keep those reservations as uncertain, never as a bill.
            (root["pending"] as? List<*>)?.forEach { value ->
                val m = value as Map<*, *>; val day = m["date"] as String
                if (m["sent"] == true) {
                    val old = days[day] ?: AiUsageDay(day)
                    days[day] = old.copy(uncertainMicros = old.uncertainMicros + num(m,"amount"), unknownUsage = old.unknownUsage + 1,
                        unpriced = old.unpriced + if (m["priced"] == true) 0 else 1)
                }
            }
            save()
        } catch (e: Exception) { fault = true; throw IllegalStateException("用量记录无法读取，已暂停 AI 请求，未覆盖原记录", e) }
    }

    private fun save() {
        val keep = (days.keys + date()).sortedDescending().take(30).toSet() + pending.values.map { it.ticket.date }
        days.keys.retainAll(keep)
        val encoded = StructuredJson.encode(mapOf("version" to 1, "days" to days.values.map { d -> mapOf(
            "date" to d.date, "attempts" to d.attempts, "requests" to d.requests, "prompt" to d.prompt,
            "completion" to d.completion, "total" to d.total, "cacheHit" to d.cacheHit, "cacheUnknown" to d.cacheUnknown,
            "cost" to d.costMicros, "uncertain" to d.uncertainMicros, "unpriced" to d.unpriced, "unknown" to d.unknownUsage, "cacheWriteUnpriced" to d.cacheWriteUnpriced, "kinds" to d.kinds) },
            "pending" to pending.values.map { p -> mapOf("id" to p.ticket.id, "date" to p.ticket.date,
                "amount" to p.ticket.amount, "priced" to (p.ticket.price != null), "sent" to p.sent) }))
        if (!runCatching { write(encoded) }.getOrDefault(false)) { fault = true; error("用量记录保存失败，已暂停 AI 请求") }
    }

    @Synchronized fun today(): AiUsageDay { load(); return snapshot(date()) }
    private fun snapshot(day: String): AiUsageDay = (days[day] ?: AiUsageDay(day)).copy(
        reserved = pending.values.filter { it.ticket.date == day }.sumOf { it.ticket.amount })
    @Synchronized fun recent(count: Int): List<AiUsageDay> { load(); return days.keys.sortedDescending().take(count.coerceIn(1,30)).map(::snapshot) }

    @Synchronized fun reserve(kind: AiUsageKind, price: AiPriceTable.Price?, amount: Long, limit: Long): Reservation {
        load(); val d = today()
        val used = d.costMicros + d.uncertainMicros + d.reserved
        if (limit > 0) {
            if (price == null) return Reservation(reason = AiBudgetDiagnostics.Stop.UNPRICED.reason)
            if (d.unpriced > 0) return Reservation(reason = AiBudgetDiagnostics.Stop.UNKNOWN.reason)
            if (amount > limit || used > limit - amount) return Reservation(reason =
                AiBudgetDiagnostics.Stop.RESERVE_LOW.reason + "；已结算=${AiPriceTable.money(d.costMicros)}" +
                    "；待确认及预留=${AiPriceTable.money(d.uncertainMicros + d.reserved)}" +
                    "；本次预留=${AiPriceTable.money(amount)}；上限=${AiPriceTable.money(limit)}")
        }
        require(amount >= 0 && pending.size < 100) { "待处理 AI 请求过多" }
        val ticket = Ticket(UUID.randomUUID().toString(), d.date, kind, amount, price)
        pending[ticket.id] = Pending(ticket)
        days[d.date] = d.copy(attempts = d.attempts + 1, reserved = 0)
        save(); return Reservation(ticket)
    }

    @Synchronized fun sent(ticket: Ticket) { load(); pending[ticket.id]?.let { it.sent = true; save() } }

    /** Real usage is charged even if answer validation/cancellation fails after the response arrives. */
    @Synchronized fun settle(ticket: Ticket, usage: AiTokenUsage?, httpCode: Int): Long? {
        load(); val p = pending.remove(ticket.id) ?: return null
        val d = days[ticket.date] ?: AiUsageDay(ticket.date)
        val cost = usage?.let { u -> ticket.price?.let { AiPriceTable.costMicros(it,u) } }
        val hit = usage?.prompt?.let { prompt -> usage.cacheHit?.takeIf { it in 0..prompt }
            ?: usage.cacheMiss?.takeIf { it in 0..prompt }?.let { prompt-it } }
        val uncertain = cost == null && (usage != null || p.sent && (httpCode < 0 || httpCode in 200..299))
        days[ticket.date] = d.copy(
            requests = d.requests + if (httpCode in 200..299) 1 else 0,
            prompt = d.prompt + (usage?.prompt ?: 0), completion = d.completion + (usage?.completion ?: 0),
            total = d.total + (usage?.total ?: if (usage?.prompt != null && usage.completion != null) usage.prompt + usage.completion else 0),
            cacheHit = d.cacheHit + (hit ?: 0),
            cacheUnknown = d.cacheUnknown + if (usage?.prompt != null && hit == null) 1 else 0,
            costMicros = d.costMicros + (cost ?: 0), uncertainMicros = d.uncertainMicros + if (uncertain) ticket.amount else 0,
            unpriced = d.unpriced + if (uncertain && ticket.price == null) 1 else 0,
            unknownUsage = d.unknownUsage + if (uncertain) 1 else 0,
            cacheWriteUnpriced = d.cacheWriteUnpriced + if (usage != null && AiPriceTable.cacheWriteProblem(ticket.price,usage) != null) 1 else 0,
            kinds = d.kinds + (ticket.kind.name to ((d.kinds[ticket.kind.name] ?: 0) + 1)))
        save(); return cost
    }

    @Synchronized fun resetToday(): Boolean {
        load(); if (pending.values.any { it.ticket.date == date() }) return false
        days[date()] = AiUsageDay(date()); save(); return true
    }
}
