package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import java.security.MessageDigest
import java.util.Calendar

/** 模型只能提议，本地护栏决定能否进入执行阶段。 */
object ProactivePolicy {
    private val blockedForwardTargets = setOf(
        "超时空辉夜姬『星落月读』",
        "全方位深入研究探讨群主地球online总部观察发展群主现状及未来变化趋势",
        "我的电脑"
    )

    fun isBlockedForwardTarget(name: String): Boolean {
        val normalized = name.trim().replace(Regex("[,，]\\s*\\d+人$"), "").lowercase()
        return normalized in blockedForwardTargets
    }

    sealed class Action {
        data object None : Action()
        data class PostMoment(val text: String, val reason: String, val confidence: Double, val usesTodayChat: Boolean = false) : Action()
        data class Forward(val sourceChat: String, val texts: List<String>, val target: String, val reason: String, val confidence: Double) : Action()
    }
    data class Settings(
        val enabled: Boolean = false, val postEnabled: Boolean = false, val forwardEnabled: Boolean = false,
        val quoteTodayChat: Boolean = true, val countdownEnabled: Boolean = true, val timeWindowEnabled: Boolean = true,
        val startHour: Int = 8, val endHour: Int = 23,
        val postMinIntervalMs: Long = 20 * 60_000L, val forwardMinIntervalMs: Long = 10 * 60_000L,
        val allowPrivateForward: Boolean = true, val sensitiveGuard: Boolean = true, val targetGuard: Boolean = true
    )
    data class Target(val name: String, val interactedRecently: Boolean = false, val pinned: Boolean = false)
    data class Context(
        val nowMs: Long = System.currentTimeMillis(), val lastPostAtMs: Long = 0L, val lastPostText: String = "",
        val lastForwardAtByTarget: Map<String, Long> = emptyMap(), val targets: List<Target> = emptyList(),
        val sourceIsPrivate: Boolean? = null, val quotedNames: List<String> = emptyList(),
        val sourceChat: String = "", val sourceTexts: List<String> = emptyList(),
        val forwardedMessageKeys: Set<String> = emptySet()
    )
    data class GuardResult(val allowed: Boolean, val action: Action = Action.None, val reason: String)
    data class Decision(val action: Action, val reason: String)

    fun settings(cfg: AppConfig) = Settings(cfg.proactiveEnabled, cfg.proactivePostEnabled, cfg.proactiveForwardEnabled,
        cfg.proactiveQuoteToday, cfg.proactiveCountdown, cfg.proactiveTimeWindow, cfg.proactiveStartHour, cfg.proactiveEndHour,
        cfg.proactivePostIntervalMin.toLong() * 60_000L, cfg.proactiveForwardIntervalMin.toLong() * 60_000L,
        cfg.proactiveAllowPrivateForward, cfg.proactiveSensitiveGuard, cfg.proactiveTargetGuard)

    fun parse(raw: String?): Action = decision(raw).action
    fun decision(raw: String?): Decision = runCatching {
        val clean = raw.orEmpty().trim().removePrefix("```json").removePrefix("```JSON").removePrefix("```").removeSuffix("```").trim()
        val o = StructuredJson.obj(clean)
        val reason = o.text("reason").take(200)
        val kind = o.text("action")
        if (kind == "none") return@runCatching Decision(Action.None, reason.ifBlank { "AI 决定不行动" })
        val confidence = (o["confidence"] as? Number)?.toDouble() ?: error("缺少数值 confidence")
        require(confidence.isFinite() && confidence in 0.0..1.0)
        if (confidence < 0.5) return@runCatching Decision(Action.None, "置信度 $confidence 低于 0.5；$reason")
        val action = when (kind) {
            "post_moment" -> {
                val text = o.text("text").trim(); require(text.isNotEmpty())
                Action.PostMoment(text, reason, confidence, o.flag("usesTodayChat"))
            }
            "forward" -> {
                val texts = (o["texts"] as? List<*>)?.map { require(it is String && it.isNotBlank()); it.trim() } ?: error("缺少 texts")
                require(texts.size == 1 && o.text("sourceChat").isNotBlank() && o.text("target").isNotBlank())
                Action.Forward(o.text("sourceChat"), texts, o.text("target"), reason, confidence)
            }
            else -> error("未知 action")
        }
        Decision(action, reason)
    }.getOrElse { Decision(Action.None, "解析失败：${it.message.orEmpty().take(80)}") }

    fun guard(action: Action, settings: Settings, context: Context): GuardResult {
        fun deny(reason: String) = GuardResult(false, reason = reason)
        if (!settings.enabled) return deny("主动行为总开关关闭")
        if (settings.timeWindowEnabled && !insideWindow(context.nowMs, settings.startHour, settings.endHour)) return deny("不在允许的主动行为时段")
        return when (action) {
            Action.None -> deny("AI 决定不执行主动行为")
            is Action.PostMoment -> {
                if (!settings.postEnabled) return deny("AI 发说说开关关闭")
                if (!action.confidence.isFinite() || action.confidence !in 0.5..1.0) return deny("置信度不足")
                if (action.usesTodayChat && !settings.quoteTodayChat) return deny("引用当天聊天内容开关关闭")
                if (action.text.isBlank() || action.text.length > 200) return deny("说说为空或超过 200 字")
                if (settings.sensitiveGuard && sensitive(action.text)) return deny("说说含敏感字段或链接")
                val clean = sanitizeQuotedText(action.text, context.quotedNames)
                if (context.lastPostAtMs > 0 && context.nowMs - context.lastPostAtMs < settings.postMinIntervalMs) return deny("距离上次说说不足最短间隔")
                if (duplicate(clean, context.lastPostText)) return deny("说说与上一条过于相似")
                GuardResult(true, action.copy(text = clean), "通过本地护栏")
            }
            is Action.Forward -> {
                if (!settings.forwardEnabled) return deny("AI 转发开关关闭")
                if (!action.confidence.isFinite() || action.confidence !in 0.5..1.0) return deny("置信度不足")
                if (action.sourceChat.isBlank() || action.target.isBlank() || action.sourceChat == action.target) return deny("转发来源或目标无效")
                if (isBlockedForwardTarget(action.target)) return deny("该会话被设置为禁止转发目标")
                if (action.texts.size != 1 || action.texts.any { it.isBlank() || it.length > 200 }) return deny("当前只接通单条纯文本转发")
                if (context.sourceIsPrivate == null || context.sourceChat != action.sourceChat) return deny("无法确认转发来源和类型")
                if (context.sourceIsPrivate && !settings.allowPrivateForward) return deny("转发私聊内容开关关闭")
                if (action.texts.any { it !in context.sourceTexts }) return deny("转发正文不在已确认的来源中")
                // 同名会话也拒绝：模型没有能力区分两个同名的目标。
                val matches = context.targets.filter { it.name == action.target }
                if (matches.size != 1) return deny("转发目标无法唯一精确匹配")
                if (settings.targetGuard && matches.none { it.interactedRecently || it.pinned }) return deny("转发目标不是近期互动或置顶会话")
                if (action.texts.any { messageKey(action.sourceChat, it) in context.forwardedMessageKeys }) return deny("同一消息已转发过")
                if (settings.sensitiveGuard && action.texts.any(::sensitive)) return deny("转发内容含敏感字段或链接")
                val last = context.lastForwardAtByTarget[action.target] ?: 0
                if (last > 0 && context.nowMs - last < settings.forwardMinIntervalMs) return deny("同一目标未到转发最短间隔")
                GuardResult(true, action.copy(texts = action.texts.map { sanitizeQuotedText(it, context.quotedNames) }), "通过本地护栏")
            }
        }
    }

    fun sanitizeQuotedText(text: String, names: List<String> = emptyList()): String {
        var out = text.replace(Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE), "[链接已隐藏]")
            .replace(Regex("(?<![0-9])1[3-9][0-9]{9}(?![0-9])"), "[手机号已隐藏]")
            .replace(Regex("(?<![0-9])[0-9]{17}[0-9Xx](?![0-9])"), "[证件号已隐藏]")
            .replace(Regex("(?:地址|住址|收货地址|密码|验证码)\\s*[:：]?[^，,。；;\\n]+"), "[敏感信息已隐藏]")
        names.filter { it.isNotBlank() }.sortedByDescending { it.length }.forEach { out = out.replace(it, "[对方]") }
        return out.replace(Regex("[\\r\\n\\t ]+"), " ").trim().take(200)
    }
    fun messageKey(chat: String, text: String): String = MessageDigest.getInstance("SHA-256")
        .digest((chat + "\u0000" + text).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun sensitive(text: String) = SafetyGuard.isSensitive(text) || Regex("https?://|二维码|收款码|密码|验证码|住址|收货地址", RegexOption.IGNORE_CASE).containsMatchIn(text)
    // 按设备当前时区解释用户设置；结束小时不包含在允许时段内，08:00–23:00 即 23 点停止。
    internal fun insideWindow(now: Long, start: Int, end: Int): Boolean {
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        return if (start == end) true else if (start < end) hour >= start && hour < end else hour >= start || hour < end
    }
    private fun duplicate(a: String, b: String): Boolean {
        if (b.isBlank()) return false
        fun clean(s: String) = s.filter { it.isLetterOrDigit() }
        val x = clean(a); val y = clean(b)
        if (x == y) return true
        if (minOf(x.length, y.length) < 12) return false
        val xs = x.windowed(2).toSet(); val ys = y.windowed(2).toSet()
        return xs.intersect(ys).size.toDouble() / xs.union(ys).size >= 0.8
    }
}
