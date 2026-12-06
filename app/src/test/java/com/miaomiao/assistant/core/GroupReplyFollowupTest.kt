package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupReplyFollowupTest {
    private fun check(gate: AiGroupGate, now: Long, mention: Boolean = false, hourly: Int = 5,
                      blocked: Boolean = false, only: Boolean = false) = gate.check("群", if (blocked) listOf("群") else emptyList(),
        emptyList(), only, now, 180, 10, hourly, mentioned = mention)

    @Test fun freshMentionSkipsOnlyOrdinaryCooldownAndReportsTheRemainingWait() {
        val gate = AiGroupGate()
        gate.markSent("群", 1000)
        val ordinary = check(gate, 11_100)
        assertFalse(ordinary.allowed)
        assertEquals(AiGroupGate.Gate.COOLDOWN, ordinary.gate)
        assertEquals(170L, ordinary.retryAfterSec)
        assertTrue(ordinary.reason.contains("170s"))
        val mention = check(gate, 11_100, true)
        assertTrue(mention.allowed)
        assertTrue(mention.mentionBypassedCooldown)
        assertTrue(mention.reason.contains("已确认 @"))
        assertEquals(AiGroupGate.Gate.FLOOD, check(gate, 2000, true).gate)
        assertEquals(AiGroupGate.Gate.HOURLY, check(gate, 11_100, true, hourly = 1).gate)
        assertEquals(AiGroupGate.Gate.BLACKLIST, check(gate, 11_100, true, blocked = true).gate)
        assertEquals(AiGroupGate.Gate.WHITELIST, check(gate, 11_100, true, only = true).gate)
    }

    @Test fun checkingOrCancelledGenerationDoesNotSpendTheGroupSendQuota() {
        val gate = AiGroupGate()
        repeat(5) { assertTrue(check(gate, it.toLong(), hourly = 1).allowed) }
        gate.markSent("群", 1000)
        val full = check(gate, 2000, true, hourly = 1)
        assertEquals(AiGroupGate.Gate.HOURLY, full.gate)
        assertEquals(3599L, full.retryAfterSec)
        assertTrue(full.reason.contains("1/1"))
        assertTrue(check(gate, 3_601_000, true, hourly = 1).allowed)
        val adjusted = AiGroupGate()
        listOf(0L, 1000L, 2000L, 3000L).forEach { adjusted.markSent("群", it) }
        assertEquals(3599L, check(adjusted, 3000L, hourly = 2).retryAfterSec)
    }

    @Test fun plainShortRepliesAreNotForcedToFightAndOneRepeatedSwearIsNotAReviewIssue() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        for (incoming in listOf("5", "+1", "在干嘛", "明天一起玩")) {
            val issues = AiChatStylePolicy.issues("好，明天一起玩", incoming, fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
            assertTrue(incoming, issues.none { it.code == "too_soft" })
        }
        val single = AiChatStylePolicy.issues("妈的，这说法还没说清", "臭肥鱼", fish, emptyList(), listOf("妈的，先说清楚"),
            true, BanterPolicy.HEAVY)
        assertTrue(single.none { it.code == "repeated_insult" })
        assertEquals(1, BanterPolicy.recentProfanity(listOf("我草泥马，这说法先讲清楚")).size)
        val compound = AiChatStylePolicy.issues("我草泥马，这说法先讲清楚", "臭肥鱼", fish, emptyList(), listOf("我草泥马，这说法先讲清楚"),
            true, BanterPolicy.HEAVY)
        assertTrue(compound.none { it.code == "repeated_insult" })
        val repeated = AiChatStylePolicy.issues("傻逼，滚去补课", "臭肥鱼", fish, emptyList(), listOf("傻逼，滚去补课"),
            true, BanterPolicy.HEAVY)
        assertTrue(repeated.any { it.code == "repeated_insult" })
    }
}
