package com.miaomiao.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyTemplateTest {
    @Test fun resolvesContactSpecificCallCaseInsensitively() {
        assertEquals("老板", ReplyTemplate.resolveCall("小明", "小明=老板\n# comment\n小红=宝贝"))
        assertEquals("宝贝", ReplyTemplate.resolveCall("小红", "小明=老板\n小红=宝贝"))
        assertEquals("friend", ReplyTemplate.resolveCall("ALICE", "alice=friend"))
    }

    @Test fun ignoresMalformedAndBlankMappings() {
        assertEquals("小明", ReplyTemplate.resolveCall("小明", "broken\n小明=   "))
    }

    @Test fun replacesPersonalizedPlaceholders() {
        val result = ReplyTemplate.apply("收到啦，{call}，{self}在呢", "小明", "老板", "团子")
        assertEquals("收到啦，老板，团子在呢", result)
    }

    @Test fun supportsChineseAliasesAndDefaults() {
        assertEquals("你，我", ReplyTemplate.apply("{称呼}，{我}", "", "", ""))
    }
}
