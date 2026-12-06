package com.miaomiao.assistant.core

import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test

/** Cases from the 16:40–16:45 three-person session, with neutral participant names. */
class GroupLatestLogRegressionTest {
    @Before fun reset() { MentionDetector.clearConfirmedNames() }
    @After fun clear() { MentionDetector.clearConfirmedNames() }
    private fun bubble(text: String, sender: String? = "甲", top: Int = 312) =
        UnreadMessageSelector.Bubble(text, top, 80, 780, sender)
    private fun decision(gap: Long, hot: Int = 6, quota: Boolean = true, roll: Int = 0, required: Long = GroupParticipationPolicy.interjectionGapMs(hot)) =
        GroupParticipationPolicy.decide("这游戏好玩", 1, false, false, null, true, true, false, hot, gap, quota, roll, required)

    @Test fun visibleFirstBubbleMatchesExplicitMentionWithoutRemovingItsRecipient() {
        val text = "@白毛.exe 大肥鱼快出来"
        val found = GroupMentionPolicy.locate("[有人@我]甲: $text",
            listOf(bubble(text), bubble("+1", "乙", 1700)), 1080, 2344)
        assertEquals(text, found?.text)
        assertEquals("甲", found?.sender)
        assertTrue(MentionDetector.forMessage(text, "[有人@我]甲: $text", "", ""))
        assertFalse(GroupMentionPolicy.matches(text, "@其他人 大肥鱼快出来"))
        assertNull(GroupMentionPolicy.locate("[有人@我]甲: $text", listOf(bubble(text, "乙")), 1080, 2344))
    }

    @Test fun clippedPreviewWithoutEllipsisAndQqMentionSpaceFindCompleteBubble() {
        val full = "@白毛.exe\u2005你在干嘛"
        assertEquals(full, GroupMentionPolicy.locate("[有人@我]甲: @白毛.exe 你在",
            listOf(bubble(full)), 1080, 2344)?.text)
        assertTrue(MentionDetector.mentionsMe(full, "白毛.exe"))
        assertFalse(MentionDetector.forMessage("+1", "[有人@我]甲: @白毛.exe 你在", "", ""))
    }

    @Test fun confirmedNicknameWorksInSameChatWithBlankSettingAndNeverGuessesOtherRecipients() {
        assertFalse(MentionDetector.mentionsInChat("@白毛.exe 在吗", "群甲", ""))
        assertEquals("白毛.exe", MentionDetector.confirmForChat("群甲", "@白毛.exe 在干嘛"))
        assertTrue(MentionDetector.mentionsInChat("@白毛.exe 大肥鱼快出来", "群甲", ""))
        assertFalse(MentionDetector.mentionsInChat("@白毛.exe 在吗", "群乙", ""))
        assertFalse(MentionDetector.mentionsInChat("@其他人 在吗", "群甲", ""))
        assertFalse(MentionDetector.mentionsInChat("他说「@白毛.exe 在吗」", "群甲", ""))
        assertEquals("手填昵称", MentionDetector.nicknameForChat("群甲", "手填昵称"))
        MentionDetector.clearConfirmedNames()
        assertFalse(MentionDetector.mentionsInChat("@白毛.exe 在吗", "群甲", ""))
    }

    @Test fun ambiguousAllMemberAndQuotedMentionsNeverSupplyAnAccountName() {
        for (body in listOf("@甲 @乙 在吗", "@全体成员 注意", "他说「@甲 你好」", "> @甲 旧话\n现在没叫你"))
            assertNull(body, MentionDetector.confirmForChat("群", body))
        assertEquals("", MentionDetector.nicknameForChat("群", ""))
    }

    @Test fun fishAliasesAndSelfNameAreDirectAddressesButGenericYouAndDiscussionAreNot() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        for (text in listOf("臭肥鱼，你在干嘛", "大肥鱼快出来", "本鱼，来聊聊", "喂，大肥鱼在吗"))
            assertTrue(text, GroupParticipationPolicy.addressed(text, "", fish))
        for (text in listOf("你在干嘛", "？", "大肥鱼的名字挺好听", "本鱼助手，来聊聊", "他说「大肥鱼快出来」"))
            assertFalse(text, GroupParticipationPolicy.addressed(text, "", fish))
        assertFalse(GroupParticipationPolicy.addressed("大肥鱼快出来", "", AiPersonaCatalog.resolve("natural")))
    }

    @Test fun smallGroupNeedsThreeConfirmedCopiesFromAtLeastTwoPeople() {
        val text = "卡猫娘千万不要玩命运"
        for (names in listOf(listOf("甲", "乙"), listOf("甲", "甲", "甲"), listOf("甲", "乙", null))) {
            val samples = GroupConversationSamples()
            samples.observe("群", names.mapIndexed { i, n -> bubble(text, n, 500 + i * 200) }, 1080, 2344, 1000, names.size)
            assertNull(samples.formation("群", text, 1000))
        }
        val samples = GroupConversationSamples()
        val page = listOf(bubble(text, "甲", 500), bubble(text, "乙", 700), bubble(text, "甲", 900))
        samples.observe("群", page, 1080, 2344, 1000, 3)
        repeat(5) { samples.observe("群", page, 1080, 2344, 2000, 3) }
        assertEquals(3, samples.recent("群", 2000).size)
        assertEquals(text, samples.formation("群", text, 2000))
        assertNull(samples.formation("群", text, 121_001))
    }

    @Test fun interjectionUsesTwoMinutesOrNinetySecondsInHotChatAndKeepsLongerUserInterval() {
        assertEquals(GroupParticipationPolicy.Action.SKIP, decision(119_999).action)
        assertEquals(GroupParticipationPolicy.Action.INTERJECT, decision(120_000).action)
        assertEquals(GroupParticipationPolicy.Action.SKIP, decision(89_999, hot = 10).action)
        assertEquals(GroupParticipationPolicy.Action.INTERJECT, decision(90_000, hot = 10).action)
        val required = GroupParticipationPolicy.interjectionGapMs(10, 240, 300)
        assertEquals(300_000L, required)
        assertEquals(GroupParticipationPolicy.Action.SKIP, decision(120_000, hot = 10, required = required).action)
        assertEquals(GroupParticipationPolicy.Action.SKIP, decision(300_000, quota = false).action)
        assertEquals(GroupParticipationPolicy.Action.SKIP, decision(300_000, roll = 15).action)
    }

    @Test fun skipLogDistinguishesWaitQuotaAndRandomRoll() {
        assertTrue(decision(37_000).reason.contains("83s"))
        assertTrue(decision(300_000, quota = false).reason.contains("2/2"))
        assertTrue(decision(300_000, roll = 63).reason.contains("roll=63"))
        assertTrue(decision(300_000, hot = 5).reason.contains("热聊不足"))
    }

    @Test fun mentionOrAllowlistNeverOverridesBlacklistAndRulesRemainIndependentWhenConfigured() {
        assertNotNull(GroupReplyPolicy.listSkipReason("群", true, 2, 1, true, listOf("群"), listOf("群"), true))
        assertNotNull(GroupReplyPolicy.listSkipReason("其他群", true, 2, 1, true, listOf("群"), emptyList(), true))
        assertNull(GroupReplyPolicy.listSkipReason("群", true, 0, 1, false, emptyList(), emptyList(), true))
        assertNotNull(GroupReplyPolicy.listSkipReason("群", true, 0, 2, false, emptyList(), emptyList(), false))
        assertNull(GroupReplyPolicy.listSkipReason("群", true, 1, 2, true, listOf("群"), emptyList(), true))
        assertNull(GroupReplyPolicy.listSkipReason("群", false, 0, 0, true, emptyList(), listOf("群"), true))
    }
}
