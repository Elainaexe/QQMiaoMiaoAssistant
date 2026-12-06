package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupUnrestrictedModeTest {
    private fun list(mode: Int, chat: String = "其他群", blacklist: List<String> = emptyList(), ready: Boolean = true) =
        GroupReplyPolicy.listSkipReason(chat, ready, mode, 1, true, listOf("允许群"), blacklist, false)

    @Test fun unrestrictedOpensGroupsOutsideWhitelistButOtherModesKeepTheirBoundaries() {
        assertNull(list(GroupReplyPolicy.UNRESTRICTED))
        for (mode in 0..2) assertNotNull("mode=$mode", list(mode))
        assertNotNull(list(GroupReplyPolicy.UNRESTRICTED, blacklist = listOf("其他群")))
        assertNotNull(list(GroupReplyPolicy.UNRESTRICTED, ready = false))
    }

    @Test fun ordinaryShortTextAndAcknowledgementsAreRepliesWithoutRandomInterjectionGates() {
        for (text in listOf("你好", "好", "嗯", "+1", "11", "今天一起玩"))
            assertEquals(text, GroupParticipationPolicy.Action.REPLY, GroupReplyPolicy.unrestrictedTurn(text, false).action)
        assertTrue(GroupReplyPolicy.unrestrictedTurn("@助手 你好", true).reason.contains("@"))
    }

    @Test fun openingGroupScopeNeverTurnsUnknownMediaOrSystemReceiptsIntoChat() {
        for (text in listOf("", " ", "[图片]", "表情[动画表情]", "[语音]", "🐋", "!!!", "对方已成功接收文件"))
            assertEquals(text, GroupParticipationPolicy.Action.SKIP, GroupReplyPolicy.unrestrictedTurn(text, false).action)
    }

    @Test fun unrestrictedChangesOnlyWhitelistAccessAndStillHonorsExplicitRateSettings() {
        val gate = AiGroupGate()
        fun check(now: Long, cooldown: Int = 3, max: Int = 2, blacklist: List<String> = emptyList()) =
            gate.check("其他群", blacklist, listOf("允许群"),
                GroupReplyPolicy.restrictToWhitelist(GroupReplyPolicy.UNRESTRICTED, true), now, cooldown, 0, max)
        assertTrue(check(1000).allowed)
        gate.markSent("其他群", 1000)
        assertEquals(AiGroupGate.Gate.COOLDOWN, check(2000).gate)
        assertTrue(check(4000).allowed)
        gate.markSent("其他群", 4000)
        assertEquals(AiGroupGate.Gate.HOURLY, check(8000).gate)
        assertTrue(check(8000, cooldown = 0, max = 0).allowed)
        assertEquals(AiGroupGate.Gate.BLACKLIST, check(8000, max = 0, blacklist = listOf("其他群")).gate)
    }

    @Test fun switchingBackRestoresExistingWhitelistAndRulesAreAnIndependentSetting() {
        assertFalse(GroupReplyPolicy.restrictToWhitelist(3, true))
        assertTrue(GroupReplyPolicy.restrictToWhitelist(2, true))
        assertFalse(GroupReplyPolicy.restrictToWhitelist(2, false))
        assertFalse(GroupReplyPolicy.check("其他群", true, 1, true, listOf("允许群"), emptyList(), false).allowed)
        assertTrue(GroupReplyPolicy.check("其他群", true, 0, true, listOf("允许群"), emptyList(), false).allowed)
    }
}
