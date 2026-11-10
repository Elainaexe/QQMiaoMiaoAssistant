package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEndpointTest {
    @Test fun buildsDeepSeekAndOpenAiCompatibleUrls() {
        assertEquals("https://api.deepseek.com/chat/completions", AiEndpoint.completionsUrl("https://api.deepseek.com"))
        assertEquals("https://api.deepseek.com/v1/chat/completions", AiEndpoint.completionsUrl("https://api.deepseek.com/v1/"))
        assertEquals("https://api.deepseek.com/chat/completions", AiEndpoint.completionsUrl("https://api.deepseek.com/chat/completions"))
        assertEquals("https://api.openai.com/v1/chat/completions", AiEndpoint.completionsUrl("https://api.openai.com/v1"))
    }

    @Test fun recognizesOnlyDeepSeekHost() {
        assertTrue(AiEndpoint.isDeepSeek("https://api.deepseek.com/v1"))
        assertFalse(AiEndpoint.isDeepSeek("https://api.openai.com/v1"))
        assertEquals("deepseek-chat", AiEndpoint.modelName("https://api.deepseek.com", "gpt-4o-mini"))
        assertEquals("deepseek-reasoner", AiEndpoint.modelName("https://api.deepseek.com", "deepseek-reasoner"))
    }
}
