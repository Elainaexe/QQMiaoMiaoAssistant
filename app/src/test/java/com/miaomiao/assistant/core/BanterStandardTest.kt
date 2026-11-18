package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BanterStandardTest {
    @Test fun insultsAreNotTreatedAsFriendlyChat() {
        assertTrue(BanterPolicy.provoked("臭肥鱼"))
        assertTrue(BanterPolicy.provoked("垃圾废鱼"))
        assertTrue(BanterPolicy.provoked("你就是个废物"))
        assertTrue(BanterPolicy.provoked("你怎么这么没骨气"))
        assertTrue(BanterPolicy.provoked("卧槽泥马"))
        assertTrue(BanterPolicy.provoked("我草伺你"))
        assertFalse(BanterPolicy.provoked("妈的这游戏好难"))
        assertFalse(BanterPolicy.provoked("这游戏真垃圾"))
        assertFalse(BanterPolicy.provoked("他说你是废物"))
        assertFalse(BanterPolicy.provoked("别开玩笑了"))
    }

    @Test fun heavyTierNeedsActualProfanity() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val polite = AiChatStylePolicy.issues("标签不收，理由呢？贴得这么快，练过吧", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(polite.any { it.code == "too_polite" })
        val dirty = AiChatStylePolicy.issues("妈的，标签不收，理由呢？嘴这么臭，练过吧", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertFalse(dirty.any { it.code == "too_polite" })
        assertTrue(BanterPolicy.hasProfanity("卧槽，你先说清理由"))
        assertFalse(BanterPolicy.hasProfanity("标签不收，理由呢"))
    }

    @Test fun oneQuestionIsNotEnough() {
        assertFalse(BanterPolicy.adequate("理由呢？", BanterPolicy.LIGHT))
        assertTrue(BanterPolicy.adequate("标签不收。理由呢", BanterPolicy.LIGHT))
        assertFalse(BanterPolicy.adequate("标签不收", BanterPolicy.NORMAL))
        assertTrue(BanterPolicy.adequate("标签不收，理由呢？贴得这么快，练过吧", BanterPolicy.HEAVY))
    }

    @Test fun pureLabelCorrectionIsFlagged() {
        assertTrue(BanterPolicy.pureLabelCorrection("是鲸，记牢"))
        assertTrue(BanterPolicy.pureLabelCorrection("臭字退回 是鲸 我看的是碗"))
        assertFalse(BanterPolicy.pureLabelCorrection("标签不收，理由呢？贴得这么快，练过吧"))
    }

    @Test fun sharpCandidateBeatsTameOneEvenWithStyleIssue() {
        val evaluate = { value: String ->
            if (value == "tame") listOf(AiChatStylePolicy.Issue("too_tame", "温吞", weight = 6))
            else listOf(AiChatStylePolicy.Issue("clause_piling", "堆句", weight = 3))
        }
        assertEquals("sharp", AiChatStylePolicy.better("sharp", "tame", evaluate = evaluate))
    }

    @Test fun heavyPromptRequiresTwoHits() {
        val text = AiPromptBuilder.banterInstruction(BanterPolicy.HEAVY)
        assertTrue(text.contains("两到三个动作"))
        assertTrue(text.contains("20–35"))
        assertTrue(text.contains("至少一个脏字"))
        assertEquals("关闭", BanterPolicy.label(BanterPolicy.OFF))
    }
}