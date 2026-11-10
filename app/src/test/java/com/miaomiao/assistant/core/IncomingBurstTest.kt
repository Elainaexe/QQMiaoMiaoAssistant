package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class IncomingBurstTest {
    private fun b(text: String, top: Int, left: Int = 80) = UnreadMessageSelector.Bubble(text, top, left, left + 160)
    private fun select(count: Int, preview: String, vararg bubbles: UnreadMessageSelector.Bubble) =
        UnreadMessageSelector.selectBurst(count, preview, bubbles.toList(), 1080, 2400)!!

    @Test fun anchoredUnreadBecomesOneOrderedUtterance() {
        val burst = select(2, "别发", b("旧的", 200), b("发个说说", 1300), b("别发", 1500))
        assertEquals(listOf("发个说说", "别发"), burst.texts)
        assertTrue(burst.complete)
        assertEquals(0, burst.missing)
        assertEquals("page_anchor", burst.evidence)
    }
    @Test fun stalePreviewMovesToTheLatestInsteadOfReadingOlderMessagesBeforeIt() {
        val burst = select(2, "旧预览", b("已读", 900), b("旧预览", 1200), b("新的", 1350))
        assertEquals(listOf("旧预览", "新的"), burst.texts)
        assertEquals("page_latest_over_preview", burst.evidence)
    }
    @Test fun absentPreviewCanUseAContiguousVisibleIncomingSuffix() {
        val burst = select(2, "已离屏", b("上轮回复", 400, 800), b("第一条", 1200), b("第二条", 1350))
        assertEquals(listOf("第一条", "第二条"), burst.texts)
        assertEquals("page_suffix", burst.evidence)
        assertFalse(burst.complete)
        assertNull(burst.missing)
        val prompt = AiPromptBuilder.messages("system", emptyList(), burst.latest, burst = burst)
        assertTrue(prompt.any { it.second.contains("未能确认=数量未知") })
    }
    @Test fun interleavedOutgoingLargeSpanAndOffscreenCannotProveABatch() {
        val interleaved = select(3, "第三条", b("第一条", 1000), b("第二条", 1150), b("我回的", 1200, 800), b("第三条", 1300))
        assertEquals(listOf("第三条"), interleaved.texts)
        assertFalse(interleaved.complete)
        assertEquals(2, interleaved.missing)
        assertEquals(1, select(2, "新的", b("旧的", 100), b("新的", 1800)).texts.size)
        assertEquals(1, select(2, "新的", b("屏幕外", -20), b("新的", 1800)).texts.size)
    }
    @Test fun capAndRepeatedTextKeepAccurateEvidence() {
        val burst = select(6, "在吗", *(0..5).map { b("在吗", 900 + it * 100) }.toTypedArray())
        assertEquals(5, burst.texts.size)
        assertFalse(burst.complete)
        assertEquals(1, burst.missing)
        assertEquals(5, burst.identified("list:123").occurrenceIds.distinct().size)
        assertNull(UnreadMessageSelector.selectBurst(2, "聊天设置", listOf(b("聊天设置", 1200)), 1080, 2400))
    }
    @Test fun unknownTypeOnlyAggregatesUnderTheExistingAllScopeAndGroupsStaySingle() {
        assertTrue(UnreadMessageSelector.batchReadable(false, "private"))
        assertTrue(UnreadMessageSelector.batchReadable(null, "all"))
        assertFalse(UnreadMessageSelector.batchReadable(null, "private"))
        assertFalse(UnreadMessageSelector.batchReadable(true, "all"))
    }
    @Test fun promptHasOneReplyInstructionAndAlwaysEndsWithTheLastCancellation() {
        val burst = IncomingBurst(listOf("发个说说", "臭肥鱼", "别发了"), evidence = "page_anchor", complete = true, missing = 0)
        val messages = AiPromptBuilder.messages("system", emptyList(), burst.latest, burst = burst)
        assertEquals("user" to "别发了", messages.last())
        assertEquals(burst.texts, messages.filter { it.first == "user" }.map { it.second })
        assertTrue(messages.any { it.first == "system" && it.second.contains("只回一条") && it.second.contains("以最后一条为准") })
    }
    @Test fun longBatchesCannotTruncateTheFinalIntentAndNeverExceedTheTextBudget() {
        val burst = IncomingBurst(listOf("前".repeat(2000), "旧".repeat(2000), "🐋".repeat(800) + "别发了"), evidence = "test", complete = true, missing = 0)
        val parts = burst.promptTexts()
        assertTrue(parts.sumOf { it.length } <= 500)
        assertTrue(parts.last().endsWith("别发了"))
        assertTrue(parts.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        assertTrue(burst.memoryText().endsWith("别发了"))
    }
}
