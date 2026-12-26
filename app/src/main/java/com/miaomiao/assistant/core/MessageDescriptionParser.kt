package com.miaomiao.assistant.core

/** 解析 QQ 无障碍气泡的 contentDescription。纯 Kotlin，便于在没有真机的情况下回归。 */
object MessageDescriptionParser {
    const val NON_MESSAGE_PREFIX = "【QQ非正文节点，不作为来信】"
    private val TIME = Regex("^\\d{1,2}[:：]\\d{2}(:\\d{2})?$")
    private val UNREAD = Regex("^\\d+条(?:未读|新消息)$")
    private val MEMBER_COUNT = Regex("^\\d{1,5}人$")
    private val DATE = Regex("^(?:\\d{1,4}[/-]\\d{1,2}(?:[/-]\\d{1,4})?|昨天|今天|星期[一二三四五六日天])$")
    private val NOISE = setOf("已读", "未读", "发送", "接收", "图片", "语音", "视频", "表情", "文件")
    private val CHAT_UI = setOf("签到", "个人资料", "资料卡", "查看资料", "聊天设置", "更多功能")
    private val POKE_RECORD = Regex("^.{1,60}戳了戳(?:你|我|自己)(?:[“\"].{0,40}[”\"])?$")
    private val FILE_STATUS = Regex("^(?:对方已(?:成功)?(?:接收|拒绝|取消)|你已(?:成功)?(?:接收|发送|取消)|已成功(?:接收|发送)|成功(?:接收|发送))文件(?:\\s*[“\"「].*|\\s*)$")
    private val SYSTEM_NOTICE_SUBJECT = Regex("^(?:你们的?|你与)(?:畅聊之火|友谊之舟|巨轮|小火苗|火花)")
    private val SYSTEM_NOTICE_STATE = Regex("(?:能量微弱|即将(?:彻底)?(?:消失|熄灭)|已熄灭|重新点燃|继续互发|快去互发)")

    /** QQ 的传输回执没有对方撰写的正文；不要把它当成讨论文件的邀请。 */
    fun isFileTransferStatus(text: String): Boolean {
        val value = text.trim()
        return !value.endsWith('?') && !value.endsWith('？') && FILE_STATUS.matches(value)
    }

    /** 只匹配 QQ 固定成就回执的完整结构，不屏蔽用户讨论成就、群公告或普通戳一戳。 */
    fun isSystemCard(text: String): Boolean {
        val value = text.trim().replace(Regex("\\s+"), "").removeSuffix("icon")
        return Regex("^你们连续(?:聊天|互发消息)\\d+(?:天|周|月)[，,]?获得(?:畅聊之火|友谊之舟|巨轮|小火苗|火花)(?:[，,]?查看详情)?[。！!]?$")
            .matches(value) ||
            (value.startsWith("你与") && value.contains("已完成") && value.contains("获得") && value.endsWith("查看详情"))
    }

    /** QQ 的互动到期提醒是系统气泡，不是对方撰写的正文。 */
    fun isSystemNotice(text: String): Boolean {
        val value = text.trim()
            .replace(Regex("icon", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), "")
        if (value.isBlank() || value.endsWith('?') || value.endsWith('？') ||
            value.contains("吗") || value.contains("怎么") || value.contains("如何") ||
            value.contains("为什么") || value.contains("什么意思") ||
            value.contains('“') || value.contains('”') || value.contains('"') ||
            value.startsWith("群公告")) return false
        return SYSTEM_NOTICE_SUBJECT.containsMatchIn(value) && SYSTEM_NOTICE_STATE.containsMatchIn(value)
    }

    fun isAutomaticReceipt(text: String): Boolean =
        text.startsWith(NON_MESSAGE_PREFIX) || text.startsWith(GroupAutomationPolicy.CARD_PREFIX) || isFileTransferStatus(text) || isSystemCard(text) || isSystemNotice(text)

    fun isChatUiText(text: String): Boolean {
        val value = text.trim()
        return value.isBlank() || value in CHAT_UI || value.endsWith("的资料卡") ||
            value.matches(TIME) || value.matches(UNREAD)
    }

    /**
     * 列表描述中的预览通常紧跟在未读数后。QQ 在没有未读角标时仍会把
     * 图片/视频/机器人指令放在会话名之后，因此保留一个无角标兜底，供
     * 列表阶段的“无需回复”过滤使用。
     */
    fun unreadPreview(description: String): String {
        // QQ 的字段分隔通常是英文逗号，正文里的中文/英文逗号都要保留。
        // 只剥掉开头的会话字段和结尾的时间字段，不取“第一段正文”。
        val separator = if (',' in description) ',' else '，'
        val parts = description.split(separator).map { it.trim() }
        val unreadIndex = parts.indexOfFirst { it.matches(UNREAD) }
        val candidates = if (unreadIndex >= 0) {
            parts.drop(unreadIndex + 1)
        } else {
            // 第一段是会话名；后面的第一段可见内容就是无角标预览。
            parts.drop(1)
        }
        val start = candidates.indexOfFirst { part ->
            part.isNotBlank() && !part.matches(TIME) && part !in setOf("消息", "铭牌", "消息免打扰")
        }
        if (start < 0) return ""
        val body = candidates.drop(start).toMutableList()
        // QQ appends mute/message labels AFTER the timestamp. Strip labels only
        // when a timestamp/date anchors that metadata suffix, preserving real prose.
        val metadata = setOf("消息", "消息免打扰", "铭牌", "已读", "未读", "")
        val lastTime = body.indexOfLast { it.matches(TIME) || it.matches(DATE) }
        if (lastTime > 0 && body.drop(lastTime + 1).all { it in metadata }) {
            while (body.size > lastTime) body.removeAt(body.lastIndex)
        }
        while (body.size > 1 && (body.last().matches(TIME) || body.last().matches(DATE) ||
                body.last() in setOf("已读", "未读"))) body.removeAt(body.lastIndex)
        return normalizeDraftPreview(body.joinToString(separator.toString()))
            .takeUnless { isChatUiText(it) }.orEmpty()
    }

    /** QQ sometimes prefixes an unread row preview with the user's unsent
     * draft. That draft is not an incoming message and must never become a
     * reply keyword or watermark key. */
    fun normalizeDraftPreview(preview: String): String {
        val value = preview.trim()
        if (value.isBlank()) return ""
        return value
            .replace(Regex("^草稿\\s*[:：]?\\s*"), "")
            .trim()
            .take(300)
    }

    fun trustedPrivatePreview(
        chatName: String,
        listName: String,
        preview: String,
        isGroup: Boolean,
        isAssistantSent: (String) -> Boolean = { false },
        hasIncomingEvidence: Boolean = true
    ): String? {
        if (isGroup || preview.isBlank() || !hasIncomingEvidence) return null
        val sameChat = chatName == listName ||
            (listName.length >= 16 && chatName.startsWith(listName))
        // The preview can reach this method through a different accessibility
        // path than unreadPreview(). Normalize it again at the trust boundary
        // so an unsent QQ draft can never become an incoming message.
        val normalized = normalizeDraftPreview(preview)
        return normalized.takeIf {
            sameChat && it.isNotBlank() && !isChatUiText(it) && !isAutomaticReceipt(it) && !isAssistantSent(it)
        }
    }

    fun messageText(description: String): String {
        if (description.isBlank()) return ""
        val parts = description
            .split(',', '，', '|', '｜', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { it.matches(TIME) || it.matches(UNREAD) || it.matches(MEMBER_COUNT) }
            .filterNot { it in NOISE || isChatUiText(it) }
        return parts.lastOrNull()?.take(300).orEmpty()
    }

    fun titleText(description: String): String {
        if (description.isBlank()) return ""
        val first = description.split(',', '，', '|', '｜', '\n').firstOrNull()?.trim().orEmpty()
        if (first.length < 1 || first.matches(TIME) || first.matches(UNREAD) || first.matches(MEMBER_COUNT) || first in NOISE) return ""
        return first.take(80)
    }

    /** Reject timestamps, previews, and multi-part descriptions as chat keys. */
    fun isReliableChatTitle(value: String): Boolean {
        val text = value.trim()
        if (text.isBlank() || text.matches(TIME) || text.matches(DATE)) return false
        if (text.contains('\n') || text.contains('\r') || text.any { it == '|' || it == '｜' }) return false
        if (isStatusLine(text)) return false
        if (text.split(',', '，').any { it.trim().matches(UNREAD) }) return false
        if (text.startsWith('@') || startsWithEmoji(text)) return false
        return true
    }

    fun isStatusLine(value: String): Boolean = Regex("^(?:在线(?:\\s*[-－]\\s*(?:[2-6]G|Wi-?Fi))?|离线|[2-6]G|Wi-?Fi.*|充电中.*)$", RegexOption.IGNORE_CASE).matches(value.trim())

    private fun startsWithEmoji(text: String): Boolean {
        val codePoint = text.codePointAt(0)
        return codePoint in 0x1F000..0x1FAFF || codePoint in 0x2600..0x27BF
    }

    /** List previews that cannot provide reply text and should not trigger a chat open. */
    enum class MediaPreview { STICKER, IMAGE, OTHER }
    private val pureMedia = Regex("^(?:(?:(?:表情)?\\[(?:图片|动画表情|表情|文件|语音|视频|聊天记录)(?:[:：][^\\]\\r\\n]*)?\\]|表情\\[[^\\]\\r\\n]*\\])\\s*)+$")
    /** Exact placeholders only: a trailing caption or @ remains text and must be inspected. */
    fun pureMediaPreview(preview: String): MediaPreview? {
        val body = (GroupSpeakerPolicy.preview(preview)?.body ?: preview).trim()
        if (!pureMedia.matches(body)) return null
        return mediaPreview(body)
    }

    fun skipPureGroupMedia(preview: String, isGroup: Boolean?, hasMention: Boolean,
                           pureAi: Boolean): Boolean = pureAi && isGroup == true && !hasMention &&
        pureMediaPreview(preview) != null

    fun mediaPreview(preview: String): MediaPreview? {
        val normalized = preview.trim().replace(" ", "")
        val body = when { ':' in normalized -> normalized.substringAfter(':'); '：' in normalized -> normalized.substringAfter('：'); else -> normalized }
        fun matches(name: String) = body == name || body.startsWith("[$name]") || body.startsWith("$name[")
        return when {
            listOf("动画表情", "表情").any(::matches) -> MediaPreview.STICKER
            matches("图片") -> MediaPreview.IMAGE
            listOf("文件", "语音", "视频", "聊天记录").any(::matches) -> MediaPreview.OTHER
            else -> null
        }
    }
    fun nonTextPreviewReason(preview: String): String? {
        val text = preview.trim()
        if (text.isBlank()) return null
        val normalized = text.replace(" ", "")
        val markers = setOf("图片", "动画表情", "表情", "文件", "语音", "视频")
        val body = when {
            ':' in normalized -> normalized.substringAfter(':')
            '：' in normalized -> normalized.substringAfter('：')
            else -> normalized
        }.trimStart()
        val marker = markers.sortedByDescending { it.length }
            .firstOrNull { body == it || body.startsWith("[$it]") || body.startsWith("$it[") }
        return if (marker != null) {
            "预览是非文本消息「${text.take(16)}」"
        } else null
    }


    private val leadingImageOrSticker = Regex("^(?:(?:表情)?\\[(?:图片|动画表情|表情)(?:[:：][^\\]\\r\\n]*)?\\]\\s*)+")

    fun hasTextAfterImageOrSticker(preview: String): Boolean {
        val body = (GroupSpeakerPolicy.preview(preview)?.body ?: preview).trim()
        val placeholder = leadingImageOrSticker.find(body) ?: return false
        val caption = body.substring(placeholder.range.last + 1).trim()
        return caption.any(Char::isLetterOrDigit) && pureMediaPreview(body) == null
    }

    /** Common group-bot commands have no useful conversational response. */
    fun robotCommandReason(preview: String, isGroup: Boolean? = null): String? {
        val body = GroupSpeakerPolicy.preview(preview)?.body ?: preview
        if (isGroup == true) GroupAutomationPolicy.reason(body)?.let { return it }
        val text = preview.trim().replace(" ", "")
        val commands = setOf("今日老婆", "更多功能", "签到", "抽签")
        val command = commands.firstOrNull {
            text == it || text.endsWith("/$it") ||
                (text.endsWith(it) && text.length <= it.length + 4)
        }
        return command?.let { "预览是群机器人指令「${text.take(16)}」" }
    }

    /** Same check when the command is also classified as QQ chrome (for example `签到`). */
    fun robotCommandReasonFromDescription(description: String, isGroup: Boolean? = null): String? {
        val parts = description.split(',', '，').map { it.trim() }
        val unreadIndex = parts.indexOfFirst { it.matches(UNREAD) }
        val candidates = if (unreadIndex >= 0) parts.drop(unreadIndex + 1) else parts.drop(1)
        return candidates
            .firstOrNull { it.isNotBlank() && !it.matches(TIME) && it != "消息" }
            ?.let { robotCommandReason(it, isGroup) }
    }

    /** QQ 生成的互动记录可以触发既有互动回复，但不能成为个人档案。 */
    fun isSystemInteraction(text: String): Boolean {
        val value = text.trim().replace(" ", "")
        return isSystemCard(text) || POKE_RECORD.matches(value) ||
            (value.startsWith("你与") && value.contains("已完成") && value.contains("获得") && value.contains("查看详情"))
    }
}
