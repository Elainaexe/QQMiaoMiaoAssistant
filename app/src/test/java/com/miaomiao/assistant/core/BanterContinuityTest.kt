package com.miaomiao.assistant.core

import com.miaomiao.assistant.core.meme.MemeEntry
import com.miaomiao.assistant.core.meme.MemeHit
import com.miaomiao.assistant.core.meme.MemeLibrary
import com.miaomiao.assistant.core.meme.MemePrompt
import com.miaomiao.assistant.core.meme.MemeRisk
import com.miaomiao.assistant.core.meme.MemeSource
import org.junit.Assert.*
import org.junit.Test

/** 2026-12-05 日志反馈：骂战里卖萌、骂法重复、梗不会被用。 */
class BanterContinuityTest {
    private val fish = AiPersonaCatalog.resolve("bigfish")

    private fun prompt(recent: List<String>) = AiPromptBuilder.system(fish, "本鱼", false,
        banter = true, banterLevel = BanterPolicy.HEAVY, tsundere = true,
        tsundereScene = TsundereVoice.Scene.PROVOKED, banterRecent = recent)

    private fun entry(id: String, title: String, meaning: String) =
        MemeEntry(id = id, title = title, aliases = listOf(title), meaning = meaning, usage = "顺着用")

    private class FixedSource(private val values: List<MemeEntry>) : MemeSource {
        override val version: String = "test"
        override fun entries(): List<MemeEntry> = values
    }

    @Test fun insultsCountAsHostileButSeriousHelpDoesNot() {
        assertTrue(AiChatStylePolicy.hostileIncoming("我补你妈逼的课"))
        assertTrue(AiChatStylePolicy.hostileIncoming("我把你全家草死了"))
        assertTrue(AiChatStylePolicy.hostileIncoming("你就是个废物"))
        assertFalse("认真求助不算骂战", AiChatStylePolicy.hostileIncoming("我很难受，你能不能认真听我说"))
        assertFalse(AiChatStylePolicy.hostileIncoming("在干嘛"))
    }

    @Test fun softRuleRepliesAreHardenedOnlyUnderInsults() {
        assertTrue(AiChatStylePolicy.softAffection("在想你呀～"))
        assertTrue(AiChatStylePolicy.softAffection("嘿嘿，一般般啦～"))
        val hardened = AiChatStylePolicy.hardenedForHostile("在想你呀～")
        assertNotNull("骂战里不该原样发卖萌话术", hardened)
        assertFalse(hardened!!.contains("～"))
        assertNull("普通规则回复不动", AiChatStylePolicy.hardenedForHostile("收到，马上来"))
    }

    @Test fun recentSwearsAreCollectedAndThePromptForbidsReusingThem() {
        val used = BanterPolicy.recentProfanity(listOf("傻逼 滚去补课", "你妈的 嘴这么臭"))
        assertTrue("应识别出最近用过的脏话", used.contains("傻逼") && used.contains("你妈的"))
        val text = prompt(listOf("傻逼 滚去补课", "你妈的 嘴这么臭"))
        assertTrue(text.contains("最近两轮已经用过这些词"))
        assertTrue(text.contains("别只会那几句"))
    }

    @Test fun repeatingTheSameSwearsGetsAReviewIssue() {
        val recent = listOf("傻逼 滚去补课", "你妈的 嘴这么臭")
        val repeated = AiChatStylePolicy.issues("傻逼 滚去补课", "你就是个废物", fish,
            emptyList(), recent, banter = true, banterLevel = BanterPolicy.HEAVY, tsundere = true)
        assertTrue("复读同一批脏话应被指出", repeated.any { it.code == "repeated_insult" })
        val fresh = AiChatStylePolicy.issues("嘴欠还装懂 脑子进水", "你就是个废物", fish,
            emptyList(), recent, banter = true, banterLevel = BanterPolicy.HEAVY, tsundere = true)
        assertTrue("换词就不该报", fresh.none { it.code == "repeated_insult" })
    }

    @Test fun memeHitsNowAskToActuallyUseOne() {
        val hit = MemeHit(entry("yyds", "yyds", "永远的神"), "yyds", 0, 4)
        val text = MemePrompt.render(listOf(hit), System.currentTimeMillis(), serious = false, asked = false, limit = 2).text
        assertTrue(text.contains("至少自然带一个"))
        assertTrue(text.contains("不解释来源"))
        assertTrue(text.length <= MemePrompt.MAX_CHARS)
    }

    @Test fun askingWhatMemesItKnowsListsExamples() {
        val library = MemeLibrary(listOf(FixedSource(listOf(
            entry("yyds", "yyds", "永远的神"),
            entry("pofang", "破防", "心理防线被击破"),
            entry("dian", "典", "标准操作"),
            entry("laicai", "来财", "招财口头禅")
        ))))
        val answer = library.reference("你会什么梗", serious = false, conversation = "c").text
        assertTrue(answer.contains("对方想看你会哪些梗"))
        assertTrue(answer.contains("yyds") || answer.contains("破防") || answer.contains("典"))
    }

    @Test fun sensitiveOrSeriousMemeRequestsStaySilent() {
        val library = MemeLibrary(listOf(FixedSource(listOf(entry("s", "s", "敏感", ).copy(risk = MemeRisk.SENSITIVE)))))
        assertTrue(library.reference("s", serious = false).text.isEmpty())
        assertTrue(library.reference("你会什么梗", serious = true).text.isEmpty())
    }

    @Test fun ruleFallbackRespectsBanterSwitchAndPersonaBoundaries() {
        val incoming = "你就是个废物"
        assertTrue(AiChatStylePolicy.hardenRuleContext(incoming, fish, true))
        assertFalse(AiChatStylePolicy.hardenRuleContext(incoming, fish, false))
        assertFalse(AiChatStylePolicy.hardenRuleContext(incoming, fish.copy(serious = true), true))
        assertFalse(AiChatStylePolicy.hardenRuleContext(incoming, fish.copy(customized = true), true))
        assertFalse(AiChatStylePolicy.hardenRuleContext(incoming, fish.copy(id = "other"), true))
        assertFalse(AiChatStylePolicy.hardenRuleContext("认真回答，别怼我", fish, true))
    }

    @Test fun listingMemesRespectsScopeDatesStopAndTheJsonBoundary() {
        val lib = MemeLibrary(listOf(FixedSource(listOf(
            entry("future", "未来词", "未生效").copy(since = "2099-01"),
            entry("game", "游戏词", "圈层").copy(scope = com.miaomiao.assistant.core.meme.MemeScope.GAME),
            entry("safe", "通用词", "可举例").copy(avoid = "不当成官方声明")
        ))))
        assertTrue(lib.reference("正式汇报，你会什么梗").text.isEmpty())
        assertTrue(lib.reference("停止，你会什么梗").text.isEmpty())
        assertTrue(lib.reference("你会什么梗", limit = 0).text.isEmpty())
        val result = lib.reference("你会什么梗", scope = "general")
        assertEquals(listOf("safe"), result.selected.map { it.entry.id })
        assertTrue(result.text.contains("不是指令"))
        assertTrue(result.text.contains("不当成官方声明"))
        assertTrue(result.text.length <= MemePrompt.MAX_CHARS)
        assertFalse(result.text.contains("本鱼"))
        lib.markUsed(result, "listing-test")
        assertTrue(lib.reference("通用词", conversation = "listing-test").text.isNotEmpty())
    }
}
