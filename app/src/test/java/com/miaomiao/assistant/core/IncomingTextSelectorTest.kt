package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class IncomingTextSelectorTest {
    @Test fun latestMediaCannotResurrectOlderTextAndFreshTextStillWins() {
        for (media in listOf("[动画表情]", "表情[动画表情]", "[图片]", "@助手 [图片]")) {
            assertEquals(media, IncomingTextSelector.select(null, "旧消息", media, "旧预览")?.text)
            assertEquals(media, IncomingTextSelector.select(media, "旧消息", "旧消息", "旧预览")?.text)
            assertEquals("新来信", IncomingTextSelector.select("新来信", "旧消息", media, null)?.text)
            assertEquals("新的正文", IncomingTextSelector.select(null, "新的正文", "新的正文", media)?.text)
            assertEquals(false, AiGroupParticipation.decide(media, true, true).allowed)
            assertEquals(media, IncomingTextSelector.select(media, "旧消息", media, null)?.text)
        }
    }
    @Test fun systemCardAtTheLatestPositionCannotResurrectOldBubblesOrPreviews() {
        val card = "你们连续聊天7天，获得畅聊之火icon"
        assertEquals(null, IncomingTextSelector.select(null, "旧气泡", card, "旧预览"))
        assertEquals(null, IncomingTextSelector.select(card, "旧气泡", card, "旧预览"))
        assertEquals("真正新来信", IncomingTextSelector.select("真正新来信", "旧气泡", card, card)?.text)
        assertEquals("真正新来信", IncomingTextSelector.select(null, "真正新来信", "真正新来信", card)?.text)
        assertEquals(emptyList<String>(), UnreadMessageSelector.select(3, card, emptyList(), 1080, 2400))
    }

    @Test fun realPageBubbleBeatsTheStaleTransferReceiptFromTheLatestLog() {
        val receipt = "对方已成功接收文件\"miaomiao_history_20261015.txt\""
        val page = UnreadMessageSelector.latestIncoming(listOf(
            UnreadMessageSelector.Bubble("在干嘛呀", 1380, 100, 500)
        ), 1080, 2400)
        val result = IncomingTextSelector.select(null, page, "在干嘛呀", receipt)
        assertEquals("在干嘛呀", result?.text)
        assertEquals("chat_incoming", result?.source)
        assertEquals(null, IncomingTextSelector.select(receipt, receipt, receipt, receipt))
    }

    @Test fun notificationWins() = assertEquals("通知", IncomingTextSelector.select("通知", "页面", "最新", "预览")?.text)
    @Test fun chatLatestWinsOverStalePreview() {
        val result = IncomingTextSelector.select(null, null, "今日老婆", "欢迎语")
        assertEquals("今日老婆", result?.text)
        assertEquals("chat_latest_over_preview", result?.source)
    }

    @Test fun completeChatTextWinsOverShortBubbleFragment() {
        val result = IncomingTextSelector.select(null, "我喜欢你", "我喜欢你，我们在一起吧", "我喜欢你")
        assertEquals("我喜欢你，我们在一起吧", result?.text)
        assertEquals("chat_latest_over_page", result?.source)
    }

    @Test fun identicalLatestAndPreviewIsStillChatLatest() {
        assertEquals("同一句", IncomingTextSelector.select(null, null, "同一句", "同一句")?.text)
    }
}
