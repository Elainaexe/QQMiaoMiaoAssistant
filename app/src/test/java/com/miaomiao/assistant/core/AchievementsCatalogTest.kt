package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AchievementsCatalogTest {
    @Test
    fun secondBatchHasExplicitTargetsAndCatalogCounts() {
        assertEquals(AchievementCatalog.TOTAL_COUNT, AchievementCatalog.all.size)
        assertEquals(AchievementCatalog.HIDDEN_COUNT, AchievementCatalog.all.count { it.hidden })
        val expected = mapOf(
            "half_and_half" to 50,
            "polite_50" to 50,
            "night_guard_100" to 100,
            "self_heal_20" to 20,
            "give_way_100" to 100,
            "zero_for_week" to 1,
            "five_a_day" to 5,
            "all_hidden" to AchievementCatalog.HIDDEN_COUNT - 1
        )
        expected.forEach { (id, target) ->
            assertEquals("target for $id", target, AchievementCatalog.all.first { it.id == id }.target)
        }
    }

    @Test
    fun allHiddenDoesNotCountItself() {
        val otherHidden = AchievementCatalog.all.filter { it.hidden && it.id != "all_hidden" }
            .map { it.id }.toSet()
        val unlocked = AchievementCatalog.newlyEligible(
            AchievementStats(),
            AchievementInputs(hiddenUnlockedCount = otherHidden.size),
            otherHidden
        )
        assertTrue(unlocked.any { it.id == "all_hidden" })
    }

    @Test
    fun zeroForWeekRequiresSevenDaysAndOnlyFirstOpen() {
        val firstOpen = 1_000L
        val base = AchievementStats(firstOpenAt = firstOpen)
        val before = AchievementCatalog.progress(
            "zero_for_week", base,
            AchievementInputs(nowMs = firstOpen + 7 * AchievementCatalog.HOUR_MS * 24 - 1),
            unlockedCount = 1
        )
        val after = AchievementCatalog.progress(
            "zero_for_week", base,
            AchievementInputs(nowMs = firstOpen + 7 * AchievementCatalog.HOUR_MS * 24),
            unlockedCount = 1
        )
        assertEquals(0, before.current)
        assertEquals(1, after.current)
    }

    @Test
    fun hiddenGenshinAchievementKeepsHintSeparateFromUnlockMessage() {
        val achievement = AchievementCatalog.all.first { it.id == "genshin_start" }
        assertEquals(AchievementCatalog.GENSHIN_SECRET_MESSAGE, achievement.hint)
        assertEquals("原神启动!!!!!", achievement.unlockText)
    }

    @Test
    fun genshinLaunchStatUnlocksHiddenAchievement() {
        val newly = AchievementCatalog.newlyEligible(
            AchievementStats(genshinLaunched = true),
            AchievementInputs(),
            emptySet()
        )
        assertTrue(newly.any { it.id == "genshin_start" })
    }
}
