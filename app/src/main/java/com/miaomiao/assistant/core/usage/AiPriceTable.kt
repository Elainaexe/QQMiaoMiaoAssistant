package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.AiTokenUsage
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.util.Locale

/** Prices are user supplied CNY per million tokens. No vendor price is silently assumed. */
object AiPriceTable {
    /** Manually applied reference, verified against official pricing on 2026-11-30. */
    fun officialFlashPeak(base: String, model: String): Price? = runCatching {
        val uri = URI(base.trim())
        val path = uri.path.orEmpty().trimEnd('/')
        if (uri.scheme != "https" || !uri.host.equals("api.deepseek.com",true) ||
            uri.userInfo != null || uri.port !in setOf(-1,443) || uri.query != null || uri.fragment != null ||
            path !in setOf("","/v1","/chat/completions","/v1/chat/completions") ||
            model.trim() !in setOf("deepseek-flash","deepseek-v4-flash","deepseek-v4-flash-vision-exp")) null
        else Price("0.04","2","8")
    }.getOrNull()
    data class Price(val hit: String, val miss: String, val output: String,
                     val write: String? = null, val writeHour: String? = null) {
        init { listOfNotNull(hit, miss, output, write, writeHour).forEach { require(rate(it) != null) } }
    }
    fun readPrice(entry: Map<*, *>): Price = Price(entry["hit"] as String, entry["miss"] as String,
        entry["output"] as String, entry["write"] as? String, entry["writeHour"] as? String)
    fun priceEntry(price: Price): Map<String, String> = linkedMapOf("hit" to price.hit, "miss" to price.miss,
        "output" to price.output).apply {
        price.write?.let { put("write", it) }; price.writeHour?.let { put("writeHour", it) }
    }

    fun cacheWriteProblem(price: Price?, usage: AiTokenUsage): String? {
        if (usage.cacheWrite <= 0) return null
        if (usage.costUnavailable) return "Claude 缓存写入明细不完整或不一致"
        val five = usage.cacheWrite5m; val hour = usage.cacheWrite1h
        if (five == null || hour == null) return if (price?.write == null || price.writeHour == null)
            "Claude 缓存写入未定价（服务未给时长明细，需填写两档写入价）" else null
        return when {
            five > 0 && price?.write == null -> "Claude 缓存写入未定价（5分钟）"
            hour > 0 && price?.writeHour == null -> "Claude 缓存写入未定价（1小时）"
            else -> null
        }
    }
    fun rate(raw: String): BigDecimal? = raw.trim().toBigDecimalOrNull()?.takeIf {
        it.signum() >= 0 && it <= BigDecimal("1000000") && it.scale() <= 6
    }
    fun yuanMicros(raw: String): Long? = rate(raw)?.movePointRight(6)?.longValueExact()
    fun money(micros: Long): String = if (micros in 1..99) "¥" + BigDecimal.valueOf(micros,6).stripTrailingZeros().toPlainString()
        else "¥" + BigDecimal.valueOf(micros, 6).setScale(4, RoundingMode.HALF_UP).toPlainString()

    fun key(base: String, model: String): String {
        val uri = URI(base.trim())
        // The old AstrBot key namespace remains readable for imported historical price rows only.
        require(uri.scheme in setOf("http", "https", "astrbot") && !uri.host.isNullOrBlank() && uri.userInfo == null)
        val port = if (uri.port < 0 || uri.scheme == "https" && uri.port == 443 || uri.scheme == "http" && uri.port == 80) "" else ":${uri.port}"
        return uri.scheme.lowercase(Locale.ROOT) + "://" + uri.host.lowercase(Locale.ROOT) + port +
            uri.path.orEmpty().trimEnd('/').removeSuffix("/chat/completions") + "|" + model.trim()
    }

    /** One token at ¥1/million costs one microyuan. Missing cache details use the miss rate. */
    fun costMicros(price: Price, usage: AiTokenUsage): Long? {
        if (usage.costUnavailable) return null
        val prompt = usage.prompt ?: return null
        val completion = usage.completion ?: return null
        val hit = usage.cacheHit ?: usage.cacheMiss?.takeIf { it <= prompt }?.let { prompt - it } ?: 0L
        if (prompt < 0 || completion < 0 || hit !in 0..prompt) return null
        if (usage.cacheMiss != null && usage.cacheMiss != prompt - hit) return null
        val write = usage.cacheWrite
        if (write !in 0..(prompt-hit)) return null
        if (cacheWriteProblem(price,usage) != null) return null
        val writeCost = if (write == 0L) BigDecimal.ZERO else {
            val five = usage.cacheWrite5m; val hour = usage.cacheWrite1h
            if (five == null || hour == null) {
                // Older responses omit TTL detail. Both rates required; conservatively use the higher one.
                BigDecimal.valueOf(write).multiply(maxOf(rate(price.write!!)!!,rate(price.writeHour!!)!!))
            } else {
                if (five < 0 || hour < 0 || five > write || hour != write-five) return null
                BigDecimal.valueOf(five).multiply(price.write?.let(::rate) ?: BigDecimal.ZERO) +
                    BigDecimal.valueOf(hour).multiply(price.writeHour?.let(::rate) ?: BigDecimal.ZERO)
            }
        }
        return runCatching {
            BigDecimal.valueOf(hit).multiply(rate(price.hit)) +
                BigDecimal.valueOf(prompt - hit - write).multiply(rate(price.miss)) +
                BigDecimal.valueOf(completion).multiply(rate(price.output)) + writeCost
        }.getOrNull()?.let { runCatching { it.setScale(0, RoundingMode.CEILING).longValueExact() }.getOrNull() }
    }

    fun reserveMicros(price: Price, promptUpperBound: Long, maxOutput: Long): Long =
        (BigDecimal.valueOf(promptUpperBound.coerceAtLeast(0)).multiply(listOfNotNull(rate(price.hit), rate(price.miss),
            price.write?.let(::rate), price.writeHour?.let(::rate)).maxOrNull()!!) +
            BigDecimal.valueOf(maxOutput.coerceAtLeast(0)).multiply(rate(price.output)))
            .multiply(BigDecimal("1.2")).setScale(0, RoundingMode.CEILING).longValueExact()
}
