package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AchievementTrackerTest {
    @Test
    fun recoveryDoesNotDoubleCountCheckpointedRuntime() {
        val stats = AchievementStats(
            totalRunMs = 8_000L,
            runStartedAt = 1_000L,
            lastCheckpointAt = 7_000L,
            sessionReplies = 4,
            burstMax = 2
        )

        val recovered = AchievementTracker.recoverPreviousRunStats(stats)

        assertEquals(8_000L, recovered.totalRunMs)
        assertEquals(0L, recovered.runStartedAt)
        assertEquals(0L, recovered.lastCheckpointAt)
        assertEquals(4, recovered.burstMax)
        assertEquals(0, recovered.sessionReplies)
    }

    @Test
    fun forceNewRunFinalizesTimeAfterLastCheckpoint() {
        val stats = AchievementStats(
            totalRunMs = 8_000L,
            runStartedAt = 1_000L,
            lastCheckpointAt = 7_000L,
            sessionReplies = 4,
            burstMax = 2
        )

        val finalized = AchievementTracker.finalizeOpenRunStats(stats, now = 12_000L)

        assertEquals(13_000L, finalized.totalRunMs)
        assertEquals(0L, finalized.runStartedAt)
        assertEquals(0L, finalized.lastCheckpointAt)
        assertEquals(4, finalized.burstMax)
        assertEquals(0, finalized.sessionReplies)
    }
}
