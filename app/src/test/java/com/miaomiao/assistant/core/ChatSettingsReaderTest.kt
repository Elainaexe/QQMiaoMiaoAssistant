package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSettingsReaderTest {
    private val env = ChatPageReader.Environment(true, true, true)
    private fun node(text: String, top: Int = 120) = ChatPageReader.Node(
        ChatPageReader.Bounds(20, top, 900, top + 60), text = text, visible = false
    )

    @Test fun friendSettingsEvidenceConfirmsPrivateChat() {
        val page = ChatSettingsReader.read(
            listOf(node("聊天设置", 80), node("删除好友"), node("消息免打扰")),
            1080, 2344, env, "ChatSettingForFriends"
        )
        assertTrue(page.isSettingsPage)
        assertEquals(false, page.type?.isGroup)
        assertEquals("page:private:settings:v2", page.type?.evidence)
    }

    @Test fun groupSettingsEvidenceConfirmsGroupChat() {
        val page = ChatSettingsReader.read(
            listOf(node("聊天设置", 80), node("群成员"), node("消息免打扰")),
            1080, 2344, env, "TroopSettingActivity"
        )
        assertTrue(page.isSettingsPage)
        assertEquals(true, page.type?.isGroup)
    }

    @Test fun genericSettingsDoNotGuessPrivateChat() {
        val page = ChatSettingsReader.read(
            listOf(node("聊天设置", 80), node("消息免打扰"), node("聊天背景")),
            1080, 2344, env
        )
        assertTrue(page.isSettingsPage)
        assertFalse(page.type != null)
    }

    @Test fun clickableChatHeaderButtonIsNotASettingsPage() {
        val page = ChatSettingsReader.read(
            listOf(
                node("聊天设置", 80).copy(
                    description = "聊天设置", clickable = true,
                    resourceId = "com.tencent.mobileqq:id/ivTitleBtnRight"
                ),
                node("特别关心").copy(visible = false)
            ),
            1080, 2344, env
        )
        assertFalse(page.isSettingsPage)
        assertFalse(page.type != null)
    }

    @Test fun specialCareToggleLabelDoesNotProvePrivateChat() {
        val page = ChatSettingsReader.read(
            listOf(node("聊天设置", 80), node("特别关心"), node("消息免打扰")),
            1080, 2344, env
        )
        assertTrue(page.isSettingsPage)
        assertEquals(null, page.type)
    }

    @Test fun qPublicFriendSettingsUseFriendOnlyRowWithoutRequiringToggleState() {
        val page = ChatSettingsReader.read(
            listOf(node("特别关心"), node("消息免打扰")),
            1080, 2344, env, "com.tencent.mobileqq.activity.QPublicFragmentActivity"
        )
        assertTrue(page.isSettingsPage)
        assertEquals(false, page.type?.isGroup)
        assertEquals("page:private:settings:v2", page.type?.evidence)
    }

    @Test fun qPublicSettingsWithGroupRowRemainGroup() {
        val page = ChatSettingsReader.read(
            listOf(node("群成员"), node("消息免打扰")),
            1080, 2344, env, "QPublicFragmentActivity"
        )
        assertTrue(page.isSettingsPage)
        assertEquals(true, page.type?.isGroup)
    }
}
