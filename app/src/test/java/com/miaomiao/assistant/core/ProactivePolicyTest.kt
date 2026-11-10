package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar

class ProactivePolicyTest {
    private val open = ProactivePolicy.Settings(enabled = true, postEnabled = true, forwardEnabled = true, timeWindowEnabled = false)
    private fun post(text: String = "今天下雨了", confidence: Double = .8) = ProactivePolicy.Action.PostMoment(text, "随想", confidence)
    private fun forward(texts: List<String> = listOf("一份资料")) = ProactivePolicy.Action.Forward("来源", texts, "测试群", "分享", .8)
    private val source = ProactivePolicy.Context(nowMs = 1_000_000L, sourceIsPrivate = true, sourceChat = "来源",
        sourceTexts = listOf("一份资料"), targets = listOf(ProactivePolicy.Target("测试群", interactedRecently = true)))

    @Test fun invalidMissingOrLowConfidenceDecisionFallsBackToNone() {
        for (raw in listOf("not-json", """{"action":"post_moment","text":"今天"}""",
            """{"action":"forward","target":"群","confidence":0.9}""",
            """{"action":"post_moment","text":"今天","confidence":0.49}""",
            """{"action":"post_moment","text":"今天","confidence":"0.9"}""")) {
            assertEquals(raw, ProactivePolicy.Action.None, ProactivePolicy.parse(raw))
        }
        assertEquals("不想发", ProactivePolicy.decision("""{"action":"none","reason":"不想发"}""").reason)
    }

    @Test fun modelTextContainingBracketsQuotesAndFakeFieldsRemainsText() {
        val text = "他说 [好] 和 \"action\":\"forward\"\n我觉得还行"
        val raw = StructuredJson.encode(mapOf("action" to "post_moment", "text" to text, "confidence" to .85))
        val action = ProactivePolicy.parse("```json\n$raw\n```") as ProactivePolicy.Action.PostMoment
        assertEquals(text, action.text)
        assertEquals(.85, action.confidence, .001)
        val six = StructuredJson.encode(mapOf("action" to "forward", "sourceChat" to "来源", "target" to "群",
            "texts" to List(6) { "消息$it" }, "confidence" to .8))
        assertEquals(ProactivePolicy.Action.None, ProactivePolicy.parse(six))
    }

    @Test fun masterAndChildSwitchesAndNumericGuardAreEnforced() {
        assertFalse(ProactivePolicy.guard(post(), ProactivePolicy.Settings(), source).allowed)
        assertFalse(ProactivePolicy.guard(post(), open.copy(postEnabled = false), source).allowed)
        assertFalse(ProactivePolicy.guard(forward(), open.copy(forwardEnabled = false), source).allowed)
        assertFalse(ProactivePolicy.guard(post(confidence = Double.NaN), open, source).allowed)
        assertFalse(ProactivePolicy.guard(post(confidence = 1.5), open, source).allowed)
        assertTrue(ProactivePolicy.Settings().quoteTodayChat)
        assertTrue(ProactivePolicy.Settings().allowPrivateForward)
    }

    @Test fun quoteSwitchAndPostSanitizationAreEnforcedAtTheExit() {
        val quoted = post().copy(usesTodayChat = true)
        assertFalse(ProactivePolicy.guard(quoted, open.copy(quoteTodayChat = false), source).allowed)
        assertTrue(ProactivePolicy.guard(quoted, open, source).allowed)
        val result = ProactivePolicy.guard(post("小明说今天有点冷"), open, source.copy(quotedNames = listOf("小明")))
        assertTrue(result.reason, result.allowed)
        assertEquals("[对方]说今天有点冷", (result.action as ProactivePolicy.Action.PostMoment).text)
        assertFalse(ProactivePolicy.guard(post("验证码 123456"), open, source).allowed)
        val phone = ProactivePolicy.guard(post("联系 13800138000"), open.copy(sensitiveGuard = false), source)
        assertTrue(phone.allowed)
        assertFalse((phone.action as ProactivePolicy.Action.PostMoment).text.contains("13800138000"))
    }

    @Test fun postIntervalAndNearDuplicateCheckDoNotConfuseDifferentShortPosts() {
        assertFalse(ProactivePolicy.guard(post(), open, source.copy(lastPostAtMs = source.nowMs - 1000)).allowed)
        assertFalse(ProactivePolicy.guard(post(), open, source.copy(lastPostText = "今天下雨了！")).allowed)
        assertTrue(ProactivePolicy.guard(post(), open, source.copy(lastPostText = "今天下雪了")).allowed)
        val long = "今天出门路上的风特别舒服晚霞也很好看"
        assertFalse(ProactivePolicy.guard(post(long + "啊"), open, source.copy(lastPostText = long)).allowed)
    }

    @Test fun forwardRequiresConfirmedSourceTypeTextAndPrivateSwitch() {
        assertTrue(ProactivePolicy.guard(forward(), open, source).allowed)
        for (bad in listOf(source.copy(sourceIsPrivate = null), source.copy(sourceChat = "别的来源"), source.copy(sourceTexts = emptyList()))) {
            assertFalse(ProactivePolicy.guard(forward(), open, bad).allowed)
        }
        assertFalse(ProactivePolicy.guard(forward(), open.copy(allowPrivateForward = false), source).allowed)
        assertTrue(ProactivePolicy.guard(forward(), open.copy(allowPrivateForward = false), source.copy(sourceIsPrivate = false)).allowed)
    }

    @Test fun disablingAudienceGuardStillRequiresOneExactTarget() {
        val loose = open.copy(targetGuard = false)
        assertFalse(ProactivePolicy.guard(forward(), loose, source.copy(targets = emptyList())).allowed)
        assertFalse(ProactivePolicy.guard(forward(), loose, source.copy(targets = source.targets + source.targets)).allowed)
        val old = source.copy(targets = listOf(ProactivePolicy.Target("测试群")))
        assertFalse(ProactivePolicy.guard(forward(), open, old).allowed)
        assertTrue(ProactivePolicy.guard(forward(), loose, old).allowed)
    }

    @Test fun excludedChatsCanNeverBeForwardTargets() {
        val names = listOf(
            "超时空辉夜姬『星落月读』",
            "超时空辉夜姬『星落月读』，427人",
            "全方位深入研究探讨群主地球online总部观察发展群主现状及未来变化趋势，125人",
            "我的电脑"
        )
        for (name in names) {
            assertTrue(name, ProactivePolicy.isBlockedForwardTarget(name))
            val action = forward().copy(target = name)
            val context = source.copy(targets = listOf(ProactivePolicy.Target(name, interactedRecently = true)))
            assertFalse(name, ProactivePolicy.guard(action, open, context).allowed)
        }
        assertFalse(ProactivePolicy.isBlockedForwardTarget("白毛.exe"))
    }

    @Test fun forwardedMessageDedupWorksAcrossDifferentTargetsAndHonorsInterval() {
        val duplicate = source.copy(forwardedMessageKeys = setOf(ProactivePolicy.messageKey("来源", "一份资料")))
        assertFalse(ProactivePolicy.guard(forward(), open, duplicate).allowed)
        assertFalse(ProactivePolicy.guard(forward(), open, source.copy(lastForwardAtByTarget = mapOf("测试群" to source.nowMs - 1000))).allowed)
        assertNotEquals(ProactivePolicy.messageKey("来源", "一份资料"), ProactivePolicy.messageKey("另一来源", "一份资料"))
    }

    @Test fun quoteSanitizationRemovesKnownNamesAndPrivateFields() {
        val clean = ProactivePolicy.sanitizeQuotedText("小明说 https://example.com 联系 13800138000 地址：某地", listOf("小明"))
        assertFalse(clean.contains("小明")); assertFalse(clean.contains("https://")); assertFalse(clean.contains("13800138000")); assertFalse(clean.contains("某地"))
        assertTrue(clean.length <= 200)
    }

    @Test fun timeWindowUsesDeviceLocalHoursAndAnExclusiveEnd() {
        fun hour(h: Int) = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, 0) }.timeInMillis
        assertTrue(ProactivePolicy.insideWindow(hour(8), 8, 23))
        assertFalse(ProactivePolicy.insideWindow(hour(23), 8, 23))
        assertTrue(ProactivePolicy.insideWindow(hour(1), 23, 8))
        assertFalse(ProactivePolicy.insideWindow(hour(12), 23, 8))
        assertTrue(ProactivePolicy.insideWindow(hour(12), 8, 8))
    }
}
