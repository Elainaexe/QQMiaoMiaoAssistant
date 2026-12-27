package com.miaomiao.assistant.core

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.miaomiao.assistant.config.AppConfig
import com.miaomiao.assistant.service.FakeScreenOffService
import com.miaomiao.assistant.service.QQAccessibilityService
import com.miaomiao.assistant.util.HistoryLog
import com.miaomiao.assistant.util.ReplyWatermark
import com.miaomiao.assistant.util.SkipLog
import com.miaomiao.assistant.util.QqPendingMessages
import com.miaomiao.assistant.util.ReplyIdentity
import kotlin.collections.ArrayDeque

/**
 * 消息监听：扫描 QQ 窗口的节点树，检测"新消息"并交给自动回复引擎。
 *
 * 启发式：聊天消息都显示在输入栏上方，所以取"输入栏以上、屏幕最靠下的文本节点"当作最新消息。
 * 注意：QQ 不同版本节点结构不同，此实现为通用兜底，失效时请按 README「适配说明」微调。
 *
 * 防「历史消息误报」策略（修复"昨天的消息今天还被自动回复"）：
 *  1. 进入聊天窗口后的 GRACE_MS 内只"吸收"已看到的文本、绝不回复，覆盖历史消息分屏/分批加载；
 *  2. 用 seen 集合记录本轮窗口内已经见过的消息文本，只有"从未见过的新文本"才可能是新消息；
 *  3. 自己刚写入/刚发出的消息（lastWrittenText）不触发；
 *  4. 内容事件由服务合并刷新，并对 seen 设置上限，避免无限增长。
 *
 * 已知局限：QQ 无障碍节点不含消息时间戳，无法从结构上区分"刚发的新消息"和"往上翻出来的旧消息"；
 * 因此当你手动往上翻历史时，若翻到一条此前没见过的消息，仍可能被当成新消息回复一次。
 * 这是无障碍方案的天花板，实际使用请配合「自动回复」默认关闭 + 冷却时间 + 频率限制。
 */
class ChatMonitor {

    private val announcementRecovery = QqAnnouncementRecovery()
    private val pageRecovery = QqPageRecoveryPolicy()
    private val pageDiagnostics = linkedMapOf<String, Long>()
    private val mutedChatsUntil = linkedMapOf<String, Long>()

    fun reservePageRecoveryExitCorrection(): Boolean = pageRecovery.reserveExitCorrection(android.os.SystemClock.elapsedRealtime())

    // COMMON-BEGIN: monitor.announcement-recovery
    /** 不点“已读/同意”，有界返回后重新采样，保留刚点开的会话上下文。 */
    private fun handleAnnouncement(svc: QQAccessibilityService, evidence: String?, now: Long): Boolean {
        val step = announcementRecovery.observe(evidence != null, now)
        if (evidence == null) {
            if (step.recovered) {
                if (openedFromList) openedFromListAt = now
                // Time spent behind a modal must not exhaust the pending chat/@ render budget.
                if (mentionSearchChat.isNotBlank()) {
                    mentionSearchStarted = now
                    mentionSearchScrolledAt = now
                    mentionJump.resume(now)
                }
                windowOpenedAt = now
                HistoryLog.add("自动回复：公告已离开，重新读取聊天页")
            }
            return false
        }
        interruptGroupRead()
        if (step.requestBack) {
            val ok = svc.performAutomationBack()
            HistoryLog.add("自动回复：遇到群公告（$evidence），请求返回 ${step.attempts}/3（${if (ok) "已请求" else "被拒绝"}），本轮不读正文")
            if (step.attempts == 3) HistoryLog.add("自动回复：若公告仍未关闭，请手动处理；不会点击确认已读或反复返回")
        }
        return true
    }
    // COMMON-END: monitor.announcement-recovery

    private data class ScanResult(
        val latestText: String,
        val chatName: String,
        val pageChatName: String,
        val isGroup: Boolean?,
        /** 判定成群聊的依据（人类可读），用于确认是不是误判 —— 误判会让「仅私聊模式」静默不回 */
        val groupReason: String,
        val allTexts: List<String>,
        val visibleBubbles: List<UnreadMessageSelector.Bubble>,
        val screenWidth: Int,
        val screenHeight: Int,
        val headerDiagnostic: String
    )

    private companion object {
        /** 进入窗口后的"只吸收不回复"宽限期（毫秒） */
        const val GRACE_MS = 1500L
        /** seen 集合上限，防止长时间聊天占用内存 */
        const val SEEN_MAX = 200
        /** 点入会话后，等正文渲染出来的时间（毫秒） */
        const val OPEN_RENDER_MS = 400L
        /** 两次点入会话之间的最小间隔（毫秒） */
        const val OPEN_COOLDOWN_MS = 600L
        /** 点入后多久还没进到聊天页，就判定这次点击无效（毫秒） */
        const val OPEN_TIMEOUT_MS = 3000L

        /**
         * QQ 会话长按菜单里的读态文案。
         * 实测每行都带「置顶 / 标为已读 或 标为未读 / 删除」这组隐藏菜单项，两者互斥：
         * 带「标为已读」= 这个会话有未读。红点画在头像上、无障碍树里看不到，但这条文案在树里 —— 这就是可用的未读信号。
         */
        const val MARK_READ = "标为已读"

        /** 建立基线时只取前几行，避免列表末尾的加载变化拖住基线。 */
        const val SNAPSHOT_ROWS = 5

        /** 同一行最多尝试几次（= 几种点击策略），超过就拉黑，避免在回不了的会话上死循环 */
        const val MAX_ROW_TRIES = 7

        /** 进会话后没有排队回复时的冷却，避免规则未命中的群聊反复占满扫描周期。
         *  用秒级，测试时不用干等；扫描周期本身是 1 秒，20 秒足够隔开同一行又不拖慢整轮。 */
        const val NO_REPLY_ROW_COOLDOWN_MS = 20_000L

        /** 点击策略总数：0 行自身 / 1 行内最大容器(≥60%,非菜单) / 2 标题可点祖先 /
         *  3 行内容器(≥25%,非菜单) / 4 行内最大容器(≥60%) / 5 行尺寸祖先 / 6 真实触摸注入 */
        const val STRATEGY_COUNT = 7

        /** 真实触摸注入那条策略的下标 */
        const val TOUCH_STRATEGY = 6

        /** 决定回复后这么久内，禁止"强制返回列表"打扰发送过程（毫秒） */
        const val BACK_GUARD_MS = 8000L

        /** 点击后这么久还没进入会话，就认为这种点法无效、立刻换下一种（毫秒） */
        const val OPEN_RETRY_MS = 1000L

        /** 认不出读态文案时，列表基线最多等多久（毫秒）就强制采用当前快照 */
        const val LIST_BASELINE_TIMEOUT_MS = 8000L

        /** 开挂机后这段时间内如果 QQ 还停在聊天页，先拉回消息列表，别当成新消息误回（毫秒） */
        const val STARTUP_NAV_MS = 9000L

        /** 留出一轮心跳让列表完成渲染，点击前仍要刷新并校验行。 */
        const val LIST_SETTLE_MS = 300L

        /** 息屏挂机：在聊天页停留这么久还没有新消息，就强制回消息列表（毫秒） */
        const val CHAT_IDLE_NAV_MS = 2500L

        /** 发完消息后最多再等这么久就回列表；新来信由下一轮列表扫描重新点进来。 */
        const val POST_SEND_HOLD_MS = 1_200L

        /** 两个方向都确认未移动后才暂停翻页；扫描本身仍继续发现新消息。 */
        const val NO_CANDIDATE_BACKOFF_MS = 3_000L

        /** 会话类型记忆现在带证据；没有证据的旧布尔值只能进页复核。 */
        const val CHAT_MEMORY_CLASSIFIER_VERSION = ChatTypeMemoryPolicy.CLASSIFIER_VERSION

        /** 分页扫描会话列表的最小间隔。 */
        // QQ 列表的无障碍滚动动作通常要等一秒以上才完成；过快连发会把同一页
        // 误判成“滚不动”，随后反复正反滑动而停在列表里空转。
        const val LIST_SCROLL_COOLDOWN_MS = 700L
        /** 顶部一直有未读时，也定期向下扫一轮，别让下面的群永远轮不到。 */
        const val PERIODIC_SWEEP_INTERVAL_MS = 60_000L
        const val LIST_SCROLL_LOG_INTERVAL_MS = 8000L
        const val TOP_SWEEP_INTERVAL_MS = ConversationScanSchedule.TOP_WATCH_MS
        const val TOP_SWEEP_RETRY_MS = 60_000L
        /** 双向滚动都没有位移时立即自愈；时间阈值只作为节点证据缺失时的兜底。 */
        const val LIST_STALL_RECOVERY_MS = 12_000L
    }

    /** 子树里是否含 QQ 长按菜单文案（"置顶/标为已读/删除"）—— 用来把"菜单容器"排除出点击候选 */
    private fun subtreeHasMenuLabel(n: AccessibilityNodeInfo, limit: Int = 40): Boolean {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(n)
        var visited = 0
        while (q.isNotEmpty() && visited < limit) {
            val cur = q.removeFirst()
            visited++
            val t = cur.text?.toString().orEmpty()
            if (t.isNotEmpty() && RowAnalyzer.isMenuText(t)) return true
            for (i in 0 until cur.childCount) cur.getChild(i)?.let { q.addLast(it) }
        }
        return false
    }

    /** 行内"最大的可点容器"；[minPct] 是最小面积占比，[avoidMenu] 时排除含菜单文案的子树 */
    private fun largestClickableInside(
        row: AccessibilityNodeInfo,
        minPct: Long,
        avoidMenu: Boolean
    ): AccessibilityNodeInfo? {
        val rr = Rect()
        row.getBoundsInScreen(rr)
        val rowArea = (rr.width().toLong() * rr.height()).coerceAtLeast(1L)
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        val q = ArrayDeque<AccessibilityNodeInfo>()
        for (i in 0 until row.childCount) row.getChild(i)?.let { q.addLast(it) }
        var visited = 0
        while (q.isNotEmpty() && visited < 80) {
            val n = q.removeFirst()
            visited++
            val r = Rect()
            n.getBoundsInScreen(r)
            val a = r.width().toLong() * r.height()
            if (n.isClickable && a * 100 >= rowArea * minPct && (!avoidMenu || !subtreeHasMenuLabel(n))) {
                if (a > bestArea) {
                    best?.recycle()
                    bestArea = a
                    best = n
                } else {
                    n.recycle()
                }
            } else {
                n.recycle()
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.addLast(it) }
        }
        return best
    }

    /** 沿父链找最近的可点祖先，且要求它"还是一行的尺寸"（高度不超过行的 [maxFactor] 倍） */
    private fun clickableRowSizedAncestor(row: AccessibilityNodeInfo, maxFactor: Int): AccessibilityNodeInfo? {
        val rr = Rect()
        row.getBoundsInScreen(rr)
        val maxH = rr.height().coerceAtLeast(1) * maxFactor
        var cur: AccessibilityNodeInfo? = row.parent
        var depth = 0
        while (cur != null && depth < 4) {
            val r = Rect()
            cur.getBoundsInScreen(r)
            if (r.height() > maxH) {
                // 已经走到列表容器/整页了：点它毫无意义（performAction 还会返回 true），立刻放弃
                cur.recycle()
                return null
            }
            if (cur.isClickable) return cur
            val p = cur.parent
            cur.recycle()
            cur = p
            depth++
        }
        return null
    }

    /** 找到"文字等于会话名"的那个节点（标题），返回它自己（调用方负责回收） */
    private fun findTitleNode(row: AccessibilityNodeInfo, title: String): AccessibilityNodeInfo? {
        if (title.isEmpty()) return null
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(row)
        var visited = 0
        while (q.isNotEmpty() && visited < 80) {
            val n = q.removeFirst()
            visited++
            if (n.text?.toString()?.trim() == title) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { q.addLast(it) }
        }
        return null
    }

    /**
     * 按第 [strategy] 种方式点击这一行，返回给日志用的说明；本函数内负责回收自己拿到的节点。
     *
     * 【为什么必须多种策略】实测"点了没反应"的元凶是**祖先策略点到了列表容器本身**：
     * 会话行自己常常 `isClickable=false`，而上一版只允许"行自己"或"祖先里最近的可点容器"，
     * 于是会一路往上走到 RecyclerView —— 点它对 `performAction` 返回 true，界面却毫无变化，
     * 日志里只看到"点入自动回复"之后干等超时，正是"一切看起来正常但就是进不去会话"的原因。
     *
     * 策略顺序：优先**行内**真正的内容容器（面积大、且子树不含长按菜单），
     * 再退到"标题文字所在的可点祖先"，最后才是行尺寸的祖先。
     * 安全底线：长按菜单是小按钮 + 显式排除含菜单文案的子树，绝不会误点到"置顶/删除"。
     */
    private fun clickRowWithStrategy(
        svc: QQAccessibilityService,
        row: AccessibilityNodeInfo,
        title: String,
        strategy: Int,
        rowText: String
    ): String {
        // 【真实触摸兜底】不点节点，直接在行中心注入一次真实触摸。
        // 实测 QQ 的会话行是全宽可点 ViewGroup，ACTION_CLICK 返回 true 却毫无反应（自定义触摸处理），
        // 这时只有真实触摸点得进去。注入前会让黑屏遮罩临时不接触摸。
        if (strategy == TOUCH_STRATEGY) {
            val r = Rect()
            row.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) return "策略$strategy: 行边界无效"
            val x = r.centerX()
            val y = r.centerY()
            val ok = svc.tapPoint(x, y, "点开会话（$rowText）".take(40))
            return "策略$strategy(真实触摸 @($x,$y)) → ${if (ok) "已注入" else "注入被拒"}"
        }

        fun describe(n: AccessibilityNodeInfo): String {
            val r = Rect()
            n.getBoundsInScreen(r)
            val cls = n.className?.toString()?.substringAfterLast('.') ?: "?"
            val id = n.viewIdResourceName?.substringAfterLast('/') ?: ""
            return "$cls${if (id.isEmpty()) "" else "#$id"}${r.toShortString()}"
        }

        var target: AccessibilityNodeInfo? = null
        var owned = false
        var how = ""
        var titleNode: AccessibilityNodeInfo? = null

        when (strategy) {
            0 -> if (row.isClickable) {
                target = row; how = "行自身"
            }
            1 -> largestClickableInside(row, 60, avoidMenu = true)?.let {
                target = it; owned = true; how = "行内最大容器(≥60%,非菜单)"
            }
            2 -> {
                titleNode = findTitleNode(row, title)
                if (titleNode != null) {
                    // 从标题节点往上找可点祖先：标题一定在内容区里，天然避开菜单
                    var cur: AccessibilityNodeInfo? = titleNode.parent
                    var depth = 0
                    while (cur != null && depth < 3) {
                        if (cur.isClickable) { target = cur; owned = true; how = "标题的可点祖先"; break }
                        val p = cur.parent
                        cur.recycle()
                        cur = p
                        depth++
                    }
                }
            }
            3 -> largestClickableInside(row, 25, avoidMenu = true)?.let {
                target = it; owned = true; how = "行内容器(≥25%,非菜单)"
            }
            4 -> largestClickableInside(row, 60, avoidMenu = false)?.let {
                target = it; owned = true; how = "行内最大容器(≥60%)"
            }
            5 -> clickableRowSizedAncestor(row, 2)?.let {
                target = it; owned = true; how = "行尺寸祖先"
            }
        }
        titleNode?.recycle()

        val t = target ?: return "策略$strategy: 无可点目标"
        if (!hasUsableRowBounds(svc, t)) {
            val desc = "策略$strategy: 无可点目标（容器边界无效或已裁切，${describe(t)}）"
            if (owned) t.recycle()
            return desc
        }
        if (svc.isUserTakeoverActive()) {
            if (owned) t.recycle()
            return "策略$strategy: 用户正在操作手机"
        }
        svc.markSelfAction()
        val ok = t.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val desc = "策略$strategy($how, ${describe(t)}) → ${if (ok) "已发出" else "performAction=false"}"
        if (owned) t.recycle()
        return desc
    }

    /** 策略顺序：成功过的策略排最前（学到了就固定用它），其余按默认顺序 */
    private fun strategyOrder(): List<Int> {
        val all = (0 until STRATEGY_COUNT).toList()
        // 行自身 ACTION_CLICK 在不少 QQ 版本上返回 true 却毫无反应；
        // 默认先试行内容器，再依次回退其余点法。
        val defaultOrder = listOf(3, 1, 2, 0, 4, 5, 6).filter { it in all } + all
        val p = preferredStrategy
        val ordered = defaultOrder.distinct()
        return if (p in all) listOf(p) + ordered.filter { it != p } else ordered
    }

    /**
     * 点开某一行会话（两条路径共用）。返回是否已经开始等待聊天页打开。
     *
     * 统一在这里做三件以前只在"主路径"里做的事：找可点容器、试满拉黑、失败留日志。
     * 以前兜底路径直接对行节点 performAction，行节点常常自己不可点 → 点击静默失败，
     * 日志里什么都没有，心跳却因为 lastOpenAttemptAt 一直被推后，表现为"列表有新消息但永远点不开"。
     */
    private fun openRow(
        svc: QQAccessibilityService,
        rows: List<ListRow>,
        target: ListRow,
        now: Long,
        what: String
    ): Boolean {
        if (svc.isUserTakeoverActive()) {
            rows.forEach { it.node.recycle() }
            return false
        }
        rows.forEach { if (it !== target) it.node.recycle() }
        // 给切页动画留出一轮心跳，下面再校验节点是否仍属于同一会话。
        if (now - listFirstRowAt < LIST_SETTLE_MS) {
            target.node.recycle()
            return false
        }
        if (!hasUsableRowBounds(svc, target.node)) {
            target.node.recycle()
            return false
        }
        // refresh() 后节点可能已被 RecyclerView 复用于另一个会话，也可能仍是
        // 同一个名字但已移位/换了预览；这些情况都重新扫描，不消耗点击重试次数。
        val current = runCatching {
            if (!target.node.refresh()) return@runCatching null
            val bounds = Rect().also { target.node.getBoundsInScreen(it) }
            val (texts, descs) = collectRowParts(target.node)
            val parsed = RowAnalyzer.analyze(RowAnalyzer.Input(texts, descs,
                target.node.className?.toString(), target.node.viewIdResourceName)).row ?: return@runCatching null
            ConversationRowGuard.Snapshot(parsed.name, parsed.preview, parsed.unreadCount,
                bounds.left, bounds.top, bounds.right, bounds.bottom)
        }.getOrNull()
        if (current == null || !ConversationRowGuard.unchanged(target.clickSnapshot, current)) {
            target.node.recycle()
            HistoryLog.debug("自动回复：点击前会话行已变化，重新扫描「${target.name.take(24)}」")
            return false
        }
        if (svc.isUserTakeoverActive()) {
            target.node.recycle()
            return false
        }
        // 整行描述会随着未读数、预览和时间变化；用会话名做身份，否则同一个频道
        // 点开失败后返回列表，下一轮会被当成一行新会话再次尝试。
        val rowKey = target.name
        val tries = (rowRetry[rowKey] ?: 0) + 1
        rowRetry[rowKey] = tries
        if (tries > MAX_ROW_TRIES) {
            badRows.add(rowKey)
            // 走到这里说明 4 种点击方式都进不去会话 —— 把这一行的真实节点结构打进日志，
            // 这样下次排查不用再猜（这是唯一能拿到 QQ 真实节点结构的自包含手段）。
            if (!rowDumpedOnce) {
                rowDumpedOnce = true
                HistoryLog.add("自动回复·这一行点不进去，排查信息（请把这段发我）：\n" + rowSummary(target.node))
            }
            target.node.recycle()
            HistoryLog.add("自动回复：这一行试了 $MAX_ROW_TRIES 次都进不去，先跳过（${target.text.take(30)}）")
            return false
        }
        lastOpenAttemptAt = now
        lastOpenedKey = rowKey
        lastOpenedName = target.name
        openedTargetSeen = false
        // Defensive normalization at the list-to-chat handoff. Some QQ builds
        // expose the row description through a path that bypasses the parser's
        // normal preview extraction; a draft is never an incoming message.
        lastOpenedPreview = MessageDescriptionParser.normalizeDraftPreview(target.preview)
        lastOpenedPreviewWasAssistant = isSelfText(svc, target.name, lastOpenedPreview) ||
            isSelfText(svc, target.name, target.text)
        lastOpenedUnreadCount = target.unreadCount
        lastOpenedMentionEvidenceText = target.mentionEvidenceText
    // COMMON-BEGIN: monitor.mention-open
        if (MentionDetector.hasEvidence(target.mentionEvidenceText, myNicknameCache))
            pendingGroupMentions.offer(target.name, lastOpenedPreview, target.mentionEvidenceText, now)
        pendingGroupMentions.ready(target.name, now)?.let { pending ->
            lastOpenedPreview = pending.preview
            lastOpenedMentionEvidenceText = pending.evidence
            lastOpenedUnreadCount = maxOf(lastOpenedUnreadCount, 1)
        }
        mentionSearchChat = ""
    // COMMON-END: monitor.mention-open
        lastOpenedRowContent = rowContentKey(target)
        // 重试次数决定用第几种点击策略：一次点不开就换下一种，全部试过才拉黑。
        // 一旦某种策略成功过（preferredStrategy），以后就直接从它开始，不必每次都从头试一遍。
        val order = strategyOrder()
        val strategy = order[(tries - 1).coerceAtMost(order.size - 1)]
        lastStrategyUsed = strategy
        val desc = clickRowWithStrategy(svc, target.node, target.name, strategy, target.text)
        target.node.recycle()
        HistoryLog.add("自动回复：$what 点击[$desc]：${target.text.take(30)}")
        if (desc.contains("无可点目标") || desc.contains("performAction=false") || desc.contains("注入被拒")) {
            // 这一步的点法没成功，让下一轮直接换策略重试（不等到超时）
            lastOpenAttemptAt = now - OPEN_COOLDOWN_MS
            return false
        }
        openedFromList = true
        openedFromListAt = System.currentTimeMillis()
        chatIdleSince = 0L
        return true
    }

    /** 会话行 contentDescription 里的未读数：`3条未读` */
    private val UNREAD_IN_DESC = Regex("(?:有\\s*)?(\\d+)\\s*(?:条\\s*(?:未读|新消息|消息)|未读)")

    // ---------- 会话类型判定：手动名单 / 自动记忆（内存镜像，避免每跳都去解析 SharedPreferences 里的 JSON）----------

    /** 手动指定的群聊名（用户填的，优先级最高） */
    private var manualGroupsCache: List<String> = emptyList()

    /** 手动指定的私聊名 */
    private var manualPrivatesCache: List<String> = emptyList()

    /** 自动记住的会话类型：会话名 → 是否群聊 */
    private var chatTypeCache: MutableMap<String, Boolean> = mutableMapOf()
    private var chatTypeEvidenceCache: MutableMap<String, String> = mutableMapOf()
    private var chatTypeAtCache: MutableMap<String, Long> = mutableMapOf()

    private var classCacheLoaded = false

    /** 跳过时打过日志的会话名（每个只打一次） */
    private val scopeSkippedNames = mutableSetOf<String>()

    /** 行名自检打过日志的行文字（每个只打一次） */
    private val loggedNoNameRows = mutableSetOf<String>()

    /** 回复范围缓存（避免每跳都读 SharedPreferences） */
    private var scopeCache: String = AppConfig.SCOPE_ALL
    private var scopeRawCache: String = AppConfig.SCOPE_ALL
    private var scopeLogged = false

    /** 白名单缓存（永不跳过的会话名，`scopeSkipReason` 里优先级最高） */
    private var whiteListCache: List<String> = emptyList()

    /** "往深了扫"日志的限流时刻 */
    private var lastUnreadDiagAt = 0L
    private var lastUnreadDiagSummary = ""
    private var noCandidateBackoffUntil = 0L
    private var lastMuteDiagSummary = ""
    private var replyToNonTextPrivateCache = false
    private var replyToStickersCache = true
    /** 群聊策略缓存：列表阶段预筛不能读取节点页，但必须和发送阶段使用同一套闸门。 */
    private var replyModeCache = 0
    private var aiReadyCache = false
    private var aiGroupModeCache = 0
    private var aiGroupWhitelistOnlyCache = true
    private var groupListsCache = com.miaomiao.assistant.config.ModeLists.BOTH
    private var aiGroupWhitelistCache: List<String> = emptyList()
    private var aiGroupBlacklistCache: List<String> = emptyList()
    private var replyRulesInGroupModeCache = 1
    private var myNicknameCache = ""

    /** 每次识别刷新名单与记忆，让运行中修改的范围也参与发送校验。 */
    private fun ensureClassCache(svc: QQAccessibilityService) {
        val cfg = svc.appConfig()
        val scope = cfg.autoReplyScope
        val scopeChanged = scopeCache != scope
        if (scopeChanged || whiteListCache != cfg.neverSkip ||
            manualGroupsCache != cfg.manualGroups || manualPrivatesCache != cfg.manualPrivates) {
            scopeSkippedNames.clear()
        }
        if (scopeChanged) {
            scopeLogged = false
            scopeRawCache = cfg.rawAutoReplyScope
        }
        scopeCache = scope
        whiteListCache = cfg.neverSkip
        manualGroupsCache = cfg.manualGroups
        manualPrivatesCache = cfg.manualPrivates
        replyToNonTextPrivateCache = cfg.replyToNonTextPrivate
        replyToStickersCache = cfg.replyToStickers
        replyModeCache = cfg.replyMode
        aiReadyCache = AiReply.ready(cfg)
        aiGroupModeCache = cfg.aiGroupMode
        aiGroupWhitelistOnlyCache = cfg.aiGroupWhitelistOnly
        groupListsCache = cfg.groupLists
        aiGroupWhitelistCache = cfg.aiGroupWhitelist
        aiGroupBlacklistCache = cfg.aiGroupBlacklist
        replyRulesInGroupModeCache = cfg.replyRulesInGroupMode
        myNicknameCache = cfg.myNickname
        chatTypeCache = HashMap(cfg.chatTypeMemory)
        chatTypeEvidenceCache = HashMap(cfg.chatTypeMemoryEvidence.filterKeys { it in chatTypeCache.keys })
        chatTypeAtCache = HashMap(cfg.chatTypeMemoryAt.filterKeys { it in chatTypeCache.keys })
        if (classCacheLoaded) return
        classCacheLoaded = true
        runCatching {
            if (cfg.chatTypeMemoryVersion < CHAT_MEMORY_CLASSIFIER_VERSION) {
                // 旧版本只有一个 Boolean，不能知道它是怎么判出来的。保留条目供
                // 进入聊天页时复核，但没有 evidence 的条目不会再直接拦截列表行。
                cfg.chatTypeMemoryVersion = CHAT_MEMORY_CLASSIFIER_VERSION
                if (cfg.chatTypeMemory.keys.any { !ChatTypeMemoryPolicy.isStrongEvidence(cfg.chatTypeMemoryEvidence[it]) }) {
                    HistoryLog.add("自动回复：已更新判断依据，以前记下的类型先进聊天页确认")
                }
            }
            scopeRawCache = cfg.rawAutoReplyScope
            scopeCache = AppConfig.normalizeAutoReplyScope(scopeRawCache)
            if (scopeRawCache != scopeCache) {
                cfg.autoReplyScope = scopeCache
            }
            scopeSkippedNames.clear()
            loggedNoNameRows.clear()
            // 上次学到的"有效点击方式"直接沿用：省掉一次必然失败的尝试（≈2 秒 + 一次无效点击）
            if (preferredStrategy < 0) preferredStrategy = cfg.preferredClickStrategy
        }
    }

    /** 记住"哪种点击方式能点开会话"（跨重启沿用） */
    private fun rememberClickStrategy(svc: QQAccessibilityService, strategy: Int) {
        if (strategy < 0 || strategy == preferredStrategy) return
        preferredStrategy = strategy
        runCatching { svc.appConfig().preferredClickStrategy = strategy }
    }

    /** 记住会话类型：内存里改了立刻生效，同时写回配置，下次开机直接可用（快 + 稳定） */
    private fun rememberChatType(
        svc: QQAccessibilityService,
        name: String,
        isGroup: Boolean,
        evidence: String
    ) {
        if (name.isBlank()) return
        val evidenceKey = evidence.trim().ifBlank { "page" }
        val now = System.currentTimeMillis()
        if (chatTypeCache[name] == isGroup && chatTypeEvidenceCache[name] == evidenceKey &&
            chatTypeAtCache[name]?.let { now >= it && now - it < 24 * 60 * 60_000L } == true) return
        chatTypeCache[name] = isGroup
        chatTypeEvidenceCache[name] = evidenceKey
        chatTypeAtCache[name] = now
        runCatching { svc.appConfig().rememberChatType(name, isGroup, evidenceKey, now) }
    }

    /** 手动名单里有没有指定这个会话的类型；null = 没指定 */
    private fun manualVerdict(name: String): Boolean? {
        if (name.isBlank()) return null
        // 私聊名单优先：在「仅私聊模式」下被误判成群聊 = 静默不回，代价更大
        if (manualPrivatesCache.any { it.isNotEmpty() && name.contains(it) }) return false
        if (manualGroupsCache.any { it.isNotEmpty() && name.contains(it) }) return true
        return null
    }
    /**
     * 【群成员数】—— 判断群聊/私聊最可靠的信号（用户建议的方法）。
     *
     * QQ 群聊会把成员数量显示在标题栏，常见写法有：`123人`、`（123）`、`群成员 123`、`共123人`。
     * 只要在**标题栏区域**读到成员数，就能直接定性，不再依赖"标题里有没有'群'字"这种启发式猜测。
     */
    /** 从一段文字解析群成员数；不是成员数文案（或数字不合理）时返回 -1 */
    // 进入当前聊天窗口的时刻；null 表示还没收到窗口切换事件（例如服务在聊天页中途连上）
    private var windowOpenedAt: Long? = null
    private var lastEmptyScanLogAt = 0L
    // 本轮窗口内已经见过的消息文本（用于去重，防止历史/重复内容反复触发）
    private val seen = ArrayDeque<String>()

    /** 息屏挂机：刚从消息列表点进某个未读会话，等聊天打开后回最新一条 */
    private var openedFromList = false
    private var openedTargetSeen = false

    /** 息屏挂机：在列表页点未读会话的最小间隔（防空转） */
    private var lastOpenAttemptAt = 0L

    /** 息屏挂机：诊断日志的最小间隔（防刷屏） */
    private var lastDiagLogAt = 0L

    /** 息屏挂机：是否已导出过一次"某一行"的节点结构（4 种点法都失败时导出，只导出一次） */
    private var rowDumpedOnce = false

    /** 息屏挂机：本轮是否已经因为"这种点法无效"放行过（避免同一轮反复重置等待计时） */
    private var lastStrategyFailed = false

    /** 息屏挂机：是否已经提示过"读态菜单没有区分度"（只提示一次） */
    private var markReadNoiseLogged = false

    /** 息屏挂机：本轮用的点击策略下标（进到会话页后据此记住"哪种点法有效"） */
    private var lastStrategyUsed = -1

    /** 息屏挂机：已经为哪些垃圾行打过"已过滤"日志（每种只打一次，免得刷屏） */
    private val loggedJunkKeys = mutableSetOf<String>()

    /** 息屏挂机：上次做全表扫描的时刻（两次之间只扫最上面几行，省开销） */

    /** 息屏挂机：上一次"暂停原因"及其日志时刻（避免每跳都刷同一条） */
    private var lastPauseReason = ""
    private var lastPauseLogAt = 0L

    /** 息屏挂机：上一次"心跳正常"日志的时刻 */
    private var lastAliveLogAt = 0L

    /** 息屏挂机：点入会话回复后，是否正在等发送结束（发送完才回列表，否则输入框会被提前带走） */
    private var waitSendBeforeLeaving = false
    private val postSendGate = PostSendLeaveGate()
    private val replyHandoff = ReplyHandoffPolicy()
    private val deferredIncoming = DeferredIncoming()
    private val incomingTimeline = ChatIncomingTimeline()
    private var activeIncomingText = ""

    /** 息屏挂机：已经打过"判定为群聊"依据日志的会话名（每个会话只打一次，便于确认是否误判） */
    private val loggedGroupKeys = mutableSetOf<String>()

    /** 每个未确认会话首次导出标题栏，不让前几个群聊耗尽私聊的诊断额度。 */
    private val headerDumps = mutableSetOf<String>()
    private val overlayReadChats = mutableSetOf<String>()
    private val unknownChats = linkedSetOf<String>()
    private var typeProbe: ChatTypeProbe? = null
    private var typeProbeWindowClass = ""
    /** Last real settings-page snapshot seen during the probe.  The page is
     * usually gone by the time a failed/unknown probe is logged, so retain it
     * instead of dumping the restored chat page. */
    private var typeProbeSettingsNodes: List<ChatPageReader.Node> = emptyList()
    private var typeProbeSettingsClass = ""
    private val typeProbeBudget = ChatTypeProbeBudget()
    /** 前台模式在核实期间已建立 seen 基线的那条消息，确认后补交给回复引擎。 */
    private var typeProbePendingText = ""

    /** 息屏挂机：上一轮「标为已读」是否有区分度（没有才需要额外遍历去算未读角标） */
    private var markReadSignalUseful = true

    /** 息屏挂机：待导出结构的行名（点进去发现不是会话时记下，下一轮拿到节点后导出） */
    private var pendingRowDumpKey = ""

    /** 息屏挂机：上一次点击的开头行名（点进去不是会话时用它做"永久过滤"的 key） */
    private var lastOpenedName = ""
    private var lastOpenedPreview = ""
    private var lastOpenedPreviewWasAssistant = false
    private var lastOpenedUnreadCount = 0
    private var lastOpenedMentionEvidenceText = ""
    private var lastOpenedRowContent: String? = null
    // COMMON-BEGIN: monitor.mention-state
    private val pendingGroupMentions = PendingGroupMentions()
    private var mentionSearchChat = ""
    private var mentionSearchPreview = ""
    private var mentionSearchStarted = 0L
    private val mediaProbes = MediaProbeQueue()
    private var mentionSearchPages = 0
    private var mentionSearchScrolledAt = 0L
    private val mentionJump = QqMentionJumpPolicy.Attempt()
    private var mentionJumpBefore = ""
    private var mentionJumpTarget = ""
    private var mentionJumpResolved: UnreadMessageSelector.Bubble? = null
    private var mentionResolvedNative = false
    private var mentionNativeRequired = false
    private var mentionScrollBefore = ""
    private var mentionScrollViewport: ChatPageReader.Bounds? = null
    private var mentionScrollGesture = false
    private var formationDiagnosticSignature = ""
    private val formationDiagnosticThrottle = GroupDiagnosticThrottle()

    private data class MentionSearch(val waiting: Boolean = false, val failed: Boolean = false,
                                     val bubble: UnreadMessageSelector.Bubble? = null, val nativeJump: Boolean = false)

    private fun confirmedMentionContext(chat: String, nickname: String, now: Long): Boolean =
        (lastOpenedName == chat && MentionDetector.hasEvidence(lastOpenedMentionEvidenceText, nickname)) ||
            pendingGroupMentions.hasPending(chat, now)

    private fun nativeMentionButton(svc: QQAccessibilityService, r: ScanResult): ChatPageReader.Node? {
        val root = svc.rootInActiveWindow ?: return null
        try {
            if (svc.classifyPage(root) != QQAccessibilityService.Page.CHAT) return null
            val captured = ChatPageReader.normalizeForWindow(captureChatNodes(root), r.screenWidth)
            val page = ChatPageReader.read(captured, r.screenWidth, r.screenHeight,
                ChatPageReader.Environment(FakeScreenOffService.isAlive(), QQAccessibilityService.isQQForeground(), true)) ?: return null
            if (!sameReplyTarget(page.title, r.chatName)) return null
            return QqMentionJumpPolicy.button(captured, r.screenWidth, r.screenHeight, page.usedOverlayBounds,
                confirmedMentionContext(r.chatName, MentionDetector.nicknameForChat(r.chatName, svc.appConfig().myNickname), System.currentTimeMillis()))
        } finally { root.recycle() }
    }

    private fun locatePriorityMention(svc: QQAccessibilityService, r: ScanResult, cfg: AppConfig,
                                      preview: String, evidence: String, now: Long): MentionSearch {
        val self = GroupReplyRuntime.selfIdentity(cfg, r.chatName, r.visibleBubbles.mapNotNull { it.sender })
        val nickname = self.primaryName
        if (r.isGroup != true) return MentionSearch()
        val nativePresent = nativeMentionButton(svc, r) != null
        val inline = GroupMentionPolicy.locateInline(r.visibleBubbles, r.screenWidth, r.screenHeight, self.allNames) {
            ReplyWatermark.hasReplied(r.chatName, it) || isSelfText(svc, r.chatName, it) ||
                GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it, now)
        }
        if (inline == null && pendingGroupMentions.searchSuppressed(r.chatName, preview, now)) return MentionSearch(failed = true)
        if (!MentionDetector.hasEvidence(evidence, nickname) && !nativePresent &&
            !pendingGroupMentions.hasPending(r.chatName, now) && inline == null) return MentionSearch()
        if (mentionSearchChat != r.chatName || !GroupMentionPolicy.sameSearchPreview(mentionSearchPreview, preview)) {
            mentionSearchChat = r.chatName
            mentionSearchPreview = preview
            mentionSearchStarted = now
            mentionSearchPages = 0
            mentionSearchScrolledAt = 0
            mentionJump.reset()
            mentionJumpResolved = null
            mentionResolvedNative = false
            mentionNativeRequired = pendingGroupMentions.requiresNative(r.chatName, now)
            mentionJumpTarget = ""
            mentionScrollBefore = ""
            mentionScrollViewport = null
            mentionScrollGesture = false
            pendingGroupMentions.offer(r.chatName, preview, evidence, now)
        }
        if (inline != null && !mentionJump.attempted && mentionJumpResolved == null) {
            mentionJumpResolved = inline
            mentionResolvedNative = false
            HistoryLog.add("AI 群 @ 定位[${r.chatName}]：第 $mentionSearchPages 屏明确点名，停止翻屏；发言人已知=${inline.sender != null}")
            return MentionSearch(bubble = inline)
        }
        if (nativePresent) {
            mentionNativeRequired = true
            pendingGroupMentions.requireNative(r.chatName)
        }
        fun unavailable(text: String) = ReplyWatermark.hasReplied(r.chatName, text) ||
            isSelfText(svc, r.chatName, text) || GroupReplyRuntime.mentionDeferrals.contains(r.chatName, text, now)
        fun recordSearchFailure(): Boolean {
            val retry = pendingGroupMentions.failed(r.chatName, now)
            if (!retry) GroupReplyRuntime.mentionBacklog.searchExhausted(r.chatName, mentionSearchPreview)
            return retry
        }
        fun handledFailure(): MentionSearch {
            recordSearchFailure()
            HistoryLog.add("AI 群 @ 暂缓[${r.chatName}]：定位到已回复或暂缓的原文，返回列表，等待新消息")
            return MentionSearch(failed = true)
        }
        mentionJumpResolved?.let {
            if (unavailable(it.text)) return handledFailure()
            return MentionSearch(bubble = it, nativeJump = mentionResolvedNative)
        }
        if (mentionJump.attempted) {
            val observation = mentionJump.observe(r.visibleBubbles, r.screenWidth, r.screenHeight, nickname, now)
            val landed = observation.bubble
            if (landed != null && unavailable(landed.text)) return handledFailure()
            if (landed != null) {
                mentionJumpResolved = landed
                mentionResolvedNative = true
                HistoryLog.add("AI 群 @ 定位[${r.chatName}]：QQ 原生定位命中；发言人=${landed.sender ?: "未知"}；正文=${landed.text.take(40)}；不依赖列表最新预览；节点=$mentionJumpTarget；页面签名=${mentionJumpBefore.hashCode()}→${QqMentionJumpPolicy.signature(r.visibleBubbles).hashCode()}")
                return MentionSearch(bubble = landed, nativeJump = true)
            }
            if (observation.waiting) return MentionSearch(waiting = true)
            val retry = recordSearchFailure()
            HistoryLog.add("AI 群 @ 未定位[${r.chatName}]：原生入口仅点击一次，未确认原气泡；节点=$mentionJumpTarget；页面签名=${mentionJumpBefore.hashCode()}→${QqMentionJumpPolicy.signature(r.visibleBubbles).hashCode()}；返回列表，不补点、不继续翻屏；" +
                if (retry) "保留 60 秒待办，下次重新核验入口" else "两次未定位，同一预览及截断变体十分钟内不再搜索；新 @ 信号可重试")
            return MentionSearch(failed = true)
        }
        // Find candidates first, but a plain copied body must not consume QQ's
        // native outstanding-mention signal. The button may point to a different message.
        val candidate = GroupMentionPolicy.locate(preview, r.visibleBubbles, r.screenWidth, r.screenHeight)
            ?: GroupMentionPolicy.locateBadgeTail(preview, evidence, r.visibleBubbles, r.screenWidth, r.screenHeight,
                lastOpenedUnreadCount, nickname)
        val latest = UnreadMessageSelector.latestIncoming(r.visibleBubbles, r.screenWidth, r.screenHeight)
        val anchor = GroupSpeakerPolicy.preview(preview)
        val directSender = latest?.let { GroupSpeakerPolicy.resolveIncoming(it, true, r.visibleBubbles, r.screenWidth, r.screenHeight, preview) }
        val latestCandidate = if (mentionSearchPages == 0 && latest != null && anchor != null && directSender == anchor.sender &&
            GroupMentionPolicy.matches(anchor.body, latest) && r.visibleBubbles.count {
                it.left >= 0 && it.left < r.screenWidth * .45f && it.right > it.left && GroupMentionPolicy.matches(anchor.body, it.text)
            } == 1) r.visibleBubbles.filter {
                it.left >= 0 && it.left < r.screenWidth * .45f && it.right > it.left && it.text == latest
            }.maxByOrNull { it.top }?.copy(sender = directSender, senderEvidence = "list-exact") else null
        val matched = candidate ?: latestCandidate
        if (matched != null && unavailable(matched.text) && !mentionNativeRequired) return handledFailure()
        val found = matched?.takeUnless { unavailable(it.text) }
        if (found == null && mentionSearchPages == 0 && now - mentionSearchStarted < 900) {
            if (now == mentionSearchStarted) HistoryLog.add("AI 群 @ 首屏[${r.chatName}]：气泡=${r.visibleBubbles.size}；未读=$lastOpenedUnreadCount；等待页面稳定再核对")
            return MentionSearch(waiting = true)
        }
        if (!mentionJump.attempted && !svc.isUserTakeoverActive()) {
            val root = svc.rootInActiveWindow
            var clicked = false
            try {
                if (root == null || svc.classifyPage(root) != QQAccessibilityService.Page.CHAT) {
                    if (now - mentionSearchStarted < 10_000) return MentionSearch(waiting = true)
                    recordSearchFailure()
                    return MentionSearch(failed = true)
                } else {
                    val captured = ChatPageReader.normalizeForWindow(captureChatNodes(root), r.screenWidth)
                    val page = ChatPageReader.read(captured, r.screenWidth, r.screenHeight,
                        ChatPageReader.Environment(FakeScreenOffService.isAlive(), QQAccessibilityService.isQQForeground(), true))
                    if (page == null || !sameReplyTarget(page.title, r.chatName) ||
                        QqMentionJumpPolicy.signature(page.bubbles) != QqMentionJumpPolicy.signature(r.visibleBubbles)) {
                        if (now - mentionSearchStarted < 10_000) return MentionSearch(waiting = true)
                        recordSearchFailure()
                        HistoryLog.add("AI 群 @ 未定位[${r.chatName}]：复查时页面仍不稳定，停止翻屏")
                        return MentionSearch(failed = true)
                    }
                    val target = QqMentionJumpPolicy.button(captured, r.screenWidth, r.screenHeight, page.usedOverlayBounds,
                        MentionDetector.hasEvidence(evidence, nickname) || pendingGroupMentions.hasPending(r.chatName, now))
                    if (target != null &&
                        QqMentionJumpPolicy.needsNativeNavigation(true, found, preview, nickname)) {
                        mentionJumpBefore = QqMentionJumpPolicy.signature(page.bubbles)
                        mentionJumpTarget = "id=${target.resourceId}；parent=${captured.getOrNull(target.parentIndex)?.resourceId.orEmpty()}；text=${StructuredJson.encode(target.text)}；desc=${StructuredJson.encode(target.description)}；bounds=${target.bounds}"
                        mentionJump.start(now, mentionJumpBefore,
                            ChatPageReader.messageViewport(captured, r.screenWidth, r.screenHeight)?.top ?: (r.screenHeight / 5))
                        mentionNativeRequired = true
                        pendingGroupMentions.requireNative(r.chatName)
                        val queue = ArrayDeque<AccessibilityNodeInfo>()
                        queue.addLast(AccessibilityNodeInfo.obtain(root))
                        try {
                            var dispatched = false
                            while (queue.isNotEmpty() && !dispatched) {
                                val node = queue.removeFirst()
                                try {
                                    val area = Rect().also { node.getBoundsInScreen(it) }
                                    val label = node.text?.toString().orEmpty().trim()
                                    val description = node.contentDescription?.toString().orEmpty()
                                    val parentId = node.parent?.let { parent ->
                                        try { parent.viewIdResourceName.orEmpty() } finally { parent.recycle() }
                                    }.orEmpty()
                                    if (node.isClickable && node.viewIdResourceName.orEmpty() == target.resourceId &&
                                        parentId == captured.getOrNull(target.parentIndex)?.resourceId.orEmpty() &&
                                        label == target.text && description == target.description &&
                                        area.left == target.bounds.left && area.top == target.bounds.top &&
                                        area.right == target.bounds.right && area.bottom == target.bounds.bottom && !svc.isUserTakeoverActive()) {
                                        svc.markSelfAction()
                                        dispatched = true
                                        clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                                    }
                                    if (!dispatched) for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
                                } finally { node.recycle() }
                            }
                        } finally { while (queue.isNotEmpty()) queue.removeFirst().recycle() }
                    }
                }
            } finally { root?.recycle() }
            if (mentionJump.attempted) {
                HistoryLog.add("AI 群 @ 点击[${r.chatName}]：第 1/1 次；节点=$mentionJumpTarget；节点接受=$clicked；页面签名=${mentionJumpBefore.hashCode()}；只观察跳转，拒绝坐标补点")
                return MentionSearch(waiting = true)
            }
        }
        if (found != null && (!mentionNativeRequired ||
            !QqMentionJumpPolicy.needsNativeNavigation(true, found, preview, nickname))) {
            mentionJumpResolved = found
            mentionResolvedNative = false
            HistoryLog.add("AI 群 @ 定位[${r.chatName}]：${if (mentionSearchPages == 0) "屏内匹配命中（第 0 屏）" else "上翻 $mentionSearchPages 屏命中"}；发言人=${found.sender ?: "未知"}；正文=${found.text.take(40)}")
            return MentionSearch(bubble = found)
        }
        GroupMentionPolicy.unsearchableReason(preview, nickname)?.let { reason ->
            val retry = recordSearchFailure()
            HistoryLog.add("AI 群 @ 未定位[${r.chatName}]：屏内未命中原因=$reason；缺少可匹配原文，不上翻、不猜屏底消息；" +
                if (retry) "保留待办，等待 QQ 原生入口或更完整正文" else "两次未定位，同一预览及截断变体十分钟内不再搜索；新 @ 信号可重试")
            return MentionSearch(failed = true)
        }
        if (now - mentionSearchScrolledAt < 650 && mentionSearchPages > 0) return MentionSearch(waiting = true)
        val signature = QqMentionJumpPolicy.signature(r.visibleBubbles)
        if (mentionSearchPages > 0 && signature == mentionScrollBefore && !mentionScrollGesture &&
            now - mentionSearchScrolledAt < 2500 && !svc.isUserTakeoverActive()) {
            mentionScrollViewport?.let { area ->
                mentionScrollGesture = true
                if (svc.swipeList((area.left + area.right) / 2, area.top + (area.bottom - area.top) / 4,
                    (area.left + area.right) / 2, area.top + (area.bottom - area.top) * 3 / 4, "QQ @ 原文上翻：节点滚动未改变页面")) {
                    mentionSearchScrolledAt = now
                    HistoryLog.add("AI 群 @ 定位[${r.chatName}]：节点滚动未改变页面，改用已确认消息列表内手势")
                    return MentionSearch(waiting = true)
                }
            }
        }
        if (mentionSearchPages < 6 && now - mentionSearchStarted < 10_000 && !svc.isUserTakeoverActive()) {
            val root = svc.rootInActiveWindow
            var moved = false
            mentionScrollGesture = false
            try {
                if (root != null && svc.classifyPage(root) == QQAccessibilityService.Page.CHAT) {
                    val captured = ChatPageReader.normalizeForWindow(captureChatNodes(root), r.screenWidth)
                    val messageList = ChatPageReader.messageViewport(captured, r.screenWidth, r.screenHeight)
                    val nodes = ArrayDeque<AccessibilityNodeInfo>()
                    nodes.addLast(AccessibilityNodeInfo.obtain(root))
                    var count = 0
                    try {
                        while (nodes.isNotEmpty() && count++ < 300 && !moved) {
                            val node = nodes.removeFirst()
                            try {
                                val area = Rect().also { node.getBoundsInScreen(it) }
                                val cls = node.className?.toString().orEmpty()
                                if ((node.isScrollable || cls.contains("ListView") || cls.contains("RecyclerView")) &&
                                    area.height() > r.screenHeight / 4 && area.top < r.screenHeight / 2 &&
                                    (messageList == null || messageList == ChatPageReader.Bounds(area.left, area.top, area.right, area.bottom))) {
                                    mentionScrollViewport = ChatPageReader.Bounds(area.left.coerceAtLeast(0), area.top.coerceAtLeast(0),
                                        area.right.coerceAtMost(r.screenWidth), area.bottom.coerceAtMost(r.screenHeight * 9 / 10))
                                    moved = node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                                    if (!moved) mentionScrollViewport?.let { list ->
                                        mentionScrollGesture = true
                                        moved = svc.swipeList((list.left + list.right) / 2, list.top + (list.bottom - list.top) / 4,
                                            (list.left + list.right) / 2, list.top + (list.bottom - list.top) * 3 / 4, "QQ @ 原文上翻：节点不支持滚动")
                                    }
                                }
                                if (!moved) for (i in 0 until node.childCount) node.getChild(i)?.let { nodes.addLast(it) }
                            } finally { node.recycle() }
                        }
                    } finally { while (nodes.isNotEmpty()) nodes.removeFirst().recycle() }
                }
            } finally { root?.recycle() }
            if (moved) {
                mentionSearchPages++
                mentionScrollBefore = signature
                mentionSearchScrolledAt = now
                HistoryLog.add("AI 群 @ 定位[${r.chatName}]：查找屏外原文，上翻第 $mentionSearchPages 屏（最多六屏／十秒）")
                return MentionSearch(waiting = true)
            }
        }
        val retry = recordSearchFailure()
        HistoryLog.add("AI 群 @ 未定位[${r.chatName}]：已上翻 $mentionSearchPages 屏；${if (retry) "保留 60 秒待办，再试一次" else "两次失败，同一预览及截断变体十分钟内不再翻屏；新 @ 信号可重试"}；不回复屏底其他人的消息")
        return MentionSearch(failed = true)
    }
    private fun groupTurns(svc: QQAccessibilityService, cfg: AppConfig, r: ScanResult,
                           rows: List<UnreadMessageSelector.Bubble>, now: Long, prefix: String): List<GroupTurnSelector.Turn> {
        if (r.isGroup != true || rows.isEmpty() || !ReplyModePolicy.usesAi(cfg.replyMode) || cfg.aiGroupMode == 0)
            return emptyList()
        val identity = GroupReplyRuntime.turnIdentity(cfg, r.chatName, r.visibleBubbles.mapNotNull { it.sender })
        val ignored = cfg.groupIgnoredSenders
        return rows.mapIndexedNotNull { index, row ->
            val text = row.text
            val sender = GroupSpeakerPolicy.cleanName(row.sender) ?: return@mapIndexedNotNull null
            if (!GroupTurnSelector.verified(r.visibleBubbles, text, sender) ||
                isSelfText(svc, r.chatName, text) ||
                ReplyWatermark.hasReplied(r.chatName, text) || GroupReplyRuntime.mentionDeferrals.contains(r.chatName, text, now) ||
                GroupAutomationPolicy.reason(text, sender, ignored) != null || !ChatMemoryPolicy.safeText(text) ||
                GroupMediaQuestionPolicy.isCancellation(text) || GroupMediaQuestionPolicy.reason(text) != null ||
                GroupIncomingScorer.cancelled(row, r.visibleBubbles, r.screenWidth, r.screenHeight))
                return@mapIndexedNotNull null
            val kind = identity.kind(text)
            if (cfg.aiGroupMode == 1 && kind != GroupTurnSelector.Kind.MENTION) return@mapIndexedNotNull null
            GroupTurnSelector.Turn(text, sender, "$prefix:$index", now, kind)
        }
    }

    private fun tryGroupChoice(svc: QQAccessibilityService, cfg: AppConfig, r: ScanResult,
                               turns: List<GroupTurnSelector.Turn>): Boolean =
        AutoReplyEngine.tryGroupChoice(svc, cfg, r.chatName, turns) check@{ target ->
            val root = svc.currentRoot() ?: return@check false
            try {
                val current = if (svc.classifyPage(root) == QQAccessibilityService.Page.CHAT && svc.chatInputEmpty(root))
                    scanMessages(svc, root) else null
                if (current == null || current.isGroup != true || !sameReplyTarget(current.pageChatName, r.chatName) ||
                    groupPriorityBlock(svc, current) != null) false else {
                    val page = current.visibleBubbles
                    val identity = GroupReplyRuntime.turnIdentity(cfg, r.chatName, page.mapNotNull { it.sender })
                    val evidence = GroupIncomingScorer.replyEvidence(page, current.screenWidth, current.screenHeight,
                        AiBubblePolicy.Continuation(target.text, "", false, sender = target.sender, group = true, selectedAt = target.at),
                        identity.self.allNames) { isSelfText(svc, r.chatName, it) }
                    val top = page.singleOrNull { GroupSpeakerPolicy.sameBody(it.text, target.text) }?.top ?: return@check false
                    (evidence.latestIncoming == target.text && page.none { it.top > top && it.left < current.screenWidth * .45f &&
                        identity.address(it.text) != null && !ReplyWatermark.hasReplied(r.chatName, it.text) &&
                        !GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it.text, System.currentTimeMillis()) })
                        .also { if (it) activeIncomingText = target.text }
                }
            } finally { root.recycle() }
        }

    private fun groupPriorityBlock(svc: QQAccessibilityService, r: ScanResult): String? {
        if (pendingGroupMentions.hasPending(r.chatName, System.currentTimeMillis())) return "尚有 @ 原文待定位"
        if (nativeMentionButton(svc, r) != null) return "QQ 仍有待处理的有人 @ 我入口"
        val names = GroupReplyRuntime.selfIdentity(svc.appConfig(), r.chatName, r.visibleBubbles.mapNotNull { it.sender }).allNames
        if (GroupIncomingScorer.pick(r.visibleBubbles, r.screenWidth, r.screenHeight, names) {
                ReplyWatermark.hasReplied(r.chatName, it) || isSelfText(svc, r.chatName, it) ||
                    GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it, System.currentTimeMillis())
            } != null) return "屏内尚有未回复的明确 @"
        return null
    }

    // COMMON-END: monitor.mention-state


    private fun tryVisibleGroupFormation(svc: QQAccessibilityService, cfg: AppConfig, r: ScanResult, now: Long): Boolean {
        if (r.isGroup != true || svc.isReplyPending() || AutoReplyEngine.isAiPending() ||
            groupPriorityBlock(svc, r) != null) return false
        val started = AutoReplyEngine.tryGroupFormation(svc, cfg, r.chatName) { groupPriorityBlock(svc, r) }
    // COMMON-BEGIN: monitor.formation-handoff
        if (started) { lastReplyAt = now; waitSendBeforeLeaving = true; replyHandoff.reset() }
        if (!started && cfg.replyMode in 3..4 && AiReply.ready(cfg) &&
            GroupReplyRuntime.formationTurn(cfg, r.chatName, now) != null) {
            val gate = GroupReplyRuntime.replies.check(r.chatName, cfg.activeGroupBlacklist, cfg.aiGroupWhitelist,
                cfg.groupLists.white, now, cfg.aiGroupCooldownSec, cfg.aiGroupFloodGuardSec, cfg.aiGroupMaxPerHour)
            val wait = maxOf(AutoReplyEngine.replyCooldownRemainingMs(cfg, r.chatName, now), gate.retryAfterSec * 1000)
            if ((gate.allowed || gate.gate in setOf(AiGroupGate.Gate.COOLDOWN, AiGroupGate.Gate.FLOOD)) && wait in 1..10_000) {
                // Do not leave after the normal 1.5s handoff and lose a ready formation
                // merely because the just-sent @ reply still has a short cooldown.
                waitSendBeforeLeaving = true
                replyHandoff.reset()
                return true
            }
        }
        return started
    // COMMON-END: monitor.formation-handoff
    }

    /** 列表行名是点击时的权威会话键，只做可逆的显示清洗，不套聊天页标题启发式。 */
    private fun sanitizeListChatName(value: String): String =
        value.replace(Regex("[\\s\\u200B-\\u200D\\uFEFF\\u2060]+"), " ").trim().take(40)

    private fun clearOpenedListContext() {
        groupRead.stop()
        openedTargetSeen = false
        lastOpenedName = ""
        lastOpenedPreview = ""
        lastOpenedPreviewWasAssistant = false
        lastOpenedUnreadCount = 0
        lastOpenedMentionEvidenceText = ""
        lastOpenedRowContent = null
    // COMMON-BEGIN: monitor.mention-clear
        mentionSearchChat = ""
        mentionSearchPages = 0
        mentionJump.reset()
        mentionJumpResolved = null
    // COMMON-END: monitor.mention-clear
    }
    private data class UnreadItem(val text: String, val occurrenceId: String)
    private val unreadBatch = ArrayDeque<UnreadItem>()
    private var unreadBurst: IncomingBurst? = null
    private var unreadBatchAttempts = 0
    private var unreadBatchChat = ""
    private var unreadBatchSent = false
    private var unreadBatchAnyReply = false
    /** QQ's list-level [有人@我] marker must survive pauses between batch replies. */
    private var unreadBatchMentionEvidence = false

    /**
     * 息屏挂机：已经验证过有效的点击策略，-1 = 还不知道。
     * 学到之后就固定先用它 —— 否则每条新消息都要把 7 种点法从头试一遍，慢且吵。
     */
    private var preferredStrategy = -1

    /**
     * 最近一次"决定回复"的时刻。**会被后台线程读**，所以必须 @Volatile。
     *
     * 用途：防"回复"和"离开会话页"打架。实测日志里出现过这样的时序 ——
     * 12 秒无消息 → 强制返回列表（延迟 2.5 秒才按 BACK）→ 期间来了新消息开始回复 →
     * BACK 正好落在输入/发送过程中，于是这次回复没发出去。用户看到的就是"有时候能回、有时候不能回"。
     */
    @Volatile
    private var lastReplyAt = 0L

    /** 息屏挂机：首次「未发现未读角标」的时刻，用于等列表真正渲染后再导出结构诊断 */
    private var firstNoUnreadAt = 0L

    /** 息屏挂机：是否已导出过一次列表节点结构 */
    private var listDumpedOnce = false

    /** 按会话名保存最近看到的行；翻页后同一位置会换人，不能按下标比较。 */
    private val listState = ConversationListState()

    /** 息屏挂机：列表基线是否已建立 */
    private var listBaselineReady = false

    /** 息屏挂机：等待稳定的列表快照（要连续多次一致才算稳，避开刚拉起 QQ 时列表还在渲染的中间态） */
    private var listPending: List<String>? = null
    private var listStableCount = 0

    /** 息屏挂机：点入会话的时刻 */
    private var openedFromListAt = 0L

    /**
     * 息屏挂机：连续停留在「没有新消息的聊天页」的起始时刻（0 = 不在这种状态）。
     * 超时后强制回消息列表 —— 这是防"永久卡死在某个会话页"的兜底：
     * 只要返回列表那一步因为任何原因（Shizuku 没就绪、节点点空、QQ 版本差异）没生效，
     * 心跳就会在这里把流程拉回正轨，而不是傻等在聊天页里再也不动。
     */
    private var chatIdleSince = 0L

    /** 息屏挂机：上一次点入的整行文本（点进去到不了聊天页时用它拉黑） */
    private var lastOpenedKey = ""
    /** 点入失败后待重试的会话名；下一轮优先重试，别被列表扫描回顶冲掉。 */
    private var retryRowKey = ""

    /** 息屏挂机：点进去到不了聊天页的行（按整行文本记），别再点 */
    private val badRows = mutableSetOf<String>()
    private val coolingRowLogAt = LinkedHashMap<String, Long>()
    /** Number of rows filtered while building the most recent list snapshot. */
    private var lastSkippedJunkRows = 0
    private var lastSkippedNoReplyRows = 0
    private var lastSkippedChannelRows = 0

    /** 已确认是频道/聚合入口的会话名，本轮内直接跳过，避免再次点入非聊天页。 */
    private val loggedChannelKeys = mutableSetOf<String>()

    /** 息屏挂机：每行已经尝试点入过几次（回不了的会话试满就拉黑） */
    private val rowRetry = mutableMapOf<String, Int>()

    /** 息屏挂机：第一次真正看到会话列表的时刻（基线建立超时兜底用） */
    private var listFirstRowAt = 0L

    /** 当前会话列表扫描方向；到达底部后反向回到顶部。 */
    private var listScrollForward = true
    private var lastListScrollAt = 0L
    private var nextPeriodicSweepAt = 0L
    private var lastListScrollLogAt = 0L
    /** Compare the unfiltered viewport, never unread counters or message previews. */
    private var pendingScrollViewportKey = ""
    private var pendingScrollAt = 0L
    private var pendingScrollForward = true
    private var pendingScrollGesture = false
    private var pendingTopJump = false
    private val scrollBoundary = ListScrollPolicy.BoundaryConfirmation()
    private val idleListViewport = ListScrollPolicy.IdleViewport()
    private val listScanSchedule = ConversationScanSchedule()
    private var rawListViewportKey = ""
    /** Short hold after a confirmed list edge; prevents the next heartbeat from
     * issuing another gesture while QQ is still settling or being re-positioned. */
    private var scrollBoundaryHoldUntil = 0L
    private var lastListViewportKey = ""
    private var lastListProgressAt = 0L
    private var stalledListSince = 0L
    private val stalledScrollDirections = mutableSetOf<Boolean>()
    private var forceGestureScroll = false
    private var topSweepDisabledUntil = 0L
    private var lastStallRecoveryAt = 0L

    /** 息屏挂机：上一次请求服务「点底部消息标签拉回列表」的时刻（节流） */
    private var lastNavHelpAt = 0L

    /** 息屏挂机：本轮心跳的启动时刻（开局 QQ 常停在上次的聊天页，需要先拉回列表） */
    private var pilotStartedAt = 0L
    private var messageListRequiredAfterQqLaunch = false

    /**
     * 息屏挂机开始时清空本轮**全部**状态。
     *
     * 特别注意 openedFromList：它是"刚从列表点入会话"的标记。上一轮挂机结束时心跳停下，
     * 没人清它 → 残留成 true → 下一轮开局第 1 秒就把 QQ 当前页面当成"刚点入的会话"，
     * 直接回一句再返回列表，整个流程从第 1 秒就全乱了。（实测日志：开局 1 秒就出现"点入跳过"）
     */
    fun resetListBaseline() {
        groupRead.stop()
    // COMMON-BEGIN: monitor.mention-reset
        pendingGroupMentions.clear()
        mediaProbes.clear()
        formationDiagnosticThrottle.clear()
        GroupReplyRuntime.skipDiagnostics.clear()
        mentionJump.reset()
        formationDiagnosticSignature = ""
        GroupReplyRuntime.samples.clear()
        GroupReplyRuntime.clearMentionPriority()
        MentionDetector.clearConfirmedNames()
        mentionSearchChat = ""
        mentionSearchPages = 0
    // COMMON-END: monitor.mention-reset
        replyHandoff.reset()
        pageRecovery.reset()
        messageListRequiredAfterQqLaunch = false
        pageDiagnostics.clear()
        mutedChatsUntil.clear()
        listBaselineReady = false
        listState.clear()
        listPending = null
        listStableCount = 0
        listFirstRowAt = 0L
        listScrollForward = true
        lastListScrollAt = 0L
        nextPeriodicSweepAt = 0L
        pendingScrollAt = 0L
        scrollBoundary.reset()
        idleListViewport.reset()
        listScanSchedule.reset()
        rawListViewportKey = ""
        scrollBoundaryHoldUntil = 0L
        lastListScrollLogAt = 0L
        pendingScrollViewportKey = ""
        lastListViewportKey = ""
        lastListProgressAt = 0L
        stalledListSince = 0L
        stalledScrollDirections.clear()
        forceGestureScroll = false
        topSweepDisabledUntil = 0L
        lastStallRecoveryAt = 0L
        rowRetry.clear()
        retryRowKey = ""
        badRows.clear()
        coolingRowLogAt.clear()
        loggedChannelKeys.clear()
        openedFromList = false
        openedFromListAt = 0L
        lastOpenedKey = ""
        lastOpenAttemptAt = 0L
        firstNoUnreadAt = 0L
        listDumpedOnce = false
        lastNavHelpAt = 0L
        chatIdleSince = 0L
        // 分类用的名单/记忆重新读一遍：用户可能在设置里改过（下次开挂机生效）
        classCacheLoaded = false
        scopeLogged = false
        loggedJunkKeys.clear()
        lastUnreadDiagAt = 0L
        lastUnreadDiagSummary = ""
        noCandidateBackoffUntil = 0L
        lastMuteDiagSummary = ""
        markReadSignalUseful = true
        pendingRowDumpKey = ""
        lastOpenedName = ""
        lastOpenedPreview = ""
        lastOpenedPreviewWasAssistant = false
        lastOpenedUnreadCount = 0
        lastOpenedMentionEvidenceText = ""
        lastOpenedRowContent = null
        unreadBatch.clear()
        unreadBatchChat = ""
        unreadBatchSent = false
        unreadBatchAnyReply = false
        unreadBatchMentionEvidence = false
        lastReplyAt = 0L
        lastStrategyUsed = -1
        // preferredStrategy **不重置**：它是"这台设备上哪种点击方式有效"的事实，
        // 与本次挂机无关。重置的话每次开挂机都要从策略 0 重新试一遍，白费一轮点击和时间。
        waitSendBeforeLeaving = false
        postSendGate.reset()
        deferredIncoming.clear()
        incomingTimeline.reset("", emptyList())
        activeIncomingText = ""
        loggedGroupKeys.clear()
        headerDumps.clear()
        overlayReadChats.clear()
        unknownChats.clear()
        typeProbe = null
        typeProbeWindowClass = ""
        typeProbeSettingsNodes = emptyList()
        typeProbeSettingsClass = ""
        typeProbeBudget.resetRun()
        typeProbePendingText = ""
        lastPauseReason = ""
        lastPauseLogAt = 0L
        lastAliveLogAt = 0L
        pilotStartedAt = System.currentTimeMillis()
    }

    private fun rowState(row: ListRow) = ConversationListState.Row(row.name, row.preview.ifBlank { row.text },
        row.channelEntryReason != null, row.mentionEvidenceText.startsWith("[有人@我]"), row.unreadCount)

    private fun rowContentKey(row: ListRow): String = rowState(row).content

    private fun rowOpenCooling(row: ListRow, now: Long): Boolean {
        val key = rowState(row).key
        val nickname = MentionDetector.nicknameForChat(row.name, myNicknameCache)
        // A group that was entered without a reply stays skipped through ordinary chatter;
        // only a fresh @ evidence or expiry reopens it.
        if (GroupReplyRuntime.noReplyCooling(row.name, now,
                MentionDetector.hasEvidence(row.mentionEvidenceText, nickname))) return true
        val decision = listState.cooling(rowState(row), now) { QqPendingMessages.isNewerThan(row.name, it) }
        if (!decision.cooling) {
            coolingRowLogAt.remove(key)
            if (decision.contentChanged) {
                val reason = if (row.mentionEvidenceText.startsWith("[有人@我]")) "新的 @ 标记或未读" else "列表预览已更新"
                HistoryLog.add("自动回复：可以再回复「${row.name.take(24)}」了（$reason）")
            }
            return false
        }
        return true
    }

    private fun markNoReplyRowCooldown(name: String, now: Long, contentKey: String? = null) {
        if (name.isBlank()) return
        val key = ConversationListState.key(name)
        listState.postpone(key, now, NO_REPLY_ROW_COOLDOWN_MS, contentKey)
        HistoryLog.debug("自动回复：会话[$key]进入无回复冷却 ${NO_REPLY_ROW_COOLDOWN_MS / 1000} 秒")
    }

    /** Group no-reply cooldown: ordinary preview updates do not reopen it, a new @ or expiry does. */
    private fun markGroupNoReplyCooldown(name: String, now: Long, mentioned: Boolean, reason: String = "") {
        if (name.isBlank()) return
        GroupReplyRuntime.noteNoReply(name, now, mentioned)
        HistoryLog.debug("自动回复：群[$name]无回复冷却 ${GroupReplyRuntime.NO_REPLY_COOLDOWN_MS / 1000} 秒" +
            "（普通新消息不解除，新 @ 或到期再查${if (reason.isBlank()) "" else "；$reason"}）")
    }

    private fun markChatNoReplyCooldown(name: String, isGroup: Boolean?, now: Long, mentioned: Boolean,
                                        contentKey: String? = null) {
        if (isGroup == true) markGroupNoReplyCooldown(name, now, mentioned)
        else markNoReplyRowCooldown(name, now, contentKey)
    }

    private fun hasSeen(text: String): Boolean = seen.contains(text)

    private fun remember(text: String) {
        if (text.isBlank() || seen.contains(text)) return
        seen.addLast(text)
        while (seen.size > SEEN_MAX) seen.removeFirst()
    }

    /** 窗口切换时清空聊天基准；类型核实导航保留待处理会话。 */
    fun onWindowChanged(
        svc: QQAccessibilityService, cfg: AppConfig, root: AccessibilityNodeInfo?, windowClass: String = ""
    ) {
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.emergencyStop || cfg.silentMode) {
            finishSleepRound()
            root?.recycle()
            return
        }
        if (svc.isUserTakeoverActive()) {
            root?.recycle()
            return
        }
        if (svc.isReplyPending() && !AutoReplyEngine.isAiPending()) {
            root?.recycle()
            return
        }
        if (root != null && handleAnnouncement(svc, svc.announcementEvidence(root), System.currentTimeMillis())) {
            root.recycle()
            return
        }
        if (typeProbe != null) {
            // Settings navigation is internal to the pending reply. It must not
            // reset its unread context while away from chat.
            // Android may report either a fully-qualified Activity or only its short class name.
            if (windowClass.isNotBlank()) typeProbeWindowClass = windowClass
            if (root != null) tickTypeProbe(svc, cfg, root, System.currentTimeMillis())
            root?.recycle()
            return
        }
        seen.clear()
        windowOpenedAt = System.currentTimeMillis()
        foregroundWaiting = emptyList()
        foregroundGroup = ""
        chatIdleSince = 0L
        root?.recycle()
    }

    // Current-page mode has no heartbeat. Retry only while this same chat is still open.
    private var foregroundRetry = false
    private var foregroundGroup = ""
    private var foregroundWaiting = emptyList<GroupTurnSelector.Turn>()
    private fun retryForeground(svc: QQAccessibilityService, chat: String) {
        if (foregroundRetry) return
        foregroundRetry = true
        val run = AssistantRuntime.generation
        val window = windowOpenedAt
        val deadline = android.os.SystemClock.elapsedRealtime() + 30_000L
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        fun check() {
            foregroundRetry = false
            if (run != AssistantRuntime.generation || window != windowOpenedAt || !AssistantRuntime.running ||
                AssistantRuntime.decision?.allowCurrentPage != true || svc.isUserTakeoverActive() ||
                android.os.SystemClock.elapsedRealtime() >= deadline) return
            val cfg = svc.appConfig()
            if (!cfg.autoReplyEnabled || cfg.silentMode || cfg.emergencyStop) return
            if (svc.isReplyPending() || AutoReplyEngine.isAiPending() ||
                AutoReplyEngine.incomingReplyWaitMs(cfg, chat, true, System.currentTimeMillis()) > 0L) {
                foregroundRetry = true
                handler.postDelayed({ check() }, 800L)
                return
            }
            val page = svc.currentRoot() ?: return
            if (svc.classifyPage(page) == QQAccessibilityService.Page.CHAT && svc.chatInputEmpty(page))
                onContentChanged(svc, cfg, page, chat)
            else page.recycle()
        }
        handler.postDelayed({ check() }, 800L)
    }

    /** Called by the coalesced service refresh or a bounded foreground retry. */
    fun onContentChanged(svc: QQAccessibilityService, cfg: AppConfig, root: AccessibilityNodeInfo?, retryChat: String? = null) {
        if (openedFromList || groupRead.active || messageListRequiredAfterQqLaunch) {
            root?.recycle()
            return
        }
        val now = System.currentTimeMillis()
        if (!AssistantRuntime.running || !cfg.autoReplyEnabled || cfg.emergencyStop || cfg.silentMode) {
            finishSleepRound()
            root?.recycle()
            return
        }
        if (svc.isUserTakeoverActive()) {
            root?.recycle()
            return
        }
        if (maybeLeaveAfterSend(svc, now)) {
            root?.recycle()
            return
        }
        // 已排队的写入/发送优先执行，不让内容事件再次扫描整页拖住主线程。
        if (svc.isReplyPending() && !AutoReplyEngine.isAiPending()) {
            if (foregroundGroup.isNotBlank() && AssistantRuntime.decision?.allowCurrentPage == true)
                retryForeground(svc, foregroundGroup)
            root?.recycle()
            return
        }
        // Coalesce before page capture, including announcement detection.
        if (typeProbe == null && AssistantRuntime.decision?.allowCurrentPage != true) {
            root?.recycle()
            return
        }
        // The service owns event throttling. A second time gate here could drop
        // the trailing event on a quiet page and leave its final message unseen.
        val pageNodes = root?.let { svc.capturePageNodes(it) }.orEmpty()
        if (root != null && handleAnnouncement(svc, svc.announcementEvidence(root, pageNodes), now)) {
            root.recycle()
            return
        }
        if (typeProbe != null) {
            if (root != null) tickTypeProbe(svc, cfg, root, now)
            else HistoryLog.debug("聊天设置核实等待界面节点")
            root?.recycle()
            return
        }
        // 息屏挂机改由 sleepTick 心跳统一驱动（界面静止时无障碍不发事件，事件路径会永久卡住），
        // 这里只负责普通的「仅当前聊天页」模式；跳转/后台模式由通知监听负责。
        if (AssistantRuntime.decision?.allowCurrentPage != true) {
            root?.recycle()
            return
        }

        // 页面判据：只有确实停在聊天页才继续扫消息。放在列表页会把会话名/预览当成"新消息"回出去。
        if (root == null || svc.classifyPage(root, pageNodes) != QQAccessibilityService.Page.CHAT) {
            root?.recycle()
            return
        }

        val r = scanMessages(svc, root, pageNodes)
        root.recycle()
        if (r == null || r.latestText.isEmpty()) {
            if (now - lastEmptyScanLogAt >= 10_000L) {
                lastEmptyScanLogAt = now
                HistoryLog.debug("聊天页扫描不到私聊正文：未找到可用消息文本")
            }
            return
        }

        // 服务可能在聊天页中途连上（还没收到窗口切换事件）：把第一次扫描当成建立基线
        if (retryChat != null && (r.isGroup != true || !sameReplyTarget(r.pageChatName, retryChat))) return
        if (windowOpenedAt == null) windowOpenedAt = now

    // COMMON-BEGIN: monitor.foreground-media
        val foregroundMention = if (r.isGroup == true) GroupIncomingScorer.pick(r.visibleBubbles, r.screenWidth,
            r.screenHeight, GroupReplyRuntime.selfIdentity(cfg, r.chatName, r.visibleBubbles.mapNotNull { it.sender }).allNames) {
                hasSeen(it) || ReplyWatermark.hasReplied(r.chatName, it) || isSelfText(svc, r.chatName, it) ||
                    GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it, now)
            } else null
        if (foregroundGroup != r.chatName || r.isGroup != true) foregroundWaiting = emptyList()
        foregroundGroup = if (r.isGroup == true) r.chatName else ""
        val fresh = if (r.isGroup == true) {
            val rows = GroupTurnSelector.unread(r.visibleBubbles, r.screenWidth, r.screenHeight, 64, "")
            val anchor = rows.indexOfLast { hasSeen(it.text) }
            val tail = if (anchor >= 0) rows.drop(anchor + 1) else rows.takeLast(1)
            val candidates = rows.filter { row -> row in tail || row.text == foregroundMention?.text ||
                foregroundWaiting.any { it.text == row.text && it.sender == row.sender && now - it.at in 0..30_000L } }
            groupTurns(svc, cfg, r, candidates, now, "foreground:$now").map { turn ->
                foregroundWaiting.firstOrNull { it.text == turn.text && it.sender == turn.sender } ?: turn
            }
        } else emptyList()
        val direct = GroupTurnSelector.direct(fresh)?.takeIf { foregroundMention == null || it.text == foregroundMention.text }
        val foregroundText = foregroundMention?.text ?: direct?.text ?: if (ReplyModePolicy.usesAi(cfg.replyMode))
            UnreadMessageSelector.textBeforeTrailingMedia(r.visibleBubbles, r.screenWidth, r.screenHeight, 5)
                ?.takeUnless { hasSeen(it) || ReplyWatermark.hasReplied(r.chatName, it) } ?: r.latestText else r.latestText
        // 关键顺序：先判断 latest 是否"没见过"，再把这轮扫描到的文本全部记入 seen，
        // 否则刚扫描到的内容会被自己"记住"从而漏掉真正的新消息。
        val isNew = !hasSeen(foregroundText)
        val inGrace = now - (windowOpenedAt ?: now) < GRACE_MS
        if (inGrace) {
            r.allTexts.forEach { remember(it) }
            return
        }
        if (r.isGroup == true && (AutoReplyEngine.isAiPending() || svc.isReplyPending() ||
                (direct != null && AutoReplyEngine.incomingReplyWaitMs(cfg, r.chatName, true, now) > 0L))) {
            foregroundWaiting = fresh.filter { it.kind != GroupTurnSelector.Kind.ORDINARY }
            if (isNew) retryForeground(svc, r.chatName)
            return
        }
        val remaining = fresh.filter { it.kind != GroupTurnSelector.Kind.ORDINARY && it.text != foregroundText }
        foregroundWaiting = remaining
        r.allTexts.forEach { text -> if (remaining.none { it.text == text }) remember(text) }
        if (remaining.isNotEmpty()) retryForeground(svc, r.chatName)

        // 自己刚发的消息不触发自动回复。QQ 列表/气泡可能截断正文，必须用最近多条
        // 成功发送记录做前缀判断，不能只和最后一次写入的完整文本做完全相等比较。
        if (isSelfText(svc, r.chatName, foregroundText)) return
        if (!isNew) return
        // 页面控件/卡片碎片不是来信；不重复打“检测到新消息”日志，也不走回复引擎。
        if (foregroundText.startsWith(MessageDescriptionParser.NON_MESSAGE_PREFIX)) return

        // 跨重启水位线：这条文本在「当前聊天」里已经回复过，跳过
        if (ReplyWatermark.hasReplied(r.chatName, foregroundText)) return

        HistoryLog.add("检测到新消息: ${foregroundText.take(20)}")
        // 普通前台模式没有 sleepTick 心跳；未知类型也必须先走同一套
        // 设置页核实，否则会直接落到 AutoReplyEngine 再次被“未知类型”拦截。
        if (needsTypeProbe(cfg, r) &&
            startTypeProbe(svc, r, now)
        ) return
    // COMMON-END: monitor.foreground-media
        if (foregroundMention == null && direct == null && tryGroupChoice(svc, cfg, r, fresh)) return
        AutoReplyEngine.onNewMessage(svc, cfg, foregroundText, r.chatName, r.isGroup,
            burst = direct?.burst(), occurrenceId = direct?.id,
            sender = GroupSpeakerPolicy.resolveIncoming(foregroundText, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight))
    }

    /** 扫描：输入栏以上、屏幕最靠下的文本节点 = 最新消息；第一个文本节点 = 标题；同时返回全部候选消息文本 */
    fun tryNotificationReply(
        svc: QQAccessibilityService, cfg: AppConfig, text: String, expectedChat: String,
        occurrenceId: String, finalAttempt: Boolean
    ): Boolean {
        if (openedFromList || groupRead.active || messageListRequiredAfterQqLaunch) return false
        val root = svc.currentRoot() ?: return false
        try {
            if (svc.classifyPage(root) != QQAccessibilityService.Page.CHAT) return false
            val r = scanMessages(svc, root) ?: return false
            if (!sameReplyTarget(r.pageChatName, expectedChat)) return false
            if (r.isGroup == null && !finalAttempt &&
                ReplyScopePolicy.isExcluded(cfg.autoReplyScope, null, r.chatName, cfg.neverSkip)) return false
            HistoryLog.add("QQ内跳转：已确认会话「${r.chatName.take(24)}」，类型=${r.isGroup?.let { if (it) "群聊" else "私聊" } ?: "未知"}（${r.groupReason}）")
            AutoReplyEngine.onNewMessage(svc, cfg, text, r.chatName, r.isGroup, occurrenceId = occurrenceId,
                sender = GroupSpeakerPolicy.resolveIncoming(text, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight))
            return true
        } finally {
            root.recycle()
        }
    }

    fun replyTargetVerdict(
        svc: QQAccessibilityService, cfg: AppConfig, root: AccessibilityNodeInfo, expectedChat: String
    ): Verdict? {
        if (svc.classifyPage(root) != QQAccessibilityService.Page.CHAT) {
            return Verdict("当前已不是聊天页", VerdictSource.STRUCTURE)
        }
        val r = scanMessages(svc, root)
            ?: return Verdict("无法确认当前会话标题", VerdictSource.STRUCTURE)
        if (!sameReplyTarget(r.pageChatName, expectedChat)) {
            return Verdict("页面标题「${r.pageChatName.take(24)}」与目标「${expectedChat.take(24)}」不符或无法确认，取消发送", VerdictSource.STRUCTURE)
        }
        return ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, r.isGroup, r.chatName, cfg.neverSkip)
    }

    private fun sameReplyTarget(pageName: String, expectedChat: String): Boolean =
        ChatTypeMemoryPolicy.lookupKey(
            ReplyIdentity.normalizeChat(pageName),
            (chatTypeCache.keys + manualGroupsCache + manualPrivatesCache + expectedChat)
                .map(ReplyIdentity::normalizeChat).toSet()
        ) == ReplyIdentity.normalizeChat(expectedChat)

    private fun scanMessages(
        svc: QQAccessibilityService,
        root: AccessibilityNodeInfo?,
        pageNodes: List<ChatPageReader.Node>? = null
    ): ScanResult? {
        if (root == null) return null

        // 屏幕高度取「可信窗口高度」：root 边界在部分机型/小窗下会拿到 0 或极小值，
        // 以前这里 coerceAtLeast(1) 兜底，阈值会直接退化成 0 —— 于是消息列表页顶部那个
        // 可编辑的搜索框（位于上方）就被当成"聊天输入框"，**列表页被误判成聊天页**，
        // 挂机状态机从这里开始全盘跑偏（"时好时坏、总修不干净"的根源之一）。
        val screenHeight = svc.windowHeight(root)
        val screenWidth = svc.windowWidth(root)
        val captured = pageNodes ?: svc.capturePageNodes(root)
        val page = ChatPageReader.read(captured, screenWidth, screenHeight, ChatPageReader.Environment(
            FakeScreenOffService.isAlive(), QQAccessibilityService.isQQForeground(),
            QQAccessibilityService.isQQPackage(root.packageName?.toString())
        )) ?: return null
        ensureClassCache(svc)
        val pageChatName = page.title
        val listTitle = lastOpenedName.takeIf { openedFromList }?.let(::sanitizeListChatName)
        // 只有页面标题与列表身份匹配（包括唯一的长名称截断）才能沿用列表键。
        // 不匹配或标题未渲染时等待/取消，不能借列表名把错误会话伪装成正确目标。
        val title = ChatIdentityPolicy.resolve(pageChatName, listTitle,
            (chatTypeCache.keys + manualGroupsCache + manualPrivatesCache).toSet()) ?: return null
        if (page.usedOverlayBounds && overlayReadChats.add(title)) {
            HistoryLog.add("自动回复：在假息屏遮罩下读取「${title.take(24)}」（可见内容 ${page.visibleContentNodes}/${page.contentNodes}，正文 ${page.allTexts.size} 段）")
        }
        val settingsType = rememberedEntry(title)?.takeIf {
            it.evidence in setOf("page:private:settings:v2", "page:group:settings:v1") &&
                sameReplyTarget(pageChatName, title)
        }?.let { ChatTypeMemoryPolicy.verdict(it.isGroup, it.evidence, it.at, System.currentTimeMillis()) }
        val type = ChatTypeClassifier.classify(
            page.typeNodes, screenHeight, page.inputBarTop, title, manualVerdict(title), rememberedVerdict(title),
            lastOpenedPreview.takeIf { openedFromList }.orEmpty(), settingsType
        )
        val readyToRemember = if (openedFromList) {
            System.currentTimeMillis() - openedFromListAt >= OPEN_RENDER_MS
        } else {
            windowOpenedAt?.let { System.currentTimeMillis() - it >= OPEN_RENDER_MS } == true
        }
        if (!groupRead.active && readyToRemember && sameReplyTarget(pageChatName, title) &&
            type.isGroup != null && type.evidence != null && type.evidence != "user") {
            if (rememberedEntry(title)?.isGroup == true && !type.isGroup) {
                HistoryLog.add("自动回复：改正记忆，「${title.take(24)}」是私聊（依据：${type.reason}）")
            }
            rememberChatType(svc, title, type.isGroup, type.evidence)
        }
        if (!groupRead.active && readyToRemember && sameReplyTarget(pageChatName, title)) {
            val cfg = svc.appConfig()
            ChatMemoryStore.noteChat(cfg, title, type.isGroup)
            if (type.isGroup == true && cfg.autoReplyEnabled && cfg.aiGroupMode > 0 && AiReply.ready(cfg)) {
                if (mentionSearchPages == 0 && !mentionJump.attempted) AiReply.observeGroupPage(title,
                    UnreadMessageSelector.visibleIncomingTexts(page.bubbles, screenWidth, screenHeight), System.currentTimeMillis())
    // COMMON-BEGIN: monitor.scan-group-context
                // Current-page and notification replies can dispatch without tickInChat.
                // Observe their page too, with the same sender/self/robot filters.
                val observationTime = System.currentTimeMillis()
                if (page.filteredSpeakerMetadata > 0 && GroupReplyRuntime.skipDiagnostics.shouldLog("speaker-metadata:$title", "excluded", observationTime))
                    HistoryLog.add("AI 群过滤[$title]：昵称与头像元数据 ${page.filteredSpeakerMetadata} 处；不作为正文或队形样本")
                if (page.filteredBadges > 0 && GroupReplyRuntime.skipDiagnostics.shouldLog("badges:$title", "level-title", observationTime))
                    HistoryLog.add("AI 群过滤[$title]：等级头衔 ${page.filteredBadges} 处；不当正文，图片仍是未识别的媒体")
                if (mentionSearchPages == 0 && !mentionJump.attempted) {
                    val observation = GroupReplyRuntime.observe(cfg, title, page.bubbles,
                        screenWidth, screenHeight, observationTime, if (openedFromList) lastOpenedUnreadCount else 0,
                        cfg.groupIgnoredSenders) { isSelfText(svc, title, it.text) }
                    if (GroupReplyRuntime.skipDiagnostics.shouldLog("context:$title",
                            if (observation.visible == 0) "empty:${observation.rejected.keys}" else "observed", observationTime))
                        HistoryLog.add("AI 群观察[${title.take(24)}]：${observation.summary}")
                } else if (GroupReplyRuntime.skipDiagnostics.shouldLog("context:$title", "mention-search", observationTime)) {
                    HistoryLog.add("AI 群观察[${title.take(24)}]：正在定位 @ 原文，暂停采集翻页历史")
                }
    // COMMON-END: monitor.scan-group-context
            }
        }
        return ScanResult(
            page.latestText, title, pageChatName, type.isGroup, type.reason, page.allTexts, page.bubbles,
            screenWidth, screenHeight,
            if (type.isGroup == null) chatHeaderSummary(captured, screenWidth, screenHeight, page.inputBarTop) else ""
        )
    }

    fun captureChatNodes(root: AccessibilityNodeInfo): List<ChatPageReader.Node> {
        val nodes = mutableListOf<ChatPageReader.Node>()
        val q = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        q.addLast(root to -1)
        while (q.isNotEmpty()) {
            val (n, parentIndex) = q.removeFirst()
            try {
                val index = nodes.size
                val r = Rect().also { n.getBoundsInScreen(it) }
                nodes.add(ChatPageReader.Node(
                    ChatPageReader.Bounds(r.left, r.top, r.right, r.bottom),
                    n.text?.toString()?.trim().orEmpty(), n.contentDescription?.toString().orEmpty(),
                    n.isVisibleToUser, QQAccessibilityService.isInputNode(n), n.childCount == 0,
                    n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), n.isClickable, parentIndex
                ))
                for (i in 0 until n.childCount) n.getChild(i)?.let { q.addLast(it to index) }
            } finally {
                if (n !== root) n.recycle()
            }
        }
        return nodes
    }

    /** 息屏挂机：会话列表里的一行（name=行首文字，仅用于日志；text=整行文本，用于比对；node=可点击的行节点） */
    private data class ListRow(
        /** 行内首段**内容**文字（仅用于日志展示） */
        val name: String,
        /** 整行**内容**文字（已剔除长按菜单项），用于快照比对 / 拉黑 key */
        val text: String,
        /**
         * 这一行的隐藏长按菜单里是否含「标为已读」。
         * 注意：QQ 会把「置顶 / 标为已读 / 删除」这套菜单**预置在每一行**的节点树里，
         * 所以"行文本包含标为已读"几乎对所有行都成立 —— 实测就是这样，导致每一轮都只点第 1 行、
         * 真正的未读判据完全失效。这里把它单独拆成一个字段，由调用方判断它是否真的有区分度。
         */
        val hasMarkRead: Boolean,
        /** 行内是否有"未读"角标（contentDescription 含「未读」）：另一个独立的未读信号 */
        val hasBadge: Boolean,
        /** 从 contentDescription 解析出的未读条数（`3条未读`）；0 = 没读到 */
        val unreadCount: Int,
        /** QQ 会话行描述里的最新消息预览，仅在明确未读时可信。 */
        val preview: String,
        /** Normalized list evidence, excluding the conversation title and sender. */
        val mentionEvidenceText: String,
        /** Why this row would normally be skipped before opening (image/emoji/command). */
        val previewSkipReason: String?,
        /**
         * 这一行是不是「消息免打扰」。
         *
         * 用途：**同时有多个未读时，优先回没开免打扰的那个**。
         * 用户的实际习惯是"群聊基本都开免打扰、私聊基本都不开"，所以免打扰行大概率就是群聊 ——
         * 在「仅私聊模式」下，这条信号让私聊能优先被处理，而不是按列表顺序碰运气。
         */
        val hasMute: Boolean,
        /** 命中的免打扰菜单原话（自检日志用） */
        val muteLabel: String?,
        /** 明确的 QQ 频道/聚合入口；这类入口点开不是聊天页，不参与候选排序。 */
        val channelEntryReason: Verdict?,
        val node: AccessibilityNodeInfo,
        val clickSnapshot: ConversationRowGuard.Snapshot
    )

    /**
     * 息屏挂机心跳（由服务定时器每 1.2 秒调一次）。
     *
     * 为什么必须有心跳：无障碍只在"界面有变化"时发事件；聊天页/列表页一旦静止就再无任何事件，
     * 状态机就永久卡住 —— 这正是上一版"点了会话却永远不回复、十几秒毫无动静"的原因。
     * 心跳让整个流程和事件解耦。
     */
    fun sleepTick(svc: QQAccessibilityService, cfg: AppConfig) {
        if (svc.isUserTakeoverActive()) {
            pageRecovery.defer()
            notePaused("你正在操作手机，我先停手", System.currentTimeMillis())
            return
        }
        if (!AssistantRuntime.running) {
            chatIdleSince = 0L
            notePaused("助手未启动", System.currentTimeMillis())
            return
        }
        val now = System.currentTimeMillis()
        if (!cfg.autoReplyEnabled) { notePaused("自动回复总开关未开启", now); return }
        if (cfg.emergencyStop) { notePaused("已紧急停止", now); return }
        if (cfg.silentMode) { notePaused("演示模式开着（演示模式不会自动回复）", now); return }
        val activeSettings = AssistantRuntime.settings ?: run {
            notePaused("运行设置还没准备好，稍后重试", now)
            return
        }
        val activeDecision = AssistantRuntime.decision ?: run {
            notePaused("运行计划还没准备好，稍后重试", now)
            return
        }
        // 随机延迟和输入/点击发送期间不做整页遍历，也不触发离开聊天页的导航。
        // AI 生成期间仍保留原来的新消息合并扫描。
        if (svc.isReplyPending() && !AutoReplyEngine.isAiPending()) return
        val root = svc.currentRoot()
        if (root == null) {
            interruptGroupRead()
            recoverPage(svc, QqPageRecoveryPolicy.Kind.ROOT_MISSING, null, now)
            return
        }
        try {
            val pageNodes = svc.capturePageNodes(root)
            if (handleAnnouncement(svc, svc.announcementEvidence(root, pageNodes), now)) return
            if (typeProbe != null) {
                tickTypeProbe(svc, cfg, root, now)
                return
            }
            // 【页面判据】统一交给 classifyPage —— 它优先看底部主导航栏（列表页恒有、聊天页恒无），
            // 再退回"有没有真正的聊天输入框"。原来只看"下半区有没有可编辑输入框"，
            // root 边界异常时阈值会退化成 0，顶部搜索框就被当成聊天输入框，
            // 于是**消息列表页被误判成聊天页**（回会话名 / 永久卡在错页面）。
            val page = svc.classifyPage(root, pageNodes)
            if (page != QQAccessibilityService.Page.CHAT) interruptGroupRead()
            if (page != QQAccessibilityService.Page.CHAT &&
                (svc.isReplyPending() || AutoReplyEngine.isAiPending())) {
                notePaused("回复处理中，暂缓列表扫描和页面恢复", now)
                return
            }
            if (messageListRequiredAfterQqLaunch) {
                when (page) {
                    QQAccessibilityService.Page.LIST -> {
                        messageListRequiredAfterQqLaunch = false
                        lastNavHelpAt = 0L
                        HistoryLog.add("自动回复：QQ 已回到前台并位于消息列表，恢复会话扫描")
                    }
                    QQAccessibilityService.Page.CHAT, QQAccessibilityService.Page.MUTED_CHAT -> {
                        if (page == QQAccessibilityService.Page.CHAT && !svc.chatInputEmpty(root)) {
                            notePaused("输入框有草稿或暂时不可读，等待你处理或返回列表", now)
                            return
                        }
                        if (now - lastNavHelpAt >= 2500L) {
                            lastNavHelpAt = now
                            HistoryLog.add("自动回复：QQ 从后台重新拉起后停在会话页，先返回消息列表")
                            svc.navigateToMessageList()
                        }
                        return
                    }
                    else -> {
                        recoverPage(svc, if (page == QQAccessibilityService.Page.PROFILE)
                            QqPageRecoveryPolicy.Kind.PROFILE else QqPageRecoveryPolicy.Kind.UNKNOWN, root, now)
                        return
                    }
                }
            }
            if (page == QQAccessibilityService.Page.LIST || page == QQAccessibilityService.Page.CHAT ||
                page == QQAccessibilityService.Page.MUTED_CHAT) {
                if (pageRecovery.observe(QqPageRecoveryPolicy.Kind.READY, "", android.os.SystemClock.elapsedRealtime()).recovered)
                    HistoryLog.add("页面恢复：已稳定回到 $page，恢复预算重置")
            }
            // 周期性"我还活着"日志：以前只有某些分支才打日志，一旦走进静默分支，
            // 日志整段空白，看起来就像"挂机完全没反应"，无法区分"心跳死了"和"心跳在跑但什么都没匹配到"。
            noteAlive(svc, page, now)
            when (page) {
                QQAccessibilityService.Page.LIST -> {
                    chatIdleSince = 0L
                    if (activeDecision.scanList) {
                        tickOnList(svc, root, now)
                    } else if (activeSettings.replyChannel == ReplyChannel.INPLACE && activeSettings.standbyScanEnabled && activeSettings.triggerHeartbeat) {
                        notePaused("直接在当前聊天里回复，不扫描会话列表", now)
                    } else {
                        notePaused("自动回复的列表扫描已关闭", now)
                    }
                }
                QQAccessibilityService.Page.CHAT -> {
                    // A list scan is a complete trigger of its own: after it
                    // opens a conversation, the opened chat must be processed
                    // even when the separate static-heartbeat switch is off.
                    if (!activeSettings.triggerHeartbeat && !activeDecision.scanList) {
                        notePaused("后台定时检查已关闭", now)
                        return
                    }
                    val r = scanMessages(svc, root, pageNodes)
                    if (r == null && groupRead.active) interruptGroupRead()
                    else if (r == null) tickUnreadableChat(svc, now)
                    else tickInChat(svc, cfg, r, now, root, pageNodes)
                }
                QQAccessibilityService.Page.MUTED_CHAT -> {
                    if (!openedFromList && !activeDecision.scanList) return
                    if (now - lastNavHelpAt < 2500L) return
                    lastNavHelpAt = now
                    if (openedFromList && pageNodes.any {
                            it.resourceId.substringAfterLast('/') == "3kc" &&
                                sameReplyTarget(it.text, lastOpenedName)
                        }) {
                        mutedChatsUntil.entries.removeAll { now >= it.value }
                        mutedChatsUntil[lastOpenedName] = now + 60_000L
                        HistoryLog.add("自动回复：群「$lastOpenedName」当前禁言，60 秒后再检查，继续处理其他会话")
                    }
                    backToList(svc)
                }
                // 搜索态/加载中/跳转动画：只导航，绝不点任何节点
                QQAccessibilityService.Page.UNKNOWN, QQAccessibilityService.Page.PROFILE,
                QQAccessibilityService.Page.NON_MESSAGE_TAB -> tickUnknownPage(svc, root, page, now)
                QQAccessibilityService.Page.ANNOUNCEMENT -> Unit // 前面已处理；快照变化也不读取公告正文。
            }
        } finally {
            root.recycle()
        }
    }

    /**
     * 挂机被"暂停"时记一行（同一原因 10 秒内只记一次）。
     * 以前这些 return 全是静默的，日志里整段空白 —— 分不清"心跳死了"和"被开关挡住"，是最大的排查黑洞。
     */
    private fun notePaused(reason: String, now: Long) {
        if (reason == lastPauseReason && now - lastPauseLogAt < 10_000) return
        lastPauseReason = reason
        lastPauseLogAt = now
        HistoryLog.add("自动回复·已暂停：$reason")
    }

    /** 周期性心跳日志（60 秒一次，只为证明心跳活着、并说明当前把 QQ 认成了什么页面）。
     *  原来 15 秒一次，加上列表侧的"心跳中"日志，挂机一晚就是几千行 —— 用户反馈日志太多，已减。 */
    private fun noteAlive(svc: QQAccessibilityService, page: QQAccessibilityService.Page, now: Long) {
        if (now - lastAliveLogAt < 60_000) return
        lastAliveLogAt = now
        lastPauseReason = ""
        HistoryLog.add("自动回复·后台定时检查正常：QQ 在前台，当前页面=$page")
    }

    /**
     * 既不是列表页也不是聊天页（QQ 搜索态、加载中、跳转动画…）。
     * 这里只做一件事：限流地把 QQ 拉回消息列表 —— 以前这种情况会掉进 tickOnList，
     * 而列表行采集可能在聊天页的 RecyclerView 上"成功"，把一条条消息气泡当成会话行去点。
     */
    private fun tickUnknownPage(svc: QQAccessibilityService, root: AccessibilityNodeInfo,
                                page: QQAccessibilityService.Page, now: Long) {
        if (unreadBatchChat.isNotEmpty() &&
            (svc.isReplyPending() || AutoReplyEngine.isAiPending() || now - lastReplyAt < 4000L)) {
            return
        }
        // 【快速放弃这一行】如果这一页是"刚点开的某一行"带来的，而且既不是列表也不是聊天页，
        // 那说明这一行不是能进的会话（实测：desc 里是频道/聚合入口，点开是频道页/分享页）。
        // 立刻把这一行的 key 记进本次挂机的跳过名单 —— 否则它会走完 4 种点击策略、
        // 每种等 2 秒，**一行就要烧掉 15~20 秒**（实测 17:16:32→17:16:52 全花在这种行上）。
        // 只在 QQ 真在前台时才记（不在前台时"点不开"是瞬时故障，不能当成"这行不是会话"）。
        if (openedFromList && now - openedFromListAt < OPEN_TIMEOUT_MS) return
        if (page in setOf(QQAccessibilityService.Page.UNKNOWN, QQAccessibilityService.Page.NON_MESSAGE_TAB) &&
            openedFromList && lastOpenedKey.isNotEmpty() && QQAccessibilityService.isQQForeground()) {
            if (badRows.add(lastOpenedKey)) {
                HistoryLog.add(
                    "自动回复：这一行点开不是聊天页（多半是 QQ 频道或消息聚合页），这次不再点它：" +
                        lastOpenedKey.take(30)
                )
            }
            openedFromList = false
            openedFromListAt = 0L
        }
        recoverPage(svc, if (page == QQAccessibilityService.Page.PROFILE) QqPageRecoveryPolicy.Kind.PROFILE
            else QqPageRecoveryPolicy.Kind.UNKNOWN, root, now)
    }

    private fun recoverPage(svc: QQAccessibilityService, kind: QqPageRecoveryPolicy.Kind,
                            root: AccessibilityNodeInfo?, now: Long) {
        if (!svc.canRecoverQqPage()) { pageRecovery.defer(); return }
        val evidence = root?.let { svc.pageRecoveryEvidence(it, profile = kind == QqPageRecoveryPolicy.Kind.PROFILE) }
        val fingerprint = evidence?.fingerprint ?: "root-missing"
        val step = pageRecovery.observe(kind, fingerprint, android.os.SystemClock.elapsedRealtime())
        if (evidence != null) {
            val key = "$kind:$fingerprint"
            if (pageDiagnostics[key]?.let { now - it >= 10_000L } != false) {
                pageDiagnostics[key] = now
                while (pageDiagnostics.size > 16) pageDiagnostics.remove(pageDiagnostics.keys.first())
                HistoryLog.add("页面诊断：页面=$kind；指纹=$fingerprint；可见节点（最多30）：\n${evidence.summary}")
            }
        }
        val result = when (step.action) {
            QqPageRecoveryPolicy.Action.WAIT -> return
            QqPageRecoveryPolicy.Action.SEMANTIC_BACK -> svc.navigateToMessageList(allowGlobalBack = false, recovery = true)
            QqPageRecoveryPolicy.Action.LAUNCH_QQ -> svc.launchQQForPageRecovery()
            QqPageRecoveryPolicy.Action.PAUSE -> {
                notePaused("页面恢复已用完2次：页面=$kind；指纹=$fingerprint。请回到 QQ 消息列表；若画面持续不可读，再重开无障碍。不会继续返回或拉起", now)
                return
            }
        }
        HistoryLog.add("页面恢复：页面=$kind；指纹=$fingerprint；动作=${step.action}；结果=$result；尝试=${step.attempt}/2，等待页面稳定后复查")
    }

    private fun tickUnreadableChat(svc: QQAccessibilityService, now: Long) {
        if (svc.isReplyPending() || AutoReplyEngine.isAiPending()) return
        if (openedFromList && now - openedFromListAt < OPEN_TIMEOUT_MS) return
        val name = lastOpenedName.takeIf { openedFromList }.orEmpty()
        dumpUnknownChat(name.ifEmpty { "（标题不可读）" })
        if (name.isNotEmpty()) markNoReplyRowCooldown(name, now, lastOpenedRowContent)
        HistoryLog.add("自动回复：进到聊天页了，但标题或输入框认不出来，先不回复并返回列表")
        clearOpenedListContext()
        openedFromList = false
        backToList(svc)
    }

    private fun dumpUnknownChat(name: String, diagnostic: String = "  本轮标题或输入框不可读；未额外采集页面，以免阻塞回复") {
        unknownChats.add(name)
        if (headerDumps.add(name)) {
            HistoryLog.add("自动回复·会话「${name.take(40)}」类型没确认，标题栏排查信息：\n" + diagnostic)
            HistoryLog.add("自动回复：可在「群聊 / 私聊名单」里直接指定「${name.take(40)}」的类型，自动判断还在等页面证据")
        }
    }

    fun finishSleepRound() {
        interruptGroupRead()
        replyHandoff.reset()
        announcementRecovery.reset()
        pageRecovery.reset()
        messageListRequiredAfterQqLaunch = false
        pageDiagnostics.clear()
        typeProbe = null
        typeProbeWindowClass = ""
        typeProbeSettingsNodes = emptyList()
        typeProbeSettingsClass = ""
        if (unknownChats.isEmpty()) return
        HistoryLog.add("自动回复：这次有 ${unknownChats.size} 个会话类型没确认：${unknownChats.take(20).joinToString(" / ")}；可在「群聊 / 私聊名单」指定")
        unknownChats.clear()
    }

    fun requireMessageListAfterQqLaunch() {
        messageListRequiredAfterQqLaunch = true
        nextPeriodicSweepAt = 0L
        listScanSchedule.reset()
        pendingScrollViewportKey = ""
        scrollBoundary.reset()
        idleListViewport.reset()
        lastNavHelpAt = 0L
        pageRecovery.reset()
        openedFromList = false
        openedFromListAt = 0L
        lastOpenedKey = ""
        clearOpenedListContext()
    }

    private fun needsTypeProbe(cfg: AppConfig, r: ScanResult): Boolean = ChatTypeProbe.needed(r.isGroup,
        ReplyScopePolicy.isExcluded(cfg.autoReplyScope, null, r.chatName, cfg.neverSkip),
        cfg.proactiveEnabled && (cfg.proactivePostEnabled || cfg.proactiveForwardEnabled ||
            cfg.proactiveAutoExecute && cfg.proactiveFavoriteEnabled && cfg.stickerEnabled),
        aiRequiresPrivateType = cfg.replyMode >= 2 && AiReply.ready(cfg) && cfg.aiPrivateOnly)

    private fun startTypeProbe(svc: QQAccessibilityService, r: ScanResult, now: Long): Boolean {
        if (typeProbe != null || r.pageChatName.isBlank() || !sameReplyTarget(r.pageChatName, r.chatName) ||
            !typeProbeBudget.available(r.chatName, now) || svc.isReplyPending() || AutoReplyEngine.isAiPending()) return false
        val root = svc.currentRoot() ?: return false
        try {
            val page = ChatPageReader.read(
                ChatPageReader.normalizeForWindow(captureChatNodes(root), svc.windowWidth(root)),
                svc.windowWidth(root), svc.windowHeight(root),
                ChatPageReader.Environment(FakeScreenOffService.isAlive(), QQAccessibilityService.isQQForeground(),
                    QQAccessibilityService.isQQPackage(root.packageName?.toString()))) ?: return false
            if (page.title != r.pageChatName) return false
            typeProbeBudget.record(r.chatName, now)
            typeProbe = ChatTypeProbe(r.pageChatName, now)
            typeProbeWindowClass = ""
            typeProbeSettingsNodes = emptyList()
            typeProbeSettingsClass = ""
            if (!svc.openChatSettings(root)) {
                typeProbe = null
                HistoryLog.add("自动回复：打不开「${r.chatName.take(24)}」的聊天设置，类型先当未知")
                return false
            }
            typeProbePendingText = if (openedFromList) "" else r.latestText
            HistoryLog.add("自动回复：会话「${r.chatName.take(24)}」标题栏看不出是群还是私聊，打开聊天设置确认")
            return true
        } finally {
            root.recycle()
        }
    }

    private fun tickTypeProbe(svc: QQAccessibilityService, cfg: AppConfig, root: AccessibilityNodeInfo, now: Long) {
        val probe = typeProbe ?: return
        val width = svc.windowWidth(root)
        val height = svc.windowHeight(root)
        val nodes = ChatPageReader.normalizeForWindow(captureChatNodes(root), width)
        val environment = ChatPageReader.Environment(FakeScreenOffService.isAlive(), QQAccessibilityService.isQQForeground(),
            QQAccessibilityService.isQQPackage(root.packageName?.toString()))
        val basePage = svc.classifyPage(root)
        // QQ can report the restored chat window with a stale/unknown page
        // classification while every node is translated one screen-width left.
        // ChatPageReader has already normalized those bounds, so let a valid
        // chat read establish CHAT before probing the settings page.
        val chatCandidate = ChatPageReader.read(nodes, width, height, environment)
        val isChatPage = basePage == QQAccessibilityService.Page.CHAT ||
            chatCandidate?.title?.isNotBlank() == true
        val chat = chatCandidate.takeIf { isChatPage }
        val settings = if (!isChatPage)
            ChatSettingsReader.read(nodes, width, height, environment, typeProbeWindowClass) else ChatSettingsReader.Result(false)
        if (settings.isSettingsPage) {
            // Keep the snapshot and the activity class from the actual
            // settings window.  A later BACK event presents the chat again,
            // which is too late for useful diagnostics.
            typeProbeSettingsNodes = nodes
            if (typeProbeWindowClass.isNotBlank()) typeProbeSettingsClass = typeProbeWindowClass
        }
        val page = when {
            isChatPage && chat?.title?.isNotBlank() == true -> ChatTypeProbe.Page.CHAT
            basePage == QQAccessibilityService.Page.CHAT -> ChatTypeProbe.Page.OTHER
            settings.isSettingsPage -> ChatTypeProbe.Page.SETTINGS
            basePage == QQAccessibilityService.Page.LIST -> ChatTypeProbe.Page.LIST
            else -> ChatTypeProbe.Page.OTHER
        }
        val step = probe.observe(page, chat?.title.orEmpty(), settings.type, now)
        when (step.action) {
            ChatTypeProbe.Action.WAIT -> Unit
            ChatTypeProbe.Action.TAP_SETTINGS -> svc.openChatSettings(root, touch = true)
            ChatTypeProbe.Action.BACK -> {
                HistoryLog.add("自动回复：在聊天设置里查「${probe.target.take(24)}」：${settings.type?.reason ?: "暂无明确证据"}，返回原会话再看标题")
                svc.returnFromChatSettings(root)
            }
            ChatTypeProbe.Action.CONFIRMED -> {
                val diagnosticNodes = typeProbeSettingsNodes.ifEmpty { nodes }
                val diagnosticClass = typeProbeSettingsClass.ifBlank { typeProbeWindowClass }
                typeProbe = null
                typeProbeWindowClass = ""
                typeProbeSettingsNodes = emptyList()
                typeProbeSettingsClass = ""
                val result = step.type
                if (result?.isGroup != null && result.evidence != null &&
                    (openedFromList && sameReplyTarget(chat?.title.orEmpty(), lastOpenedName) ||
                        !openedFromList && sameReplyTarget(chat?.title.orEmpty(), probe.target))) {
                    val key = if (openedFromList) sanitizeListChatName(lastOpenedName) else probe.target
                    rememberChatType(svc, key, result.isGroup, result.evidence)
                    unknownChats.remove(key)
                    HistoryLog.add("自动回复：已确认「${key.take(24)}」是${if (result.isGroup) "群聊" else "私聊"}（${result.reason}），继续处理原来的未读消息")
                    if (!openedFromList && typeProbePendingText.isNotBlank()) {
                        val pending = typeProbePendingText
                        typeProbePendingText = ""
                        AutoReplyEngine.onNewMessage(svc, cfg, pending, key, result.isGroup)
                    }
                    // Keep the original unread timestamp/count/preview for deduplication.
                    // The next tick resumes the original pending chat, not a fresh list scan.
                } else {
                    HistoryLog.add("自动回复：聊天设置里没有明确证据，仍不允许当私聊回复")
                    dumpTypeProbePage(probe.target, diagnosticNodes, diagnosticClass)
                    typeProbePendingText = ""
                }
            }
            ChatTypeProbe.Action.FAILED -> {
                val diagnosticNodes = typeProbeSettingsNodes.ifEmpty { nodes }
                val diagnosticClass = typeProbeSettingsClass.ifBlank { typeProbeWindowClass }
                dumpTypeProbePage(probe.target, diagnosticNodes, diagnosticClass)
                typeProbe = null
                typeProbeWindowClass = ""
                typeProbeSettingsNodes = emptyList()
                typeProbeSettingsClass = ""
                typeProbePendingText = ""
                HistoryLog.add("自动回复：查聊天设置超时或会话已变，取消这次回复")
                markNoReplyRowCooldown(lastOpenedName.ifEmpty { probe.target }, now, lastOpenedRowContent)
                clearOpenedListContext()
                openedFromList = false
                // Only navigate during our standby. Never save evidence from a different chat.
                backToList(svc)
            }
        }
    }

    private fun dumpTypeProbePage(name: String, nodes: List<ChatPageReader.Node>, windowClass: String) {
        HistoryLog.add("自动回复·聊天设置排查信息「${name.take(24)}」：\n" +
            nodes.filter { it.bounds.bottom > it.bounds.top && (it.text.isNotBlank() || it.description.isNotBlank()) }
                .take(70).joinToString("\n") { n ->
                    "  #${n.resourceId.substringAfterLast('/')} ${n.bounds} visible=${n.visible} text=\"${n.text.take(80)}\" desc=\"${n.description.take(120)}\""
                })
    }

    /**
     * 列表页：优先用「标为已读」这个隐藏菜单文案找出有未读的会话并点进去；
     * 认不出读态文案时才退回"整行文本按下标比对"的老办法。
     *
     * 【判据有效性校验】「标为已读」只有在**能区分行**时才是未读信号。
     * 实测 QQ 会把整套长按菜单预置在每一行里，于是"每行都带标为已读"，
     * 这时它就退化成噪声（永远只点第 1 行、点完还进不去），必须让位给快照比对。
     */
    private fun tickOnList(svc: QQAccessibilityService, root: AccessibilityNodeInfo, now: Long) {
        if (unreadBatchChat.isNotEmpty()) {
            unreadBatch.clear()
            unreadBatchChat = ""
            unreadBatchSent = false
            unreadBatchAnyReply = false
            unreadBatchMentionEvidence = false
        }
        // 列表页可能是挂机启动后第一个页面，尚未经过 scanMessages(CHAT)；
        // 必须先加载“仅私聊/仅群聊”、手动名单和类型记忆，否则本轮会短暂按 ALL 模式扫描，
        // 把群聊当成私聊候选，且无法分页寻找真正的私聊。
        ensureClassCache(svc)
        if (!scopeLogged) {
            scopeLogged = true
            val label = when (scopeCache) {
                AppConfig.SCOPE_PRIVATE -> "仅私聊"
                AppConfig.SCOPE_GROUP -> "仅群聊"
                else -> "全部会话"
            }
            val detail = when {
                scopeRawCache == scopeCache -> "当前设置=$scopeRawCache"
                AppConfig.isKnownAutoReplyScope(scopeRawCache) ->
                    "原设置=$scopeRawCache，已改用$scopeCache"
                else ->
                    "原设置=$scopeRawCache 认不出来，已按全部会话处理"
            }
            HistoryLog.add("自动回复：当前回复范围=$label（$detail）；优先检查顶部活跃会话，空闲时短程翻页，定期深扫")
        }
        // 已核实目标页又回到列表，不能按打开超时拉黑该行，也不要再次按返回。
        if (openedFromList && openedTargetSeen) {
            HistoryLog.add("自动回复：已从目标聊天回到列表，结束本次定位，等待列表稳定")
            openedFromList = false
            retryRowKey = ""
            rowRetry.remove(lastOpenedKey)
            clearOpenedListContext()
            return
        }
        // 上次点入迟迟没进到聊天页
        if (openedFromList && now - openedFromListAt > OPEN_TIMEOUT_MS) {
            openedFromList = false
            // 【不要再据此"永久过滤这一行"】实测踩过坑：QQ 当时已经不在前台（心跳正在重新拉起它），
            // 这次点击失败纯属瞬时故障，却被判成"这行不是会话"并永久过滤 ——
            // 结果把用户的真实会话（测试小号）永久拉黑，再也回不了。代价太大，已彻底去掉这条。
            // 现在只做"本次会话内按整行文本拉黑"，而且**QQ 不在前台时连拉黑都不做**。
            val qqForeground = QQAccessibilityService.isQQForeground()
            val tries = rowRetry[lastOpenedKey] ?: 1
            if (qqForeground && lastOpenedKey.isNotEmpty()) {
                if (tries >= MAX_ROW_TRIES) {
                    badRows.add(lastOpenedKey)
                    if (!rowDumpedOnce) pendingRowDumpKey = lastOpenedKey
                    HistoryLog.add(
                        "自动回复：这一行试了 $tries 种点击方式都没进聊天页，先跳过：" +
                            lastOpenedKey.take(40)
                    )
                } else {
                    retryRowKey = lastOpenedKey
                    HistoryLog.add(
                        "自动回复：这一行还停在列表（已试 $tries 种点击方式），" +
                            "下一轮换一种方式重试：${lastOpenedKey.take(40)}"
                    )
                }
            } else {
                retryRowKey = lastOpenedKey
                HistoryLog.add(
                    "自动回复：这一行没点开，但当时 QQ 不在前台（多半是临时故障），" +
                        "先不处理，下次再试：${lastOpenedKey.take(40)}"
                )
            }
            if (retryRowKey.isEmpty()) backToList(svc)
            return
        }
        if (openedFromList) {
            // 还在等它打开。但若已经等过 OPEN_RETRY_MS 仍停在列表页，说明这种点法无效 ——
            // 立刻放行、下一轮换一种点击策略重试同一行，不用干等到 4.5 秒超时（否则 4 种策略要等 18 秒）。
            if (now - openedFromListAt > OPEN_RETRY_MS && !lastStrategyFailed) {
                lastStrategyFailed = true
                openedFromList = false
                retryRowKey = lastOpenedKey
                HistoryLog.add("自动回复：点了 ${OPEN_RETRY_MS / 1000} 秒还没进会话，换下一种点击方式")
            }
            return
        }
        lastStrategyFailed = false
        if (now - lastOpenAttemptAt < OPEN_COOLDOWN_MS) return
        // Backoff pauses scrolling only. Keep reading the visible rows so a new
        // message or @ can be handled immediately without a notification bridge.

        // 一次读完整个可见视口，避免重复扫前几行，也能及时发现屏幕下方的 @。
        val rows = collectConversationRows(svc, root)
        if (rows.isNullOrEmpty()) {
            val viewportKey = listViewportKey(emptyList())
            observeListProgress(viewportKey, now)
            if (viewportKey.isNotBlank()) {
                listScanSchedule.observeViewport(now)
                if (recoverStalledList(svc, now)) return
                if (!noteNoCandidate(now)) {
                    scrollConversationList(svc, root, now, viewportKey, "本页会话均被预览过滤", localCandidates = false)
                }
                return
            }
            // 认不出会话列表：多半是 QQ 停在了聊天页 / 搜索页，请服务点一次底部「消息」标签拉回来。
            // 只在"看不到列表"时才导航 —— 点入会话后的等待期由 tickInChat 接管，绝不会像上一版那样被拽回列表。
            if (now - lastNavHelpAt >= 3500) {
                lastNavHelpAt = now
                HistoryLog.add("自动回复：没看到会话列表，试着点底部「消息」拉回来")
                svc.navigateToMessageList(reselectMessageTab = true)
            }
            // 认不出会话列表：等 6 秒（避开刚拉起 QQ 的加载期）再导出一次节点结构，方便定位
            if (firstNoUnreadAt == 0L) firstNoUnreadAt = now
            else if (!listDumpedOnce && now - firstNoUnreadAt >= 6000) {
                listDumpedOnce = true
                HistoryLog.add("自动回复·没找到会话列表，界面结构如下：\n" + listSummary(root))
            }
            return
        }
        // 【主路径】QQ 隐藏长按菜单里带「标为已读」= 这个会话有未读 —— 但必须先用"有无区分度"验一下。
        // 会话列表出现在眼前就先记下时刻：QQ 刚切回列表时还在切页动画/复用行，这时候点会点空
        if (listFirstRowAt == 0L) listFirstRowAt = now
        val viewportKey = listViewportKey(rows)
        observeListProgress(viewportKey, now)
        if (pendingScrollViewportKey.isNotBlank()) {
            // 动画未稳定时行节点正在复用，不在旧坐标上点聊天。
            rows.forEach { it.node.recycle() }
            return
        }

        // 点入失败的行优先重试，绝不能被回顶/下扫把这一行滚走。
        if (retryRowKey.isNotEmpty()) {
            val retryIdx = rows.indexOfFirst { it.name == retryRowKey }
            if (retryIdx >= 0) {
                val target = rows[retryIdx]
                retryRowKey = ""
                noCandidateBackoffUntil = 0L
                pendingScrollViewportKey = ""
                val opened = openRow(svc, rows, target, now, "重试打开「${target.name.take(16)}」")
                rows.forEachIndexed { i, row -> if (i != retryIdx) row.node.recycle() }
                if (opened) HistoryLog.add("自动回复：重试打开（${target.text.take(30)}），点进去自动回复")
                return
            }
            retryRowKey = ""
        }

        val topSearchVisible = viewportKey.substringBefore('\u0001').substringBeforeLast('@').trim() == "搜索"
        if (listScanSchedule.returnBeforeCandidates(now, topSearchVisible)) {
            // 先履行回顶，再选候选；否则下方的旧未读会话会无限延长深扫。
            scrollConversationList(svc, root, now, viewportKey, rows.take(12).joinToString(" / ") { it.name })
            rows.forEach { it.node.recycle() }
            return
        }

        // 上一轮没能点开的那一行，这一轮把它的节点结构导出一次（只导出一次，纯诊断，不再据此过滤任何行）
        if (pendingRowDumpKey.isNotEmpty() && !rowDumpedOnce) {
            rows.firstOrNull { it.name == pendingRowDumpKey }?.let { bad ->
                rowDumpedOnce = true
                pendingRowDumpKey = ""
                HistoryLog.add("自动回复·没点开的这一行，排查信息（请把这段发我）：\n" + rowSummary(bad.node))
            }
        }

        val markedCount = rows.count { it.hasMarkRead }
        val descUnreadCount = rows.count { it.unreadCount > 0 }
        val badgeCount = rows.count { it.hasBadge }
        if (descUnreadCount > 0) {
            val unreadRows = rows.filter { it.unreadCount > 0 }
            val reasons = unreadRows.mapNotNull { row -> rejectReason(row, now) }
            val scopeFiltered = reasons.count { it == "范围" }
            val channelFiltered = lastSkippedChannelRows + reasons.count { it == "频道" }
            val badFiltered = reasons.count { it == "失败行" }
            val cooldownFiltered = reasons.count { it == "冷却" }
            val candidates = unreadRows.filter {
                rejectReason(it, now) == null
            }.take(12).joinToString(" / ") { row ->
                val known = manualVerdict(row.name) != null || rememberedVerdict(row.name) != null
                val kind = when (manualVerdict(row.name) ?: rememberedVerdict(row.name)) {
                    true -> "群"
                    false -> "私"
                    null -> "未知"
                }
                "${row.name.take(18)}(${row.unreadCount}条,$kind${if (known) ",类型已确认" else ""})"
            }
            val pending = QqPendingMessages.titles().take(8).joinToString("、")
            val candidateText = candidates.ifEmpty {
                "这次没有找到可以回复的新消息（范围挡下 $scopeFiltered、QQ 频道 $channelFiltered、暂时不重复回复 $cooldownFiltered、无效项 $lastSkippedJunkRows、不用回复 $lastSkippedNoReplyRows、打不开的项 $badFiltered、本来就没有未读 ${rows.size - unreadRows.size}）"
            }
            val summary = "$candidateText；通知待处理=${pending.ifEmpty { "无" }}"
            if (summary != lastUnreadDiagSummary || now - lastUnreadDiagAt >= 60_000L) {
                lastUnreadDiagAt = now
                lastUnreadDiagSummary = summary
                HistoryLog.debug("自动回复·未读判断：$summary")
            }
        } else if (lastSkippedJunkRows > 0 || lastSkippedNoReplyRows > 0 || lastSkippedChannelRows > 0) {
            val reasons = rows.mapNotNull { row -> rejectReason(row, now) }
            val summary = "这次没有找到可以回复的新消息（范围挡下 ${reasons.count { it == "范围" }}、QQ 频道 ${lastSkippedChannelRows + reasons.count { it == "频道" }}、" +
                "暂时不重复回复 ${reasons.count { it == "冷却" }}、无效项 $lastSkippedJunkRows、不用回复 $lastSkippedNoReplyRows、" +
                "打不开的项 ${reasons.count { it == "失败行" }}、本来就没有未读 ${rows.count { it.unreadCount <= 0 }}）；通知待处理=" +
                QqPendingMessages.titles().take(8).joinToString("、").ifEmpty { "无" }
            if (summary != lastUnreadDiagSummary || now - lastUnreadDiagAt >= 60_000L) {
                lastUnreadDiagAt = now
                lastUnreadDiagSummary = summary
                HistoryLog.debug("自动回复·未读判断：$summary")
            }
        } else {
            lastUnreadDiagSummary = ""
        }
        // 判据必须"能区分行"才有意义。层层降级，任何一层能区分就用它：
        // ① contentDescription 里的「N条未读」（最可靠，实测真实会话行就是这样标未读的）
        // ②「标为已读」隐藏菜单 ③「未读」角标描述 ④整行文本快照比对（只认变化）
        // 所有当前可见行都带“ N 条未读”时，信号依然有效：QQ 可能确实把当前视口里的每个会话都标为未读。
        // 旧逻辑把 5/5 当成“无区分度”，转去快照路径，导致挂机前已经存在的私聊未读永远不进会话。
        val descUnreadUseful = descUnreadCount > 0
        val markReadUseful = !descUnreadUseful && markedCount in 1 until rows.size
        val badgeUseful = !descUnreadUseful && !markReadUseful && badgeCount in 1 until rows.size
        markReadSignalUseful = descUnreadUseful || markReadUseful
        // 【范围预筛】已知"不是本次要回复的类型"的行，直接跳过、不点进去。
        // 这是"群聊太多时总也轮不到私聊"的解法：省掉每行 2~3 秒的进出与判定开销。
        rows.forEach { r ->
            scopeSkipReason(r.name)?.let { noteScopeSkip(r.name, it) }
            if (!ReplyScopePolicy.isNeverSkipped(r.name, whiteListCache)) {
                r.channelEntryReason?.let { noteChannelSkip(r.name, it) }
            }
            val reason = rejectReason(r, now)
            if (reason == "群策略") noteGroupPolicySkip(r)
            if (reason == "冷却" && (r.unreadCount > 0 || r.hasBadge)) {
                val key = rowState(r).key
                if (now - (coolingRowLogAt[key] ?: 0L) >= 60_000L) {
                    coolingRowLogAt[key] = now
                    while (coolingRowLogAt.size > 100) coolingRowLogAt.remove(coolingRowLogAt.keys.first())
                    HistoryLog.add("自动回复：跳过「${r.name.take(24)}」（内容跟上次一样，等有新消息或 @ 我再回）")
                }
            }
        }
    // COMMON-BEGIN: monitor.mention-retry-filter
        rows.forEach { row ->
            pendingGroupMentions.observeListSignal(row.name, row.mentionEvidenceText, row.unreadCount, now)
            val nickname = MentionDetector.nicknameForChat(row.name, myNicknameCache)
            val addressed = MentionDetector.hasEvidence(row.mentionEvidenceText, nickname) ||
                GroupReplyRuntime.mentionsMe(svc.appConfig(), row.name, row.mentionEvidenceText)
            if (addressed && rejectReason(row, now) == null &&
                !pendingGroupMentions.waiting(row.name, row.preview, now)) {
                pendingGroupMentions.offer(row.name, row.preview, row.mentionEvidenceText, now)
                GroupReplyRuntime.mentionBacklog.offer(row.name, row.preview, now)
            } else GroupReplyRuntime.mentionBacklog.noSignal(row.name)
        }
        fun usable(i: Int): Boolean = rejectReason(rows[i], now) == null && !pendingGroupMentions.waiting(rows[i].name, rows[i].preview, now)
    // COMMON-END: monitor.mention-retry-filter

        val unreadIdx = when {
            descUnreadUseful -> pickBestUnread(rows, { i -> usable(i) }) { it.unreadCount > 0 }
            markReadUseful -> pickBestUnread(rows, { i -> usable(i) }) { it.hasMarkRead }
            badgeUseful -> pickBestUnread(rows, { i -> usable(i) }) { it.hasBadge }
            else -> -1
        }
        // A notification identifies pending content, not the conversation type.
        // Expired memory is already unknown and can be checked after opening.
        val pendingIdx = rows.indices.firstOrNull { i ->
            QqPendingMessages.matches(rows[i].name) && usable(i)
        } ?: -1
    // COMMON-BEGIN: monitor.mention-priority
        val mentionIdx = rows.indices.firstOrNull { i -> usable(i) &&
            (pendingGroupMentions.ready(rows[i].name, now) != null ||
                MentionDetector.hasEvidence(rows[i].mentionEvidenceText, MentionDetector.nicknameForChat(rows[i].name, myNicknameCache))) } ?: -1
        val probeIdx = rows.indices.filter { i ->
            val row = rows[i]
            row.unreadCount > 1 && ReplyModePolicy.usesAi(replyModeCache) && UnreadMessageSelector.trailingMedia(row.preview) &&
                (manualVerdict(row.name) ?: rememberedVerdict(row.name)) == true && usable(i) && mediaProbes.ready(row.name, now)
        }.firstOrNull() ?: -1
        val chosenIdx = when { mentionIdx >= 0 -> mentionIdx; pendingIdx >= 0 -> pendingIdx; probeIdx >= 0 -> probeIdx; else -> unreadIdx }
    // COMMON-END: monitor.mention-priority
        if (!descUnreadUseful && !markReadUseful && !badgeUseful && !markReadNoiseLogged) {
            markReadNoiseLogged = true
            HistoryLog.add(
                "自动回复：这一页 ${rows.size} 行里，带「N条未读」的 $descUnreadCount 行、" +
                    "带「$MARK_READ」的 $markedCount 行、带「未读」角标的 $badgeCount 行 —— " +
                    "只能靠整行文字对比和列表预览来判断；列表预览对「开自动回复前就已经未读」的会话有效"
            )
        }
        if (chosenIdx >= 0) {
            // 顶部一直有未读时也要定期向下扫一轮，避免下面没有 @ 的群永远轮不到。
            if (now >= nextPeriodicSweepAt && scrollConversationList(svc, root, now, viewportKey,
                    rows.take(12).joinToString(" / ") { it.name }, localCandidates = false)) {
                nextPeriodicSweepAt = now + PERIODIC_SWEEP_INTERVAL_MS
                rows.forEach { it.node.recycle() }
                return
            }
            noCandidateBackoffUntil = 0L
            pendingScrollViewportKey = ""
            rows.forEachIndexed { i, row -> if (i != chosenIdx) listState.seed(rowState(row)) }
            val target = rows[chosenIdx]
            val reason = if (mentionIdx >= 0) "优先核对群 @" else if (pendingIdx >= 0) {
                "通知命中「${target.name.take(16)}」"
            } else {
                "第 ${chosenIdx + 1} 行有未读"
            }
            if (openRow(svc, rows, target, now, reason)) {
                if (chosenIdx == probeIdx) mediaProbes.opened(target.name, now)
                HistoryLog.add("自动回复：$reason（${target.text.take(30)}），点进去自动回复")
            }
            return
        }

        // 【兜底】认不出读态文案（别的 QQ 版本）时，退回"整行文本快照对比"
        val texts = rows.map { it.text }

        if (!listBaselineReady) {
            // 要连续多次快照完全一致才认基线：刚拉起 QQ 时列表还在逐行渲染，
            // "一上来就记基线"会把中间态当基准，随后真列表出现 → 一堆行被判成"有新消息"
            if (listFirstRowAt == 0L) listFirstRowAt = now
            // 快照只存最上面 SNAPSHOT_ROWS 行：平时只采这么多行，全表轮次采得多，
            // 若快照长度跟着变，下一次快速轮次的下标就对不上、会把老行误判成"有新消息"。
            val snap = texts.take(SNAPSHOT_ROWS)
            if (listPending == snap) listStableCount++ else listStableCount = 0
            listPending = snap
            rows.forEach { it.node.recycle() }
            // 列表要是老在变（时间戳刷新等），等够 8 秒也强制采用，别把兜底饿死
            if (listStableCount < 2 && now - listFirstRowAt < LIST_BASELINE_TIMEOUT_MS) return
            val baselineRows = rows.filterNot { row ->
                row.name.trim() == "搜索" || row.text.trim().startsWith("搜索") ||
                    row.name.contains("折叠频道")
            }
            baselineRows.forEach { listState.remember(rowState(it)) }
            listBaselineReady = true
            listStableCount = 0
            HistoryLog.add(
                "自动回复：已记下当前列表的样子（${baselineRows.size} 行，已排除搜索框和 QQ 频道）：" +
                    baselineRows.take(10).joinToString(" / ") { it.text.take(16) }
            )
            // 免打扰识别自检：只打一次，用来确认"哪几行开了免打扰"这个信号在你这台设备上抓得到。
            // 抓不到（全是"否"）就说明 QQ 的免打扰图标没有可读描述，这条优化等于没用，需要换判据。
            val muteSummary = baselineRows.take(10).joinToString(" / ") {
                "${it.name.take(16)}=${it.muteLabel ?: "无菜单"}"
            }
            if (muteSummary != lastMuteDiagSummary) {
                lastMuteDiagSummary = muteSummary
                HistoryLog.add("自动回复：检查免打扰识别：$muteSummary")
            }
            return
        }

        val selfText = svc.lastWrittenText()
        // 同样优先"没开免打扰"的行：兜底路径也要遵守这个优先顺序
        val idx = pickBestUnread(
            rows,
            // 通知链路只是加速提示，不能成为兜底路径的必要条件：
            // 开挂机前就已经存在的未读私聊没有通知，仍要靠列表快照变化被发现。
            { i -> usable(i) && listState.changed(rowState(rows[i])) },
            { true }
        ).takeIf {
            it >= 0 &&
                !isSelfText(svc, rows[it].name, rows[it].text) &&
                (selfText.isNullOrEmpty() || !rows[it].text.contains(selfText))
        }
        // 被选中的行尚未确认点开；保留旧快照，让点击失败时下一跳继续重试。
        rows.forEachIndexed { i, row ->
            if (i != idx) listState.remember(rowState(row))
        }
        if (idx == null) {
            if (recoverStalledList(svc, now)) {
                rows.forEach { it.node.recycle() }
                return
            }
            if (noteNoCandidate(now)) {
                rows.forEach { it.node.recycle() }
                return
            }
            if (now - lastListScrollAt >= LIST_SCROLL_COOLDOWN_MS) {
                val pageSummary = rows.take(12).joinToString(" / ") { row ->
                    row.name.take(24)
                }
                scrollConversationList(svc, root, now, viewportKey, pageSummary, localCandidates = false)
            }
            rows.forEach { it.node.recycle() }
            // 这里原来每 15 秒打一条"心跳中（列表 N 行）"，和心跳日志重复、一晚几千行。
            // 已删：真要看"它还在不在跑"，看那条 60 秒一次的心跳日志就够了。
            return
        }

        val target = rows[idx]
        noCandidateBackoffUntil = 0L
        pendingScrollViewportKey = ""
        scrollBoundary.reset()
        // 兜底路径同样走 openRow：以前这里直接对行节点 performAction，
        // 行节点自己不可点时点击会静默失败（连一行日志都没有），列表看着有新消息却永远点不开。
        if (openRow(svc, rows, target, now, "第 ${idx + 1} 行有新消息")) {
            HistoryLog.add("自动回复：第 ${idx + 1} 行有新消息（${target.name.take(12)}），点进去自动回复")
        }
    }

    private val groupRead = GroupHistoryReader()
    private val preReadFailures = HashMap<String, Int>()

    fun interruptGroupRead() {
        if (!groupRead.active) return
        groupRead.abandon()
        HistoryLog.add("AI 群预读：操作中断或未能核对原屏，取消本轮，下次进入该群重试（每次启动最多两次）")
        requireMessageListAfterQqLaunch()
    }

    private fun readGroupHistory(svc: QQAccessibilityService, cfg: AppConfig, r: ScanResult,
                                 root: AccessibilityNodeInfo, nodes: List<ChatPageReader.Node>,
                                 incoming: String? = null, sender: String? = null): Boolean {
        if (incoming != null && groupRead.visited(AssistantRuntime.generation, r.chatName)) return false
        val gate = GroupReplyRuntime.replies
        val allowed = gate.blacklistDecision(r.chatName, cfg.activeGroupBlacklist).allowed &&
            gate.whitelistDecision(r.chatName, cfg.aiGroupWhitelist, cfg.groupLists.white).allowed
        if (incoming != null && !allowed) return false
        val valid = allowed && openedFromList && r.isGroup == true && sameReplyTarget(r.pageChatName, lastOpenedName) &&
            ReplyModePolicy.usesAi(cfg.replyMode) && cfg.aiGroupMode > 0 && AiReply.ready(cfg) &&
            !svc.isReplyPending() && !AutoReplyEngine.isAiPending() && !svc.isUserTakeoverActive()
        if (!valid || (groupRead.active && !svc.chatInputEmpty(root))) {
            if (groupRead.active) interruptGroupRead()
            else if (!svc.isUserTakeoverActive()) {
                val key = ReplyIdentity.normalizeChat(r.chatName)
                val attempts = (preReadFailures[key] ?: 0) + 1
                if (incoming != null && attempts >= 2) {
                    preReadFailures.remove(key)
                    val now = System.currentTimeMillis()
                    GroupReplyRuntime.mentionDeferrals.defer(r.chatName, incoming, now)
                    GroupReplyRuntime.mentionBacklog.replied(r.chatName, incoming)
                    pendingGroupMentions.remove(r.chatName)
                    markGroupNoReplyCooldown(r.chatName, now, mentioned = true, reason = "预读核对失败")
                    HistoryLog.add("AI 群预读[${r.chatName.take(24)}]：连续 $attempts 次会话或输入框未确认，暂缓这条 @，先处理其他会话")
                } else {
                    if (incoming != null) {
                        preReadFailures[key] = attempts
                        while (preReadFailures.size > 50) preReadFailures.remove(preReadFailures.keys.first())
                    }
                    HistoryLog.add("AI 群预读：会话或空输入框未确认，保留草稿，取消本轮" +
                        if (incoming != null) "（第 $attempts 次）" else "")
                }
                requireMessageListAfterQqLaunch()
            }
            return true
        }
        // 首次进群优先用 10 分钟临时记忆，直接补充上文，不翻屏也不等确认。
        val wallNow = System.currentTimeMillis()
        if (incoming != null) {
            val cached = GroupMemoryStore.tempContext(cfg, r.chatName, wallNow,
                GroupReplyRuntime.samples.context(r.chatName, wallNow))
            if (cached.isNotEmpty()) {
                val added = GroupReplyRuntime.samples.prependHistory(r.chatName, cached)
                if (added > 0) {
                    groupRead.markVisited(AssistantRuntime.generation, r.chatName)
                    HistoryLog.add("AI 群临时记忆[${r.chatName}]：使用 $added 条上文（不翻屏）")
                    return false
                }
            }
        }
        // Use an isolated snapshot so old rows cannot drive formation, unread or rhythm counters.
        val clock = android.os.SystemClock.elapsedRealtime()
        val page = GroupConversationSamples().run {
            observe(r.chatName, r.visibleBubbles, r.screenWidth, r.screenHeight, clock,
                ignoredSenders = cfg.groupIgnoredSenders, contextOnly = true) {
                isSelfText(svc, r.chatName, it.text)
            }
            context(r.chatName, clock)
        }
        val step = if (incoming != null)
            groupRead.begin(AssistantRuntime.generation, r.chatName, page, incoming, sender, clock)
        else groupRead.advance(AssistantRuntime.generation, r.chatName, page, clock, interrupted = false)
        when (step) {
            GroupHistoryReader.Step.WAIT -> return true
            GroupHistoryReader.Step.CANCEL -> interruptGroupRead()
            GroupHistoryReader.Step.READY -> {
                preReadFailures.remove(ReplyIdentity.normalizeChat(r.chatName))
                if (groupRead.active) {
                    val added = GroupReplyRuntime.samples.prependHistory(r.chatName, groupRead.history)
                    GroupMemoryStore.observe(cfg, r.chatName, groupRead.history, System.currentTimeMillis())
                    HistoryLog.add("AI 群预读[${r.chatName}]：已核对原屏，补充 $added 条上文")
                    groupRead.stop()
                    // 回滚翻页刚结束的这一帧可能还是系统回执/未渲染完；让下一轮心跳用稳定页面重新判断。
                    return true
                }
                return false
            }
            else -> {
                val list = ChatPageReader.messageViewport(nodes, r.screenWidth, r.screenHeight)
                val older = step == GroupHistoryReader.Step.OLDER
                if (list != null) {
                    val x = r.screenWidth / 2
                    val y = (list.top + list.bottom.coerceAtMost(r.screenHeight)) / 2
                    val d = (y - list.top) / 2 * (if (older) 1 else -1)
                    val action = if (older) "上翻" else "回到来信"
                    if (svc.swipeList(x, y - d, x, y + d, "群预读$action")) {
                        HistoryLog.add("AI 群预读[${r.chatName}]：$action，期间不处理历史来信")
                        return true
                    }
                }
                if (incoming != null && !svc.isUserTakeoverActive()) {
                    groupRead.stop()
                    HistoryLog.add("AI 群预读：无法安全翻页，仅使用屏内资料")
                    return false
                }
                interruptGroupRead()
            }
        }
        return true
    }

    private fun tickInChat(svc: QQAccessibilityService, cfg: AppConfig, r: ScanResult, now: Long,
                           root: AccessibilityNodeInfo, nodes: List<ChatPageReader.Node>) {
        if (groupRead.active && readGroupHistory(svc, cfg, r, root, nodes)) return
        if (openedFromList && r.pageChatName.isNotBlank() && sameReplyTarget(r.pageChatName, lastOpenedName)) {
            openedTargetSeen = true
        }
        if (svc.isUserTakeoverActive()) return
        if (maybeLeaveAfterSend(svc, now)) return
    // COMMON-BEGIN: monitor.group-samples
        // Apply settings on the first visit to a previously unknown group.
        if (openedFromList && r.isGroup == true && cfg.replyMode == ReplyModePolicy.AI_ONLY &&
            !svc.isReplyPending() && !AutoReplyEngine.isAiPending()) {
            val blocked = GroupReplyPolicy.listSkipReason(r.chatName, AiReply.ready(cfg), cfg.aiGroupMode,
                cfg.replyRulesInGroupMode, cfg.aiGroupWhitelistOnly, cfg.aiGroupWhitelist,
                cfg.aiGroupBlacklist, mentioned = true, aiWhite = cfg.groupLists.white,
                aiBlack = cfg.groupLists.black, rulesEnabled = false)
            if (blocked != null) {
                if (GroupReplyRuntime.skipDiagnostics.shouldLog(r.chatName, blocked, now))
                    HistoryLog.add("自动回复跳过群「${r.chatName}」（$blocked，请查看群聊与名单设置）")
                backToList(svc)
                return
            }
        }
        if (r.isGroup == true) GroupReplyRuntime.noteMentionPriority(r.chatName, groupPriorityBlock(svc, r) != null)
        if (r.isGroup == true && mentionSearchPages == 0 && !mentionJump.attempted) {
            GroupReplyRuntime.observe(cfg, r.chatName,
                r.visibleBubbles, r.screenWidth, r.screenHeight, System.currentTimeMillis(),
                if (openedFromList) lastOpenedUnreadCount else 0, cfg.groupIgnoredSenders) {
                    isSelfText(svc, r.chatName, it.text)
                }
            val sampleSignature = r.chatName + QqMentionJumpPolicy.signature(r.visibleBubbles)
            if (cfg.aiGroupFollowEnabled && sampleSignature != formationDiagnosticSignature) {
                formationDiagnosticSignature = sampleSignature
                val diagnostic = GroupReplyRuntime.formationDiagnostic(cfg, r.chatName, now)
                if (formationDiagnosticThrottle.shouldLog(r.chatName, diagnostic.substringBefore('；'), now))
                    HistoryLog.add("AI 群队形[${r.chatName}]：$diagnostic")
            }
        }
    // COMMON-END: monitor.group-samples
        // Recheck queued messages after dispatch records the successful click.
        // A deferred occurrence must never bypass the self-message guard.
    // COMMON-BEGIN: monitor.deferred-discard
        deferredIncoming.discard(r.chatName, r.isGroup) {
            isSelfText(svc, r.chatName, it) ||
                (r.isGroup == true && (ReplyWatermark.hasReplied(r.chatName, it) ||
                    GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it, now)))
        }
    // COMMON-END: monitor.deferred-discard
        if (unreadBatchChat.isNotEmpty()) {
            if (r.chatName != unreadBatchChat) {
                HistoryLog.add("自动回复：处理多条未读时会话被切换，停止剩下的回复")
                unreadBatch.clear()
                unreadBatchChat = ""
                unreadBatchSent = false
                unreadBatchAnyReply = false
                unreadBatchMentionEvidence = false
            } else {
                incomingTimeline.capture(r.chatName,
                    UnreadMessageSelector.visibleIncomingTexts(r.visibleBubbles, r.screenWidth, r.screenHeight)) {
                    isSelfText(svc, r.chatName, it)
                }
                    .filter { !ReplyWatermark.hasReplied(r.chatName, it.text, it.occurrenceId) }
                    .forEach { deferredIncoming.offerChat(r.chatName, r.isGroup, it.text, now, activeIncomingText, it.occurrenceId,
                        GroupSpeakerPolicy.resolveIncoming(it.text, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight)) }
                if (!svc.isReplyPending() && !AutoReplyEngine.isAiPending()) {
                    if (deferredIncoming.hasBatch(r.chatName, r.isGroup, now) && unreadBatchSent) {
                        HistoryLog.add("自动回复：合并处理期间又有新来信，停止旧批重试，接着处理已观察的新来信")
                        unreadBatch.clear(); unreadBurst = null; unreadBatchChat = ""; unreadBatchSent = false
                    } else {
                        processUnreadBatch(svc, cfg, r.chatName, r.isGroup, now, unreadBatchMentionEvidence)
                        return
                    }
                } else {
                    return
                }
            }
        }
        // 刚开挂机时 QQ 常停在上次那个聊天页：这只是"还没到位"，不是有新消息 —— 拉回消息列表，别乱回
        if (!openedFromList && activeIncomingText.isBlank() && now - pilotStartedAt < STARTUP_NAV_MS) {
            if (now - lastNavHelpAt >= 2500) {
                lastNavHelpAt = now
                HistoryLog.add("自动回复：一开始停在聊天页，先拉回消息列表")
                svc.navigateToMessageList()
            }
            return
        }
    // COMMON-BEGIN: monitor.formation-after-mention
        if (!openedFromList && activeIncomingText.isNotBlank() && !svc.isReplyPending() && !AutoReplyEngine.isAiPending() &&
            deferredIncoming.groupWindow(r.chatName, now).none { it.priority }) {
            val nativePending = r.isGroup == true && nativeMentionButton(svc, r) != null
            val inlinePending = if (r.isGroup == true) GroupMentionPolicy.locateInline(r.visibleBubbles,
                r.screenWidth, r.screenHeight, GroupReplyRuntime.selfIdentity(cfg, r.chatName, r.visibleBubbles.mapNotNull { it.sender }).allNames) {
                    ReplyWatermark.hasReplied(r.chatName, it) || isSelfText(svc, r.chatName, it) ||
                        GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it, now)
                } else null
            if (nativePending || inlinePending != null) {
                // QQ can retain another off-screen @ even after opening the group cleared its list badge.
                openedFromList = true
                openedFromListAt = now
                lastOpenedName = r.chatName
                openedTargetSeen = true
                lastOpenedPreview = ""
                lastOpenedMentionEvidenceText = if (nativePending) "[有人@我]" else inlinePending?.text.orEmpty()
                lastOpenedUnreadCount = 1
                mentionSearchChat = ""
                HistoryLog.add("AI 群 @ 定位[${r.chatName}]：${if (nativePending) "聊天页仍有原生入口，优先继续处理屏外 @" else "屏内仍有明确 @，优先处理原气泡"}")
            } else if (tryVisibleGroupFormation(svc, cfg, r, now)) return
        }
    // COMMON-END: monitor.formation-after-mention
        if (r.latestText.isEmpty() && !openedFromList) return
        // 低频"我在看什么"日志：任何分支静默卡住时，日志里至少能看到它停在哪个页面（每 20 秒最多一条）
        if (now - lastDiagLogAt >= 20000) {
            lastDiagLogAt = now
            HistoryLog.add(
                "自动回复：停在聊天页「${r.chatName.take(12)}」，最新一条是「${r.latestText.take(14)}」，共 ${r.allTexts.size} 段文字"
            )
        }

    // COMMON-BEGIN: monitor.formation-wait
        if (openedFromList && (svc.isReplyPending() || AutoReplyEngine.isAiPending())) return
    // COMMON-END: monitor.formation-wait
        if (openedFromList) {
            if (now - openedFromListAt < OPEN_RENDER_MS) return // 给正文一点渲染时间
            // Looking up an older mention may itself scroll before the context reader starts.
            if (r.isGroup == true && !svc.chatInputEmpty(root)) {
                notePaused("群聊输入框有草稿或暂时不可读，取消定位和预读", now)
                requireMessageListAfterQqLaunch()
                return
            }
            if ((rowRetry[lastOpenedKey] ?: 1) > 1) {
                HistoryLog.add("自动回复：换一种点击方式，成功了（第 $lastStrategyUsed 种）")
            }
            // Reaching a real chat is progress even when its message is correctly rejected.
            stalledListSince = 0L
            lastListProgressAt = now
            stalledScrollDirections.clear()
            forceGestureScroll = false
            // 只把已经确认的私聊加入记忆选择器候选；群聊或未知类型不落入 AI 记忆。
            ChatMemoryStore.noteChat(cfg, r.chatName, r.isGroup)
            if (needsTypeProbe(cfg, r) && startTypeProbe(svc, r, now)) return
            val scopeVerdict = ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, r.isGroup, r.chatName, cfg.neverSkip)
            if (scopeVerdict != null) {
                if (r.isGroup == null && startTypeProbe(svc, r, now)) return
                if (r.isGroup == null && now - openedFromListAt < OPEN_TIMEOUT_MS) return
                HistoryLog.add("自动回复：会话「${r.chatName.take(24)}」不回复（${scopeVerdict.reason}；判断依据：${r.groupReason}）")
                if (r.isGroup == null) dumpUnknownChat(r.chatName, r.headerDiagnostic)
                markChatNoReplyCooldown(r.chatName, r.isGroup, now,
                    MentionDetector.hasEvidence(lastOpenedMentionEvidenceText,
                        MentionDetector.nicknameForChat(r.chatName, cfg.myNickname)) ||
                        GroupReplyRuntime.mentionsMe(cfg, r.chatName, r.latestText), lastOpenedRowContent)
                clearOpenedListContext()
                openedFromList = false
                rebaselineAfterReply()
                backToList(svc)
                return
            }
            // 整页只扫到一段文字（正文还没渲染）就先等，但最多等到 OPEN_TIMEOUT_MS 就照常处理。
            // 上一版这里是 `if (latestText == chatName) return` —— 没日志、没超时，直接把整个挂机静默卡死了 100 秒。
            if (r.allTexts.size <= 1 && lastOpenedPreview.isEmpty() &&
                now - openedFromListAt < OPEN_TIMEOUT_MS) {
                if (now - lastDiagLogAt >= 2000) {
                    lastDiagLogAt = now
                    HistoryLog.add("自动回复：点进去只扫到一段文字「${r.chatName.take(16)}」，等正文显示")
                }
                return
            }
            chatIdleSince = 0L
            // 列表未读角标在部分 QQ 版本不可读，通知桥提供的正文比聊天页启发式扫描更可靠。
            val openedListName = sanitizeListChatName(lastOpenedName)
            val openedListPreview = lastOpenedPreview
            val openedListPreviewWasAssistant = lastOpenedPreviewWasAssistant
            val openedListUnreadCount = lastOpenedUnreadCount
            val openedListAt = openedFromListAt
            val openedListContentKey = lastOpenedRowContent
            // Keep the list's @ evidence until the selected message can be matched to its body.
            // Never lend an old badge to an unrelated newer bubble.
            // Some QQ builds expose the sender only after opening the conversation.
            if (r.isGroup == true && lastOpenedMentionEvidenceText.startsWith("[有人@我]") &&
                !mentionJump.attempted && r.visibleBubbles.any { MentionDetector.literalSender(openedListPreview, it.sender.orEmpty()) }) {
                pendingGroupMentions.remove(r.chatName)
                GroupReplyRuntime.mentionBacklog.searchExhausted(r.chatName, openedListPreview)
                lastOpenedMentionEvidenceText = GroupSpeakerPolicy.preview(openedListPreview)?.body.orEmpty().removePrefix("[有人@我]")
                HistoryLog.add("AI 群 @ 排除[${r.chatName}]：列表前缀属于屏内成员昵称，仍核对正文和独立入口")
            }
            val openedListMentionText = lastOpenedMentionEvidenceText
            val preview = MessageDescriptionParser.trustedPrivatePreview(
                r.chatName, openedListName, openedListPreview, r.isGroup != false,
                isAssistantSent = { previewText -> isSelfText(svc, r.chatName, previewText) },
                hasIncomingEvidence = openedListUnreadCount > 0 || QqPendingMessages.matches(r.chatName)
            )
            val notificationTexts = QqPendingMessages.peekTexts(r.chatName)
    // COMMON-BEGIN: monitor.notification-media
            val notificationText = if (ReplyModePolicy.usesAi(cfg.replyMode))
                notificationTexts.lastOrNull { !UnreadMessageSelector.trailingMedia(it) } ?: notificationTexts.lastOrNull()
                else notificationTexts.lastOrNull()
    // COMMON-END: monitor.notification-media
            val batchReadable = UnreadMessageSelector.batchReadable(r.isGroup, cfg.autoReplyScope)
    // COMMON-BEGIN: monitor.page-incoming
            val pageIncoming = if (batchReadable || r.isGroup == true) {
                UnreadMessageSelector.latestIncoming(r.visibleBubbles, r.screenWidth, r.screenHeight)
            } else null
    // COMMON-END: monitor.page-incoming
    // COMMON-BEGIN: monitor.source-selection
            val textBeforeMedia = if (ReplyModePolicy.usesAi(cfg.replyMode))
                UnreadMessageSelector.textBeforeTrailingMedia(r.visibleBubbles, r.screenWidth, r.screenHeight, openedListUnreadCount) else null
            val selected = IncomingTextSelector.select(notificationText, pageIncoming, r.latestText, preview, textBeforeMedia)
            if (selected?.source == "unread_text_before_media")
                HistoryLog.add("自动回复：末尾是图片/表情，保留同一未读窗口内的文字，不把媒体当成文字替代")
    // COMMON-END: monitor.source-selection
            // QQ 某些版本只暴露标题栏文字，页面扫描会把聊天名误当成最新消息。
            // 这种值没有任何来信证据，不能交给 AI，否则会出现“回复聊天名称”的假消息。
            val titleOnly = selected != null &&
                ReplyIdentity.normalizeChat(selected.text) == ReplyIdentity.normalizeChat(r.chatName) &&
                notificationText == null && pageIncoming == null
    // COMMON-BEGIN: monitor.incoming-selection
            var incomingText = when {
                !titleOnly -> selected?.text.orEmpty()
                preview != null && ReplyIdentity.normalizeChat(preview) != ReplyIdentity.normalizeChat(r.chatName) -> preview
                else -> ""
            }
    // COMMON-END: monitor.incoming-selection
    // COMMON-BEGIN: monitor.group-attribution
            val priority = locatePriorityMention(svc, r, cfg, openedListPreview, openedListMentionText, now)
            if (priority.waiting) return
            if (priority.failed) {
                clearOpenedListContext()
                openedFromList = false
                rebaselineAfterReply()
                backToList(svc)
                return
            }
            val window = if (r.isGroup == true && !priority.nativeJump && mentionSearchPages == 0)
                groupTurns(svc, cfg, r, GroupTurnSelector.unread(r.visibleBubbles, r.screenWidth, r.screenHeight,
                    openedListUnreadCount, openedListPreview), now, "group:$openedListAt") else emptyList()
            val direct = GroupTurnSelector.direct(window)?.takeIf { priority.bubble == null || it.text == priority.bubble.text }
            incomingText = priority.bubble?.text ?: direct?.text ?: incomingText
            if (priority.bubble != null && (priority.nativeJump ||
                openedListMentionText.startsWith("[有人@我]") && GroupMentionPolicy.locate(openedListPreview,
                    r.visibleBubbles, r.screenWidth, r.screenHeight)?.let { GroupSpeakerPolicy.sameBody(it.text, incomingText) } == true))
                MentionDetector.confirmForChat(r.chatName, incomingText)?.let {
                HistoryLog.add("AI 群 @ 证据[${r.chatName}]：${if (priority.nativeJump) "QQ 原生定位" else "列表证据与原气泡匹配"}；本次挂机可识别昵称=${StructuredJson.encode(it)}；不跨群复用")
            }
            val mentionEvidence = priority.bubble != null ||
                (r.isGroup == true && GroupReplyRuntime.mentionsMe(cfg, r.chatName, incomingText)) ||
                MentionDetector.forMessage(incomingText, "", openedListMentionText,
                    MentionDetector.nicknameForChat(r.chatName, cfg.myNickname))
            val sender = direct?.sender ?: if (priority.bubble != null)
                GroupSpeakerPolicy.selectedSender(priority.bubble, priority.nativeJump, openedListPreview) else
                GroupSpeakerPolicy.resolveIncoming(incomingText, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight, openedListPreview)
            if (r.isGroup == true && priority.bubble != null) {
                // Refresh only the actually landed page; history navigation is not live activity.
                GroupReplyRuntime.observe(cfg, r.chatName, r.visibleBubbles, r.screenWidth, r.screenHeight,
                    System.currentTimeMillis(), ignoredSenders = cfg.groupIgnoredSenders, contextOnly = true) {
                    isSelfText(svc, r.chatName, it.text)
                }
                HistoryLog.add("AI 群选信[${r.chatName}]：优先已定位 @；发言人=${sender ?: "未知"}；其他点名单独排队")
            }
            if (direct?.kind == GroupTurnSelector.Kind.CALL)
                HistoryLog.add("AI 群选信[${r.chatName}]：优先昵称呼叫；未读候选=${window.size}；发言人=${direct.sender}")
            if (r.isGroup == true) HistoryLog.add("AI 群发言人[${r.chatName}]：${sender ?: "未知"}；证据=${if (priority.bubble?.sender != null) priority.bubble.senderEvidence else if (sender != null) "页面或一致预览" else r.visibleBubbles.lastOrNull { it.text == incomingText }?.senderEvidence ?: "无可读气泡"}")
    // COMMON-END: monitor.group-attribution
            if (incomingText.isBlank()) {
                val systemReceipt = MessageDescriptionParser.isAutomaticReceipt(r.latestText)
                if (!systemReceipt && now - openedListAt < OPEN_TIMEOUT_MS) return
                markChatNoReplyCooldown(r.chatName, r.isGroup, now,
                    MentionDetector.hasEvidence(openedListMentionText,
                        MentionDetector.nicknameForChat(r.chatName, cfg.myNickname)) ||
                        GroupReplyRuntime.mentionsMe(cfg, r.chatName, r.latestText), openedListContentKey)
                clearOpenedListContext()
                openedFromList = false
                HistoryLog.add(if (systemReceipt) "自动回复：会话「${r.chatName.take(16)}」最新是 QQ 系统回执，跳过且不回退旧消息"
                    else "自动回复：会话「${r.chatName.take(16)}」没有正文也没有未读预览，这次不回复")
                backToList(svc)
                return
            }
    // COMMON-BEGIN: monitor.formation-before-dispatch
            val automated = if (r.isGroup == true) GroupAutomationPolicy.reason(incomingText, sender, cfg.groupIgnoredSenders) else null
            if (automated != null) {
                if (priority.bubble != null) {
                    pendingGroupMentions.remove(r.chatName)
                    GroupReplyRuntime.mentionBacklog.replied(r.chatName, incomingText)
                }
                QqPendingMessages.takeText(r.chatName)
                markChatNoReplyCooldown(r.chatName, r.isGroup, now,
                    MentionDetector.hasEvidence(openedListMentionText,
                        MentionDetector.nicknameForChat(r.chatName, cfg.myNickname)) ||
                        GroupReplyRuntime.mentionsMe(cfg, r.chatName, incomingText), openedListContentKey)
                clearOpenedListContext()
                openedFromList = false
                rebaselineAfterReply()
                HistoryLog.add("自动回复：群消息跳过（$automated）；不请求 AI、不走规则或备用话术")
                backToList(svc)
                return
            }
            // 每次启动后第一次进入某群先取上下文：优先用 10 分钟临时记忆（不翻屏），没有才翻屏预读。
            if (r.isGroup == true && ReplyModePolicy.usesAi(cfg.replyMode) && cfg.aiGroupMode > 0 &&
                (cfg.aiGroupMode != 1 || mentionEvidence) &&
                AiReply.ready(cfg) && readGroupHistory(svc, cfg, r, root, nodes, incomingText, sender)) return
            if (r.isGroup == true && mentionEvidence) GroupReplyRuntime.mentionBacklog.offer(r.chatName, incomingText, now)
            if (priority.bubble == null && direct == null && !mentionEvidence && tryVisibleGroupFormation(svc, cfg, r, now)) return
    // COMMON-END: monitor.formation-before-dispatch
            if (AutoReplyEngine.incomingReplyWaitMs(cfg, r.chatName, r.isGroup, now) > 0L) {
                // Keep the unread row and its type/@ evidence until this turn can run.
                notePaused("本会话回复或群防刷屏间隔未到，保留当前未读会话等待", now)
                return
            }

    // COMMON-BEGIN: monitor.mention-consume
            if (priority.bubble != null) pendingGroupMentions.remove(r.chatName)
            window.filter { it.kind != GroupTurnSelector.Kind.ORDINARY && it.text != incomingText }.forEach {
                deferredIncoming.offerChat(r.chatName, true, it.text, it.at, occurrenceId = it.id, sender = it.sender,
                    priority = true, verified = true)
            }
    // COMMON-END: monitor.mention-consume
            QqPendingMessages.takeText(r.chatName)
            clearOpenedListContext()
            openedFromList = false
    // COMMON-BEGIN: monitor.incoming-source-log
            if (priority.bubble != null) {
                HistoryLog.add("自动回复：来信来源=${if (priority.nativeJump) "QQ 原生定位" else "预览匹配的原气泡"}；正文=${incomingText.take(40)}")
            } else if (openedListPreview.isNotBlank() && selected != null &&
                selected.text != openedListPreview && selected.source.startsWith("chat_")) {
                HistoryLog.add("自动回复：来信来源=聊天页「${selected.text.take(30)}」（列表预览仅供比对=${openedListPreview.take(24)}）")
            } else if (preview != null) {
                when {
                    notificationText != null ->
                        HistoryLog.add("自动回复：用通知里的内容当来信「${notificationText.take(30)}」（列表预览=${preview.take(20)}，聊天页读取=${r.latestText.take(20)}）")
                    selected?.source == "chat_latest_over_page" ->
                        HistoryLog.add("自动回复：聊天页里有更完整的来信「${r.latestText.take(30)}」（列表预览=${preview.take(20)}）")
                    pageIncoming != null && pageIncoming != preview ->
                        HistoryLog.add("自动回复：列表预览过期了，改用聊天页里最新的对方消息「${pageIncoming.take(30)}」（列表预览=${preview.take(20)}，聊天页最新=${r.latestText.take(20)}）")
                    selected?.source == "chat_latest_over_preview" ->
                        HistoryLog.add("自动回复：列表预览和聊天页对不上，改用聊天页最新正文「${r.latestText.take(30)}」（列表预览=${preview.take(20)}）")
                    selected?.source == "list_preview" ->
                        HistoryLog.add("自动回复：用同名未读会话的列表预览当正文「${preview.take(30)}」（聊天页读取=${r.latestText.take(20)}）")
                }
            }
    // COMMON-END: monitor.incoming-source-log
            val isSelf = isSelfText(svc, r.chatName, incomingText)
            val occurrenceId = direct?.id ?: if (openedListUnreadCount > 0) "unread:$openedListAt:latest" else null
            val incomingBaseline = UnreadMessageSelector.visibleIncomingTexts(r.visibleBubbles, r.screenWidth, r.screenHeight)
    // COMMON-BEGIN: monitor.timeline-baseline
            incomingTimeline.reset(r.chatName, incomingBaseline, incomingText)
            remember(incomingText)
    // COMMON-END: monitor.timeline-baseline
            val already = ReplyWatermark.hasReplied(r.chatName, incomingText, occurrenceId)
            // A list row can briefly expose the assistant's own just-sent text
            // together with a stale unread badge. Enter the page to verify it,
            // but never send an AI request for that preview unless a newer
            // incoming bubble or notification was actually observed.
            if (openedListPreviewWasAssistant && notificationTexts.isEmpty() && isSelf) {
                HistoryLog.add("自动回复：核验到列表预览是自己刚发的消息，聊天页没有新的对方来信，跳过 AI")
                markChatNoReplyCooldown(r.chatName, r.isGroup, now,
                    MentionDetector.hasEvidence(openedListMentionText,
                        MentionDetector.nicknameForChat(r.chatName, cfg.myNickname)) ||
                        GroupReplyRuntime.mentionsMe(cfg, r.chatName, incomingText), openedListContentKey)
                rebaselineAfterReply()
                backToList(svc)
                return
            }
            // 能走到这里 = 刚才那种点击方式**真的把会话点开了**，记住它，以后直接用
            if (lastStrategyUsed >= 0 && preferredStrategy != lastStrategyUsed) {
                rememberClickStrategy(svc, lastStrategyUsed)
                HistoryLog.add("自动回复：记住了好用的点击方式（第 $preferredStrategy 种），以后直接用它")
            }
            // 判定为群聊时把依据记一次：开了「仅私聊模式」的话，误判 = 静默不回，必须能看见原因
            if (r.isGroup == true && loggedGroupKeys.add(r.chatName)) {
                HistoryLog.add("自动回复：会话「${r.chatName.take(14)}」判断为群聊（${r.groupReason}）")
            }
    // COMMON-BEGIN: monitor.priority-batch-guard
            if (priority.bubble == null && batchReadable && (openedListUnreadCount > 1 || notificationTexts.size > 1)) {
                val pageBurst = UnreadMessageSelector.selectBurst(
                    maxOf(openedListUnreadCount, notificationTexts.size), preview ?: incomingText, r.visibleBubbles, r.screenWidth, r.screenHeight
                )
                val burst = (if (notificationTexts.size > 1 && notificationTexts.last() == incomingText && pageBurst?.latest != incomingText)
                    IncomingBurst(notificationTexts, evidence = "notification_source", complete = false, missing = (openedListUnreadCount - notificationTexts.size).takeIf { it > 0 })
                    else pageBurst)?.identified("unread:$openedListAt")
                HistoryLog.add(
                        "自动回复：${openedListUnreadCount} 条未读；页面可见 ${r.visibleBubbles.size} 处；采用 ${burst?.texts?.size ?: 0} 条（${burst?.evidence ?: "无证据"}，完整=${burst?.complete ?: false}，missing=${if (burst == null) openedListUnreadCount.toString() else burst.missing?.toString() ?: "未知"}）：${burst?.texts?.joinToString(" / ") { it.take(16) }.orEmpty()}"
                )
                if (burst == null || burst.texts.size == 1) {
                    HistoryLog.add("自动回复·多条未读的位置：" +
                        r.visibleBubbles.takeLast(10).joinToString(" / ") { b ->
                            "${b.text.take(12)}[${b.left}-${b.right},y=${b.top}]"
                        })
                }
                // Conflicting notification/latest evidence is never silently replaced by a stale page batch.
                if (burst != null && burst.texts.size > 1 && burst.latest == incomingText) {
                    unreadBatch.addAll(burst.texts.mapIndexed { index, text ->
                        UnreadItem(text, burst.occurrenceIds[index])
                    })
                    unreadBurst = burst
                    unreadBatchAttempts = 0
                    unreadBatchChat = r.chatName
                    unreadBatchSent = false
                    unreadBatchAnyReply = false
                    unreadBatchMentionEvidence = mentionEvidence
                    rebaselineAfterReply()
                    processUnreadBatch(svc, cfg, r.chatName, r.isGroup, now, mentionEvidence)
                    return
                }
            }
    // COMMON-END: monitor.priority-batch-guard
    // COMMON-BEGIN: monitor.background-result
            var backgroundSkipped = false
    // COMMON-END: monitor.background-result
            if (!isSelf && !already) {
                lastReplyAt = now
                activeIncomingText = incomingText
                HistoryLog.add("自动回复·点进去回复：${incomingText.take(20)}（会话=${r.chatName.take(12)}）")
                val forceNonTextPrivateFallback = cfg.replyToNonTextPrivate &&
                    r.isGroup == false &&
                    MessageDescriptionParser.mediaPreview(incomingText) == MessageDescriptionParser.MediaPreview.IMAGE
                if (priority.bubble != null || direct != null || mentionEvidence || !tryGroupChoice(svc, cfg, r, window))
                    AutoReplyEngine.onNewMessage(
                    svc, cfg, incomingText, r.chatName, r.isGroup, occurrenceId = occurrenceId,
                    forceFallback = forceNonTextPrivateFallback, mentionEvidence = mentionEvidence, sender = sender,
                    burst = direct?.burst() ?: priority.bubble?.takeIf { sender != null && it.sender == sender &&
                        r.visibleBubbles.count { b -> GroupSpeakerPolicy.sameBody(b.text, it.text) } == 1 &&
                        GroupReplyRuntime.mentionsMe(cfg, r.chatName, it.text) }?.let {
                        IncomingBurst(listOf(it.text), listOf(occurrenceId.orEmpty()), "group_speaker", true, 0, listOf(sender), now)
                    },
    // COMMON-BEGIN: monitor.background-callback
                    onBackgroundSkip = { backgroundSkipped = true }
    // COMMON-END: monitor.background-callback
                )
            } else {
                HistoryLog.add("自动回复·点进去跳过（已经回过或自己发的）：${incomingText.take(20)}")
            }
            // 标题栏结构诊断已经完成使命（确认了「群成员数」能被读到），现在只在**判定不出来**时
            // 才导出一次，用来排查"为什么这个会话没判出类型"。判定成功就不再刷这段长日志了。
            if (r.isGroup == null) dumpUnknownChat(r.chatName, r.headerDiagnostic)
            rebaselineAfterReply()
            // 【不要立刻回列表】发送是异步的：AutoReplyEngine 会先随机延迟几秒再写输入框并发出去。
            // 原来这里马上 backToList()，等发送线程去找输入框时聊天页已经没了 ——
            // 实测日志就是「自动回复[阿宁]: 666 → …」紧跟「未找到底部「消息」标签，已点会话页「返回」箭头」，
            // 2 秒后「自动回复失败：找不到输入框」，回复直接丢掉。
            // 现在先留在会话页，等 isReplyPending() 变 false（= 发送结束）再由 noteChatIdle 回列表。
            //
            // 【但"没排队任何回复"时必须马上走】跳过（已回过/规则未命中/仅私聊模式挡下群聊）时
            // 没有任何东西要等，赖在这里纯属浪费时间。实测代价非常大：
            //   09:57:48 进群聊「程序设计交流」→ 仅私聊模式跳过 → 09:58:03 用户的私聊消息到了
            //   → 它还在这个群聊页白等，直到 09:58:22 才回列表 —— 私聊消息整整被拖后 19 秒。
            // 群聊多的时候，这 12 秒 × 每个群 = 大量消息被拖到看不见。
            waitSendBeforeLeaving = svc.isReplyPending() || AutoReplyEngine.isAiPending() ||
                (r.isGroup == true && deferredIncoming.hasBatch(r.chatName, true, now))
            if (waitSendBeforeLeaving) replyHandoff.reset()
    // COMMON-BEGIN: monitor.background-cooldown
            if (!waitSendBeforeLeaving) {
                if (r.isGroup == true) markGroupNoReplyCooldown(r.chatName, now,
                    mentionEvidence || GroupReplyRuntime.mentionsMe(cfg, r.chatName, incomingText),
                    if (backgroundSkipped) "背景留白" else "未生成回复")
                else if (!backgroundSkipped) markNoReplyRowCooldown(r.chatName, now, openedListContentKey)
            }
    // COMMON-END: monitor.background-cooldown
            if (!waitSendBeforeLeaving) {
                chatIdleSince = 0L
                backToList(svc)
            }
            return
        }

        if (windowOpenedAt == null) windowOpenedAt = now
        val scopeVerdict = ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, r.isGroup, r.chatName, cfg.neverSkip)
        if (scopeVerdict != null) {
            noteScopeSkip(r.chatName, scopeVerdict)
            markChatNoReplyCooldown(r.chatName, r.isGroup, now,
                GroupReplyRuntime.mentionsMe(cfg, r.chatName, r.latestText))
            backToList(svc)
            return
        }
        val busy = svc.isReplyPending() || AutoReplyEngine.isAiPending()
    // COMMON-BEGIN: monitor.cross-chat-mention
        val priorityChat = if (r.isGroup == true && !busy) GroupReplyRuntime.mentionBacklog.other(r.chatName, now) else null
        if (priorityChat != null) {
            HistoryLog.add("AI 群优先级[${r.chatName}]：本轮结束，先回列表处理「$priorityChat」的待办 @")
            backToList(svc)
            return
        }
    // COMMON-END: monitor.cross-chat-mention
    // COMMON-BEGIN: monitor.timeline-queue
        val timelineMessages = incomingTimeline.capture(
            r.chatName, UnreadMessageSelector.visibleIncomingTexts(r.visibleBubbles, r.screenWidth, r.screenHeight)
        ) { isSelfText(svc, r.chatName, it) }
        var newlyQueued = 0
        val identity = if (r.isGroup == true)
            GroupReplyRuntime.turnIdentity(cfg, r.chatName, r.visibleBubbles.mapNotNull { it.sender }) else null
        val allowCalls = identity != null && ReplyModePolicy.usesAi(cfg.replyMode) && cfg.aiGroupMode > 1
        timelineMessages.filter { !ReplyWatermark.hasReplied(r.chatName, it.text, it.occurrenceId) &&
            (r.isGroup != true || !ReplyWatermark.hasReplied(r.chatName, it.text) &&
                !GroupReplyRuntime.mentionDeferrals.contains(r.chatName, it.text, now)) }.forEach {
            val author = GroupSpeakerPolicy.resolveIncoming(it.text, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight)
            val kind = identity?.kind(it.text)
            if (identity != null && author != null && GroupMediaQuestionPolicy.isCancellation(it.text) &&
                GroupTurnSelector.verified(r.visibleBubbles, it.text, author)) {
                deferredIncoming.groupWindow(r.chatName, now).filter { item -> item.sender == author }.forEach { item ->
                    GroupReplyRuntime.mentionDeferrals.defer(r.chatName, item.text, now)
                    GroupReplyRuntime.mentionBacklog.replied(r.chatName, item.text)
                }
                deferredIncoming.discard(r.chatName, true) { body ->
                    GroupReplyRuntime.mentionDeferrals.contains(r.chatName, body, now)
                }
                return@forEach
            }
            if (deferredIncoming.offerChat(r.chatName, r.isGroup, it.text, now, activeIncomingText, it.occurrenceId,
                    author, priority = kind == GroupTurnSelector.Kind.MENTION || allowCalls && kind == GroupTurnSelector.Kind.CALL,
                    verified = identity != null && GroupTurnSelector.verified(r.visibleBubbles, it.text, author))) newlyQueued++
        }
        // A full viewport replacement has no timeline overlap. Only recover explicit, unambiguous mentions.
        if (identity != null && activeIncomingText.isNotEmpty() && timelineMessages.isEmpty()) {
            val pending = deferredIncoming.groupWindow(r.chatName, now)
            val rows = GroupTurnSelector.unread(r.visibleBubbles, r.screenWidth, r.screenHeight, 64, "")
                .filter { row -> row.text != activeIncomingText && !hasSeen(row.text) &&
                    SelfIdentity.isMe(row.text, identity.self.allNames) && pending.none { it.text == row.text } }
            groupTurns(svc, cfg, r, rows, now, "mention:$now").forEach {
                if (deferredIncoming.offerChat(r.chatName, true, it.text, now, occurrenceId = it.id,
                        sender = it.sender, priority = true, verified = true)) newlyQueued++
            }
        }
    // COMMON-END: monitor.timeline-queue
        if (newlyQueued > 0) {
            HistoryLog.add("自动回复：聊天页检测到 $newlyQueued 条新来信（按气泡位置区分），当前回复结束后继续处理")
        }
        // A reply may have just finished between heartbeats. Capture new left-side
        // bubbles before using the earlier queue entry or marking this page as seen.
        if (!busy && (waitSendBeforeLeaving || deferredIncoming.hasBatch(r.chatName, r.isGroup, now))) {
            QqPendingMessages.peekTexts(r.chatName)
                .filter { !isSelfText(svc, r.chatName, it) && !ReplyWatermark.hasReplied(r.chatName, it) }
                .forEach { deferredIncoming.offerChat(r.chatName, r.isGroup, it, now, activeIncomingText) }
        }
    // COMMON-BEGIN: monitor.media-deferred
        val queued = if (!busy) deferredIncoming.peekBatch(r.chatName, r.isGroup, now) {
            identity != null && SelfIdentity.isMe(it, identity.self.allNames)
        } else null
        val queuedTurns = if (!allowCalls || queued == null || queued.evidence == "priority_mention") emptyList() else {
            val pending = deferredIncoming.groupWindow(r.chatName, now)
            val rows = UnreadMessageSelector.incomingBubbles(r.visibleBubbles, r.screenWidth)
                .filter { row -> row.top in 0 until r.screenHeight && pending.any { it.text == row.text } }
            groupTurns(svc, cfg, r, rows, now, "queued").mapNotNull { turn ->
                pending.singleOrNull { it.text == turn.text && (it.sender == null || it.sender == turn.sender) &&
                    now - it.at in 0..30_000L }?.let { turn.copy(id = it.occurrenceId, at = it.at) }
            }
        }
        val deferredText = if (ReplyModePolicy.usesAi(cfg.replyMode)) queued?.textTurn() else queued
        val deferred = GroupTurnSelector.direct(queuedTurns)?.burst() ?: deferredText
        if (deferredText != null && deferredText != queued)
            HistoryLog.add("自动回复：新来信文字后跟了图片/表情，继续处理已观察文字；媒体不覆盖待回复正文")
    // COMMON-END: monitor.media-deferred
        val notifications = QqPendingMessages.peekTexts(r.chatName)
        val hasPending = notifications.isNotEmpty() || deferred != null
        val incomingText = deferred?.latest ?: QqPendingMessages.peekText(r.chatName) ?: r.latestText
        val occurrenceId = deferred?.occurrenceIds?.lastOrNull()?.takeIf { it.isNotBlank() }
        val isNew = !hasSeen(incomingText) || deferred != null
        val isSelf = isSelfText(svc, r.chatName, incomingText)
        val already = ReplyWatermark.hasReplied(r.chatName, incomingText, occurrenceId)
        // 非正文节点（自己气泡被误标前缀、卡片碎片、界面文字）不是来信，直接交给离场逻辑。
        if (!isSelf && incomingText.startsWith(MessageDescriptionParser.NON_MESSAGE_PREFIX)) {
            noteChatIdle(svc, now, r.chatName, r.isGroup)
            return
        }
        // AI 生成和发送延迟都属于同一条回复流程。聊天页刷新时可能把列表预览重新读成
        // 对方刚才的来信；在水位线写入之前先挡住重入，避免 cooldown=0 时重复请求 AI。
        if (busy) {
            // The timeline observes append-only incoming bubbles, including another bubble
            // whose text exactly matches the in-flight message.
            chatIdleSince = 0L
            return
        }
        // Cooldown defers this turn; it must not consume the queue, notification,
        // or seen marker, otherwise the following tick treats it as already handled.
        if (!isSelf && !already && (isNew || hasPending) &&
            AutoReplyEngine.incomingReplyWaitMs(cfg, r.chatName, r.isGroup, now) > 0L) {
            deferredIncoming.offerChat(r.chatName, r.isGroup, incomingText, now, activeIncomingText)
            waitSendBeforeLeaving = true
            replyHandoff.reset()
            notePaused("本会话回复或群防刷屏间隔未到，新来信已保留，稍后继续处理", now)
            return
        }
        r.allTexts.forEach { remember(it) }
        if (now - (windowOpenedAt ?: now) < GRACE_MS && deferred == null && !hasPending) {
            noteChatIdle(svc, now, r.chatName, r.isGroup)
            return
        }
    // COMMON-BEGIN: monitor.consume-priority
        if (deferred != null && (deferred.evidence == "priority_mention" || deferred.evidence == "priority_call"))
            deferredIncoming.consumeSelected(r.chatName, r.isGroup, deferred, now)
        else deferredIncoming.takeBatch(r.chatName, r.isGroup, now)
    // COMMON-END: monitor.consume-priority
        QqPendingMessages.takeText(r.chatName)
        if (isSelf || (!isNew && !hasPending) || already) {
            noteChatIdle(svc, now, r.chatName, r.isGroup)
            return
        }
        chatIdleSince = 0L
        lastReplyAt = now
        activeIncomingText = incomingText
        if (r.isGroup == true && loggedGroupKeys.add(r.chatName)) {
            HistoryLog.add("自动回复：会话「${r.chatName.take(14)}」判断为群聊（${r.groupReason}）")
        }
        HistoryLog.add("检测到新消息: ${incomingText.take(20)}")
        val observed = deferred?.takeIf { it.latest == incomingText } ?: notifications.takeIf { it.size > 1 }?.let {
            IncomingBurst(it, evidence = "notification_source", complete = false, missing = null).identified("notification:$now")
        }
        if (deferred?.evidence == "observed_during_send" && tryGroupChoice(svc, cfg, r, queuedTurns)) {
            waitSendBeforeLeaving = true
            replyHandoff.reset()
            return
        }
        if (deferred != null && deferred.texts.size > 1 && UnreadMessageSelector.batchReadable(r.isGroup, cfg.autoReplyScope))
            AutoReplyEngine.onBurst(svc, cfg, deferred, r.chatName, r.isGroup)
        else if (deferred != null)
            AutoReplyEngine.onNewMessage(svc, cfg, incomingText, r.chatName, r.isGroup,
                sameUnreadBatch = true, occurrenceId = occurrenceId,
                burst = deferred.takeIf { r.isGroup == true && it.texts.size == 1 && it.senders.lastOrNull() != null },
                sender = deferred.senders.lastOrNull() ?: GroupSpeakerPolicy.resolveIncoming(incomingText, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight))
        else if (observed != null && observed.texts.size > 1 && UnreadMessageSelector.batchReadable(r.isGroup, cfg.autoReplyScope))
            AutoReplyEngine.onBurst(svc, cfg, observed, r.chatName, r.isGroup)
        else AutoReplyEngine.onNewMessage(svc, cfg, incomingText, r.chatName, r.isGroup,
            sender = GroupSpeakerPolicy.resolveIncoming(incomingText, r.isGroup, r.visibleBubbles, r.screenWidth, r.screenHeight))
        if (svc.isReplyPending() || AutoReplyEngine.isAiPending()) {
            waitSendBeforeLeaving = true
            replyHandoff.reset()
        }
    }

    private fun processUnreadBatch(
        svc: QQAccessibilityService, cfg: AppConfig, chatName: String, isGroup: Boolean?, now: Long,
        listMentionEvidence: Boolean = false
    ) {
        val scopeVerdict = ReplyScopePolicy.scopeVerdict(cfg.autoReplyScope, isGroup, chatName, cfg.neverSkip)
        if (scopeVerdict != null) {
            HistoryLog.add("自动回复：停止未读队列（${scopeVerdict.reason}）")
            unreadBatch.clear()
            unreadBatchMentionEvidence = false
        }
        val burst = unreadBurst?.takeIf { unreadBatch.isNotEmpty() }
        val replied = burst != null && ReplyWatermark.hasReplied(chatName, burst.latest, burst.occurrenceIds.last())
        if (burst != null && !replied && unreadBatchAttempts < 2) {
            if (unreadBatchSent && now - lastReplyAt < 2000L) return
            if (AutoReplyEngine.incomingReplyWaitMs(cfg, chatName, isGroup, now) > 0L) return
            lastReplyAt = now; activeIncomingText = burst.latest
            unreadBatchAttempts++
            HistoryLog.add("自动回复·合并未读：${burst.texts.size} 条作为一次发言，只请求一次主回复；尝试=$unreadBatchAttempts")
            AutoReplyEngine.onBurst(svc, cfg, burst, chatName, isGroup, listMentionEvidence)
            if (svc.isReplyPending() || AutoReplyEngine.isAiPending()) {
                unreadBatchAnyReply = true
                unreadBatchSent = true
                return
            }
        }
        if (burst != null && !replied && unreadBatchSent) HistoryLog.add("自动回复：未读合并发送未确认成功，不写已回复水位线；本次不再重试")
        unreadBatch.clear()
        unreadBurst = null
        if (!unreadBatchAnyReply) markChatNoReplyCooldown(chatName, isGroup, now,
            listMentionEvidence || GroupReplyRuntime.mentionsMe(cfg, chatName, burst?.latest.orEmpty()))
        unreadBatchChat = ""
        unreadBatchSent = false
        unreadBatchAnyReply = false
        unreadBatchMentionEvidence = false
        waitSendBeforeLeaving = true
        noteChatIdle(svc, now, chatName, isGroup)
    }

    /** 对刚处理过的会话重建快照，保留其他会话用来识别新预览。 */
    private fun rebaselineAfterReply() {
        listFirstRowAt = 0L
        listState.forget(lastOpenedKey)
        rowRetry.clear()
        retryRowKey = ""
        noCandidateBackoffUntil = 0L
        pendingScrollViewportKey = ""
        scrollBoundary.reset()
    }

    /** 时间、菜单和装饰变化不算新来信；有正文预览时只对比正文。 */

    /** An empty page is not a boundary until both scroll directions failed to move it. */
    private fun noteNoCandidate(now: Long): Boolean {
        if (now < noCandidateBackoffUntil) return true
        noCandidateBackoffUntil = 0L
        if (stalledScrollDirections.size < 2) return false
        stalledScrollDirections.clear()
        noCandidateBackoffUntil = now + NO_CANDIDATE_BACKOFF_MS
        HistoryLog.add("自动回复：列表正反都滚不动，暂停翻页 ${NO_CANDIDATE_BACKOFF_MS / 1000} 秒；仍会检查新消息（范围=$scopeCache）")
        return true
    }

    /**
     * 记录"停在聊天页但没新消息"的时长，超时就强制回列表。
     * 没有这一步时，只要返回列表那步没生效，整个挂机就会永久停在当前会话里不动
     * （日志表现就是"一直在看同一个会话"，之后再无任何进展）。
     */
    /**
     * 自己刚发的气泡有时会被页面解析成“非正文节点”并带上前缀；识别自己时剥掉前缀再比对，
     * 避免把自己的消息当新来信反复扫描、反复触发冷却，最后永远离不开聊天页。
     */
    private fun isSelfText(svc: QQAccessibilityService, chatName: String, text: String): Boolean {
        if (svc.isRecentAssistantMessage(text, chatName) || text == svc.lastWrittenText()) return true
        val body = text.removePrefix(MessageDescriptionParser.NON_MESSAGE_PREFIX)
        return body != text && body.isNotBlank() &&
            (svc.isRecentAssistantMessage(body, chatName) || body == svc.lastWrittenText())
    }

    /**
     * 发送真正结束（AI 生成 + 写输入框 + 点击发送都不忙）后固定等 POST_SEND_HOLD_MS 就回列表。
     * 在聊天页每个处理入口都先调用它：之前只有走到 noteChatIdle 才会检查，
     * 冷却分支 / 非正文节点 / busy 分支提前 return 时永远走不到，挂机就会一直停在聊天页。
     */
    // COMMON-BEGIN: monitor.sent-click
    fun onReplyClicked(chatName: String, now: Long) {
        if (waitSendBeforeLeaving && sameReplyTarget(chatName, lastOpenedName)) postSendGate.onSent(now)
    }
    // COMMON-END: monitor.sent-click

    private fun maybeLeaveAfterSend(svc: QQAccessibilityService, now: Long): Boolean {
        if (!waitSendBeforeLeaving) return false
        // 群选信/生成只是 AI 在忙，不代表真的发出了消息；这段期间先不启动“发完离场”计时，
        // 否则模型选旁听时会带着刚观察到的待回复消息提前离开，列表又已读掉，后面就一条都不回。
        if (AutoReplyEngine.isAiPending()) return false
        // QQ has marked observed turns read. Keep them here until processed.
        val pendingIncoming = listOf(true, false, null).any {
            deferredIncoming.hasBatch(lastOpenedName, it, now)
        } || unreadBatch.isNotEmpty() || QqPendingMessages.matches(lastOpenedName)
        if (!postSendGate.ready(svc.isReplyPending(), now, POST_SEND_HOLD_MS, pendingIncoming)) return false
        postSendGate.reset()
        waitSendBeforeLeaving = false
        replyHandoff.reset()
        chatIdleSince = 0L
        HistoryLog.add("自动回复：发完了，等 ${POST_SEND_HOLD_MS} 毫秒就回列表；已观察的新来信处理完成")
        backToList(svc)
        return true
    }

    private fun noteChatIdle(svc: QQAccessibilityService, now: Long, chatName: String, isGroup: Boolean?) {
        // 刚点入会话并决定回复：等发送真正结束再回列表。
        // 发送（含人为延迟）是异步的，提前回去会把输入框一起带走，回复就丢了。
        if (waitSendBeforeLeaving) {
            val busy = svc.isReplyPending() || AutoReplyEngine.isAiPending()
            if (maybeLeaveAfterSend(svc, now)) return
            if (busy || postSendGate.hasSent) return
            if (!replyHandoff.canLeave(false,
                    deferredIncoming.hasBatch(chatName, isGroup, now) || QqPendingMessages.matches(chatName),
                    now)) return
            waitSendBeforeLeaving = false
            replyHandoff.reset()
            chatIdleSince = 0L
            backToList(svc)
            return
        }
        if (svc.isReplyPending() || AutoReplyEngine.isAiPending()) {
            chatIdleSince = now
            return
        }
        if (chatIdleSince == 0L) chatIdleSince = now
        if (now - chatIdleSince >= CHAT_IDLE_NAV_MS) {
            // 刚决定要回复就别抢着离开：BACK 会正好落在输入/发送过程中，把这次回复打断
            if (now - lastReplyAt < BACK_GUARD_MS) {
                chatIdleSince = now
                return
            }
            chatIdleSince = 0L
            HistoryLog.add("自动回复：在这个聊天页待了 ${CHAT_IDLE_NAV_MS / 1000} 秒也没新消息，强制回消息列表")
            backToList(svc)
        }
    }

    private fun hasUsableRowBounds(svc: QQAccessibilityService, row: AccessibilityNodeInfo): Boolean {
        val r = Rect().also { row.getBoundsInScreen(it) }
        return RowAnalyzer.hasUsableClickArea(r.left, r.top, r.right, r.bottom,
            svc.resources.displayMetrics.widthPixels, svc.screenHeightPx(),
            (48 * svc.resources.displayMetrics.density).toInt())
    }

    /** 优先采集列表容器内的可见行，容器不可用时按可点击区域补查。 */
    private fun collectConversationRows(svc: QQAccessibilityService, root: AccessibilityNodeInfo): List<ListRow>? {
        lastSkippedJunkRows = 0
        lastSkippedNoReplyRows = 0
        lastSkippedChannelRows = 0
        val rows = mutableListOf<ListRow>()
        rawListViewportKey = ""
        val anchors = mutableListOf<String>()
        val container = findListNode(root)
        if (container != null) {
            try {
                for (i in 0 until container.childCount) {
                    val row = container.getChild(i) ?: continue
                    if (!hasUsableRowBounds(svc, row)) {
                        row.recycle()
                        continue
                    }
                    val (texts, descs) = collectRowParts(row)
                    val built = buildRow(texts, descs, row, anchors)
                    if (built == null) row.recycle() else rows.add(built)
                }
            } finally {
                rawListViewportKey = anchors.joinToString("\u0001")
                container.recycle()
            }
        }
        if (rows.isNotEmpty()) return rows

        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(root)
        var visited = 0
        try {
            while (q.isNotEmpty() && visited < 400) {
                val n = q.removeFirst()
                visited++
                var kept = false
                try {
                    if (n.isClickable && hasUsableRowBounds(svc, n)) {
                        val r = Rect()
                        n.getBoundsInScreen(r)
                        val (texts, descs) = collectRowParts(n)
                        if (texts.size + descs.size >= 2 && r.height() in 80..400) {
                            buildRow(texts, descs, n)?.let { rows.add(it); kept = true }
                            continue // 命中的行不再往下钻，免得把行内按钮也当成一行
                        }
                    }
                    for (i in 0 until n.childCount) {
                        n.getChild(i)?.let { q.addLast(it) }
                    }
                } finally {
                    if (!kept && n !== root) n.recycle()
                }
            }
        } finally {
            while (q.isNotEmpty()) q.removeFirst().let { if (it !== root) it.recycle() }
        }
        return rows.ifEmpty { null }
    }

    /**
     * 由"行内全部文字"构造一行：把 QQ 预置的长按菜单项（置顶/标为已读/删除…）从内容里剔除，
     * 否则每一行的 text 都长成「置顶|标为已读|删除|真正的内容」，后果是：
     *  ① 用 contains("标为已读") 判未读时**每一行都成立**，永远只点第 1 行；
     *  ② 快照比对/拉黑 key 全被菜单文字污染，行与行的差异被淹没。
     */
    private fun buildRow(
        texts: List<String>, descs: List<String>, node: AccessibilityNodeInfo,
        anchors: MutableList<String>? = null
    ): ListRow? {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        val analysis = RowAnalyzer.analyze(RowAnalyzer.Input(
            texts, descs, node.className?.toString(), node.viewIdResourceName, bounds.toShortString()
        ))
        val parsed = analysis.row ?: return null
        if (anchors != null && anchors.size < 3) anchors.add("${parsed.name}@${bounds.top / 16}")
        // 搜索栏等单字段节点可以做视口锚点，点击候选仍要求会话名及预览/时间。
        if (texts.size + descs.size < 2) return null
        val content = texts.filterNot(RowAnalyzer::isMenuText)
        // 优先用 contentDescription 里的会话名 + 未读数：实测真实会话行的文本节点是空的，
        // 名字和未读数都在 desc 里（`阿宁, ,3条未读,预览`）。只看 text 会把"消息预览"误当会话名。
        val bestName = parsed.name
        val unread = parsed.unreadCount
        val name = parsed.name
        // 【行的身份文本：以 contentDescription 为准】
        // 实测表明行的可见文字在部分行上完全不可信：
        // 真实未读会话的 text 竟然是「折叠频道」。而 desc 是完整可靠的：
        //   `名字, ,N条未读,预览,时间,消息`
        // text 是"整行文本快照比对"（未读信号失效时的兜底）和"本次挂机内跳过某行"的 key，
        // 用不可信的文字当 key 的后果：① 一堆不同会话的 key 全等于「折叠频道」→ 比对失效；
        // ② 跳过一行等于跳过所有同 key 的行。所以这里优先取 desc。
        val text = parsed.identityText
        val preview = parsed.preview
        val mentionEvidence = MentionDetector.listEvidence(preview, content).take(600)
        val hasUnreadMention = mentionEvidence.startsWith("[有人@我]")
        if (MessageDescriptionParser.isAutomaticReceipt(preview) &&
            !hasUnreadMention &&
            QqPendingMessages.peekTexts(name).none { !MessageDescriptionParser.isAutomaticReceipt(it) }) {
            lastSkippedNoReplyRows++
            return null
        }
        // 结构已被 RowAnalyzer 确认时提前跳过；普通预览里出现“频道”不构成过滤证据。
        val channelEntryReason = parsed.channelVerdict
        if (channelEntryReason != null && !ReplyScopePolicy.isNeverSkipped(name, whiteListCache)) {
            lastSkippedChannelRows++
            noteChannelSkip(name, channelEntryReason)
            return null
        }
        // 【行名自检】desc 里取不到会话名时，把 desc 原文导出来。
        // 名字取不到会直接影响「手动名单 / 自动记忆 / 白名单」的匹配（匹配靠名字），所以这行日志价值很高。
        // 实测出现过 name 退化成菜单项「标为未读」、或退化成消息预览的情况。
        val nameUsable = parsed.nameFromDescription && !RowAnalyzer.isMenuText(bestName)
        if (!nameUsable && loggedNoNameRows.add(name.take(24) + content.joinToString("|").take(16))) {
            HistoryLog.add(
                "自动回复·检查这一行的名字（没读到会话名）：可见文字=\"${content.joinToString("|").take(40)}\" " +
                    "name=\"${bestName.take(20)}\" desc=${descs.firstOrNull()?.take(60)}"
            )
        }
        // 垃圾行（腾讯新闻 / 游戏中心等明确的非会话入口）：整行丢弃，既不参与未读判断也不参与快照比对
        val junkReason = analysis.rejection?.reason
        if (junkReason != null && !ReplyScopePolicy.isNeverSkipped(name, whiteListCache)) {
            lastSkippedJunkRows++
            noteSkip(name, junkReason)
            if (loggedJunkKeys.add(name)) {
                HistoryLog.add("自动回复：已过滤掉不是聊天的那一项「${name.take(24)}」（$junkReason）")
            }
            return null
        }
        val knownGroup = manualVerdict(name) ?: rememberedVerdict(name)
        if (knownGroup == true && unread == 1 && GroupAutomationPolicy.bot(GroupSpeakerPolicy.preview(preview)?.sender)) {
            if (GroupReplyRuntime.skipDiagnostics.shouldLog(name, "group_bot", System.currentTimeMillis()))
                HistoryLog.add("AI 群过滤[$name]：群机器人昵称匹配，不加入单条未读待办")
            return null
        }
        val nonTextReason = MessageDescriptionParser.nonTextPreviewReason(preview)
    // COMMON-BEGIN: monitor.group-preview-filter
        val mediaMention = MentionDetector.hasEvidence(mentionEvidence, myNicknameCache) || mentionEvidence.contains('@') ||
            pendingGroupMentions.ready(name, System.currentTimeMillis()) != null ||
            QqPendingMessages.peekTexts(name).any { MessageDescriptionParser.pureMediaPreview(it) == null || it.contains('@') }
        // Multiple unread bubbles can be text followed by a picture; the preview
        // alone cannot establish that the entire unread interval is media-only.
        val probeUnreadText = unread > 1 && UnreadMessageSelector.trailingMedia(preview) &&
            ReplyModePolicy.usesAi(replyModeCache)
        if (probeUnreadText && knownGroup == true &&
            GroupReplyRuntime.skipDiagnostics.shouldLog(name, "list_media_probe", System.currentTimeMillis()))
            HistoryLog.debug("媒体预览核验[$name]：未读=$unread，保留候选并核对未读文字")
        if (!probeUnreadText && MessageDescriptionParser.skipPureGroupMedia(preview, knownGroup,
                mediaMention, replyModeCache == ReplyModePolicy.AI_ONLY)) {
            lastSkippedNoReplyRows++
            noteSkip(name, "纯 AI 群媒体占位，等待文字或 @")
            if (GroupReplyRuntime.skipDiagnostics.shouldLog(name, "list_media_only", System.currentTimeMillis()))
                HistoryLog.add("自动回复：群「${name.take(24)}」纯媒体预览（已识别未读数=$unread），等待文字或 @；不进入会话、不请求 AI")
            return null
        }
        val previewSkipReason = nonTextReason.takeUnless { probeUnreadText ||
            (knownGroup == true && ReplyModePolicy.usesAi(replyModeCache) && MessageDescriptionParser.hasTextAfterImageOrSticker(preview)) }
            ?: MessageDescriptionParser.robotCommandReason(preview, knownGroup)
            ?: descs.asSequence().mapNotNull { desc ->
                MessageDescriptionParser.robotCommandReasonFromDescription(desc, knownGroup)
            }.firstOrNull()
    // COMMON-END: monitor.group-preview-filter
        val allowNonTextPrivate = MessageDescriptionParser.mediaPreview(preview) == MessageDescriptionParser.MediaPreview.IMAGE &&
            replyToNonTextPrivateCache &&
            scopeCache != AppConfig.SCOPE_GROUP &&
            (manualVerdict(name) == false || rememberedVerdict(name) == false)
        // QQ may omit the numeric unread count while still exposing the explicit
        // @ marker; the marker itself is enough to keep this row for正文复核.
        val groupWhitelistException = knownGroup == true &&
            (replyModeCache >= 2 || replyRulesInGroupModeCache >= 1) &&
            AiGroupGate().matchEntry(name, aiGroupWhitelistCache) != null
        val unsupportedMedia = MessageDescriptionParser.mediaPreview(preview) == MessageDescriptionParser.MediaPreview.OTHER
        if (unsupportedMedia || (previewSkipReason != null && !ReplyScopePolicy.isNeverSkipped(name, whiteListCache) &&
            !allowNonTextPrivate &&
            !(replyToStickersCache && MessageDescriptionParser.mediaPreview(preview) == MessageDescriptionParser.MediaPreview.STICKER) &&
            !hasUnreadMention && !groupWhitelistException)) {
            lastSkippedNoReplyRows++
            noteSkip(name, previewSkipReason ?: "暂不处理文件、语音或视频")
            if (loggedJunkKeys.add("preview:$name:$preview")) {
                HistoryLog.add("自动回复：跳过列表里不用回复的聊天「${name.take(24)}」（$previewSkipReason）")
            }
            return null
        }
        val hasMarkRead = parsed.hasMarkRead
        // 「消息免打扰」：文字和 contentDescription 都要查（免打扰图标的描述可能只在 desc 里）。
        // 注意判据是菜单的动作方向，而不是文字里有没有「免打扰」。
        val muteLabel = parsed.muteLabel
        val hasMute = parsed.hasMute
        return ListRow(
            name = name.take(40),
            text = text,
            hasMarkRead = hasMarkRead,
            // 角标要额外遍历一遍子树：只在「标为已读」确实没有区分度时才去算它，省掉一半开销
            hasBadge = unread > 0 || (if (markReadSignalUseful) false else rowHasUnreadBadge(node)),
            unreadCount = unread,
            preview = preview,
            mentionEvidenceText = mentionEvidence,
            previewSkipReason = previewSkipReason,
            hasMute = hasMute,
            muteLabel = muteLabel,
            channelEntryReason = channelEntryReason,
            node = node,
            clickSnapshot = ConversationRowGuard.Snapshot(name, preview, unread,
                bounds.left, bounds.top, bounds.right, bounds.bottom)
        )
    }

    /**
     * 按「回复范围」判断这一行是不是**根本不用进去**：返回原因（非 null = 直接跳过、不点进去），null = 需要处理。
     *
     * 【这是"群聊太多时总也轮不到私聊"的解法】
     * 旧逻辑：不管什么会话，只要未读就点进去 → 等渲染 → 判定类型 → 发现是群聊 → 退出来。
     * 实测一次进出约 2~3 秒，7 个群就是 21 秒纯浪费；群多、私聊排在下面时，一个轮询周期全靠这些白跑填满。
     * 现在：**手动名单 / 自动记忆里已经知道它是群聊**，而当前是「仅私聊模式」→ 连点都不点，直接跳过。
     * 自动记忆需要可靠证据且在 14 天有效期内，旧记忆或过期条目重新进页核实。
     *
     * 只信名单与记忆，**绝不用启发式猜**：猜错 = 私聊被跳过 = 静默不回，代价太大。
     * 类型未知的行照旧进去判定（判完就记住了）。
     */
    private fun scopeSkipReason(name: String): Verdict? {
        val scope = scopeCache
        if (scope == AppConfig.SCOPE_ALL || name.isBlank()) return null
        // 【白名单优先级最高】用户明确说过"这个会话永远不要跳过" → 立刻放行。
        // 这是判据判错时的后门：判错 = 沉默，是最难受的失败方式，所以必须有一个
        // "不管自动判定说什么、都能强制回它"的开关。
        if (ReplyScopePolicy.isNeverSkipped(name, whiteListCache)) return null
        val isGroup = manualVerdict(name) ?: rememberedVerdict(name) ?: return null
        return RowAnalyzer.scopeSkipReason(scope, name, isGroup, whiteListCache)
    }

    /**
     * Single source of truth for why a list row is not a normal candidate.
     * The same ordering is used by fast-scan, candidate selection, and diagnostics;
     * otherwise the log can report a row as available while the picker rejects it.
     */
    private fun rejectReason(row: ListRow, now: Long): String? {
        if (groupPolicySkipReason(row) != null) return "群策略"
        if (now < (mutedChatsUntil[row.name] ?: 0L)) return "禁言"
        val structural = RowEligibility.Input(
            row.name, row.name in badRows, row.channelEntryReason, scopeSkipReason(row.name),
            ReplyScopePolicy.isNeverSkipped(row.name, whiteListCache))
        // Kotlin 会先求值全部实参。被过滤的频道不能顺便修改同名聊天的冷却。
        return RowEligibility.rejectReason(structural) ?: if (rowOpenCooling(row, now)) "冷却" else null
    }

    /**
     * 列表阶段跳过确定不会回复的群，避免“点进群页→判定白名单不命中→再返回”占满一轮。
     * 只使用手动名单或有可靠证据的类型记忆；未知类型必须进页确认，避免误跳过私聊。
     */
    // COMMON-BEGIN: monitor.group-list-filter
    private fun groupPolicySkipReason(row: ListRow): String? {
        val name = row.name
        if (name.isBlank() || (manualVerdict(name) ?: rememberedVerdict(name)) != true) return null
        return GroupReplyPolicy.listSkipReason(name, replyModeCache >= 2 && aiReadyCache, aiGroupModeCache,
            replyRulesInGroupModeCache, aiGroupWhitelistOnlyCache, aiGroupWhitelistCache, aiGroupBlacklistCache,
            MentionDetector.hasEvidence(row.mentionEvidenceText, MentionDetector.nicknameForChat(name, myNicknameCache)),
            groupListsCache.white, groupListsCache.black, ReplyModePolicy.allowsLocalReply(replyModeCache))
    }
    // COMMON-END: monitor.group-list-filter

    /** 跳过时就记一次（每个会话只记一次，免得刷屏） */
    private fun noteScopeSkip(name: String, verdict: Verdict) {
        noteSkip(name, verdict.reason)
        if (scopeSkippedNames.add(name)) {
            HistoryLog.add("自动回复：跳过「${name.take(16)}」（${verdict.reason}；可在「群聊 / 私聊名单」里改类型）")
        }
    }

    /** 频道入口与群聊类型无关，单独记录，避免用户把它误认为“仅私聊过滤”。 */
    private fun noteChannelSkip(name: String, verdict: Verdict) {
        noteSkip(name, "QQ 频道/消息聚合页：${verdict.reason}")
        if (loggedChannelKeys.add(name)) {
            HistoryLog.add("自动回复：跳过 QQ 频道/消息聚合页「${name.take(20)}」（${verdict.reason}）")
        }
    }

    private fun noteGroupPolicySkip(row: ListRow) {
        val reason = groupPolicySkipReason(row) ?: return
        val key = "group-policy:${row.name}"
        noteSkip(row.name, reason)
        if (loggedJunkKeys.add(key)) {
            HistoryLog.add("自动回复：群策略跳过「${row.name.take(24)}」（$reason；未进入会话）")
        }
    }

    /**
     * 最近的"被跳过"记录：写到 `SkipLog` 里，供设置页「跳过名单 / 白名单」展示。
     *
     * 用户的原话："在自动回复里面再新做一个三级页面，这个页面就去显示哪些消息会被跳过"。
     * 静态能从配置读出来的（类型 + 当前模式）由设置页自己算；这里补的是**运行期才知道的**部分。
     */
    private fun noteSkip(name: String, reason: String) {
        SkipLog.note(name, reason)
    }

    /**
     * 在"未读"的候选行里挑一个要处理的：**优先挑没开「消息免打扰」的那一行**。
     *
     * 依据来自用户的实际使用习惯：**群聊基本都开了免打扰，私聊基本都不开**。
     * 所以多个会话同时未读时，先回没开免打扰的 —— 这在「仅私聊模式」下尤其关键：
     * 私聊能马上被处理，而不是"按列表顺序从上往下撞运气"（群名排在前面时就会一直撞群）。
     * 未开免打扰的都处理完了，才回退到免打扰的那些（"尽量少回复"，但**不是不回**，
     * 免得某个开了免打扰的私聊被永久饿死）。
     */
    private fun pickBestUnread(
        rows: List<ListRow>,
        usable: (Int) -> Boolean,
        pred: (ListRow) -> Boolean
    ): Int = RowAnalyzer.pickBestUnread(
        rows.map { RowAnalyzer.Candidate(it.name, it.muteLabel, it.hasMute) }, scopeCache,
        usable, { i -> pred(rows[i]) }, { name -> manualVerdict(name) ?: rememberedVerdict(name) }
    )

    private data class RememberedChatType(val isGroup: Boolean, val evidence: String, val at: Long?)

    /** 列表行会截断长会话名，自动记忆匹配必须支持前缀关系。 */
    private fun rememberedEntry(name: String): RememberedChatType? {
        val key = ChatTypeMemoryPolicy.lookupKey(name, chatTypeCache.keys) ?: return null
        return RememberedChatType(chatTypeCache.getValue(key), chatTypeEvidenceCache[key].orEmpty(), chatTypeAtCache[key])
    }

    /** 只有带可靠依据的记忆才可在列表阶段直接用于范围预筛。 */
    private fun rememberedVerdict(name: String): Boolean? = rememberedEntry(name)?.let {
        if (it.evidence == "user") manualVerdict(name)
        else ChatTypeMemoryPolicy.verdict(it.isGroup, it.evidence, it.at, System.currentTimeMillis())
    }

    /** 行内是否有"未读"角标：节点的 contentDescription 含「未读」（红点本身在无障碍树里常常看不到，但描述在） */
    private fun rowHasUnreadBadge(row: AccessibilityNodeInfo): Boolean {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(row)
        var visited = 0
        while (q.isNotEmpty() && visited < 40) {
            val n = q.removeFirst()
            visited++
            if (n.contentDescription?.toString()?.contains("未读") == true) return true
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { q.addLast(it) }
            }
        }
        return false
    }

    /** 找最像「会话列表」的容器（子项最多的 RecyclerView / ListView / GridView） */
    private fun findListNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(root)
        var best: AccessibilityNodeInfo? = null
        var bestCount = 0
        var visited = 0
        try {
            while (q.isNotEmpty() && visited < 400) {
                val n = q.removeFirst()
                visited++
                try {
                    val cls = n.className?.toString().orEmpty()
                    val isList = cls.contains("RecyclerView") || cls.contains("ListView") || cls.contains("GridView")
                    val area = Rect().also { n.getBoundsInScreen(it) }
                    // QQ 可能还保留不可见的表情 GridView；不能把它当成会话列表。
                    val conversationList = n.viewIdResourceName?.endsWith("/oaz") == true
                    val score = n.childCount + if (conversationList) 10_000 else if (cls.contains("GridView")) 0 else 1000
                    if (isList && n.isVisibleToUser && n.childCount > 0 && area.height() > 300 && score > bestCount) {
                        best?.recycle()
                        // The returned node is always owned by the caller, even if root is a list.
                        best = AccessibilityNodeInfo.obtain(n)
                        bestCount = score
                        // 找到实际列表后不再遍历每个会话的全部消息/菜单子树。
                        if (conversationList) continue
                    }
                    for (i in 0 until n.childCount) {
                        n.getChild(i)?.let { q.addLast(it) }
                    }
                } finally {
                    if (n !== root) n.recycle()
                }
            }
        } finally {
            while (q.isNotEmpty()) q.removeFirst().let { if (it !== root) it.recycle() }
        }
        return best
    }

    /** 集合元数据必须证明所有行都已完整显示；缺失时交给真实手势确认边界。 */
    private fun listFitsViewport(
        svc: QQAccessibilityService, root: AccessibilityNodeInfo, list: AccessibilityNodeInfo
    ): Boolean {
        val total = list.collectionInfo?.rowCount ?: return false
        if (total !in 1..80 || list.childCount != total) return false
        val area = Rect().also { list.getBoundsInScreen(it) }
        val window = Rect().also { root.getBoundsInScreen(it) }
        val top = maxOf(0, window.top, area.top)
        val bottom = minOf(svc.screenHeightPx(), window.bottom, area.bottom)
        val items = mutableListOf<ListScrollPolicy.Item>()
        for (i in 0 until list.childCount) {
            val child = list.getChild(i) ?: return false
            try {
                if (!child.isVisibleToUser) return false
                val bounds = Rect().also { child.getBoundsInScreen(it) }
                items.add(ListScrollPolicy.Item(child.collectionItemInfo?.rowIndex ?: i, bounds.top, bounds.bottom))
            } finally {
                child.recycle()
            }
        }
        return ListScrollPolicy.fitsViewport(total, items, top, bottom)
    }

    /** Stable names and positions from unfiltered rows; changing previews cannot fake a scroll. */
    private fun listViewportKey(rows: List<ListRow>): String {
        // 与行采集共用快照，避免每秒为比较三个锚点再完整遍历一次 QQ。
        if (rawListViewportKey.isNotBlank()) return rawListViewportKey
        return rows.take(3).joinToString("\u0001") {
            val bounds = Rect().also { rect -> it.node.getBoundsInScreen(rect) }
            "${it.name}@${bounds.top / 16}"
        }
    }

    private fun observeListProgress(viewportKey: String, now: Long) {
        if (viewportKey.isBlank() && pendingScrollViewportKey.isBlank()) return
        val outcome = if (pendingScrollViewportKey.isNotBlank()) scrollBoundary.observe(
            pendingScrollViewportKey, viewportKey, pendingScrollAt, now,
            pendingScrollForward, pendingScrollGesture, pendingTopJump
        ) else null
        if (outcome == ListScrollPolicy.Outcome.WAIT) return
        if (outcome == ListScrollPolicy.Outcome.MOVED && pendingScrollForward && !pendingTopJump) {
            listScanSchedule.movedDown()
        }
        if (outcome == ListScrollPolicy.Outcome.UNOBSERVABLE) {
            pendingScrollViewportKey = ""
            scrollBoundary.reset()
            HistoryLog.debug("自动回复：滚动后的列表锚点暂不可读，已结束等待，继续检查当前页")
            return
        }
        if (viewportKey != lastListViewportKey) {
            val previous = lastListViewportKey
            lastListViewportKey = viewportKey
            lastListProgressAt = now
            stalledListSince = 0L
            stalledScrollDirections.clear()
            scrollBoundary.reset()
            forceGestureScroll = false
            noCandidateBackoffUntil = 0L
            idleListViewport.reset()
            if (previous.isNotBlank() && pendingScrollViewportKey.isNotBlank()) {
                HistoryLog.debug("自动回复：列表翻页了（位置变了）")
            }
        } else if (pendingScrollViewportKey == viewportKey) {
            forceGestureScroll = true
            when (outcome) {
                ListScrollPolicy.Outcome.BOTTOM -> {
                    stalledListSince = 0L
                    stalledScrollDirections.clear()
                    idleListViewport.boundary(viewportKey, true, now)
                    listScanSchedule.requestTop()
                    listScrollForward = false
                    scrollBoundaryHoldUntil = now + 500L
                    HistoryLog.add("自动回复：已到列表底部，下一轮检查上方；正常边界不触发重新导航")
                }
                ListScrollPolicy.Outcome.REVERSE -> {
                    val singlePage = idleListViewport.boundary(viewportKey, false, now)
                    scrollBoundaryHoldUntil = now + 500L
                    finishTopSweep(now)
                    HistoryLog.add(if (singlePage) "自动回复：同一屏已确认上下边界，会话列表无需翻页；继续检查新消息，60 秒后复查长度"
                        else "自动回复：已到列表顶部；暂缓翻页 ${TOP_SWEEP_INTERVAL_MS / 1000} 秒，继续检查新消息")
                }
                ListScrollPolicy.Outcome.TOP_ACTION_FAILED -> {
                    topSweepDisabledUntil = now + TOP_SWEEP_RETRY_MS
                    listScanSchedule.requestTop()
                    listScrollForward = false
                    HistoryLog.add("自动回复：回顶动作没有改变位置，改用向上真实滑动")
                }
                else -> Unit // 无障碍动作没移动，下一次用一个真实手势确认。
            }
        }
        pendingScrollViewportKey = ""
    }

    private fun finishTopSweep(now: Long) {
        listScanSchedule.reachedTop(now)
        listScrollForward = true
        forceGestureScroll = false
        stalledListSince = 0L
        stalledScrollDirections.clear()
        scrollBoundary.reset()
        noCandidateBackoffUntil = now + TOP_SWEEP_INTERVAL_MS
    }

    private fun rememberScroll(viewportKey: String, now: Long, forward: Boolean, gesture: Boolean, toTop: Boolean = false) {
        pendingScrollViewportKey = viewportKey
        pendingScrollAt = now
        pendingScrollForward = forward
        pendingScrollGesture = gesture
        pendingTopJump = toTop
    }

    /** Recover only after attempted scrolling stopped making progress, not merely because no chat replied. */
    private fun recoverStalledList(
        svc: QQAccessibilityService,
        now: Long
    ): Boolean {
        val bothDirectionsFailed = stalledScrollDirections.size >= 2
        if (stalledListSince == 0L || (!bothDirectionsFailed && now - stalledListSince < LIST_STALL_RECOVERY_MS) ||
            svc.isUserTakeoverActive() ||
                (lastStallRecoveryAt > 0L && now - lastStallRecoveryAt < 45_000L)) return false
        val stalledForSec = if (stalledListSince > 0L) (now - stalledListSince) / 1000 else 0L
        val noProgressForSec = if (lastListProgressAt > 0L) (now - lastListProgressAt) / 1000 else stalledForSec
        HistoryLog.add(
            "自动运行卡住，自动恢复：${if (bothDirectionsFailed) "正反方向都滚不动" else "已经 ${stalledForSec} 秒没进展（列表 ${noProgressForSec} 秒没动）"}，" +
                "当前翻页方向=${if (listScrollForward) "向下" else "向上"}；" +
                "已经失败的方向=${stalledScrollDirections.joinToString("、") { if (it) "向下" else "向上" }}，准备重新定位消息列表"
        )
        lastStallRecoveryAt = now
        pendingScrollViewportKey = ""
        lastListProgressAt = now
        stalledListSince = 0L
        stalledScrollDirections.clear()
        forceGestureScroll = true
        listScrollForward = false
        listScanSchedule.requestTop()
        scrollBoundary.reset()
        listBaselineReady = false
        listPending = null
        listStableCount = 0
        listState.clearBaseline()
        rebaselineAfterReply()
        // 先点底部“消息”重新定位列表并等待 QQ 自己刷新；旧逻辑在这里立刻
        // 对旧节点连续回顶，动作经常落在过期列表上，反而把状态机推入死循环。
        svc.navigateToMessageList(reselectMessageTab = true)
        HistoryLog.add("自动运行卡住，自动恢复：先点底部「消息」重新定位，下一轮再判断列表位置")
        AchievementTracker.recordSelfHeal(svc, svc.appConfig())
        return true
    }

    /** 在消息列表中翻页，寻找当前视口之外的未读会话。 */
    private fun scrollConversationList(
        svc: QQAccessibilityService,
        root: AccessibilityNodeInfo,
        now: Long,
        viewportKey: String,
        pageSummary: String,
        localCandidates: Boolean = true
    ): Boolean {
        if (svc.isUserTakeoverActive()) return false
        if (listScanSchedule.startupScrollSettling(now)) return false
        if (idleListViewport.pausesScrolling(viewportKey, now)) return false
        if (pendingScrollViewportKey.isNotBlank()) return false
        if (now < scrollBoundaryHoldUntil) return false
        if (now - lastListScrollAt < LIST_SCROLL_COOLDOWN_MS) return false
        val firstSummaryName = viewportKey.substringBefore('\u0001').substringBeforeLast('@').trim()
            .ifBlank { pageSummary.substringBefore(" /").trim() }
        val atTop = firstSummaryName == "搜索"
        val recentPendingOutside = QqPendingMessages.titles().any {
            !pageSummary.contains(it) && QqPendingMessages.isNewerThan(it, now - 5000L)
        }
        val scanAction = listScanSchedule.next(now, atTop, recentPendingOutside, localCandidates)
        if (scanAction == ConversationScanSchedule.Action.WATCH_TOP) return false
        lastListScrollAt = now
        val list = findListNode(root)
        if (list != null && listFitsViewport(svc, root, list)) {
            list.recycle()
            idleListViewport.hold(viewportKey, now)
            finishTopSweep(now)
            HistoryLog.add("自动回复：当前全部会话均在一屏内，停止翻页并继续检查新消息")
            return false
        }
        if (scanAction == ConversationScanSchedule.Action.RETURN_TOP) {
            listScrollForward = false
            // 60 秒禁用的是“不支持的直接回顶动作”，不能禁用向上返回。
            if (now >= topSweepDisabledUntil && !forceGestureScroll) {
                val args = android.os.Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_ROW_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_COLUMN_INT, 0)
                }
                val jumped = list?.let {
                    if (svc.isUserTakeoverActive()) return@let false
                    svc.markSelfAction()
                    runCatching { it.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_TO_POSITION.id, args) }
                        .getOrDefault(false)
                } == true
                if (jumped) {
                    list?.recycle()
                    rememberScroll(viewportKey, now, forward = false, gesture = false, toTop = true)
                    HistoryLog.add("自动回复：短程检查结束，回到顶部优先看活跃会话")
                    return true
                }
                topSweepDisabledUntil = now + TOP_SWEEP_RETRY_MS
                forceGestureScroll = true
                HistoryLog.add("自动回复：QQ 不支持直接回顶，继续向上滑动返回；不再向下扫冷会话")
            }
        } else {
            listScrollForward = true
        }
        val forward = listScrollForward
        val tryNodeAction = !forceGestureScroll
        val bounds = Rect().also { root.getBoundsInScreen(it) }
        var listBounds: Rect? = null
        var nodeActionOk = false
        if (list != null) {
            listBounds = Rect().also { list.getBoundsInScreen(it) }
            val action = if (forward)
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (tryNodeAction) {
                // 接管可能在扫描节点后、真正执行动作前才发生；此时保留节点回收路径，
                // 但不要再把滚动动作发给 QQ。
                if (!svc.isUserTakeoverActive()) {
                    svc.markSelfAction()
                    nodeActionOk = runCatching { list.performAction(action) }.getOrDefault(false)
                }
            }
            list.recycle()
        }
        // 每轮最多发出一种滚动动作；下一轮页面仍未变化才改用真实手势。
        if (nodeActionOk) {
            rememberScroll(viewportKey, now, forward, gesture = false)
            if (now - lastListScrollLogAt >= LIST_SCROLL_LOG_INTERVAL_MS) {
                lastListScrollLogAt = now
                HistoryLog.add(
                    "自动回复：已发出列表滚动动作（无障碍${if (forward) "向下" else "向上"}），" +
                        "等待下一次心跳确认位置变化"
                )
            }
            return true
        }

        // QQ 部分版本找到的列表节点不实现 ACTION_SCROLL_*，或只返回 false。
        // 用真实滑动兜底，坐标优先取列表容器，找不到时取窗口中间的安全区域。
        val area = listBounds?.takeIf { it.width() > 200 && it.height() > 300 } ?: bounds
        // A full-window fallback can include QQ's title and tabs; keep the gesture in the central lane.
        val screenHeight = svc.screenHeightPx()
        val windowTop = bounds.top.coerceAtLeast(0)
        val windowBottom = bounds.bottom.coerceAtMost(screenHeight)
        val range = ListScrollPolicy.gestureRange(windowTop, windowBottom, area.top, area.bottom)
        val x = ((area.left + area.right) / 2).coerceIn(40, svc.resources.displayMetrics.widthPixels - 40)
        val gestureOk = if (range != null) {
            val top = range.top
            val bottom = range.bottom
            val startY = if (forward) bottom else top
            val endY = if (forward) top else bottom
            HistoryLog.add(
                "自动回复：滑动位置 区域=${area.top}..${area.bottom} 屏幕高=$screenHeight " +
                    "x=$x 起点=$startY 终点=$endY"
            )
            val ok = svc.swipeList(x, startY, x, endY, "会话列表${if (forward) "向下" else "向上"}翻页")
            // This root snapshot predates the asynchronous gesture. The next
            // heartbeat compares fresh viewport anchors and is the only place
            // that can confirm whether the list actually moved.
            HistoryLog.add(
                "自动回复：列表模拟滑动动作${if (ok) "已发出" else "失败"}" +
                    "（${if (forward) "向下" else "向上"}），等待下一次心跳确认位置变化"
            )
            ok
        } else {
            false
        }
        if (gestureOk) {
            rememberScroll(viewportKey, now, forward, gesture = true)
            return true
        }

        if (now - lastListScrollLogAt >= LIST_SCROLL_LOG_INTERVAL_MS) {
            lastListScrollLogAt = now
            HistoryLog.add(
                "自动回复：列表翻页失败，换个方向" +
                    "（${if (forward) "向下" else "向上"}）；当前页=$pageSummary"
            )
        }
        // 到达边界或两种滚动方式都不接受：换方向，下一次心跳从另一端继续扫。
        listScrollForward = !forward
        stalledScrollDirections.add(forward)
        forceGestureScroll = true
        if (stalledListSince == 0L) stalledListSince = now
        return false
    }

    /** 收集一个节点子树里的全部文字（最多 40 个文本 + 40 个内容描述）
     *
     *  必须连 contentDescription 一起收：实测 QQ 真实会话行的 TextView 文本是**空的**，
     *  会话名和未读数都在 contentDescription 里，形如 `desc="阿宁, ,3条未读,‘66666"`。
     *  只看 text 会把"消息预览"误当成会话名（曾经因此把真实会话当成垃圾行永久过滤掉）。 */
    private fun collectRowParts(row: AccessibilityNodeInfo): Pair<List<String>, List<String>> {
        val texts = mutableListOf<String>()
        val descs = mutableListOf<String>()
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.addLast(row)
        var count = 0
        try {
            while (q.isNotEmpty() && count < 40) {
                val n = q.removeFirst()
                count++
                try {
                    n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { texts.add(it) }
                    n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { descs.add(it) }
                    for (i in 0 until n.childCount) {
                        n.getChild(i)?.let { q.addLast(it) }
                    }
                } finally {
                    if (n !== row) n.recycle()
                }
            }
        } finally {
            while (q.isNotEmpty()) q.removeFirst().let { if (it !== row) it.recycle() }
        }
        return texts to descs
    }

    /**
     * 导出聊天页**标题栏**（上 1/4）的节点结构。
     *
     * 目的很具体：群聊/私聊判定最可靠的信号是"群成员数"，但它是否显示在标题栏取决于 QQ 版本。
     * 这一条日志能直接回答"标题栏里到底有没有成员数"，从而决定是用它、还是改用"打开群资料页去读"的办法。
     */
    private fun chatHeaderSummary(nodes: List<ChatPageReader.Node>, width: Int, height: Int, inputBarTop: Int): String {
        // 只格式化本轮已经捕获的节点。排查信息不得再读 QQ、系统设置或重新遍历节点树。
        val limit = height / 5
        val sb = StringBuilder()
        sb.append("  页面：复用本轮快照；窗口=${width}x$height 可见元素=${nodes.count { it.visible }}/${nodes.size} 输入栏=$inputBarTop\n")
        sb.append("  标题栏（顶部 ${limit}px，类型证据只看顶部 ${height / 10}px）：\n")
        var count = 0
        for (n in nodes) {
            val r = n.bounds
            if (r.top < 0 || r.top >= limit || r.bottom <= r.top ||
                (n.text.isBlank() && n.description.isBlank())) continue
            if (++count > 40) break
            sb.append("  [${n.className.substringAfterLast('.')}#${n.resourceId.substringAfterLast('/')}] [${r.left},${r.top}][${r.right},${r.bottom}] visible=${n.visible} editable=${n.editable} clickable=${n.clickable} text=\"${n.text.take(80)}\" desc=\"${n.description.take(160)}\"\n")
        }
        return sb.toString()
    }

    /** 导出某一行的节点结构（compact）。用于"4 种点击方式都进不去会话"时把 QQ 的真实结构带进日志。
     *  这是自包含的排查手段：不需要用户再手动导出节点快照。
     */
    private fun rowSummary(row: AccessibilityNodeInfo): String {
        val rr = Rect()
        row.getBoundsInScreen(rr)
        val sb = StringBuilder("  行边界=${rr.toShortString()} clickable=${row.isClickable}\n")
        val q = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        q.addLast(row to 0)
        var count = 0
        while (q.isNotEmpty() && count < 30) {
            val (n, depth) = q.removeFirst()
            count++
            val r = Rect()
            n.getBoundsInScreen(r)
            val cls = n.className?.toString()?.substringAfterLast('.') ?: ""
            val id = n.viewIdResourceName?.substringAfterLast('/') ?: ""
            val txt = (n.text?.toString() ?: "").take(16)
            val desc = (n.contentDescription?.toString() ?: "").take(12)
            sb.append(
                "  " + "·".repeat(depth) +
                    "[$cls${if (id.isEmpty()) "" else "#$id"}] ${r.toShortString()}" +
                    " clickable=${n.isClickable} enabled=${n.isEnabled}" +
                    " text=\"$txt\" desc=\"$desc\"\n"
            )
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { q.addLast(it to (depth + 1)) }
            }
        }
        return sb.toString()
    }

    /** 导出消息列表前若干节点（compact），用于诊断未读角标到底长什么样 */
    private fun listSummary(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val q = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        q.addLast(root to 0)
        var count = 0
        while (q.isNotEmpty() && count < 60) {
            val (n, depth) = q.removeFirst()
            val r = Rect()
            n.getBoundsInScreen(r)
            val cls = n.className?.toString()?.substringAfterLast('.') ?: ""
            val id = n.viewIdResourceName?.substringAfterLast('/') ?: ""
            val txt = (n.text?.toString() ?: "").take(14)
            val desc = (n.contentDescription?.toString() ?: "").take(14)
            sb.append("  ".repeat(depth.coerceAtMost(9)))
                .append("[$cls|$id|t=$txt|d=$desc|ck=${n.isClickable}|h=${r.height()}]\n")
            count++
            if (depth < 7) {
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { q.addLast(it to (depth + 1)) }
                }
            }
        }
        return sb.toString()
    }

    /**
     * 回复完返回消息列表，等待下一条未读。
     *
     * 【重要】主路径改成"点底部「消息」标签"（纯无障碍节点点击），Shizuku 的 BACK 只做兜底。
     * 原来只用 `input keyevent 4`：一旦 Shizuku 没就绪（uid 不是 2000/0 —— 这是最常见的情况，
     * 教程里反复警告的那个状态），这条命令会直接失败，**QQ 就永远回不到消息列表**，
     * 整个挂机退化成"只回当前一个会话然后彻底不动"。改用节点点击后不再依赖 Shizuku。
     */
    private fun backToList(svc: QQAccessibilityService) {
        svc.navigateToMessageList()
        // 导航结果需下轮回读；未知页交给有界恢复，禁止默认全局 BACK。
        // 不再留下脱离会话的延迟返回线程，避免 2.5 秒后误退刚打开的下一会话。
    }
}
