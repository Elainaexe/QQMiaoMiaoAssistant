package com.miaomiao.assistant.util

import org.junit.Assert.*
import org.junit.Test

class HistoryExportPolicyTest {
    @Test fun shortOrProtocolLikeNicknameDoesNotDamageRequestCounters() {
        val source = "[09:01:00] 收到[HTTP]：私聊\n[09:01:01] 收到[1]：私聊\n" +
            "[09:01:02] AI请求[私聊 · HTTP]：合计4020；HTTP=200\n" +
            "[09:01:03] AI 多气泡[1]：发送点击成功 1/2"
        val safe = HistoryExportPolicy.redact(source)
        assertTrue(safe.contains("合计4020；HTTP=200"))
        assertTrue(safe.contains("发送点击成功 1/2"))
        assertFalse(safe.contains("收到[HTTP]"))
    }
    @Test fun legacyUnreadRowsAndBareConversationNamesAreAlsoRedacted() {
        val original = "[09:01:00] 收到[测试昵称]：只有正文里的机密词\n" +
            "[09:01:01] 自动回复·未读判断：测试昵称(3条,私,来源明确)；通知待处理=无\n" +
            "[09:01:02] 自动回复：第 5 行有未读（测试昵称, ,3条未读,只在预览出现的机密词,09:01），点进去自动回复"
        val safe = HistoryExportPolicy.redact(original)
        assertFalse(safe.contains("测试昵称"))
        assertFalse(safe.contains("机密词"))
        assertTrue(safe.contains("[09:01:02]"))
    }
    @Test fun hidesChatContentContactDetailsAndLinksButKeepsTimingAndDiagnosticCounts() {
        val original = "[09:45:08] 发出[小明]：私密聊天内容 13800138000 https://example.com/private?key=secret\n" +
            "[09:45:09] AI请求[私聊 · 小明]：用量=输入4000/输出20/合计4020；HTTP=200\n" +
            "[09:45:10] AI 多气泡[小明]：发送点击成功 1/2；剩余 1 条未发送\n" +
            "[09:45:11] 联系 13800138000 或 +8613900139000，mail@example.com\n" +
            "[09:45:12] 自动回复：第2行「小明」有未读"
        val redacted = HistoryExportPolicy.redact(original)
        for (sensitive in listOf("私密聊天内容", "13800138000", "13900139000", "https://", "secret", "mail@example.com", "小明"))
            assertFalse(sensitive, redacted.contains(sensitive))
        assertTrue(redacted.contains("[09:45:08]"))
        assertTrue(redacted.contains("合计4020；HTTP=200"))
        assertTrue(redacted.contains("发送点击成功 1/2；剩余 1 条未发送"))
        assertTrue(original.contains("私密聊天内容"))
    }

    @Test fun linesWithoutSensitiveContentAreUnchangedAndLongFreeTextIsBounded() {
        val line = "[10:00:00] 后台恢复：无障碍服务重连时已立即恢复会话"
        assertEquals(line, HistoryExportPolicy.redact(line))
        assertTrue(HistoryExportPolicy.redact("长".repeat(500)).length < 240)
    }
}
