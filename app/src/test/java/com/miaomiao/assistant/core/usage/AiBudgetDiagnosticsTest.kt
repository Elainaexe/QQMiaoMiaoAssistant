package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.AiTokenUsage
import org.junit.Assert.*
import org.junit.Test

class AiBudgetDiagnosticsTest {
    private val day = AiUsageDay("2026-12-03")
    private val price = AiPriceTable.Price("0", "2", "8")

    @Test fun warningCoversAllBudgetBlocksWithTheRelevantRecoveryAction() {
        assertNull(AiBudgetDiagnostics.warning(null))
        assertEquals(AiBudgetDiagnostics.Action.PRICE, AiBudgetDiagnostics.warning(AiBudgetDiagnostics.Stop.UNPRICED)!!.action)
        for (stop in listOf(AiBudgetDiagnostics.Stop.UNKNOWN, AiBudgetDiagnostics.Stop.EXHAUSTED, AiBudgetDiagnostics.Stop.RESERVE_LOW)) {
            val warning = AiBudgetDiagnostics.warning(stop)!!
            assertEquals(AiBudgetDiagnostics.Action.BUDGET, warning.action)
            assertTrue(warning.allowUnlimited)
        }
        assertTrue(AiBudgetDiagnostics.warning(AiBudgetDiagnostics.Stop.UNKNOWN)!!.message.contains("补价不会重算旧账"))
    }

    @Test fun brokenLedgerCannotBeFixedByOfferingToDisableTheLimit() {
        for (stop in listOf(AiBudgetDiagnostics.Stop.LEDGER_BROKEN, AiBudgetDiagnostics.Stop.SAVE_FAILED)) {
            val warning = AiBudgetDiagnostics.warning(stop)!!
            assertEquals(AiBudgetDiagnostics.Action.REBUILD, warning.action)
            assertFalse(warning.allowUnlimited)
        }
    }

    @Test fun warningDisappearsWhenReservationSettlesOrTheNextDayStarts() {
        var clock = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).parse("2026-12-03 12:00")!!.time
        var raw: String? = null
        val meter = AiUsageMeter({ raw }, { raw = it; true }, { clock })
        val ticket = meter.reserve(AiUsageKind.AUTO_REPLY, price, 100, 100).ticket!!
        fun warning() = AiBudgetDiagnostics.warning(AiBudgetDiagnostics.block(meter.today(), 100, true))
        assertEquals(AiBudgetDiagnostics.Stop.EXHAUSTED, AiBudgetDiagnostics.block(meter.today(), 100, true))
        assertNotNull(warning())
        meter.settle(ticket, AiTokenUsage(1, 1), 200)
        assertNull(warning())
        assertNotNull(AiBudgetDiagnostics.warning(AiBudgetDiagnostics.block(meter.today(), 1, true)))
        clock += 86_400_000L
        assertNull(AiBudgetDiagnostics.warning(AiBudgetDiagnostics.block(meter.today(), 1, true)))
    }

    @Test fun missingPriceIsAConfigurationProblemAndFreePricesAreValid() {
        assertTrue(AiBudgetDiagnostics.missingPrice(1_000_000, false))
        assertFalse(AiBudgetDiagnostics.missingPrice(0, false))
        assertFalse(AiBudgetDiagnostics.missingPrice(1_000_000, true))
        assertEquals(AiBudgetDiagnostics.Stop.UNPRICED, AiBudgetDiagnostics.block(day, 1_000_000, false))
        assertNull(AiBudgetDiagnostics.block(day, 0, false))
    }

    @Test fun unknownChargesAndSpentOrReservedBalanceHaveDifferentReasons() {
        assertEquals(AiBudgetDiagnostics.Stop.UNKNOWN, AiBudgetDiagnostics.block(day.copy(unpriced = 1), 100, true))
        assertEquals(AiBudgetDiagnostics.Stop.EXHAUSTED,
            AiBudgetDiagnostics.block(day.copy(costMicros = 50, uncertainMicros = 20, reserved = 30), 100, true))
        assertNull(AiBudgetDiagnostics.block(day.copy(costMicros = 50, reserved = 49), 100, true))
        assertNull(AiBudgetDiagnostics.block(day.copy(unpriced = 1), 0, false))
    }

    @Test fun requestReservationUsesTheSameStableReasonAsPreflight() {
        var raw: String? = null
        val meter = AiUsageMeter({ raw }, { raw = it; true })
        repeat(10) {
            assertEquals(AiBudgetDiagnostics.Stop.UNPRICED.reason,
                meter.reserve(AiUsageKind.AUTO_REPLY, null, 0, 100).reason)
        }
        val insufficient = meter.reserve(AiUsageKind.REVIEW, price, 101, 100)
        assertNull(insufficient.ticket)
        assertTrue(insufficient.reason!!.contains("budget_reserve_low"))
        val ticket = meter.reserve(AiUsageKind.DIRECT_CHAT, null, 0, 0).ticket!!
        meter.sent(ticket); meter.settle(ticket, AiTokenUsage(10, 2), 200)
        assertEquals(AiBudgetDiagnostics.Stop.UNKNOWN.reason,
            meter.reserve(AiUsageKind.AUTO_REPLY, price, 1, 100).reason)
    }

    @Test fun successAlwaysIncludesAnExplicitCostOrUnknownMarker() {
        val usage = AiTokenUsage(100, 10)
        assertTrue(AiBudgetDiagnostics.settlement(280, price, usage, 200).startsWith("费用=约¥"))
        assertTrue(AiBudgetDiagnostics.settlement(0, price, usage, 200).startsWith("费用=约¥0"))
        for (u in listOf(null, usage, AiTokenUsage(total = 110)))
            assertTrue(AiBudgetDiagnostics.settlement(null, null, u, 200).startsWith("费用=待确认"))
        assertTrue(AiBudgetDiagnostics.settlement(null, price, null, 200).startsWith("费用=待确认"))
    }

    @Test fun failedUnsentAndUncertainRequestsCannotBeReportedAsPaidBills() {
        assertTrue(AiBudgetDiagnostics.settlement(null, price, null, 429).startsWith("费用=未结算"))
        assertTrue(AiBudgetDiagnostics.settlement(null, price, null, 0).startsWith("费用=未发送"))
        assertTrue(AiBudgetDiagnostics.settlement(null, price, null, -1).startsWith("费用=待确认"))
    }

    @Test fun claudeUnknownCacheWritesStayVisibleInTheSettlementLog() {
        val usage = AiTokenUsage(100, 10, cacheWrite = 20)
        assertTrue(AiBudgetDiagnostics.settlement(null, price, usage, 200).contains("缓存写入未定价"))
        assertTrue(AiBudgetDiagnostics.settlement(100, price, usage, 200).contains("按较高写入价估算"))
    }
}
