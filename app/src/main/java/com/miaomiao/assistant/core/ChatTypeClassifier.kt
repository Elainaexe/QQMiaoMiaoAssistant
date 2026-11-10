package com.miaomiao.assistant.core

/** Classifies captured UI evidence. Missing evidence remains unknown. */
object ChatTypeClassifier {
    data class Node(
        val text: String = "",
        val description: String = "",
        val top: Int,
        val bottom: Int,
        val visible: Boolean = true
    )

    data class Result(val isGroup: Boolean?, val reason: String, val evidence: String? = null)

    private val groupEntries = setOf("群公告", "群成员", "群设置", "群聊", "群相册", "群管理")
    private val privateStatuses = setOf("在线", "离线", "手机在线", "电脑在线", "手机QQ在线", "私聊")
    private val onlineNetworkStatus = Regex("^(?:手机QQ|手机|电脑)?在线\\s*[-－]\\s*(?:[2-6]G|Wi-?Fi)$", RegexOption.IGNORE_CASE)
    private fun isPrivateStatus(text: String) = text in privateStatuses || onlineNetworkStatus.matches(text)
    private val senderPrefix = Regex("^([^:：\\r\\n]{1,40})[:：]\\s*([^\\s].*)")
    private val combinedMembers = Regex("^(.+?)[（(]\\s*(\\d{1,5})(?:\\s*人)?\\s*[)）]$")

    fun senderName(text: String): String? {
        val match = senderPrefix.find(text.trim()) ?: return null
        if (match.groupValues[2].startsWith("//")) return null
        return match.groupValues[1].trim().takeIf { it.isNotEmpty() && !it.all(Char::isDigit) }
    }

    fun headerChatName(value: String): String {
        val text = value.trim()
        // Type/status labels cannot establish the identity of the send target.
        if (isPrivateStatus(text) || text in groupEntries) return ""
        val match = combinedMembers.matchEntire(text) ?: return text
        return if (match.groupValues[2].toIntOrNull() in 3..10_000) match.groupValues[1].trim() else text
    }

    fun classify(
        nodes: List<Node>, screenHeight: Int, inputBarTop: Int,
        chatName: String, manualIsGroup: Boolean? = null,
        rememberedIsGroup: Boolean? = null, listPreview: String = "",
        settingsIsGroup: Boolean? = null
    ): Result {
        if (manualIsGroup != null) {
            return Result(manualIsGroup, "手动名单指定为${if (manualIsGroup) "群聊" else "私聊"}", "user")
        }
        // A full-screen container starting at y=0 is not a header label. Hidden
        // preloaded menus and the first message must not become type evidence.
        val header = nodes.filter {
            it.visible && it.top >= 0 && it.bottom > it.top && it.bottom <= screenHeight / 10
        }.flatMap { listOf(it.text.trim()) + it.description.split(',', '，').map(String::trim) }
            .filter(String::isNotBlank)
        val memberCount = header.firstNotNullOfOrNull { value ->
            RowAnalyzer.parseMemberCount(value).takeIf { it >= 3 }
                ?: combinedMembers.matchEntire(value)?.let { match ->
                    val name = match.groupValues[1].trim()
                    val count = match.groupValues[2].toIntOrNull()
                    count?.takeIf { it in 3..10_000 && sameName(name, chatName) }
                }
        }
        if (memberCount != null) {
            return Result(true, "群成员数 $memberCount 人（标题栏）", "members:$memberCount:v3")
        }
        val entry = header.firstOrNull { it in groupEntries && !sameName(it, chatName) }
        if (entry != null) return Result(true, "标题栏群入口「$entry」", "page:group:header:v3")

        // A friend may send literal "甲: ... / 乙: ..." text. A verified settings
        // page is stronger than message-prefix heuristics, but never beats a group header.
        if (settingsIsGroup != null) return Result(settingsIsGroup,
            "已核实聊天设置为${if (settingsIsGroup) "群聊" else "好友私聊"}",
            if (settingsIsGroup) "page:group:settings:v1" else "page:private:settings:v2")

        val status = header.firstOrNull { isPrivateStatus(it) && !sameName(it, chatName) }
        if (status != null) return Result(false, "标题栏私聊状态「$status」", "page:private:status:v3")
        if (rememberedIsGroup != null) return Result(rememberedIsGroup,
            "近期${if (rememberedIsGroup) "群聊" else "私聊"}强证据记忆")

        // Quoted/forwarded messages in a private chat may contain any number of
        // "name: text" lines. Prefixes alone never establish the conversation type.
        val senders = nodes.asSequence().filter {
            it.visible && it.top >= screenHeight / 5 && it.bottom <= inputBarTop && it.bottom > it.top
        }.flatMap { sequenceOf(it.text, it.description) }
            .flatMap { it.split(',', '，', '\n').asSequence() }
            .mapNotNull(::senderName).filter { !sameName(it, chatName) }.toSet()
        // A sender-prefixed list preview is ambiguous in a private chat, but it
        // must never be silently used as proof of a private chat either.
        if (senders.isNotEmpty() || senderName(listPreview) != null) {
            return Result(null, "有发送者前缀，缺少可确认的标题栏类型证据")
        }
        return Result(null, "聊天页没有可确认的群聊或私聊证据")
    }

    private fun sameName(first: String, second: String): Boolean = first == second ||
        (minOf(first.length, second.length) >= 16 && (first.startsWith(second) || second.startsWith(first)))
}
