package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/** Replay of USB UIAutomator captures, with account/participant names replaced. */
class QqMentionJumpPolicyTest {
    private fun fixture(name: String): List<ChatPageReader.Node> {
        val stream = javaClass.getResourceAsStream("/qq/qq-mention-$name-20261206.xml")!!
        val doc = stream.use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
        val out = mutableListOf<ChatPageReader.Node>()
        fun visit(e: Element, parent: Int) {
            if (e.tagName != "node") {
                for (i in 0 until e.childNodes.length) (e.childNodes.item(i) as? Element)?.let { visit(it, parent) }
                return
            }
            val b = Regex("-?\\d+").findAll(e.getAttribute("bounds")).map { it.value.toInt() }.toList()
            val children = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
            val index = out.size
            out.add(ChatPageReader.Node(ChatPageReader.Bounds(b[0], b[1], b[2], b[3]),
                e.getAttribute("text"), e.getAttribute("content-desc"), true,
                e.getAttribute("class") == "android.widget.EditText", children.isEmpty(),
                e.getAttribute("resource-id"), e.getAttribute("class"), e.getAttribute("clickable") == "true", parent))
            children.forEach { visit(it, index) }
        }
        visit(doc.documentElement, -1)
        return out
    }

    @Test fun unlabeledNativeButtonNeedsIndependentMentionEvidenceAndObservedStructure() {
        val nodes = fixture("before")
        assertNull(QqMentionJumpPolicy.button(nodes, 1080, 2344))
        val button = QqMentionJumpPolicy.button(nodes, 1080, 2344, confirmedMention = true)!!
        assertEquals("com.tencent.mobileqq:id/mjs", button.resourceId)
        assertEquals("", button.text)
        assertEquals("", button.description)
        assertEquals(ChatPageReader.Bounds(834, 354, 1080, 458), button.bounds)
    }

    @Test fun untrustedIdsHiddenNodesAndHeaderSettingsNeverBecomeTheButton() {
        val nodes = fixture("before")
        val original = QqMentionJumpPolicy.button(nodes, 1080, 2344, confirmedMention = true)!!
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(resourceId = "other:id/mjs") else it }, 1080, 2344, confirmedMention = true))
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(visible = false) else it }, 1080, 2344, confirmedMention = true))
        assertNotNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(visible = false) else it }, 1080, 2344, true, confirmedMention = true))
        val parent = original.parentIndex
        assertNull(QqMentionJumpPolicy.button(nodes.mapIndexed { i, n -> if (i == parent) n.copy(resourceId = "other") else n }, 1080, 2344, confirmedMention = true))
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(bounds = ChatPageReader.Bounds(977, 154, 1039, 216)) else it }, 1080, 2344, confirmedMention = true))
    }

    @Test fun semanticButtonStillRequiresOneClickableRightSideControl() {
        val button = ChatPageReader.Node(ChatPageReader.Bounds(834, 354, 1080, 458), text = "有人 @ 我", clickable = true)
        assertEquals(button, QqMentionJumpPolicy.button(listOf(button), 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(listOf(button.copy(clickable = false)), 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(listOf(button, button.copy(resourceId = "other")), 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(listOf(button.copy(text = "[有人@我]甲: 1")), 1080, 2344))
    }

    @Test fun samePositionAndIdsCanBeUnreadCountAndNeverBecomeMentionEvidence() {
        val nodes = fixture("before")
        val button = QqMentionJumpPolicy.button(nodes, 1080, 2344, confirmedMention = true)!!
        for (text in listOf("24条新消息", "99条未读消息", "新消息", "回到最新", "回到底部", "返回最新消息", "跳到底部")) {
            val counted = nodes.map { if (it == button) it.copy(text = text) else it }
            assertNull(text, QqMentionJumpPolicy.button(counted, 1080, 2344))
            assertNull(text, QqMentionJumpPolicy.button(counted, 1080, 2344, confirmedMention = true))
        }
    }

    @Test fun reusedMentionControlCannotDispatchTwiceDuringOneVisit() {
        val before = ChatPageReader.read(fixture("before"), 1080, 2344)!!
        val after = ChatPageReader.read(fixture("jumped"), 1080, 2344)!!
        val attempt = QqMentionJumpPolicy.Attempt()
        assertTrue(attempt.start(1000L, QqMentionJumpPolicy.signature(before.bubbles), 250))
        assertTrue(attempt.observe(before.bubbles, 1080, 2344, "助手", 1400L).waiting)
        assertFalse(attempt.start(1500L, "must not replace original snapshot", 0))
        val landed = attempt.observe(after.bubbles, 1080, 2344, "助手", 4000L)
        assertFalse(landed.waiting)
        assertEquals("311@助手", landed.bubble!!.text.trim())
        assertFalse(attempt.start(4001L, "QQ now displays new-message count", 250))
    }

    @Test fun rejectedOrUnconfirmedClickExpiresWithoutReclickAndRetainsPendingRetry() {
        val before = ChatPageReader.read(fixture("before"), 1080, 2344)!!
        val pending = PendingGroupMentions()
        pending.offer("测试群", "甲: [图片]", "[有人@我]", 1000L)
        pending.requireNative("测试群")
        val attempt = QqMentionJumpPolicy.Attempt()
        // ACTION_CLICK's return value is deliberately irrelevant to reserving this attempt.
        assertTrue(attempt.start(1000L, QqMentionJumpPolicy.signature(before.bubbles), 250))
        assertTrue(attempt.observe(before.bubbles, 1080, 2344, "助手", 4499L).waiting)
        val expired = attempt.observe(before.bubbles, 1080, 2344, "助手", 4500L)
        assertFalse(expired.waiting)
        assertNull(expired.bubble)
        assertFalse(attempt.start(4501L, "same control", 250))
        assertTrue(pending.failed("测试群", 4500L))
        assertNull(pending.ready("测试群", 9499L))
        assertNotNull(pending.ready("测试群", 9500L))
        assertTrue(pending.requiresNative("测试群", 9500L))
        attempt.reset() // Returning to the list creates a new visit with fresh node matching.
        assertTrue(attempt.start(9500L, QqMentionJumpPolicy.signature(before.bubbles), 250))
    }

    @Test fun announcementRecoveryRestartsObservationWithoutAnotherClick() {
        val before = ChatPageReader.read(fixture("before"), 1080, 2344)!!
        val after = ChatPageReader.read(fixture("jumped"), 1080, 2344)!!
        val attempt = QqMentionJumpPolicy.Attempt()
        attempt.start(1000L, QqMentionJumpPolicy.signature(before.bubbles), 250)
        attempt.resume(20_000L)
        assertFalse(attempt.start(20_001L, "must not click after modal", 250))
        assertTrue(attempt.observe(before.bubbles, 1080, 2344, "助手", 20_400L).waiting)
        assertNotNull(attempt.observe(after.bubbles, 1080, 2344, "助手", 21_000L).bubble)
    }

    @Test fun backToLatestChildVetoesMentionTextOnTheSameClickableControl() {
        val nodes = fixture("before")
        val target = QqMentionJumpPolicy.button(nodes, 1080, 2344, confirmedMention = true)!!
        val child = target.copy(text = "回到最新", resourceId = "", clickable = false, parentIndex = nodes.indexOf(target))
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == target) it.copy(text = "有人@我") else it } + child,
            1080, 2344, confirmedMention = true))
    }

    @Test fun childLabelsSupplySemanticsButSiblingsAndChatMessagesDoNot() {
        val nodes = fixture("before")
        val control = QqMentionJumpPolicy.button(nodes, 1080, 2344, confirmedMention = true)!!
        val index = nodes.indexOf(control)
        val label = control.copy(text = "有人@我", resourceId = "", clickable = false, parentIndex = index)
        assertEquals(control, QqMentionJumpPolicy.button(nodes + label, 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(nodes + label.copy(text = "24条新消息"), 1080, 2344, confirmedMention = true))
        assertNull(QqMentionJumpPolicy.button(nodes + label.copy(parentIndex = control.parentIndex), 1080, 2344))
    }

    @Test fun actualViewportMakesTheTopMentionReadableAndKeepsNicknamesOutOfMessageText() {
        val nodes = fixture("jumped")
        assertEquals(250, ChatPageReader.messageViewport(nodes, 1080, 2344)!!.top)
        val page = ChatPageReader.read(nodes, 1080, 2344)!!
        assertEquals("测试群", page.title)
        val first = page.bubbles.minBy { it.top }
        assertEquals("311@助手", first.text.trim())
        assertEquals(312, first.top)
        assertEquals("成员甲", first.sender)
        assertTrue(page.bubbles.none { it.text == "成员甲" || it.text.endsWith("的资料卡") })
        assertTrue(page.bubbles.all { it.sender == "成员甲" })
    }

    @Test fun nativeJumpOverridesUnrelatedLatestListPreviewOnlyAfterViewportChanges() {
        val before = ChatPageReader.read(fixture("before"), 1080, 2344)!!
        val after = ChatPageReader.read(fixture("jumped"), 1080, 2344)!!
        val signature = QqMentionJumpPolicy.signature(before.bubbles)
        assertNull(QqMentionJumpPolicy.landed(before.bubbles, 1080, 2344, 250, signature, "助手"))
        val landed = QqMentionJumpPolicy.landed(after.bubbles, 1080, 2344, 250, signature, "助手")!!
        assertEquals("311@助手", landed.text.trim())
        assertEquals("成员甲", landed.sender)
        assertNull(GroupMentionPolicy.locate("[有人@我]成员甲: 1", after.bubbles, 1080, 2344))
        assertNotNull(QqMentionJumpPolicy.landed(after.bubbles, 1080, 2344, 250, signature, "旧昵称"))
    }

    @Test fun nativeClickCannotPromoteAnOrdinaryNumberOutgoingMessageOrOldLowerMention() {
        val top = UnreadMessageSelector.Bubble("1", 312, 135, 503, "甲")
        assertNull(QqMentionJumpPolicy.landed(listOf(top), 1080, 2344, 250, "old", "助手"))
        assertNull(QqMentionJumpPolicy.landed(listOf(top.copy(text = "@助手 你好", left = 800)), 1080, 2344, 250, "old", "助手"))
        assertNull(QqMentionJumpPolicy.landed(listOf(top.copy(text = "@助手 你好", top = 900)), 1080, 2344, 250, "old", "助手"))
        assertNull(QqMentionJumpPolicy.landed(listOf(top.copy(text = "@全体成员 你好")), 1080, 2344, 250, "old", "助手"))
    }

    @Test fun overlayCaptureReadsTheSameTopMentionAndAttribution() {
        val nodes = fixture("jumped").map { it.copy(visible = false) }
        val page = ChatPageReader.read(nodes, 1080, 2344, ChatPageReader.Environment(true, true, true))!!
        assertTrue(page.usedOverlayBounds)
        assertEquals("成员甲", page.bubbles.first { it.text.contains('@') }.sender)
        assertNull(ChatPageReader.read(nodes, 1080, 2344)?.bubbles?.firstOrNull { it.text.contains('@') })
    }

    @Test fun profileCardAndDisplayedGroupNicknameMustAgreeWithinTheMessageRow() {
        val nodes = fixture("jumped")
        val conflict = nodes.map {
            if (it.resourceId == "com.tencent.mobileqq:id/mjq") it.copy(text = "另一成员") else it
        }
        assertNull(ChatPageReader.read(conflict, 1080, 2344)!!.bubbles.first { it.text.contains('@') }.sender)
    }
}
