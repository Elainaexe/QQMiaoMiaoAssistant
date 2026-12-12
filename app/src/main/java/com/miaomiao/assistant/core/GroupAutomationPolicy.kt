package com.miaomiao.assistant.core

/** Narrow, local evidence only: a human talking about bots is still ordinary conversation. */
object GroupAutomationPolicy {
    const val CARD_PREFIX = "【QQ互动卡片，不作为来信】"
    private val commands = setOf("签到", "抽签", "今日老婆", "更多功能", "开始训练", "再来一局")
    private val mentionPrefix = Regex("^[@＠][^\\s\\u2005\\u00a0@＠]+[\\s\\u2005\\u00a0]+")
    private val decoration = Regex("^[\\s/!！.。🎯🔄]+|[\\s!！。]+$")
    private val signIn = Regex("^签到成功[，,！!]?获得\\s*\\d+\\s*积分")

    fun names(value: String): List<String> = value.lineSequence().map { it.trim() }
        .filter { it.length in 1..40 && it.none(Char::isISOControl) }.distinct().take(50).toList()

    private val bots = setOf("Q群管家", "群管家", "群助手", "QQ机器人")
    fun bot(sender: String?) = sender != null && SelfIdentity.normalizeName(sender) in bots
    fun ignoredSender(sender: String?, ignored: List<String>): Boolean =
        bot(sender) || sender?.trim()?.takeIf { it.isNotEmpty() }?.let { it in ignored } == true

    fun reason(text: String, sender: String? = null, ignored: List<String> = emptyList()): String? {
        if (bot(sender)) return "群机器人昵称匹配，不回复"
        if (ignoredSender(sender, ignored)) return "已忽略的群成员（按完整昵称匹配）"
        if (text.startsWith(CARD_PREFIX)) return "QQ 互动卡片"
        if (text.startsWith(MessageDescriptionParser.NON_MESSAGE_PREFIX)) return "QQ 界面文字／无有效消息行"
        val body = text.trim().replace(mentionPrefix, "").trim()
        val command = body.replace(decoration, "").trim()
        if (command in commands) return "群机器人指令／互动按钮"
        if (signIn.containsMatchIn(body) ||
            (body.startsWith("签到成功") && body.contains("当前余额") && body.contains("连续签到")))
            return "群机器人签到回执"
        if (body.contains("舒尔特方格") && (body.contains("测试者：") || body.contains("测试者:")) &&
            (body.contains("训练") || body.contains("用时"))) return "群机器人训练卡片"
        return null
    }

    /** Inspect only the node's own bounded card ancestors; never borrow another message's labels. */
    fun isCardNode(node: ChatPageReader.Node, nodes: List<ChatPageReader.Node>, height: Int): Boolean {
        if (node.resourceId == "com.tencent.mobileqq:id/mjn") return false
        var current = node
        val visited = HashSet<Int>()
        repeat(8) {
            if (current.resourceId == "com.tencent.mobileqq:id/mjn") return false
            if (current.className.contains("ListView") || current.className.contains("RecyclerView") ||
                current.bounds.bottom - current.bounds.top > height * 3 / 4) return false
            val id = current.resourceId.substringAfterLast('/').lowercase()
            if (current.description.trim() == "[聊天记录]" ||
                current.text.trim() in setOf("聊天记录", "[聊天记录]")) return true
            if (current.className.contains("WebView") || id.contains("ark_app") || id.contains("structmsg") ||
                id.contains("structing") || id == "appmsg") return true
            val parent = current.parentIndex
            if (parent !in nodes.indices || !visited.add(parent)) return false
            current = nodes[parent]
        }
        return false
    }
}
