package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageDescriptionParserTest {
    @Test fun detectsGroupPreviewTextAfterImageOrSticker() {
        assertTrue(MessageDescriptionParser.hasTextAfterImageOrSticker("小鸟游星野: [图片]唔，这小姑娘是我同学"))
        assertTrue(MessageDescriptionParser.hasTextAfterImageOrSticker("甲: 表情[动画表情] 明天几点见"))
        assertFalse(MessageDescriptionParser.hasTextAfterImageOrSticker("甲: [图片][动画表情]"))
        assertFalse(MessageDescriptionParser.hasTextAfterImageOrSticker("甲: [图片][语音]"))
        assertNotNull(GroupMediaQuestionPolicy.reason("[图片]怎么样"))
    }

    @Test fun muteMetadataAfterTimestampCannotPolluteMentionMatchingOrFailureKeys() {
        val first = MessageDescriptionParser.unreadPreview("群, ,1条未读,甲: @助手 在干嘛,15:24,消息免打扰")
        val later = MessageDescriptionParser.unreadPreview("群, ,1条未读,甲: @助手 在干嘛,16:30,消息")
        assertEquals("甲: @助手 在干嘛", first)
        assertEquals(first, later)
        assertTrue(GroupMentionPolicy.matches(GroupSpeakerPolicy.preview(first)!!.body, "@助手 在干嘛"))
        assertEquals("甲: 这是,消息免打扰", MessageDescriptionParser.unreadPreview("群, ,1条未读,甲: 这是,消息免打扰,16:30,消息免打扰"))
        assertEquals("甲: 时间是,15:24,不是16点", MessageDescriptionParser.unreadPreview("群, ,1条未读,甲: 时间是,15:24,不是16点"))
    }
    @Test fun latestLogAchievementCardIsFilteredWithoutHidingOrdinaryDiscussions() {
        for (card in listOf("你们连续聊天7天，获得畅聊之火", "你们连续聊天7天，获得畅聊之火icon",
            " 你们连续聊天 7 天，获得畅聊之火 icon ", "你与彳亍已完成“摸摸头”，获得摸摸头icon，查看详情")) {
            assertTrue(card, MessageDescriptionParser.isSystemCard(card))
            assertFalse(card, ChatMemoryPolicy.safeText(card))
            assertNull(MessageDescriptionParser.trustedPrivatePreview("彳亍", "彳亍", card, false))
            // 列表摘要可能过期，仍允许进页确认真正的新消息。
            assertNull(MessageDescriptionParser.nonTextPreviewReason(card))
        }
        for (text in listOf("你们连续聊天7天，获得畅聊之火是什么意思？", "这个畅聊之火成就挺好看的",
            "我获得了成就", "[群公告]明晚八点集合", "你戳了戳我的伤心事", "为什么后面有icon")) {
            assertFalse(text, MessageDescriptionParser.isAutomaticReceipt(text))
            assertTrue(text, ChatMemoryPolicy.safeText(text))
        }
    }

    @Test fun transferReceiptsAreNotTrustedButOrdinaryFileDiscussionIsKept() {
        val receipt = "对方已成功接收文件\"miaomiao_history_20261015.txt\""
        assertTrue(MessageDescriptionParser.isFileTransferStatus(receipt))
        assertNull(MessageDescriptionParser.trustedPrivatePreview("彳亍", "彳亍", receipt, false))
        for (text in listOf("文件收到了吗", "文件里面写了什么", "你看一下 miaomiao_history_20261015.txt", "我已成功接收文件了，谢谢", "你已成功发送文件了吗？", "对方已成功接收文件这句话是什么意思", "对方已成功接收文件\"test.txt\"？")) {
            assertFalse(text, MessageDescriptionParser.isFileTransferStatus(text))
            assertEquals(text, MessageDescriptionParser.trustedPrivatePreview("彳亍", "彳亍", text, false))
        }
        // 回执预览可能过时，列表仍应允许进页核对真正的新来信。
        assertNull(MessageDescriptionParser.nonTextPreviewReason(receipt))
    }

    @Test fun qqInteractionExpiryNoticeIsNotAnIncomingMessage() {
        for (text in listOf(
            "你们的畅聊之火icon能量微弱，即将彻底消失，和他/她互发1",
            "你们的友谊之舟能量微弱，快去互发",
            "你与小火苗即将熄灭，重新点燃"
        )) {
            assertTrue(text, MessageDescriptionParser.isSystemNotice(text))
            assertTrue(text, MessageDescriptionParser.isAutomaticReceipt(text))
            assertNull(MessageDescriptionParser.trustedPrivatePreview("彳亍", "彳亍", text, false))
        }
        for (text in listOf(
            "畅聊之火怎么获得？",
            "他说“你们的畅聊之火要灭了”",
            "群公告：畅聊之火即将改版",
            "你们的畅聊之火能量微弱吗"
        )) {
            assertFalse(text, MessageDescriptionParser.isSystemNotice(text))
            assertFalse(text, MessageDescriptionParser.isAutomaticReceipt(text))
        }
    }

    @Test fun previewKeepsCommasInsideMessageInsteadOfReplyingToOneWord() {
        assertEquals("诶，没有这个指令哦~点击下方按钮试试吧！ 表情庆",
            MessageDescriptionParser.unreadPreview("伊蕾娜, ,诶，没有这个指令哦~点击下方按钮试试吧！ 表情庆,21:58"))
        assertEquals("你好,今晚吃饭吗？", MessageDescriptionParser.unreadPreview("小明, ,2条未读,你好,今晚吃饭吗？,22:00"))
        assertEquals("你好，今晚吃饭吗？", MessageDescriptionParser.unreadPreview("小明， ，2条未读，你好，今晚吃饭吗？，22：00"))
    }

    @Test fun changedListTextWithoutUnreadEvidenceCannotOverrideBubble() {
        assertNull(MessageDescriptionParser.trustedPrivatePreview("小明", "小明", "旧消息", false,
            hasIncomingEvidence = false))
    }

    @Test fun timestampAndNameplateChangesDoNotChangeIncomingPreview() {
        assertEquals(MessageDescriptionParser.unreadPreview("小明, ,你好,21:58"),
            MessageDescriptionParser.unreadPreview("小明, 铭牌,你好,22:00"))
        assertEquals(MessageDescriptionParser.unreadPreview("小明, ,你好,昨天"),
            MessageDescriptionParser.unreadPreview("小明, ,你好,今天"))
    }

    @Test fun interactionCardsAreRecognizedWithoutFilteringOrdinaryText() {
        assertTrue(MessageDescriptionParser.isSystemInteraction("彳亍 戳了戳你"))
        assertTrue(MessageDescriptionParser.isSystemInteraction("你与彳亍已完成“摸摸头”，获得摸摸头icon，查看详情"))
        assertFalse(MessageDescriptionParser.isSystemInteraction("你戳了戳我的伤心事"))
    }

    @Test fun unreadPreviewDropsDraftPrefix() {
        assertEquals("你好", MessageDescriptionParser.unreadPreview("彳亍, ,2条未读,草稿 你好,10:39"))
        assertEquals("你好", MessageDescriptionParser.unreadPreview("彳亍, ,草稿: 你好,10:39"))
    }
    @Test fun parsesPrivateMessageDescription() {
        assertEquals("下班了吗", MessageDescriptionParser.messageText("小明, 14:32, 下班了吗, 已读"))
    }

    @Test fun parsesChineseSeparatorsAndSingleCharacterBody() {
        assertEquals("嗯", MessageDescriptionParser.messageText("小明，14：32，嗯，已读"))
    }

    @Test fun ignoresStatusOnlyDescriptions() {
        assertEquals("", MessageDescriptionParser.messageText("14:32, 已读"))
    }

    @Test fun extractsTitleAndRejectsHeaderNoise() {
        assertEquals("小明", MessageDescriptionParser.titleText("小明, 3条未读"))
        assertEquals("", MessageDescriptionParser.titleText("3条未读, 小明"))
    }

    @Test fun extractsPrivateUnreadPreviewFromExportedLog() {
        val preview = MessageDescriptionParser.unreadPreview("彳亍, ,2条未读,在干嘛,20:01")
        assertEquals("在干嘛", preview)
        assertEquals("在干嘛", MessageDescriptionParser.trustedPrivatePreview("彳亍", "彳亍", preview, false))
        assertNull(MessageDescriptionParser.trustedPrivatePreview("其他人", "彳亍", preview, false))
        assertNull(MessageDescriptionParser.trustedPrivatePreview("彳亍", "彳亍", preview, true))
    }

    @Test fun trustedPreviewCanRejectRecentlySentAssistantText() {
        assertNull(
            MessageDescriptionParser.trustedPrivatePreview(
                "彳亍", "彳亍", "刚忙完手头的事", false,
                isAssistantSent = { it.startsWith("刚忙完") }
            )
        )
    }

    @Test fun rejectsChatChromeAsMessageBody() {
        assertTrue(MessageDescriptionParser.isChatUiText("彳亍的资料卡"))
        assertTrue(MessageDescriptionParser.isChatUiText("签到"))
        assertEquals("", MessageDescriptionParser.messageText("彳亍的资料卡, 已读"))
        assertEquals("", MessageDescriptionParser.unreadPreview("彳亍, ,2条未读,彳亍的资料卡,20:01"))
        assertEquals("在干嘛", MessageDescriptionParser.unreadPreview("彳亍, ,在干嘛,20:01"))
    }

    @Test fun rejectsUnstableChatTitles() {
        assertTrue(MessageDescriptionParser.isReliableChatTitle("彳亍"))
        assertTrue(!MessageDescriptionParser.isReliableChatTitle("10:52"))
        assertTrue(!MessageDescriptionParser.isReliableChatTitle("@衬你\n🎉 抓到一只新猪"))
        assertTrue(!MessageDescriptionParser.isReliableChatTitle("群名, ,1条未读,你好"))
    }

    @Test fun classifiesNonTextAndBotPreviewsBeforeOpening() {
        assertTrue(MessageDescriptionParser.nonTextPreviewReason("表情[动画表情]") != null)
        assertTrue(MessageDescriptionParser.nonTextPreviewReason("文件") != null)
        assertTrue(MessageDescriptionParser.nonTextPreviewReason("[图片]怎么样") != null)
        assertTrue(MessageDescriptionParser.nonTextPreviewReason("否: [图片]有谁能告诉我") != null)
        assertTrue(MessageDescriptionParser.nonTextPreviewReason("你好") == null)
        assertTrue(MessageDescriptionParser.robotCommandReason("今日老婆") != null)
        assertTrue(MessageDescriptionParser.robotCommandReason("🍪更多功能") != null)
        assertTrue(MessageDescriptionParser.robotCommandReason("普通聊天") == null)
        assertTrue(MessageDescriptionParser.robotCommandReasonFromDescription("伊蕾娜, ,1条未读,签到,10:00") != null)
        assertTrue(MessageDescriptionParser.robotCommandReasonFromDescription("伊蕾娜, ,签到,10:00") != null)
    }

    @Test fun bracketedMediaPreviewsAreFilteredWithAndWithoutUnreadBadge() {
        for (marker in listOf("[图片]", "[视频]", "[语音]", "[文件]", "[动画表情]", "[表情]")) {
            for (badge in listOf("", "2条未读,")) {
                val preview = MessageDescriptionParser.unreadPreview("小明, ,${badge}甲：${marker}附带文字,10:00")
                assertTrue(preview, MessageDescriptionParser.nonTextPreviewReason(preview) != null)
            }
        }
    }

    @Test fun ordinaryTextAboutMediaIsStillReplyable() {
        for (text in listOf("图片质量怎么样", "视频什么时候发给我", "文件路径是什么", "语音聊一会儿")) {
            assertNull(MessageDescriptionParser.nonTextPreviewReason(text))
        }
    }
}
