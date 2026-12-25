package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiPromptBuilderTest {
    @Test fun aiIdentityDisclosureSwitchAppliesToEveryPersona() {
        val persona = AiPersonaCatalog.resolve("natural").copy(aiSelfAware = false)
        val disclosed = AiPromptBuilder.system(persona, "小喵", false, discloseAiIdentity = true)
        val quiet = AiPromptBuilder.system(persona, "小喵", false, discloseAiIdentity = false)
        assertTrue(disclosed.contains("被直接问是否为 AI、机器人或自动回复时"))
        assertTrue(disclosed.contains("如实承认是 AI / 自动回复"))
        assertFalse(quiet.contains("被直接问是否为 AI、机器人或自动回复时"))
        assertFalse(quiet.contains("不冒充真人或官方"))
    }

    @Test fun accountMentionIsMetadataInBothBigfishVoicesAndOriginalUserIsPreserved() {
        for (voice in listOf(AiPersonaCatalog.VOICE_FISH, AiPersonaCatalog.VOICE_HUMAN)) {
            val fish = AiPersonaCatalog.bigfishVoice(AiPersonaCatalog.resolve("bigfish"), voice)
            for (incoming in listOf("@肥肥的鱼 这是什么喵", "@肥肥的鱼 哦鲸鲸", "@肥肥的鱼 勒子鱼")) {
                val brief = AiPromptBuilder.accountMentionBrief(incoming, "肥肥的鱼", fish)
                assertTrue(brief.contains("账号昵称资料：\"肥肥的鱼\""))
                assertTrue(brief.contains("只有正文另有"))
                assertTrue(fish.extra.contains("@账号昵称里带鱼或鲸不算"))
                assertFalse(fish.voice.mechanism.contains("被叫鱼只纠正"))
                val messages = AiPromptBuilder.messages("system", emptyList(), incoming, brief)
                assertEquals("user" to incoming, messages.last())
            }
        }
    }

    @Test fun mentionBriefRequiresThisAccountAndDoesNotImposeBigfishOnOtherPersonas() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        for (incoming in listOf("@肥肥的鱼助手 你好", "@全体成员 你好", "肥肥的鱼，早", "引用：\"@肥肥的鱼 你好\"")) {
            assertEquals("", AiPromptBuilder.accountMentionBrief(incoming, "肥肥的鱼", fish))
        }
        assertEquals("", AiPromptBuilder.accountMentionBrief("@肥肥的鱼 你好", "", fish))
        val ordinary = AiPromptBuilder.accountMentionBrief("＠小可爱\u2005你好", "小可爱", AiPersonaCatalog.resolve("natural"))
        assertTrue(ordinary.contains("账号昵称资料"))
        assertFalse(ordinary.contains("是鲸不是鱼"))
        assertFalse(AiPromptBuilder.accountMentionBrief("@肥肥的鱼 你好", "肥肥的鱼", fish.copy(customized = true)).contains("是鲸不是鱼"))
    }

    private fun prompt(group: Boolean = false, history: List<ChatMemoryMessage> = emptyList(), recent: List<String> = emptyList()) =
        AiPromptBuilder.system(AiPersonaCatalog.resolve("natural"), "小喵", false) + AiPromptBuilder.brief(AiPersonaCatalog.resolve("natural"), "彳亍", group,
            AiConversationPolicy.lengthPlan("medium").instruction,
            AiConversationPolicy.Context(history, false, "按需承接"), emptyList(), recent)

    @Test fun mediumBanterIsActuallyAggressiveAndHeavyIsNotJustTheSameSwitch() {
        val light = AiPromptBuilder.banterInstruction(0)
        val medium = AiPromptBuilder.banterInstruction(1)
        val heavy = AiPromptBuilder.banterInstruction(2)
        assertTrue(medium.contains("怼天怼地"))
        assertTrue(medium.contains("行吧"))
        assertTrue(medium.contains("不认领"))
        assertTrue(heavy.contains("做满四个动作"))
        assertTrue(heavy.contains("30–45"))
        assertFalse(light.contains("做满四个动作"))
        assertNotEquals(medium, heavy)
    }

    @Test fun banterIntensityDoesNotOverrideSeriousHelpOrCustomPersona() {
        val natural = AiPersonaCatalog.resolve("natural")
        val personas = listOf(
            AiPersonaCatalog.forIncoming(natural, "别开玩笑，认真回答，我现在很难受"),
            natural.copy(customized = true, style = "温柔回应，不要抬杠")
        )
        for (persona in personas) {
            val brief = AiPromptBuilder.brief(persona, "测试对象", false, "简短回答",
                AiConversationPolicy.Context(emptyList(), false, "当前消息"), emptyList(), emptyList(),
                incoming = "请认真帮助我", banter = true, banterLevel = 2)
            val system = AiPromptBuilder.system(persona, "助手", false, banter = true, banterLevel = 2)
            assertFalse(brief.contains("本轮别软"))
            assertFalse(system.contains("吐槽档位=大量"))
        }
    }

    @Test fun finalUserMessageIsOnlyTheActualIncomingTextAndNicknameIsMetadata() {
        val messages = AiPromptBuilder.messages(prompt(), listOf("user" to "旧来信", "assistant" to "旧回复"), " 在干嘛呀 ")
        assertEquals("system", messages.first().first)
        assertTrue(messages.first().second.contains("当前私聊对象的昵称资料：\"彳亍\""))
        assertTrue(messages.first().second.contains("不要当成第三个人"))
        assertEquals("user" to "在干嘛呀", messages.last())
        assertEquals(listOf("system", "user", "assistant", "user"), messages.map { it.first })
    }

    @Test fun assistantOldWordsAreNotDuplicatedIntoHighPriorityInstructions() {
        val result = prompt(recent = listOf("文件里记的是零碎事", "那文件你翻完了吗？"))
        assertFalse(result.contains("文件里记的是零碎事"))
        assertFalse(result.contains("那文件你翻完了吗"))
        assertTrue(result.contains("先读最后一条 user 消息"))
    }

    @Test fun groupNameIsNotTreatedAsTheSpeaker() {
        val result = prompt(group = true)
        assertTrue(result.contains("群名不是某个人的昵称"))
        assertFalse(result.contains("当前私聊对象"))
    }

    @Test fun noHistoryDoesNotClaimThereAreRealSharedExperiences() {
        assertTrue(prompt().contains("本轮没有提供以前的聊天记录"))
        val withHistory = prompt(history = listOf(ChatMemoryMessage("user", "嗨", 1), ChatMemoryMessage("assistant", "你好", 1)))
        assertFalse(withHistory.contains("本轮没有提供以前的聊天记录"))
        assertTrue(withHistory.contains("以前 assistant 的猜测或自述不能作为事实"))
    }

    private fun styled(id: String, incoming: String, recent: List<String> = emptyList(), serious: Boolean = false): String {
        val persona = AiPersonaCatalog.resolve(id).let { if (serious) AiPersonaCatalog.forIncoming(it, "认真回答") else it }
        return AiPromptBuilder.system(persona, "小喵", false) + AiPromptBuilder.brief(persona, "彳亍", false,
            AiConversationPolicy.lengthPlan("medium").instruction, AiConversationPolicy.Context(emptyList(), false, "按需承接"),
            emptyList(), recent, incoming = incoming, localTime = "2026-10-16 17:30 星期五 GMT+08:00")
    }

    @Test fun ordinaryAndAbstractPersonasHaveDifferentSpeakingInstructions() {
        val ordinary = styled("natural", "聊啥")
        val leader = styled("leader", "聊啥")
        assertTrue(ordinary.contains("日常聊天接话"))
        assertTrue(ordinary.contains("直接抛一个具体"))
        assertFalse(ordinary.contains("本轮是抽象整活人格"))
        assertTrue(leader.contains("本轮是抽象整活人格"))
        assertTrue(leader.contains("完整使用会议"))
        assertFalse(leader.contains("本轮按日常聊天接话"))
        assertTrue(styled("support", "你好").contains("荒诞工单"))
        assertTrue(styled("fortune", "你好").contains("虚构签文"))
    }

    @Test fun voiceExamplesAreExplicitlyDemonstrationsRatherThanFabricatedHistory() {
        val system = styled("natural", "你好")
        assertTrue(system.contains("不是当前聊天记录、真实经历或待发送的固定模板"))
        val messages = AiPromptBuilder.messages(system, emptyList(), "你好")
        assertEquals(listOf("system", "user"), messages.map { it.first })
        assertEquals("user" to "你好", messages.last())
    }

    @Test fun timeAndSpeakerMetadataDoNotAuthorizeInventingSomeonesCurrentState() {
        val system = styled("natural", "不干嘛")
        assertTrue(system.contains("2026-10-16 17:30 星期五 GMT+08:00"))
        assertTrue(system.contains("不据此推断任何人困"))
        assertTrue(system.contains("assistant 轮的我指你"))
        assertTrue(system.contains("这是短承接"))
    }

    @Test fun aSeriousTurnDoesNotKeepAbstractVoiceExamplesOrEmojiHints() {
        val system = styled("leader", "认真回答", serious = true)
        assertFalse(system.contains("本轮是抽象整活人格"))
        assertFalse(system.contains("示例来信"))
        assertFalse(system.contains("本人格可用的表情"))
    }

    @Test fun recentEmojiSuggestsVariationRatherThanImposingAnEmojiQuota() {
        assertTrue(styled("natural", "你好", listOf("哈哈😂")).contains("本轮优先只用文字"))
        assertFalse(styled("natural", "你好", listOf("你好")).contains("本轮优先只用文字"))
    }

    @Test fun customPersonaIsNotForcedBackIntoThePresetsGenericCategory() {
        val custom = AiPersonaCatalog.resolve("leader").copy(name = "安静的机器人", description = "惜字如金",
            style = "机械、克制，不开会", voice = AiPersonaVoice(), customized = true)
        val system = AiPromptBuilder.system(custom, "小喵", false)
        assertTrue(system.contains("以用户填写的性格和说话方式为准"))
        assertFalse(system.contains("本轮是抽象整活人格"))
        assertFalse(system.contains("本轮按日常聊天接话"))
        assertFalse(system.contains("示例来信"))
        assertTrue(AiChatStylePolicy.issues("你好", "你好", custom, emptyList(), emptyList()).isEmpty())
    }

    @Test fun mediaPlaceholderDoesNotAuthorizePretendingToHaveSeenTheImage() {
        for (incoming in listOf("表情[动画表情]", "[图片]", "[表情]")) {
            val system = styled("natural", incoming)
            assertTrue(system.contains("看不到图像的内容"))
            assertTrue(system.contains("不指责对方糊弄"))
        }
        assertFalse(styled("natural", "我说的表情不是这个意思").contains("这轮只有一个媒体占位符"))
    }

    @Test fun reviewRequestKeepsActualIncomingAndExplicitDraftWithoutPromotingDraftToSystem() {
        val draft = "冰箱里为什么冷？因为门关着门还笑不出来。"
        val old = listOf("user" to "在干嘛", "assistant" to "刚刷到一个冷知识")
        val original = AiPromptBuilder.messages(styled("natural", "什么冷笑话"), old, "@故事里的枫 什么冷笑话")
        val messages = AiPromptBuilder.reviewMessages(original, draft, "句子要通顺，包袱要成立")
        assertEquals(original, messages.take(original.size))
        assertEquals(listOf("system", "user", "assistant", "user", "assistant", "user"), messages.map { it.first })
        assertEquals("user" to "@故事里的枫 什么冷笑话", messages[messages.lastIndex - 2])
        assertEquals("assistant" to draft, messages[messages.lastIndex - 1])
        assertTrue(messages.last().second.contains("仍然回复原来那条来信"))
        assertTrue(messages.last().second.contains("句子要通顺"))
        assertFalse(messages.first().second.contains(draft))
        assertFalse(messages.first().second.contains("刚刷到一个冷知识"))
    }
}
