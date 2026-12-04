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
        assertEquals("deepseek-flash", AiEndpoint.modelName("https://api.deepseek.com", "gpt-4o-mini"))
        assertEquals("deepseek-reasoner", AiEndpoint.modelName("https://api.deepseek.com", "deepseek-reasoner"))
    }

    @Test fun defaultsAndLegacyUpgradeUseFlashOnlyForTheOfficialProvider() {
        assertEquals("deepseek-flash", AiEndpoint.defaultModel(""))
        assertEquals("deepseek-flash", AiEndpoint.defaultModel("https://api.deepseek.com/v1"))
        assertEquals("gpt-4o-mini", AiEndpoint.defaultModel("https://custom.example/v1"))
        for (legacy in listOf("", "deepseek-chat", "gpt-4o-mini")) {
            assertEquals("deepseek-flash", AiEndpoint.migrateLegacyDefault("https://api.deepseek.com", legacy))
            assertEquals(legacy, AiEndpoint.migrateLegacyDefault("https://custom.example/v1", legacy))
        }
        assertEquals("deepseek-v4-pro", AiEndpoint.migrateLegacyDefault("https://api.deepseek.com", "deepseek-v4-pro"))
        assertEquals("deepseek-reasoner", AiEndpoint.migrateLegacyDefault("https://api.deepseek.com", "deepseek-reasoner"))
        assertEquals("my-model", AiEndpoint.migrateLegacyDefault("", "my-model"))
        assertEquals("deepseek-flash", AiEndpoint.migrateLegacyDefault("https://api.deepseek.com", "deepseek-flash"))
    }
}
