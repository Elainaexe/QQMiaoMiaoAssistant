package com.miaomiao.assistant.pet

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PetPhysicsTest {
    @Test fun releaseHasDeadZoneAndFiniteSoftSpeedCap() {
        assertNull(PetPhysics.release(10f, 10f, 20f, 20f))
        assertNull(PetPhysics.release(10f, 10f, Float.NaN, 100f))
        val fast = PetPhysics.release(10f, 10f, 8000f, -4000f)!!
        assertTrue(fast.vx > 0 && fast.vy < 0 && fast.speed < PetPhysics.MAX_SPEED)
    }
    @Test fun everyEdgeReflectsInsteadOfLeavingTheViewport() {
        for (state in listOf(PetPhysics.State(1f, 50f, -2000f, 0f), PetPhysics.State(99f, 50f, 2000f, 0f),
                PetPhysics.State(50f, 1f, 0f, -2000f), PetPhysics.State(50f, 99f, 0f, 2000f))) {
            val result = PetPhysics.step(state, .016f, 100f, 100f)
            assertTrue(result.state.x in 0f..100f && result.state.y in 0f..100f)
            assertTrue(result.impact > 0)
            if (state.vx != 0f) assertTrue(result.state.vx * state.vx < 0)
            else assertTrue(result.state.vy * state.vy < 0)
        }
    }
    @Test fun bouncesEventuallyRestWithoutFloorJitter() {
        var state = PetPhysics.State(10f, 10f, 1800f, -1000f)
        var resting = false
        repeat(6000) {
            val result = PetPhysics.step(state, 1f / 60f, 400f, 800f)
            state = result.state
            assertTrue(state.x in 0f..400f && state.y in 0f..800f)
            resting = result.resting
        }
        assertTrue(resting)
        assertEquals(0f, state.speed, .001f)
        assertEquals(800f, state.y, .001f)
    }
    @Test fun tinyScreenAndLongPauseRemainBounded() {
        val result = PetPhysics.step(PetPhysics.State(100f, 100f, 3600f, 3600f), 100f, 0f, 0f)
        assertEquals(0f, result.state.x, 0f)
        assertEquals(0f, result.state.y, 0f)
        assertTrue(result.resting)
    }
    @Test fun upstreamScoreRewardsSpeedAndSmallerBodiesOnlyAboveThreshold() {
        assertEquals(0, PetPhysics.score(399f, 240f))
        assertEquals(10, PetPhysics.score(1000f, 462f))
        assertTrue(PetPhysics.score(1000f, 160f) > PetPhysics.score(1000f, 400f))
        assertEquals(0, PetPhysics.score(Float.NaN, 160f))
    }
}
