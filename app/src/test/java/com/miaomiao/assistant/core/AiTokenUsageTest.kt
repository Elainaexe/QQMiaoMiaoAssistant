package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiTokenUsageTest {
    @Test fun readsDeepSeekUsageIncludingTrueZero() {
        val usage = AiTokenUsage.parse(mapOf("prompt_tokens" to 1200, "completion_tokens" to 30,
            "total_tokens" to 1230L, "prompt_cache_hit_tokens" to 0, "prompt_cache_miss_tokens" to 1200))
        assertEquals(1200L, usage.prompt)
        assertEquals(30L, usage.completion)
        assertEquals(1230L, usage.total)
        assertEquals(0L, usage.cacheHit)
        assertEquals(1200L, usage.cacheMiss)
        assertTrue(usage.summary().contains("命中0/未命中1200"))
    }
    @Test fun absentInvalidAndNegativeNumbersAreUnknown() {
        val usage = AiTokenUsage.parse(mapOf("prompt_tokens" to -1, "completion_tokens" to "oops", "total_tokens" to 1.5))
        assertEquals(AiTokenUsage(), usage)
        assertTrue(usage.summary().contains("命中未返回"))
    }
    @Test fun supportsCompatibleCachedDetailsWithoutInventingMisses() {
        assertEquals(64L, AiTokenUsage.parse(emptyMap(), 64).cacheHit)
        assertNull(AiTokenUsage.parse(emptyMap(), 64).cacheMiss)
        assertEquals(0L, AiTokenUsage.parse(mapOf("prompt_cache_hit_tokens" to "0"), 64).cacheHit)
    }
}
