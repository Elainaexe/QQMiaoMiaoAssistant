package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupReleaseLogRegressionTest {
    private fun bubble(text: String, sender: String? = "知遇纸鱼", top: Int = 1700) =
        UnreadMessageSelector.Bubble(text, top, 135, 850, sender)

    @Test fun emptyPreviewFrom090214LogLocatesActualTailBeforeAnyScrolling() {
        val actual = bubble("@肥肥的鱼 送给你用")
        val preview = "[有人@我]知遇纸鱼: "
        val found = GroupMentionPolicy.locateBadgeTail(preview, "[有人@我]", listOf(bubble("旧消息", top = 500), actual),
            1080, 2344, 1, "")
        assertEquals(actual, found)
        assertFalse(QqMentionJumpPolicy.needsNativeNavigation(true, found, preview, ""))
    }

    @Test fun emptyPreviewCannotIdentifyAnotherSenderMultipleUnreadOrAnotherKnownRecipient() {
        val actual = bubble("@肥肥的鱼 送给你用")
        fun locate(items: List<UnreadMessageSelector.Bubble> = listOf(actual), unread: Int = 1, name: String = "") =
            GroupMentionPolicy.locateBadgeTail("[有人@我]知遇纸鱼: ", "", items, 1080, 2344, unread, name)
        assertNull(locate(unread = 2))
        assertNull(locate(name = "助手"))
        assertNull(locate(listOf(actual.copy(sender = null))))
        assertNull(locate(listOf(actual.copy(sender = "其他人"))))
        assertNull(locate(listOf(actual.copy(text = "普通消息"))))
        assertNull(locate(listOf(actual.copy(text = "@全体成员 你好"))))
        assertNull(locate(listOf(actual.copy(text = "@甲 @乙 你好"))))
        assertNull(locate(listOf(actual, actual.copy(sender = "其他人"))))
        assertNull(GroupMentionPolicy.locateBadgeTail("知遇纸鱼: ", "", listOf(actual), 1080, 2344, 1, ""))
        assertTrue(QqMentionJumpPolicy.needsNativeNavigation(true, actual, "[有人@我]知遇纸鱼: ", "助手"))
    }

    @Test fun semanticBottomMentionControlIsRecognizedButUnreadCountsAndBlankBottomControlsAreNot() {
        val control = ChatPageReader.Node(ChatPageReader.Bounds(800, 1840, 1080, 1940), text = "有人 @ 我", clickable = true)
        val input = ChatPageReader.Node(ChatPageReader.Bounds(30, 2000, 900, 2120), editable = true)
        assertEquals(control, QqMentionJumpPolicy.button(listOf(control, input), 1080, 2344))
        for (label in listOf("24条新消息", "", "[有人@我]甲: 你好"))
            assertNull(QqMentionJumpPolicy.button(listOf(control.copy(text = label), input), 1080, 2344, confirmedMention = true))
        assertNull(QqMentionJumpPolicy.button(listOf(control.copy(bounds = control.bounds.copy(top = 2050, bottom = 2150)), input), 1080, 2344))
    }

    @Test fun botRepliesAndInteractiveCommandsFromLatestLogAreRejected() {
        for (text in listOf("@祁鸢 签到成功，获得 192 积分！\n当前余额 746 布鲸币，已连续签到 1 天。",
            "🔄再来一局", "🎯开始训练", "@伊蕾娜 开始训练", "🎯 舒尔特方格训练 测试者：@诘余")) {
            assertNotNull(text, GroupAutomationPolicy.reason(text))
            assertNotNull(text, MessageDescriptionParser.robotCommandReason("亚托莉: $text", true))
        }
        for (text in listOf("签到成功了吗？", "我今天签到成功，获得了积分", "这个机器人好可爱", "17.01。", "一起听歌吗", "相册里有你的照片"))
            assertNull(text, GroupAutomationPolicy.reason(text))
    }

    @Test fun newGroupFiltersDoNotSilencePrivateHumanConversations() {
        for (text in listOf("🔄再来一局", "🎯开始训练", "@伊蕾娜 开始训练",
            "@祁鸢 签到成功，获得 192 积分！")) {
            assertNull(text, MessageDescriptionParser.robotCommandReason("好友: $text", false))
            assertNull(text, MessageDescriptionParser.robotCommandReason("好友: $text"))
            assertNotNull(text, MessageDescriptionParser.robotCommandReason("成员: $text", true))
        }
    }

    @Test fun exactIgnoredNamesDoNotBanEveryHumanWithASimilarName() {
        val ignored = GroupAutomationPolicy.names("亚托莉\n伊蕾娜\n亚托莉\n")
        assertEquals(listOf("亚托莉", "伊蕾娜"), ignored)
        assertNotNull(GroupAutomationPolicy.reason("你好", "伊蕾娜", ignored))
        assertNotNull(GroupAutomationPolicy.reason("@助手 你好", "伊蕾娜", ignored))
        assertNull(GroupAutomationPolicy.reason("你好", "伊蕾娜的朋友", ignored))
        assertNull(GroupAutomationPolicy.reason("你好", null, ignored))
    }

    @Test fun cardButtonsAndNumbersCannotReplaceTheLatestMessageOrReviveOldHumanText() {
        val nodes = listOf(
            ChatPageReader.Node(ChatPageReader.Bounds(150, 150, 600, 210), text = "群"),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 2000, 900, 2120), editable = true),
            ChatPageReader.Node(ChatPageReader.Bounds(135, 600, 800, 700), text = "旧消息"),
            ChatPageReader.Node(ChatPageReader.Bounds(135, 900, 950, 1800), leaf = false, resourceId = "com.tencent.mobileqq:id/ark_app_view"),
            ChatPageReader.Node(ChatPageReader.Bounds(200, 1100, 500, 1200), text = "10", parentIndex = 3),
            ChatPageReader.Node(ChatPageReader.Bounds(200, 1600, 500, 1700), text = "🔄再来一局", parentIndex = 3))
        val page = ChatPageReader.read(nodes, 1080, 2344)!!
        assertTrue(page.latestText.startsWith(GroupAutomationPolicy.CARD_PREFIX))
        assertNull(IncomingTextSelector.select(null, UnreadMessageSelector.latestIncoming(page.bubbles, 1080, 2344), page.latestText, "旧消息"))
        assertEquals(listOf("旧消息"), page.bubbles.map { it.text })
        val human = ChatPageReader.Node(ChatPageReader.Bounds(135, 1850, 800, 1950), text = "新的真人消息")
        val fresh = ChatPageReader.read(nodes + human, 1080, 2344)!!
        assertEquals("新的真人消息", IncomingTextSelector.select(null,
            UnreadMessageSelector.latestIncoming(fresh.bubbles, 1080, 2344), fresh.latestText, null)?.text)
        assertFalse(GroupAutomationPolicy.isCardNode(human.copy(text = "相册"), nodes + human, 2344))
    }

    @Test fun botCommandsCannotSupplyFormationOrHotChatSamples() {
        val samples = GroupConversationSamples()
        samples.observe("群", listOf(bubble("🔄再来一局", "甲", 500), bubble("🔄再来一局", "乙", 800),
            bubble("🔄再来一局", "甲", 1100)), 1080, 2344, 1000, 3)
        assertNull(samples.formationCandidate("群", 1000))
        assertTrue(samples.recent("群", 1000).isEmpty())
    }
}
