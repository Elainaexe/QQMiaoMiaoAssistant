package com.miaomiao.assistant.core

/** 列表行会被 QQ 复用。点击前的快照必须仍属于选中的会话与消息。 */
object ConversationRowGuard {
    data class Snapshot(val name: String, val preview: String, val unread: Int,
                        val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun unchanged(expected: Snapshot, current: Snapshot): Boolean = expected == current &&
        current.name.isNotBlank() && current.right > current.left && current.bottom > current.top
}
