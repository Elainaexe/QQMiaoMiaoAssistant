package com.miaomiao.assistant.config

import com.miaomiao.assistant.core.GroupReplyPolicy

/** Keys use persisted mode IDs, never radio-button order. */
data class ModeLists(val white: Boolean, val black: Boolean) {
    fun blocks(entries: List<String>, text: String, chat: String) = black && entries.any {
        it.isNotBlank() && (text.contains(it) || chat.contains(it))
    }

    fun allows(entries: List<String>, chat: String) = !white || entries.isEmpty() || entries.any {
        it.isNotBlank() && chat.contains(it.trim())
    }

    companion object {
        val BOTH = ModeLists(true, true)
        val replyModes = listOf(4, 1, 0, 2, 3)
        val groupModes = listOf(1, 2, GroupReplyPolicy.UNRESTRICTED)
        fun key(group: Boolean, mode: Int) = if (group) "group_lists_$mode" else "reply_lists_$mode"
        val keys = replyModes.map { key(false, it) } + groupModes.map { key(true, it) }
        fun defaults(group: Boolean, mode: Int, legacyWhite: Boolean) =
            if (group) ModeLists(GroupReplyPolicy.restrictToWhitelist(mode, legacyWhite), true) else BOTH
    }
}
