package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserTakeoverPolicyTest {
    @Test fun touchWinsEvenDuringSelfWriteEchoWindow() {
        val p = UserTakeoverPolicy()
        p.onSelfAction(1000)
        p.onUserActivity(1100, touch = true)
        assertTrue(p.state(1200, 3).yielding)
        p.onUserActivity(1500, touch = true)
        assertTrue(p.state(4400, 3).yielding)
        assertFalse(p.state(4500, 3).yielding)
    }

    @Test fun userActivityYieldsUntilGraceExpires() {
        val p = UserTakeoverPolicy()
        p.onUserActivity(1_000)
        assertTrue(p.state(3_999, 3).yielding)
        assertFalse(p.state(4_000, 3).yielding)
    }

    @Test fun selfActionWindowIgnoresSyntheticUserEvent() {
        val p = UserTakeoverPolicy()
        p.onSelfAction(1_000)
        p.onUserActivity(1_500)
        assertFalse(p.state(2_000, 3).yielding)
    }

    @Test fun activityAfterSelfWindowIsAccepted() {
        val p = UserTakeoverPolicy()
        p.onSelfAction(1_000)
        // Keep the boundary tied to the policy's own window instead of a hardcoded number,
        // so widening DEFAULT_SELF_HOLD_MS cannot silently turn this test red.
        val afterSelfWindow = 1_000 + UserTakeoverPolicy.DEFAULT_SELF_HOLD_MS + 1
        p.onUserActivity(afterSelfWindow)
        assertTrue(p.state(afterSelfWindow + 99, 3).yielding)
    }

    @Test fun activityInsideSelfWindowIsStillIgnored() {
        val p = UserTakeoverPolicy()
        p.onSelfAction(1_000)
        p.onUserActivity(1_000 + UserTakeoverPolicy.DEFAULT_SELF_HOLD_MS - 1)
        assertFalse(p.state(1_000 + UserTakeoverPolicy.DEFAULT_SELF_HOLD_MS + 100, 3).yielding)
    }

    @Test fun zeroGraceDisablesYielding() {
        val p = UserTakeoverPolicy()
        p.onUserActivity(1_000)
        assertFalse(p.state(1_100, 0).yielding)
    }

    @Test fun clockRollbackDoesNotExtendPauseForever() {
        val p = UserTakeoverPolicy()
        p.onUserActivity(10_000)
        assertFalse(p.state(1_000, 3).yielding)
    }
}
