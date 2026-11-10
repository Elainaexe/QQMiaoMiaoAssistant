package com.miaomiao.assistant.core

/** One unresolved episode has a fixed budget, even if QQ changes its loading text or page kind. */
class QqPageRecoveryPolicy {
    enum class Kind { READY, PROFILE, UNKNOWN, ROOT_MISSING }
    enum class Action { WAIT, SEMANTIC_BACK, LAUNCH_QQ, PAUSE }
    data class Step(val action: Action, val attempt: Int, val recovered: Boolean = false)

    private var attempts = 0
    private var observed: Pair<Kind, String>? = null
    private var observedAt = 0L
    private var lastActionAt: Long? = null
    private var readyAt: Long? = null
    private var semanticAttempted = false
    private val recentActions = ArrayDeque<Long>()

    fun observe(kind: Kind, fingerprint: String, now: Long): Step {
        if (kind == Kind.READY) {
            if (readyAt == null) readyAt = now
            val recovered = attempts > 0 && now - readyAt!! >= STABLE_MS
            if (now - readyAt!! >= STABLE_MS) clearEpisode()
            return Step(Action.WAIT, attempts, recovered)
        }
        readyAt = null
        val key = kind to fingerprint
        if (key != observed) {
            observed = key
            observedAt = now
        }
        if (now - observedAt < STABLE_MS) return Step(Action.WAIT, attempts)
        val waitMs = if (kind == Kind.ROOT_MISSING) 4_000L else 2_000L
        if (lastActionAt?.let { now - it < waitMs } == true) return Step(Action.WAIT, attempts)
        if (attempts >= 2) return Step(Action.PAUSE, attempts)
        while (recentActions.firstOrNull()?.let { now - it >= 10_000L } == true) recentActions.removeFirst()
        if (recentActions.size >= 2) return Step(Action.WAIT, attempts)
        val action = if (!semanticAttempted && kind != Kind.ROOT_MISSING) Action.SEMANTIC_BACK else Action.LAUNCH_QQ
        if (action == Action.SEMANTIC_BACK) semanticAttempted = true
        attempts++
        lastActionAt = now
        recentActions.addLast(now)
        return Step(action, attempts)
    }

    fun reset() {
        clearEpisode()
        recentActions.clear()
    }

    private fun clearEpisode() {
        attempts = 0
        semanticAttempted = false
        observed = null
        observedAt = 0L
        lastActionAt = null
        readyAt = null
    }

    fun defer() { observed = null; readyAt = null }

    /** Correcting our own navigation exit uses the same episode and rolling budgets. */
    fun reserveExitCorrection(now: Long): Boolean {
        while (recentActions.firstOrNull()?.let { now - it >= 10_000L } == true) recentActions.removeFirst()
        if (attempts >= 2 || recentActions.size >= 2) return false
        attempts++
        lastActionAt = now
        recentActions.addLast(now)
        return true
    }

    companion object { const val STABLE_MS = 1_500L }
}

/** Conservative account-panel evidence; arbitrary chat text containing these words is insufficient. */
object QqProfilePolicy {
    private val labels = setOf("打卡", "切换账号", "相册", "收藏", "文件", "钱包", "会员中心", "个性装扮", "设置", "夜间")
    private val anchors = setOf("打卡", "切换账号", "钱包", "会员中心", "个性装扮")

    fun detect(nodes: List<ChatPageReader.Node>, width: Int, height: Int,
               hasChatInput: Boolean, hasBottomNavigation: Boolean, allowOverlayBounds: Boolean = false): String? {
        if (width <= 0 || height <= 0) return null
        val recoverHidden = allowOverlayBounds && nodes.none { it.visible && (it.text.isNotBlank() || it.description.isNotBlank()) }
        fun shown(node: ChatPageReader.Node) = (node.visible || recoverHidden) && node.bounds.isOnScreen(width, height)
        val controls = nodes.filter { shown(it) &&
            !it.editable && it.bounds.bottom - it.bounds.top < height / 6 }
        val found = controls.flatMap { listOf(it.text.trim(), it.description.trim()) }.filter { it in labels }.toSet()
        if (found.size < 3 || found.none { it in anchors }) return null
        // Labels must occupy independent rows, rather than a single aggregated description.
        val rows = controls.filter { it.text.trim() in found || it.description.trim() in found }
            .map { it.bounds.top / maxOf(1, height / 40) }.distinct()
        if (rows.size < 3) return null
        // USB 2026-11-07: the account panel retains the covered list's bottom tabs.
        // Only this verified panel structure may override background navigation/input evidence.
        val close = controls.firstOrNull { it.resourceId == "com.tencent.mobileqq:id/pp5" &&
            it.description == "返回" && it.clickable && it.bounds.bottom <= height * 0.15 }
        fun inHeader(node: ChatPageReader.Node): Boolean {
            var index = node.parentIndex
            repeat(5) {
                val parent = nodes.getOrNull(index) ?: return false
                if (parent.resourceId == "com.tencent.mobileqq:id/pqu") return true
                index = parent.parentIndex
            }
            return false
        }
        val menuRows = controls.filter { it.resourceId == "com.tencent.mobileqq:id/ppm" && it.text.trim() in labels }
            .map { it.text.trim() }.distinct()
        val accountAnchor = controls.any { it.resourceId == "com.tencent.mobileqq:id/pqk" && it.text == "打卡" ||
            it.resourceId == "com.tencent.mobileqq:id/4b_" && it.text == "切换账号" }
        val panel = nodes.any { shown(it) && it.resourceId == "com.tencent.mobileqq:id/ppb" }
        val header = controls.any { it.resourceId == "com.tencent.mobileqq:id/pqu" && it.bounds.bottom <= height * 0.15 }
        if ((close != null && inHeader(close) || panel && header) && menuRows.size >= 3 && accountAnchor)
            return "已采集个人面板结构（pp5/pqu/ppm）；${found.sorted().joinToString("、")}"
        if (hasChatInput || hasBottomNavigation) return null
        return found.sorted().joinToString("、")
    }
}

/** A recovery navigation may correct its own exit once, but never after a new touch. */
class QqRecoveryExitPolicy {
    private var actionAt: Long? = null
    private var touchSerial = 0L
    fun arm(now: Long, touches: Long) { actionAt = now; touchSerial = touches }
    fun clear() { actionAt = null }
    fun consume(now: Long, touches: Long, userBusy: Boolean): Boolean {
        val at = actionAt ?: return false
        clear()
        return !userBusy && touches == touchSerial && now - at in 0..5_000L
    }
}
