package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamePackageMatcherTest {
    @Test
    fun recognizesGamePackagesWithoutVisibleApplicationLabels() {
        val cases = mapOf(
            "com.miHoYo.Yuanshen" to "原神，启动！！！！！",
            "com.miHoYo.GenshinImpact" to "原神，启动！！！！！",
            "com.miHoYo.hkrpg.bilibili" to "崩坏：星穹铁道，启动！",
            "com.HoYoverse.hkrpgoversea" to "崩坏：星穹铁道，启动！",
            "com.miHoYo.Nap" to "绝区零，启动！",
            "com.HoYoverse.Nap" to "绝区零，启动！",
            "com.kurogame.wutheringwaves" to "鸣潮，启动！",
            "com.kurogame.wutheringwaves.global" to "鸣潮，启动！",
            "com.hottagames.nte" to "异环，启动！",
            "com.hotta.nte.bilibili" to "异环，启动！"
        )
        cases.forEach { (pkg, expected) ->
            assertEquals(pkg, expected, GamePackageMatcher.announcement(pkg))
        }
    }

    @Test
    fun recognizesChannelPackagesByChineseApplicationLabels() {
        assertEquals("崩坏：星穹铁道，启动！", GamePackageMatcher.announcement("channel.game", "崩壞：星穹鐵道"))
        assertEquals("绝区零，启动！", GamePackageMatcher.announcement("channel.game", "绝区零"))
        assertEquals("鸣潮，启动！", GamePackageMatcher.announcement("channel.game", "鳴潮"))
        assertEquals("异环，启动！", GamePackageMatcher.announcement("channel.game", "異環"))
    }

    @Test
    fun doesNotMistakeUnknownAppsForGames() {
        assertNull(GamePackageMatcher.announcement("com.netease.an", "无限大"))
        assertNull(GamePackageMatcher.announcement("com.netease.projectmugen", "Ananta"))
        assertNull(GamePackageMatcher.announcement("com.example.office", "办公"))
    }

    @Test
    fun fallsBackToSystemGameLabelForUnknownGamePackage() {
        assertEquals(
            "新游戏，启动！",
            GamePackageMatcher.announcement("com.example.newgame", "新游戏", isGame = true)
        )
        assertNull(GamePackageMatcher.announcement("com.example.newgame", "新游戏"))
    }
}
