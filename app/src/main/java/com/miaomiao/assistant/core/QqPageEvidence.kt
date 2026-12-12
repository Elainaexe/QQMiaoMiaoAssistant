package com.miaomiao.assistant.core

/**
 * Page and control evidence extracted from the QQ node probe. It deliberately
 * stays independent from AccessibilityNodeInfo so a probe can be reviewed and
 * tested offline before an action is allowed to touch QQ.
 */
object QqPageEvidence {
    enum class Page {
        MESSAGE_LIST, DYNAMIC_HOME, MOMENT_HOME, MOMENT_EDITOR, FORWARD_TARGETS,
        FORWARD_CONFIRM, MESSAGE_ACTION_MENU, EMOJI_PANEL, PIN_MENU, UNPIN_MENU, CHAT, PROFILE, UNKNOWN
    }

    enum class Action {
        OPEN_MOMENT_HOME, OPEN_MOMENT_EDITOR, MOMENT_INPUT, PUBLISH_MOMENT,
        MOMENT_RESULT, FORWARD_FROM_MENU, FORWARD_TARGET, FORWARD_DONE, FORWARD_SEND, FORWARD_RESULT,
        EMOJI_COLLECTION_TAB, EMOJI_ITEM, PIN, UNPIN
    }

    /** A visible label is evidence, not proof that QQ exposes ACTION_CLICK. */
    enum class Activation { SET_TEXT, ACCESSIBILITY_CLICK, TOUCH_UNVERIFIED }

    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val hasArea: Boolean get() = right > left && bottom > top
    }
    data class Node(
        val number: Int,
        val parent: Int,
        val id: String,
        val text: String,
        val description: String,
        val visible: Boolean,
        val editable: Boolean,
        val clickable: Boolean,
        val selected: Boolean,
        val bounds: Bounds?,
        val className: String = ""
    )
    data class Snapshot(val nodes: List<Node>, val packageName: String = "")
    data class Target(val action: Action, val node: Node, val confidence: String, val activation: Activation)

    private val nodePattern = Regex(
        """^#(\d+) p=(-?\d+) d=\d+ \[([^]]*)] id=(.*?) text="((?:\\.|[^"\\])*)" desc="((?:\\.|[^"\\])*)" """ +
            """visible=(true|false) editable=(true|false) clickable=(true|false) scrollable=(true|false) """ +
            """selected=(true|false) b=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"""
    )
    private val packagePattern = Regex("^QQ 节点快照 .*? 包名=([^\\r\\n]+)")
    private val forwardDonePattern = Regex("完成\\([1-9][0-9]*\\)")

    fun parse(report: String): Snapshot {
        // Never combine overlapping popup/background windows or samples into one actionable page.
        val primary = com.miaomiao.assistant.util.NodeProbePolicy.primary(report)
        val packageName = packagePattern.find(primary.removePrefix("\uFEFF"))?.groupValues?.get(1)?.trim().orEmpty()
        val nodes = primary.lineSequence().mapNotNull { line ->
            val match = nodePattern.find(line) ?: return@mapNotNull null
            val g = match.groupValues
            Node(
                number = g[1].toIntOrNull() ?: return@mapNotNull null,
                parent = g[2].toIntOrNull() ?: -1,
                id = unescape(g[4]), text = unescape(g[5]), description = unescape(g[6]),
                visible = g[7] == "true", editable = g[8] == "true", clickable = g[9] == "true",
                selected = g[11] == "true",
                bounds = Bounds(g[12].toIntOrNull() ?: return@mapNotNull null,
                    g[13].toIntOrNull() ?: return@mapNotNull null,
                    g[14].toIntOrNull() ?: return@mapNotNull null,
                    g[15].toIntOrNull() ?: return@mapNotNull null),
                className = g[3]
            )
        }.toList()
        return Snapshot(nodes, packageName)
    }

    fun page(snapshot: Snapshot): Page {
        // These IDs are verified for the supplied standard QQ build only.
        if (snapshot.packageName != "com.tencent.mobileqq") return Page.UNKNOWN
        val screen = snapshot.nodes.firstOrNull()?.bounds
        if (screen != null && QqProfilePolicy.detect(chatNodes(snapshot), screen.right, screen.bottom,
                hasChatInput = true, hasBottomNavigation = true) != null) return Page.PROFILE
        val visible = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true }
        fun hasId(id: String) = visible.any { resourceIdMatches(it.id, id) }
        fun hasMenu(value: String) = visible.any { item ->
            item.text == value && item.description == value && item.clickable && item.className == "TextView" &&
                visible.any { it.parent == item.parent && it.text in setOf("标为已读", "标为未读") && it.clickable } &&
                visible.any { it.parent == item.parent && it.text == "删除" && it.description == "删除" && it.clickable }
        }
        return when {
            visible.any { resourceIdMatches(it.id, "itv") && it.editable } &&
                visible.any { resourceIdMatches(it.id, "ivTitleBtnRightText") && it.text == "发表" } -> Page.MOMENT_EDITOR
            visible.any { resourceIdMatches(it.id, "kbs") && it.text in setOf("发送给", "分别发送给") } &&
                hasId("u0i") && hasId("send_btn") -> Page.FORWARD_CONFIRM
            hasMessageForwardMenu(visible) -> Page.MESSAGE_ACTION_MENU
            visible.any { it.className == "FrameLayout" && it.description == "选择聊天" } &&
                visible.any { it.className == "FrameLayout" && it.description == "最近转发" } -> Page.FORWARD_TARGETS
            hasId("tab_sencondary_emoticon") &&
                visible.any { it.description == "收藏表情面板" } -> Page.EMOJI_PANEL
            hasMenu("取消置顶") -> Page.UNPIN_MENU
            hasMenu("置顶") -> Page.PIN_MENU
            hasId("1e8") && hasId("zng") && visible.any { it.description == "空友爱看" } -> Page.MOMENT_HOME
            visible.any { resourceIdMatches(it.id, "ivTitleName") && it.text == "动态" } &&
                visible.any { resourceIdMatches(it.id, "letsTextView") && it.text == "空间动态" } -> Page.DYNAMIC_HOME
            visible.count { resourceIdMatches(it.id, "aua") } >= 2 -> Page.MESSAGE_LIST
            hasId("send_btn") && visible.any { resourceIdMatches(it.id, "input") && it.editable } -> Page.CHAT
            else -> Page.UNKNOWN
        }
    }

    /** True for QQ's dynamic and Space home tabs, whose bottom bar resembles the message list. */
    fun isNonMessageHome(
        nodes: List<ChatPageReader.Node>, width: Int, height: Int, allowOccluded: Boolean = false
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val visible = nodes.filter { (it.visible || allowOccluded) && it.bounds.isOnScreen(width, height) }
        fun hasId(id: String) = visible.any { resourceIdMatches(it.resourceId, id) }
        val dynamicHome = visible.any { resourceIdMatches(it.resourceId, "ivTitleName") && it.text == "动态" } &&
            visible.any { resourceIdMatches(it.resourceId, "letsTextView") && it.text == "空间动态" }
        val momentHome = hasId("1e8") && hasId("zng") && visible.any { it.description == "空友爱看" }
        return dynamicHome || momentHome
    }

    private val mutedComposer = Regex("被群主/管理员禁言(?:\\d+(?:天|小时|分钟|秒)(?:\\s*\\d+(?:天|小时|分钟|秒))*)?")

    /** QQ replaces the composer with a centered system notice while the account is muted. */
    fun isMutedChat(
        nodes: List<ChatPageReader.Node>, width: Int, height: Int, allowOccluded: Boolean = false
    ): Boolean {
        if (width <= 0 || height <= 0) return false
        val visible = nodes.filter { (it.visible || allowOccluded) && it.bounds.isOnScreen(width, height) }
        val hasChatBack = visible.any {
            it.bounds.bottom <= height * 0.18f && it.bounds.right <= width * 0.15f &&
                resourceIdMatches(it.resourceId, "ivTitleBtnLeft") && it.description.startsWith("返回消息")
        }
        val hasChatSettings = visible.any {
            it.bounds.bottom <= height * 0.18f && it.bounds.left >= width * 0.80f &&
                it.description == "聊天设置"
        }
        return hasChatBack && hasChatSettings && visible.any {
            val b = it.bounds
            it.resourceId.isBlank() && b.top >= height * 0.82f && b.bottom - b.top < height * 0.10f &&
                kotlin.math.abs((b.left + b.right) / 2 - width / 2) <= width * 0.08f &&
                mutedComposer.matches(it.text.ifBlank { it.description }.trim())
        }
    }

    internal fun chatNodes(snapshot: Snapshot): List<ChatPageReader.Node> {
        val indices = snapshot.nodes.mapIndexed { index, node -> node.number to index }.toMap()
        return snapshot.nodes.map { node ->
            val b = node.bounds ?: Bounds(0, 0, 0, 0)
            ChatPageReader.Node(ChatPageReader.Bounds(b.left, b.top, b.right, b.bottom),
                text = node.text, description = node.description, visible = node.visible, editable = node.editable,
                resourceId = node.id, className = node.className, clickable = node.clickable,
                parentIndex = indices[node.parent] ?: -1)
        }
    }

    fun targets(snapshot: Snapshot, action: Action, exactName: String = ""): List<Target> {
        val page = page(snapshot)
        val expected = when (action) {
            Action.OPEN_MOMENT_HOME -> Page.DYNAMIC_HOME
            Action.OPEN_MOMENT_EDITOR -> Page.MOMENT_HOME
            Action.MOMENT_INPUT, Action.PUBLISH_MOMENT -> Page.MOMENT_EDITOR
            Action.MOMENT_RESULT -> Page.MOMENT_HOME
            Action.FORWARD_FROM_MENU -> Page.MESSAGE_ACTION_MENU
            Action.FORWARD_TARGET, Action.FORWARD_DONE -> Page.FORWARD_TARGETS
            Action.FORWARD_SEND -> Page.FORWARD_CONFIRM
            Action.FORWARD_RESULT -> Page.CHAT
            Action.EMOJI_COLLECTION_TAB, Action.EMOJI_ITEM -> Page.EMOJI_PANEL
            Action.PIN -> Page.PIN_MENU
            Action.UNPIN -> Page.UNPIN_MENU
        }
        if (page != expected) return emptyList()
        val visible = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true }
        fun id(node: Node, suffix: String) = resourceIdMatches(node.id, suffix)
        return when (action) {
            Action.OPEN_MOMENT_HOME -> visible.filter { id(it, "letsTextView") && it.text == "空间动态" }
            Action.MOMENT_INPUT -> visible.filter { id(it, "itv") && it.editable }
            Action.PUBLISH_MOMENT -> visible.filter { id(it, "ivTitleBtnRightText") && it.text == "发表" && it.clickable }
            Action.MOMENT_RESULT -> emptyList()
            Action.FORWARD_FROM_MENU -> visible.filter { it.text == "转发" && it.description == "转发" &&
                hasMessageForwardMenu(visible.filter { sibling -> sibling.parent == it.parent }) }
            Action.OPEN_MOMENT_EDITOR -> visible.filter { container ->
                id(container, "0rh") && container.clickable && container.className == "ViewGroup" &&
                    visible.any { label -> label.parent == container.number && id(label, "0rj") && label.text == "分享新鲜事..." }
            }
            Action.FORWARD_DONE -> visible.filter { it.className == "Button" && forwardDonePattern.matches(it.description) }
            Action.FORWARD_SEND -> visible.filter { id(it, "send_btn") && it.clickable }
            Action.FORWARD_RESULT -> emptyList()
            Action.FORWARD_TARGET -> visible.filter {
                exactName.isNotBlank() && !ProactivePolicy.isBlockedForwardTarget(exactName) && it.className == "Button" &&
                    (it.description == exactName || it.description.removeSuffix("，当前聊天")
                        .removeSuffixMemberCount() == exactName) &&
                    it.description != "多选" && !forwardDonePattern.matches(it.description)
            }
            Action.EMOJI_COLLECTION_TAB -> visible.filter { it.description == "收藏表情面板" }
            Action.EMOJI_ITEM -> visible.filter { id(it, "331") && it.className == "ImageView" &&
                visible.any { tab -> tab.description == "收藏表情面板" && tab.selected } }
            Action.PIN -> visible.filter { it.text == "置顶" && it.description == "置顶" && it.clickable }
            Action.UNPIN -> visible.filter { it.text == "取消置顶" && it.description == "取消置顶" && it.clickable }
        }.map { target ->
            Target(action, target, when (action) {
                Action.MOMENT_INPUT, Action.PUBLISH_MOMENT, Action.FORWARD_SEND -> "exact-resource-id"
                Action.EMOJI_ITEM -> "resource-id-and-visible-bounds"
                else -> "visible-label"
            }, when {
                action == Action.MOMENT_INPUT -> Activation.SET_TEXT
                target.clickable -> Activation.ACCESSIBILITY_CLICK
                else -> Activation.TOUCH_UNVERIFIED
            })
        }
    }

    /** Observation only: a visible top feed card is not a receipt for this run's publish. */
    fun topFeedTextVisible(snapshot: Snapshot, text: String): Boolean {
        if (page(snapshot) != Page.MOMENT_HOME || text.isBlank()) return false
        val top = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true && resourceIdMatches(it.id, "0_a") }
            .minWithOrNull(compareBy<Node> { it.bounds?.top ?: Int.MAX_VALUE }.thenBy { it.number }) ?: return false
        return top.text.trim() == text.trim() || top.description.trim() == text.trim()
    }

    /** QQ's forwarding Toast is not an accessibility delivery receipt. */
    fun hasForwardSuccessToast(snapshot: Snapshot): Boolean =
        snapshot.nodes.any { it.visible && (it.text == "转发成功" || it.description == "转发成功") }

    /** USB capture on QQ 9.3.70: the single-recipient sheet says 发送给 and
     * exposes the recipient separately as f9d, outside the xro content preview. */
    fun forwardConfirmTargetMatches(snapshot: Snapshot, targetName: String): Boolean {
        if (page(snapshot) != Page.FORWARD_CONFIRM || targetName.isBlank()) return false
        val visible = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true }
        val header = visible.filter { resourceIdMatches(it.id, "kbs") }.singleOrNull() ?: return false
        // The runner approves one target only. A multi-recipient sheet needs its
        // own recipient verification and must never reuse this single-target path.
        if (header.text != "发送给") return false
        val recipient = visible.filter { resourceIdMatches(it.id, "f9d") }.singleOrNull() ?: return false
        return recipient.text == targetName
    }

    /** Text must come from QQ's preview, never its recipient name or comment
     * editor. A generic sticker label does not prove which picture is selected. */
    fun forwardConfirmMatchesText(snapshot: Snapshot, text: String): Boolean {
        if (page(snapshot) != Page.FORWARD_CONFIRM || text.isBlank()) return false
        val visible = snapshot.nodes.filter { it.visible && it.bounds?.hasArea == true }
        if (visible.any { it.text.contains("修改文件名") || it.description.contains("file icon", true) ||
                Regex("(?:KB|MB)\\s*/\\s*已发送", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }) return false
        val preview = visible.filter { resourceIdMatches(it.id, "xro") }.singleOrNull() ?: return false
        val content = descendants(snapshot, preview.number).filter { it.visible && it.bounds?.hasArea == true }
        if (content.any { it.className == "ImageView" || resourceIdMatches(it.id, "mkj") }) return false
        return content.any { !it.editable && it.className == "TextView" && it.text.trim() == text.trim() }
    }

    fun chatTitleMatches(snapshot: Snapshot, exactName: String): Boolean =
        exactName.isNotBlank() && page(snapshot) == Page.CHAT && snapshot.nodes.any {
            it.visible && it.bounds?.hasArea == true && resourceIdMatches(it.id, "3kc") && it.text == exactName
        }

    /** Conservative observation only. Long outgoing bubbles may start left of
     * 45% and be rejected. Coordinates alone cannot reliably prove direction,
     * identity or newness; no execution path uses this as a dispatch receipt. */
    fun latestOutgoingTextVisible(snapshot: Snapshot, text: String, screenWidth: Int): Boolean {
        if (page(snapshot) != Page.CHAT || text.isBlank() || screenWidth <= 0) return false
        val latest = snapshot.nodes.filter { node ->
            node.visible && node.bounds?.hasArea == true && !node.editable &&
                resourceIdMatches(node.id, "mjn") && node.className == "TextView"
        }.maxWithOrNull(compareBy<Node> { it.bounds?.bottom ?: Int.MIN_VALUE }.thenBy { it.number }) ?: return false
        return latest.text.trim() == text.trim() && (latest.bounds?.left ?: 0) >= screenWidth * 0.45
    }

    fun summary(report: String): String {
        val snapshot = parse(report)
        val page = page(snapshot)
        val available = Action.entries.flatMap { action -> targets(snapshot, action) }
        val labels = available.map { it.action.name }.distinct().joinToString(",")
        val touch = available.count { it.activation == Activation.TOUCH_UNVERIFIED }
        return "页面=$page；节点=${snapshot.nodes.size}；语义目标=${labels.ifBlank { "无" }}；需触摸验证=$touch"
    }

    // Decode once: a literal backslash followed by 'n' must not become a newline.
    private fun unescape(value: String): String = buildString {
        var i = 0
        while (i < value.length) {
            val c = value[i++]
            if (c != '\\' || i == value.length) { append(c); continue }
            when (val next = value[i++]) {
                '\\', '"' -> append(next)
                'n' -> append('\n')
                'r' -> append('\r')
                't' -> append('\t')
                else -> { append('\\'); append(next) }
            }
        }
    }

    private fun resourceIdMatches(value: String, suffix: String): Boolean =
        value == "com.tencent.mobileqq:id/$suffix"

    private fun hasMessageForwardMenu(visible: List<Node>): Boolean {
        val required = setOf("转发", "删除", "多选")
        val contentActions = setOf("复制", "存表情", "相关表情")
        return visible.filter { it.description == it.text && it.text in required + contentActions }
            .groupBy { it.parent }.values.any { siblings ->
                required.all { label -> siblings.any { it.text == label } } &&
                    siblings.any { it.text in contentActions }
            }
    }

    private fun String.removeSuffixMemberCount(): String = replace(Regex("，[0-9]+人$"), "")

    private fun descendants(snapshot: Snapshot, parentNumber: Int): List<Node> {
        val children = snapshot.nodes.groupBy { it.parent }
        val pending = ArrayDeque<Int>()
        val visited = mutableSetOf(parentNumber)
        val result = mutableListOf<Node>()
        pending.addLast(parentNumber)
        while (pending.isNotEmpty()) {
            children[pending.removeFirst()].orEmpty().forEach { child ->
                if (visited.add(child.number)) { result += child; pending.addLast(child.number) }
            }
        }
        return result
    }
}
