package com.miaomiao.assistant.core

/** Edition constraints apply to stored values, imported configuration and future defaults. */
object BasicEditionPolicy {
    fun forbiddenKey(key: String): Boolean = key.startsWith("proactive_") || key.startsWith("bridge_") || key.startsWith("astrbot_")

    /** Remove the whole family, including settings introduced by future full-edition releases. */
    fun sanitizeForBasic(values: Map<String, *>): Map<String, *> = values.filterKeys { !forbiddenKey(it) }

    fun booleanSetting(key: String, requested: Boolean): Boolean = !forbiddenKey(key) && requested
}
