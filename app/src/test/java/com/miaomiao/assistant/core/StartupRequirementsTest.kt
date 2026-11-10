package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class StartupRequirementsTest {
    private fun decision(off: Boolean = false, scan: Boolean = true, heartbeat: Boolean = false, notification: Boolean = false) =
        StartupPlan.decide(StartupSettings(off, scan, false, heartbeat, notification, ReplyChannel.JUMP))

    @Test fun fakeOffAlwaysRequiresShellAndOverlayEvenWithoutAutoLock() {
        val requirements = StartupRequirements.of(decision(off = true), true, false, false, false)
        assertTrue(requirements.shizuku)
        assertTrue(requirements.overlay)
        assertTrue(requirements.accessibility)
    }

    @Test fun normalForegroundReplyDoesNotRequireShizukuOrOverlay() {
        val requirements = StartupRequirements.of(decision(), true, false, false, false)
        assertFalse(requirements.shizuku)
        assertFalse(requirements.overlay)
        assertTrue(requirements.accessibility)
    }

    @Test fun rewriteOnlyRequiresAccessibilityAndSendModeAlsoRequiresOverlay() {
        val automaticRewrite = StartupRequirements.of(decision(), false, true, false, false)
        val sendRewrite = StartupRequirements.of(decision(), false, true, true, false)
        assertTrue(automaticRewrite.accessibility)
        assertFalse(automaticRewrite.overlay)
        assertTrue(sendRewrite.overlay)
    }

    @Test fun notificationOnlyCannotRunWithoutNotificationAccess() {
        assertTrue(StartupRequirements.of(decision(scan = false, notification = true), true, false, false, false)
            .notificationAccessBlocking)
    }

    @Test fun notificationCanDegradeWhenAnotherDetectionSourceExists() {
        assertFalse(StartupRequirements.of(decision(notification = true), true, false, false, false).notificationAccessBlocking)
        assertFalse(StartupRequirements.of(decision(scan = false, heartbeat = true, notification = true), true, false, false, false)
            .notificationAccessBlocking)
    }

    @Test fun backgroundLoggingIsOptionalAndFakeOffAloneDoesNotNeedAccessibility() {
        val requirements = StartupRequirements.of(decision(off = true, scan = false), false, false, false, true)
        assertTrue(requirements.notificationAccess)
        assertFalse(requirements.notificationAccessBlocking)
        assertFalse(requirements.accessibility)
    }
}
