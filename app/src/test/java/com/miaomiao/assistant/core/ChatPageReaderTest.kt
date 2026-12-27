package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPageReaderTest {
    @Test fun loggedLevelTitleIsMetadataAndCannotReplaceItsImageOrPreviousText() {
        val old = body("旧正文", visible = true).copy(resourceId = "com.tencent.mobileqq:id/mjn")
        val badge = body("LV10 聚变质子", visible = true).copy(bounds = ChatPageReader.Bounds(155, 1200, 350, 1241))
        val image = body(desc = "图片", visible = true).copy(bounds = ChatPageReader.Bounds(156, 1263, 794, 1700),
            resourceId = "com.tencent.mobileqq:id/mkj")
        val nodes = listOf(header("群", visible = true), input(visible = true), old, badge)
        val withoutImage = read(nodes)
        assertEquals(1, withoutImage.filteredBadges)
        assertTrue(MessageDescriptionParser.isAutomaticReceipt(withoutImage.latestText))
        assertNull(IncomingTextSelector.select(null, "旧正文", withoutImage.latestText, "旧预览"))
        assertFalse(withoutImage.allTexts.any { it.contains("聚变质子") })
        val withImage = read(nodes + image)
        assertEquals("[图片]", withImage.latestText)
        assertFalse(withImage.bubbles.any { it.text.contains("聚变质子") })
    }

    @Test fun authoredLevelTextAndLevelQuestionsRemainMessages() {
        for (text in listOf("LV10 聚变质子", "LV100 怎么升", "会员铭牌")) {
            val authored = body(text, visible = true).copy(resourceId = "com.tencent.mobileqq:id/mjn")
            val page = read(listOf(header("群", visible = true), input(visible = true), authored))
            assertEquals(text, page.latestText)
            assertEquals(text, page.bubbles.single().text)
            assertEquals(0, page.filteredBadges)
        }
    }

    @Test fun membershipBadgeLabelCannotReplaceAnImageMessage() {
        val image = body(desc = "会员铭牌", visible = true).copy(bounds = ChatPageReader.Bounds(156, 1263, 794, 1700),
            resourceId = "com.tencent.mobileqq:id/mkj")
        for (id in listOf("com.tencent.mobileqq:id/mkj", "com.tencent.mobileqq:id/mjn")) {
            val older = body("旧问题", visible = true).copy(resourceId = "com.tencent.mobileqq:id/mjn")
            val page = read(listOf(header("群", visible = true), input(visible = true), older, image.copy(resourceId = id)))
            assertEquals(1, page.filteredBadges)
            assertTrue(MessageDescriptionParser.isAutomaticReceipt(page.latestText))
            assertEquals(listOf("旧问题"), page.allTexts)
            assertNull(IncomingTextSelector.select(null, "旧问题", page.latestText, "旧预览"))
        }
    }

    @Test fun recordCardTitleNeverRevivesOlderBodyButAuthoredSameTextIsAllowed() {
        val old = body("之前正文", visible = true).copy(resourceId = "com.tencent.mobileqq:id/mjn")
        val card = body("聊天记录", visible = true).copy(bounds = ChatPageReader.Bounds(135, 1400, 700, 1600))
        val nodes = listOf(header("群", visible = true), input(visible = true), old, card)
        val page = read(nodes)
        assertTrue(MessageDescriptionParser.isAutomaticReceipt(page.latestText))
        assertNull(IncomingTextSelector.select(null, "之前正文", page.latestText, null))
        assertEquals("聊天记录", read(nodes.dropLast(1) + card.copy(resourceId = "com.tencent.mobileqq:id/mjn")).latestText)
    }
    @Test fun ownRightSideMediaCannotBecomeIncomingOrReviveEarlierText() {
        val own = ChatPageReader.Node(ChatPageReader.Bounds(650, 1400, 1000, 1700), description = "图片",
            resourceId = "com.tencent.mobileqq:id/mjn")
        val page = read(listOf(header("好友", visible = true), input(visible = true),
            body("旧来信", visible = true), own))
        assertTrue(MessageDescriptionParser.isAutomaticReceipt(page.latestText))
        assertNull(IncomingTextSelector.select(null, "旧来信", page.latestText, null))
        assertFalse(page.bubbles.any { it.text == "[图片]" })
    }
    @Test fun confirmedMessageListExcludesChromeEvenWhenAboveInput() {
        val nodes = listOf(header("群", visible = true), input(visible = true),
            ChatPageReader.Node(ChatPageReader.Bounds(0, 250, 1080, 1990), className = "android.widget.ListView", leaf = false),
            body("真的正文", visible = true).copy(resourceId = "com.tencent.mobileqq:id/mjn", parentIndex = 2),
            body("一起听歌", visible = true).copy(bounds = ChatPageReader.Bounds(20, 1800, 700, 1900)),
            body("超时空辉夜姬频...", visible = true).copy(bounds = ChatPageReader.Bounds(20, 1900, 700, 1980)))
        val page = read(nodes)
        assertEquals(listOf("真的正文"), page.allTexts)
        assertEquals("真的正文", page.latestText)
    }

    @Test fun untrustedChromeRetainsRejectionPositionWithoutSilencingRealSameNamedText() {
        for (label in listOf("相册", "一起听歌", "哔哩哔哩", "超时空辉夜姬频...")) {
            val nodes = listOf(header("群", visible = true), input(visible = true),
                ChatPageReader.Node(ChatPageReader.Bounds(0, 250, 1080, 1980), leaf = false),
                body("旧正文", visible = true).copy(parentIndex = 2, resourceId = "com.tencent.mobileqq:id/mjn"),
                body(label, visible = true).copy(parentIndex = 2, bounds = ChatPageReader.Bounds(20, 1800, 700, 1900)))
            val rejected = read(nodes)
            assertTrue(label, rejected.latestText.startsWith(MessageDescriptionParser.NON_MESSAGE_PREFIX))
            assertNull(IncomingTextSelector.select(null, "旧正文", rejected.latestText, "旧预览"))
            val real = read(nodes.dropLast(1) + nodes.last().copy(resourceId = "com.tencent.mobileqq:id/mjn"))
            assertEquals(label, real.latestText)
            assertEquals(label, real.bubbles.last().text)
        }
    }

    @Test fun mediaOnlyListStillHasViewportAndKeepsLatestMediaPosition() {
        val nodes = listOf(header("群", visible = true), input(visible = true),
            ChatPageReader.Node(ChatPageReader.Bounds(0, 250, 1080, 1990), className = "android.widget.ListView", leaf = false),
            ChatPageReader.Node(ChatPageReader.Bounds(0, 1000, 1000, 1500), parentIndex = 2, leaf = false),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 1050, 100, 1150), description = "甲的头像", parentIndex = 3),
            ChatPageReader.Node(ChatPageReader.Bounds(135, 1200, 700, 1450), description = "动画表情", parentIndex = 3),
            body("一起听歌", visible = true).copy(bounds = ChatPageReader.Bounds(20, 1800, 700, 1900)))
        val page = read(nodes)
        assertNotNull(ChatPageReader.messageViewport(nodes, 1080, 2344))
        assertEquals("[动画表情]", page.latestText)
        assertEquals("甲", page.bubbles.single().sender)
        assertEquals("[动画表情]", IncomingTextSelector.select(null, "旧消息", page.latestText, "旧预览")?.text)
        assertFalse(AiGroupParticipation.decide(page.latestText, true, true).allowed)
    }
    @Test fun commaNicknameWinsOverOnlineNetworkStatusFromLatestLog() {
        val title = "昵称，后半句"
        val status = header("在线 - 5G").copy(bounds = ChatPageReader.Bounds(168, 214, 500, 233), resourceId = "com.tencent.mobileqq:id/title_status")
        val page = read(listOf(header(title), status, body("你好"), input()))
        assertEquals(title, page.title)
        assertTrue(MessageDescriptionParser.isReliableChatTitle(title))
        assertFalse(MessageDescriptionParser.isReliableChatTitle("群名, ,1条未读,你好"))
        assertFalse(MessageDescriptionParser.isReliableChatTitle("在线 - 5G"))
    }

    @Test fun systemCardAndItsIconAreNotConversationContentAndCannotExposeOldTextAsNew() {
        val cardText = "你们连续聊天7天，获得畅聊之火icon"
        val card = body(cardText).copy(bounds = ChatPageReader.Bounds(40, 1000, 1000, 1200), leaf = false)
        val icon = body("icon").copy(bounds = ChatPageReader.Bounds(700, 1100, 780, 1180))
        val nodes = listOf(header("阿宁"), body("早先已经回复过的消息"), card, icon, input())
        val page = read(nodes)
        assertEquals(cardText, page.latestText) // 保留位置证据给选择器拒绝，不能回退旧气泡。
        assertEquals(listOf("早先已经回复过的消息"), page.allTexts)
        assertFalse(page.bubbles.any { it.text == cardText || it.text == "icon" })
        assertNull(IncomingTextSelector.select(null,
            UnreadMessageSelector.latestIncoming(page.bubbles, 1080, 2344), page.latestText, cardText))
        // QQ 同时在父/子节点暴露同一张卡片时，也不能互相过滤后留下旧气泡。
        val duplicate = card.copy(leaf = true)
        assertEquals(cardText, read(nodes + duplicate).latestText)

        val newer = body("现在有真正的新来信").copy(bounds = ChatPageReader.Bounds(40, 1300, 700, 1400))
        val fresh = read(nodes + newer)
        assertEquals("现在有真正的新来信", fresh.latestText)
        assertEquals("现在有真正的新来信", IncomingTextSelector.select(null,
            UnreadMessageSelector.latestIncoming(fresh.bubbles, 1080, 2344), fresh.latestText, cardText)?.text)
    }


    @Test fun restoresUniformNegativeScreenWidthOffset() {
        val nodes = listOf(
            ChatPageReader.Node(ChatPageReader.Bounds(-1080, 100, -990, 160), text = "阿宁"),
            ChatPageReader.Node(ChatPageReader.Bounds(-1040, 400, -700, 460), text = "你好")
        )
        val normalized = ChatPageReader.normalizeForWindow(nodes, 1080)
        assertEquals(0, normalized[0].bounds.left)
        assertEquals(90, normalized[0].bounds.right)
        assertEquals("阿宁", normalized[0].text)
    }
    private val overlay = ChatPageReader.Environment(true, true, true)
    private fun header(text: String = "", desc: String = "", visible: Boolean = false) =
        ChatPageReader.Node(ChatPageReader.Bounds(168, 158, 718, 211), text, desc, visible)
    private fun body(text: String = "", desc: String = "", visible: Boolean = false, leaf: Boolean = true) =
        ChatPageReader.Node(ChatPageReader.Bounds(40, 800, 600, 900), text, desc, visible, leaf = leaf)
    private fun input(visible: Boolean = false) =
        ChatPageReader.Node(ChatPageReader.Bounds(30, 2000, 800, 2130),
            "草稿: 不应参与类型判断", visible = visible, editable = true)
    private fun back(visible: Boolean = false) = ChatPageReader.Node(
        ChatPageReader.Bounds(26, 154, 88, 216), description = "返回消息未读10", visible = visible,
        resourceId = "com.tencent.mobileqq:id/ivTitleBtnLeft", clickable = true)
    private fun read(nodes: List<ChatPageReader.Node>, env: ChatPageReader.Environment = overlay) =
        ChatPageReader.read(nodes, 1080, 2344, env)!!
    private fun classify(page: ChatPageReader.Result, name: String = page.title) =
        ChatTypeClassifier.classify(page.typeNodes, 2344, page.inputBarTop, name)

    @Test fun invisibleGroupHeadersFrom170003LogRemainGroupsInPrivateMode() {
        for (count in listOf(1818, 998, 314)) {
            val name = "灵魂沼地 · 空洞骑士&丝之歌"
            val page = read(listOf(back(), header(name),
                ChatPageReader.Node(ChatPageReader.Bounds(718, 156, 829, 214), "($count)", "$count", false),
                ChatPageReader.Node(ChatPageReader.Bounds(977, 154, 1039, 216), description = "聊天设置", visible = false),
                ChatPageReader.Node(ChatPageReader.Bounds(911, 164, 953, 206), description = "听筒模式", visible = false),
                body("喵喵你好"), input()))
            assertTrue(page.usedOverlayBounds)
            assertEquals(name, page.title)
            assertEquals("喵喵你好", page.latestText)
            assertEquals(listOf("喵喵你好"), page.allTexts)
            assertEquals(1, page.bubbles.size)
            val type = classify(page)
            assertEquals(true, type.isGroup)
            assertEquals("members:$count:v3", type.evidence)
            assertNotNull(ReplyScopePolicy.scopeVerdict("private", type.isGroup, name, emptyList()))
        }
    }

    @Test fun invisiblePrivateTitleStatusAndDescriptionBodyAreReadTogether() {
        val nodes = listOf(back(), header(desc = "阿宁"), header(desc = "手机在线"),
            body(desc = "阿宁, 16:55, 在干嘛, 已读", leaf = false), input())
        val page = read(nodes)
        assertEquals("阿宁", page.title)
        assertEquals("在干嘛", page.latestText)
        assertEquals(listOf("在干嘛"), page.allTexts)
        assertTrue(page.usedOverlayBounds)
        val type = classify(page)
        assertEquals(false, type.isGroup)
        assertEquals("page:private:status:v3", type.evidence)
        assertNull(ReplyScopePolicy.scopeVerdict("private", type.isGroup, page.title, emptyList()))
        // The same fresh scan is used by the send guard after filling the draft.
        assertEquals(page.title, read(nodes).title)
        assertEquals(false, classify(read(nodes)).isGroup)
    }

    @Test fun recoveringBodyDoesNotManufacturePrivateEvidence() {
        val page = read(listOf(header("阿宁"), body("在干嘛"), input()))
        assertEquals("阿宁", page.title)
        assertEquals("在干嘛", page.latestText)
        assertNull(classify(page).isGroup)
        assertNotNull(ReplyScopePolicy.scopeVerdict("private", classify(page).isGroup, page.title, emptyList()))
    }

    @Test fun invisiblePageRequiresAllThreeVerifiedEnvironmentConditions() {
        val nodes = listOf(header("阿宁"), header("手机在线"), body("在干嘛"), input())
        for (env in listOf(ChatPageReader.Environment(), overlay.copy(ownOverlayAttached = false),
            overlay.copy(qqForeground = false), overlay.copy(qqRoot = false))) {
            val page = read(nodes, env)
            assertFalse(page.usedOverlayBounds)
            assertEquals("", page.title)
            assertTrue(page.allTexts.isEmpty())
            assertNull(classify(page, "阿宁").isGroup)
        }
    }

    @Test fun hiddenLabelsWithValidBoundsStayHiddenOnMixedVisibilityPages() {
        val page = read(listOf(header("阿宁", visible = true), header("手机在线", visible = true),
            header("(1818)"), body("甲: 喵喵", visible = true), body("乙: 隐藏消息"), input()))
        assertFalse(page.usedOverlayBounds)
        assertEquals(listOf("甲: 喵喵"), page.allTexts)
        assertEquals(false, classify(page).isGroup)
    }

    @Test fun visibleInputPreventsRescuingHiddenPageContent() {
        val page = read(listOf(header("阿宁"), header("手机在线"), body("喵喵"), input(visible = true)))
        assertFalse(page.usedOverlayBounds)
        assertTrue(page.allTexts.isEmpty())
        assertNull(classify(page).isGroup)
    }

    @Test fun zeroOffscreenAndFullScreenContainerLabelsNeverBecomeEvidence() {
        val invalidBounds = listOf(
            ChatPageReader.Bounds(0, 0, 0, 0), ChatPageReader.Bounds(-100, 70, -10, 160),
            ChatPageReader.Bounds(1200, 70, 1300, 160), ChatPageReader.Bounds(0, -100, 500, -10),
            ChatPageReader.Bounds(0, 0, 1080, 2344))
        for (visible in listOf(false, true)) {
            val nodes = invalidBounds.map { ChatPageReader.Node(it, "群成员", "1818人", visible) }
            val page = read(nodes + listOf(header("阿宁"), body("在干嘛"), input()))
            assertEquals("阿宁", page.title)
            assertEquals(listOf("在干嘛"), page.allTexts)
            assertNull(classify(page).isGroup)
        }
    }

    @Test fun inputDraftsAndLabelsCrossingInputBoundaryDoNotBecomeMessagesOrSenders() {
        val page = read(listOf(header("阿宁"), header("手机在线"), body("甲: 喵喵"), input(),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 1950, 800, 2050), "乙: 跨输入栏", visible = false),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 2130, 800, 2200), "丙: 输入栏按钮", visible = false)))
        assertEquals(listOf("甲: 喵喵"), page.allTexts)
        assertEquals(false, classify(page).isGroup)
    }

    @Test fun normalVisiblePageReadsWithoutOverlayAndIgnoresProfileCard() {
        val page = read(listOf(back(visible = true), header("聊", visible = true), header("手机在线", visible = true),
            header("聊天设置", visible = true), body("你好", visible = true),
            header(desc = "听筒模式", visible = true),
            body(desc = "聊的资料卡", visible = true), input(visible = true)), ChatPageReader.Environment())
        assertFalse(page.usedOverlayBounds)
        assertEquals("聊", page.title)
        assertEquals("你好", page.latestText)
        assertEquals(false, classify(page).isGroup)
    }

    @Test fun backDescriptionWithoutKnownResourceIdStillCannotBecomeChatTitle() {
        val page = read(listOf(back().copy(resourceId = ""), header("阿宁"),
            header("手机在线"), body("喵喵"), input()))
        assertEquals("阿宁", page.title)
        assertEquals(false, classify(page).isGroup)
    }

    @Test fun missingZeroOrTopSearchInputCannotEnableChatReading() {
        val content = listOf(header("阿宁"), header("手机在线"), body("在干嘛"))
        assertNull(ChatPageReader.read(content, 1080, 2344, overlay))
        assertNull(ChatPageReader.read(content + input().copy(bounds = ChatPageReader.Bounds(0, 0, 0, 0)), 1080, 2344, overlay))
        assertNull(ChatPageReader.read(content + input().copy(bounds = ChatPageReader.Bounds(0, 70, 1080, 160)), 1080, 2344, overlay))
    }

    @Test fun senderPrefixedBubblesRemainReadableWithoutProvingGroupType() {
        val page = read(listOf(header("群"), body("甲: 喵喵"),
            body("乙: 你好").copy(bounds = ChatPageReader.Bounds(40, 1000, 600, 1100)), input()))
        assertNull(classify(page).isGroup)
        assertEquals("乙: 你好", page.latestText)
    }

    @Test fun clippedTop33PixelRowFromLogIsNotAnActionableConversation() {
        assertFalse(RowAnalyzer.hasUsableClickArea(0, 0, 1080, 33, 1080, 2344, 144))
        assertFalse(RowAnalyzer.hasUsableClickArea(0, -20, 1080, 200, 1080, 2344, 144))
        assertFalse(RowAnalyzer.hasUsableClickArea(0, 2250, 1080, 2450, 1080, 2344, 144))
        assertTrue(RowAnalyzer.hasUsableClickArea(0, 300, 1080, 510, 1080, 2344, 144))
    }
}
