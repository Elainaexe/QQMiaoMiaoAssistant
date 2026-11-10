package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiPersonaTastesTest {
    private val natural = AiPersonaCatalog.resolve("natural")

    @Test fun presetsProvideBoundedDistinctStaticTastesAndCustomStaysEmpty() {
        assertTrue(AiPersonaCatalog.all.filterNot { it.id == "custom" }.all {
            it.tastes.size in 1..5 && it.tastes.distinct() == it.tastes && it.tastes.none(String::isBlank)
        })
        assertEquals(listOf("白米饭", "深海", "机房风扇的白噪音", "便利店关东煮"), AiPersonaCatalog.resolve("bigfish").tastes)
        assertTrue(AiPersonaCatalog.resolve("custom").tastes.isEmpty())
        assertEquals(listOf("苦巧克力", "手写字", "悬疑故事"), AiPersonaCatalog.resolve("yandere").tastes)
    }

    @Test fun emptyTastesOmitTheWholeBlockAndSeriousModeClearsThem() {
        val noTastes = AiPromptBuilder.system(natural.copy(tastes = emptyList()), "喵", false)
        assertFalse(noTastes.contains("角色口味（"))
        assertFalse(noTastes.contains("相关话题或需要起头时"))
        val serious = AiPersonaCatalog.forIncoming(natural, "我胸口剧痛喘不过气")
        assertTrue(serious.tastes.isEmpty())
        assertFalse(AiPromptBuilder.system(serious, "喵", false).contains("角色口味（"))
    }

    @Test fun tastesStayInTheStablePrefixAndDoNotBecomeTheLatestIncoming() {
        val system = AiPromptBuilder.system(natural, "喵", false)
        val messages = AiPromptBuilder.messages(system, emptyList(), "看看今天的天气", "本轮临时说明")
        assertTrue(messages.first().second.contains("苦咖啡、老歌、雨天宅着"))
        assertEquals("user" to "看看今天的天气", messages.last())
        assertEquals(system, AiPromptBuilder.system(natural, "喵", false))
        assertFalse(messages[messages.lastIndex - 1].second.contains("苦咖啡"))
    }

    @Test fun configuredPreferencesDoNotAllowPurchaseOrGamingHistory() {
        assertFalse(AiChatStylePolicy.inventedBiography("我平时喜欢苦咖啡", natural.tastes))
        assertFalse(AiChatStylePolicy.inventedBiography("我一直爱听老歌", natural.tastes))
        assertTrue(AiChatStylePolicy.inventedBiography("我平时喜欢打排位", natural.tastes))
        for (answer in listOf("我昨天买了苦咖啡", "我上次去了咖啡店", "我刚买了手柄", "我昨天打了三个小时游戏", "我入坑五年了", "我的收藏夹有三十部电影", "我一直喜欢咖啡还买了新咖啡机"))
            assertTrue(answer, AiChatStylePolicy.inventedBiography(answer, natural.tastes))
    }

    @Test fun repeatedTastesAreSoftCluesButDirectFollowUpsStillGetAnswers() {
        fun clues(incoming: String, answer: String) = AiChatStylePolicy.issues(answer, incoming, natural, emptyList(), listOf("咖啡我喜欢苦一点"))
        assertTrue(clues("聊啥", "我更喜欢不加糖的咖啡").any { it.code == "taste_repeat" && !it.blocking })
        assertFalse(clues("你为什么喜欢咖啡", "咖啡苦一点挺好").any { it.code == "taste_repeat" })
        assertFalse(clues("为什么呢", "咖啡苦一点挺好").any { it.code == "taste_repeat" })
        assertFalse(clues("那你喜欢哪种", "咖啡还是苦一点好").any { it.code == "taste_repeat" })
        assertFalse(clues("聊啥", "我偏爱老歌").any { it.code == "taste_repeat" })
    }

    @Test fun customTastesCollapseBlankLinesAndCapEntriesWithoutMutatingContentWhileTyping() {
        assertEquals("老歌\n悬疑故事\n苦咖啡", AiPersonaTastes.normalize("  老歌\n\n\n　\n，悬疑故事, 老歌；苦咖啡　 "))
        assertEquals(5, AiPersonaTastes.parse("a,b,c,d,e,f").size)
        assertEquals(40, AiPersonaTastes.parse("长".repeat(60)).single().length)
        assertEquals("", AiPersonaTastes.normalize("\n\n  ,　\n"))
    }
}
