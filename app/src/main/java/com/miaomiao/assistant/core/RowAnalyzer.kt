package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig

/** Decisions made from captured strings, without holding an accessibility node. */
object RowAnalyzer {
    data class Input(
        val texts: List<String>,
        val descs: List<String>,
        /** Optional node metadata kept for fixture diagnostics; verdicts never depend on it. */
        val className: String? = null,
        val viewId: String? = null,
        val bounds: String? = null
    )

    data class Row(
        val name: String,
        val nameFromDescription: Boolean,
        /** Stable contentDescription signature; visible text can be a misleading "折叠频道" label. */
        val identityText: String,
        val hasMarkRead: Boolean,
        val unreadCount: Int,
        val preview: String,
        val muteLabel: String?,
        val hasMute: Boolean,
        val channelVerdict: Verdict?
    )

    data class Analysis(val row: Row?, val rejection: Verdict?)

    private val menuLabels = listOf("置顶", "标为已读", "标为未读", "删除", "免打扰", "置底", "移除", "取消")
    fun isMenuText(text: String): Boolean = menuLabels.any { text == it || text.contains(it) }
    private val junkKeywords = listOf(
        "腾讯新闻", "游戏中心", "QQ游戏", "看点", "订阅号",
        "腾讯视频", "QQ浏览器", "会员购", "QQ空间", "QQ邮箱", "公众号", "服务号", "腾讯公益"
    )
    private val muteOn = listOf("取消消息免打扰", "取消免打扰", "取消静音")
    private val muteOff = listOf("消息免打扰", "免打扰", "静音")
    private val unread = Regex("(?:有\\s*)?(\\d+)\\s*(?:条\\s*(?:未读|新消息|消息)|未读)")
    private val pureNumber = Regex("^\\d{1,6}$")
    private val memberPatterns = listOf(
        Regex("^[（(]?\\s*(\\d{1,5})\\s*人\\s*[)）]?$"),
        Regex("^[（(]?\\s*(\\d{1,5})\\s*(?:名成员|位成员)\\s*[)）]?$"),
        Regex("^(?:群成员|群人数|群聊成员|成员|共)\\s*[:：]?\\s*(\\d{1,5})\\s*人?$"),
        Regex("^[（(]\\s*(\\d{1,5})\\s*[)）]$"),
        Regex("^(\\d{1,5})\\s*人(?:的群|群聊)?$")
    )

    fun analyze(input: Input): Analysis {
        val content = input.texts.filterNot(::isMenuText)
        var bestName = ""
        var unreadCount = 0
        for (desc in input.descs) {
            // Captured QQ rows use ASCII commas as fields. Chinese commas can belong to the actual name.
            val separator = if (',' in desc) ',' else '，'
            val parts = desc.split(separator).map { it.trim() }
            for (part in parts) {
                unread.find(part)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                    unreadCount = maxOf(unreadCount, it.coerceAtLeast(1))
                }
            }
            if (bestName.isEmpty()) {
                bestName = parts.firstOrNull { it.isNotEmpty() && !unread.containsMatchIn(it) && !pureNumber.matches(it) }.orEmpty()
            }
        }
        val name = bestName.ifEmpty { content.firstOrNull().orEmpty() }
        if (name.isEmpty() && content.isEmpty()) return Analysis(null, Verdict("无会话名", VerdictSource.DESCRIPTION))
        val rejection = junkReasonOf(name)

        val signature = input.descs.firstOrNull { it.length >= 4 }
        val identityText = (signature?.take(200) ?: content.ifEmpty { listOf(name) }.joinToString("|")).take(300)
        val preview = input.descs.firstNotNullOfOrNull { desc ->
            MessageDescriptionParser.unreadPreview(desc).takeIf { it.isNotBlank() }
        }.orEmpty()
        val muteLabel = muteLabelOf(input.texts, input.descs)
        return Analysis(
            Row(
                name.take(40), bestName.isNotEmpty(), identityText,
                input.texts.any { it.contains("标为已读") }, unreadCount,
                preview, muteLabel, muteLabel != null && muteOn.any { muteLabel.contains(it) },
                channelReasonOf(name, input.texts, input.descs, input.className)
            ),
            rejection
        )
    }

    fun junkReasonOf(name: String): Verdict? =
        junkKeywords.firstOrNull { name.contains(it) }?.let { Verdict("会话名含「$it」", VerdictSource.NAME) }

    fun muteLabelOf(texts: List<String>, descs: List<String>): String? {
        val all = texts + descs
        return muteOn.firstOrNull { marker -> all.any { it.contains(marker) } }
            ?: muteOff.firstOrNull { marker -> all.any { it.contains(marker) } }
    }

    fun channelReasonOf(
        name: String,
        texts: List<String>,
        descs: List<String>,
        className: String? = null
    ): Verdict? {
        if (name.contains("频道")) return Verdict("会话名含「频道」", VerdictSource.NAME)
        if ((texts + descs).any { it.contains("频道助手:") || it.contains("频道助手：") }) {
            return Verdict("预览含「频道助手」", VerdictSource.DESCRIPTION)
        }
        // “折叠频道”是 QQ 列表中的结构标签，不等于会话名含“频道”。
        // QQ 的频道/聚合行有稳定的节点形状（ViewGroup#oaq）；同时命中
        // 唯一折叠标签和该形状时，结构证据足够强，可以直接过滤。
        val visibleTexts = texts.filterNot { isMenuText(it) }
        val foldedChannelStructure = visibleTexts.count { it.trim() == "折叠频道" } == 1 &&
            visibleTexts.size <= 2 &&
            // The resource id changed between QQ builds; the stable part observed
            // across builds is the small ViewGroup carrying the fold label.
            className?.substringAfterLast('.') == "ViewGroup"
        if (foldedChannelStructure) {
            return Verdict("行属于折叠频道分组", VerdictSource.STRUCTURE)
        }
        // 旧版节点没有稳定的类名/id 时保留保守兜底：只有这行没有可回复的正文时才过滤。
        if (texts.any { it.contains("折叠频道") } && descs.isNotEmpty() && descs.all { desc ->
                val preview = MessageDescriptionParser.unreadPreview(desc)
                preview.isBlank() ||
                    MessageDescriptionParser.nonTextPreviewReason(preview) != null ||
                    MessageDescriptionParser.robotCommandReason(preview) != null
            }) {
            return Verdict("行属于折叠频道分组", VerdictSource.STRUCTURE)
        }
        return null
    }

    fun parseMemberCount(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 24) return -1
        for (pattern in memberPatterns) {
            val count = pattern.find(trimmed)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
            if (count in 3..10_000) return count
        }
        return -1
    }

    fun hasUsableClickArea(
        left: Int, top: Int, right: Int, bottom: Int,
        screenWidth: Int, screenHeight: Int, minHeight: Int
    ): Boolean = left >= 0 && top >= 0 && right <= screenWidth && bottom <= screenHeight &&
        right > left && bottom - top >= minHeight

    fun scopeSkipReason(scope: String, name: String, knownIsGroup: Boolean?, neverSkip: List<String>): Verdict? {
        if (name.isBlank() || knownIsGroup == null) return null
        return ReplyScopePolicy.scopeVerdict(scope, knownIsGroup, name, neverSkip)
    }

    data class Candidate(val name: String, val muteLabel: String?, val hasMute: Boolean)

    /** Returns the original list index so callers can use the corresponding live node. */
    fun pickBestUnread(
        rows: List<Candidate>, scope: String, usable: (Int) -> Boolean,
        isUnread: (Int) -> Boolean, knownType: (String) -> Boolean?
    ): Int {
        val tiers = intArrayOf(-1, -1, -1)
        val secondaryScores = intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        for (i in rows.indices) {
            if (!isUnread(i) || !usable(i)) continue
            val row = rows[i]
            val muteTier = when {
                row.muteLabel == null -> 1
                row.hasMute -> 2
                else -> 0
            }
            // 免打扰是可观察证据；群名猜测只用于同一档内的次级排序，不能覆盖它。
            val secondary = if (
                AppConfig.normalizeAutoReplyScope(scope) == AppConfig.SCOPE_PRIVATE &&
                knownType(row.name) == null && looksLikeGroupName(row.name)
            ) 1 else 0
            if (tiers[muteTier] < 0 || secondary < secondaryScores[muteTier]) {
                tiers[muteTier] = i
                secondaryScores[muteTier] = secondary
            }
        }
        return tiers.firstOrNull { it >= 0 } ?: -1
    }

    private fun looksLikeGroupName(name: String): Boolean =
        name.contains("交流群") || name.contains("讨论组") || name.contains("群聊") ||
            name.endsWith("群") || name.contains("外群")
}
