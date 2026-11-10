package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

/** Structural fixtures from USB captures on QQ 9.3.70.41925 / OnePlus 13T / Android 16.
 * Recipient names and message text are replaced; hierarchy, IDs and bounds are retained. */
class QqUsbEvidenceTest {
    @Test fun actualFriendSettingsEvidenceIsBoundToTheSameReturnedPrivateChat() {
        val settings = capture("private-settings_20261108.xml")
        val env = ChatPageReader.Environment(false, true, true)
        val evidence = ChatSettingsReader.read(QqPageEvidence.chatNodes(settings), 1080, 2344, env, "com.tencent.mobileqq.activity.QPublicFragmentActivity")
        assertTrue(evidence.isSettingsPage)
        assertEquals(false, evidence.type?.isGroup)
        assertEquals("page:private:settings:v2", evidence.type?.evidence)
        val returned = capture("private-return_20261108.xml")
        assertTrue(QqPageEvidence.chatTitleMatches(returned, "测试私聊"))
        val probe = ChatTypeProbe("测试私聊", 1000)
        assertEquals(ChatTypeProbe.Action.WAIT, probe.observe(ChatTypeProbe.Page.SETTINGS, "", evidence.type, 2000).action)
        assertEquals(ChatTypeProbe.Action.BACK, probe.observe(ChatTypeProbe.Page.SETTINGS, "", evidence.type, 3000).action)
        assertEquals(false, probe.observe(ChatTypeProbe.Page.CHAT, "测试私聊", null, 4000).type?.isGroup)
        val changed = ChatTypeProbe("另一会话", 1000)
        assertEquals(ChatTypeProbe.Action.FAILED, changed.observe(ChatTypeProbe.Page.CHAT, "测试私聊", null, 4000).action)
    }
    @Test fun actualAccountPanelOverridesItsCoveredListsStillPresentBottomTabs() {
        val profile = capture("recovery_profile_20261107.xml")
        assertTrue(profile.nodes.any { it.text == "消息" && it.bounds!!.top > 1800 })
        assertEquals(QqPageEvidence.Page.PROFILE, QqPageEvidence.page(profile))
        assertNull(ChatPageReader.read(QqPageEvidence.chatNodes(profile), 1080, 2344))
        assertTrue(QqPageEvidence.targets(profile, QqPageEvidence.Action.FORWARD_TARGET, "测试目标").isEmpty())
        val closed = capture("recovery_list_20261107.xml")
        assertEquals(QqPageEvidence.Page.MESSAGE_LIST, QqPageEvidence.page(closed))
        assertNull(QqProfilePolicy.detect(QqPageEvidence.chatNodes(closed), 1080, 2344, false, true))
    }

    @Test fun capturedPanelWithoutCloseControlStillBlocksBackgroundAutomation() {
        val profile = capture("recovery_profile_20261107.xml")
        val missingClose = profile.copy(nodes = profile.nodes.filterNot { it.id.endsWith("/pp5") })
        assertEquals(QqPageEvidence.Page.PROFILE, QqPageEvidence.page(missingClose))
        val withBackgroundInput = profile.copy(nodes = profile.nodes + QqPageEvidence.Node(9999, 0,
            "com.tencent.mobileqq:id/input", "", "", true, true, true, false,
            QqPageEvidence.Bounds(50, 1900, 800, 2000), "EditText"))
        assertEquals(QqPageEvidence.Page.PROFILE, QqPageEvidence.page(withBackgroundInput))
        assertNull(ChatPageReader.read(QqPageEvidence.chatNodes(withBackgroundInput), 1080, 2344))
    }

    @Test fun coveredAccountPanelRequiresExplicitOwnOverlayEvidenceToUseHiddenBounds() {
        val profile = capture("recovery_profile_20261107.xml")
        val hidden = QqPageEvidence.chatNodes(profile).map { it.copy(visible = false) }
        assertNull(QqProfilePolicy.detect(hidden, 1080, 2344, false, true))
        assertNotNull(QqProfilePolicy.detect(hidden, 1080, 2344, false, true, allowOverlayBounds = true))
        assertNull(ChatPageReader.read(hidden, 1080, 2344, ChatPageReader.Environment(true, true, true)))
    }
    @Test fun actualPrivatePublishReturnedToOwnSpaceAndRetainedPrivacyEvidence() {
        val draft = capture("moment_private_draft.xml")
        assertEquals(QqPageEvidence.Page.MOMENT_EDITOR, QqPageEvidence.page(draft))
        assertEquals("Miaomiao_Qzone_test_20261105_A",
            QqPageEvidence.targets(draft, QqPageEvidence.Action.MOMENT_INPUT).single().node.text)
        assertTrue(draft.nodes.any { it.id.endsWith("/0p1") && it.text == "仅自己可见" })
        val result = capture("moment_self_after_publish.xml")
        assertEquals(QqPageEvidence.Page.MOMENT_HOME, QqPageEvidence.page(result))
        assertTrue(QqPageEvidence.topFeedTextVisible(result, "Miaomiao_Qzone_test_20261105_A"))
        assertTrue(result.nodes.any { it.id.endsWith("/qir") && it.text == "仅自己可见" })
        assertTrue(QqPageEvidence.targets(result, QqPageEvidence.Action.PUBLISH_MOMENT).isEmpty())
        assertEquals(1, QqPageEvidence.targets(result, QqPageEvidence.Action.OPEN_MOMENT_EDITOR).size)
        val incomplete = result.copy(nodes = result.nodes.filterNot { it.id.endsWith("/zng") })
        assertEquals(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.page(incomplete))
    }

    @Test fun actualLongOutgoingTextShowsWhyLeftMarginCannotBeASendReceipt() {
        val result = capture("forward_target_chat_20261105.xml")
        assertTrue(QqPageEvidence.chatTitleMatches(result, "测试目标"))
        assertTrue(result.nodes.any { it.id.endsWith("/mjn") && it.text == "Miaomiao_QQ_test_20261105_A" })
        // Screenshot confirms the outgoing message, but its left edge is 332px.
        // Do not loosen a geometry threshold and call that a dispatch receipt.
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(result, "Miaomiao_QQ_test_20261105_A", 1080))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(result, "不存在的文字", 1080))
    }

    @Test fun actualDifferentImagesShareTheSameGenericChatDescription() {
        val result = capture("media_target_chat_20261105.xml")
        val images = result.nodes.filter { it.id.endsWith("/mkj") }
        assertTrue(images.size >= 2)
        assertEquals(1, images.map { it.description }.distinct().size)
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(result, "[动画表情]", 1080))
    }
    private fun report(name: String) = QqPageEvidence.parse(requireNotNull(javaClass.getResourceAsStream("/qq/$name"))
        .bufferedReader(Charsets.UTF_8).use { it.readText() })

    @Test fun capturedHiddenMenuDoesNotExposeAnySafeForwardTap() {
        val page = report("message_menu_hidden.txt")
        assertEquals(QqPageEvidence.Page.CHAT, QqPageEvidence.page(page))
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_FROM_MENU).isEmpty())
    }

    @Test fun capturedTargetPickerHasFullRowsButNeverOffersForbiddenTargets() {
        val page = report("forward_targets_report.txt")
        assertEquals(QqPageEvidence.Page.FORWARD_TARGETS, QqPageEvidence.page(page))
        for (name in listOf("我的电脑", "超时空辉夜姬『星落月读』",
                "全方位深入研究探讨群主地球online总部观察发展群主现状及未来变化趋势"))
            assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET, name).isEmpty())
        val row = page.nodes.first { it.className == "Button" && it.description.startsWith("测试会话") &&
            (it.bounds?.right ?: 0) - (it.bounds?.left ?: 0) > 540 }
        val name = row.description.replace(Regex("，\\d+人(?:，当前聊天)?$"), "").removeSuffix("，当前聊天")
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET, name).isNotEmpty())
        val duplicated = page.copy(nodes = page.nodes + row
            .copy(number = 9999, bounds = QqPageEvidence.Bounds(0, 1800, 1080, 1946)))
        val rows = QqPageEvidence.targets(duplicated, QqPageEvidence.Action.FORWARD_TARGET, name)
            .filter { (it.node.bounds?.right ?: 0) - (it.node.bounds?.left ?: 0) > 540 }
        assertNull(rows.singleOrNull())
    }

    @Test fun capturedFavoritesExposeDuplicateGenericLabelsSoTheyCannotIdentifyImages() {
        val page = report("favorite_panel_report.txt")
        assertEquals(QqPageEvidence.Page.EMOJI_PANEL, QqPageEvidence.page(page))
        val items = QqPageEvidence.targets(page, QqPageEvidence.Action.EMOJI_ITEM)
        assertTrue(items.size > 1)
        assertTrue(items.groupBy { it.node.description }.values.any { it.size > 1 })
        assertTrue(items.all { it.activation == QqPageEvidence.Activation.TOUCH_UNVERIFIED })
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(page, "表情，无备注"))
    }

    @Test fun capturedMomentHomeExposesOnlyPreparationControls() {
        val page = report("moment_home_report.txt")
        assertEquals(QqPageEvidence.Page.MOMENT_HOME, QqPageEvidence.page(page))
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.PUBLISH_MOMENT).isEmpty())
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.OPEN_MOMENT_EDITOR).isNotEmpty())
    }
    private fun capture(name: String): QqPageEvidence.Snapshot {
        val input = requireNotNull(javaClass.getResourceAsStream("/qq/$name"))
        val document = input.use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
        val nodes = mutableListOf<QqPageEvidence.Node>()
        fun visit(element: Element, parent: Int) {
            if (element.tagName != "node") return
            val number = nodes.size
            val coords = Regex("-?\\d+").findAll(element.getAttribute("bounds")).map { it.value.toInt() }.toList()
            val bounds = if (coords.size == 4) QqPageEvidence.Bounds(coords[0], coords[1], coords[2], coords[3]) else null
            val cls = element.getAttribute("class").substringAfterLast('.')
            nodes += QqPageEvidence.Node(number, parent, element.getAttribute("resource-id"),
                element.getAttribute("text"), element.getAttribute("content-desc"),
                bounds?.hasArea == true, cls == "EditText", element.getAttribute("clickable") == "true",
                element.getAttribute("selected") == "true", bounds, cls)
            for (i in 0 until element.childNodes.length) (element.childNodes.item(i) as? Element)?.let { visit(it, number) }
        }
        val roots = document.documentElement.childNodes
        for (i in 0 until roots.length) (roots.item(i) as? Element)?.let { visit(it, -1) }
        return QqPageEvidence.Snapshot(nodes, "com.tencent.mobileqq")
    }

    @Test fun capturedSingleTextSheetNeedsNoDoneButtonAndVerifiesPreviewAndRecipient() {
        val page = capture("forward_text_single.xml")
        assertEquals(QqPageEvidence.Page.FORWARD_CONFIRM, QqPageEvidence.page(page))
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_DONE).isEmpty())
        assertEquals("发送", QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_SEND).single().node.text)
        assertTrue(QqPageEvidence.forwardConfirmTargetMatches(page, "测试私聊"))
        assertFalse(QqPageEvidence.forwardConfirmTargetMatches(page, "另一个私聊"))
        assertTrue(QqPageEvidence.forwardConfirmMatchesText(page, "单条测试正文"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(page, "测试私聊"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(page, "给好友留言"))
    }

    @Test fun capturedStickerSheetCannotBeSentByTheTextRunner() {
        val page = capture("forward_sticker_single.xml")
        assertEquals(QqPageEvidence.Page.FORWARD_CONFIRM, QqPageEvidence.page(page))
        assertTrue(QqPageEvidence.forwardConfirmTargetMatches(page, "测试私聊"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(page, "表情[动画表情]"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(page, "测试私聊"))
    }
}
