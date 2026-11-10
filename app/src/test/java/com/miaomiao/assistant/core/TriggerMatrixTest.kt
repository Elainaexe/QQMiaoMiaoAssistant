package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerMatrixTest {
    @Test fun currentPageCannotUseJumpChannel() {
        assertTrue(TriggerMatrix.allowed(TriggerSource.CURRENT_PAGE, ReplyChannel.INPLACE))
        assertFalse(TriggerMatrix.allowed(TriggerSource.CURRENT_PAGE, ReplyChannel.JUMP))
        assertTrue(TriggerMatrix.allowed(TriggerSource.HEARTBEAT, ReplyChannel.JUMP))
        assertTrue(TriggerMatrix.allowed(TriggerSource.NOTIFICATION, ReplyChannel.JUMP))
    }
}
