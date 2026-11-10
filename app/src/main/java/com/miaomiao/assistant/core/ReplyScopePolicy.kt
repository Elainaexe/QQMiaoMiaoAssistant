package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig

/** 永不跳过只覆盖会话类型范围，不覆盖黑名单、敏感词或发送限频。 */
object ReplyScopePolicy {
    fun isNeverSkipped(chat: String, names: List<String>): Boolean =
        names.any { raw ->
            val entry = raw.trim()
            entry.isNotEmpty() && (chat.contains(entry) ||
                (minOf(chat.length, entry.length) >= 16 && entry.startsWith(chat)))
        }

    fun scopeVerdict(scope: String, isGroup: Boolean?, chat: String, neverSkip: List<String>): Verdict? {
        if (isNeverSkipped(chat, neverSkip)) return null
        val normalizedScope = AppConfig.normalizeAutoReplyScope(scope)
        if (isGroup == null && normalizedScope != AppConfig.SCOPE_ALL) {
            return Verdict("会话类型未知，等待明确类型证据，不按私聊放行", VerdictSource.SCOPE)
        }
        return when (normalizedScope) {
            AppConfig.SCOPE_PRIVATE -> if (isGroup == true) Verdict("已知是群聊（页面证据/记忆/名单），仅私聊模式", VerdictSource.SCOPE) else null
            AppConfig.SCOPE_GROUP -> if (isGroup == false) Verdict("已知是私聊（页面证据/记忆/名单），仅群聊模式", VerdictSource.SCOPE) else null
            else -> null
        }
    }

    fun isExcluded(scope: String, isGroup: Boolean?, chat: String, neverSkip: List<String>): Boolean =
        scopeVerdict(scope, isGroup, chat, neverSkip) != null
}
