package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.QqPendingMessages
import org.junit.Assert.*
import org.junit.Test

class ConversationListStateTest {
    private val privateRow = ConversationListState.Row("伊蕾娜", "诶，没有这个指令哦~点击下方按钮试试吧！ 表情庆祝")
    private val channel = ConversationListState.Row("伊蕾娜", "夏念安: [图片]伊蕾娜生日快乐", channel = true, unread = 3)

    @Test fun latestLogSameNamedChannelCannotReleaseChatCooldownOrChangeItsSnapshot() {
        val state = ConversationListState()
        state.remember(privateRow)
        state.postpone(privateRow.key, 1_000, 180_000, privateRow.content)
        repeat(30) { index ->
            val now = 2_000L + index * 1_000
            state.remember(channel.copy(preview = "频道第 $index 条消息"))
            assertFalse(state.changed(privateRow))
            assertFalse(state.cooling(channel, now).cooling)
            assertTrue(state.cooling(privateRow, now).cooling)
        }
    }
    @Test fun scrollOrderAndBaselineRebuildDoNotMakeAnAlreadyCheckedPreviewNewAgain() {
        val state = ConversationListState()
        state.postpone(privateRow.key, 1_000, 180_000, privateRow.content)
        for (rows in listOf(listOf(privateRow, channel), listOf(channel, privateRow))) {
            state.clearBaseline()
            rows.forEach(state::remember)
            assertFalse(state.changed(privateRow))
            assertTrue(state.cooling(privateRow, 10_000).cooling)
            assertNotEquals(privateRow.key, channel.key)
        }
    }
    @Test fun refreshingTheHandledChatDoesNotLoseOtherRowsChanges() {
        val state = ConversationListState()
        val quiet = ConversationListState.Row("低活跃群", "旧预览")
        state.seed(privateRow)
        state.seed(quiet)
        val changed = quiet.copy(preview = "刚到了新消息")
        state.seed(changed)
        state.forget(privateRow.name)
        assertTrue(state.changed(changed))
        assertFalse(state.changed(privateRow.copy(preview = "刚发送的回复")))
    }

    @Test fun realNewPrivateMessageReleasesCooldownWithoutWaitingThreeMinutes() {
        val state = ConversationListState()
        state.remember(privateRow)
        state.postpone(privateRow.key, 1_000, 180_000, privateRow.content)
        val newRow = privateRow.copy(preview = "新的问题", unread = 1)
        assertTrue(state.changed(newRow))
        assertEquals(ConversationListState.Decision(false, true), state.cooling(newRow, 2_000))
    }
    @Test fun newNotificationAndRepeatedMentionsCanReleaseIdenticalText() {
        val state = ConversationListState()
        state.postpone(privateRow.key, 1_000, 180_000, privateRow.content)
        assertTrue(state.cooling(privateRow, 2_000) { startedAt -> 900 > startedAt }.cooling)
        assertFalse(state.cooling(privateRow, 2_000) { startedAt -> 1_500 > startedAt }.cooling)
        val mentioned = privateRow.copy(mentioned = true, unread = 1)
        state.postpone(mentioned.key, 3_000, 180_000, mentioned.content)
        assertTrue(state.cooling(mentioned, 4_000).cooling)
        assertFalse(state.cooling(mentioned.copy(unread = 2), 5_000).cooling)
    }
    @Test fun expireAndResetAllowRecheckButBaselineResetPreservesCooldown() {
        val state = ConversationListState()
        state.postpone(privateRow.key, 0, 100, privateRow.content)
        state.clearBaseline()
        assertTrue(state.cooling(privateRow, 99).cooling)
        assertFalse(state.cooling(privateRow, 100).cooling)
        state.postpone(privateRow.key, 101, 100, privateRow.content)
        state.clear()
        assertFalse(state.cooling(privateRow, 102).cooling)
    }
    @Test fun countdownNoiseAndWhitespaceDoNotTurnOldPreviewIntoANewMessage() {
        val state = ConversationListState()
        state.remember(privateRow)
        assertFalse(state.changed(privateRow.copy(unread = 8, preview = "  " + privateRow.preview + "\n")))
        assertFalse(state.changed(privateRow.copy(name = "从未见过的聊天")))
    }
    @Test fun unseededCooldownBindsOnlyToItsOwnRow() {
        val state = ConversationListState()
        state.postpone(privateRow.key, 0, 100)
        assertFalse(state.cooling(channel, 1).cooling)
        assertTrue(state.cooling(privateRow, 2).cooling)
        assertTrue(state.cooling(privateRow, 3).cooling)
        assertFalse(state.cooling(privateRow.copy(preview = "新来信"), 4).cooling)
    }

    @Test fun ambiguousSameNameNotificationsCannotOverrideTheListCooldown() {
        val state = ConversationListState()
        val now = System.currentTimeMillis()
        state.postpone(privateRow.key, now - 50, 180_000, privateRow.content)
        QqPendingMessages.mark(privateRow.name, "私聊消息", now - 100, "private")
        QqPendingMessages.mark(channel.name, "频道消息", now, "channel")
        try {
            assertTrue(state.cooling(privateRow, now) { QqPendingMessages.isNewerThan(privateRow.name, it) }.cooling)
            // 通知归属不明不影响真实的新正文从列表触发。
            assertFalse(state.cooling(privateRow.copy(preview = "新的问题"), now).cooling)
        } finally {
            QqPendingMessages.clear(privateRow.name)
        }
    }
}
