package com.miaomiao.assistant.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 回复模板：支持在回复语料里写占位符，让自动回复更"像人"。
 *
 * 支持的占位符：
 *   {name} / {昵称} → 对方昵称（群聊取"昵称: "前缀，私聊取聊天标题）
 *   {time} / {时间} → 当前时间（HH:mm）
 */
object ReplyTemplate {

    private val GROUP_PREFIX = Regex("^[^:\\s]{2,24}:\\s")

    /** 从消息里解析对方昵称：群聊取"昵称: "前缀，私聊用聊天标题兜底 */
    fun resolveName(text: String, chatName: String): String {
        val prefix = GROUP_PREFIX.find(text.trim())
            ?.value
            ?.trimEnd()
            ?.removeSuffix(":")
            ?.trim()
        return prefix.orEmpty().ifBlank { chatName.trim() }
    }

    fun apply(
        template: String,
        contactName: String,
        contactCall: String = contactName,
        assistantName: String = ""
    ): String {
        val now = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        return template
            .replace("{name}", contactName.ifBlank { "主人" })
            .replace("{昵称}", contactName.ifBlank { "主人" })
            .replace("{call}", contactCall.ifBlank { contactName.ifBlank { "你" } })
            .replace("{称呼}", contactCall.ifBlank { contactName.ifBlank { "你" } })
            .replace("{self}", assistantName.ifBlank { "我" })
            .replace("{我}", assistantName.ifBlank { "我" })
            .replace("{time}", now)
            .replace("{时间}", now)
    }

    /** 按会话名精确/安全地选择用户设置的专属称呼，未匹配时沿用对方昵称。 */
    fun resolveCall(chatName: String, mappings: String): String {
        val chat = chatName.trim()
        if (chat.isEmpty()) return ""
        return mappings.lineSequence().mapNotNull { line ->
            val parts = line.substringBefore('#').split('=', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val key = parts[0].trim()
            val value = parts[1].trim()
            if (key.equals(chat, ignoreCase = true) && value.isNotEmpty()) value else null
        }.firstOrNull().orEmpty().ifBlank { chat }
    }
}
