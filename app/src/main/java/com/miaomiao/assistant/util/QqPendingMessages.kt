package com.miaomiao.assistant.util

/**
 * QQ 通知到挂机列表之间的进程内提示桥。
 * 通知本身不负责切页面，但它能告诉挂机“哪个会话刚刚收到消息”，避免列表未读角标不可读时靠快照误判。
 */
object QqPendingMessages {
    private data class Key(val title: String, val source: String)
    private data class Pending(val title: String, val texts: List<String>, val at: Long) { val text get() = texts.last() }
    private val entries = LinkedHashMap<Key, Pending>()
    private const val TTL_MS = 10 * 60_000L

    private fun sameConversation(title: String, name: String): Boolean {
        if (title.equals(name, ignoreCase = true)) return true
        // 列表标题可能在第 40 个字符截断。短名称做前缀匹配会把不同联系人串在一起。
        return name.length >= 16 && title.startsWith(name, ignoreCase = true)
    }

    @Synchronized
    fun mark(title: String, text: String, at: Long = System.currentTimeMillis(), source: String = "") {
        val name = ReplyIdentity.normalizeChat(title)
        if (name.isBlank() || text.isBlank()) return
        prune()
        // 同一通知来源保留最近五条不同正文；同名但不同来源仍分别保留，不能互相冒充。
        val key = Key(name, source)
        if ((entries[key]?.at ?: Long.MIN_VALUE) > at) return
        val previous = entries[key]?.texts.orEmpty()
        val value = text.trim()
        entries[key] = Pending(name, (previous.filterNot { it == value } + value).takeLast(5), at)
        while (entries.size > 30) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun titles(): Set<String> {
        prune()
        return entries.values.map { it.title }.toSet()
    }

    @Synchronized
    fun matches(name: String): Boolean {
        prune()
        return uniqueEntry(name) != null
    }

    @Synchronized
    fun isNewerThan(name: String, at: Long): Boolean {
        prune()
        return uniqueEntry(name)?.value?.at?.let { it > at } == true
    }

    @Synchronized
    fun clear(name: String) {
        val n = ReplyIdentity.normalizeChat(name)
        if (n.isNotEmpty()) entries.keys.removeIf { sameConversation(it.title, n) }
    }

    @Synchronized
    fun peekText(name: String): String? {
        prune()
        return uniqueEntry(name)?.value?.text
    }

    @Synchronized fun peekTexts(name: String): List<String> {
        prune()
        return uniqueEntry(name)?.value?.texts.orEmpty()
    }

    @Synchronized
    fun takeText(name: String): String? {
        prune()
        val key = uniqueEntry(name)?.key ?: return null
        return entries.remove(key)?.text
    }

    private fun uniqueEntry(name: String): Map.Entry<Key, Pending>? {
        val n = ReplyIdentity.normalizeChat(name)
        if (n.isEmpty()) return null
        return entries.entries.filter { sameConversation(it.value.title, n) }.singleOrNull()
    }

    private fun prune() {
        val now = System.currentTimeMillis()
        entries.entries.removeIf { now - it.value.at > TTL_MS }
    }
}
