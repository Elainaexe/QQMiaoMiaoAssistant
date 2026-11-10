package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.ReplyIdentity

/** 列表键只能规范化已匹配的页面身份，不能替代另一个会话或尚未读到的标题。 */
object ChatIdentityPolicy {
    fun resolve(pageTitle: String, selectedListName: String?, knownNames: Set<String> = emptySet()): String? {
        val page = ReplyIdentity.normalizeChat(pageTitle)
        if (!MessageDescriptionParser.isReliableChatTitle(page)) return null
        val selected = selectedListName?.let(ReplyIdentity::normalizeChat)?.takeIf(String::isNotBlank) ?: return page
        val candidates = (knownNames + selected).map(ReplyIdentity::normalizeChat).toSet()
        return selected.takeIf { ChatTypeMemoryPolicy.lookupKey(page, candidates) == selected }
    }
}
