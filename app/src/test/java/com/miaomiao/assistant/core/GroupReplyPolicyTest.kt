package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupReplyPolicyTest {
    @org.junit.Test fun explicitOtherMentionDoesNotBecomeACallToTheAssistant() {
        org.junit.Assert.assertTrue(GroupReplyPolicy.addressedElsewhere("@小鸟游星野 来看一下", false, "肥肥的鱼"))
        org.junit.Assert.assertTrue(GroupReplyPolicy.addressedElsewhere("@塚野 又做了什么坏事呀？", false, ""))
        org.junit.Assert.assertFalse(GroupReplyPolicy.addressedElsewhere("@肥肥的鱼 你好", false, "肥肥的鱼"))
        org.junit.Assert.assertFalse(GroupReplyPolicy.addressedElsewhere("@肥肥的鱼 你好", true, ""))
        org.junit.Assert.assertFalse(GroupReplyPolicy.addressedElsewhere("大家晚上好", false, ""))
        org.junit.Assert.assertFalse(GroupReplyPolicy.addressedElsewhere("他说「@塚野 你好」", false, ""))
    }

    @Test fun sameSpeakerFollowupAfterAddressingAnotherMemberIsNotTreatedAsNewConversation() {
        val messages = listOf(
            GroupConversationSamples.Message("@小冰 你看这个", "甲", 1_000),
            GroupConversationSamples.Message("这个思路也挺好", "甲", 1_500)
        )
        assertTrue(GroupReplyPolicy.continuesOtherMention(messages, "这个思路也挺好", "甲", listOf("肥肥的鱼"), 1_500))
        assertFalse(GroupReplyPolicy.continuesOtherMention(messages, "@肥肥的鱼 你看这个", "甲", listOf("肥肥的鱼"), 1_500))
        assertFalse(GroupReplyPolicy.continuesOtherMention(messages, "这个思路也挺好", "乙", listOf("肥肥的鱼"), 1_500))
        assertFalse(GroupReplyPolicy.continuesOtherMention(messages, "这个思路也挺好", "甲", listOf("肥肥的鱼"), 50_000))
    }

    @Test fun anAcknowledgmentFromTheNamedMemberContinuesTheOtherConversation() {
        val previous = GroupConversationSamples.Message("@01 粪作玩风之歌", "甲", 1_000)
        val reaction = GroupConversationSamples.Message("可别", "01", 9_000)
        val names = listOf("肥肥的鱼")
        assertTrue(GroupReplyPolicy.continuesOtherMention(listOf(previous, reaction), reaction.text, "01", names, 9_000))
        assertFalse(GroupReplyPolicy.continuesOtherMention(listOf(previous, reaction.copy(sender = "乙")), reaction.text, "乙", names, 9_000))
        assertFalse(GroupReplyPolicy.continuesOtherMention(listOf(previous, reaction, reaction), reaction.text, "01", names, 9_000))
        assertFalse(GroupReplyPolicy.continuesOtherMention(listOf(previous, reaction.copy(at = 18_000)), reaction.text, "01", names, 18_000))
    }
    private fun check(chat: String = "名单外的群", isGroup: Boolean? = true, mode: Int = 1,
                      only: Boolean = true, whitelist: List<String> = listOf("测试群"),
                      blacklist: List<String> = emptyList(), mentioned: Boolean = false) =
        GroupReplyPolicy.check(chat, isGroup, mode, only, whitelist, blacklist, mentioned)

    @Test fun latestLogGroupsCannotFallThroughToFixedTextOnTheirFirstVisit() {
        for (chat in listOf("圣巢总部", "渊渊专属卡丘猫咖", "程序设计交流", "galgame茶话会")) {
            val policy = check(chat)
            assertFalse(policy.allowed)
            for (mode in 2..3) {
                val plan = ReplyPipeline.decide(ReplyInput(ruleMatched = false, aiReady = false,
                    aiReason = "AI 群名单未命中", fallbackEnabled = true, mode = mode,
                    groupRulesAllowed = policy.allowed, groupRulesReason = policy.reason))
                assertEquals(chat, ReplySource.NONE, plan.source)
                assertEquals(policy.reason, plan.reason)
            }
        }
    }

    @Test fun emptyRestrictedListBlocksLocalGroupRepliesToo() {
        assertFalse(check(whitelist = emptyList()).allowed)
        assertFalse(check(whitelist = listOf(" ", "\u200B")).allowed)
        assertTrue(check(only = false, whitelist = emptyList()).allowed)
    }

    @Test fun allowedGroupStillRepliesAndAtModeNeedsMentionEvidence() {
        assertTrue(check("测试群").allowed)
        assertFalse(check("测试群", mode = 2).allowed)
        assertTrue(check("测试群", mode = 2, mentioned = true).allowed)
        assertFalse(check(mentioned = true).allowed)
    }

    @Test fun blacklistWinsEvenWhenWhitelistMatchesAndBlacklistPrefixesOverlap() {
        assertFalse(check("测试群", blacklist = listOf("测", "测试")).allowed)
        assertFalse(check("测试", whitelist = listOf("测试"), blacklist = listOf("测试群一", "测试群二")).allowed)
    }

    @Test fun privateChatsAndExplicitIndependentRulesKeepTheirBehaviour() {
        assertTrue(check(isGroup = false).allowed)
        assertTrue(check(mode = 0).allowed)
        assertFalse(check(isGroup = null).allowed)
    }

    @Test fun updatedSettingsCanRevokeAnAlreadyPreparedReply() {
        assertTrue(check("测试群").allowed)
        assertFalse(check("测试群", whitelist = listOf("另一个群")).allowed)
        assertFalse(check("测试群", mode = 2, mentioned = false).allowed)
        assertFalse(check("测试群", blacklist = listOf("测试群")).allowed)
    }

    @Test fun switchingFromCatToBigfishKeepsTheNewPersonaAboveHistoricalVoice() {
        val persona = PersonaCatalog.selectedAi("猫娘", "bigfish", false).ai
        val system = AiPromptBuilder.system(persona, "", false)
        assertTrue(system.contains("人格：蓝色大肥鱼"))
        assertTrue(system.contains("使用独立 AI 人格"))
        assertTrue(system.contains("不继承旧人格的自称、称呼或语气"))
    }
}
