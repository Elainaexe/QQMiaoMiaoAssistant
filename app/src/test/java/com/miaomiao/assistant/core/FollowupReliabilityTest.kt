package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import com.miaomiao.assistant.util.HistoryLogPolicy

class FollowupReliabilityTest {
    private val persona = AiPersonaCatalog.resolve("natural")

    @Test fun lowerCapChangesOnlyTheUpperBoundAndPreservesOriginalDefaultDistribution() {
        assertEquals(mapOf(4 to 60, 2 to 30, 5 to 10), (0..99)
            .map { AiBubblePolicy.plan(true, 3, it).targetCount }.groupingBy { it }.eachCount())
        assertEquals(mapOf(4 to 100), (0..99)
            .map { AiBubblePolicy.plan(true, 5, it, maxBubbles = 4).targetCount }.groupingBy { it }.eachCount())
        assertEquals(1, AiBubblePolicy.plan(true, 1, 60, maxBubbles = 2).targetCount)
        assertEquals(1, AiBubblePolicy.plan(false, 5, 99, maxBubbles = 2).targetCount)
        assertEquals(2, AiBubblePolicy.normalizeLimit(-1))
        assertEquals(7, AiBubblePolicy.normalizeLimit(100))
    }

    @Test fun cappedDispatchMergesTextRatherThanDroppingTheRemainder() {
        val original = (1..7).joinToString("\n") { "完整的第${it}段内容" }
        val parts = AiBubblePolicy.split(original, true, 3)
        assertEquals(3, parts.size)
        assertEquals(original.replace("\n", ""), parts.joinToString("").replace("\n", ""))
    }

    @Test fun expiredDraftIsReportedExactlyOnceAndCounterReturnsToZero() {
        val events = mutableListOf<String>()
        val counts = mutableListOf<Int>()
        val store = InterruptedReplyStore({ chat, reason, count -> events += "$chat:$reason:$count" }, { counts += it })
        store.remember("甲", false, 1, persona, listOf("未发A", "未发B"), "INCOMING_CHANGED", 1000)
        assertEquals(2, counts.last())
        assertNotNull(store.peek("甲", false, 1, persona, 121000))
        assertNull(store.peek("甲", false, 1, persona, 121001))
        assertNull(store.peek("甲", false, 1, persona, 121002))
        assertEquals(1, events.size)
        assertEquals("甲:上一轮剩余草稿已超过2分钟:2", events.single())
        assertEquals(0, counts.last())
    }

    @Test fun personaRestartAndExplicitClearingHaveDistinctDiscardReasons() {
        for (reason in listOf("人格已改变", "助手已停止或重新启动", "已清空全部聊天记忆")) {
            val events = mutableListOf<String>()
            val store = InterruptedReplyStore({ _, why, _ -> events += why })
            store.remember("甲", false, 1, persona, listOf("候选"), "INCOMING_CHANGED", 1000)
            when (reason) {
                "人格已改变" -> store.peek("甲", false, 1, persona.copy(style = "changed"), 2000)
                "助手已停止或重新启动" -> store.peek("甲", false, 2, persona, 2000)
                else -> store.clearAll(reason)
            }
            assertEquals(listOf(reason), events)
        }
    }

    @Test fun capacityEvictionIsObservableAndNeverIncludesDraftBody() {
        val events = mutableListOf<String>()
        val store = InterruptedReplyStore({ _, reason, count -> events += "$reason:$count" })
        repeat(51) { store.remember("会话$it", false, 1, persona, listOf("私密正文"), "INCOMING_CHANGED", 1000) }
        assertEquals(listOf("缓存达到50个会话上限:1"), events)
        assertNull(store.peek("会话0", false, 1, persona, 2000))
    }

    @Test fun clearingAConsumedDraftDoesNotPretendItsContentWasLost() {
        val events = mutableListOf<String>()
        val store = InterruptedReplyStore({ _, reason, _ -> events += reason })
        store.remember("甲", false, 1, persona, listOf("候选"), "INCOMING_CHANGED", 1000)
        store.clear("甲", false)
        assertTrue(events.isEmpty())
    }

    @Test fun previewDoesNotOverwriteQqStatusAndOldFailureClearsAfterRealSuccess() {
        val status = AiRunStatus()
        status.record(false, 3, AiFailurePolicy.Failure(-2), 1000)
        status.record(true, 1, null, 2000)
        assertEquals(3, status.snapshot(2000)!!.requests)
        assertTrue(status.snapshot(2000)!!.summary().contains("次数已达上限"))
        status.record(false, 2, null, 3000)
        assertNull(status.snapshot(3000)!!.failure)
        assertTrue(status.snapshot(3000)!!.summary().contains("发送结果见处理历史"))
        assertNull(status.snapshot(603001))
        assertNull(status.snapshot(2999))
    }

    @Test fun draftDiscardNoticeIsVisibleWithoutEnablingDebugLogs() {
        val notice = "[10:20:30] AI 草稿清理[甲]：上一轮剩余草稿已超过2分钟"
        assertEquals(listOf(notice), HistoryLogPolicy.visible(listOf(notice, "[10:20:31] AI 上下文[甲]：详细信息"), false))
    }
}
