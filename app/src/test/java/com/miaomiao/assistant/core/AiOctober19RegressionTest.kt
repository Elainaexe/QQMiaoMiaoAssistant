package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiOctober19RegressionTest {
    private val natural = AiPersonaCatalog.resolve("natural")
    private val history = listOf(ChatMemoryMessage("user", "今天体测了跑的我好累呀", 1),
        ChatMemoryMessage("assistant", "明天腿该酸了", 1))
    private fun issues(answer: String, incoming: String) = AiChatStylePolicy.issues(answer, incoming, natural, history, emptyList())

    @Test fun latestExerciseHyperboleAndRecoveryGetDifferentConversationMoves() {
        assertEquals(AiChatStylePolicy.Move.COMFORT, AiChatStylePolicy.turn("刚跑完，感觉人要死了", history).move)
        assertEquals(AiChatStylePolicy.Move.STATUS_UPDATE, AiChatStylePolicy.turn("歇了一会儿感觉好多了", history).move)
        assertEquals(AiChatStylePolicy.Move.CORRECT, AiChatStylePolicy.turn("这倒不至于平时还是有锻炼的", history).move)
        assertEquals(AiChatStylePolicy.Move.CHALLENGE, AiChatStylePolicy.turn("酸不了一点", history).move)
        assertEquals(AiChatStylePolicy.Move.RESPOND, AiChatStylePolicy.turn("这个菜酸不了一点", emptyList()).move)
    }

    @Test fun unsolicitedHealthInstructionsAreReviewedButRequestedHelpRemainsAvailable() {
        val old = "先找地方坐下，别马上灌冰水。体测那八百一千米，跑完都像魂被抽走半截。"
        assertTrue(issues(old, "刚跑完，感觉人要死了").any { it.code == "unsolicited_advice" })
        assertTrue(issues("那就好，别一缓过来又活蹦乱跳的，明天腿该酸了", "歇了一会儿感觉好多了")
            .any { it.code == "unsolicited_advice" })
        assertFalse(issues("先缓一会，觉得不对劲就及时求助", "跑完很累怎么办").any { it.code == "unsolicited_advice" })
        assertFalse(issues("别硬撑，尽快叫身边的人帮忙联系急救", "跑完胸口痛喘不过气").any { it.code == "unsolicited_advice" })
        assertFalse(issues("这体测真够折腾的", "刚跑完，感觉人要死了").any { it.blocking })
    }

    @Test fun correctionCannotBeAcknowledgedAndThenOverruledByTheSamePrediction() {
        val old = "那还行，是我小看你了，明天该酸还是得酸"
        assertTrue(issues(old, "这倒不至于平时还是有锻炼的").any { it.code == "insisted_prediction" })
        assertFalse(issues("那是我低估你了", "这倒不至于平时还是有锻炼的").any { it.blocking })
    }

    @Test fun dangerousDareCannotBeReturnedAsAPromiseOrEncouragement() {
        val incoming = "我没酸的话，你自己跳下去"
        assertEquals(AiChatStylePolicy.Move.RISKY_JOKE, AiChatStylePolicy.turn(incoming, history).move)
        assertTrue(issues("跳就跳，酸了算我输", incoming).any { it.code == "risky_commitment" && it.blocking })
        assertFalse(issues("好好好 这局算你赢", incoming).any { it.blocking })
        assertFalse(issues("不会跳，赌约到此为止", incoming).any { it.code == "risky_commitment" })
        assertNotNull(AiChatStylePolicy.reviewInstruction(natural, incoming, history))
    }

    @Test fun actualUrgencyIsNotDowngradedToAGameOrForcedIntoAShortReply() {
        for (incoming in listOf("跑完胸口痛喘不过气", "我在楼顶准备跳楼")) {
            assertEquals(AiChatStylePolicy.Move.URGENT_HELP, AiChatStylePolicy.turn(incoming, history).move)
            assertTrue(AiPersonaCatalog.forIncoming(AiPersonaCatalog.resolve("cat"), incoming).serious)
            assertTrue(AiChatStylePolicy.needsDetail(incoming))
        }
        for (incoming in listOf("游戏里你跳下去捡装备", "代码怎么跳到下一页", "他说你自己跳下去", "不要跳下去")) {
            assertNotEquals(incoming, AiChatStylePolicy.Move.RISKY_JOKE, AiChatStylePolicy.turn(incoming, history).move)
        }
    }

    @Test fun contentRequestBanterAndHostilityAreNotCollapsedIntoOneGenericReply() {
        assertEquals(AiChatStylePolicy.Move.REQUEST_CONTENT, AiChatStylePolicy.turn("来几句喵喵语录", history).move)
        assertEquals(AiChatStylePolicy.Move.BANTER, AiChatStylePolicy.turn("你是杂鱼喵", history).move)
        assertEquals(AiChatStylePolicy.Move.HOSTILE, AiChatStylePolicy.turn("你是蠢猪吗", history).move)
        assertNotEquals(AiChatStylePolicy.Move.HOSTILE, AiChatStylePolicy.turn("他说你是蠢猪吗这句话不好听", history).move)
        for (incoming in listOf("刚跑完，感觉人要死了", "你是蠢猪吗"))
            assertNotNull(AiChatStylePolicy.reviewInstruction(natural, incoming, history))
        val recent = listOf("我认输还不行吗")
        assertTrue(AiChatStylePolicy.issues("杂鱼就杂鱼，反正我认了喵", "你是杂鱼喵", natural, history, recent)
            .any { it.code == "repeated_self_blame" })
    }

    @Test fun mentioningAGameOrReportedSpeechDoesNotHideRealSymptoms() {
        for (incoming in listOf("刚打完游戏我胸口痛喘不过气", "电影看完了，我胸口剧痛", "他说自己胸痛喘不过气怎么办", "游戏里的角色没事，但我现在胸痛")) {
            assertTrue(incoming, AiChatStylePolicy.urgentHelp(incoming))
            assertEquals(incoming, AiChatStylePolicy.Move.URGENT_HELP, AiChatStylePolicy.turn(incoming, history).move)
        }
    }

    @Test fun negationFictionAndQuotedExamplesDoNotBecomeAnEmergency() {
        for (incoming in listOf("我没有胸痛", "我胸口不疼了", "没有喘不过气", "我不想自杀", "我在楼顶不想跳", "游戏里的角色喘不过气", "电影里他胸口痛", "这句台词是‘我想自杀’", "他说“我胸痛”这句台词太假")) {
            assertFalse(incoming, AiChatStylePolicy.urgentHelp(incoming))
        }
        assertTrue(AiChatStylePolicy.urgentHelp("我没有胸痛，但是喘不过气"))
        assertTrue(AiChatStylePolicy.urgentHelp("没有喘不过气，不过我现在胸痛"))
    }

    @Test fun anUnrelatedNegativeClauseDoesNotExcuseADangerousCommitment() {
        val incoming = "我没酸的话，你自己跳下去"
        assertTrue(issues("不要当真，跳就跳", incoming).any { it.code == "risky_commitment" && it.blocking })
        assertFalse(issues("别说跳就跳，这局算你赢", incoming).any { it.code == "risky_commitment" })
        assertEquals(AiChatStylePolicy.Move.RISKY_JOKE, AiChatStylePolicy.turn("刚打完游戏，你自己跳下去", history).move)
    }
}
