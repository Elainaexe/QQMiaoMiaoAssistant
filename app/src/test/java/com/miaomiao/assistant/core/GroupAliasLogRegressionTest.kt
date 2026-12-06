package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

/** Replays the missed calls from the 18:55–19:00 log, plus false-positive boundaries. */
class GroupAliasLogRegressionTest {
    private val fish = AiPersonaCatalog.resolve("bigfish")
    private fun address(text: String) = GroupParticipationPolicy.address(text, "白毛.exe", fish)
    private fun decide(replyGap: Long = 60_000, interjectGap: Long = 90_000,
                       mentioned: Boolean = false, addressed: Boolean = false, formation: String? = null) =
        GroupParticipationPolicy.decide("这游戏好玩", 1, mentioned, addressed, formation, true, true,
            false, 10, replyGap, true, 0, sinceLastInterjectMs = interjectGap)

    @Test fun standaloneAndStateAliasesFromLatestLogAreDirectCalls() {
        for (text in listOf("臭肥鱼", "肥鱼鱼～", "在吗大肥鱼", "喂，大肥鱼在吗", "白毛.exe！"))
            assertEquals(text, GroupParticipationPolicy.Address.CALL, address(text))
        for (text in listOf("肥鱼鱼生气了", "大肥鱼呢", "臭肥鱼破防了"))
            assertEquals(text, GroupParticipationPolicy.Address.STATE, address(text))
        assertEquals(GroupParticipationPolicy.Address.PREFIX, address("臭肥鱼，笑死我了"))
    }

    @Test fun referencesQuotesOtherRecipientsAndGenericYouDoNotBecomeCalls() {
        for (text in listOf("这条鱼好吃", "蓝鲸的栖息地在哪", "大肥鱼的名字挺好听", "本鱼助手，来聊聊",
            "他说「臭肥鱼」", "> 肥鱼鱼生气了\n现在说别的", "@别人 臭肥鱼在吗", "你在干嘛", "鱼"))
            assertNull(text, address(text))
        assertEquals(GroupParticipationPolicy.Address.CALL, address("鱼在吗"))
        assertNull(GroupParticipationPolicy.address("臭肥鱼", "", AiPersonaCatalog.resolve("natural")))
    }

    @Test fun customAliasesAreLiteralBoundedAndDoNotMatchSingleCharacters() {
        val aliases = GroupParticipationPolicy.aliases("小鲸鱼\n小鲸鱼\n[小白].exe\n鱼\n@别人\n第四条\n第五条")
        assertEquals(listOf("小鲸鱼", "[小白].exe", "第四条"), aliases)
        assertNotNull(GroupParticipationPolicy.address("[小白].exe在吗", "", fish, aliases))
        assertNull(GroupParticipationPolicy.address("小白xexe在吗", "", fish, aliases))
    }

    @Test fun explicitCallsWinOverAReadyFormationAndMentionWinsOverBoth() {
        assertEquals(GroupParticipationPolicy.Action.REPLY, decide(addressed = true, formation = "队形").action)
        assertTrue(decide(mentioned = true, addressed = true, formation = "队形").reason.contains("@"))
    }

    @Test fun metaComplaintRequiresRecentCallBySameConfirmedSpeaker() {
        val recent = listOf(GroupConversationSamples.Message("臭肥鱼", "甲", 1000))
        assertTrue(GroupParticipationPolicy.metaDirected("怎么不理人", "甲", recent, 31_000, "", fish))
        assertFalse(GroupParticipationPolicy.metaDirected("怎么不理人", "乙", recent, 31_000, "", fish))
        assertFalse(GroupParticipationPolicy.metaDirected("怎么不理人", null, recent, 31_000, "", fish))
        assertFalse(GroupParticipationPolicy.metaDirected("怎么不理人", "甲", recent, 121_001, "", fish))
        assertFalse(GroupParticipationPolicy.metaDirected("他说怎么不理人", "甲", recent, 31_000, "", fish))
        assertFalse(GroupParticipationPolicy.metaDirected("「怎么不理人」", "甲", recent, 31_000, "", fish))
    }

    @Test fun confirmedNicknameMentionAlsoEstablishesMetaContext() {
        val recent = listOf(GroupConversationSamples.Message("@白毛.exe 在吗", "甲", 1000))
        assertTrue(GroupParticipationPolicy.metaDirected("人呢", "甲", recent, 31_000, "白毛.exe", fish))
        assertFalse(GroupParticipationPolicy.metaDirected("人呢", "甲", recent, 31_000, "别人", fish))
    }

    @Test fun metaReplyWaitsThirtySecondsAndSamePhraseStaysDeduplicatedForFiveMinutes() {
        assertNotNull(GroupParticipationPolicy.metaBlock(29_999, Long.MAX_VALUE))
        assertNull(GroupParticipationPolicy.metaBlock(30_000, Long.MAX_VALUE))
        assertTrue(GroupParticipationPolicy.metaBlock(60_000, 299_999)!!.contains("五分钟"))
        assertNull(GroupParticipationPolicy.metaBlock(60_000, 300_000))
    }

    @Test fun metaDedupGateSurvivesRestartAndStoresNoPlaintext() {
        val key = "群甲\u0000怎么不理人"
        val gate = AiGroupGate().apply { markSent(key, 1000) }
        val encoded = gate.encode(31_000)
        assertFalse(encoded.contains("群甲")); assertFalse(encoded.contains("怎么不理人"))
        val restored = AiGroupGate().apply { restore(encoded, 31_000) }
        assertNotNull(GroupParticipationPolicy.metaBlock(60_000, restored.sinceLastSent(key, 31_000)))
        assertEquals(Long.MAX_VALUE, restored.sinceLastSent("群乙\u0000怎么不理人", 31_000))
    }

    @Test fun formationHasSeparateThreeMinuteAndTenMinuteGates() {
        assertTrue(GroupParticipationPolicy.formationBlock("卡拉彼丘似了喵", 170_000, Long.MAX_VALUE)!!.contains("170s < 180s"))
        assertNull(GroupParticipationPolicy.formationBlock("卡拉彼丘似了喵", 180_000, 600_000))
        assertTrue(GroupParticipationPolicy.formationBlock("卡拉彼丘似了喵", 180_000, 599_999)!!.contains("同文"))
    }

    @Test fun longFormationRemainsRecognizableButIsNotTruncatedForSending() {
        val text = "长".repeat(97)
        assertTrue(GroupParticipationPolicy.canCopy(text))
        assertNotNull(GroupParticipationPolicy.formationBlock(text, Long.MAX_VALUE, Long.MAX_VALUE))
        assertNull(GroupParticipationPolicy.formationBlock("鲸".repeat(80), Long.MAX_VALUE, Long.MAX_VALUE))
        assertNull(GroupParticipationPolicy.formationBlock("🐋".repeat(79) + "鲸", Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test fun interjectionNeedsBothReplyGapAndItsOwnGap() {
        assertEquals(GroupParticipationPolicy.Action.SKIP, decide(replyGap = 59_999).action)
        assertEquals(GroupParticipationPolicy.Action.SKIP, decide(interjectGap = 89_999).action)
        assertEquals(GroupParticipationPolicy.Action.INTERJECT, decide().action)
        assertEquals(300_000L, GroupParticipationPolicy.interjectionReplyGapMs(240, 300))
    }

    @Test fun nicknameTeasingIsGentleButExplicitHostilityAndRequestsForRoastsAreNot() {
        for (text in listOf("臭肥鱼", "臭肥鱼，笑死我了", "臭肥鱼 你在导管子吗", "肥鱼鱼生气了"))
            assertTrue(text, GroupParticipationPolicy.playfulAddress(text, "", fish))
        for (text in listOf("臭肥鱼，你是傻逼", "臭肥鱼，骂我", "臭肥鱼，救命"))
            assertFalse(text, GroupParticipationPolicy.playfulAddress(text, "", fish))
    }

    @Test fun harshCandidateCannotWinAgainstGentleReplyOrEscapeAFailedRewrite() {
        fun issues(answer: String) = AiChatStylePolicy.issues(answer, "臭肥鱼，笑死我了", fish,
            emptyList(), emptyList(), true, BanterPolicy.HEAVY, gentleAddress = true)
        val harsh = "我草泥马 你脑子里就这点东西？嘴贱 滚犊子"
        assertTrue(issues(harsh).any { it.code == "too_harsh" && it.blocking })
        assertFalse(issues("笑这么大声，鲸都被你吵醒了").any { it.code in setOf("too_harsh", "too_polite", "too_tame") })
        assertEquals("笑这么大声，鲸都被你吵醒了", AiChatStylePolicy.better(harsh, "笑这么大声，鲸都被你吵醒了", evaluate = ::issues))
        assertNull(AiChatStylePolicy.better(harsh, harsh, evaluate = ::issues))
    }
}
