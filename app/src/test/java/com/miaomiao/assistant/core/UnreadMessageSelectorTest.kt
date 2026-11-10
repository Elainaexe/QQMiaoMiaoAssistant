package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UnreadMessageSelectorTest {
    @Test fun pageEvidenceNeverFallsBackToAPreviewOrAnOutgoingBubble() {
        assertEquals(null, UnreadMessageSelector.latestIncoming(emptyList(), 1080, 2400))
        assertEquals(null, UnreadMessageSelector.latestIncoming(listOf(bubble("我发的", 1400, 800)), 1080, 2400))
        assertEquals(null, UnreadMessageSelector.latestIncoming(listOf(bubble("在干嘛", 1400)), 0, 2400))
        assertEquals("在干嘛", UnreadMessageSelector.latestIncoming(listOf(
            bubble("在干嘛", 1400), bubble("我发的", 1600, 800), bubble("屏幕之外的", 2600)
        ), 1080, 2400))
    }

    private fun bubble(text: String, top: Int, left: Int = 150) =
        UnreadMessageSelector.Bubble(text, top, left, left + 140)

    @Test fun selectsOnlyTwoNewestIncomingBubblesWhenRowSaysTwoUnread() {
        val result = UnreadMessageSelector.select(
            2, "在干嘛", listOf(
                bubble("昨天的已读消息", 500), bubble("你好", 1200),
                bubble("在干嘛", 1380), bubble("在干嘛", 1385)
            ), 1080, 2400
        )
        assertEquals(listOf("你好", "在干嘛"), result)
    }

    @Test fun fallsBackToLatestWhenTheChatCannotProveTheEarlierMessage() {
        assertEquals(
            listOf("在干嘛"), UnreadMessageSelector.select(
                2, "在干嘛", listOf(bubble("你好", 1200, 800), bubble("在干嘛", 1380)), 1080, 2400
            )
        )
        assertEquals(
            listOf("在干嘛"), UnreadMessageSelector.select(
                2, "在干嘛", listOf(bubble("很久前的已读", 100), bubble("在干嘛", 1380)), 1080, 2400
            )
        )
        assertEquals(
            listOf("在干嘛"), UnreadMessageSelector.select(
                2, "在干嘛", listOf(bubble("你好", 1200), bubble("我发的", 1300, 800), bubble("在干嘛", 1380)), 1080, 2400
            )
        )
    }

    @Test fun usesNewerIncomingBubbleWhenSingleUnreadPreviewIsStale() {
        assertEquals(
            listOf("在干嘛"), UnreadMessageSelector.select(
                1, "你好", listOf(
                    bubble("你好", 1200),
                    bubble("在干嘛", 1380),
                    bubble("我发的旧消息", 1500, 760)
                ), 1080, 2400
            )
        )
    }

    @Test fun keepsPreviewWhenOnlyNewerBubbleIsOutgoing() {
        assertEquals(
            listOf("你好"), UnreadMessageSelector.select(
                1, "你好", listOf(
                    bubble("你好", 1200),
                    bubble("我发的旧消息", 1380, 760)
                ), 1080, 2400
            )
        )
    }

    @Test fun keepsPreviewWhenItIsNotRenderedOnTheCurrentPage() {
        assertEquals(
            listOf("你好"), UnreadMessageSelector.select(
                1, "你好", listOf(bubble("在干嘛", 1380)), 1080, 2400
            )
        )
    }

    @Test fun acceptsLeftIncomingBubbleWhoseAccessibilityBoundsSpanTheRow() {
        assertEquals(
            listOf("在干嘛"), UnreadMessageSelector.select(
                1, "你好", listOf(
                    UnreadMessageSelector.Bubble("你好", 1200, 40, 1042),
                    UnreadMessageSelector.Bubble("在干嘛", 1380, 40, 1042)
                ), 1080, 2400
            )
        )
    }
}
