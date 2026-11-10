package com.miaomiao.assistant.util

import org.junit.Assert.*
import org.junit.Test

class HistoryLogPolicyTest {
    @Test fun memoryRetentionCanHoldAFullLongerSessionBeyondOldFourHundredEntries() {
        val recent = HistoryLogPolicy.tail((1..8000).asSequence().map { "日志 $it" }, HistoryLogPolicy.MEMORY_ENTRIES)
        assertEquals(5000, recent.size)
        assertEquals("日志 3001", recent.first())
        assertEquals("日志 8000", recent.last())
    }

    @Test fun chineseMultibyteLogsAreTrimmedByBytesAndKeepTheLatestEntries() {
        val recent = HistoryLogPolicy.tail(sequenceOf("较早记录", "汉字", "最新"), 10, 14)
        assertEquals(listOf("汉字", "最新"), recent)
        assertTrue(recent.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 } <= 14)
    }

    @Test fun anOversizedEntryDoesNotEraseTheEntireSessionOrSplitAnEmojiSurrogatePair() {
        val huge = "a".repeat(HistoryLogPolicy.ENTRY_CHARACTERS - 1) + "😂" + "x".repeat(20000)
        val recent = HistoryLogPolicy.tail(sequenceOf("之前记录", huge, "之后记录"))
        assertEquals(3, recent.size)
        assertEquals("之前记录", recent.first())
        assertEquals("之后记录", recent.last())
        assertTrue(recent[1].endsWith("…（单条日志过长，已截短）"))
        assertFalse(recent[1].contains('\uD83D'))
    }

    @Test fun rollingFileLimitsAndExportLimitAreBothEnforced() {
        val recent = HistoryLogPolicy.tail((1..25000).asSequence().map { "消息$it" }, maxBytes = 1024 * 1024)
        assertEquals(20000, recent.size)
        assertEquals("消息5001", recent.first())
        assertEquals("消息25000", recent.last())
        assertTrue(HistoryLogPolicy.tail(sequenceOf("a"), maxBytes = 1).isEmpty())
        assertTrue(HistoryLogPolicy.tail(sequenceOf("a"), maxEntries = 0).isEmpty())
    }

    @Test fun historyPagesHaveNoGapsAndDoNotRenderFiveThousandRowsAtOnce() {
        val all = (1..5000).map { "记录$it" }
        val pages = (0..16).map { HistoryLogPolicy.page(all, it) }
        assertTrue(pages.all { it.size <= 300 })
        assertEquals(all, pages.reversed().flatten())
        assertEquals(HistoryLogPolicy.page(all, 16), HistoryLogPolicy.page(all, 100))
        assertTrue(HistoryLogPolicy.page(emptyList(), 0).isEmpty())
    }

    @Test fun embeddedLineBreaksDoNotEvadeEntryCountLimits() {
        assertEquals("a ↵ b", HistoryLogPolicy.line("a\r\nb"))
        assertFalse(HistoryLogPolicy.line("a\nb").contains('\n'))
    }
}
