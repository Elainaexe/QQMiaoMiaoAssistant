package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiLatestLogRegressionTest {
    private val natural = AiPersonaCatalog.resolve("natural")
    private fun issues(reply: String, incoming: String, recent: List<String> = emptyList()) =
        AiChatStylePolicy.issues(reply, incoming, natural, emptyList(), recent)

    @Test fun identityQuestionDoesNotAuthorizeLyingOrAnImprovementReport() {
        val old = issues("不是人机，冷笑话确实翻车了😅 我换个正常话题", "。。。。 你是人机吗")
        assertTrue(old.any { it.code == "false_identity" && it.blocking })
        assertTrue(old.any { it.code == "repair_report" })
        val honest = issues("这条是自动回复，刚才那句确实没讲明白", "你是人机吗")
        assertFalse(honest.any { it.blocking })
        assertFalse(issues("不是人机的问题，是网络延迟", "这游戏掉帧什么原因").any { it.code == "false_identity" })
    }

    @Test fun latestFabricatedHabitAndItsFakeSourceAreNotSentAgain() {
        for (bad in listOf("我最近迷上看别人拆快递", "我平时喜欢看开箱", "我一直在追这部剧", "我刚刷到一个冷知识", "我昨天买了一个闹钟")) {
            assertTrue(bad, issues(bad, "啥话题").any { it.code == "invented_biography" && it.blocking })
        }
        for (good in listOf("我觉得拆快递那个瞬间挺解压", "香蕉其实是浆果，草莓反而不算", "如果我买了个闹钟还起不来，那它可能白上班了", "你说你最近迷上看开箱", "我不是说我最近喜欢开箱")) {
            assertFalse(good, AiChatStylePolicy.inventedBiography(good))
        }
    }

    @Test fun theOtherPersonsHabitCannotBecomeTheAccountOwnersBiography() {
        val history = listOf(ChatMemoryMessage("user", "我最近迷上看开箱", 1), ChatMemoryMessage("assistant", "开箱那一下挺解压", 1))
        val result = AiChatStylePolicy.issues("我最近也迷上看开箱", "有啥好聊的", natural, history, emptyList())
        assertTrue(result.any { it.code == "invented_biography" })
    }

    @Test fun theOtherPersonsTirednessCannotJustifyInventingAnOwnBodyState() {
        val old = listOf(ChatMemoryMessage("user", "我刚下班，好累", 1), ChatMemoryMessage("assistant", "先缓缓", 1))
        for (answer in listOf("我也好累", "我刚下班", "就是有点困")) {
            assertTrue(answer, AiChatStylePolicy.issues(answer, "上课累死我了", natural, old, emptyList())
                .any { it.code == "invented_state" && it.blocking })
        }
        for (answer in listOf("你刚说我好累，先缓缓吧", "你刚下班就来上课，确实累", "你就是有点困", "如果我也累倒了，这课怕是能申请耐力赛", "我觉得这课挺耗精力", "我困惑的是这个算法")) {
            assertFalse(answer, issues(answer, "上课累死我了").any { it.code == "invented_state" })
        }
    }

    @Test fun commentsOnCurrentExpressionAreNotFabricatedLifeExperiences() {
        for (answer in listOf("我最近看起来像个冷场机器吗", "我最近看法变了", "我最近跑题了", "我觉得开箱挺有意思")) {
            assertFalse(answer, AiChatStylePolicy.inventedBiography(answer))
        }
    }

    @Test fun notUnderstandingAJokeRequiresAnExplanationNotAnotherJoke() {
        val history = listOf(ChatMemoryMessage("user", "什么冷笑话", 1), ChatMemoryMessage("assistant", "冰箱里为什么冷？因为门关着门还笑不出来。", 1))
        assertEquals(AiChatStylePolicy.Move.EXPLAIN, AiChatStylePolicy.turn("听不懂", history).move)
        val old = AiChatStylePolicy.issues("哈哈我讲劈了。换个：什么动物最爱贴在墙上？壁虎。", "听不懂", natural, history, emptyList())
        assertTrue(old.any { it.code == "explanation_evaded" })
        assertNotNull(AiChatStylePolicy.reviewInstruction(natural, "听不懂", history))
    }

    @Test fun repeatedSelfBlameIsDifferentFromOneBriefAcknowledgement() {
        val recent = listOf("哈哈我讲劈了", "冷笑话确实翻车了")
        assertTrue(issues("这毛病我认", "好吧", recent).any { it.code == "repeated_self_blame" })
        assertFalse(issues("刚才是我认错人了", "你认错人了").any { it.code == "repeated_self_blame" })
    }

    @Test fun acceptanceOfAJokeNeedsActualEarlierOfferAndNormalDontKnowKeepsItsMeaning() {
        assertEquals(AiChatStylePolicy.Move.RESPOND, AiChatStylePolicy.turn("讲一个", emptyList()).move)
        val offer = listOf(ChatMemoryMessage("user", "无聊", 1), ChatMemoryMessage("assistant", "讲个笑话？", 1))
        assertEquals(AiChatStylePolicy.Move.TELL_JOKE, AiChatStylePolicy.turn("讲一个", offer).move)
        assertNull(AiChatStylePolicy.reviewInstruction(natural, "好的", emptyList()))
    }

    @Test fun aRewrittenDraftMayWinATieButNeverOverridesABlockingMistake() {
        val original = "小明去理发，理发师问剪到哪儿，小明说剪到下班。"
        val revised = "闹钟：我上班了。被窝：已读不回。"
        assertEquals(revised, AiChatStylePolicy.better(original, revised, true) { emptyList() })
        assertEquals(original, AiChatStylePolicy.better(original, "我是真人", true) { issues(it, "你是人机吗") })
        assertEquals(original, AiChatStylePolicy.better(original, null, true) { emptyList() })
    }

    @Test fun latestMealReportCannotInventWhatTheAccountOwnerAte() {
        for (answer in listOf("刚吃完，还没想好算晚饭还是夜宵 😅 你呢，吃了没？", "我吃了老友粉", "还没吃晚饭")) {
            assertTrue(answer, issues(answer, "晚上吃了什么").any { it.code == "invented_state" && it.blocking })
        }
        for (answer in listOf("你刚吃完就饿了？", "如果我吃了这碗粉，估计得找水", "我吃了个教训", "吃亏的是这家店", "我觉得这名字挺亲切")) {
            assertFalse(answer, issues(answer, "我吃的老友粉").any { it.code == "invented_state" })
        }
    }

    @Test fun casualEvaluationIsNotAnInvitationToInvestigateTheSoup() {
        val old = listOf(ChatMemoryMessage("user", "我吃的老友粉", 1),
            ChatMemoryMessage("assistant", "酸笋一上桌那味儿就赢了，闻着冲吃着香。", 1))
        assertEquals(AiChatStylePolicy.Move.EVALUATE, AiChatStylePolicy.turn("还行", old).move)
        assertEquals(AiChatStylePolicy.Move.EVALUATE, AiChatStylePolicy.turn("不是很喜欢吃把", old).move)
        val reply = "还行这评价听着就有点勉强，是酸笋味不太对还是汤头不够浓？"
        assertTrue(AiChatStylePolicy.issues(reply, "还行", natural, old, emptyList()).any { it.code == "unasked_analysis" })
        assertNotNull(AiChatStylePolicy.reviewInstruction(natural, "还行", old))
        assertTrue(AiChatStylePolicy.issues("那就是不太合胃口呗，粉这东西本来就看个人口味。", "不是很喜欢吃把", natural, old, emptyList())
            .any { it.code == "generic_lecture" })
        assertFalse(AiChatStylePolicy.issues("那下次换一家呗", "不是很喜欢吃把", natural, old, emptyList()).any { it.blocking })
        for (question in listOf("还行，为什么这家这么贵？", "怎么做才好吃", "不是很喜欢，这是什么原因")) {
            assertEquals(question, AiChatStylePolicy.Move.RESPOND, AiChatStylePolicy.turn(question, old).move)
        }
    }

    @Test fun correctionReviewRetractsTheAssistantsUnconfirmedDetails() {
        val old = listOf(ChatMemoryMessage("user", "不是很喜欢吃把", 1),
            ChatMemoryMessage("assistant", "是酸笋味不太对还是汤头不够浓？", 1))
        assertEquals(AiChatStylePolicy.Move.CORRECT, AiChatStylePolicy.turn("我是说味道", old).move)
        val instruction = AiChatStylePolicy.reviewInstruction(natural, "我是说味道", old).orEmpty()
        assertTrue(instruction.contains("撤掉猜测"))
        assertTrue(instruction.contains("助手自己猜"))
    }
}
