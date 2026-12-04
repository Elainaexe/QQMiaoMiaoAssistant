package com.miaomiao.assistant.pet

import org.junit.Assert.*
import org.junit.Test

class PetPolicyTest {
    @Test fun rotatingOrShrinkingScreenKeepsWindowReachable() {
        assertEquals(280, PetPolicy.bounded(800, 520, 240))
        assertEquals(0, PetPolicy.bounded(20, 120, 240))
        assertEquals(0, PetPolicy.bounded(-600, 1080, 240))
        assertEquals(120, PetPolicy.bounded(120, 1080, 240))
        assertEquals(160, PetPolicy.size(Int.MIN_VALUE))
        assertEquals(400, PetPolicy.size(Int.MAX_VALUE))
    }

    @Test fun randomAnimationAvoidsImmediateRepeatAndSingleIdleStillLoops() {
        val pool = listOf("待机", "吃白饭", "玩魔方")
        assertEquals("吃白饭", PetPolicy.choose(pool, "待机") { 0 })
        assertEquals("玩魔方", PetPolicy.choose(pool, "待机") { it - 1 })
        assertEquals(PetPolicy.IDLE, PetPolicy.choose(listOf(PetPolicy.IDLE), PetPolicy.IDLE) { 0 })
        assertEquals(PetPolicy.IDLE, PetPolicy.choose(emptyList(), "") { error("Empty pool must not draw randomness") })
    }

    @Test fun attributionKeepsCodeAndArtworkLicensesSeparate() {
        assertTrue(PetCredits.TEXT.contains(PetCredits.SOURCE))
        listOf("MIT", "CC BY-NC-SA 4.0", "非 DeepSeek 官方形象", "@上善无形", "@ZipZipPipe",
            "相同方式共享", "不可以以任何形式商业化", "Android").forEach { assertTrue(it, PetCredits.TEXT.contains(it)) }
    }
}
