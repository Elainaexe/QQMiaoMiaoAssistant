package com.miaomiao.assistant.core.usage

import com.miaomiao.assistant.core.AiProtocol
import com.miaomiao.assistant.core.AiTokenUsage
import com.miaomiao.assistant.core.StructuredJson
import org.junit.Assert.*
import org.junit.Test

class ClaudeCachePricingTest {
    private fun usage(details: String = ""): AiTokenUsage {
        val raw = AiProtocol.Decoder("https://api.anthropic.com").decode("""{"content":[],"usage":{"input_tokens":10,"output_tokens":5,"cache_read_input_tokens":20,"cache_creation_input_tokens":8$details}}""")
        return AiBudgetPolicy.usage(StructuredJson.obj(raw)["usage"] as Map<*, *>)!!
    }
    private val both = AiPriceTable.Price("1","2","4","3","5")

    @Test fun oldThreeRatePricesReadWithoutMigrationAndKeepTheirCost() {
        val price = AiPriceTable.readPrice(mapOf("hit" to "1","miss" to "2","output" to "4"))
        assertNull(price.write); assertNull(price.writeHour)
        assertEquals(60L,AiPriceTable.costMicros(price,AiTokenUsage(30,5,35,20,10)))
        assertEquals(price,AiPriceTable.readPrice(AiPriceTable.priceEntry(price)))
    }
    @Test fun pricesRoundTripWithBothDurationsIncludingExplicitFreeZero() {
        assertEquals(both,AiPriceTable.readPrice(StructuredJson.obj(StructuredJson.encode(AiPriceTable.priceEntry(both)))))
        val zero = AiPriceTable.Price("0","0","0","0","0")
        assertEquals(0L,AiPriceTable.costMicros(zero,usage()))
    }
    @Test fun explicitFiveMinuteWriteIsNotAlsoChargedAtMissRate() {
        val u = usage(""", "cache_creation":{"ephemeral_5m_input_tokens":8,"ephemeral_1h_input_tokens":0}""")
        assertEquals(8L,u.cacheWrite); assertEquals(8L,u.cacheWrite5m); assertEquals(0L,u.cacheWrite1h)
        assertEquals(84L,AiPriceTable.costMicros(both,u)) // 20 read + 20 miss + 20 out + 24 write
        assertEquals(84L,AiPriceTable.costMicros(both.copy(writeHour=null),u))
    }
    @Test fun mixedDurationsUseSeparateActualPrices() {
        assertEquals(94L,AiPriceTable.costMicros(both,usage(""", "cache_creation":{"ephemeral_5m_input_tokens":3,"ephemeral_1h_input_tokens":5}""")))
    }
    @Test fun missingDurationRequiresBothPricesThenUsesHigherRate() {
        assertEquals(100L,AiPriceTable.costMicros(both,usage()))
        assertNull(AiPriceTable.costMicros(both.copy(writeHour=null),usage()))
        assertTrue(AiPriceTable.cacheWriteProblem(both.copy(writeHour=null),usage())!!.contains("未定价"))
    }
    @Test fun inconsistentCacheTotalsRemainUnconfirmedEvenWithPrices() {
        val u=usage(""", "cache_creation":{"ephemeral_5m_input_tokens":3,"ephemeral_1h_input_tokens":9}""")
        assertTrue(u.costUnavailable); assertNull(AiPriceTable.costMicros(both,u))
        assertNull(AiPriceTable.costMicros(both,AiTokenUsage(3,1,4,0,3,cacheWrite=4,cacheWrite5m=4,cacheWrite1h=0)))
    }
    @Test fun reserveUsesHighestWriteRateAndRequestPriceSnapshotSurvivesLaterEdit() {
        assertEquals(648L,AiPriceTable.reserveMicros(both,100,10)) // (100*5+10*4)*1.2
        var raw: String? = null
        val meter=AiUsageMeter({raw},{raw=it;true})
        var current = both
        val ticket=meter.reserve(AiUsageKind.DIRECT_CHAT,current,500,5000).ticket!!
        current=current.copy(write="900",writeHour="900")
        assertEquals("900",current.write)
        meter.sent(ticket); assertEquals(100L,meter.settle(ticket,usage(),200))
        assertEquals(0L,meter.today().uncertainMicros)
    }
    @Test fun missingPriceReasonSurvivesRestartAndNeverRepricesOldRequests() {
        var raw: String? = null
        val meter=AiUsageMeter({raw},{raw=it;true})
        val ticket=meter.reserve(AiUsageKind.DIRECT_CHAT,both.copy(write=null),500,5000).ticket!!
        meter.sent(ticket); assertNull(meter.settle(ticket,usage(),200))
        val loaded=AiUsageMeter({raw},{raw=it;true})
        assertEquals(1L,loaded.today().cacheWriteUnpriced); assertEquals(500L,loaded.today().uncertainMicros)
        val next=loaded.reserve(AiUsageKind.DIRECT_CHAT,both,500,5000).ticket!!
        loaded.sent(next); assertEquals(100L,loaded.settle(next,usage(),200))
        assertEquals(1L,loaded.today().unknownUsage); assertEquals(500L,loaded.today().uncertainMicros)
    }
    @Test fun streamingStartAndFinalUsageCarryCacheWriteDetailsWithoutDoubleCounting() {
        val decoder=AiProtocol.Decoder("https://api.anthropic.com")
        val first=decoder.decode("""{"type":"message_start","message":{"usage":{"input_tokens":10,"output_tokens":0,"cache_read_input_tokens":20,"cache_creation_input_tokens":8,"cache_creation":{"ephemeral_5m_input_tokens":3,"ephemeral_1h_input_tokens":5}}}}""",true)
        val start=AiBudgetPolicy.usage(StructuredJson.obj(first)["usage"] as Map<*, *>)!!
        assertNull(AiPriceTable.costMicros(both,start))
        val last=decoder.decode("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":5}}""",true)
        val finish=AiBudgetPolicy.usage(StructuredJson.obj(last)["usage"] as Map<*, *>)!!
        assertEquals(38L,finish.prompt); assertEquals(94L,AiPriceTable.costMicros(both,finish))
    }
}
