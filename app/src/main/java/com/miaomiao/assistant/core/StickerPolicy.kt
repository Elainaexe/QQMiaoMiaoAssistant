package com.miaomiao.assistant.core

import kotlin.random.Random

/** 在图片发送探针通过前只作观察，不删除原文字、不把“提议”算成发送。 */
object StickerPolicy {
    enum class Form { TEXT_AND_STICKER, STICKER_ONLY, TEXT_ONLY }
    data class Context(val enabled: Boolean, val form: Form, val isGroup: Boolean,
        val serious: Boolean, val habit: Int, val move: AiChatStylePolicy.Move, val reply: String,
        val incomingWasSticker: Boolean = false, val repliesSinceSticker: Int = Int.MAX_VALUE,
        val hourCount: Int = 0, val dayCount: Int = 0)
    data class Plan(val item: StickerItem? = null, val form: Form = Form.TEXT_ONLY, val reason: String)
    fun choose(ctx: Context, items: List<StickerItem>, random: Random = Random.Default): Plan {
        fun no(reason: String) = Plan(reason = reason)
        if (!ctx.enabled || ctx.form == Form.TEXT_ONLY) return no("表情开关关闭或只发文字")
        if (ctx.serious || ctx.habit == 0 || ctx.move in setOf(AiChatStylePolicy.Move.EXPLAIN, AiChatStylePolicy.Move.URGENT_HELP)) return no("认真场景或人格不使用表情")
        if (ctx.repliesSinceSticker < 4 || ctx.hourCount >= 8 || ctx.dayCount >= 30) return no("表情限频")
        val candidates = items.filter { it.enabled }
        if (candidates.isEmpty()) return no("没有可用表情，保留文字")
        val p = if (ctx.incomingWasSticker) 0.6 else (when (ctx.habit) { 1 -> .12; 2 -> .22; else -> .30 }) *
            (if (ctx.move.name in setOf("REACT", "BANTER", "ACKNOWLEDGE")) 1.4 else 1.0) *
            (if (ctx.reply.length <= 8) 1.3 else if (ctx.reply.length > 20) .6 else 1.0) * (if (ctx.isGroup) .5 else 1.0)
        if (random.nextDouble() > p) return no("这轮以文字收住")
        val keywords = linkedMapOf("笑" to "笑死", "无语" to "无语", "赞" to "赞", "抱" to "抱抱", "晚安" to "晚安", "困" to "困了", "猫" to "猫", "震惊" to "震惊")
        val tag = keywords.entries.firstOrNull { ctx.reply.contains(it.key) }?.value ?: when (ctx.move.name) { "BANTER" -> "笑死"; "REACT" -> "震惊"; "COMFORT" -> "抱抱"; else -> "赞" }
        val pool = candidates.filter { tag in it.tags }.ifEmpty { candidates.filter { it.tags.any { tag -> tag in setOf("笑死", "赞", "打招呼") } } }.ifEmpty { candidates }
        val item = pool.sortedWith(compareBy<StickerItem> { it.usedCount }.thenBy { it.lastUsedAt }).first()
        val form = if (ctx.form == Form.STICKER_ONLY && ctx.reply.length <= 6 && ctx.move.name in setOf("REACT", "BANTER", "ACKNOWLEDGE")) Form.STICKER_ONLY else Form.TEXT_AND_STICKER
        return Plan(item, form, "标签=$tag；仅提议，图片发送尚未验证")
    }
}
