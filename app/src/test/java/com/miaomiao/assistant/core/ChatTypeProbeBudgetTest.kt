package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ChatTypeProbeBudgetTest {
    @Test fun repeatedFailuresDoNotKeepOpeningTheSameSettingsPage() {
        val budget = ChatTypeProbeBudget()
        budget.record("new chat", 1000)
        assertFalse(budget.available("new chat", 600_999))
        assertTrue(budget.available("new chat", 601_000))
        assertFalse(budget.available("new chat", 500))
    }
    @Test fun runLimitAndPerChatCooldownHaveSeparateLifetimes() {
        val budget = ChatTypeProbeBudget()
        repeat(5) { budget.record("chat-$it", 1000) }
        assertFalse(budget.available("sixth chat", 1001))
        budget.resetRun()
        assertTrue(budget.available("sixth chat", 1001))
        assertFalse(budget.available("chat-0", 1001))
    }
}
