package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.*
import org.junit.Assert.*
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CountDownLatch

class AiMoneyBudgetTest {
    private val price = AiPriceTable.Price("0.5","2","8")
    private class Disk {
        var raw: String? = null
        var writable = true
        fun meter(clock: () -> Long = System::currentTimeMillis) = AiUsageMeter({ raw },{ if (writable) { raw=it; true } else false },clock)
    }
    private fun AiUsageMeter.ticket(amount: Long = 100_000, cap: Long = 1_000_000) = reserve(AiUsageKind.AUTO_REPLY,price,amount,cap).ticket!!

    @Test fun recoveryPlanPreservesCorruptJournalAndKeepsOnlyFourRecentBackups() {
        val old = (1L..5L).associate { "journal.broken.$it" to "backup-$it" }.toMutableMap<String,Any?>()
        old["journal"] = "{bad"
        val plan = AiBudgetPolicy.ledgerRecoveryPlan(old,5)
        assertEquals("journal.broken.6",plan.backupKey)
        assertEquals(listOf("journal.broken.1"),plan.removeKeys)
        assertEquals("{bad",old["journal"])
        assertEquals("{\"version\":1,\"days\":[],\"pending\":[]}",plan.emptyJournal)
        val collided = AiBudgetPolicy.ledgerRecoveryPlan(old + ("journal.broken.5" to "same"),5)
        assertEquals("journal.broken.6",collided.backupKey)
    }

    @Test fun tokenLabelsCompactLargeValuesAndOmitCompletelyUnknownUsage() {
        assertEquals("",AiUsageDisplay.tokenText(0,0,0))
        assertEquals("输入 5.6 万 / 输出 1,866 / 合计 5.8 万 token",AiUsageDisplay.tokenText(56_340,1_866,58_206))
        assertEquals("输入 1.20 亿 / 输出 2 / 合计 1.20 亿 token",AiUsageDisplay.tokenText(120_000_000,2,120_000_002))
    }

    @Test fun exampleLogUsesDiscountedInputPriceAndOutputPrice() {
        assertEquals(57_912L, AiPriceTable.costMicros(price,AiTokenUsage(56_340,1_866,58_206,46_464,9_876)))
        assertEquals("¥0.0579",AiPriceTable.money(57_912))
    }
    @Test fun decimalsNeverLoseMoneyAndAbsentCacheUsesMissPrice() {
        assertEquals(1L,AiPriceTable.costMicros(price,AiTokenUsage(1,0,1,1,0)))
        assertEquals(200L,AiPriceTable.costMicros(price,AiTokenUsage(100,0)))
        assertNull(AiPriceTable.costMicros(price,AiTokenUsage(total=100)))
        assertNull(AiPriceTable.costMicros(price,AiTokenUsage(10,2,cacheHit=11)))
        assertNull(AiPriceTable.costMicros(price,AiTokenUsage(10,2,cacheHit=4,cacheMiss=7)))
        assertEquals(170L,AiPriceTable.costMicros(price,AiTokenUsage(100,0,cacheMiss=80)))
    }
    @Test fun zeroRatesAreFreeButMissingRatesAreNot() {
        assertEquals(0L,AiPriceTable.costMicros(AiPriceTable.Price("0","0","0"),AiTokenUsage(100,100)))
        val meter=Disk().meter()
        assertNotNull(meter.reserve(AiUsageKind.AUTO_REPLY,null,0,1_000_000).reason)
        assertNull(meter.reserve(AiUsageKind.AUTO_REPLY,null,0,0).reason)
    }
    @Test fun validatesMoneyAndIsolatesEndpointModelAndPathsWithoutKeys() {
        assertEquals(100_000L,AiPriceTable.yuanMicros("0.1"))
        for (v in listOf("-1","NaN","Infinity","abc","","0.0000001","1000001")) assertNull(v,AiPriceTable.yuanMicros(v))
        assertEquals(AiPriceTable.key("https://EXAMPLE.com:443/v1/","a"),AiPriceTable.key("https://example.com/v1/chat/completions","a"))
        assertNotEquals(AiPriceTable.key("https://example.com/v1","a"),AiPriceTable.key("https://example.com/v2","a"))
        assertNotEquals(AiPriceTable.key("https://example.com/v1","a"),AiPriceTable.key("https://example.com/v1","b"))
        assertFalse(AiPriceTable.key("https://example.com/v1?key=secret","a").contains("secret"))
    }
    @Test fun reserveUsesWorstCacheRateWithHeadroom() {
        assertEquals(120_000L,AiPriceTable.reserveMicros(price,10_000,10_000))
        assertEquals(216L,AiPriceTable.reserveMicros(AiPriceTable.Price("10","2","8"),10,10))
    }
    @Test fun settlesActualUsageAndPersistsAcrossRestart() {
        val disk=Disk(); val meter=disk.meter(); val ticket=meter.ticket(); meter.sent(ticket)
        assertEquals(100_000L,meter.today().reserved)
        assertEquals(2800L,meter.settle(ticket,AiTokenUsage(1000,100,1100),200))
        meter.settle(ticket,AiTokenUsage(1000,100,1100),200)
        val restored=disk.meter().today()
        assertEquals(2800L,restored.costMicros); assertEquals(1L,restored.requests); assertEquals(0L,restored.reserved)
        assertEquals(1100L,restored.total); assertEquals(1L,restored.cacheUnknown)
    }
    @Test fun concurrentRequestsCannotEachSpendTheSameBalance() {
        val meter=Disk().meter(); val gate=CountDownLatch(1)
        val results=java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        val workers=(1..10).map { Thread { gate.await(); results.add(meter.reserve(AiUsageKind.REVIEW,price,600_000,1_000_000).ticket!=null) }.apply { start() } }
        gate.countDown(); workers.forEach { it.join() }
        assertEquals(1,results.count { it }); assertEquals(600_000L,meter.today().reserved)
    }
    @Test fun requestFailureDoesNotBecomeAnInventedBill() {
        val meter=Disk().meter(); val t=meter.ticket(); meter.sent(t); meter.settle(t,null,429)
        assertEquals(0L,meter.today().costMicros); assertEquals(0L,meter.today().uncertainMicros)
        assertEquals(1L,meter.today().attempts); assertEquals(0L,meter.today().requests)
    }
    @Test fun timeoutOrMissingUsageKeepsSeparateUncertainAllowance() {
        val meter=Disk().meter(); val t=meter.ticket(); meter.sent(t); meter.settle(t,null,-1)
        assertEquals(0L,meter.today().costMicros); assertEquals(100_000L,meter.today().uncertainMicros)
        assertEquals(1L,meter.today().unknownUsage)
        assertNotNull(meter.reserve(AiUsageKind.DIRECT_CHAT,price,950_000,1_000_000).reason)
    }
    @Test fun processDeathOnlyKeepsPotentiallyTransmittedReservations() {
        val disk=Disk(); val meter=disk.meter(); meter.ticket(); val sent=meter.ticket(); meter.sent(sent)
        val recovered=disk.meter().today()
        assertEquals(100_000L,recovered.uncertainMicros); assertEquals(0L,recovered.costMicros)
        assertEquals(0L,recovered.reserved); assertEquals(1L,recovered.unknownUsage)
    }
    @Test fun crossingMidnightDoesNotChargeOrRefundTheNextDay() {
        var now=SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.ROOT).parse("2026-11-28 23:59")!!.time
        val meter=Disk().meter { now }; val t=meter.ticket(); meter.sent(t)
        now+=120_000; val next=meter.ticket()
        meter.settle(t,AiTokenUsage(1000,100),200)
        assertEquals(0L,meter.today().costMicros); assertEquals(next.amount,meter.today().reserved)
        assertEquals(2800L,meter.recent(30).first { it.date==t.date }.costMicros)
    }
    @Test fun repricingCannotChangeAReservationAndResetWaitsForActiveRequests() {
        val meter=Disk().meter(); val t=meter.ticket(); meter.sent(t)
        assertFalse(meter.resetToday()); meter.settle(t,AiTokenUsage(1000,100),200)
        assertEquals(2800L,meter.today().costMicros)
        assertTrue(meter.resetToday()); assertEquals(0L,meter.today().costMicros)
    }
    @Test fun reservationUsesCapturedPriceAndManualLimitIsMoneyOnly() {
        val meter=Disk().meter()
        val old=meter.reserve(AiUsageKind.TRIAL,price,100_000,1_000_000).ticket!!
        val new=meter.reserve(AiUsageKind.DIRECT_CHAT,AiPriceTable.Price("10","10","10"),100_000,1_000_000).ticket!!
        meter.settle(old,AiTokenUsage(1000,100),200)
        meter.settle(new,AiTokenUsage(1000,100),200)
        assertEquals(13_800L,meter.today().costMicros)
        assertEquals("¥0.000001",AiPriceTable.money(1))
        assertNotNull(meter.reserve(AiUsageKind.AUTO_REPLY,price,10_000,20_000).reason)
        assertNotNull(meter.reserve(AiUsageKind.AUTO_REPLY,price,10_000,0).ticket)
    }
    @Test fun unreadableOrUnwritableLedgerFailsClosed() {
        val disk=Disk(); val meter=disk.meter(); disk.writable=false
        assertTrue(runCatching { meter.ticket() }.isFailure)
        assertTrue(runCatching { meter.today() }.isFailure)
        disk.raw="broken"; disk.writable=true
        assertTrue(runCatching { disk.meter().today() }.isFailure)
        assertEquals("broken",disk.raw)
    }
    @Test fun unknownPricesRemainVisibleAndPreventLaterBudgetBypass() {
        val meter=Disk().meter(); val t=meter.reserve(AiUsageKind.DIRECT_CHAT,null,0,0).ticket!!
        meter.sent(t); meter.settle(t,AiTokenUsage(1000,100),200)
        assertEquals(1L,meter.today().unpriced)
        assertNotNull(meter.reserve(AiUsageKind.TRIAL,price,100_000,1_000_000).reason)
    }
    @Test fun budgetStopStillAllowsMatchedRulesButNeverCannedFallback() {
        val input=ReplyInput(ruleMatched=true,mode=3,aiReady=true,aiCostBlockReason="金额不足",fallbackEnabled=true)
        assertEquals(ReplySource.RULE,ReplyPipeline.decide(input).source)
        assertEquals(ReplySource.NONE,ReplyPipeline.decide(input.copy(ruleMatched=false)).source)
        assertEquals(ReplySource.NONE,ReplyPipeline.decide(input.copy(groupRulesAllowed=false)).source)
        assertFalse(AiFailurePolicy.Failure(-4,"金额不足").countsAsServiceFailure)
        assertFalse(AiFailurePolicy.Failure(-4,"金额不足").permitsFallback)
    }
    @Test fun ledgerOnlyKeepsThirtyDaysAndSettingsSanitizerPreservesMoneySettings() {
        var now=System.currentTimeMillis(); val meter=Disk().meter { now }
        repeat(40) { val t=meter.ticket(); meter.settle(t,null,400); now+=86_400_000 }
        assertTrue(meter.recent(30).size<=30)
        val settings=mapOf("ai_budget_yuan" to "1","ai_price_table" to "{}")
        assertEquals(settings,BasicEditionPolicy.sanitizeForBasic(settings))
    }
}
