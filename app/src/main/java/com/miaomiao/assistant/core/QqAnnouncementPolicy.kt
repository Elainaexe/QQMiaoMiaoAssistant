package com.miaomiao.assistant.core

/** 只识别有结构证据的公告页面；聊天里提到“群公告”不构成弹窗。 */
object QqAnnouncementPolicy {
    data class Block(val evidence: String)
    private val titles = setOf("群公告", "群公告详情", "查看群公告")
    private val dismissLabels = setOf("关闭", "返回", "取消", "知道了", "我知道了", "已阅读", "我已阅读")

    fun detect(nodes: List<ChatPageReader.Node>, width: Int, height: Int, allowOverlayBounds: Boolean = false): Block? {
        if (width <= 0 || height <= 0) return null
        val content = nodes.filter { it.text.isNotBlank() || it.description.isNotBlank() }
        val recoverHidden = allowOverlayBounds && content.isNotEmpty() && content.none { it.visible }
        fun shown(n: ChatPageReader.Node) = (n.visible || recoverHidden) && n.bounds.isOnScreen(width, height)
        fun inside(n: ChatPageReader.Node, box: ChatPageReader.Bounds) =
            n.bounds.left >= box.left && n.bounds.right <= box.right && n.bounds.top >= box.top && n.bounds.bottom <= box.bottom
        val visible = nodes.filter(::shown)
        val hasInput = visible.any { it.editable && it.bounds.top >= height / 5 }
        for ((index, title) in nodes.withIndex()) {
            if (!shown(title) || (title.text.trim().ifEmpty { title.description.trim() }) !in titles) continue
            var parent = title.parentIndex
            var hops = 0
            while (parent in nodes.indices && hops++ < 12) {
                val container = nodes[parent]
                val box = container.bounds
                if (shown(container) && inside(title, box)) {
                    val dialog = container.className.contains("Dialog", true) ||
                        Regex("(?:^|[/_])(?:announcement|announce|notice_dialog)(?:$|[_/])", RegexOption.IGNORE_CASE).containsMatchIn(container.resourceId)
                    if (dialog) return Block("公告标题与弹窗容器")
                    val panel = box.right - box.left >= width / 2 && box.bottom - box.top >= height / 6 &&
                        box.bottom - box.top < height * 9 / 10 && title.bounds.top < box.top + (box.bottom - box.top) / 3
                    val control = visible.any { n ->
                        inside(n, box) && n.clickable &&
                            n.bounds.bottom - n.bounds.top < height / 8 &&
                            (n.text.trim() in dismissLabels || n.description.trim() in dismissLabels)
                    }
                    if (panel && control) return Block("公告面板与独立关闭/阅读控件")
                }
                val next = container.parentIndex
                if (next == parent || next == index) break
                parent = next
            }
            // 独立公告页没有聊天输入框，标题还需顶部导航控件佐证。
            if (!hasInput && title.bounds.bottom <= height / 5 && visible.any { n ->
                    n.bounds.bottom <= height / 5 && n.clickable &&
                        (n.description.trim() in setOf("返回", "关闭") || n.text.trim() in setOf("返回", "关闭"))
                }) return Block("独立公告页标题与顶部导航")
        }
        return null
    }
}

/** 同一弹窗最多三次返回，防止内容事件密集触发时连续按 BACK。 */
class QqAnnouncementRecovery {
    data class Step(val requestBack: Boolean, val attempts: Int, val recovered: Boolean = false)
    private var attempts = 0
    private var lastBackAt: Long? = null

    fun observe(blocked: Boolean, now: Long): Step {
        if (!blocked) {
            val recovered = attempts > 0
            reset()
            return Step(false, 0, recovered)
        }
        val last = lastBackAt
        if (attempts >= 3 || (last != null && now - last < 1800L)) return Step(false, attempts)
        attempts++
        lastBackAt = now
        return Step(true, attempts)
    }

    fun reset() {
        attempts = 0
        lastBackAt = null
    }
}
