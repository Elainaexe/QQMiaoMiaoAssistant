package com.miaomiao.assistant.core

/** Edition constraints apply to stored values, imported configuration and future defaults. */
object BasicEditionPolicy {
    private val disabledFlags = setOf(
        "proactive_enabled", "proactive_post_enabled", "proactive_forward_enabled",
        "proactive_quote_today", "proactive_draft_enabled", "proactive_auto_execute",
        "proactive_favorite_enabled", "proactive_idle_trigger", "proactive_timer_trigger"
    )

    fun booleanSetting(key: String, requested: Boolean): Boolean = key !in disabledFlags && requested
}
