package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class TsundereReviewTest {
    private val fish = AiPersonaCatalog.resolve("bigfish")
    private val provoke = "你就是个废物"
    private val tsundereAnswer = "哼，才不是呢，我只是不想你出事。"

    @Test fun finalLocalRepairCannotReplaceTsundereWithTheHeavyBanterFallback() {
        val answer = "不是，我才没有。"
        assertNotNull(AiBigfishBehavior.repair(fish, provoke, answer, emptyList(), banterLevel = BanterPolicy.HEAVY))
        assertNull(AiBigfishBehavior.repair(fish, provoke, answer, emptyList(), banterLevel = BanterPolicy.HEAVY, tsundere = true))
    }

    @Test fun tsundereKeepsItsVoiceInsteadOfBeingRewrittenAsABrawl() {
        val withMode = AiChatStylePolicy.issues(tsundereAnswer, provoke, fish, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.HEAVY, tsundere = true)
        assertTrue("傲娇不该被判太软", withMode.none { it.code == "too_tame" })
        assertTrue("傲娇不该被判太干净", withMode.none { it.code == "too_polite" })
        assertTrue("傲娇不该被判纯纠正", withMode.none { it.code == "pure_correction" })
        assertTrue("傲娇不该被判软防御", withMode.none { it.code == "bigfish_soft_defense" })
    }

    @Test fun withoutTheModeTheOldHardRulesStillApply() {
        val plain = AiChatStylePolicy.issues(tsundereAnswer, provoke, fish, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.HEAVY, tsundere = false)
        assertTrue("关掉傲娇后仍应要求档位动作", plain.any { it.code == "too_tame" || it.code == "too_polite" })
    }

    @Test fun tooManyStuttersAndRepeatedHengAreStillCorrected() {
        val stutter = "你、你…我…我才不是，我…我哪有，你、你笨蛋。"
        val issues = AiChatStylePolicy.issues(stutter, "你是不是在关心我", fish, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.NORMAL, tsundere = true)
        assertTrue(issues.any { it.code == "tsundere_stutter" })

        val heng = "哼，才不是。哼，别乱猜。哼，走开。"
        val hengIssues = AiChatStylePolicy.issues(heng, "你是不是在关心我", fish, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.NORMAL, tsundere = true)
        assertTrue(hengIssues.any { it.code == "tsundere_heng" })
    }

    @Test fun plainAdmissionIsFlaggedOnlyInTsundereMode() {
        val admission = "我确实很关心你。"
        assertTrue(AiChatStylePolicy.issues(admission, "你是不是在关心我", fish, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.NORMAL, tsundere = true).any { it.code == "tsundere_admission" })
        assertTrue(AiChatStylePolicy.issues(admission, "你是不是在关心我", fish, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.NORMAL, tsundere = false).none { it.code == "tsundere_admission" })
    }

    @Test fun reviewInstructionDropsTheSwearQuotaForTsundere() {
        val review = AiChatStylePolicy.reviewInstruction(fish, provoke, emptyList(), true, BanterPolicy.HEAVY, true)
        assertNotNull(review)
        assertFalse("傲娇审稿不该再要脏话", review!!.contains("至少三个脏字"))
        assertTrue(review.contains("找补"))
        val plain = AiChatStylePolicy.reviewInstruction(fish, provoke, emptyList(), true, BanterPolicy.HEAVY, false)
        assertTrue(plain!!.contains("至少三个脏字") || plain.contains("个动作"))
    }

    @Test fun nonFishPersonasNeverEnterTheTsundereBranch() {
        val plainPersona = AiPersonaCatalog.resolve("natural")
        val issues = AiChatStylePolicy.issues(tsundereAnswer, provoke, plainPersona, emptyList(), emptyList(),
            banter = true, banterLevel = BanterPolicy.HEAVY, tsundere = true)
        assertTrue(issues.any { it.code == "too_tame" || it.code == "too_polite" })
        assertTrue(issues.none { it.code.startsWith("tsundere_") })
        val review = AiChatStylePolicy.reviewInstruction(plainPersona,provoke,emptyList(),true,BanterPolicy.HEAVY,true)
        assertFalse(review.orEmpty().contains("找补"))
        assertTrue(review.orEmpty().contains("动作"))
    }
}
