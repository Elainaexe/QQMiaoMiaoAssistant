package com.miaomiao.assistant.util

/**
 * 最近收到 QQ 通知的「心跳」：进程内记录，供首页显示 + 一键自检提醒。
 *
 * 目的：把「到底收没收到 QQ 消息」这件事一眼看清 —— 通知权开着了、但 QQ 没往外发通知时，
 * 这里会显示「从未收到」，方便第一时间定位是 QQ 侧的问题而不是本 App。
 */
object QqSignal {

    @Volatile
    var lastAt: Long = 0L
        private set

    @Volatile
    var lastTitle: String = ""
        private set

    fun mark(title: String) {
        lastAt = System.currentTimeMillis()
        lastTitle = title
    }

    /** 从未收到返回 null；否则返回「x 分钟前 · 标题（截断）」 */
    fun summary(now: Long = System.currentTimeMillis()): String? {
        if (lastAt == 0L) return null
        val mins = ((now - lastAt) / 60000L).coerceAtLeast(0L)
        val ago = if (mins < 1L) "刚刚" else "${mins} 分钟前"
        return "$ago · ${lastTitle.take(12)}"
    }
}