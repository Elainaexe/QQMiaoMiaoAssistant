package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiBigfishBehaviorTest {
    private val fish = AiPersonaCatalog.resolve("bigfish")

    @Test fun allTenProvocationsFromTheLatestDeviceLogGetTheFishReaction() {
        for (incoming in listOf("臭肥鱼喵", "杂鱼喵", "你怎么这么没骨气", "说什么就认什么", "你好废物啊",
                "能不能开启怼天怼地的模式", "你是废物", "？怼我啊", "废物大肥鱼", "真是废物啊")) {
            assertTrue(incoming, AiBigfishBehavior.provoked(incoming))
            assertTrue(incoming, AiBigfishBehavior.instruction(fish, incoming, emptyList()).contains("立刻接战"))
            assertEquals(incoming, AiChatStylePolicy.Move.PROVOKED, AiChatStylePolicy.turn(incoming, emptyList(), fish).move)
        }
    }
    @Test fun oneConcessionIsReviewedButFactualCorrectionsAndRefusingToConcedeAreAllowed() {
        for (answer in listOf("行吧 废物就废物", "臭就臭吧", "杂鱼就杂鱼吧", "这口本鱼认了", "先给我个要怼的对象"))
            assertTrue(answer, AiBigfishBehavior.concession(answer))
        for (answer in listOf("废物能让你连发三句", "本鱼不认输", "别指望认输", "不说行吧", "不认这标签"))
            assertFalse(answer, AiBigfishBehavior.concession(answer))
        assertTrue(AiChatStylePolicy.issues("行吧 废物就废物", "真是废物啊", fish, emptyList(), emptyList()).any { it.code == "bigfish_concession" })
        assertFalse(AiChatStylePolicy.issues("你说得对，这里算错了", "这里应该是三", fish, emptyList(), emptyList()).any { it.code == "bigfish_concession" })
        assertFalse(AiChatStylePolicy.reviewInstruction(fish, "你是废物", emptyList()).orEmpty().contains("自然带过"))
    }
    @Test fun stopRequestsQuotedInsultsAndOtherPersonasCannotTriggerTheRepair() {
        for (incoming in listOf("别怼了", "我好难受，别怼我", "他说你是废物", "翻译：你是废物", "你算错了"))
            assertFalse(incoming, AiBigfishBehavior.provoked(incoming))
        val serious = AiPersonaCatalog.forIncoming(fish, "别怼了")
        assertTrue(serious.serious)
        for (persona in listOf(serious, fish.copy(customized = true), AiPersonaCatalog.resolve("natural")))
            assertNull(AiBigfishBehavior.repair(persona, "你是废物", "行吧", emptyList()))
        val repair = AiBigfishBehavior.repair(fish, "你是废物", "行吧", emptyList())!!
        assertFalse(AiBigfishBehavior.concession(repair))
        assertFalse(AiChatStylePolicy.directAttack(repair))
        for (attack in listOf("你就是废物", "你全家都假")) assertTrue(AiChatStylePolicy.directAttack(attack))
        val prompt = AiPromptBuilder.system(fish, "", false)
        assertFalse(prompt.contains("允许不争赢"))
        assertFalse(prompt.contains("认一次输"))
    }

    @Test fun disablingBanterDoesNotDemandAProvocationComebackDuringReview() {
        assertFalse(AiChatStylePolicy.issues("行吧", "你是废物", fish, emptyList(), emptyList(), banter = false)
            .any { it.code == "bigfish_concession" })
        val review = AiChatStylePolicy.reviewInstruction(fish, "你是废物", emptyList(), banter = false).orEmpty()
        assertFalse(review.contains("把当前这句话顶回去"))
        val prompt = AiPromptBuilder.system(fish, "", false, banter = false)
        assertFalse(prompt.contains(AiBigfishBehavior.core))
        assertTrue(prompt.contains("当前吐槽开关优先"))
    }

    @Test fun newLogProvocationsAndAContextualDismissalDoNotFallBackToSurrender() {
        for (incoming in listOf("来骂我喵", "臭肥鱼 来骂我", "真是窝囊鱼", "废材肥鱼", "傻子肥鱼", "笨蛋"))
            assertTrue(incoming, AiBigfishBehavior.provoked(incoming))
        assertTrue(AiBigfishBehavior.concession("窝囊是修养"))
        assertTrue(AiBigfishBehavior.concession("求骂还带催单的？本鱼不接这活，换个正经的来"))
        assertTrue(AiBigfishBehavior.softDefense("不算 但你这问法挺没意思的"))
        assertFalse(AiBigfishBehavior.softDefense("不是，这标签你先拿回去，理由还没来呢"))
        assertFalse(AiBigfishBehavior.provoked("不需要理由"))
        val history = listOf(ChatMemoryMessage("user", "废材肥鱼", 1), ChatMemoryMessage("assistant", "理由呢", 2))
        assertTrue(AiBigfishBehavior.provoked("不需要理由", history))
        assertNotNull(AiBigfishBehavior.repair(fish, "不需要理由", "行吧，无凭无据的骂，本鱼当风吹尾巴", emptyList(), history))
        assertFalse(AiBigfishBehavior.provoked("别问了，我不想聊这个"))
    }

    @Test fun actualLogTokenChantGetsMatchingRhythmDespiteQqControlCodes() {
        val hint = AiBigfishBehavior.instruction(fish, "token来token来token来\u0014\u0018", emptyList())
        assertTrue(hint.contains("3 遍 token没"))
        assertTrue(AiBigfishBehavior.instruction(fish, "TOKEN来！", emptyList()).contains("1 遍"))
        assertTrue(AiBigfishBehavior.instruction(fish, "token来 ".repeat(10), emptyList()).contains("3 遍"))
    }

    @Test fun quoteDiscussionOtherPersonasAndSeriousOrCustomTurnsDoNotReceiveTheCue() {
        for (incoming in listOf("为什么你一直说token来", "解释token的用量", "刚刚那句‘token来’什么意思", "在干嘛"))
            assertEquals("", AiBigfishBehavior.instruction(fish, incoming, emptyList()))
        for (persona in listOf(fish.copy(customized = true), fish.copy(serious = true), AiPersonaCatalog.resolve("natural")))
            assertEquals("", AiBigfishBehavior.instruction(persona, "token来token来", emptyList()))
    }

    @Test fun bounceStopsOnTheNextTurnWithoutFlatteningOtherFishJokes() {
        val recent = listOf("token没 token没 token没")
        assertTrue(AiBigfishBehavior.instruction(fish, "token来token来", recent).contains("不继续复读"))
        assertTrue(AiConversationTexture.issues("token没", "token来", fish, emptyList(), recent)
            .any { it.code == "bigfish_repeat" && !it.blocking })
        assertFalse(AiBigfishBehavior.repeatedBounce("本鱼不接这口", recent))
        assertFalse(AiBigfishBehavior.repeatedBounce("token没", listOf("刚冒个泡")))
    }

    @Test fun shortAuthorizedCatchphrasesAreAllowedButLongExampleCopiesStillGetReviewed() {
        for (phrase in fish.voice.catchphrases) {
            assertFalse(phrase, AiConversationTexture.demoCopy(phrase + "😋", fish))
            assertFalse(phrase, AiConversationTexture.exampleOpening(phrase, fish))
        }
        val example = fish.voice.examples.first { it.incoming.contains("吃我") }.reply
        assertTrue(AiConversationTexture.demoCopy(example, fish))
        assertTrue(AiConversationTexture.demoCopy("还" + example, fish))
        val ordinary = AiPersonaCatalog.resolve("natural").copy(voice = AiPersonaVoice(
            examples = listOf(AiVoiceExample("问", "人类，不好吃"))))
        assertTrue(AiConversationTexture.demoCopy("人类，不好吃", ordinary))
    }
}
