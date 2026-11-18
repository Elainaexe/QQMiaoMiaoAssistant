package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class QqActionIntentPolicyTest {
    @Test fun latestLogsUnspecifiedStickerRequestIsAnAttemptForAnyVisibleFavorite() {
        for (text in listOf("你倒是发啊 那你发个表情包来看看", "发个表情包", "随便发一张收藏表情吧", "随机来一个表情包看看"))
            assertTrue(text, QqActionIntentPolicy.anyFavoriteRequested(text))
    }

    @Test fun namedPicturesQuestionsQuotesNegationsAndHypotheticalsNeverSelectRandomImages() {
        for (text in listOf("发个猫猫表情包", "发个表情包，要猫猫的", "发个刚才那个表情包", "你能发表情包吗", "能不能发个表情包", "不要发个表情包", "如果发个表情包", "他说发个表情包", "‘发个表情包’", "发张照片", "转发个表情包"))
            assertFalse(text, QqActionIntentPolicy.anyFavoriteRequested(text))
    }

    @Test fun momentRequestResolvesOnlyOneRecentUserTurnAndNeverInventsForwardTargets() {
        assertTrue(QqActionIntentPolicy.momentRequested("你发个说说给我看看"))
        assertTrue(QqActionIntentPolicy.momentRequested("那你发一下 我看一下呢", listOf("你现在可以发说说吗")))
        assertFalse(QqActionIntentPolicy.momentRequested("那你发一下 我看一下呢", listOf("你现在可以发说说吗", "给我表情包")))
        for (text in listOf("你现在可以发说说吗", "不要发说说", "如果发个说说", "写个说说文案", "转发一下聊天记录", "你发个表情包看看"))
            assertFalse(text, QqActionIntentPolicy.momentRequested(text))
        assertFalse(QqActionIntentPolicy.momentRequested("那你发一下"))
    }

    @Test fun requestedFavoritesSkipLotteryButNeverSkipSwitchesTypeFormHabitOrSeriousness() {
        fun plan(type: Boolean? = false, enabled: Boolean = true, form: Int = 0, habit: Int = 1, serious: Boolean = false) =
            QqFavoritePolicy.afterReplyAction("那你发个表情包来看看", type, enabled, form, habit, serious, 0, .99)
        assertEquals(QqFavoritePolicy.ReplyAction.REQUESTED, plan())
        assertEquals(QqFavoritePolicy.ReplyAction.SKIP, plan(type = null))
        assertEquals(QqFavoritePolicy.ReplyAction.SKIP, plan(enabled = false))
        assertEquals(QqFavoritePolicy.ReplyAction.SKIP, plan(form = 1))
        assertEquals(QqFavoritePolicy.ReplyAction.SKIP, plan(habit = 0))
        assertEquals(QqFavoritePolicy.ReplyAction.SKIP, plan(serious = true))
        assertEquals(QqFavoritePolicy.ReplyAction.RANDOM,
            QqFavoritePolicy.afterReplyAction("今天不错", false, true, 0, 1, false, 4, .24))
        assertEquals(QqFavoritePolicy.ReplyAction.SKIP,
            QqFavoritePolicy.afterReplyAction("今天不错", false, true, 0, 1, false, 4, .25))
        for (text in listOf("不要发表情包", "发个猫猫表情包", "你能发表情包吗"))
            assertEquals(text, QqFavoritePolicy.ReplyAction.SKIP,
                QqFavoritePolicy.afterReplyAction(text, false, true, 0, 1, false, 8, 0.0))
    }

    @Test fun cooldownRecordsAreReadBeforeOpeningThePanelAndCorruptionFailsClosed() {
        assertTrue(QqFavoritePolicy.dispatchAttempts("").isEmpty())
        val record = StructuredJson.encode(mapOf("version" to 1, "attempts" to listOf(1000L)))
        assertEquals(listOf(1000L), QqFavoritePolicy.dispatchAttempts(record))
        assertFalse(QqFavoritePolicy.mayDispatch(QqFavoritePolicy.dispatchAttempts(record), 2000L))
        for (bad in listOf("{", "{}", "{\"version\":2,\"attempts\":[]}", "{\"version\":1,\"attempts\":[-1]}"))
            assertTrue(bad, runCatching { QqFavoritePolicy.dispatchAttempts(bad) }.isFailure)
    }

    @Test fun unknownTypeIsProbedInAllScopeWhenActionsNeedConfirmedEvidence() {
        assertTrue(ChatTypeProbe.needed(null, scopeRequiresType = false, actionsNeedType = true))
        assertTrue(ChatTypeProbe.needed(null, scopeRequiresType = true, actionsNeedType = false))
        assertFalse(ChatTypeProbe.needed(false, true, true))
        assertFalse(ChatTypeProbe.needed(true, true, true))
        assertFalse(ChatTypeProbe.needed(null, false, false))
    }

    @Test fun privateOnlyAiRequiresTypeProbeEvenWhenReplyScopeAllowsAllChats() {
        assertTrue(ChatTypeProbe.needed(null, scopeRequiresType = false, actionsNeedType = false,
            aiRequiresPrivateType = true))
        assertFalse(ChatTypeProbe.needed(false, false, false, aiRequiresPrivateType = true))
        assertFalse(ChatTypeProbe.needed(true, false, false, aiRequiresPrivateType = true))
        assertFalse(ChatTypeProbe.needed(null, false, false, aiRequiresPrivateType = false))
    }
}
