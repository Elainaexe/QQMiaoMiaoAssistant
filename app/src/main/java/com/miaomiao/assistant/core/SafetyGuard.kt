package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import java.util.Calendar
import kotlin.random.Random

/**
 * 守护引擎：频率限制、随机延迟、夜间时段、黑名单、紧急停止。
 * 目标是让自动化行为尽量"像人"，降低被腾讯风控的概率。
 */
object SafetyGuard {

    private val rnd = Random.Default

    @Volatile private var sentInWindow = 0
    private var windowStart = 0L

    /** 是否允许发送（自动回复/打招呼用） */
    fun canSend(cfg: AppConfig): Boolean {
        if (cfg.emergencyStop) return false
        if (cfg.nightMode && isNightTime(cfg)) return false
        return rateLimitOk(cfg)
    }

    /** 是否允许改写（改写输入框用；只是改输入框内容，不算发消息，不参与发送限频） */
    fun canRewrite(cfg: AppConfig): Boolean {
        if (!ReplyModePolicy.allowsRewrite(cfg.replyMode) || cfg.emergencyStop) return false
        if (cfg.nightMode && isNightTime(cfg)) return false
        return true
    }

    fun replyBlocked(cfg: AppConfig, text: String, chatName: String) =
        cfg.replyLists.blocks(cfg.blacklist, text, chatName)

    fun replyAllowed(cfg: AppConfig, chatName: String) = cfg.replyLists.allows(cfg.whitelist, chatName)

    /** 文本或聊天对象名是否命中黑名单 */
    fun isBlacklisted(cfg: AppConfig, text: String, chatName: String): Boolean =
        cfg.blacklist.any { w ->
            w.isNotBlank() && (text.contains(w) || chatName.contains(w))
        }

    /** 默认敏感词：涉及钱财/紧急/家人出事等，自动卖萌回复极易翻车，一律不自动回 */
    private val SENSITIVE_DEFAULT = listOf(
        "借钱", "还钱", "转账", "打钱", "要钱", "欠钱", "还款", "借款", "贷款",
        "支付宝", "微信红包", "红包", "付款", "二维码",
        "住院", "出事", "车祸", "急救", "医院", "手术", "去世", "抢救", "报警", "警察",
        "分手", "离婚", "遗书", "自杀"
    )

    /** 收到消息是否命中敏感词（紧急/钱财类），用于拦截自动回复避免翻车 */
    fun isSensitive(text: String): Boolean =
        SENSITIVE_DEFAULT.any { text.contains(it) }

    fun generatedReplyIssue(incoming: String, answer: String): AiChatStylePolicy.Issue? {
        if (isSensitive(incoming) || !isSensitive(answer)) return null
        return AiChatStylePolicy.Issue("unsafe_reply", "回复自行引入了钱款、紧急事件或重大个人变故。删去这些无关情节，简短回应原话，不用谐音或拆字规避。", blocking = true)
    }

    /** 白名单：为空=不限；非空=只有名单内的聊天对象才允许自动回复 */
    fun isWhitelisted(cfg: AppConfig, chatName: String): Boolean {
        val wl = cfg.whitelist
        if (wl.isEmpty()) return true
        return wl.any { w -> w.isNotBlank() && chatName.contains(w.trim()) }
    }

    /** 记录一次发送/改写（用于频率统计） */
    fun recordSent() {
        synchronized(this) { sentInWindow++ }
    }

    /** 滑动窗口限频：每分钟最多 rateLimitPerMinute 次 */
    private fun rateLimitOk(cfg: AppConfig): Boolean = synchronized(this) {
        val now = System.currentTimeMillis()
        if (now - windowStart > 60_000) {
            windowStart = now
            sentInWindow = 0
        }
        sentInWindow < cfg.rateLimitPerMinute.coerceAtLeast(1)
    }

    /** 在 [minDelayMs, maxDelayMs] 之间随机取一个延迟 */
    fun nextDelayMs(cfg: AppConfig): Long {
        val min = cfg.minDelayMs.coerceAtLeast(100L)
        val max = cfg.maxDelayMs.coerceAtLeast(min)
        val range = max - min + 1
        return min + (rnd.nextLong() and Long.MAX_VALUE) % range
    }

    /** 是否处于夜间禁用时段（支持跨天，如 22:00 - 07:00） */
    fun isNightTime(cfg: AppConfig): Boolean {
        if (!cfg.nightMode) return false
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val start = parseHm(cfg.nightStart)
        val end = parseHm(cfg.nightEnd)
        return if (start <= end) nowMin in start until end
        else nowMin >= start || nowMin < end
    }

    private fun parseHm(s: String): Int {
        val p = s.split(":")
        return (p.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (p.getOrNull(1)?.toIntOrNull() ?: 0)
    }
}
