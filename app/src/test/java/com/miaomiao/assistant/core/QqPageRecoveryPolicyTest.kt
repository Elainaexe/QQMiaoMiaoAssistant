package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import com.miaomiao.assistant.core.QqPageRecoveryPolicy.Action.*
import com.miaomiao.assistant.core.QqPageRecoveryPolicy.Kind.*

class QqPageRecoveryPolicyTest {
    @Test fun profileHasOnlyOneSemanticReturnAndOneLaunchThenStaysPaused() {
        val p = QqPageRecoveryPolicy()
        assertEquals(WAIT, p.observe(PROFILE, "panel", 0).action)
        assertEquals(WAIT, p.observe(PROFILE, "panel", 1499).action)
        assertEquals(SEMANTIC_BACK, p.observe(PROFILE, "panel", 1500).action)
        assertEquals(WAIT, p.observe(PROFILE, "panel", 3499).action)
        assertEquals(LAUNCH_QQ, p.observe(PROFILE, "panel", 3500).action)
        assertEquals(PAUSE, p.observe(PROFILE, "panel", 5500).action)
        assertEquals(PAUSE, p.observe(PROFILE, "panel", 60_000).action)
    }

    @Test fun changingUnknownPageAndMissingRootCannotRefreshTheBudget() {
        val p = QqPageRecoveryPolicy()
        p.observe(UNKNOWN, "loading", 0)
        assertEquals(SEMANTIC_BACK, p.observe(UNKNOWN, "loading", 1500).action)
        p.observe(PROFILE, "panel", 3500)
        assertEquals(LAUNCH_QQ, p.observe(PROFILE, "panel", 5000).action)
        p.observe(ROOT_MISSING, "missing", 7000)
        assertEquals(PAUSE, p.observe(ROOT_MISSING, "missing", 9000).action)
        p.observe(UNKNOWN, "other", 15_000)
        assertEquals(PAUSE, p.observe(UNKNOWN, "other", 16_500).action)
    }

    @Test fun missingRootLaunchesWithBackoffAndNeverRequestsBack() {
        val p = QqPageRecoveryPolicy()
        p.observe(ROOT_MISSING, "missing", 0)
        assertEquals(LAUNCH_QQ, p.observe(ROOT_MISSING, "missing", 1500).action)
        assertEquals(WAIT, p.observe(ROOT_MISSING, "missing", 5499).action)
        assertEquals(LAUNCH_QQ, p.observe(ROOT_MISSING, "missing", 5500).action)
        assertEquals(PAUSE, p.observe(ROOT_MISSING, "missing", 9500).action)
    }

    @Test fun aSingleReadyFrameDoesNotResetButStableRecoveryDoes() {
        val p = QqPageRecoveryPolicy()
        p.observe(PROFILE, "panel", 0)
        p.observe(PROFILE, "panel", 1500)
        assertFalse(p.observe(READY, "", 2000).recovered)
        assertEquals(LAUNCH_QQ, p.observe(PROFILE, "panel", 3500).action)
        p.observe(READY, "", 4000)
        assertTrue(p.observe(READY, "", 5500).recovered)
        p.observe(PROFILE, "panel", 6000)
        assertEquals(WAIT, p.observe(PROFILE, "panel", 7500).action)
        assertEquals(SEMANTIC_BACK, p.observe(PROFILE, "panel", 11_500).action)
    }

    @Test fun aRootRecoveryThatRevealsThePanelCanStillUseItsSemanticClose() {
        val p = QqPageRecoveryPolicy()
        p.observe(ROOT_MISSING, "missing", 0)
        assertEquals(LAUNCH_QQ, p.observe(ROOT_MISSING, "missing", 1500).action)
        p.observe(PROFILE, "panel", 3500)
        assertEquals(SEMANTIC_BACK, p.observe(PROFILE, "panel", 5000).action)
        assertEquals(PAUSE, p.observe(PROFILE, "panel", 7000).action)
    }

    @Test fun userActivityRequiresFreshStabilityWithoutRestoringTheBudget() {
        val p = QqPageRecoveryPolicy()
        p.observe(UNKNOWN, "page", 0)
        p.observe(UNKNOWN, "page", 1500)
        p.defer()
        assertEquals(WAIT, p.observe(UNKNOWN, "page", 6000).action)
        assertEquals(LAUNCH_QQ, p.observe(UNKNOWN, "page", 7500).action)
    }

    @Test fun wordsInChatAndNonBottomMessageTextDoNotProveAnAccountPanel() {
        val nodes = listOf("相册", "收藏", "钱包", "消息").mapIndexed { index, text ->
            ChatPageReader.Node(ChatPageReader.Bounds(30, 300 + index * 100, 600, 350 + index * 100), text = text)
        }
        assertNull(QqProfilePolicy.detect(nodes, 1080, 2344, hasChatInput = true, hasBottomNavigation = false))
        assertNull(QqProfilePolicy.detect(nodes, 1080, 2344, hasChatInput = false, hasBottomNavigation = true))
        assertNotNull(QqProfilePolicy.detect(nodes, 1080, 2344, hasChatInput = false, hasBottomNavigation = false))
        assertNull(QqProfilePolicy.detect(nodes.map { it.copy(visible = false) }, 1080, 2344, false, false))
        assertNull(QqProfilePolicy.detect(nodes.take(1).map { it.copy(description = "相册 收藏 钱包") }, 1080, 2344, false, false))
    }

    @Test fun selfCausedExitCanBeCorrectedOnlyOnceWithinFiveSeconds() {
        val p = QqRecoveryExitPolicy()
        p.arm(1000, 4)
        assertTrue(p.consume(2000, 4, false))
        assertFalse(p.consume(3000, 4, false))
        p.arm(4000, 4)
        assertFalse(p.consume(9001, 4, false))
    }

    @Test fun correctionOfAnAssistantExitConsumesTheLastRecoveryAttempt() {
        val p = QqPageRecoveryPolicy()
        p.observe(PROFILE, "panel", 0)
        p.observe(PROFILE, "panel", 1500)
        assertTrue(p.reserveExitCorrection(2000))
        assertFalse(p.reserveExitCorrection(2500))
        assertEquals(PAUSE, p.observe(PROFILE, "panel", 4000).action)
    }

    @Test fun actualUserTouchOrTakeoverAlwaysPreventsExitCorrection() {
        val p = QqRecoveryExitPolicy()
        p.arm(1000, 4)
        assertFalse(p.consume(2000, 5, false))
        p.arm(3000, 5)
        assertFalse(p.consume(4000, 5, true))
        p.arm(6000, 5)
        assertFalse(p.consume(5000, 5, false))
    }
}
