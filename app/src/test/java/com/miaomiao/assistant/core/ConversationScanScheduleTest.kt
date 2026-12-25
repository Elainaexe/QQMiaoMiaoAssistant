package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.ConversationScanSchedule.Action
import com.miaomiao.assistant.core.ConversationScanSchedule.Companion.DEEP_INTERVAL_MS
import com.miaomiao.assistant.core.ConversationScanSchedule.Companion.INITIAL_TOP_WATCH_MS
import com.miaomiao.assistant.core.ConversationScanSchedule.Companion.TOP_WATCH_MS
import org.junit.Assert.*
import org.junit.Test

class ConversationScanScheduleTest {
    @Test fun startupReadsVisibleCandidatesBeforeMovingAViewportThatOpenedLate() {
        val scan = ConversationScanSchedule()
        assertTrue(scan.startupScrollSettling(40_000))
        assertFalse(scan.returnBeforeCandidates(40_000, false))
        assertFalse(scan.returnBeforeCandidates(44_999, false))
        assertTrue(scan.returnBeforeCandidates(45_000, false))
        assertEquals(Action.RETURN_TOP, scan.next(45_000, false))
    }

    @Test fun startupAtTopWatchesWithoutScrollingAfterTheFirstReplyOrAListReorder() {
        val scan = ConversationScanSchedule()
        val topAt = 1_000L
        assertFalse(scan.returnBeforeCandidates(topAt, true))
        assertFalse(scan.returnBeforeCandidates(topAt + 25_000, false))
        assertEquals(Action.WATCH_TOP, scan.next(topAt + INITIAL_TOP_WATCH_MS - 1, false))
        assertEquals(Action.SCAN_DOWN, scan.next(topAt + INITIAL_TOP_WATCH_MS, true))
    }

    @Test fun firstTopReachedByReverseGestureAlsoGetsTheFullStartupWatch() {
        val scan = ConversationScanSchedule()
        scan.observeViewport(1_000)
        assertEquals(Action.RETURN_TOP, scan.next(6_000, false))
        val topAt = 8_000L
        scan.reachedTop(topAt)
        assertEquals(Action.WATCH_TOP, scan.next(topAt + INITIAL_TOP_WATCH_MS - 1, false))
        assertEquals(Action.SCAN_DOWN, scan.next(topAt + INITIAL_TOP_WATCH_MS, true))
    }

    @Test fun oldUnreadChatsCannotKeepOpeningAfterTheDownwardBudgetIsUsed() {
        val scan = ConversationScanSchedule()
        val start = 1_000L + INITIAL_TOP_WATCH_MS
        assertFalse(scan.returnBeforeCandidates(1_000, true))
        assertEquals(Action.SCAN_DOWN, scan.next(start, true))
        repeat(2) { index ->
            scan.movedDown()
            assertFalse(scan.returnBeforeCandidates(start + 2_000L * (index + 1), false))
        }
        assertTrue(scan.returnBeforeCandidates(start + 5_000, false))
        assertTrue(scan.returnBeforeCandidates(start + 7_000, false))
        assertFalse(scan.returnBeforeCandidates(start + 9_000, true))
    }

    @Test fun laterReturnsKeepTheNormalWatchAndStopWhenThePageBudgetIsUsed() {
        val scan = ConversationScanSchedule()
        scan.next(1_000, true)
        val returnAt = 1_000L + INITIAL_TOP_WATCH_MS + 4_000
        scan.requestTop()
        assertEquals(Action.RETURN_TOP, scan.next(returnAt - 1, false))
        assertEquals(Action.WATCH_TOP, scan.next(returnAt, true))
        val start = returnAt + TOP_WATCH_MS
        assertEquals(Action.WATCH_TOP, scan.next(start - 1, true))
        assertEquals(Action.SCAN_DOWN, scan.next(start, true))
        scan.movedDown()
        assertEquals(Action.SCAN_DOWN, scan.next(start + 2_000, false))
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(start + 4_000, false))
        assertEquals(Action.RETURN_TOP, scan.next(start + 6_000, false))
    }

    @Test fun missingMovementConfirmationStillLimitsTimeAwayFromTop() {
        val scan = ConversationScanSchedule()
        val start = 1_000L + INITIAL_TOP_WATCH_MS
        scan.reachedTop(1_000)
        scan.next(start, true)
        assertEquals(Action.SCAN_DOWN, scan.next(start + 7_999, false))
        assertEquals(Action.RETURN_TOP, scan.next(start + 8_000, false))
    }

    @Test fun periodicDeepScanAllowsSixPagesThenReturnsToNormalScan() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1_000)
        val deepStart = 1_000L + DEEP_INTERVAL_MS + TOP_WATCH_MS
        scan.reachedTop(deepStart - TOP_WATCH_MS)
        assertEquals(Action.SCAN_DOWN, scan.next(deepStart, true))
        repeat(5) { index ->
            scan.movedDown()
            assertEquals(Action.SCAN_DOWN, scan.next(deepStart + (index + 1) * 2_000L, false))
        }
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(deepStart + 12_000, false))
        scan.reachedTop(deepStart + 15_000)
        val nextScan = deepStart + 15_000 + TOP_WATCH_MS
        assertEquals(Action.SCAN_DOWN, scan.next(nextScan, true))
        scan.movedDown()
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(nextScan + 4_000, false))
    }

    @Test fun deepScanHasATimeBudgetEvenWhenTheListKeepsMoving() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1_000)
        val deepStart = 1_000L + DEEP_INTERVAL_MS + TOP_WATCH_MS
        scan.reachedTop(deepStart - TOP_WATCH_MS)
        scan.next(deepStart, true)
        scan.movedDown()
        assertEquals(Action.RETURN_TOP, scan.next(deepStart + 20_000, false))
    }

    @Test fun confirmedBottomAndOutsideNotificationInterruptDownwardScan() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1_000)
        val start = 1_000L + INITIAL_TOP_WATCH_MS
        scan.next(start, true)
        scan.requestTop()
        assertEquals(Action.RETURN_TOP, scan.next(start + 1_000, false))
        scan.reachedTop(start + 2_000)
        val nextScan = start + 2_000 + TOP_WATCH_MS
        scan.next(nextScan, true)
        assertEquals(Action.RETURN_TOP, scan.next(nextScan + 1_000, false, pendingOutsideViewport = true))
    }

    @Test fun resetClearsThePreviousViewportAndRestartsTheInitialWatch() {
        val scan = ConversationScanSchedule()
        assertFalse(scan.returnBeforeCandidates(1_000, true))
        scan.next(1_000L + INITIAL_TOP_WATCH_MS, true)
        scan.movedDown()
        scan.reset()
        assertFalse(scan.returnBeforeCandidates(80_000, false))
        assertTrue(scan.startupScrollSettling(84_999))
        assertEquals(Action.WATCH_TOP, scan.next(86_000, true))
    }

    @Test fun topWatchYieldsToDownwardSearchWhenNoLocalCandidateIsUsable() {
        val scan = ConversationScanSchedule()
        scan.reachedTop(1_000)
        assertEquals(Action.WATCH_TOP, scan.next(1_001, true))
        assertEquals(Action.SCAN_DOWN, scan.next(1_002, true, localCandidates = false))
    }

    @Test fun confirmedSinglePageCanKeepCheckingWithoutAnyScrollLoop() {
        val idle = ListScrollPolicy.IdleViewport()
        val scan = ConversationScanSchedule()
        idle.boundary("short", true, 1_000)
        assertTrue(idle.boundary("short", false, 2_000))
        scan.reachedTop(2_000)
        assertTrue(idle.pausesScrolling("short", 40_000))
        assertFalse(idle.pausesScrolling("longer", 62_000))
        assertEquals(Action.SCAN_DOWN, scan.next(2_000L + INITIAL_TOP_WATCH_MS, true))
    }
}
