package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProfileAlignmentTest {
    @Test
    fun keysStayWithinExpressionScope() {
        val keys = AiProfileAlignment.KEYS
        assertTrue(keys.containsAll(listOf(
            "persona", "ai_model", "ai_thinking_mode", "ai_thinking_effort", "ai_persona_preset"
        )))
        val forbidden = listOf(
            "api_key", "whitelist", "blacklist", "ai_memory", "achievement", "keystore", "token"
        )
        assertTrue(keys.none { key -> forbidden.any { key.contains(it) } })
        assertEquals(keys.size, keys.distinct().size)
    }
}
