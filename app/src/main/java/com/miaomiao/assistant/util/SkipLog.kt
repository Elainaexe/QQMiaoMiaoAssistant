package com.miaomiao.assistant.util

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 「最近被跳过的会话」记录 —— 设置页「跳过名单 / 白名单」用。
 *
 * 为什么单独放一个 object：记录由挂机（ChatMonitor 的实例）写，而读它的是设置界面（另一个完全
 * 独立的调用路径），两者之间没有实例引用可传。放这里就两边都能用，而且**只留在内存里**
 * （不写盘、不进历史日志，避免把用户之前抱怨过的"日志太多"问题再放大）。
 *
 * 记录的是"运行期真正跳过的"：类型与模式不符、被判成非会话行过滤掉。
 * 注意"没有未读消息"不属于跳过 —— 那种情况日志里会写
 * `前 N 行没有该回的会话（…其余是没有未读）`，设置页也会给出同样的提示。
 */
object SkipLog {

    private const val MAX = 60

    private val recent = ArrayDeque<String>()

    fun note(name: String, reason: String) {
        val t = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        synchronized(recent) {
            recent.addLast("$t  $name\n      ← $reason")
            while (recent.size > MAX) recent.removeFirst()
        }
    }

    /** 最近的跳过记录（新的在后） */
    fun recent(): List<String> = synchronized(recent) { recent.toList() }

    fun clear() = synchronized(recent) { recent.clear() }
}