package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class GroupNicknameRegressionTest {
    private val prefix = "com.tencent.mobileqq:id/"
    private fun page(name: String, text: String, bodyId: String = "mjn",
                     avatarText: Boolean = false, wrappedLabel: Boolean = false,
                     profile: Boolean = false): List<ChatPageReader.Node> {
        val nodes = mutableListOf(
            ChatPageReader.Node(ChatPageReader.Bounds(140, 140, 700, 200), text = "测试群"),
            ChatPageReader.Node(ChatPageReader.Bounds(0, 250, 1080, 1990), leaf = false,
                className = "android.widget.ListView"),
            ChatPageReader.Node(ChatPageReader.Bounds(20, 2000, 900, 2120), editable = true))
        for (i in 0..2) {
            val top = 300 + i * 500
            val row = nodes.size
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(0, top, 1080, top + 450), leaf = false, parentIndex = 1)
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(20, top + 10, 110, top + 100),
                text = if (avatarText) name else "", description = name + if (profile) "的资料卡" else "的头像",
                parentIndex = row)
            val label = nodes.size
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(140, top + 10, 450, top + 60),
                text = if (wrappedLabel) "" else name, leaf = !wrappedLabel,
                resourceId = prefix + "mjq", parentIndex = row)
            if (wrappedLabel) nodes += ChatPageReader.Node(ChatPageReader.Bounds(140, top + 10, 450, top + 60),
                text = name, parentIndex = label)
            nodes += ChatPageReader.Node(ChatPageReader.Bounds(140, top + 80, 700, top + 400),
                text = if (bodyId == "mjn") text else "", description = if (bodyId == "mjn") "" else "图片",
                resourceId = prefix + bodyId, parentIndex = row)
        }
        return nodes
    }
    private fun read(nodes: List<ChatPageReader.Node>) = ChatPageReader.read(nodes, 1080, 2344)!!

    @Test fun avatarsWithTextAndNicknameChildrenNeverEnterTheIncomingStream() {
        for (profile in listOf(false, true)) {
            val result = read(page("冷漠", "", "mkj", avatarText = true, wrappedLabel = true, profile = profile))
            assertEquals(listOf("[图片]", "[图片]", "[图片]"), result.bubbles.map { it.text })
            assertEquals("[图片]", result.latestText)
            assertFalse(result.allTexts.contains("冷漠"))
            assertTrue(result.bubbles.all { it.sender == "冷漠" })
            val samples = GroupConversationSamples()
            samples.observe("群", result.bubbles, 1080, 2344, 1000, 9)
            assertNull(samples.formationCandidate("群", 1000))
        }
    }

    @Test fun unknownNicknameLabelUsesConfirmedRowSpeakerInsteadOfBecomingABody() {
        val nodes = page("被窝一级保护废物", "", "mkj").map {
            if (it.resourceId == prefix + "mjq") it.copy(resourceId = prefix + "renamed_label") else it
        }
        val result = read(nodes)
        assertEquals(3, result.bubbles.size)
        assertTrue(result.bubbles.all { it.text == "[图片]" })
    }

    @Test fun provenAuthoredBodyKeepsNamesAndProfileWordsIntact() {
        for (text in listOf("冷漠", "冷漠的头像", "冷漠今天来吗")) {
            val result = read(page("冷漠", text, avatarText = true, wrappedLabel = true))
            assertEquals(text, result.latestText)
            assertEquals(listOf(text, text, text), result.bubbles.map { it.text })
        }
    }

    @Test fun repeatedKnownMemberNamesAreNeverCopiedAsAFormation() {
        for (name in listOf("冷漠", "被窝一级保护废物")) {
            val samples = GroupConversationSamples()
            val turns = listOf("甲", "乙", "甲").mapIndexed { i, sender ->
                UnreadMessageSelector.Bubble(name, 400 + i * 200, 140, 700, sender)
            } + UnreadMessageSelector.Bubble("没事", 1100, 140, 700, name)
            samples.observe("群", turns, 1080, 2344, 1000, 4)
            assertNull(samples.formation("群", name, 1000))
            assertNull(samples.formationCandidate("群", 1000))
            assertTrue(samples.recent("群", 1000).any { it.text == name })
        }
    }

    @Test fun nicknameEvidenceIsLocalToTheChatAndExpiresWithItsContext() {
        val samples = GroupConversationSamples()
        val copies = listOf("甲", "乙", "甲").mapIndexed { i, sender ->
            UnreadMessageSelector.Bubble("冷漠", 400 + i * 200, 140, 700, sender)
        }
        samples.observe("另一群", listOf(UnreadMessageSelector.Bubble("你好", 400, 140, 700, "冷漠")), 1080, 2344, 1000, 1)
        samples.observe("群", copies, 1080, 2344, 1000, 3)
        assertEquals("冷漠", samples.formationCandidate("群", 1000))
        samples.observe("群", copies + UnreadMessageSelector.Bubble("你好", 1200, 140, 700, "冷漠"), 1080, 2344, 2000)
        assertNull(samples.formationCandidate("群", 2000))
        samples.forget("群")
        samples.observe("群", copies, 1080, 2344, 123001, 3)
        assertEquals("冷漠", samples.formationCandidate("群", 123001))
    }

    @Test fun genuineMultiSpeakerFormationStillCopiesItsOriginalPunctuation() {
        val text = "会赢的！"
        val nodes = page("甲", text, avatarText = true, wrappedLabel = true).mapIndexed { i, node ->
            if (i >= 9) node.copy(text = node.text.replace("甲", "乙"), description = node.description.replace("甲", "乙")) else node
        }
        val result = read(nodes)
        val samples = GroupConversationSamples()
        samples.observe("群", result.bubbles, 1080, 2344, 1000, 9)
        assertEquals(3, result.bubbles.size)
        assertEquals(text, samples.formationCandidate("群", 1000))
    }
}
