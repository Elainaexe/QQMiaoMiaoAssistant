package com.miaomiao.assistant.core

/** Reads one captured QQ page, including the visibility override for our black overlay. */
object ChatPageReader {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun isOnScreen(width: Int, height: Int): Boolean =
            left >= 0 && top >= 0 && right > left && bottom > top && right <= width && bottom <= height
    }

    data class Node(
        val bounds: Bounds,
        val text: String = "",
        val description: String = "",
        val visible: Boolean = true,
        val editable: Boolean = false,
        val leaf: Boolean = true,
        val resourceId: String = "",
        val className: String = "",
        val clickable: Boolean = false,
        val parentIndex: Int = -1
    )

    data class Environment(
        val ownOverlayAttached: Boolean = false,
        val qqForeground: Boolean = false,
        val qqRoot: Boolean = false
    )

    data class Result(
        val title: String,
        val latestText: String,
        val allTexts: List<String>,
        val bubbles: List<UnreadMessageSelector.Bubble>,
        val typeNodes: List<ChatTypeClassifier.Node>,
        val inputBarTop: Int,
        val usedOverlayBounds: Boolean,
        val visibleContentNodes: Int,
        val contentNodes: Int,
        val filteredBadges: Int = 0,
        val filteredSpeakerMetadata: Int = 0
    )

    private val uiLabels = setOf(
        "消息", "联系人", "动态", "设置", "搜索", "更多", "取消", "关闭",
        "清除", "置顶", "在线", "退出", "添加", "发送", "拍照", "视频", "语音"
    )
    private val headerNoise = setOf(
        "返回", "在线", "离线", "群聊", "私聊", "更多", "设置", "聊天信息", "好友", "搜索",
        "听筒模式", "扬声器模式", "语音通话", "视频通话"
    )
    private val pureNumber = Regex("^\\d{1,6}$")
    private val backDescription = Regex("^返回(?:消息|会话)?(?:未读\\s*\\d+)?$")
    private val headerControlIds = setOf("ivTitleBtnLeft", "ivTitleBtnRight")

    /** QQ can report the whole application window one screen-width to the left
     * for a short period after returning from a settings Activity while our
     * overlay is attached. Restore that uniform translation before applying
     * on-screen bounds checks. */
    fun normalizeForWindow(nodes: List<Node>, width: Int): List<Node> {
        if (width <= 0) return nodes
        val occupied = nodes.filter { it.text.isNotBlank() || it.description.isNotBlank() }
        if (occupied.isEmpty()) return nodes
        val minLeft = occupied.minOf { it.bounds.left }
        val maxRight = occupied.maxOf { it.bounds.right }
        val shift = when {
            maxRight <= 0 && minLeft < 0 -> width
            minLeft >= width && maxRight > width -> -width
            else -> 0
        }
        if (shift == 0) return nodes
        return nodes.map { n ->
            n.copy(bounds = n.bounds.copy(
                left = n.bounds.left + shift,
                right = n.bounds.right + shift
            ))
        }
    }

    /** Use QQ's actual message list, which starts just below the title (250px on the captured 2344px screen). */
    fun messageViewport(nodes: List<Node>, width: Int, height: Int): Bounds? {
        val bodyAncestors = HashSet<Int>()
        nodes.filter { it.resourceId == "com.tencent.mobileqq:id/mjn" }.forEach { body ->
            var parent = body.parentIndex
            val visited = HashSet<Int>()
            repeat(10) {
                if (parent !in nodes.indices || !visited.add(parent)) return@repeat
                bodyAncestors.add(parent)
                parent = nodes[parent].parentIndex
            }
        }
        fun candidates(source: List<Node>) = source.filter {
            val b = it.bounds
            (it.className.contains("RecyclerView") || it.className.contains("ListView")) &&
                b.isOnScreen(width, height) && b.right - b.left >= width * .7f &&
                b.top >= height / 12 && b.top < height / 4 && b.bottom - b.top >= height / 3
        }.map { it.bounds }.distinct()
        val anchored = candidates(bodyAncestors.map { nodes[it] })
        // A page containing only media has no mjn text body; a unique full-width
        // message list can still separate its rows from the surrounding toolbar.
        return (if (anchored.isNotEmpty()) anchored else candidates(nodes)).singleOrNull()
    }

    fun read(nodes: List<Node>, width: Int, height: Int, environment: Environment = Environment()): Result? {
        if (QqProfilePolicy.detect(nodes, width, height, hasChatInput = true, hasBottomNavigation = true,
                allowOverlayBounds = environment.ownOverlayAttached && environment.qqForeground && environment.qqRoot) != null) return null
        if (QqAnnouncementPolicy.detect(nodes, width, height,
                environment.ownOverlayAttached && environment.qqForeground && environment.qqRoot) != null) return null
        val inputs = nodes.filter {
            it.editable && it.bounds.isOnScreen(width, height) && it.bounds.top >= height / 5
        }
        val inputTop = inputs.minOfOrNull { it.bounds.top } ?: return null
        val viewport = messageViewport(nodes, width, height)
        val bodyTop = viewport?.top ?: (height / 5)
        // QQ keeps the full text of a partially clipped mjn bubble. Only that known
        // message node, inside the confirmed list, may use intersection bounds.
        fun clippedBody(node: Node): Boolean {
            val b = node.bounds
            if (viewport == null || node.resourceId != "com.tencent.mobileqq:id/mjn" ||
                b.left < 0 || b.right > width || b.right <= b.left || b.bottom <= bodyTop || b.top >= inputTop) return false
            var parent = node.parentIndex
            repeat(12) {
                if (parent !in nodes.indices) return false
                val ancestor = nodes[parent]
                if (ancestor.bounds == viewport && (ancestor.className.contains("RecyclerView") || ancestor.className.contains("ListView"))) return true
                parent = ancestor.parentIndex
            }
            return false
        }
        val content = nodes.filter {
            !it.editable && (it.bounds.isOnScreen(width, height) || clippedBody(it)) &&
                (it.text.isNotBlank() || it.description.isNotBlank()) &&
                (it.bounds.bottom <= height / 10 ||
                    (it.bounds.top >= bodyTop && it.bounds.bottom <= inputTop) || clippedBody(it))
        }
        val visibleContent = content.count { it.visible }
        // A single hidden label on an otherwise visible page is never rescued.
        val overlayBounds = environment.ownOverlayAttached && environment.qqForeground && environment.qqRoot &&
            content.isNotEmpty() && visibleContent == 0 && inputs.none { it.visible }
        val typeNodes = nodes.filterNot { it.editable }.filter {
            it.text.isNotBlank() || it.description.isNotBlank()
        }.map {
            ChatTypeClassifier.Node(it.text, it.description, it.bounds.top, it.bounds.bottom,
                it.bounds.isOnScreen(width, height) && (it.visible || overlayBounds))
        }
        var title = ""
        var titleScore = Int.MIN_VALUE
        var latest = ""
        var latestTop = Int.MIN_VALUE
        val allTexts = mutableListOf<String>()
        val bubbles = mutableListOf<UnreadMessageSelector.Bubble>()
        val readable = content.filter { it.visible || overlayBounds }
        for (node in readable.filter { it.bounds.bottom <= height / 10 }) {
            if (node.resourceId.substringAfterLast('/') in headerControlIds) continue
            val text = node.text.trim()
            val rawTitle = if (text.isNotEmpty()) text else MessageDescriptionParser.titleText(node.description)
            if (text.isEmpty() && rawTitle.matches(backDescription)) continue
            val name = ChatTypeClassifier.headerChatName(rawTitle)
            if (name.isEmpty() || name.matches(pureNumber) || RowAnalyzer.parseMemberCount(name) >= 0 ||
                name in headerNoise || MessageDescriptionParser.isChatUiText(name) ||
                !MessageDescriptionParser.isReliableChatTitle(name)) continue
            val score = (if (node.resourceId.contains("title", true)) 100 else 0) +
                (if (name.length in 2..24) 10 else 0) - node.bounds.top / 100
            if (score > titleScore) {
                titleScore = score
                title = name
            }
        }
        fun quoted(node: Node): Boolean {
            var current: Node? = node
            val seen = HashSet<Int>()
            repeat(8) {
                val value = current ?: return false
                val id = value.resourceId.substringAfterLast('/').lowercase()
                if (id.contains("quote") || id.contains("reply_source") || id.contains("source_msg") ||
                    value.description.trim().startsWith("引用消息") || value.description.trim().startsWith("被引用的消息")) return true
                if (value.parentIndex !in nodes.indices || !seen.add(value.parentIndex)) return false
                current = nodes[value.parentIndex]
            }
            return false
        }
        fun insideMessage(node: Node): Boolean {
            var parent = node.parentIndex
            repeat(12) {
                if (parent !in nodes.indices) return false
                if (nodes[parent].resourceId == "com.tencent.mobileqq:id/mjn" && nodes[parent].text.isNotBlank()) return true
                parent = nodes[parent].parentIndex
            }
            return false
        }
        fun inMessageList(node: Node): Boolean {
            if (viewport == null) return true
            var parent = node.parentIndex
            val seen = HashSet<Int>()
            repeat(16) {
                if (parent !in nodes.indices || !seen.add(parent)) return false
                val ancestor = nodes[parent]
                if (ancestor.bounds == viewport && (ancestor.className.contains("RecyclerView") ||
                        ancestor.className.contains("ListView"))) return true
                parent = ancestor.parentIndex
            }
            return false
        }
        fun speakerMetadata(node: Node): Boolean {
            var current = node
            val visited = HashSet<Int>()
            repeat(12) {
                // Authored text keeps its own role even when it spells a member's name.
                if (current.resourceId == "com.tencent.mobileqq:id/mjn") return false
                if (current.resourceId == "com.tencent.mobileqq:id/mjq" ||
                    current.resourceId == "com.tencent.mobileqq:id/mjs" ||
                    current.description.trim().endsWith("的头像") ||
                    current.description.trim().endsWith("的资料卡")) return true
                val parent = current.parentIndex
                if (parent !in nodes.indices || !visited.add(parent)) return false
                current = nodes[parent]
            }
            return false
        }
        val bodyCandidates = readable.filter { ((it.bounds.top >= bodyTop && it.bounds.bottom <= inputTop) || clippedBody(it)) &&
            !quoted(it) && !insideMessage(it) && inMessageList(it) }
        val bodyNodes = bodyCandidates.filterNot(::speakerMetadata)
        var speakerMetadataCount = bodyCandidates.size - bodyNodes.size

        val childrenByParent = nodes.groupBy { it.parentIndex }
        val speakerIndex = GroupSpeakerPolicy.PageIndex(nodes, width, height, bodyTop)
        fun bodyText(node: Node): String {
            val raw = node.text.trim().ifEmpty { MessageDescriptionParser.messageText(node.description) }
            // A description-only media label cannot supply authored text. Retain
            // its position as a placeholder, including when its sender is unknown.
            val media = node.description.trim().takeIf { it in setOf("图片", "动画表情", "表情", "语音", "视频", "文件") }
            return if (node.text.isBlank() && media != null && (raw.isEmpty() || raw == media))
                "[$media]" else raw
        }
        val receipts = bodyNodes.filter { MessageDescriptionParser.isAutomaticReceipt(bodyText(it)) }
        fun badge(node: Node, text: String): Boolean =
            (node.resourceId != "com.tencent.mobileqq:id/mjn" || node.text.isBlank()) && GroupBadgePolicy.isBadge(text)
        var badgeCount = 0
        for (node in bodyNodes) {
            val rawText = bodyText(node)
            val badgeMetadata = badge(node, rawText)
            if (badgeMetadata) badgeCount++
            val sender = GroupSpeakerPolicy.pageSenderEvidence(node, rawText, nodes, width, height, overlayBounds, childrenByParent, speakerIndex)
            val knownBody = node.resourceId == "com.tencent.mobileqq:id/mjn"
            // A renamed nickname label can lack the known ID. The same row's avatar
            // still proves its role. Do not apply this fallback to an authored mjn body.
            if (!knownBody && sender.source == "avatar" && sender.name != null &&
                GroupSpeakerPolicy.sameBody(rawText, sender.name)) {
                speakerMetadataCount++
                continue
            }
            // Unknown leaves under a page-sized row are chrome/card fragments, not
            // evidence of a message. Keep their position to prevent stale fallback.
            val invalidRow = !knownBody && sender.name == null && sender.source in setOf(
                "行过高或跨越消息区", "祖先跨越多个消息行", "同排多个头像冲突")
            val chrome = !knownBody && sender.name == null && rawText in setOf(
                "相册", "拍摄", "拍照", "语音", "视频", "文件", "一起听歌", "哔哩哔哩")
            // Keep a rejection at the newest position so selection cannot fall back
            // to an older human message when a card exposes its buttons or grid cells.
            val text = when {
                rawText.isEmpty() -> rawText
                badgeMetadata -> MessageDescriptionParser.NON_MESSAGE_PREFIX + rawText
                !knownBody && GroupMediaQuestionPolicy.isMetadata(rawText) -> MessageDescriptionParser.NON_MESSAGE_PREFIX + rawText
                GroupAutomationPolicy.isCardNode(node, nodes, height) -> GroupAutomationPolicy.CARD_PREFIX + rawText
                AiGroupParticipation.isMediaOnly(rawText) && node.bounds.left > width * .55f ->
                    MessageDescriptionParser.NON_MESSAGE_PREFIX + rawText
                invalidRow || chrome -> MessageDescriptionParser.NON_MESSAGE_PREFIX + rawText
                else -> rawText
            }
            val receiptText = MessageDescriptionParser.isAutomaticReceipt(text)
            // 卡片内部可能另有 icon/查看详情节点，不能让这些子节点成为最新来信。
            if (!receiptText && receipts.any { receipt ->
                    node.bounds.left >= receipt.bounds.left && node.bounds.right <= receipt.bounds.right &&
                    node.bounds.top >= receipt.bounds.top && node.bounds.bottom <= receipt.bounds.bottom }) continue
            if (text.isEmpty() || text in uiLabels || MessageDescriptionParser.isChatUiText(text)) continue
            // 最新位置仍保留回执证据，选择器会拒绝它。直接删除会错误地回退并重答更早的气泡。
            if (node.bounds.top > latestTop) {
                latestTop = node.bounds.top
                latest = text
            }
            if (receiptText) continue
            if (text !in allTexts) allTexts.add(text)
            if (node.leaf || node.resourceId == "com.tencent.mobileqq:id/mjn") {
                bubbles.add(UnreadMessageSelector.Bubble(text, maxOf(bodyTop, node.bounds.top), node.bounds.left, node.bounds.right,
                    sender.name, sender.source))
            }
        }
        return Result(title, latest, allTexts, bubbles, typeNodes, inputTop,
            overlayBounds, visibleContent, content.size, badgeCount, speakerMetadataCount)
    }
}
