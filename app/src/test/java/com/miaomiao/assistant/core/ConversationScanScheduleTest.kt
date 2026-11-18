package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.ConversationScanSchedule.Action
import org.junit.Assert.*
import org.junit.Test

class ConversationScanScheduleTest {
    @Test fun oldUnreadChatsCannotKeepOpeningAfterTheDownwardBudgetIsUsed() {
        val scan = ConversationScanSchedule()
        assertTrue(scan.returnBeforeCandidates(1000, false))
        assertFalse(scan.returnBeforeCandidates(2000, true))
        assertEquals(Action.SCAN_DOWN, scan.next(17000, true))
        scan.movedDown()
        assertFalse(scan.returnBeforeCandidates(19000, false))
        scan.movedDown()
        assertFalse(scan.returnBeforeCandidates(21000, false)) // 第二页先检查一次。
        assertTrue(scan.returnBeforeCandidates(22000, false)) // 再多旧未读也先回顶部。
        assertTrue(scan.returnBeforeCandidates(24000, false))
        assertFalse(scan.returnBeforeCandidates(26000, true))
    }

    @Test fun startupInTheMiddleReturnsUpBeforeExploringOldChats() {
        val scan = ConversationScanSchedule()
        assertEquals(Action.RETURN_TOP, scan.next(1000, false))
        assertEquals(Action.RETURN_TOP, scan.next(2000, false))
        assertEquals(Action.WATCH_TOP, scan.next(3000, true))
        assertEquals(Action.WATCH_TOP, scan.next(17999, true))
        assertEquals(Action.SCAN_DOWN, scan.next(18000, true))
    }

    @Test fun longListReturnsAfterTwoConfirmedPagesDespiteUnsupportedDirectJump() {
        val scan = ConversationScanSchedule()
        scan.next(1000, true)
        assertEquals(Action.SCAN_DOWN, scan.next(16000, true))
        scan.movedDown()
        assertEquals(Action.SCAN_DOWN, scan.next(18000, false))
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(20000, false))
        // 直接回顶被禁用一分钟时，调度仍要求向上返回，不能继续向下。
        assertEquals(Action.RETURN_TOP, scan.next(22000, false))
        assertEquals(Action.RETURN_TOP, scan.next(24000, false))
        assertEquals(Action.WATCH_TOP, scan.next(26000, true))
    }

    @Test fun missingMovementConfirmationStillLimitsTimeAwayFromTop() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1000)
        scan.next(16000, true)
        assertEquals(Action.SCAN_DOWN, scan.next(23999, false))
        assertEquals(Action.RETURN_TOP, scan.next(24000, false))
    }

    @Test fun currentPageChangesDoNotClearTopWatchButDoNotExtendItForever() {
        val scan = ConversationScanSchedule()
        scan.next(1000, true)
        assertEquals(Action.WATCH_TOP, scan.next(5000, false)) // 搜索行暂不可读、顶部新消息重排。
        assertEquals(Action.WATCH_TOP, scan.next(10000, true))
        assertEquals(Action.WATCH_TOP, scan.next(15999, false))
        assertEquals(Action.SCAN_DOWN, scan.next(16000, true))
    }

    @Test fun periodicDeepScanAllowsSixPagesThenReturnsToTop() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1000)
        scan.reachedTop(121000)
        assertEquals(Action.SCAN_DOWN, scan.next(136000, true))
        repeat(5) { index ->
            scan.movedDown()
            assertEquals(Action.SCAN_DOWN, scan.next(138000L + index * 2000, false))
        }
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(148000, false))
        scan.reachedTop(151000)
        assertEquals(Action.SCAN_DOWN, scan.next(166000, true))
        scan.movedDown(); scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(170000, false)) // 下一轮恢复短程。
    }

    @Test fun deepScanHasATimeBudgetEvenWhenTheListKeepsMoving() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1000)
        scan.reachedTop(121000)
        scan.next(136000, true)
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(156000, false))
    }

    @Test fun confirmedBottomAndOutsideNotificationInterruptDownwardScan() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1000)
        scan.next(16000, true)
        scan.requestTop()
        assertEquals(Action.RETURN_TOP, scan.next(17000, false))
        scan.reachedTop(20000)
        scan.next(35000, true)
        assertEquals(Action.RETURN_TOP, scan.next(36000, false, pendingOutsideViewport = true))
    }

    @Test fun resetDoesNotReusePreviousSessionsDepthOrTopHold() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1000)
        scan.next(16000, true)
        scan.movedDown()
        scan.reset()
        assertEquals(Action.RETURN_TOP, scan.next(17000, false))
        assertEquals(Action.WATCH_TOP, scan.next(18000, true))
    }

    @Test fun confirmedSinglePageCanKeepCheckingWithoutAnyScrollLoop() {
        val idle = ListScrollPolicy.IdleViewport()
        val scan = ConversationScanSchedule()
        idle.boundary("short", true, 1000)
        assertTrue(idle.boundary("short", false, 2000))
        scan.reachedTop(2000)
        assertTrue(idle.pausesScrolling("short", 40000))
        // 出现新行可重新检查长度，调度状态也可继续工作。
        assertFalse(idle.pausesScrolling("longer", 41000))
        assertEquals(Action.SCAN_DOWN, scan.next(41000, true))
    }
}
