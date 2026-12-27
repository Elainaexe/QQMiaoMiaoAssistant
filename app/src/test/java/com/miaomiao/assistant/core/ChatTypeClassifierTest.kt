package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatTypeClassifierTest {
    private fun header(text: String = "", desc: String = "") =
        ChatTypeClassifier.Node(text, desc, 70, 160)

    private fun body(text: String) = ChatTypeClassifier.Node(text, top = 700, bottom = 850)

    private fun classify(
        nodes: List<ChatTypeClassifier.Node>, name: String = "阿宁",
        manual: Boolean? = null, remembered: Boolean? = null, preview: String = ""
    ) = ChatTypeClassifier.classify(nodes, 2400, 1900, name, manual, remembered, preview)

    @Test fun absentGroupEvidenceDoesNotProvePrivateChat() {
        assertNull(classify(listOf(header("阿宁"), body("喵喵"))).isGroup)
        assertNull(classify(emptyList()).isGroup)
    }

    @Test fun memberCountInRawDescriptionIsRecognizedBeforeMessageFiltering() {
        val result = classify(listOf(header(desc = "群成员, 288人")), "测试会话")
        assertEquals(true, result.isGroup)
        assertEquals("members:288:v3", result.evidence)
        assertEquals(true, classify(listOf(header(desc = "302人")), "聊").isGroup)
    }

    @Test fun memberCountsFromRecentLogsAreGroupEvidence() {
        for (count in listOf(88, 302, 478, 1999)) {
            assertEquals(true, classify(listOf(header("（${count}人）"))).isGroup)
        }
    }

    @Test fun combinedTitleMustMatchActualConversation() {
        assertEquals(true, classify(listOf(header("聊(302)")), "聊").isGroup)
        assertEquals(true, classify(listOf(header("测试会话（88人）")), "测试会话").isGroup)
        assertNull(classify(listOf(header("另一个会话(302)")), "阿宁").isGroup)
        assertEquals("聊", ChatTypeClassifier.headerChatName("聊(302)"))
        assertEquals("名字(0)", ChatTypeClassifier.headerChatName("名字(0)"))
    }

    @Test fun headerTypeLabelsCannotOutrankOneCharacterConversationTitle() {
        for (label in listOf("在线", "离线", "手机在线", "电脑在线", "手机QQ在线", "私聊",
            "群公告", "群成员", "群设置", "群聊", "群相册", "群管理")) {
            assertEquals(label, "", ChatTypeClassifier.headerChatName(label))
        }
        assertEquals("聊", ChatTypeClassifier.headerChatName("聊"))
        assertEquals("聊", ChatTypeClassifier.headerChatName("聊(302)"))
    }

    @Test fun hiddenNodesContainersAndBodyDoNotBecomeHeaderEvidence() {
        val nodes = listOf(
            ChatTypeClassifier.Node(description = "群成员,288人", top = 0, bottom = 2400),
            ChatTypeClassifier.Node(text = "群公告", top = 70, bottom = 160, visible = false),
            body("288人"), body("在线")
        )
        assertNull(classify(nodes).isGroup)
    }

    @Test fun distinctSenderPrefixesRemainWeakEvidence() {
        val result = classify(listOf(body("甲: 喵喵你好"), body("乙：好久不见")))
        assertNull(result.isGroup)
        assertNull(result.evidence)
        assertEquals("甲", ChatTypeClassifier.senderName("甲: 完整的消息正文"))
        assertEquals("A B", ChatTypeClassifier.senderName("A B：消息正文"))
    }

    @Test fun repeatedSingleSenderRemainsUnknown() {
        assertNull(classify(listOf(body("甲: 第一句"), body("甲: 第二句"))).isGroup)
        assertEquals(false, classify(listOf(body("甲: 第一句")), remembered = false).isGroup)
        assertEquals(false, classify(listOf(body("普通消息")), remembered = false, preview = "甲: 第一句").isGroup)
    }

    @Test fun forwardedPrivateTranscriptCannotOverrideVerifiedType() {
        val transcript = listOf(header("阿宁"), body("甲: 在干嘛\n乙: 在吃饭"), body("发出[聊天记录]"))
        assertNull(classify(transcript).isGroup)
        assertEquals(false, classify(transcript, remembered = false).isGroup)
        assertEquals(false, classify(transcript + header("在线"), remembered = true).isGroup)
        assertEquals(true, classify(transcript, remembered = true).isGroup)
        assertEquals(true, classify(transcript + header("288人"), remembered = false).isGroup)
    }

    @Test fun timestampsAndUrlsAreNotSenderNames() {
        assertNull(ChatTypeClassifier.senderName("12:34"))
        assertNull(ChatTypeClassifier.senderName("https://example.com"))
        assertNull(classify(listOf(body("12:34"), body("https://example.com"))).isGroup)
    }

    @Test fun hiddenSenderAndInputDraftDoNotCountAsSecondSender() {
        val nodes = listOf(body("甲: 喵喵"),
            ChatTypeClassifier.Node("乙: 消息", top = 800, bottom = 900, visible = false),
            ChatTypeClassifier.Node("丙: 草稿", top = 2000, bottom = 2100))
        assertNull(classify(nodes).isGroup)
    }

    @Test fun concretePrivateStatusRepairsRememberedGroup() {
        val result = classify(listOf(header("阿宁"), header(desc = "手机在线")), remembered = true)
        assertEquals(false, result.isGroup)
        assertEquals("page:private:status:v3", result.evidence)
    }

    @Test fun networkStatusIsPrivateEvidenceOnlyInHeaderAndCannotBecomeTheChatTitle() {
        for (status in listOf("在线-5G", "在线 - Wi-Fi", "手机在线－4G")) {
            val result = classify(listOf(header("阿宁"), header(desc = status)), remembered = true)
            assertEquals(status, false, result.isGroup)
            assertEquals("page:private:status:v3", result.evidence)
            assertEquals("", ChatTypeClassifier.headerChatName(status))
            assertNull(classify(listOf(body(status))).isGroup)
            assertNull(classify(listOf(header(status)), name = status).isGroup)
        }
        for (text in listOf("Wi-Fi", "5G", "充电中", "我在线-5G打游戏", "在线-5G测试群"))
            assertNull(classify(listOf(header(text))).isGroup)
        assertEquals(true, classify(listOf(header("在线-5G"), header("288人"))).isGroup)
    }

    @Test fun actualGroupEvidenceOverridesPrivateStatusAndPrivateMemory() {
        assertEquals(true, classify(listOf(header("288人"), header("在线")), remembered = false).isGroup)
        assertEquals(true, classify(listOf(header("群公告")), remembered = false).isGroup)
        assertEquals(false, classify(listOf(header("在线"), body("甲: 喵"), body("乙: 喵"))).isGroup)
    }

    @Test fun contactNamedLikeStatusOrGroupEntryDoesNotSupplyTypeEvidence() {
        assertNull(classify(listOf(header("在线")), name = "在线").isGroup)
        assertNull(classify(listOf(header("群公告")), name = "群公告").isGroup)
    }

    @Test fun validMemoryCanBeUsedButIsNotNewPageEvidence() {
        val result = classify(listOf(header("阿宁")), remembered = false)
        assertEquals(false, result.isGroup)
        assertNull(result.evidence)
        assertEquals(true, classify(emptyList(), remembered = true).isGroup)
    }

    @Test fun explicitManualClassificationTakesPrecedence() {
        assertEquals(false, classify(listOf(header("288人")), manual = false).isGroup)
        assertEquals(true, classify(listOf(header("在线")), manual = true).isGroup)
        assertEquals("user", classify(emptyList(), manual = false).evidence)
    }
}
