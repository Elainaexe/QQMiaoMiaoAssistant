package com.miaomiao.assistant.ui

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class AppPaletteTest {
    private fun luminance(hex: String): Double {
        val n = hex.removePrefix("#").toLong(16)
        val components = listOf(16, 8, 0).map { shift ->
            val value = ((n shr shift) and 255).toDouble() / 255
            if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return components[0] * 0.2126 + components[1] * 0.7152 + components[2] * 0.0722
    }
    private fun contrast(a: String, b: String): Double {
        val x = luminance(a); val y = luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }
    @Test fun everyPresetKeepsBodyTextAndButtonsReadable() {
        AppPalettes.all.forEach { palette ->
            for (surface in listOf(palette.canvas, palette.header, palette.soft, "#FFFFFF")) {
                assertTrue("${palette.id}: body on $surface", contrast(palette.ink, surface) >= 4.5)
            }
            assertTrue("${palette.id}: secondary text", contrast(palette.muted, palette.canvas) >= 4.5)
            assertTrue("${palette.id}: button", contrast(palette.accent, palette.soft) >= 4.5)
            assertTrue("${palette.id}: primary", contrast("#FFFFFF", palette.primary) >= 4.5)
        }
    }
    @Test fun missingOrUnknownSavedPaletteFallsBackToTheOriginalTheme() {
        assertEquals("warm", AppPalettes.find(null).id)
        assertEquals("warm", AppPalettes.find("removed-theme").id)
        assertEquals(18, AppPalettes.all.size)
        assertEquals(AppPalettes.all.size, AppPalettes.all.map { it.id }.distinct().size)
    }

    @Test fun chatOverrideIsIndependentAndFallsBackToTheGlobalSelection() {
        assertEquals("mint", AppPalettes.effective("mint", null, false).id)
        assertEquals("mint", AppPalettes.effective("mint", null, true).id)
        assertEquals("ocean", AppPalettes.effective("mint", "ocean", true).id)
        assertEquals("mint", AppPalettes.effective("mint", "unknown", true).id)
        assertEquals("mint", AppPalettes.effective("mint", "ocean", false).id)
    }

    @Test fun statusBadgesHaveReadableContrastOnEveryPresetAndDarkSurface() {
        val palettes=AppPalettes.all + AppPalettes.all.first().copy(id="dark-test",canvas="#15191F")
        for (palette in palettes) for (error in listOf(true,false)) {
            val status=palette.statusColors(error)
            assertTrue("${palette.id}: $status",contrast(status.foreground,status.background)>=4.5)
        }
        assertNotEquals(AppPalettes.all.first().statusColors(true),palettes.last().statusColors(true))
        assertNotEquals(palettes.last().statusColors(false),palettes.last().statusColors(true))
    }
}
