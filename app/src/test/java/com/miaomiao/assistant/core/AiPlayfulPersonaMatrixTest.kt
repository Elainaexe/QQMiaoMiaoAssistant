package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.random.Random

@RunWith(Parameterized::class)
class AiPlayfulPersonaMatrixTest(private val id: String) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}") fun personas() =
            AiPersonaCatalog.all.filter { it.theatrical && it.scenes.isNotEmpty() }.map { arrayOf(it.id) }
    }
    private val persona = AiPersonaCatalog.resolve(id)
    private fun issues(answer: String) = AiChatStylePolicy.issues(answer, "没干啥", persona, emptyList(), emptyList())

    @Test fun allFiveComparisonScenesProvideRoleExamplesWithoutInjectingRealHistory() {
        val examples = AiPersonaScenes.comparison.map { incoming ->
            val result = AiPersonaScenes.examples(persona, incoming, emptyList())
            assertEquals("$id / $incoming", 1, result.size)
            assertFalse("$id / $incoming", result.any { AiChatStylePolicy.inventedBiography(it.reply) })
            val length = AiConversationPolicy.lengthPlan("short", persona = persona)
            val system = AiPromptBuilder.system(persona, "喵", false) + AiPromptBuilder.brief(persona, "测试", false, length.instruction,
                AiConversationPolicy.Context(emptyList(), false, "按需"), emptyList(), emptyList(), incoming = incoming)
            assertTrue(system.contains(result.single().reply))
            assertEquals(listOf("system", "user"), AiPromptBuilder.messages(system, emptyList(), incoming).map { it.first })
            result.single().reply
        }
        assertEquals(5, examples.toSet().size)
    }

    @Test fun roleBudgetPreservesCompactChoiceAndAllowsCompleteStructure() {
        val tiny = AiConversationPolicy.lengthPlan("tiny", persona = persona)
        val short = AiConversationPolicy.lengthPlan("short", persona = persona)
        val long = AiConversationPolicy.lengthPlan("long", persona = persona)
        assertTrue(tiny.maxTokens < short.maxTokens)
        assertTrue(short.maxTokens < long.maxTokens)
        assertTrue(tiny.instruction.contains("紧凑"))
        val random = (0..30).map { AiConversationPolicy.lengthPlan("random", Random(it), persona) }
        assertFalse(random.any { it.maxTokens == tiny.maxTokens })
        assertTrue(random.map { it.maxTokens }.toSet().size >= 2)
    }

    @Test fun genericSocialReplyCannotBeatRoleConsistentCandidate() {
        val role = AiPersonaScenes.examples(persona, "上课累死我了", emptyList()).single().reply
        val generic = "那也挺好，周六就该这么过"
        assertTrue(issues(generic).any { it.code == "flat_character" && it.blocking })
        assertFalse(issues(role).any { it.code == "flat_character" })
        assertEquals(role, AiChatStylePolicy.better(role, generic, true, ::issues))
        assertNotNull(AiChatStylePolicy.reviewInstruction(persona, "没干啥", emptyList()))
    }

    @Test fun seriousRequestTemporarilyRestoresNormalBudgetAndDoesNotLeakRoleScenes() {
        val serious = AiPersonaCatalog.forIncoming(persona, "别开玩笑，认真回答，我现在很难受")
        assertTrue(serious.serious)
        assertEquals(64, AiConversationPolicy.lengthPlan("tiny", persona = serious).maxTokens)
        assertTrue(AiPersonaScenes.examples(serious, "聊啥", emptyList()).isEmpty())
        assertFalse(AiPersonaCatalog.forIncoming(persona, "我就是喜欢放假").serious)
    }
}
