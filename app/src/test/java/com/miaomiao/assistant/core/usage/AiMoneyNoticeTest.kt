package com.miaomiao.assistant.core.usage

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AiMoneyNoticeTest {
    @Test fun warningsHaveSeparateDailyThresholdsAndNeverRepeatAnEarlierLevel() {
        assertEquals(0,AiMoneyNoticePolicy.level(79,100))
        assertEquals(80,AiMoneyNoticePolicy.level(80,100))
        assertEquals(80,AiMoneyNoticePolicy.level(94,100))
        assertEquals(95,AiMoneyNoticePolicy.level(95,100))
        assertEquals(100,AiMoneyNoticePolicy.level(100,100))
        assertEquals(0,AiMoneyNoticePolicy.level(100,0))
        assertTrue(AiMoneyNoticePolicy.shouldNotify(80,0))
        assertFalse(AiMoneyNoticePolicy.shouldNotify(80,80))
        assertFalse(AiMoneyNoticePolicy.shouldNotify(80,95))
        assertTrue(AiMoneyNoticePolicy.shouldNotify(95,80))
        assertEquals(95,AiMoneyNoticePolicy.level(70+20+5,100))
    }
    @Test fun missingMoneyIsPendingEvenWhenSomeOtherRequestsHaveKnownCharges() {
        assertEquals("待确认",AiMoneyNoticePolicy.mainValue(AiUsageDay("2026-11-28"),false))
        assertEquals("待确认",AiMoneyNoticePolicy.mainValue(AiUsageDay("2026-11-28",requests=3,unknownUsage=3),true))
        assertEquals("待确认",AiMoneyNoticePolicy.mainValue(AiUsageDay("2026-11-28",costMicros=5000,unknownUsage=1),true))
        assertEquals("约 ¥0.0050",AiMoneyNoticePolicy.mainValue(AiUsageDay("2026-11-28",costMicros=5000),true))
        assertEquals("约 ¥0.0000",AiMoneyNoticePolicy.mainValue(AiUsageDay("2026-11-28"),true))
    }
    @Test fun cardStatePrioritizesBrokenAndStoppedOverMissingPrice() {
        assertEquals(AiUsageDisplay.CardState.BROKEN,AiUsageDisplay.cardState(false,true,true,false))
        assertEquals(AiUsageDisplay.CardState.BLOCKED,AiUsageDisplay.cardState(true,true,true,false))
        assertEquals(AiUsageDisplay.CardState.UNKNOWN,AiUsageDisplay.cardState(true,false,true,true))
        assertEquals(AiUsageDisplay.CardState.UNKNOWN,AiUsageDisplay.cardState(true,false,false,false))
        assertEquals(AiUsageDisplay.CardState.NORMAL,AiUsageDisplay.cardState(true,false,false,true))
    }
    @Test fun randomWarningsStayInTheirOwnStateAndUseActualCounts() {
        val random=Random(42)
        val low=(1..50).map { AiMoneyCopy.pick(AiMoneyCopy.Scene.LOW,random=random) }.toSet()
        assertTrue(low.size>1)
        assertTrue(low.none { it.contains("待确认") || it.contains("已用完") })
        val unknown=(1..50).map { AiMoneyCopy.pick(AiMoneyCopy.Scene.UNKNOWN,23,random) }
        assertTrue(unknown.any { it.contains("23 次") })
        assertTrue(unknown.none { it.contains("{N}") || it.contains("3 次请求没把") })
        val blocked=(1..50).map { AiMoneyCopy.pick(AiMoneyCopy.Scene.BLOCKED_PRICE,random=random) }
        assertTrue(blocked.all { it.contains("价格") || it.contains("填价") })
    }
}
