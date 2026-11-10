package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiConversationTextureTest {
    private val natural = AiPersonaCatalog.resolve("natural")
    private val roast = AiPersonaCatalog.resolve("roast")
    private val old = listOf(
        "我自导自演还给自己安排了主演位，结果观众席上坐的还是我，这排场寒酸得挺完整",
        "台下观众席是我自个儿摆的，就一个空椅子还嫌我戏多"
    )
    private fun issues(answer: String, incoming: String, recent: List<String> = emptyList(),
                       history: List<ChatMemoryMessage> = emptyList(), persona: PersonaProvider.AiPersona = natural) =
        AiChatStylePolicy.issues(answer, incoming, persona, history, recent)

    @Test fun actualLogMetaphorSpiralIsARewriteClueWithoutBlockingDelivery() {
        val result = issues("嘉豪都来了，我这独角戏升级成双人排场，观众席还是我一个", "666 嘉豪来了", old, persona = roast)
        val clue = result.single { it.code == "motif_repeat" }
        assertFalse(clue.blocking)
        assertTrue(clue.weight >= 4)
        assertFalse(issues("好大的排面", "666 嘉豪来了", old, persona = roast).any { it.code == "motif_repeat" })
    }

    @Test fun oneMetaphorIsNotARecurringPatternAndCurrentUserCanContinueIt() {
        assertTrue(AiConversationTexture.motifs(roast, "666", old.take(1)).isEmpty())
        assertFalse(AiConversationTexture.motifs(roast, "观众席坐着谁", old).contains("观众席"))
        assertTrue(AiConversationTexture.motifs(roast, "继续讲这个", old).isEmpty())
        assertTrue(AiConversationTexture.motifs(roast, "解释一下你说的比喻", old).isEmpty())
    }

    @Test fun userIntroducedTopicIsNotMistakenForAssistantInventedImagery() {
        val history = listOf(ChatMemoryMessage("user", "看看这个观众席的设计", 1))
        assertFalse(AiConversationTexture.motifs(roast, "觉得好看吗", old, history).contains("观众席"))
        assertTrue(AiConversationTexture.motifs(roast, "觉得好看吗", old).contains("观众席"))
    }

    @Test fun genericPhrasesAndCharacterPropsDoNotForceACharacterReset() {
        val cat = AiPersonaCatalog.resolve("cat")
        assertTrue(AiConversationTexture.motifs(cat, "嗯", listOf("尾巴先认输", "尾巴可不答应")).isEmpty())
        assertTrue(AiConversationTexture.motifs(natural, "哦", listOf("不知道", "不知道")).isEmpty())
        val leader = AiPersonaCatalog.resolve("leader")
        assertFalse(AiConversationTexture.motifs(leader, "继续", listOf("工作小组成立", "工作小组开会")).contains("工作"))
    }

    @Test fun copiedSceneReplyIsFlaggedOnFirstUseIncludingOneExtraCharacter() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val scene = fish.scenes.first { it.incoming == "在干嘛" }.reply
        assertTrue(issues(scene, "在干嘛", persona = fish).any { it.code == "demo_copy" })
        assertTrue(issues("在$scene", "在干嘛", persona = fish).any { it.code == "demo_copy" })
        assertTrue(issues(fish.voice.examples.first().reply, "在干嘛", persona = fish).any { it.code == "demo_copy" })
        assertFalse(issues("在啃这口上下文，硬得有点费牙", "在干嘛", persona = fish).any { it.code == "demo_copy" })
    }

    @Test fun internalOneCharacterEditsAreCopiesButNewPhrasingAndLiteralRepeatRequestsAreAllowed() {
        val example = "本鱼先看看这口上下文有多长"
        val persona = natural.copy(voice = AiPersonaVoice(examples = listOf(AiVoiceExample("在干嘛", example))), scenes = emptyList())
        for (answer in listOf("本鱼先瞧瞧这口上下文有多长", "本鱼先看这口上下文有多长", "本鱼先仔看看这口上下文有多长")) {
            // 替换两个字不属于“单字改动”；只有确实近乎原样的表达才复核。
            assertEquals(answer, answer != "本鱼先瞧瞧这口上下文有多长", AiConversationTexture.demoCopy(answer, persona))
        }
        assertTrue(AiConversationTexture.demoCopy(example.replace("先", "再"), persona))
        assertFalse(AiConversationTexture.demoCopy("上下文有点长，本鱼慢慢看", persona))
        assertFalse(issues(example, "把上一句原样重复一遍", listOf(example), persona = persona).any {
            it.code == "demo_copy" || it.code == "example_opening_repeat"
        })
        assertTrue(issues(example, "不要复读", persona = persona).any { it.code == "demo_copy" })
        val generic = persona.copy(voice = AiPersonaVoice(examples = listOf(AiVoiceExample("问", "我也是这样"))))
        assertFalse(AiConversationTexture.demoCopy("我不是这样", generic))
    }

    @Test fun repeatedOpenerIsCaughtOnTheThirdUseAndDoesNotRequireLongReplies() {
        assertTrue(issues("哼，这次算你赢", "行不行", listOf("哼，勉强认了", "哼，想得美"), persona = AiPersonaCatalog.resolve("tease"))
            .any { it.code == "same_opening" && !it.blocking })
        assertFalse(issues("这次算你赢", "行不行", listOf("哼，勉强认了", "哼，想得美")).any { it.code == "same_opening" })
    }

    @Test fun actualLogQuestionMarkAndBareIdentityQuestionAreRecognized() {
        val history = listOf(ChatMemoryMessage("assistant", "跑得比我打字还快", 1))
        assertEquals(AiChatStylePolicy.Move.EXPLAIN, AiChatStylePolicy.turn("？", history).move)
        assertEquals(AiChatStylePolicy.Move.IDENTITY_CHECK, AiChatStylePolicy.turn("人机？", history).move)
        assertTrue(issues("我说的是它打字比我快，你这问号是没跟上吗", "？", history = history).any { it.code == "self_explanation" })
        assertFalse(issues("我刚才没说清", "？", history = history).any { it.code == "self_explanation" })
    }

    @Test fun genuineExplanationIsNotBannedJustBecauseItRefersToPreviousWords() {
        assertFalse(issues("我说的是先备份再更新，不是直接删文件", "你说的备份是什么意思").any { it.code == "self_explanation" })
        assertFalse(issues("意思是把原文件再留一份", "什么意思").any { it.code == "self_explanation" })
    }

    @Test fun fictionalDeviceClaimsAreCaughtButAdviceQuotesAndNegationsAreAllowed() {
        for (answer in listOf("刚在跟手机较劲，现在被你逮到了", "我的输入法自己蹦词", "我的网络断了", "我这边下雨了", "手机？我的手机没电了"))
            assertTrue(answer, issues(answer, "在干嘛").any { it.code == "invented_environment" && it.blocking })
        for (answer in listOf("输入法一般都有联想功能", "你手机卡了可以先关掉后台", "如果我的手机卡了也会先重启", "我的手机不卡", "你说的‘我的手机卡了’是指打字卡吗"))
            assertFalse(answer, issues(answer, "手机会自己打字吗").any { it.code == "invented_environment" })
    }

    @Test fun oldAssistantDeviceClaimsDoNotBecomeEvidenceForFurtherFabrication() {
        val history = listOf(ChatMemoryMessage("assistant", "刚在跟手机较劲，现在被你逮到了", 1),
            ChatMemoryMessage("user", "手机还会自己打字啊", 2))
        assertTrue(issues("输入法会联想，半自动吧", "手机还会自己打字啊", history = history).any { it.code == "invented_environment" })
        assertFalse(issues("输入法会联想已有的词", "输入法为什么会联想", history = history).any { it.code == "invented_environment" })
        assertFalse(issues("刚才说岔了，不是手机自己打字", "手机还会自己打字啊", history = history).any { it.code == "invented_environment" })
    }

    @Test fun roastKeepsSharpVoiceWithoutMandatoryLongPerformanceOrExtraReview() {
        assertFalse(roast.theatrical)
        assertTrue(AiRegisterPolicy.casual(roast))
        assertEquals(64, AiConversationPolicy.lengthPlan("tiny", persona = roast, incoming = "在干嘛").maxTokens)
        assertNull(AiChatStylePolicy.reviewInstruction(roast, "在干嘛", emptyList()))
        assertTrue(AiPersonaCatalog.resolve("leader").theatrical)
        assertTrue(AiPersonaCatalog.resolve("jiahao").theatrical)
    }

    @Test fun aRewriteThatStopsTheSpiralOutranksOneThatContinuesIt() {
        val original = "我这观众席还等着你鼓掌呢"
        val revised = "有这天赋我还用等你捧场"
        assertEquals(revised, AiChatStylePolicy.better(original, revised) { issues(it, "表演天赋真不错", old, persona = roast) })
    }

    @Test fun repetitionDoesNotFlattenCustomOrSeriousResponses() {
        assertTrue(AiConversationTexture.motifs(roast.copy(customized = true), "嗯", old).isEmpty())
        val serious = AiPersonaCatalog.forIncoming(roast, "认真回答")
        assertTrue(AiConversationTexture.motifs(serious, "嗯", old).isEmpty())
    }
}
