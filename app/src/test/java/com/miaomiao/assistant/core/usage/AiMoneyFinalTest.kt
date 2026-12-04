package com.miaomiao.assistant.core.usage

import org.junit.Assert.*
import org.junit.Test

class AiMoneyFinalTest {
    @Test fun unusedUnconfiguredServiceDoesNotCreateAnAmberBadge() {
        val day = AiUsageDay("2026-11-30")
        assertFalse(AiUsageDisplay.active(day,false))
        assertEquals(AiUsageDisplay.CardState.NORMAL,
            AiUsageDisplay.cardState(true,false,false,false,AiUsageDisplay.active(day,false)))
        assertTrue(AiUsageDisplay.active(day,true))
        assertEquals(AiUsageDisplay.CardState.UNKNOWN,
            AiUsageDisplay.cardState(true,false,false,false,AiUsageDisplay.active(day,true)))
    }

    @Test fun pastRequestsAndPendingChargesRemainVisibleAfterServiceIsDisabled() {
        val day = AiUsageDay("2026-11-30")
        for (used in listOf(day.copy(attempts=1),day.copy(requests=1),day.copy(reserved=1),day.copy(unknownUsage=1))) {
            assertTrue(AiUsageDisplay.active(used,false))
            assertEquals(AiUsageDisplay.CardState.UNKNOWN,
                AiUsageDisplay.cardState(true,false,used.unknownUsage>0,false,AiUsageDisplay.active(used,false)))
        }
        assertEquals(AiUsageDisplay.CardState.BROKEN,AiUsageDisplay.cardState(false,false,false,false,false))
        assertEquals(AiUsageDisplay.CardState.BLOCKED,AiUsageDisplay.cardState(true,true,false,false,false))
    }

    @Test fun loweringLimitToTenCentsWithNineCentsSpentIsEightyPercentTier() {
        val spent = 90_000L
        assertEquals(0,AiMoneyNoticePolicy.level(spent,1_000_000))
        assertEquals(80,AiMoneyNoticePolicy.level(spent,100_000))
        assertEquals(95,AiMoneyNoticePolicy.level(spent+5_000,100_000))
        assertFalse(AiMoneyNoticePolicy.shouldNotify(80,80))
    }

    @Test fun peakPriceReferenceOnlyAppliesToOfficialFlashEndpoints() {
        val expected=AiPriceTable.Price("0.04","2","8")
        for (path in listOf("","/","/v1","/v1/","/chat/completions","/v1/chat/completions")) {
            assertEquals(expected,AiPriceTable.officialFlashPeak("https://api.deepseek.com$path","deepseek-flash"))
        }
        for (model in listOf("deepseek-v4-flash","deepseek-v4-flash-vision-exp"))
            assertEquals(expected,AiPriceTable.officialFlashPeak("https://api.deepseek.com",model))
        assertEquals(expected,AiPriceTable.officialFlashPeak("https://API.DEEPSEEK.COM:443/v1"," deepseek-flash "))
    }

    @Test fun referenceCannotLeakOntoRelayProviderBridgeOrOtherModels() {
        for (base in listOf("http://api.deepseek.com","https://relay.example/v1","https://api.deepseek.com.evil.example",
            "https://name@api.deepseek.com","https://api.deepseek.com:8443","https://api.deepseek.com/proxy",
            "https://api.deepseek.com?account=x","https://api.deepseek.com#foo","astrbot://local","invalid"))
            assertNull(base,AiPriceTable.officialFlashPeak(base,"deepseek-flash"))
        for (model in listOf("deepseek-v4-pro","deepseek-chat","gpt-4o-mini","Flash",""))
            assertNull(model,AiPriceTable.officialFlashPeak("https://api.deepseek.com",model))
    }
}
