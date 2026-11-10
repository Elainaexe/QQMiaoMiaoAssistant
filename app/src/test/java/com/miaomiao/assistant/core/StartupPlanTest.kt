package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupPlanTest {
    @Test fun screenChoiceDoesNotDisableBrightHeartbeat() {
        val d = StartupPlan.decide(
            StartupSettings(false, true, false, true, false, ReplyChannel.JUMP)
        )
        assertFalse(d.keepScreenOff)
        assertTrue(d.scanList)
        assertTrue(d.startHeartbeat)
        assertTrue(d.pullQqToFront)
        assertEquals(null, d.blocker)
    }

    @Test fun inplaceAndStandbyScanIsRejected() {
        val d = StartupPlan.decide(
            StartupSettings(true, true, true, true, false, ReplyChannel.INPLACE)
        )
        assertEquals("就地回复不能同时开启挂机列表扫描", d.blocker)
    }

    @Test fun noTriggerIsRejected() {
        val d = StartupPlan.decide(
            StartupSettings(false, false, false, false, false, ReplyChannel.INPLACE)
        )
        assertEquals("没有选择任何触发方式", d.blocker)
    }

    @Test fun listScanIsIndependentFromScreenAndStaticHeartbeat() {
        val d = StartupPlan.decide(
            StartupSettings(false, true, false, false, false, ReplyChannel.JUMP)
        )
        assertFalse(d.keepScreenOff)
        assertTrue(d.scanList)
        assertTrue(d.startHeartbeat)
        assertTrue(d.pullQqToFront)
        assertEquals(null, d.blocker)
    }

    @Test fun inplaceListScanIsRejectedEvenWhenStaticHeartbeatIsOff() {
        val d = StartupPlan.decide(
            StartupSettings(false, true, false, false, false, ReplyChannel.INPLACE)
        )
        assertEquals("就地回复不能同时开启挂机列表扫描", d.blocker)
    }

    @Test fun screenOnlyRunIsAllowedWithoutTriggers() {
        val d = StartupPlan.decide(
            StartupSettings(true, false, false, false, false, ReplyChannel.INPLACE)
        )
        assertTrue(d.keepScreenOff)
        assertFalse(d.startHeartbeat)
        assertFalse(d.pullQqToFront)
        assertEquals(null, d.blocker)
    }
}
