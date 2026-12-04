package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class BasicAssistantTutorialTest {
    @Test fun pageAndFirstRunGuideShareTheSameNamedInstructions() {
        assertEquals(9, BasicAssistantTutorial.sections.size)
        assertTrue(BasicAssistantTutorial.sections.any { it.title == "群聊与记忆" })
        assertTrue(BasicAssistantTutorial.sections.any { it.title == "边界" })
        assertTrue(BasicAssistantTutorial.quickStart().contains("本版不含 AI 全自动接管"))
        assertTrue(BasicAssistantTutorial.quickStart().contains("AI 花费与金额上限"))
    }
}
