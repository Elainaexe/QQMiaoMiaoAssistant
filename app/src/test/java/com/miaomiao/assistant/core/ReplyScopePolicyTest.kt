package com.miaomiao.assistant.core

import com.miaomiao.assistant.config.AppConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyScopePolicyTest {
    @Test fun neverSkipOverridesOnlyConversationTypeScope() {
        assertTrue(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_PRIVATE, true, "测试群", emptyList()))
        assertFalse(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_PRIVATE, true, "测试群", listOf("测试")))
        assertTrue(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_GROUP, false, "阿宁", emptyList()))
        assertFalse(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_GROUP, false, "阿宁", listOf("阿宁")))
    }

    @Test fun emptyOrUnrelatedOverrideDoesNotReleaseOtherChats() {
        assertTrue(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_PRIVATE, true, "测试群", listOf(" ", "其他")))
        assertFalse(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_ALL, true, "测试群", emptyList()))
    }

    @Test fun longConversationNameStillMatchesWhenQqTruncatesTheListRow() {
        val full = "这是一个很长很长的测试会话名称用于验证截断匹配"
        val truncated = full.take(20)
        assertTrue(ReplyScopePolicy.isNeverSkipped(truncated, listOf(full)))
        assertFalse(ReplyScopePolicy.isNeverSkipped("短名", listOf("短名称不同会话")))
    }
    @Test fun legacyScopeLabelsNormalizeToRuntimeValues() {
        assertTrue(AppConfig.normalizeAutoReplyScope("只回复私聊") == AppConfig.SCOPE_PRIVATE)
        assertTrue(AppConfig.normalizeAutoReplyScope("只回复群聊") == AppConfig.SCOPE_GROUP)
        assertTrue(AppConfig.normalizeAutoReplyScope("私聊和群聊都回复") == AppConfig.SCOPE_ALL)
        assertTrue(AppConfig.normalizeAutoReplyScope(AppConfig.SCOPE_PRIVATE) == AppConfig.SCOPE_PRIVATE)
        assertTrue(!AppConfig.isKnownAutoReplyScope("未知范围"))
    }

    @Test fun legacyPrivateLabelStillExcludesKnownGroups() {
        assertTrue(ReplyScopePolicy.isExcluded("只回复私聊", true, "测试群", emptyList()))
        assertFalse(ReplyScopePolicy.isExcluded("只回复私聊", false, "阿宁", emptyList()))
    }

    @Test fun restrictedScopesRejectUnknownUntilPageEvidenceIsAvailable() {
        assertTrue(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_PRIVATE, null, "测试会话", emptyList()))
        assertTrue(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_GROUP, null, "测试会话", emptyList()))
        assertFalse(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_ALL, null, "测试会话", emptyList()))
        assertFalse(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_PRIVATE, null, "测试会话", listOf("测试会话")))
        assertFalse(ReplyScopePolicy.isExcluded(AppConfig.SCOPE_PRIVATE, false, "阿宁", emptyList()))
    }
}
