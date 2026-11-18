package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementTrackerTest {
    @Test
    fun everyAchievementCanResetWithoutErasingOtherUnlocksOrLifetimeTotals() {
        val stats = AchievementStats(totalReplies = 600, totalRunMs = 99 * AchievementCatalog.HOUR_MS,
            aiReplies = 80, namedOnce = true, genshinLaunched = true)
        val unlocked = AchievementCatalog.all.associate { it.id to 1000L }
        val data = AchievementTracker.Data(stats, unlocked)
        AchievementCatalog.all.forEach { achievement ->
            val reset = AchievementTracker.resetAchievement(data, achievement.id, now = 2000L)
            assertEquals(stats, reset.stats)
            assertEquals(unlocked - achievement.id, reset.unlocked)
            assertEquals(setOf(achievement.id), reset.individualStats.keys)
            assertEquals(0, reset.individualStats.getValue(achievement.id).totalReplies)
            assertEquals(0L, reset.individualStats.getValue(achievement.id).totalRunMs)
        }
    }

    @Test
    fun cumulativeReplyAchievementRequiresNewProgressRatherThanImmediatelyUnlockingAgain() {
        val now = 1_800_000_000_000L
        val base = AchievementTracker.Data(AchievementStats(totalReplies = 600), mapOf("reply_50" to 1000L))
        var data = AchievementTracker.resetAchievement(base, "reply_50", now)
        fun eligible() = AchievementCatalog.newlyEligible(data.stats, AchievementInputs(),
            data.unlocked.keys, data.individualStats).any { it.id == "reply_50" }
        assertFalse(eligible())
        repeat(49) {
            data = AchievementTracker.updateData(data, now) {
                it.copy(stats = it.stats.copy(totalReplies = it.stats.totalReplies + 1))
            }
        }
        assertFalse(eligible())
        assertEquals(649, data.stats.totalReplies)
        assertEquals(49, data.individualStats.getValue("reply_50").totalReplies)
        data = AchievementTracker.updateData(data, now) {
            it.copy(stats = it.stats.copy(totalReplies = it.stats.totalReplies + 1))
        }
        assertTrue(eligible())
    }

    @Test
    fun resettingAnotherAchievementPreservesExistingIndependentProgress() {
        val now = 1_800_000_000_000L
        val base = AchievementTracker.Data(AchievementStats(totalReplies = 600, aiReplies = 80),
            mapOf("reply_50" to 1000L, "ai_50" to 1000L))
        var data = AchievementTracker.resetAchievement(base, "reply_50", now)
        data = AchievementTracker.updateData(data, now) {
            it.copy(stats = it.stats.copy(totalReplies = it.stats.totalReplies + 7, aiReplies = it.stats.aiReplies + 2))
        }
        val progress = data.individualStats.getValue("reply_50")
        val reset = AchievementTracker.resetAchievement(data, "ai_50", now)
        assertEquals(progress, reset.individualStats.getValue("reply_50"))
        assertEquals(7, reset.individualStats.getValue("reply_50").totalReplies)
        assertEquals(0, reset.individualStats.getValue("ai_50").aiReplies)
        assertEquals(data.stats, reset.stats)
    }

    @Test
    fun resettingDuringARunCountsOnlyTimeAfterThatResetForTheChosenAchievement() {
        val stats = AchievementStats(totalRunMs = 8_000L, runStartedAt = 1_000L, lastCheckpointAt = 7_000L,
            sessionReplies = 25, burstMax = 40)
        val reset = AchievementTracker.resetAchievement(AchievementTracker.Data(stats, emptyMap()),
            "run_1h", now = 12_000L)
        val independent = reset.individualStats.getValue("run_1h")
        assertEquals(stats, reset.stats)
        assertEquals(12_000L, independent.runStartedAt)
        assertEquals(12_000L, independent.lastCheckpointAt)
        assertEquals(3_000L, AchievementTracker.finalizeOpenRunStats(independent, 15_000L).totalRunMs)
        assertEquals(16_000L, AchievementTracker.finalizeOpenRunStats(reset.stats, 15_000L).totalRunMs)
        assertEquals(0, independent.sessionReplies)
    }

    @Test
    fun resetRuntimeSurvivesCheckpointAndRecoveryWithoutDoubleCounting() {
        val stats = AchievementStats(totalRunMs = 100_000L, runStartedAt = 1_000L, lastCheckpointAt = 50_000L)
        val reset = AchievementTracker.resetAchievement(AchievementTracker.Data(stats, emptyMap()), "run_8h", 60_000L)
        val checkpointed = AchievementTracker.updateData(reset, 120_000L) {
            it.copy(stats = it.stats.copy(
                totalRunMs = it.stats.totalRunMs + 120_000L - it.stats.lastCheckpointAt,
                lastCheckpointAt = 120_000L))
        }
        val recovered = AchievementTracker.recoverPreviousRunStats(checkpointed.individualStats.getValue("run_8h"))
        assertEquals(60_000L, recovered.totalRunMs)
        assertEquals(0L, recovered.runStartedAt)
        assertEquals(170_000L, checkpointed.stats.totalRunMs)
    }

    @Test
    fun eventAchievementCanBeEarnedAgainEvenWhenLifetimeEventIsAlreadyTrue() {
        val now = 1_800_000_000_000L
        val base = AchievementTracker.Data(AchievementStats(genshinLaunched = true), mapOf("genshin_start" to 1000L))
        var reset = AchievementTracker.resetAchievement(base, "genshin_start", now)
        fun eligible() = AchievementCatalog.newlyEligible(reset.stats, AchievementInputs(), reset.unlocked.keys,
            reset.individualStats).any { it.id == "genshin_start" }
        assertFalse(eligible())
        reset = AchievementTracker.updateData(reset, now) { it.copy(stats = it.stats.copy(genshinLaunched = true)) }
        assertTrue(eligible())
    }

    @Test
    fun resetDoesNotRevokeHigherTierUnlocksAndCanBeRepeated() {
        val now = 1_800_000_000_000L
        val data = AchievementTracker.Data(AchievementStats(totalReplies = 800),
            mapOf("reply_1" to 100L, "reply_50" to 200L, "reply_500" to 300L))
        var reset = AchievementTracker.resetAchievement(data, "reply_50", now)
        reset = AchievementTracker.updateData(reset, now) {
            it.copy(stats = it.stats.copy(totalReplies = it.stats.totalReplies + 4))
        }
        reset = AchievementTracker.resetAchievement(reset, "reply_50", now + 1)
        assertEquals(mapOf("reply_1" to 100L, "reply_500" to 300L), reset.unlocked)
        assertEquals(804, reset.stats.totalReplies)
        assertEquals(0, reset.individualStats.getValue("reply_50").totalReplies)
    }

    @Test
    fun invalidIdsAndCorruptDataAreLeftUntouched() {
        val data = AchievementTracker.Data(AchievementStats(totalReplies = 20), mapOf("reply_1" to 1000L))
        assertSame(data, AchievementTracker.resetAchievement(data, "unknown", 2000L))
        val corrupt = data.copy(valid = false)
        assertSame(corrupt, AchievementTracker.resetAchievement(corrupt, "reply_1", 2000L))
        assertSame(corrupt, AchievementTracker.updateData(corrupt, 2000L) { error("must not update invalid data") })
    }

    @Test
    fun currentSettingsAchievementsStillUseCurrentInputsAfterAReset() {
        val base = AchievementTracker.Data(AchievementStats(), mapOf("ready" to 1000L, "kaomoji_5" to 1000L))
        var reset = AchievementTracker.resetAchievement(base, "ready", 2000L)
        reset = AchievementTracker.resetAchievement(reset, "kaomoji_5", 2000L)
        val eligible = AchievementCatalog.newlyEligible(reset.stats,
            AchievementInputs(permissionsReady = true, customKaomojiCount = 5), reset.unlocked.keys, reset.individualStats)
        assertTrue(eligible.any { it.id == "ready" })
        assertTrue(eligible.any { it.id == "kaomoji_5" })
        assertEquals(AchievementStats(), reset.stats)
    }

    @Test
    fun sevenDayAchievementStartsItsOwnClockAtReset() {
        val resetTime = 1_800_000_000_000L
        val base = AchievementTracker.Data(AchievementStats(firstOpenAt = resetTime - 30 * 24 * AchievementCatalog.HOUR_MS),
            mapOf("zero_for_week" to 1000L))
        val reset = AchievementTracker.resetAchievement(base, "zero_for_week", resetTime)
        val stats = reset.individualStats.getValue("zero_for_week")
        assertEquals(0, AchievementCatalog.progress("zero_for_week", stats,
            AchievementInputs(nowMs = resetTime), 0).current)
        assertEquals(1, AchievementCatalog.progress("zero_for_week", stats,
            AchievementInputs(nowMs = resetTime + 7 * 24 * AchievementCatalog.HOUR_MS), 0).current)
        assertEquals(base.stats, reset.stats)
    }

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
