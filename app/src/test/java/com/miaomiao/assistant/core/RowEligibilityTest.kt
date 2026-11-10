package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RowEligibilityTest {
    private val channel = Verdict("会话名含「频道」", VerdictSource.NAME)
    private val scope = Verdict("已知是群聊（记忆/名单），仅私聊模式", VerdictSource.SCOPE)

    @Test fun neverSkipReleasesScopeAndChannelButCannotOpenBrokenRows() {
        assertTrue(RowEligibility.isUsable(RowEligibility.Input("频道", false, channel, null, true)))
        assertTrue(RowEligibility.isUsable(RowEligibility.Input("频道", false, channel, scope, true)))
        assertFalse(RowEligibility.isUsable(RowEligibility.Input("频道", true, null, null, true)))
        assertFalse(RowEligibility.isUsable(RowEligibility.Input("频道", false, channel, null, false)))
    }

    @Test fun notificationUsesSameScopeChecksAsEveryCandidate() {
        val input = RowEligibility.Input("彳亍", false, null, null, false)
        assertTrue(RowEligibility.isNotificationCandidate(input))
        assertFalse(RowEligibility.isNotificationCandidate(input.copy(scopeVerdict = scope)))
        assertTrue(RowEligibility.isNotificationCandidate(input.copy(scopeVerdict = scope, neverSkipped = true)))
        assertFalse(RowEligibility.isNotificationCandidate(input.copy(isCooling = true)))
    }

    @Test fun pickerAndDiagnosticsShareOneRejectionOrder() {
        val input = RowEligibility.Input("测试会话", false, channel, scope, false, true)
        assertEquals("范围", RowEligibility.rejectReason(input))
        assertEquals("频道", RowEligibility.rejectReason(input.copy(scopeVerdict = null)))
        assertEquals("冷却", RowEligibility.rejectReason(input.copy(scopeVerdict = null, channelVerdict = null)))
        assertEquals("失败行", RowEligibility.rejectReason(input.copy(isBadRow = true)))
    }
}
