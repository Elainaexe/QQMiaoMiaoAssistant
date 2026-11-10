package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class QqAutomationPolicyTest {
    @Test fun forwardingHintCanNeverBecomeAChatComposerOrRealMessage() {
        assertTrue(QqInputPolicy.excludedComposer("com.tencent.mobileqq:id/btb"))
        assertTrue(QqInputPolicy.excludedComposer("com.tencent.mobileqq:id/itv"))
        assertFalse(QqInputPolicy.excludedComposer("com.tencent.mobileqq:id/input"))
        assertFalse(QqInputPolicy.hasText("给好友留言", showingHint = true))
        assertTrue(QqInputPolicy.hasText("给好友留言", showingHint = false))
        assertFalse(QqInputPolicy.hasText("", showingHint = false))
    }
    private fun favoriteFixture(name: String): QqPageEvidence.Snapshot = QqPageEvidence.parse(
        javaClass.getResourceAsStream("/qq/$name")!!.bufferedReader().use { it.readText() })

    @Test fun realFavoritePanelExcludesAddButtonsAndUsesExactChatAndLatestReply() {
        val snapshot = favoriteFixture("favorites_after_reply_20261107.txt")
        val candidates = QqFavoritePolicy.candidates(snapshot, "测试私聊", "Miaomiao_USB_20261107_A")
        assertEquals(9, candidates.size)
        assertTrue(candidates.all { it.description == "表情，无备注" })
        assertTrue(QqFavoritePolicy.candidates(snapshot, "其他私聊", "Miaomiao_USB_20261107_A").isEmpty())
        assertTrue(QqFavoritePolicy.candidates(snapshot, "测试私聊", "旧文字").isEmpty())
        val editor = snapshot.nodes.single { it.editable }
        assertTrue(QqFavoritePolicy.candidates(snapshot.copy(nodes = snapshot.nodes.map {
            if (it == editor) it.copy(text = "用户已有草稿") else it }), "测试私聊", "Miaomiao_USB_20261107_A").isEmpty())
    }

    @Test fun aNewerImageMessageStopsTheOldTextReplyFromTriggeringAnotherFavorite() {
        val snapshot = favoriteFixture("favorites_after_media_20261107.txt")
        assertTrue(QqFavoritePolicy.candidates(snapshot, "测试私聊", "Miaomiao_USB_20261107_A").isEmpty())
    }
    private fun row(vararg words: String) = words.mapIndexed { i, word ->
        QqVisualMenuPolicy.Label(word, QqPageEvidence.Bounds(40 + 180 * i, 1200, 120 + 180 * i, 1240))
    }
    @Test fun forwardRequiresWholeMenuRowAndUniqueLabel() {
        assertNotNull(QqVisualMenuPolicy.forwardLabel(row("复制", "转发", "部分选中", "撤回", "多选"), 1080, 2344))
        assertNotNull(QqVisualMenuPolicy.forwardLabel(row("存表情", "转发", "相关表情", "删除", "多选"), 1080, 2344))
        assertNull(QqVisualMenuPolicy.forwardLabel(row("转发"), 1080, 2344))
        assertNull(QqVisualMenuPolicy.forwardLabel(row("复制", "转发", "部分选中", "转发", "多选"), 1080, 2344))
        assertNull(QqVisualMenuPolicy.forwardLabel(row("复制", "转发", "部分选中", "撤回"), 1080, 2344))
        assertNull(QqVisualMenuPolicy.forwardLabel(row("复制", "转发", "部分选中", "撤回", "多选").mapIndexed { i, l ->
            l.copy(bounds = l.bounds.copy(top = 300 + i * 200, bottom = 340 + i * 200)) }, 1080, 2344))
    }

    @Test fun autonomousQueueNeverReplaysDraftsInterruptionsOrUnknownResults() {
        val action = ProactivePolicy.Action.PostMoment("测试", "测试", .9)
        val items = ProactiveQueue.State.entries.mapIndexed { i, state -> ProactiveQueue.Item("id$i", action, 1000, state) }
        assertEquals(listOf(ProactiveQueue.State.PENDING), QqAutonomousPolicy.candidates(items, QqPageEvidence.Page.MESSAGE_LIST).map { it.state })
        for (page in listOf(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.Page.MOMENT_EDITOR, QqPageEvidence.Page.FORWARD_CONFIRM))
            assertTrue(QqAutonomousPolicy.candidates(items, page).isEmpty())
    }

    @Test fun randomFavoritesCooldownSurvivesUnknownOutcomesAndClockRollback() {
        val now = 1_000_000_000L
        assertTrue(QqFavoritePolicy.mayDispatch(emptyList(), now))
        assertFalse(QqFavoritePolicy.mayDispatch(listOf(now - 1), now))
        assertFalse(QqFavoritePolicy.mayDispatch(listOf(now + 1), now))
        assertFalse(QqFavoritePolicy.mayDispatch((1..8).map { now - it * QqFavoritePolicy.MIN_INTERVAL_MS }, now))
        assertFalse(QqFavoritePolicy.mayDispatch((1..30).map { now - it * 40 * 60_000L }, now))
        assertTrue(QqFavoritePolicy.mayDispatch(listOf(now - 24 * 60 * 60_000L), now))
    }

    @Test fun unknownForwardToAnotherTargetCountsAsDuplicateButOwnPreClickStateDoesNot() {
        val action = ProactivePolicy.Action.Forward("来源", listOf("正文"), "目标", "测试", .9)
        val item = ProactiveQueue.Item(ProactiveQueue.key(action), action, 1000, ProactiveQueue.State.FORWARD_DISPATCHING)
        val key = ProactivePolicy.messageKey("来源", "正文")
        assertTrue(key in ProactiveQueue.dispatchedMessageKeys(listOf(item), 1001))
        assertTrue(ProactiveQueue.dispatchedMessageKeys(listOf(item), 1001, item.id).isEmpty())
        assertTrue(ProactiveQueue.dispatchedMessageKeys(listOf(item.copy(state = ProactiveQueue.State.FAILED)), 1001).isEmpty())
        assertTrue(ProactiveQueue.dispatchedMessageKeys(listOf(item), 1000 + 24 * 60 * 60_000L + 1).isEmpty())
    }
}
