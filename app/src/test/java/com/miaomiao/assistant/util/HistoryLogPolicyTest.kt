package com.miaomiao.assistant.util

import org.junit.Assert.*
import org.junit.Test

class HistoryLogPolicyTest {
    @Test fun normalHistoryOnlyShowsReceiptsAndCompletedSendActionsEvenWithOldDetailedLogs() {
        val all = listOf("[12:00:00] 页面诊断：未知页面", "[12:00:01] 收到[测试群]：你好",
            "[12:00:02] 准备发送[测试群]：回复内容", "[12:00:03] AI 表达观察：字数=4",
            "[12:00:04] 发出[测试群]：你好喵", "[12:00:05] 自动回复失败：找不到发送按钮")
        assertEquals(listOf(all[1], all[4]), HistoryLogPolicy.visible(all, detailed = false))
        assertEquals(all, HistoryLogPolicy.visible(all, detailed = true))
        assertEquals("收到[测试 群]：你好", HistoryLogPolicy.message("收到", "测试\n群", "你好"))
    }

    @Test fun notificationAndPageScanDoNotDuplicateTheSameReceipt() {
        val p = HistoryReceiptPolicy()
        assertTrue(p.accept("测试群", "你好", "notification:1", 1000))
        assertFalse(p.accept("测试群", "你好", now = 1500))
        assertFalse(p.accept("测试群", "你好", "unread:1600:latest", 1600))
        assertFalse(p.accept("测试群", "你好", "notification:1", 30000))
        assertTrue(p.accept("测试群", "你好", "notification:2", 30001))
        assertTrue(p.accept("另一个群", "你好", "notification:2", 30002))
        assertTrue(p.accept("测试群", "新消息", now = 30003))
    }

    @Test fun pageReceiptBeforeNotificationStillRecognizesTheNextNewNotification() {
        val p = HistoryReceiptPolicy()
        assertTrue(p.accept("测试群", "你好", "unread:1000:latest", 1000))
        assertFalse(p.accept("测试群", "你好", "notification:1", 1500))
        assertTrue(p.accept("测试群", "你好", "notification:2", 2000))
    }

    @Test fun identicalMessagesWithoutOccurrenceEvidenceUseAShortWindowAndClearAllowsNewHistory() {
        val p = HistoryReceiptPolicy()
        assertFalse(p.accept("测试群", " ", now = 1))
        assertTrue(p.accept("测试群", "哈哈", now = 1000))
        assertFalse(p.accept("测试群", "哈哈", now = 2000))
        assertTrue(p.accept("测试群", "哈哈", now = 12001))
        p.clear()
        assertTrue(p.accept("测试群", "哈哈", now = 12002))
    }

    @Test fun receiptHistoryDoesNotGrowWithoutBound() {
        val p = HistoryReceiptPolicy()
        for (i in 0..512) assertTrue(p.accept("测试$i", "你好", "same", i.toLong()))
        assertTrue(p.accept("测试0", "你好", "same", 1000))
        assertFalse(p.accept("测试512", "你好", "same", 1001))
    }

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
