package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class QqAnnouncementPolicyTest {
    private fun node(text: String = "", left: Int = 0, top: Int = 0, right: Int = 1000, bottom: Int = 2000,
                     parent: Int = -1, klass: String = "", click: Boolean = false, input: Boolean = false,
                     visible: Boolean = true) = ChatPageReader.Node(ChatPageReader.Bounds(left, top, right, bottom),
        text = text, className = klass, clickable = click, editable = input, visible = visible, parentIndex = parent)

    private fun popup(underlyingInput: Boolean) = listOf(
        node(klass = "android.widget.FrameLayout"),
        node(left = 100, top = 400, right = 900, bottom = 1500, parent = 0, klass = "android.app.Dialog"),
        node("群公告", 300, 450, 700, 530, parent = 1),
        node("管理员要求请查阅", 150, 600, 850, 1200, parent = 1),
        node("我知道了", 300, 1350, 700, 1450, parent = 1, click = true)
    ) + if (underlyingInput) listOf(node(top = 1700, bottom = 1800, parent = 0, input = true)) else emptyList()

    @Test fun announcementDialogBlocksEvenWhenChatInputRemainsInTheTree() {
        for (hasInput in listOf(false, true)) assertNotNull(QqAnnouncementPolicy.detect(popup(hasInput), 1000, 2000))
        assertNull(ChatPageReader.read(popup(true), 1000, 2000))
    }
    @Test fun customAnnouncementPanelNeedsAnIndependentControl() {
        val panel = popup(true).map { if (it.className == "android.app.Dialog") it.copy(className = "android.widget.LinearLayout") else it }
        assertNotNull(QqAnnouncementPolicy.detect(panel, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(panel.map { it.copy(clickable = false) }, 1000, 2000))
    }
    @Test fun independentAnnouncementPageNeedsHeaderAndNavigation() {
        val page = listOf(node(), node("群公告", 300, 60, 700, 150, parent = 0),
            node("返回", 0, 60, 200, 150, parent = 0, click = true))
        assertNotNull(QqAnnouncementPolicy.detect(page, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(page.dropLast(1), 1000, 2000))
    }
    @Test fun ordinaryDiscussionOrBubbleNamedAnnouncementIsNotAPopup() {
        val chat = listOf(node(), node("测试群", 200, 30, 800, 150, parent = 0),
            node("群公告", 100, 400, 600, 500, parent = 0),
            node("我知道了", 100, 600, 600, 700, parent = 0, click = true),
            node(top = 1700, bottom = 1800, parent = 0, input = true))
        assertNull(QqAnnouncementPolicy.detect(chat, 1000, 2000))
        assertNotNull(ChatPageReader.read(chat, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(popup(true).map { if (it.text == "群公告") it.copy(text = "请你看一下群公告") else it }, 1000, 2000))
    }
    @Test fun hiddenAndOffscreenAnnouncementTreesAreIgnored() {
        assertNull(QqAnnouncementPolicy.detect(popup(true).map { it.copy(visible = false) }, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(popup(true).map { it.copy(bounds = it.bounds.copy(left = -1000, right = -1)) }, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(popup(true), 0, 2000))
    }
    @Test fun malformedParentCycleCannotHangDetection() {
        val nodes = listOf(node("群公告", 300, 450, 700, 530, parent = 1),
            node(left = 200, top = 400, right = 800, bottom = 1000, parent = 0))
        assertNull(QqAnnouncementPolicy.detect(nodes, 1000, 2000))
    }
    @Test fun ourBlackOverlayCannotMakeAnnouncementBodyLookLikeIncoming() {
        val hidden = popup(true).map { it.copy(visible = false) }
        assertNull(QqAnnouncementPolicy.detect(hidden, 1000, 2000))
        assertNotNull(QqAnnouncementPolicy.detect(hidden, 1000, 2000, true))
        assertNull(ChatPageReader.read(hidden, 1000, 2000, ChatPageReader.Environment(true, true, true)))
        val partial = hidden.map { if (it.text == "我知道了") it.copy(visible = true) else it }
        assertNull(QqAnnouncementPolicy.detect(partial, 1000, 2000, true))
    }
    @Test fun recoveryIsThrottledAndStopsAtThreeRequests() {
        val state = QqAnnouncementRecovery()
        assertTrue(state.observe(true, 0).requestBack)
        for (now in 1L..1799L) assertFalse(state.observe(true, now).requestBack)
        assertEquals(QqAnnouncementRecovery.Step(true, 2), state.observe(true, 1800))
        assertEquals(QqAnnouncementRecovery.Step(true, 3), state.observe(true, 3600))
        assertFalse(state.observe(true, 60_000).requestBack)
        assertTrue(state.observe(false, 60_001).recovered)
        assertEquals(QqAnnouncementRecovery.Step(true, 1), state.observe(true, 60_002))
        state.reset()
        assertFalse(state.observe(false, 60_003).recovered)
    }

    /** Reconstructed from the screenshot and two visible metadata nodes in the 21:12 log, not a device XML. */
    private fun drawnPopup(backgroundInput: Boolean = true): List<ChatPageReader.Node> = listOf(
        node(klass = "android.widget.FrameLayout"),
        node(left = 100, top = 500, right = 900, bottom = 1500, parent = 0, klass = "android.widget.LinearLayout"),
        node("管理员", 170, 735, 245, 785, parent = 1).copy(resourceId = "com.tencent.mobileqq:id/dll"),
        node("12月5日 22:29", 255, 735, 461, 785, parent = 1).copy(resourceId = "com.tencent.mobileqq:id/dlp")
    ) + if (backgroundInput) listOf(node(top = 1700, bottom = 1800, parent = 0, input = true)) else emptyList()

    @Test fun customDrawnAnnouncementWithOnlyAuthorAndDateBlocksBackgroundChat() {
        val nodes = drawnPopup()
        assertNotNull(QqAnnouncementPolicy.detect(nodes, 1000, 2000))
        assertNull(ChatPageReader.read(nodes, 1000, 2000))
        assertTrue(QqAnnouncementPolicy.detect(nodes, 1000, 2000)!!.evidence.contains("自绘标题"))
    }

    @Test fun metadataCannotBeGuessedFromOrdinaryChatNamesDatesOrMessageIds() {
        val nodes = drawnPopup()
        for (id in listOf("com.tencent.mobileqq:id/dll", "com.tencent.mobileqq:id/dlp"))
            assertNull(QqAnnouncementPolicy.detect(nodes.map { if (it.resourceId == id) it.copy(resourceId = "com.tencent.mobileqq:id/mjn") else it }, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(nodes.map { if (it.resourceId.endsWith("/dlp")) it.copy(text = "你好") else it }, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(nodes.map { if (it.resourceId.endsWith("/dlp")) it.copy(bounds = it.bounds.copy(top = 900, bottom = 950)) else it }, 1000, 2000))
    }

    @Test fun metadataVisibilityAndModalGeometryRemainRequired() {
        val nodes = drawnPopup()
        assertNull(QqAnnouncementPolicy.detect(nodes.map { it.copy(visible = false) }, 1000, 2000))
        assertNotNull(QqAnnouncementPolicy.detect(nodes.map { it.copy(visible = false) }, 1000, 2000, true))
        assertNull(QqAnnouncementPolicy.detect(nodes.mapIndexed { i, n -> if (i == 1) n.copy(bounds = ChatPageReader.Bounds(0, 0, 1000, 2000)) else n }, 1000, 2000))
    }

    @Test fun sparseDialogRootWithOnlyVerifiedMetadataCanBeDismissedWithoutReadingItsBody() {
        val nodes = drawnPopup(false).mapIndexed { i, n -> if (i == 1) n.copy(bounds = ChatPageReader.Bounds(0, 0, 1000, 2000)) else n }
        assertNotNull(QqAnnouncementPolicy.detect(nodes, 1000, 2000))
        assertNull(QqAnnouncementPolicy.detect(nodes.map { if (it.resourceId.endsWith("/dlp")) it.copy(parentIndex = -1) else it }, 1000, 2000))
    }

    @Test fun viewDetailsFooterQualifiesCustomPanelButIsNeverSelectedAsAnAction() {
        val nodes = popup(true).map {
            when {
                it.className == "android.app.Dialog" -> it.copy(className = "android.widget.LinearLayout")
                it.text == "我知道了" -> it.copy(text = "查看详情")
                else -> it
            }
        }
        assertNotNull(QqAnnouncementPolicy.detect(nodes, 1000, 2000))
        assertTrue(QqAnnouncementRecovery().observe(true, 0).requestBack)
    }
}
