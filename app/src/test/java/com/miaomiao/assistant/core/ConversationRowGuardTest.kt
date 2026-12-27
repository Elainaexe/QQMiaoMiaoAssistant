package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ConversationRowGuardTest {
    private val selected = ConversationRowGuard.Snapshot("猫娘", "甲：你好", 2, 0, 578, 1080, 765)

    @Test fun reusedRowOrReorderedConversationMustBeRescanned() {
        for (changed in listOf(selected.copy(name = "阿宁"), selected.copy(top = 765, bottom = 952),
            selected.copy(preview = "甲：新的消息"), selected.copy(unread = 3))) {
            assertFalse(ConversationRowGuard.unchanged(selected, changed))
        }
        assertTrue(ConversationRowGuard.unchanged(selected, selected.copy()))
    }

    @Test fun timestampAndMenuChangesDoNotInvalidateTheSameMessage() {
        fun snapshot(description: String, menu: String): ConversationRowGuard.Snapshot {
            val parsed = RowAnalyzer.analyze(RowAnalyzer.Input(listOf(menu), listOf(description))).row!!
            return selected.copy(name = parsed.name, preview = parsed.preview, unread = parsed.unreadCount)
        }
        assertTrue(ConversationRowGuard.unchanged(
            snapshot("猫娘, ,2条未读,甲：你好,19:19", "置顶"),
            snapshot("猫娘, ,2条未读,甲：你好,19:20", "取消置顶")))
    }

    @Test fun emptyOrInvalidRowCannotPassEvenWhenSnapshotsMatch() {
        for (invalid in listOf(selected.copy(name = ""), selected.copy(right = 0), selected.copy(bottom = 578)))
            assertFalse(ConversationRowGuard.unchanged(invalid, invalid))
    }
}
