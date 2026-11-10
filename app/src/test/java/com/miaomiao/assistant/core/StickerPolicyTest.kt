package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class StickerPolicyTest {
    private val choose = object : Random() { override fun nextBits(bitCount: Int) = 0 }
    private val item = StickerItem("id", "id.png", listOf("笑死"), false, 1, "import", 1)
    private val ctx = StickerPolicy.Context(true, StickerPolicy.Form.TEXT_AND_STICKER, false, false, 2,
        AiChatStylePolicy.Move.BANTER, "好家伙")
    @Test fun disabledTextOnlySeriousAndEmergencyNeverProposeAnImage() {
        for (context in listOf(ctx.copy(enabled = false), ctx.copy(form = StickerPolicy.Form.TEXT_ONLY),
            ctx.copy(serious = true), ctx.copy(habit = 0), ctx.copy(move = AiChatStylePolicy.Move.URGENT_HELP))) {
            assertNull(StickerPolicy.choose(context, listOf(item), choose).item)
        }
        assertNull(StickerPolicy.choose(ctx, emptyList(), choose).item)
        assertNull(StickerPolicy.choose(ctx, listOf(item.copy(enabled = false)), choose).item)
    }
    @Test fun frequencyCapsBlockEvenWhenRandomWouldAlwaysChooseAnImage() {
        for (context in listOf(ctx.copy(repliesSinceSticker = 3), ctx.copy(hourCount = 8), ctx.copy(dayCount = 30))) {
            assertNull(StickerPolicy.choose(context, listOf(item), choose).item)
        }
    }
    @Test fun tagAndUsageSelectionIsDeterministicAndDoesNotCountAProposalAsASend() {
        val result = StickerPolicy.choose(ctx, listOf(item.copy(id = "old", usedCount = 5), item), choose)
        assertEquals(item, result.item)
        assertEquals(0, item.usedCount)
        assertTrue(result.reason.contains("仅提议"))
        assertEquals(StickerPolicy.Form.STICKER_ONLY,
            StickerPolicy.choose(ctx.copy(form = StickerPolicy.Form.STICKER_ONLY), listOf(item), choose).form)
        assertEquals(StickerPolicy.Form.TEXT_AND_STICKER,
            StickerPolicy.choose(ctx.copy(form = StickerPolicy.Form.STICKER_ONLY, reply = "这里有需要说完整的具体内容"), listOf(item), choose).form)
    }
    @Test fun fileMagicSeparatesRealFormatsFromEncryptedOrRenamedData() {
        assertEquals("gif", StickerStore.format("GIF89a".toByteArray()))
        assertEquals("webp", StickerStore.format("RIFFxxxxWEBP".toByteArray()))
        assertEquals("jpg", StickerStore.format(byteArrayOf(-1, -40, -1)))
        assertEquals("png", StickerStore.format(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)))
        assertNull(StickerStore.format("this is renamed.png".toByteArray()))
        assertNull(StickerStore.format(byteArrayOf()))
    }
    @Test fun incomingStickerImageAndUnsupportedMediaAreSeparated() {
        assertEquals(MessageDescriptionParser.MediaPreview.STICKER, MessageDescriptionParser.mediaPreview("学: [动画表情]"))
        assertEquals(MessageDescriptionParser.MediaPreview.STICKER, MessageDescriptionParser.mediaPreview("表情[感冒了]"))
        assertEquals(MessageDescriptionParser.MediaPreview.IMAGE, MessageDescriptionParser.mediaPreview("[图片]"))
        for (text in listOf("[文件]", "[语音]", "[视频]"))
            assertEquals(MessageDescriptionParser.MediaPreview.OTHER, MessageDescriptionParser.mediaPreview(text))
        assertNull(MessageDescriptionParser.mediaPreview("这个表情真好笑"))
    }
}

