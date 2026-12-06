package com.miaomiao.assistant.core

/** Group-name gate and rate limits for optional AI participation. */
class AiGroupGate {
    private val lastReplyAt = LinkedHashMap<String, Long>()
    private val replyTimes = LinkedHashMap<String, ArrayDeque<Long>>()

    enum class Gate { NONE, NAME, BLACKLIST, WHITELIST, COOLDOWN, FLOOD, HOURLY }
    data class Decision(val allowed: Boolean, val reason: String, val gate: Gate = Gate.NONE,
                        val retryAfterSec: Long = 0, val mentionBypassedCooldown: Boolean = false)

    @Synchronized
    fun check(
        chat: String,
        blacklist: List<String>,
        whitelist: List<String>,
        whitelistOnly: Boolean,
        now: Long,
        cooldownSec: Int,
        floodGuardSec: Int,
        maxPerHour: Int,
        rateKey: String = chat,
        mentioned: Boolean = false
    ): Decision {
        val name = clean(chat)
        if (name.isEmpty()) return Decision(false, "群名为空", Gate.NAME)
        val blocked = blacklistDecision(name, blacklist)
        if (!blocked.allowed) return blocked
        if (whitelistOnly) {
            val matched = matchEntry(name, whitelist)
            if (matched == null) return Decision(false, "AI 群名单里没有「$name」", Gate.WHITELIST)
            val kind = if (clean(matched) == name) "完全一样" else "开头一样"
            val limit = cooldownAllows(clean(rateKey), now, cooldownSec, floodGuardSec, maxPerHour, mentioned)
            return if (limit.allowed) limit.copy(reason = "在群名单里（$kind：${matched.trim()}）" + limit.reason) else limit
        }
        val limit = cooldownAllows(clean(rateKey), now, cooldownSec, floodGuardSec, maxPerHour, mentioned)
        return if (limit.allowed) limit.copy(reason = "群聊设置允许" + limit.reason) else limit
    }

    /** 返回白名单中命中的具体条目；双向前缀匹配兼容 QQ 列表截断的群名。 */
    fun matchEntry(chat: String, entries: List<String>): String? {
        val name = clean(chat)
        if (name.isEmpty()) return null
        val candidates = entries.map { it to clean(it) }.filter { it.second.isNotEmpty() }
        candidates.firstOrNull { it.second == name }?.let { return it.first }
        val prefixes = candidates.filter { (_, candidate) ->
            name.startsWith(candidate) || candidate.startsWith(name)
        }
        return if (prefixes.size == 1) prefixes.first().first else null
    }

    fun whitelistDecision(chat: String, whitelist: List<String>, whitelistOnly: Boolean): Decision {
        val name = clean(chat)
        if (!whitelistOnly) return Decision(true, "没开启 AI 群名单限制")
        val matched = matchEntry(name, whitelist)
            ?: return Decision(false, "AI 群名单里没有「$name」", Gate.WHITELIST)
        val kind = if (clean(matched) == name) "完全一样" else "开头一样"
        return Decision(true, "在群名单里（$kind：${matched.trim()}）")
    }

    fun blacklistDecision(chat: String, blacklist: List<String>): Decision =
        if (matches(clean(chat), blacklist)) Decision(false, "这个群在 AI 黑名单里", Gate.BLACKLIST)
        else Decision(true, "没有命中 AI 群黑名单")

    private fun cooldownAllows(
        name: String, now: Long, cooldownSec: Int, floodGuardSec: Int, maxPerHour: Int, mentioned: Boolean
    ): Decision {
        val last = lastReplyAt[name]
        fun remaining(duration: Long): Long = last?.let { (duration - (now - it)).coerceAtLeast(0L) } ?: 0L
        fun seconds(ms: Long) = (ms + 999L) / 1000L
        // Report the strongest active limit. A mention never bypasses the hourly/flood guards.
        val times = replyTimes.getOrPut(name) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() >= 60 * 60_000L) times.removeFirst()
        if (maxPerHour > 0 && times.size >= maxPerHour) {
            val releaseAt = times.elementAt(times.size - maxPerHour)
            val retry = seconds((3_600_000L - (now - releaseAt)).coerceAtLeast(0))
            return Decision(false, "群每小时上限 ${times.size}/$maxPerHour，剩 ${retry}s", Gate.HOURLY, retry)
        }
        val flood = remaining(floodGuardSec.coerceAtLeast(0) * 1000L)
        if (flood > 0) return Decision(false, "群防刷屏间隔剩 ${seconds(flood)}s（设置 ${floodGuardSec}s）", Gate.FLOOD, seconds(flood))
        val cooldown = cooldownSec.coerceAtLeast(0) * 1000L
        val wait = remaining(cooldown)
        if (wait > 0 && !mentioned) return Decision(false, "群 AI 冷却剩 ${seconds(wait)}s（设置 ${cooldownSec}s）", Gate.COOLDOWN, seconds(wait))
        return Decision(true, if (wait > 0) "；本轮已确认 @，跳过群 AI 冷却 ${seconds(wait)}s，保留防刷屏和上限" else "",
            mentionBypassedCooldown = wait > 0)
    }

    fun allowed(
        chat: String,
        blacklist: List<String>,
        whitelist: List<String>,
        whitelistOnly: Boolean,
        now: Long,
        cooldownSec: Int,
        floodGuardSec: Int,
        maxPerHour: Int
    ): Boolean = check(chat, blacklist, whitelist, whitelistOnly, now, cooldownSec, floodGuardSec, maxPerHour).allowed

    @Synchronized fun markSent(chat: String, now: Long) {
        val name = clean(chat)
        if (name.isEmpty()) return
        lastReplyAt[name] = now
        val times = replyTimes.getOrPut(name) { ArrayDeque() }
        times.addLast(now)
        while (times.isNotEmpty() && now - times.first() >= 60 * 60_000L) times.removeFirst()
    }

    // 黑名单命中任意候选都应拒绝；白名单才要求前缀能唯一识别。
    private fun matches(name: String, entries: List<String>): Boolean = entries.any {
        val candidate = clean(it)
        candidate.isNotEmpty() && (name.startsWith(candidate) || candidate.startsWith(name))
    }

    private fun clean(value: String): String = value.replace("\u200B", "").replace("\u200C", "").replace("\u200D", "").trim()
}
