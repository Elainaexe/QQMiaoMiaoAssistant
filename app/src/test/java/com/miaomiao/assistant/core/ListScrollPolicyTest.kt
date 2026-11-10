package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ListScrollPolicyTest {
    @Test fun fullWindowListDoesNotStartOnTitleOrBottomTabsFromLatestTrace() {
        val range = ListScrollPolicy.gestureRange(0, 2344, 0, 2344)!!
        org.junit.Assert.assertTrue(range.top > 235)
        org.junit.Assert.assertTrue(range.bottom < 2071)
        org.junit.Assert.assertTrue(range.bottom - range.top > 1000)
    }

    @Test fun gestureStaysInsideListAndUsesAbsoluteWindowCoordinates() {
        val list = ListScrollPolicy.gestureRange(0, 2400, 600, 1800)!!
        org.junit.Assert.assertTrue(list.top > 600 && list.bottom < 1800)
        val floating = ListScrollPolicy.gestureRange(800, 1800, 800, 1800)!!
        assertEquals(980, floating.top)
        assertEquals(1620, floating.bottom)
        org.junit.Assert.assertNull(ListScrollPolicy.gestureRange(0, 0, 0, 2400))
        org.junit.Assert.assertNull(ListScrollPolicy.gestureRange(0, 2400, 2200, 2400))
    }

    @Test fun waitsForSettledSnapshotEvenWhenAnimationHasStarted() {
        assertEquals(ListScrollPolicy.Outcome.WAIT, ListScrollPolicy.observe("a", "b", 1000L, 2000L, true, true))
        assertEquals(ListScrollPolicy.Outcome.MOVED, ListScrollPolicy.observe("a", "b", 1000L, 2500L, true, true))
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
