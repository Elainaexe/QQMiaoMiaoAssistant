package com.miaomiao.assistant.core

/** QQ's forwarding comment and Space editor are never the chat composer, even below mid-screen. */
object QqInputPolicy {
    fun excludedComposer(id: String): Boolean = id.substringAfterLast('/') in setOf("btb", "itv")
    fun hasText(text: String, showingHint: Boolean): Boolean = text.isNotBlank() && !showingHint
}
