package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class AiGroupRhythmTest {
    private val short = listOf("到家了", "[图片]", "刚下课", "有点饿", "好")
    private val snapshot = AiGroupRhythm.snapshot(short)!!

    @Test fun snapshotUsesOneScreenOfIncomingRatherThanAccumulatingScans() {
        assertEquals(5, snapshot.samples)
        assertEquals(4, snapshot.textSamples)
        assertEquals(3, snapshot.medianChars)
        assertEquals(0.2, snapshot.mediaRate, 0.001)
        assertNull(AiGroupRhythm.snapshot(listOf("好", "嗯", "[图片]")))
        assertNull(AiGroupRhythm.snapshot(listOf("[图片]", "[视频]", "[语音]", "好")))
        assertEquals(snapshot, AiGroupRhythm.snapshot(short.map { "@同一个昵称 $it" }))
        val cache = AiGroupRhythmCache()
        repeat(10) { cache.update("甲", snapshot, it * 1000L) }
        assertEquals(5, cache.get("甲", 10_000)!!.samples)
    }

    @Test fun geometryExcludesOwnMessagesOffscreenUiAndDuplicateNodes() {
        val bubbles = listOf(UnreadMessageSelector.Bubble("到家了", 100, 10, 300),
            UnreadMessageSelector.Bubble("到家了", 101, 10, 300),
            UnreadMessageSelector.Bubble("这是我自己的回复", 250, 700, 1000),
            UnreadMessageSelector.Bubble("屏幕外", -30, 10, 300),
            UnreadMessageSelector.Bubble("聊天设置", 500, 10, 300),
            UnreadMessageSelector.Bubble("[图片]", 700, 10, 350))
        assertEquals(listOf("到家了", "[图片]"), UnreadMessageSelector.visibleIncomingTexts(bubbles, 1080, 2000))
        assertTrue(UnreadMessageSelector.visibleIncomingTexts(bubbles, 0, 2000).isEmpty())
    }

    @Test fun cacheExpiresAndCannotCrossChatOrRetainAClearedSnapshot() {
        val cache = AiGroupRhythmCache()
        cache.update("甲", snapshot, 1000)
        assertNull(cache.get("乙", 1001))
        assertNull(cache.get("甲", 999))
        assertNull(cache.get("甲", 1001 + AiGroupRhythmCache.MAX_AGE_MS))
        cache.update("甲", null, 1002)
        assertNull(cache.get("甲", 1003))
        cache.update("甲", snapshot, 1004)
        cache.clear()
        assertNull(cache.get("甲", 1005))
    }

    @Test fun groupReferenceChangesLengthWithoutCreatingAMemberProfile() {
        val persona = AiPersonaCatalog.resolve("natural")
        val plan = AiRegisterPolicy.plan(persona, "下课了", emptyList(), true, "medium", groupRhythm = snapshot)
        assertNull(plan.profile)
        assertEquals(8, plan.targetChars)
        assertEquals(28, AiRegisterPolicy.plan(persona, "下课了", emptyList(), false, "medium", groupRhythm = snapshot).targetChars)
        assertNull(AiRegisterPolicy.plan(persona, "解释一下这个算法", emptyList(), true, groupRhythm = snapshot).reviewAboveChars)
        assertNull(AiRegisterPolicy.plan(persona, "下课了", emptyList(), true, "long", groupRhythm = snapshot).reviewAboveChars)
        assertEquals(12, AiRegisterPolicy.plan(AiPersonaCatalog.resolve("leader"), "下课了", emptyList(), true, groupRhythm = snapshot).targetChars)
    }

    @Test fun groupReferenceOnlyChangesDynamicBriefAndExportsNoIncomingQuotes() {
        val persona = AiPersonaCatalog.resolve("natural")
        val system = AiPromptBuilder.system(persona, "喵", false)
        fun prompt(s: AiGroupRhythm.Snapshot?) = AiPromptBuilder.messages(system, emptyList(), "下课了",
            AiPromptBuilder.brief(persona, "某个群", true, "短句", AiConversationPolicy.Context(emptyList(), true, "当前来信"),
                emptyList(), emptyList(), "下课了", groupRhythm = s))
        val with = prompt(snapshot)
        val without = prompt(null)
        assertEquals(with.first(), without.first())
        assertNotEquals(with[1], without[1])
        assertTrue(with[1].second.contains("不是任何成员"))
        assertFalse(with[1].second.contains("刚下课"))
        assertFalse(with[1].second.contains("有点饿"))
        assertEquals("user" to "下课了", with.last())
    }
}
