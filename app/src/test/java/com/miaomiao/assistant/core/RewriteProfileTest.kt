package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewriteProfileTest {
    private fun profile(name: String, rules: String = "你=主人") =
        RewriteProfile(name = name, rulesText = rules, suffixesText = "喵,喵喵", emojisText = "(>ω<)", phrasesText = "抱抱你")

    @Test fun severalProfilesRoundTripAndKeepFields() {
        val one = profile("猫娘加料")
        val two = profile("冷淡短句", "哈哈=哦")
        val encoded = RewriteProfileLibrary.encode(listOf(one, two))
        val decoded = RewriteProfileLibrary.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals("你=主人", decoded.first { it.name == "猫娘加料" }.rulesText)
        assertEquals("哈哈=哦", decoded.first { it.name == "冷淡短句" }.rulesText)
    }

    @Test fun saveUpdatesInPlaceAndKeepsOtherProfiles() {
        val one = profile("一号")
        val two = profile("二号")
        val saved = RewriteProfileLibrary.save(listOf(one, two), one.copy(rulesText = "你=老板"))
        assertEquals(2, saved.size)
        assertEquals("你=老板", saved.first { it.id == one.id }.rulesText)
        assertNotNull(saved.firstOrNull { it.id == two.id })
    }

    @Test fun duplicateNameAndBadNamesAreRejected() {
        val one = profile("一号")
        assertTrue(runCatching { RewriteProfileLibrary.save(listOf(one), profile("一号")) }.isFailure)
        assertTrue(runCatching { RewriteProfileLibrary.save(emptyList(), profile("!!!")) }.isFailure)
        assertTrue(runCatching { RewriteProfileLibrary.save(emptyList(), profile("很长很长很长很长很长很长很长")) }.isFailure)
    }

    @Test fun uniqueNameDoesNotReuseAnExistingName() {
        val names = listOf(profile("自定义方案"), profile("自定义方案 2"))
        assertEquals("自定义方案 3", RewriteProfileLibrary.uniqueName("自定义方案", names))
        assertNull(RewriteProfile(name = "正常").problem())
    }
}