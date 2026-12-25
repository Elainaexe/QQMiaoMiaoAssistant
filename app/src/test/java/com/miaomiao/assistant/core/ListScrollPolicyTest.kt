package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListScrollPolicyTest {
    @Test fun shortListRequiresCompleteCollectionEvidenceInsteadOfFilteredChatCount() {
        val rows = listOf(
            ListScrollPolicy.Item(0, 160, 280), ListScrollPolicy.Item(1, 280, 400),
            ListScrollPolicy.Item(2, 400, 520)
        )
        assertTrue(ListScrollPolicy.fitsViewport(3, rows, 160, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(20, rows, 160, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(3, rows.drop(1), 160, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(3, rows.map { it.copy(index = it.index + 5) }, 160, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(3, rows.map { it.copy(index = 0) }, 160, 1500))
    }

    @Test fun clippedOrInvalidRowsCannotProveListFitsOneScreen() {
        val row = ListScrollPolicy.Item(0, 160, 520)
        assertFalse(ListScrollPolicy.fitsViewport(1, listOf(row), 170, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(1, listOf(row), 160, 500))
        assertFalse(ListScrollPolicy.fitsViewport(1, listOf(row.copy(bottom = 160)), 160, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(0, emptyList(), 160, 1500))
        assertFalse(ListScrollPolicy.fitsViewport(1, listOf(row), 1500, 160))
    }

    @Test fun bothBoundariesOnSameViewportPauseGesturesForOneMinute() {
        val idle = ListScrollPolicy.IdleViewport()
        assertFalse(idle.boundary("short-list", true, 1000))
        assertFalse(idle.pausesScrolling("short-list", 1500))
        assertTrue(idle.boundary("short-list", false, 2000))
        assertTrue(idle.pausesScrolling("short-list", 61999))
        assertFalse(idle.pausesScrolling("short-list", 62000))
    }

    @Test fun differentTopAndBottomAreNotAShortListAndViewportChangesReleaseHold() {
        val idle = ListScrollPolicy.IdleViewport()
        idle.boundary("bottom", true, 1000)
        assertFalse(idle.boundary("top", false, 2000))
        assertFalse(idle.pausesScrolling("top", 3000))
        idle.hold("top", 4000)
        assertTrue(idle.pausesScrolling("top", 5000))
        assertFalse(idle.pausesScrolling("new-row", 6000))
        assertFalse(idle.pausesScrolling("top", 7000))
        idle.hold("top", 8000)
        idle.reset()
        assertFalse(idle.pausesScrolling("top", 9000))
        assertFalse(idle.boundary("top", false, 10000))
    }

    @Test fun temporarilyUnreadableViewportReleasesPendingScrollAfterTimeout() {
        val boundary = ListScrollPolicy.BoundaryConfirmation()
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("a", "a", 1000, 2500, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("a", "", 1000, 1000 + ListScrollPolicy.MAX_CONFIRM_MS - 1, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.UNOBSERVABLE,
            boundary.observe("a", "", 1000, 1000 + ListScrollPolicy.MAX_CONFIRM_MS, true, true, false))
        // Missing snapshots are not evidence for either edge on the next attempt.
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("a", "a", 7000, 7000 + ListScrollPolicy.SETTLE_MS, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.BOTTOM, boundary.observe("a", "a", 7000, 9000, true, true, false))
    }

    @Test fun fullWindowFallbackUsesAShortCentralGestureAwayFromAppletHeaderAndTabs() {
        val range = ListScrollPolicy.gestureRange(0, 2092, 0, 2344)!!
        assertEquals(836, range.top)
        assertEquals(1464, range.bottom)
        org.junit.Assert.assertTrue(range.top >= (2092 * 0.40f).toInt())
        org.junit.Assert.assertTrue(range.bottom <= (2092 * 0.70f).toInt())
        org.junit.Assert.assertTrue(range.bottom - range.top <= 2092 * 0.31f)
    }

    @Test fun gestureStaysInsideListAndUsesAbsoluteWindowCoordinates() {
        val list = ListScrollPolicy.gestureRange(0, 2400, 600, 1800)!!
        org.junit.Assert.assertTrue(list.top > 600 && list.bottom < 1800)
        val floating = ListScrollPolicy.gestureRange(800, 1800, 800, 1800)!!
        assertEquals(1200, floating.top)
        assertEquals(1500, floating.bottom)
        org.junit.Assert.assertNull(ListScrollPolicy.gestureRange(0, 0, 0, 2400))
        org.junit.Assert.assertNull(ListScrollPolicy.gestureRange(0, 2400, 2200, 2400))
    }

    @Test fun waitsForSettledSnapshotEvenWhenAnimationHasStarted() {
        assertEquals(ListScrollPolicy.Outcome.WAIT, ListScrollPolicy.observe("a", "b", 1000L, 1000L + ListScrollPolicy.SETTLE_MS - 1, true, true))
        assertEquals(ListScrollPolicy.Outcome.MOVED, ListScrollPolicy.observe("a", "b", 1000L, 1000L + ListScrollPolicy.SETTLE_MS, true, true))
    }

    @Test fun nodeAcknowledgementNeedsOneRealGestureBeforeClaimingBottom() {
        assertEquals(ListScrollPolicy.Outcome.RETRY_GESTURE, ListScrollPolicy.observe("a", "a", 1000L, 3000L, true, false))
        assertEquals(ListScrollPolicy.Outcome.BOTTOM, ListScrollPolicy.observe("a", "a", 1000L, 3000L, true, true))
    }

    @Test fun unchangedUpwardGestureDoesNotTriggerAnotherBottomReturn() {
        assertEquals(ListScrollPolicy.Outcome.REVERSE, ListScrollPolicy.observe("a", "a", 1000L, 3000L, false, true))
    }

    @Test fun acceptedButIneffectiveTopActionIsDetected() {
        assertEquals(ListScrollPolicy.Outcome.TOP_ACTION_FAILED,
            ListScrollPolicy.observe("a", "a", 1000L, 3000L, false, false, toTop = true))
    }

    @Test fun missingSnapshotIsNotFailureEvidence() {
        assertEquals(ListScrollPolicy.Outcome.WAIT, ListScrollPolicy.observe("a", "", 1000L, 3000L, true, true))
    }

    @Test fun unchangedNodeActionAndGestureConfirmBoundaryWithoutExtraSwipe() {
        val boundary = ListScrollPolicy.BoundaryConfirmation()
        assertEquals(ListScrollPolicy.Outcome.RETRY_GESTURE, boundary.observe("a", "a", 1000, 3000, true, false, false))
        assertEquals(ListScrollPolicy.Outcome.RETRY_GESTURE, boundary.observe("a", "a", 1000, 3500, true, false, false))
        assertEquals(ListScrollPolicy.Outcome.BOTTOM, boundary.observe("a", "a", 4000, 6000, true, true, false))
    }

    @Test fun directionAnchorAndRealMovementResetBoundaryEvidence() {
        val boundary = ListScrollPolicy.BoundaryConfirmation()
        fun observe(before: String, after: String, at: Long, forward: Boolean = true) =
            boundary.observe(before, after, at, at + 2000, forward, true, false)
        assertEquals(ListScrollPolicy.Outcome.WAIT, observe("a", "a", 1000))
        assertEquals(ListScrollPolicy.Outcome.WAIT, observe("a", "a", 4000, false))
        assertEquals(ListScrollPolicy.Outcome.REVERSE, observe("a", "a", 7000, false))
        assertEquals(ListScrollPolicy.Outcome.WAIT, observe("b", "b", 10000, false))
        assertEquals(ListScrollPolicy.Outcome.MOVED, observe("b", "c", 13000, false))
        assertEquals(ListScrollPolicy.Outcome.WAIT, observe("b", "b", 16000, false))
        boundary.reset()
        assertEquals(ListScrollPolicy.Outcome.WAIT, observe("b", "b", 19000, false))
    }

    @Test fun missingAndUnsettledSnapshotsDoNotConsumeAnAttempt() {
        val boundary = ListScrollPolicy.BoundaryConfirmation()
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("a", "", 1000, 3000, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("a", "a", 4000, 4500, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("a", "a", 4000, 6000, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.BOTTOM, boundary.observe("a", "a", 7000, 9000, true, true, false))
    }

    @Test fun twoStableReadingsOfOneGestureConfirmBottomWithoutAnotherSwipe() {
        val boundary = ListScrollPolicy.BoundaryConfirmation()
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("bottom", "bottom", 1000, 2500, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.WAIT, boundary.observe("bottom", "bottom", 1000, 2999, true, true, false))
        assertEquals(ListScrollPolicy.Outcome.BOTTOM, boundary.observe("bottom", "bottom", 1000, 3000, true, true, false))
    }
}
