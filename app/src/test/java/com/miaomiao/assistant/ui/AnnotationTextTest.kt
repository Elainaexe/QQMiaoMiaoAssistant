package com.miaomiao.assistant.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AnnotationTextTest {
    @Test fun removesChineseAndEnglishNotesIncludingNestedGroups() {
        assertEquals("权限检查", AnnotationText.withoutParentheticalNotes("权限检查（必须开无障碍喵）"))
        assertEquals("记录日志", AnnotationText.withoutParentheticalNotes("记录日志（排查时开启 (平时可关)）"))
        assertEquals("前 后", AnnotationText.withoutParentheticalNotes("前 (可选) 后（说明）"))
    }

    @Test fun malformedOrEntirelyParenthesizedLabelsRemainReadable() {
        assertEquals("功能（未结束", AnnotationText.withoutParentheticalNotes("功能（未结束"))
        assertEquals("（暂无数据）", AnnotationText.withoutParentheticalNotes("（暂无数据）"))
        assertEquals("正常文本", AnnotationText.withoutParentheticalNotes("正常文本"))
    }
}
