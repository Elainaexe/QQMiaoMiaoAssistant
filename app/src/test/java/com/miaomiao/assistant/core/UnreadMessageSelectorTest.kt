package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class UnreadMessageSelectorTest {
    @Test fun unreadTextFollowedByPictureRemainsTheSelectedTurn() {
        val page = listOf(bubble("旧文", 400), bubble("明天几点见", 1200), bubble("[图片]", 1500))
        val text = UnreadMessageSelector.textBeforeTrailingMedia(page, 1080, 2400, 2)
        assertEquals("明天几点见", text)
        assertEquals("明天几点见", IncomingTextSelector.select(null, "[图片]", "[图片]", "[图片]", text)?.text)
        assertEquals("明天几点见", IncomingTextSelector.select("[图片]", "[图片]", "[图片]", "[图片]", text)?.text)
        assertEquals("改成后天", IncomingTextSelector.select("改成后天", "[图片]", "[图片]", "[图片]", text)?.text)
    }

    @Test fun loneMediaAndAlreadyAnsweredTextDoNotResurrectHistory() {
        val textAndMedia = listOf(bubble("旧问题", 800), bubble("[图片]", 1500))
        assertEquals(null, UnreadMessageSelector.textBeforeTrailingMedia(textAndMedia, 1080, 2400, 1))
        assertEquals(null, UnreadMessageSelector.textBeforeTrailingMedia(textAndMedia + bubble("已经回答", 1200, 760), 1080, 2400, 2))
        assertEquals(null, UnreadMessageSelector.textBeforeTrailingMedia(listOf(bubble("[图片]", 1200), bubble("[表情]", 1500)), 1080, 2400, 2))
        assertEquals(null, UnreadMessageSelector.textBeforeTrailingMedia(listOf(bubble("旧文", 800), bubble("[文件]", 1500)), 1080, 2400, 2))
    }

    @Test fun pictureAppendDoesNotCancelVisibleTextButNewerTextStillDoes() {
        val page = listOf(bubble("几点见", 1200), bubble("[图片]", 1500))
        val expected = AiBubblePolicy.Continuation("几点见", "", requiresMultiBubble = false)
        val evidence = UnreadMessageSelector.replyEvidence(page, 1080, 2400, expected.incoming, "") { false }
        assertEquals(null, AiBubblePolicy.continuationBlockReason(expected, evidence.latestIncoming, evidence.visibleOutgoing))
        val changed = UnreadMessageSelector.replyEvidence(page + bubble("别回了", 1800), 1080, 2400, expected.incoming, "") { false }
        org.junit.Assert.assertTrue(AiBubblePolicy.continuationBlockReason(expected, changed.latestIncoming, changed.visibleOutgoing)!!.startsWith("INCOMING_CHANGED"))
        assertEquals("[图片]", UnreadMessageSelector.replyEvidence(listOf(bubble("[图片]", 1500)), 1080, 2400, expected.incoming, "") { false }.latestIncoming)
    }

    @Test fun queuedTextKeepsItsOccurrenceAndSpeakerWhenTrailingMediaIsRemoved() {
        val burst = IncomingBurst(listOf("几点见", "[图片]", "[动画表情]"), listOf("a", "b", "c"),
            "observed_during_send", false, null, listOf("甲", "甲", "乙"))
        val text = burst.textTurn()
        assertEquals(listOf("几点见"), text.texts)
        assertEquals(listOf("a"), text.occurrenceIds)
        assertEquals(listOf("甲"), text.senders)
        assertEquals(listOf("[图片]"), IncomingBurst(listOf("[图片]"), evidence = "page", complete = true, missing = 0).textTurn().texts)
    }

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
