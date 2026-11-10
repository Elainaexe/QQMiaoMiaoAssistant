package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class AiRegisterPolicyTest {
    private val now = 10_000_000L
    private val natural = AiPersonaCatalog.resolve("natural")
    private fun users(vararg lines: String) = lines.map { ChatMemoryMessage("user", it, now - 1_000) }
    private val shortPeer = users("下课了", "好饿", "去吃饭", "我先走啦")
    private fun plan(text: String = "嗯", history: List<ChatMemoryMessage> = shortPeer, group: Boolean? = false,
                     mode: String = "short", persona: PersonaProvider.AiPersona = natural) =
        AiRegisterPolicy.plan(persona, text, history, group, mode, now)

    @Test fun profileUsesOnlyRecentUserMessagesAndNotTheModelsVerboseReplies() {
        val history = shortPeer + listOf(ChatMemoryMessage("assistant", "这是一大段模型自己说的话。".repeat(8), now),
            ChatMemoryMessage("user", "过期旧记录带着句末标点！", now - AiConversationPolicy.SESSION_GAP_MS - 1))
        val result = plan(history = history)
        assertEquals(5, result.profile?.samples)
        assertEquals(3, result.profile?.medianChars)
        assertEquals(0.0, result.profile!!.terminalRate, 0.001)
        assertTrue(result.instruction.contains("不模仿身份、情绪或事实"))
        assertFalse(result.instruction.contains("下课了"))
    }

    @Test fun oneShortMessageIsNotEnoughToDeclareSomeonesPermanentStyle() {
        assertNull(plan(history = emptyList()).profile)
        assertNull(plan(history = users("好", "嗯")).profile)
        assertNotNull(plan(history = users("好", "嗯", "行")).profile)
    }

    @Test fun groupAndUnknownTypeCannotCombineDifferentMembersIntoAPeerProfile() {
        assertNull(plan(group = true).profile)
        assertNull(plan(group = null).profile)
        assertNotNull(plan(group = false).profile)
    }

    @Test fun mediaCredentialsAndOversizedPastesAreNotStyleSamples() {
        val result = AiRegisterPolicy.profile(listOf("[图片]", "表情[动画表情]", "验证码123456", "长".repeat(121)) +
            listOf("@昵称\u2005吃饭了？", "好的", "走吧", "嗯"))!!
        assertEquals(4, result.samples)
        assertEquals(0.25, result.terminalRate, 0.001)
        assertEquals(0.0, result.emojiRate, 0.001)
    }

    @Test fun profileDoesNotCarryFromOneCallOrConversationToAnother() {
        val a = plan()
        val b = plan("这个问题能不能换个角度聊一下", users("这个确实值得说说。", "我觉得可以再看一眼？", "我还想多聊几句。", "先把这件事说完。"))
        assertTrue(a.profile!!.medianChars < b.profile!!.medianChars)
        assertTrue(a.instruction.contains("常省略句末句号"))
        assertFalse(b.instruction.contains("常省略句末句号"))
    }

    @Test fun contentRequestsAndExplanationsAreNeverCappedByThePeersShortMessages() {
        for (incoming in listOf("来几句喵喵语录", "帮我写一段生日祝福", "为什么体测完腿酸", "怎么恢复比较好", "讲个冷笑话")) {
            assertNull(incoming, plan(incoming).reviewAboveChars)
            assertTrue(incoming, AiConversationPolicy.lengthPlan("tiny", persona = natural, incoming = incoming).maxTokens >= 256)
        }
        val history = users("讲个笑话") + ChatMemoryMessage("assistant", "一个不太好懂的笑话", now)
        assertNull(plan("什么意思", history).reviewAboveChars)
    }

    @Test fun longIncomingAndExplicitLongModeCanStillReceiveFullReplies() {
        assertNull(plan("这是对方发来的多件事和具体情况".repeat(6)).reviewAboveChars)
        assertNull(plan(mode = "long").reviewAboveChars)
        assertTrue(plan(history = emptyList(), mode = "medium").targetChars!! > plan(history = emptyList(), mode = "tiny").targetChars!!)
    }

    @Test fun theatricalSmallTalkHasSoftBudgetsButContentRequestsStillGetFullReplies() {
        for (persona in listOf(AiPersonaCatalog.resolve("leader"), AiPersonaCatalog.resolve("chuuni"),
            AiPersonaCatalog.resolve("passive"))) {
            assertEquals(40, plan(persona = persona).reviewAboveChars)
            assertEquals(25, plan(persona = persona, group = true).reviewAboveChars)
            assertNull(plan("帮我写一份工作总结", persona = persona).reviewAboveChars)
            assertTrue(AiRegisterPolicy.issues("角色台词".repeat(12), plan(persona = persona)).any { it.code == "chat_overexplained" })
        }
    }

    @Test fun customNaturalAndSeriousPersonasKeepTheirOwnRequirements() {
        for (persona in listOf(natural.copy(customized = true),
            AiPersonaCatalog.forIncoming(natural, "我现在很难受"))) {
            assertTrue(persona.id, plan(persona = persona).instruction.isEmpty())
            assertNull(plan(persona = persona).reviewAboveChars)
        }
        assertNotNull(plan(persona = AiPersonaCatalog.resolve("cat")).targetChars)
    }

    @Test fun latestLogOverexplainingTriggersARewriteWithoutTruncatingTheCandidate() {
        val original = "那就好，别一缓过来又活蹦乱跳的，明天腿该酸了"
        val issues = AiRegisterPolicy.issues(original, plan("歇了一会儿感觉好多了"))
        assertTrue(issues.any { it.code == "clause_piling" })
        assertTrue(issues.none { it.blocking })
        assertTrue(AiRegisterPolicy.issues("缓过来就好", plan()).isEmpty())
        assertEquals(original, AiConversationPolicy.cleanReply(original))
        assertEquals("不是要现在走，是等雨停再走", AiConversationPolicy.cleanReply("不是要现在走，是等雨停再走"))
    }

    @Test fun numbersAndMeaningfulPunctuationRemainUntouched() {
        for (text in listOf("要1,000还是2,000毫升？", "如果下雨，就晚点走", "怎么了？", "收到！！😊")) {
            assertEquals(text, AiConversationPolicy.cleanReply(text))
        }
        assertEquals(1, AiRegisterPolicy.chars("😊"))
        assertEquals(3, AiRegisterPolicy.chars("好 😊 啊"))
    }

    @Test fun randomDailyBudgetFavorsShortTargetsWithoutFlatteningRoleBudgets() {
        val random = Random(20261019)
        val plans = List(2000) { AiConversationPolicy.lengthPlan("random", random, natural) }
        assertTrue(plans.count { it.maxTokens <= 96 } in 1580..1740)
        assertTrue(plans.count { it.maxTokens == 320 } in 60..140)
        val role = AiPersonaCatalog.resolve("leader")
        assertTrue(AiConversationPolicy.lengthPlan("short", persona = role).maxTokens >
            AiConversationPolicy.lengthPlan("short", persona = natural).maxTokens)
    }

    @Test fun randomLengthChoiceAlsoControlsTheExpressionTarget() {
        val random = Random(20261019)
        val lengths = List(200) { AiConversationPolicy.lengthPlan("random", random, natural, "嗯") }
        assertEquals(setOf("tiny", "short", "medium", "long"), lengths.map { it.mode }.toSet())
        for (length in lengths) {
            val expression = plan(history = emptyList(), mode = length.mode)
            when (length.mode) {
                "tiny" -> assertEquals(8, expression.targetChars)
                "short" -> assertEquals(15, expression.targetChars)
                "medium" -> assertEquals(28, expression.targetChars)
                "long" -> assertNull(expression.reviewAboveChars)
            }
        }
    }

    @Test fun randomDistributionUsesGroupCorpusAsASoftReference() {
        val random = Random(58)
        val plans = List(10_000) { AiConversationPolicy.lengthPlan("random", random, natural) }
        assertTrue(plans.count { it.mode == "tiny" } in 5500..6100)
        assertTrue(plans.count { it.mode == "short" } in 2200..2800)
        assertTrue(plans.count { it.mode == "medium" } in 900..1500)
        assertTrue(plans.count { it.mode == "long" } in 300..700)
    }

    @Test fun punctuationKindsDoNotFlattenQuestionsAndExclamationsIntoPeriods() {
        val expected = mapOf("好。" to AiRegisterPolicy.TerminalKind.PERIOD,
            "好！" to AiRegisterPolicy.TerminalKind.EXCLAMATION, "真的？" to AiRegisterPolicy.TerminalKind.QUESTION,
            "好耶~" to AiRegisterPolicy.TerminalKind.WAVE, "等等；" to AiRegisterPolicy.TerminalKind.SEMICOLON,
            "“真的？”" to AiRegisterPolicy.TerminalKind.QUESTION, "1.5" to AiRegisterPolicy.TerminalKind.NONE,
            "等等..." to AiRegisterPolicy.TerminalKind.NONE, "3.14." to AiRegisterPolicy.TerminalKind.PERIOD)
        expected.forEach { (text, kind) -> assertEquals(text, kind, AiRegisterPolicy.terminalKind(text)) }
        val peer = AiRegisterPolicy.profile(listOf("怎么了？", "真的？", "厉害！", "好耶！"))!!
        assertEquals(1.0, peer.terminalRate, 0.01)
        assertEquals(0.0, peer.periodRate, 0.01)
        assertTrue(plan(history = users("怎么了？", "真的？", "厉害！", "好耶！")).instruction.contains("常省略句末句号"))
    }
}
