package com.miaomiao.assistant.core

import com.miaomiao.assistant.util.NodeProbePolicy
import org.junit.Assert.*
import org.junit.Test

class QqPageEvidenceTest {
    @Test fun backgroundAndLaterSampleCannotInventActionsOnTheActivePopup() {
        fun row(n: Int, id: String, text: String, editable: Boolean) =
            "#$n p=-1 d=0 [TextView] id=com.tencent.mobileqq:id/$id text=\"$text\" desc=\"\" visible=true editable=$editable clickable=true scrollable=false selected=false b=[0,0][100,100]"
        val active = "QQ 节点快照 时间=1 包名=com.tencent.mobileqq\n" + row(0, "menu", "菜单", false)
        val editor = "QQ 节点快照 时间=2 包名=com.tencent.mobileqq\n" + row(0, "itv", "草稿", true) + "\n" + row(1, "ivTitleBtnRightText", "发表", false)
        val bundle = active + NodeProbePolicy.PRIMARY_END + editor
        val parsed = QqPageEvidence.parse(bundle)
        assertEquals(1, parsed.nodes.size)
        assertEquals(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.page(parsed))
        assertTrue(QqPageEvidence.targets(parsed, QqPageEvidence.Action.PUBLISH_MOMENT).isEmpty())
    }
    private fun node(n: Int, id: String = "", text: String = "", desc: String = "", visible: Boolean = true,
                     editable: Boolean = false, clickable: Boolean = true, parent: Int = -1,
                     cls: String = "TextView", selected: Boolean = false) = QqPageEvidence.Node(
        n, parent, id.takeIf { ':' in it || it.isEmpty() } ?: "com.tencent.mobileqq:id/$id",
        text, desc, visible, editable, clickable, selected,
        QqPageEvidence.Bounds(0, 100 + n * 10, 100, 200 + n * 10), cls
    )
    private fun snapshot(vararg nodes: QqPageEvidence.Node) = QqPageEvidence.Snapshot(nodes.toList(), "com.tencent.mobileqq")
    private fun editor() = snapshot(node(1, "itv", "分享新鲜事...", editable = true),
        node(2, "ivTitleBtnRightText", "发表"))
    private fun forwardTargets(vararg extra: QqPageEvidence.Node) = snapshot(
        node(21, desc = "选择聊天", cls = "FrameLayout", clickable = false),
        node(55, desc = "最近转发", cls = "FrameLayout", clickable = false), *extra)
    private fun emoji(selected: Boolean) = snapshot(
        node(88, "tab_sencondary_emoticon", clickable = false),
        node(120, desc = "收藏表情面板", cls = "LinearLayout", clickable = false, selected = selected),
        node(193, "331", cls = "ImageView", clickable = false))

    @Test fun muteNoticeMustBeInTheComposerAreaWithChatHeaderControls() {
        val back = ChatPageReader.Node(ChatPageReader.Bounds(26, 154, 88, 216),
            description = "返回消息未读37", resourceId = "com.tencent.mobileqq:id/ivTitleBtnLeft")
        val settings = ChatPageReader.Node(ChatPageReader.Bounds(977, 154, 1039, 214),
            description = "聊天设置", resourceId = "com.tencent.mobileqq:id/1ft")
        val notice = ChatPageReader.Node(ChatPageReader.Bounds(385, 2060, 752, 2108),
            text = "被群主/管理员禁言29天")
        assertTrue(QqPageEvidence.isMutedChat(listOf(back, settings, notice), 1080, 2344))
        assertFalse(QqPageEvidence.isMutedChat(listOf(back, notice), 1080, 2344))
        assertFalse(QqPageEvidence.isMutedChat(listOf(back, settings, notice.copy(
            bounds = ChatPageReader.Bounds(385, 860, 752, 908))), 1080, 2344))
        assertFalse(QqPageEvidence.isMutedChat(listOf(back, settings, notice.copy(
            resourceId = "com.tencent.mobileqq:id/mjn")), 1080, 2344))
    }

    @Test fun editorIsIdentifiedByItsEditableFieldAndPublishControl() {
        assertEquals(QqPageEvidence.Page.MOMENT_EDITOR, QqPageEvidence.page(editor()))
        assertEquals(QqPageEvidence.Activation.SET_TEXT,
            QqPageEvidence.targets(editor(), QqPageEvidence.Action.MOMENT_INPUT).single().activation)
        assertEquals(QqPageEvidence.Activation.ACCESSIBILITY_CLICK,
            QqPageEvidence.targets(editor(), QqPageEvidence.Action.PUBLISH_MOMENT).single().activation)
        assertTrue(QqPageEvidence.targets(editor(), QqPageEvidence.Action.OPEN_MOMENT_EDITOR).isEmpty())
    }

    @Test fun capturedForwardButtonsAreSemanticTargetsEvenWithoutClickActions() {
        // QQ 9.3.70: these Button nodes expose descriptions but clickable=false.
        val page = forwardTargets(node(27, desc = "完成(2)", cls = "Button", clickable = false),
            node(60, desc = "测试群，129人", cls = "Button", clickable = false))
        assertEquals(QqPageEvidence.Page.FORWARD_TARGETS, QqPageEvidence.page(page))
        assertEquals(QqPageEvidence.Activation.TOUCH_UNVERIFIED,
            QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_DONE).single().activation)
        assertEquals(QqPageEvidence.Activation.TOUCH_UNVERIFIED,
            QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET, "测试群，129人").single().activation)
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET).isEmpty())
        assertEquals(60, QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET, "测试群").single().node.number)
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET, "测试").isEmpty())
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_TARGET, "完成(2)").isEmpty())
        assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.FORWARD_SEND).isEmpty())
    }

    @Test fun forwardingConfirmRequiresTheSheetStructureNotJustSendButtonId() {
        val confirm = snapshot(node(11, "kbs", "分别发送给", parent = 10),
            node(14, "u0i", parent = 10), node(18, "send_btn", "发送（2）", parent = 14, cls = "Button"))
        assertEquals(QqPageEvidence.Page.FORWARD_CONFIRM, QqPageEvidence.page(confirm))
        assertEquals(18, QqPageEvidence.targets(confirm, QqPageEvidence.Action.FORWARD_SEND).single().node.number)
        assertTrue(QqPageEvidence.targets(confirm, QqPageEvidence.Action.FORWARD_DONE).isEmpty())
    }

    @Test fun emojiItemsOnlyBelongToTheSelectedCollectionPanel() {
        assertEquals(QqPageEvidence.Page.EMOJI_PANEL, QqPageEvidence.page(emoji(false)))
        assertTrue(QqPageEvidence.targets(emoji(false), QqPageEvidence.Action.EMOJI_ITEM).isEmpty())
        assertEquals(QqPageEvidence.Activation.TOUCH_UNVERIFIED,
            QqPageEvidence.targets(emoji(true), QqPageEvidence.Action.EMOJI_ITEM).single().activation)
        assertTrue(QqPageEvidence.targets(emoji(true), QqPageEvidence.Action.FORWARD_SEND).isEmpty())
    }

    @Test fun messageListAndPinMenusAreDifferentPages() {
        val list = snapshot(node(76, "aua", desc = "测试会话, ,置顶聊天"), node(78, "aua", desc = "测试群"))
        assertEquals(QqPageEvidence.Page.MESSAGE_LIST, QqPageEvidence.page(list))
        for ((label, expected) in listOf("置顶" to QqPageEvidence.Page.PIN_MENU, "取消置顶" to QqPageEvidence.Page.UNPIN_MENU)) {
            val menu = snapshot(node(6, text = label, desc = label, parent = 5),
                node(9, text = "标为已读", desc = "标为已读", parent = 5),
                node(12, text = "删除", desc = "删除", parent = 5))
            assertEquals(expected, QqPageEvidence.page(menu))
            val action = if (label == "置顶") QqPageEvidence.Action.PIN else QqPageEvidence.Action.UNPIN
            assertEquals(6, QqPageEvidence.targets(menu, action).single().node.number)
        }
    }

    @Test fun chatTextWithMenuOrForwardLabelsCannotExposeTheseActions() {
        val chat = snapshot(node(70, "input", editable = true), node(71, "send_btn", "发送"),
            node(80, text = "取消置顶"), node(81, text = "置顶"), node(82, text = "标为已读"),
            node(83, text = "分别发送给"), node(84, desc = "选择聊天"), node(85, desc = "最近转发"))
        assertEquals(QqPageEvidence.Page.CHAT, QqPageEvidence.page(chat))
        QqPageEvidence.Action.entries.forEach { assertTrue(it.name, QqPageEvidence.targets(chat, it).isEmpty()) }
    }

    @Test fun dynamicHomeAndActualMomentHomeDoNotBorrowTheEditorTitle() {
        val dynamic = snapshot(node(54, "ivTitleName", "动态"), node(91, "letsTextView", "空间动态", clickable = false))
        assertEquals(QqPageEvidence.Page.DYNAMIC_HOME, QqPageEvidence.page(dynamic))
        assertTrue(QqPageEvidence.isNonMessageHome(QqPageEvidence.chatNodes(dynamic), 1080, 2344))
        val coveredDynamic = QqPageEvidence.chatNodes(dynamic).map { it.copy(visible = false) }
        assertFalse(QqPageEvidence.isNonMessageHome(coveredDynamic, 1080, 2344))
        assertTrue(QqPageEvidence.isNonMessageHome(coveredDynamic, 1080, 2344, allowOccluded = true))
        assertEquals(91, QqPageEvidence.targets(dynamic, QqPageEvidence.Action.OPEN_MOMENT_HOME).single().node.number)
        val home = snapshot(node(11, "1e8"), node(13, "zng"), node(29, desc = "空友爱看", cls = "Button"))
        assertEquals(QqPageEvidence.Page.MOMENT_HOME, QqPageEvidence.page(home))
        assertTrue(QqPageEvidence.isNonMessageHome(QqPageEvidence.chatNodes(home), 1080, 2344))
        assertFalse(QqPageEvidence.isNonMessageHome(QqPageEvidence.chatNodes(
            snapshot(node(76, "aua", desc = "测试会话"), node(78, "aua", desc = "测试群"))), 1080, 2344))
        // This capture does not expose an editor entry; never substitute Settings.
        assertTrue(QqPageEvidence.targets(home, QqPageEvidence.Action.OPEN_MOMENT_EDITOR).isEmpty())
    }

    @Test fun feedTextObservationDoesNotAcceptAnEditorOrAnotherText() {
        val home = snapshot(
            node(11, "1e8", cls = "RecyclerView", clickable = false),
            node(13, "zng", cls = "ViewGroup", clickable = false),
            node(29, desc = "空友爱看", cls = "Button", clickable = false),
            node(58, "0_a", desc = "唯一测试说说", cls = "View", clickable = true)
        )
        assertTrue(QqPageEvidence.topFeedTextVisible(home, "唯一测试说说"))
        assertFalse(QqPageEvidence.topFeedTextVisible(home, "另一条文案"))
        val editor = editor().copy(nodes = editor().nodes.map {
            if (it.id.endsWith("/itv")) it.copy(text = "唯一测试说说") else it
        })
        assertFalse(QqPageEvidence.topFeedTextVisible(editor, "唯一测试说说"))
    }

    @Test fun feedTextObservationOnlyAcceptsTopCard() {
        val older = node(58, "0_a", desc = "唯一测试说说", cls = "View").copy(
            bounds = QqPageEvidence.Bounds(42, 1500, 1038, 1560)
        )
        val newer = node(59, "0_a", desc = "唯一测试说说", cls = "View").copy(
            bounds = QqPageEvidence.Bounds(42, 900, 1038, 960)
        )
        val home = snapshot(
            node(11, "1e8", cls = "RecyclerView", clickable = false),
            node(13, "zng", cls = "ViewGroup", clickable = false),
            node(29, desc = "空友爱看", cls = "Button", clickable = false), older, newer
        )
        assertTrue(QqPageEvidence.topFeedTextVisible(home, "唯一测试说说"))
        assertFalse(QqPageEvidence.topFeedTextVisible(home.copy(nodes = home.nodes.map {
            if (it.number == 59) it.copy(description = "别人的新动态") else it
        }), "唯一测试说说"))
    }

    @Test fun forwardToastAndVisibleTextAreOnlyObservations() {
        val toast = snapshot(node(1, text = "转发成功", cls = "TextView"))
        assertTrue(QqPageEvidence.hasForwardSuccessToast(toast))
        val chat = snapshot(node(70, "input", editable = true), node(71, "send_btn", "发送"),
            node(80, "mjn", text = "转发正文", cls = "TextView"))
        assertTrue(QqPageEvidence.latestOutgoingTextVisible(chat.copy(nodes = chat.nodes.map { if (it.number == 80) it.copy(bounds = QqPageEvidence.Bounds(620, 900, 1040, 960)) else it }), "转发正文", 1080))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(chat, "别的正文", 1080))
    }

    @Test fun textObservationRequiresNewestRightSideBubbleAndValidScreenWidth() {
        val oldOtherSide = node(80, "mjn", text = "转发正文", cls = "TextView").copy(
            bounds = QqPageEvidence.Bounds(20, 900, 420, 960)
        )
        val newRight = node(81, "mjn", text = "转发正文", cls = "TextView").copy(
            bounds = QqPageEvidence.Bounds(620, 1000, 1040, 1060)
        )
        val newerOther = node(82, "mjn", text = "别的消息", cls = "TextView").copy(
            bounds = QqPageEvidence.Bounds(20, 1100, 420, 1160)
        )
        val chatBase = listOf(node(70, "input", editable = true), node(71, "send_btn", "发送"))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(snapshot(*(chatBase + oldOtherSide).toTypedArray()), "转发正文", 1080))
        assertTrue(QqPageEvidence.latestOutgoingTextVisible(snapshot(*(chatBase + oldOtherSide + newRight).toTypedArray()), "转发正文", 1080))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(snapshot(*(chatBase + newRight).toTypedArray()), "转发正文", 0))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(snapshot(*(chatBase + newRight + newerOther).toTypedArray()), "转发正文", 1080))
    }

    @Test fun fileForwardConfirmationCannotBeReusedForText() {
        val file = snapshot(
            node(11, "kbs", "分别发送给", parent = 10),
            node(14, "u0i", parent = 10),
            node(18, "send_btn", "发送（2）", parent = 14, cls = "Button"),
            node(19, text = "修改文件名"),
            node(20, text = "111.99KB / 已发送")
        )
        assertEquals(QqPageEvidence.Page.FORWARD_CONFIRM, QqPageEvidence.page(file))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(file, "正文"))
    }

    @Test fun singleRecipientConfirmationChecksRecipientAndPreviewSeparately() {
        val confirm = snapshot(
            node(1, "kbs", "发送给"), node(2, "u0i", cls = "ViewGroup"),
            node(3, "send_btn", "发送", cls = "Button"), node(4, "f9d", "测试私聊"),
            node(5, "xro", cls = "FrameLayout"), node(6, text = "转发正文", parent = 5),
            node(7, "btb", "给好友留言", cls = "EditText", editable = true)
        )
        assertEquals(QqPageEvidence.Page.FORWARD_CONFIRM, QqPageEvidence.page(confirm))
        assertTrue(QqPageEvidence.forwardConfirmTargetMatches(confirm, "测试私聊"))
        assertFalse(QqPageEvidence.forwardConfirmTargetMatches(confirm, "测试私"))
        assertTrue(QqPageEvidence.forwardConfirmMatchesText(confirm, "转发正文"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(confirm, "测试私聊"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(confirm, "给好友留言"))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(confirm.copy(nodes = confirm.nodes.filter { it.number != 5 }), "转发正文"))
        val sticker = confirm.copy(nodes = confirm.nodes.filter { it.number != 6 } +
            node(8, "mkj", desc = "表情[动画表情]", cls = "ImageView", parent = 5))
        assertFalse(QqPageEvidence.forwardConfirmMatchesText(sticker, "表情[动画表情]"))
        assertFalse(QqPageEvidence.forwardConfirmTargetMatches(confirm.copy(nodes = confirm.nodes +
            node(9, "f9d", "另一个私聊")), "测试私聊"))
        val multiple = confirm.copy(nodes = confirm.nodes.map { if (it.number == 1) it.copy(text = "分别发送给") else it })
        assertFalse(QqPageEvidence.forwardConfirmTargetMatches(multiple, "测试私聊"))
    }

    @Test fun groupCountSuffixIsNotANamePrefixMatch() {
        val targets = forwardTargets(node(60, desc = "测试群，12人，当前聊天", cls = "Button"),
            node(61, desc = "测试群，同名其他群，3人", cls = "Button"))
        assertEquals(60, QqPageEvidence.targets(targets, QqPageEvidence.Action.FORWARD_TARGET, "测试群").single().node.number)
    }

    @Test fun stickerForwardMenuDoesNotRequireCopyButRequiresRealSiblingActions() {
        val menu = snapshot(*listOf("存表情", "转发", "相关表情", "删除", "多选").mapIndexed { i, label ->
            node(i + 1, text = label, desc = label, parent = 10)
        }.toTypedArray())
        assertEquals(QqPageEvidence.Page.MESSAGE_ACTION_MENU, QqPageEvidence.page(menu))
        assertEquals("转发", QqPageEvidence.targets(menu, QqPageEvidence.Action.FORWARD_FROM_MENU).single().node.text)
        assertEquals(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.page(menu.copy(nodes = menu.nodes.filter { it.text != "删除" })))
    }

    @Test fun chatTitleOrUnsentDraftDoesNotVerifyForwardedContent() {
        val chat = snapshot(node(1, "input", "尚未发送", cls = "EditText", editable = true),
            node(2, "send_btn", "发送", cls = "Button"), node(3, "3kc", "测试会话"),
            node(4, "mjn", "另一个群名").copy(bounds = QqPageEvidence.Bounds(20, 140, 420, 200)))
        assertTrue(QqPageEvidence.chatTitleMatches(chat, "测试会话"))
        assertFalse(QqPageEvidence.chatTitleMatches(chat, "另一个群名"))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(chat, "测试会话", 1080))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(chat, "尚未发送", 1080))
        assertFalse(QqPageEvidence.latestOutgoingTextVisible(chat, "另一个群名", 1080))
    }

    @Test fun momentEditorEntryMustBeTheCapturedClickableContainerWithItsOwnPlaceholder() {
        val base = listOf(node(11, "1e8"), node(13, "zng"), node(29, desc = "空友爱看", cls = "Button"))
        val container = node(78, "0rh", cls = "ViewGroup")
        val label = node(110, "0rj", text = "分享新鲜事...", parent = 78, clickable = false)
        val page = QqPageEvidence.Snapshot(base + container + label, "com.tencent.mobileqq")
        val target = QqPageEvidence.targets(page, QqPageEvidence.Action.OPEN_MOMENT_EDITOR).single()
        assertEquals(78, target.node.number)
        assertEquals(QqPageEvidence.Activation.ACCESSIBILITY_CLICK, target.activation)
        assertTrue(QqPageEvidence.targets(page.copy(nodes = base + container + label.copy(parent = 999)), QqPageEvidence.Action.OPEN_MOMENT_EDITOR).isEmpty())
        assertTrue(QqPageEvidence.targets(page.copy(nodes = base + container.copy(clickable = false) + label), QqPageEvidence.Action.OPEN_MOMENT_EDITOR).isEmpty())
    }

    @Test fun hiddenEmptyBoundsAndForeignPackagesDoNotBecomeTargets() {
        val publish = node(2, "ivTitleBtnRightText", "发表")
        for (bad in listOf(publish.copy(visible = false), publish.copy(bounds = QqPageEvidence.Bounds(10, 10, 10, 20)),
                publish.copy(bounds = QqPageEvidence.Bounds(10, 20, 30, 10)), publish.copy(bounds = null))) {
            val page = snapshot(node(1, "itv", editable = true), bad)
            assertEquals(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.page(page))
            assertTrue(QqPageEvidence.targets(page, QqPageEvidence.Action.PUBLISH_MOMENT).isEmpty())
        }
        for (pkg in listOf("", "com.other.app", "com.tencent.mobileqqi")) {
            val wrongPackage = editor().copy(packageName = pkg)
            assertEquals(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.page(wrongPackage))
            assertTrue(QqPageEvidence.targets(wrongPackage, QqPageEvidence.Action.PUBLISH_MOMENT).isEmpty())
        }
        val foreignId = snapshot(node(1, "other.package:id/itv", editable = true), publish)
        assertEquals(QqPageEvidence.Page.UNKNOWN, QqPageEvidence.page(foreignId))
    }

    @Test fun escapedFieldsRoundTripWithoutConvertingLiteralSlashSequences() {
        val original = "字面量\\n与换行\n引号\" desc=\" 和路径D:\\new\\test、制表符\t"
        val report = "\uFEFFQQ 节点快照 时间=1 包名=com.tencent.mobileqq\r\n" +
            "采集环境 设备=测试 Android=16 QQ版本=9.3.70.41925\r\n" +
            "#1 p=0 d=1 [EditText] id=com.tencent.mobileqq:id/itv text=\"${NodeProbePolicy.field(original)}\" desc=\"\" " +
            "visible=true editable=true clickable=true scrollable=false selected=false b=[42,281][1038,684] actions=1:\r\n" +
            "#2 p=0 d=1 [TextView] id=com.tencent.mobileqq:id/ivTitleBtnRightText text=\"发表\" desc=\"\" " +
            "visible=true editable=false clickable=true scrollable=false selected=false b=[903,147][1059,223] actions=1:\r\n"
        val parsed = QqPageEvidence.parse(report)
        assertEquals("com.tencent.mobileqq", parsed.packageName)
        assertEquals(original, parsed.nodes.first().text)
        assertEquals(QqPageEvidence.Page.MOMENT_EDITOR, QqPageEvidence.page(parsed))
        assertTrue(QqPageEvidence.summary(report).contains("PUBLISH_MOMENT"))
    }

    @Test fun malformedCoordinatesAreIgnoredWithoutCrashingTheProbe() {
        val report = "QQ 节点快照 时间=1 包名=com.tencent.mobileqq\n" +
            "#1 p=0 d=1 [TextView] id= text=\"发表\" desc=\"\" visible=true editable=false clickable=true " +
            "scrollable=false selected=false b=[0,0][9999999999999999999999,20] actions=1:\n"
        assertTrue(QqPageEvidence.parse(report).nodes.isEmpty())
        assertTrue(QqPageEvidence.summary(report).contains("页面=UNKNOWN"))
    }
}
