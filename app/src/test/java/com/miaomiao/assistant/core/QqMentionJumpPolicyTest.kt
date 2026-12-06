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

    @Test fun unlabeledNativeButtonMatchesObservedIdParentAndGeometry() {
        val nodes = fixture("before")
        val button = QqMentionJumpPolicy.button(nodes, 1080, 2344)!!
        assertEquals("com.tencent.mobileqq:id/mjs", button.resourceId)
        assertEquals("", button.text)
        assertEquals("", button.description)
        assertEquals(ChatPageReader.Bounds(834, 354, 1080, 458), button.bounds)
    }

    @Test fun untrustedIdsHiddenNodesAndHeaderSettingsNeverBecomeTheButton() {
        val nodes = fixture("before")
        val original = QqMentionJumpPolicy.button(nodes, 1080, 2344)!!
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(resourceId = "other:id/mjs") else it }, 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(visible = false) else it }, 1080, 2344))
        assertNotNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(visible = false) else it }, 1080, 2344, true))
        val parent = original.parentIndex
        assertNull(QqMentionJumpPolicy.button(nodes.mapIndexed { i, n -> if (i == parent) n.copy(resourceId = "other") else n }, 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(nodes.map { if (it == original) it.copy(bounds = ChatPageReader.Bounds(977, 154, 1039, 216)) else it }, 1080, 2344))
    }

    @Test fun semanticButtonStillRequiresOneClickableRightSideControl() {
        val button = ChatPageReader.Node(ChatPageReader.Bounds(834, 354, 1080, 458), text = "有人 @ 我", clickable = true)
        assertEquals(button, QqMentionJumpPolicy.button(listOf(button), 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(listOf(button.copy(clickable = false)), 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(listOf(button, button.copy(resourceId = "other")), 1080, 2344))
        assertNull(QqMentionJumpPolicy.button(listOf(button.copy(text = "[有人@我]甲: 1")), 1080, 2344))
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
