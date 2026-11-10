package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SleepDecouplingTest {
    @Test fun screenAndScanningAreIndependent() {
        assertEquals(SleepDecision(false, false), SleepDecoupling.decide(false, false))
        assertEquals(SleepDecision(false, true), SleepDecoupling.decide(false, true))
        assertEquals(SleepDecision(true, false), SleepDecoupling.decide(true, false))
        assertEquals(SleepDecision(true, true), SleepDecoupling.decide(true, true))
    }
}
