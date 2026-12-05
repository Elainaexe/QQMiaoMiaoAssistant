package com.miaomiao.assistant.pet

import org.junit.Assert.*
import org.junit.Test

class PetFramePolicyTest {
    @Test fun highRefreshFlightDoesNotRelayoutTheScoreEveryFrame() {
        val policy = PetFramePolicy()
        val updates = (0L..999L step 8L).count { policy.updateHud(it) }
        assertEquals(10, updates)
    }

    @Test fun firstFrameAfterIdleOrClockResetUpdatesImmediately() {
        val policy = PetFramePolicy()
        assertTrue(policy.updateHud(1000))
        assertFalse(policy.updateHud(1099))
        assertTrue(policy.updateHud(1100))
        assertTrue(policy.updateHud(9000))
        assertTrue(policy.updateHud(0))
    }
}
