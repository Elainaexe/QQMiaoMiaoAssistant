package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.meme.*
import org.junit.Assert.*
import org.junit.Test

class GroupMemberHintsTest {
    private val page = GroupObservedContext.Snapshot(emptyList(), sender = "甲")
    private fun record(text: String, sender: String = "甲") = ChatMemoryProfile(ChatMemoryConversation("群", true), true)
        .remember(GroupSpeakerPolicy.memoryText(text, sender), "知道了", 500).messages
    private fun bubble(text: String, sender: String? = "乙", top: Int = 500) = UnreadMessageSelector.Bubble(text, top, 90, 700, sender)
    private fun hints(text: String, history: List<ChatMemoryMessage>) = GroupMemberHints.derive(text, page, history, 1000)

    @Test fun savedHeaderRoundTripsAfterFlattening() {
        val text = record("聊聊", "甲】乙").first().text
        assertEquals("甲】乙", GroupObservedContext.memorySpeaker(text))
        assertEquals("聊聊", GroupObservedContext.memoryBody(text))
    }
    @Test fun historyDataRestoresSpeaker() {
        val rows = StructuredJson.parse(GroupObservedContext.historyData(record("你好").map { it.role to it.text })) as List<*>
        assertEquals("甲", (rows.first() as Map<*, *>)["s"])
    }
    @Test fun savedTurnsActuallyReachFollowUp() {
        assertEquals(2, GroupTurnFocus.select("继续", page, record("上回的故事"), 1000).history.size)
    }
    @Test fun flattenedMixedTurnsAreNotAttributed() {
        assertNull(GroupObservedContext.memorySpeaker(record("前半句\n" + GroupSpeakerPolicy.memoryText("后半句", "乙")).first().text))
    }
    @Test fun relatedTopicFromRepeatedActivity() {
        assertEquals(setOf(MemeScope.GAME), hints("又掉分了", record("今晚排位")).topics)
    }
    @Test fun noBorrowingOrDuplicateLearning() {
        assertTrue(hints("又掉分了", record("今晚排位", "乙")).tags.isEmpty())
        assertTrue(hints("又掉分了", record("又掉分了")).tags.isEmpty())
        assertTrue(hints("又掉分了", record("你喜欢游戏吗？")).tags.isEmpty())
    }
    @Test fun negativeAndNewTopicSuppressOldPreference() {
        val old = record("我喜欢打游戏")
        assertTrue(hints("我不玩游戏了", old).tags.isEmpty())
        assertTrue(hints("今天吃什么", old).tags.isEmpty())
        assertTrue(hints("游戏", old + record("我讨厌游戏")).tags.isEmpty())
    }
    @Test fun personCanStopAndResumeJokes() {
        assertTrue(hints("聊聊天", record("正常说话")).plain)
        assertFalse(hints("来个梗", record("正常说话")).plain)
    }
    @Test fun explicitRecallDoesNotTurnActivityIntoPreference() {
        val question = "还记得我喜欢干什么吗？"
        assertEquals(listOf("音乐"), hints(question, record("我喜欢听歌") + record("开黑") + record("排位")).tags)
        assertTrue(hints(question, record("我喜欢听歌", "乙")).tags.isEmpty())
        assertTrue(hints(question, record("我喜欢听歌") + record("我不喜欢听歌了")).tags.isEmpty())
    }
    @Test fun newlineAfterFullNameIsValidButQuotedMentionIsNot() {
        assertTrue(MentionDetector.mentionsMe("@助手\n还在吗", "助手"))
        assertFalse(MentionDetector.mentionsMe("> @助手\n还在吗", "助手"))
    }
    @Test fun noFutureOrExpiredInterests() {
        val archive = record("我喜欢游戏")
        for (now in listOf(100L, 31L * 86_400_000)) assertTrue(GroupMemberHints.derive("排位", page, archive, now).tags.isEmpty())
        assertTrue(GroupMemberHints.derive("排位", page.copy(hasLaterMessages = true), archive, 900).tags.isEmpty())
    }
    @Test fun activeInterestsRankOnlyMatchedMemes() {
        fun hit(title: String, scope: MemeScope) = MemeHit(MemeEntry(title, title, meaning = "示例", scope = scope), title, 0, title.length)
        val hits = listOf(hit("很长的词", MemeScope.GENERAL), hit("开黑", MemeScope.GAME))
        val member = hints("排位", record("我喜欢游戏"))
        assertEquals("开黑", MemePrompt.render(hits, 1000, false, false, 1, member = member).hits.single().entry.title)
        assertTrue(MemePrompt.render(emptyList(), 1000, false, false, member = member).text.isEmpty())
    }
    @Test fun topicLookupRequiresInvitationAndRespectsStop() {
        val lib = MemeLibrary(listOf(object : MemeSource {
            override val version = "test"
            override fun entries() = listOf(MemeEntry("play", "双排", meaning = "一起玩", scope = MemeScope.GAME))
        }))
        val request = "来个游戏梗"
        val profile = hints(request, record("我喜欢打游戏。"))
        fun pick(text: String, member: GroupMemberHints.Hints) = lib.reference(text, groupName = "群", member = member, preview = true).selected
        assertEquals("play", pick(request, profile).single().entry.id)
        assertTrue(pick("游戏", profile).isEmpty())
        assertTrue(pick(request, profile.copy(plain = true)).isEmpty())
        assertTrue(pick(request, GroupMemberHints.Hints()).isEmpty())
    }
    @Test fun longerMessagesKeepSixRows() {
        val rows = (1..12).map { GroupConversationSamples.Message("内容$it", "乙", 500) }
        assertEquals(rows.takeLast(6), GroupTurnFocus.select("我们今天一起去吃顿好吃的吧", page.copy(messages = rows), emptyList(), 800).snapshot.messages)
    }
    @Test fun officialNameNotBodyIsExcluded() {
        assertNotNull(GroupAutomationPolicy.reason("欢迎", "Q群管家"))
        assertNull(GroupAutomationPolicy.reason("Q群管家", "不是Q群管家"))
        assertTrue(GroupAutomationPolicy.ignoredSender("自定义", listOf("自定义")))
    }
    @Test fun botDoesNotHideHumanMention() {
        val actual = bubble("@助手 在吗")
        assertEquals(actual, GroupMentionPolicy.locateInline(listOf(bubble("@助手 欢迎", "Q群管家", 100), actual), 1080, 2300, "助手") { false })
    }
    @Test fun clippedNameWithoutColonNeedsSingleVerifiedTail() {
        val actual = bubble("@助手 你好", "长长的昵称甲")
        fun locate(rows: List<UnreadMessageSelector.Bubble>, count: Int = 1) = GroupMentionPolicy.locateBadgeTail(
            "[有人@我]长长的昵称", "", rows, 1080, 2300, count, "助手")
        assertEquals(actual, locate(listOf(actual)))
        assertNull(locate(listOf(actual), 2))
        assertNull(locate(listOf(actual.copy(text = "@别人 你好"))))
        assertNull(locate(listOf(actual.copy(top = 100, sender = "长长的昵称乙"), actual)))
    }
    @Test fun onlyFreshVerifiedMentionsSurviveScrolling() {
        val expected = AiBubblePolicy.Continuation("@助手 你好", "", false, true, "甲", true, System.currentTimeMillis())
        fun latest(row: UnreadMessageSelector.Bubble, turn: AiBubblePolicy.Continuation = expected) =
            GroupIncomingScorer.replyEvidence(listOf(row), 1080, 2300, turn, listOf("助手")) { false }.latestIncoming
        assertEquals(expected.incoming, latest(bubble("其他消息")))
        assertNotEquals(expected.incoming, latest(bubble("其他消息"), expected.copy(verifiedMentionAt = 1)))
        // 租约有效时，后续普通消息（包括昵称暂时读不到）继续让位，不当作来信变化。
        assertEquals(expected.incoming, latest(bubble("其他消息", null)))
        assertNotEquals(expected.incoming, latest(bubble("别回了", "甲")))
        assertNotEquals(expected.incoming, latest(bubble(expected.incoming)))
    }
    @Test fun mediaBoostIsBounded() {
        val queue = MediaProbeQueue()
        assertTrue(queue.ready("群", 0))
        queue.opened("群", 0)
        assertFalse(queue.ready("群", 89_999))
        assertTrue(queue.ready("群", 90_000))
    }
}
