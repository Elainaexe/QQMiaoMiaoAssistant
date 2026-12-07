package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatedCorrectionTest {
    private val fish = AiPersonaCatalog.resolve("bigfish")

    private fun issues(answer: String, recent: List<String>) =
        AiChatStylePolicy.issues(answer, "臭肥鱼，你在干嘛", fish, emptyList(), recent, true, BanterPolicy.HEAVY)

    @Test fun secondFishCorrectionInARowIsFlagged() {
        val flagged = issues("是鲸，不是鱼", listOf("是鲸 自己游过来的"))
        assertTrue(flagged.any { it.code == "repeated_correction" })
    }

    @Test fun otherAnglesAreNotFlaggedEvenAfterACorrection() {
        val question = issues("哪只眼看出来是鱼的", listOf("是鲸 自己游过来的"))
        assertFalse(question.any { it.code == "repeated_correction" })
        val backtalk = issues("叫鱼也比你游得快", listOf("是鲸 自己游过来的"))
        assertFalse(backtalk.any { it.code == "repeated_correction" })
    }

    @Test fun firstCorrectionIsAllowed() {
        assertFalse(issues("是鲸", emptyList()).any { it.code == "repeated_correction" })
    }

    @Test fun interveningReplyBreaksConsecutiveCorrection() {
        assertFalse(issues("是鲸", listOf("是鲸", "刚才在看电影")).any { it.code == "repeated_correction" })
    }

    @Test fun customAndSeriousPersonasKeepTheirOwnInstructions() {
        for (persona in listOf(fish.copy(customized = true), fish.copy(serious = true))) {
            assertFalse(AiChatStylePolicy.issues("是鲸", "臭肥鱼，你在干嘛", persona, emptyList(),
                listOf("是鲸")).any { it.code == "repeated_correction" })
        }
        assertFalse(AiChatStylePolicy.issues("是鲸", "臭肥鱼，你在干嘛", fish, emptyList(),
            listOf("是鲸"), banter = false).any { it.code == "repeated_correction" })
    }

    @Test fun ordinarySentenceContainingThoseWordsIsNotAnIdentityOpening() {
        assertFalse(issues("那幅画里是鲸在游泳", listOf("是鲸")).any { it.code == "repeated_correction" })
    }

    @Test fun otherPersonasDoNotGetTheFishRule() {
        val natural = AiPersonaCatalog.resolve("natural")
        val hits = AiChatStylePolicy.issues("是鲸，不是鱼", "臭肥鱼，你在干嘛", natural, emptyList(),
            listOf("是鲸 自己游过来的"), true, BanterPolicy.HEAVY)
        assertFalse(hits.any { it.code == "repeated_correction" })
    }
}
