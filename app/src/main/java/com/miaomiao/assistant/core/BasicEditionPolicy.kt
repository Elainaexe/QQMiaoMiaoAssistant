package com.miaomiao.assistant.core

/** Edition constraints apply to stored values, imported configuration and future defaults. */
object BasicEditionPolicy {
    data class MigrationPlan(val forbiddenKeys: List<String>, val legacyFiles: List<String>)
    val legacyFiles = listOf("proactive_queue.json", "proactive_dispatch.json", "proactive_queue", "proactive_dispatch")

    fun forbiddenKey(key: String): Boolean = key.startsWith("proactive_") || key.startsWith("bridge_") || key.startsWith("astrbot_")

    /** Remove the whole family, including settings introduced by future full-edition releases. */
    fun sanitizeForBasic(values: Map<String, *>): Map<String, *> = values.filterKeys { !forbiddenKey(it) }

    fun migrationPlan(keys: Set<String>, existingFiles: Set<String>): MigrationPlan = MigrationPlan(
        forbiddenKeys = keys.filter(::forbiddenKey).sorted(),
        legacyFiles = legacyFiles.filter { it in existingFiles }
    )

    fun booleanSetting(key: String, requested: Boolean): Boolean = !forbiddenKey(key) && requested
}
