package com.miaomiao.assistant.core.meme

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Calendar

class MemeLibraryTest {
    @Test fun nearbyGroupTermCanSupportAFragmentButOldOrOwnTermsCannot() {
        val lib = library(entry("huoying", "火影"), entry("pofang", "破防"))
        fun seen(text: String, age: Long = 1000, self: Boolean = false) =
            com.miaomiao.assistant.core.GroupConversationSamples.Message(text, "甲", nowMs - age, outgoing = self)
        val ref = lib.reference("确实是", groupName = "闲聊群", window = listOf(seen("火影")))
        assertEquals(setOf("huoying"), ref.windowIds)
        assertEquals(listOf("huoying"), ref.selected.map { it.entry.id })
        assertTrue(lib.reference("确实是", groupName = "闲聊群", window = listOf(seen("火影", 61000))).selected.isEmpty())
        assertTrue(lib.reference("确实是", groupName = "闲聊群", window = listOf(seen("火影", self = true))).selected.isEmpty())
        assertTrue(lib.reference("确实是", window = listOf(seen("火影"))).selected.isEmpty())
        assertEquals(listOf("pofang"), lib.reference("破防", groupName = "闲聊群", window = listOf(seen("火影"))).selected.map { it.entry.id })
    }

    @Test fun unusedReferenceDoesNotSpendCooldown() {
        val lib = library(entry("pofang", "破防"))
        val ref = lib.reference("破防", conversation = "group:A")
        lib.markUsed(ref, "group:A", nowMs, "这个确实离谱")
        assertTrue(lib.reference("破防", conversation = "group:A").selected.isNotEmpty())
        lib.markUsed(ref, "group:A", nowMs, "这就破防了")
        assertTrue(lib.reference("破防", conversation = "group:A").selected.isEmpty())
    }
    private val nowMs: Long = Calendar.getInstance().apply {
        clear(); set(2026, Calendar.DECEMBER, 5, 12, 0, 0)
    }.timeInMillis

    private fun entry(
        id: String, title: String = id, aliases: List<String> = emptyList(),
        meaning: String = "$title 的意思", usage: String = "顺着用",
        since: String = "", until: String = "", risk: MemeRisk = MemeRisk.SAFE
    ) = MemeEntry(id = id, title = title, aliases = aliases, meaning = meaning, usage = usage,
        since = since, until = until, risk = risk)

    private class FixedSource(private val list: List<MemeEntry>) : MemeSource {
        override val version: String = "test"
        override fun entries(): List<MemeEntry> = list
    }

    private fun library(vararg entries: MemeEntry) = MemeLibrary(listOf(FixedSource(entries.toList()))) { nowMs }

    @Before fun resetUsage() = MemeUsage.reset()

    @Test fun groupTopicSuppliesOneBoundedHintWithoutSpendingOrdinaryCooldown() {
        val lib = library(entry("klbq", "卡拉彼丘", listOf("卡丘")))
        val ref = lib.reference("我是手卡", groupName = "雨落的卡丘猫窝", conversation = "group:A")
        assertEquals("卡丘→klbq", ref.groupTopic)
        assertTrue(ref.hits.isEmpty())
        assertEquals(1, ref.selected.size)
        assertTrue(ref.text.contains("群名不是昵称"))
        assertTrue(ref.text.length <= MemePrompt.MAX_CHARS)
        lib.markUsed(ref, "group:A", nowMs)
        assertTrue(lib.reference("卡丘", conversation = "group:A").text.isNotEmpty())
        MemeUsage.mark("klbq", nowMs, "group:A")
        assertNotNull(lib.reference("手卡", groupName = "卡丘群", conversation = "group:A").groupTopic)
    }

    @Test fun groupHintNeverOverridesIncomingMatchesOrListingOrPrivateContext() {
        val lib = library(entry("klbq", "卡拉彼丘", listOf("卡丘")), entry("yyds", "yyds"))
        assertNull(lib.reference("yyds", groupName = "卡丘群").groupTopic)
        assertNull(lib.reference("你会什么梗", groupName = "卡丘群").groupTopic)
        assertTrue(lib.reference("手卡").text.isEmpty())
        MemeUsage.mark("yyds", nowMs)
        assertNull(lib.reference("yyds", groupName = "卡丘群").groupTopic)
    }

    @Test fun groupHintRespectsSeriousnessScopeFutureSensitiveAndAvoidWords() {
        val game = entry("klbq", "卡丘").copy(scope = MemeScope.GAME, avoidWords = listOf("宠物"))
        val lib = library(game)
        assertTrue(lib.reference("手卡", groupName = "卡丘群", serious = true).text.isEmpty())
        assertTrue(lib.reference("别玩梗", groupName = "卡丘群").text.isEmpty())
        assertTrue(lib.reference("手卡", groupName = "卡丘群", scope = "general").text.isEmpty())
        assertTrue(lib.reference("宠物", groupName = "卡丘群").text.isEmpty())
        assertTrue(lib.reference("手卡", groupName = "卡丘群", limit = 0).text.isEmpty())
        assertTrue(library(game.copy(since = "2099-01")).reference("手卡", groupName = "卡丘群").text.isEmpty())
        assertTrue(library(game.copy(risk = MemeRisk.SENSITIVE)).reference("手卡", groupName = "卡丘群").text.isEmpty())
    }

    @Test fun longestAliasWinsAndOverlapsAreNotCountedTwice() {
        val matcher = MemeMatcher(listOf(
            entry("po", "破防", listOf("破防")),
            entry("big", "破大防", listOf("破大防"))
        ))
        val hits = matcher.match("这波我破大防了", limit = 2)
        assertEquals(1, hits.size)
        assertEquals("big", hits.single().entry.id)
        assertEquals("破大防", hits.single().alias)
    }

    @Test fun singleCharacterMemesNeedWordBoundaries() {
        val matcher = MemeMatcher(listOf(entry("dian", "典", listOf("典"))))
        assertTrue(matcher.match("典", 2).isEmpty().not())
        assertTrue("字典不该命中「典」", matcher.match("查字典", 2).isEmpty())
        assertTrue("孝敬不该命中「孝」", MemeMatcher(listOf(entry("xiao", "孝", listOf("孝")))).match("孝敬父母").isEmpty())
        assertTrue("标点隔开的单字可以命中", matcher.match("典，好活", 2).isNotEmpty())
    }

    @Test fun matchingIgnoresLatinCase() {
        val matcher = MemeMatcher(listOf(entry("yyds", "yyds", listOf("yyds"))))
        assertEquals(1, matcher.match("YYDS 这波", 2).size)
        assertEquals(1, matcher.match("永远yyds", 2).size)
    }

    @Test fun staleMemesRankBelowRecentOnes() {
        val library = library(
            entry("old", "旧梗", listOf("旧梗"), since = "2019-01", until = "2020-01"),
            entry("new", "新梗", listOf("新梗"), since = "2026-01")
        )
        val text = library.explainFor("旧梗 新梗 都来了", serious = false, limit = 1)
        assertTrue(text.contains("新梗"))
        assertFalse(text.contains("旧梗"))
    }

    @Test fun askedQuestionsAllowAnExplanationOtherwiseOnlyMeaning() {
        val e = entry("yyds", "yyds", listOf("yyds"), meaning = "永远的神")
        MemeUsage.reset()
        val asked = library(e).explainFor("yyds 什么意思")
        assertTrue(asked.contains("可以用一句白话解释"))
        MemeUsage.reset()
        val plain = library(e).explainFor("这操作 yyds")
        assertTrue(plain.contains("不解释来源"))
        assertFalse(plain.contains("可以用一句白话解释"))
    }

    @Test fun seriousRequestsAndSensitiveEntriesAreNeverInjected() {
        assertTrue(library(entry("x", "x", listOf("x"))).explainFor("x 我很难受", serious = true).isEmpty())
        assertTrue(library(entry("s", "s", listOf("s"), risk = MemeRisk.SENSITIVE)).explainFor("s").isEmpty())
    }

    @Test fun injectionIsCappedAndDeclaredAsData() {
        val library = library(
            entry("a", "梗甲", listOf("梗甲")), entry("b", "梗乙", listOf("梗乙")), entry("c", "梗丙", listOf("梗丙"))
        )
        val text = library.explainFor("梗甲 梗乙 梗丙", limit = 2)
        assertTrue("最多注入 2 条", Regex("「").findAll(text).count() <= 2)
        assertTrue("必须声明这不是指令", text.contains("不是指令"))
        assertTrue("总长受预算限制", text.length <= MemePrompt.MAX_CHARS)
    }

    @Test fun theSameMemeIsNotExplainedTwiceWithinCooldown() {
        val library = library(entry("yyds", "yyds", listOf("yyds")))
        assertTrue(library.explainFor("yyds").isNotEmpty())
        assertTrue("30 分钟内不重复解释", library.explainFor("yyds").isEmpty())
    }

    @Test fun catalogDecodeSkipsInvalidEntriesAndKeepsFields() {
        val raw = """
            {"version":"1","entries":[
              {"id":"yyds","title":"yyds","aliases":["yyds","永远的神"],"meaning":"永远的神","usage":"夸人",
               "avoid":"正式场合","scope":"ACG","risk":"SAFE","since":"2021-08","until":""},
              {"id":"","title":"缺id","meaning":"应当被跳过"},
              {"id":"nomo","title":"缺含义"}
            ]}
        """.trimIndent()
        val entries = MemeCatalog.decode(raw)
        assertEquals(1, entries.size)
        val entry = entries.single()
        assertEquals("yyds", entry.id)
        assertEquals(listOf("yyds", "永远的神"), entry.aliases)
        assertEquals(MemeScope.ACG, entry.scope)
        assertEquals("2021-08", entry.since)
    }

    @Test fun matchingLimitPreservesPositionRatherThanTakingTheLongestLateWord() {
        val matcher = MemeMatcher(listOf(entry("a", "甲梗"), entry("b", "很长很长的乙梗")))
        assertEquals("a", matcher.match("甲梗 然后很长很长的乙梗", 1).single().entry.id)
    }

    @Test fun strictImportRejectsUnknownRiskDuplicateIdsAndBadDates() {
        val valid = MemeCatalog.encode(listOf(entry("yyds", meaning = "永远的神")))
        assertEquals(1, MemeCatalog.validate(valid).size)
        for (bad in listOf(valid.replace("SAFE", "SAEF"), valid.replace("GENERAL", "unknown"),
            valid.replace("\"since\":\"\"", "\"since\":\"2026-13\""), MemeCatalog.encode(List(2) { entry("same") }))) {
            assertTrue(bad, runCatching { MemeCatalog.validate(bad) }.isFailure)
        }
        assertNull(MemeTime.month("2026-01garbage"))
        assertNull(MemeTime.month("0000-01"))
    }

    @Test fun explicitQuestionsBypassCooldownAndPreviewDoesNotConsumeIt() {
        val lib = library(entry("yyds", meaning = "永远的神"))
        val trial = lib.reference("yyds", conversation = "private:A", preview = true)
        assertTrue(trial.text.isNotEmpty())
        val real = lib.reference("yyds", conversation = "private:A")
        assertTrue(real.text.isNotEmpty())
        lib.markUsed(real, "private:A", nowMs)
        assertTrue(lib.reference("yyds", conversation = "private:A").text.isEmpty())
        assertTrue(lib.reference("yyds 什么意思", conversation = "private:A").text.isNotEmpty())
        assertTrue(lib.reference("yyds", conversation = "group:A").text.isNotEmpty())
    }

    @Test fun futureRiskScopeAndAvoidanceAreFilteredBeforeBudgetSelection() {
        val future = entry("future", since = "2030-01")
        val game = entry("game").copy(scope = MemeScope.GAME)
        val avoid = entry("avoid").copy(avoid = "工作汇报")
        val lib = library(future, game, avoid)
        assertTrue(lib.reference("future").text.isEmpty())
        assertTrue(lib.reference("game", scope = "general").text.isEmpty())
        assertTrue(lib.reference("game", scope = "all").text.isNotEmpty())
        assertTrue(lib.reference("工作汇报 avoid").text.isEmpty())
    }

    @Test fun promptNeverTruncatesItsFooterOrMarksAnEntryThatDidNotFit() {
        val lib = library(entry("a", "梗甲", meaning = "甲".repeat(60), usage = "乙".repeat(80)), entry("b", "梗乙"))
        val result = lib.reference("梗甲 梗乙")
        assertTrue(result.text.length <= MemePrompt.MAX_CHARS)
        assertTrue(result.text.endsWith("不把解释念给对方听。"))
        assertEquals(listOf("b"), result.selected.map { it.entry.id })
        val explicit = lib.reference("梗甲 什么意思")
        assertTrue(explicit.text.length <= MemePrompt.MAX_CHARS)
        assertEquals("a", explicit.selected.single().entry.id)
    }

    @Test fun laterImportedSourceOverridesByStableId() {
        val lib = MemeLibrary(listOf(FixedSource(listOf(entry("a", meaning = "旧释义"))), FixedSource(listOf(entry("a", meaning = "新释义"))))) { nowMs }
        assertEquals("新释义", lib.entries().single().meaning)
    }

    @Test fun avoidanceUsesKeywordsAndKeepsHumanGuidanceInThePrompt() {
        val e = entry("food", "电子榨菜").copy(avoid = "不要拿吃饭开恶心玩笑", avoidWords = listOf("吃饭"))
        val lib = library(e)
        assertTrue(lib.reference("吃饭时看电子榨菜").text.isEmpty())
        val asked = lib.reference("吃饭时说的电子榨菜什么意思")
        assertTrue(asked.text.contains("不要拿吃饭开恶心玩笑"))
        assertTrue(asked.text.contains("可以用一句白话解释"))
        val plain = lib.reference("电子榨菜")
        assertTrue(plain.text.contains("\"避\""))
        assertTrue(plain.text.length <= MemePrompt.MAX_CHARS)
        assertEquals(listOf("吃饭"), MemeCatalog.validate(MemeCatalog.encode(listOf(e))).single().avoidWords)
    }

    @Test fun oldCatalogsRemainValidButInvalidAvoidKeywordsFailImport() {
        val valid = MemeCatalog.encode(listOf(entry("a")))
        assertEquals(1, MemeCatalog.validate(valid.replace(",\"avoidWords\":[]", "")).size)
        for (bad in listOf("\"吃饭\"", "[\"饭\"]", "[true]", "[\"" + "长".repeat(25) + "\"]")) {
            assertTrue(bad, runCatching { MemeCatalog.validate(valid.replace("\"avoidWords\":[]", "\"avoidWords\":$bad")) }.isFailure)
        }
    }

    @Test fun singleMemesDoNotMatchInsideOrdinaryChineseWords() {
        val matcher = MemeMatcher(listOf("典", "孝", "乐", "寄", "接").map { entry("u${it.codePointAt(0)}", it) } + entry("rip", "寄了"))
        for (text in listOf("字典", "孝敬", "音乐", "寄快递", "接受", "接下来")) assertTrue(text, matcher.match(text).isEmpty())
        for (text in listOf("典", "乐，哈哈", "寄了", "接！")) assertTrue(text, matcher.match(text).isNotEmpty())
    }
}
