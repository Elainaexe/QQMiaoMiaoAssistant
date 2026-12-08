package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BanterStandardTest {
    @Test fun accountMentionsDoNotTriggerTeasingOrInsults() {
        for (text in listOf("@小鲸鱼", "你好 @宝宝", "＠肥鱼娘\u2005在干嘛", "@臭肥鱼 你好", "@傲娇宝宝，早上好")) {
            assertFalse(text, BanterPolicy.teased(text))
            assertFalse(text, BanterPolicy.provoked(text))
        }
        assertTrue(BanterPolicy.teased("@肥肥的鱼 小鲸鱼"))
        assertTrue(BanterPolicy.provoked("@肥肥的鱼 臭肥鱼"))
        assertTrue(BanterPolicy.provoked("@肥肥的鱼 怼我啊"))
    }

    @Test fun insultsAreNotTreatedAsFriendlyChat() {
        assertTrue(BanterPolicy.provoked("臭肥鱼"))
        assertTrue(BanterPolicy.provoked("垃圾废鱼"))
        assertTrue(BanterPolicy.provoked("你就是个废物"))
        assertTrue(BanterPolicy.provoked("你怎么这么没骨气"))
        assertTrue(BanterPolicy.provoked("卧槽泥马"))
        assertTrue(BanterPolicy.provoked("我草伺你"))
        assertTrue(BanterPolicy.provoked("我他妈操烂你的逼"))
        assertTrue(BanterPolicy.provoked("你装你妈了个逼呢"))
        assertTrue(BanterPolicy.provoked("叫声爸爸来听"))
        assertTrue(BanterPolicy.provoked("真乖 摸摸头"))
        assertFalse(BanterPolicy.provoked("妈的这游戏好难"))
        assertFalse(BanterPolicy.provoked("这游戏真垃圾"))
        assertFalse(BanterPolicy.provoked("他说你是废物"))
        assertFalse(BanterPolicy.provoked("别开玩笑了"))
    }

    @Test fun heavyTierNeedsFourProfanitiesAndThreeHardOnes() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val polite = AiChatStylePolicy.issues("直接说重点，理由呢？贴得这么快，练过吧", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(polite.any { it.code == "too_polite" })
        val half = AiChatStylePolicy.issues("妈的，理由呢？贴得这么快，练过吧", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(half.any { it.code == "too_polite" })
        val dirty = AiChatStylePolicy.issues("我草泥马，你妈的，傻逼，嘴这么臭，理由呢？还有别的吗", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertFalse(dirty.any { it.code == "too_polite" })
        assertEquals(4, BanterPolicy.profanityCount("我草泥马，你妈的，傻逼，嘴这么臭"))
        assertEquals(3, BanterPolicy.hardProfanityCount("我草泥马，你妈的，傻逼"))
        assertTrue(BanterPolicy.hasProfanity("我草泥马，欠c"))
        assertFalse(BanterPolicy.hasProfanity("直接说重点，理由呢"))
    }

    @Test fun nicknamesTeaseAndClichesAreFlagged() {
        assertTrue(BanterPolicy.teased("小鲸鱼"))
        assertTrue(BanterPolicy.teased("小鲸鱼不哭不哭喵"))
        assertFalse(BanterPolicy.teased("鲸落"))
        assertTrue(BanterPolicy.cliche("这帽子扣得挺顺手，词穷了吧"))
        val fish = AiPersonaCatalog.resolve("bigfish")
        val soft = AiChatStylePolicy.issues("嗯，在端着碗呢，尾巴不收，就这么应你", "小鲸鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(soft.any { it.code == "too_soft" })
        val opening = AiChatStylePolicy.issues("我草泥马，傻逼，滚远点", "臭肥鱼", fish, emptyList(),
            listOf("我草泥马，你妈的，滚"), true, BanterPolicy.HEAVY)
        assertTrue(opening.any { it.code == "fixed_opening" })
    }

    @Test fun everyPersonaHasItsOwnFlavorPool() {
        val personas = AiPersonaCatalog.all.filter { it.scenes.isNotEmpty() }
        assertTrue(personas.size >= 10)
        for (persona in personas) {
            assertTrue(persona.id, BanterLexicon.flavor(persona).size >= 10)
        }
        assertTrue(BanterLexicon.flavor(AiPersonaCatalog.resolve("bigfish")).size >= 30)
    }

    @Test fun repeatedProfanityIsFlagged() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val loop = AiChatStylePolicy.issues("我草泥马，傻逼傻逼傻逼，嘴这么臭，滚去补课", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(loop.any { it.code == "profanity_loop" })
        assertFalse(BanterPolicy.profanityLoop("我草泥马，傻逼，嘴这么臭"))
    }

    @Test fun weakDenialAndWeakWordsAreFlagged() {
        val fish = AiPersonaCatalog.resolve("bigfish")
        val weak = AiChatStylePolicy.issues("这称呼不收，理由呢？我草泥马，傻逼，还有别的吗", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(weak.any { it.code == "weak_denial" })
        val word = AiChatStylePolicy.issues("外号换得挺勤，理由呢？我草泥马，你妈的，傻逼", "臭肥鱼", fish, emptyList(), emptyList(), true, BanterPolicy.HEAVY)
        assertTrue(word.any { it.code == "weak_denial" })
    }

    @Test fun oneQuestionIsNotEnough() {
        assertFalse(BanterPolicy.adequate("理由呢？", BanterPolicy.LIGHT))
        assertTrue(BanterPolicy.adequate("这称呼不收。理由呢", BanterPolicy.LIGHT))
        assertFalse(BanterPolicy.adequate("直接说重点", BanterPolicy.NORMAL))
        assertTrue(BanterPolicy.adequate("我草泥马，你妈的，嘴这么臭，理由呢？练过吧，还有吗", BanterPolicy.HEAVY))
    }

    @Test fun pureLabelCorrectionIsFlagged() {
        assertTrue(BanterPolicy.pureLabelCorrection("是鲸，记牢"))
        assertTrue(BanterPolicy.pureLabelCorrection("臭字退回 是鲸 我看的是碗"))
        assertFalse(BanterPolicy.pureLabelCorrection("我草泥马，理由呢？贴得这么快，练过吧"))
    }

    @Test fun sharpCandidateBeatsTameOneEvenWithStyleIssue() {
        val evaluate = { value: String ->
            if (value == "tame") listOf(AiChatStylePolicy.Issue("too_tame", "温吞", weight = 6))
            else listOf(AiChatStylePolicy.Issue("clause_piling", "堆句", weight = 3))
        }
        assertEquals("sharp", AiChatStylePolicy.better("sharp", "tame", evaluate = evaluate))
    }

    @Test fun lexiconOffersSeveralKindsAndPersonaFlavors() {
        assertEquals(3, BanterPolicy.profanityKinds("我草泥马，傻逼，嘴这么臭"))
        assertEquals(1, BanterPolicy.profanityKinds("傻逼傻逼傻逼"))
        val fish = AiPersonaCatalog.resolve("bigfish")
        assertTrue(BanterLexicon.flavor(fish).isNotEmpty())
        assertTrue(BanterLexicon.examples(fish).toSet().size >= 6)
        assertTrue(BanterLexicon.menu().contains("亲属"))
    }

    @Test fun heavyPromptRequiresFourHitsAndStrongLanguage() {
        val text = AiPromptBuilder.banterInstruction(BanterPolicy.HEAVY)
        assertTrue(text.contains("做满四个动作"))
        assertTrue(text.contains("30–45"))
        assertTrue(text.contains("至少四个脏字"))
        assertTrue(text.contains("欠c"))
        assertTrue(text.contains("不要用「不收"))
        assertFalse(text.contains("标签"))
        assertFalse(text.contains("外号"))
        assertEquals("关闭", BanterPolicy.label(BanterPolicy.OFF))
    }

    @Test fun dailyQuestionUsesPersonaLifeNotStaringIntoSpace() {
        assertTrue(AiPersonaDaily.asked("在干嘛"))
        assertTrue(AiPersonaDaily.asked("你干嘛呢"))
        assertFalse(AiPersonaDaily.asked("这个功能在干嘛用的"))
        val fish = AiPersonaCatalog.resolve("bigfish")
        val options = AiPersonaDaily.options(fish)
        assertTrue(options.isNotEmpty())
        assertFalse(options.any { it.contains("发呆") })
        assertTrue(AiPromptBuilder.brief(fish, "臭肥鱼", false, "短闲聊", AiConversationPolicy.Context(emptyList(), false, "按需承接"),
            emptyList(), emptyList(), "在干嘛", banter = true, banterLevel = BanterPolicy.HEAVY).contains("不要用发呆"))
    }
}
