package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ChatIdentityPolicyTest {
    @Test fun selectedNameCannotHideTheWrongConversationOrAnUnrenderedTitle() {
        assertNull(ChatIdentityPolicy.resolve("彳亍", "猫娘"))
        assertNull(ChatIdentityPolicy.resolve("", "猫娘"))
        assertNull(ChatIdentityPolicy.resolve("19:19", "猫娘"))
        assertNull(ChatIdentityPolicy.resolve("在线-5G", "彳亍"))
        assertEquals("猫娘", ChatIdentityPolicy.resolve("猫娘", "猫娘"))
        assertEquals("彳亍", ChatIdentityPolicy.resolve("彳亍", null))
    }

    @Test fun commaNamesAndNotificationAggregateDecorationKeepTheirIdentity() {
        assertEquals("甲，乙", ChatIdentityPolicy.resolve("甲，乙", "甲，乙"))
        assertEquals("猫娘", ChatIdentityPolicy.resolve("猫娘（2条新消息）", "猫娘"))
        assertNull(ChatIdentityPolicy.resolve("甲", "甲，乙"))
    }

    @Test fun onlyUniqueLongTruncationMayResolveToTheSelectedListKey() {
        val prefix = "全方位深入研究探讨群主地球online总部观察"
        assertEquals(prefix, ChatIdentityPolicy.resolve(prefix + "发言群", prefix))
        assertEquals(prefix + "发言群", ChatIdentityPolicy.resolve(prefix, prefix + "发言群"))
        assertNull(ChatIdentityPolicy.resolve(prefix, prefix + "发言群", setOf(prefix + "测试群")))
        assertNull(ChatIdentityPolicy.resolve("猫娘", "猫娘测试群"))
    }

    @Test fun newlineAndCollapsedSpacesKeepTheSameLongTruncatedGroup() {
        val head = "群聊名称一二三四五六七八九十"
        val page = "$head 二次元の游戏殿堂標題"
        val list = "$head\n二次元" // 列表名中的换行/截断
        assertEquals("$head 二次元", ChatIdentityPolicy.resolve(page, list))
        assertEquals("$head 二次元", ChatIdentityPolicy.resolve(page, "$head   二次元"))
    }
}
