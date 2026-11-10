package com.miaomiao.assistant.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputNormalizeTest {
    @Test fun emptyInputProducesNoLines() {
        assertEquals("", normalizeMultilineInput(""))
        assertTrue(normalizeMultilineLines("").isEmpty())
        assertTrue(normalizeMultilineLines("   \n\n  ").isEmpty())
    }

    @Test fun blankLinesAndTrailingSpacesAreTrimmed() {
        assertEquals("a\nb", normalizeMultilineInput(" a \n\n b \r\n"))
        assertEquals(listOf("a", "b"), normalizeMultilineLines(" a \n\n b \r\n"))
    }

    /**
     * 回归：空输入绝不能留下一个空元素。
     * 调用方用 `list.any { name.contains(it) }` 判断会话类型，空元素会让 contains("") 恒真，
     * 从而把所有会话都判成私聊。
     */
    @Test fun emptyElementNeverLeaksIntoContainsMatching() {
        val names = normalizeMultilineLines("")
        assertEquals(false, names.any { "任意会话名".contains(it) })
    }
}
