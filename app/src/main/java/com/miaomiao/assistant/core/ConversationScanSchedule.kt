package com.miaomiao.assistant.core

/** 顶部持续读消息，空闲时短程下探；回顶能力缺失不影响向上返回。 */
class ConversationScanSchedule {
    companion object {
        const val TOP_WATCH_MS = 45_000L
        const val INITIAL_TOP_WATCH_MS = 60_000L
        const val STARTUP_SCROLL_SETTLE_MS = 5_000L
        const val SHALLOW_PAGES = 2
        const val SHALLOW_BUDGET_MS = 8_000L
        const val DEEP_INTERVAL_MS = 120_000L
        const val DEEP_PAGES = 6
        const val DEEP_BUDGET_MS = 20_000L
    }

    enum class Action { WATCH_TOP, SCAN_DOWN, RETURN_TOP }
    private var firstViewportAt: Long? = null
    private var initialized = false
    private var returning = true
    private var watching = false
    private var watchUntil = 0L
    private var startedAt = 0L
    private var nextDeepAt = 0L
    private var pages = 0
    private var deep = false
    private var freshPage = false

    fun reset() {
        firstViewportAt = null
        initialized = false
        returning = true
        watching = false
        watchUntil = 0L
        startedAt = 0L
        nextDeepAt = 0L
        pages = 0
        deep = false
        freshPage = false
    }

    fun observeViewport(now: Long) {
        if (firstViewportAt == null) firstViewportAt = now
    }

    fun startupScrollSettling(now: Long): Boolean =
        firstViewportAt?.let { now - it in 0 until STARTUP_SCROLL_SETTLE_MS } ?: true

    fun reachedTop(now: Long) {
        val initialVisit = !initialized
        if (!initialized) nextDeepAt = now + DEEP_INTERVAL_MS
        initialized = true
        returning = false
        watching = true
        watchUntil = now + if (initialVisit) INITIAL_TOP_WATCH_MS else TOP_WATCH_MS
        startedAt = 0L
        pages = 0
        freshPage = false
    }

    fun requestTop() { returning = true; watching = false }

    /** 只计下一次快照确认的向下位移；接受了动作不等于翻过一页。 */
    fun movedDown() {
        if (initialized && !watching && !returning) { pages++; freshPage = true }
    }

    /** 翻页预算到时先回顶，不能被下方不断出现的旧未读会话拖住。新到一页先读一轮。 */
    fun returnBeforeCandidates(now: Long, atTop: Boolean): Boolean {
        observeViewport(now)
        if (atTop && (!initialized || returning)) reachedTop(now)
        if (startupScrollSettling(now)) return false
        if (!initialized || returning) return true
        if (watching) return false
        if (freshPage) { freshPage = false; return false }
        if (pages >= (if (deep) DEEP_PAGES else SHALLOW_PAGES) ||
            now - startedAt >= (if (deep) DEEP_BUDGET_MS else SHALLOW_BUDGET_MS)) {
            requestTop()
            if (atTop) { reachedTop(now); return false }
            return true
        }
        return false
    }

    fun next(now: Long, atTop: Boolean, pendingOutsideViewport: Boolean = false,
             localCandidates: Boolean = true): Action {
        if (atTop && (!initialized || returning)) reachedTop(now)
        if (!initialized || returning) return Action.RETURN_TOP
        if (watching) {
            // 顶部有可回复行才值得停着看；全是冷却/不可回复时直接向下找，不干等顶部观察窗。
            if (now < watchUntil && localCandidates) return Action.WATCH_TOP
            watching = false
            startedAt = now
            pages = 0
            deep = now >= nextDeepAt
            if (deep) nextDeepAt = now + DEEP_INTERVAL_MS
        }
        val maxPages = if (deep) DEEP_PAGES else SHALLOW_PAGES
        val budget = if (deep) DEEP_BUDGET_MS else SHALLOW_BUDGET_MS
        if (pendingOutsideViewport || pages >= maxPages || now - startedAt >= budget) {
            requestTop()
            return if (atTop) { reachedTop(now); Action.WATCH_TOP } else Action.RETURN_TOP
        }
        return Action.SCAN_DOWN
    }
}
