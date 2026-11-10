package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiGroupGateTest {
    @Test fun blacklistAndWhitelistAreAppliedBeforeLimits() {
        val gate = AiGroupGate()
        assertFalse(gate.allowed("黑群", listOf("黑群"), listOf("黑群"), false, 0, 0, 0, 10))
        assertFalse(gate.allowed("普通群", emptyList(), emptyList(), true, 0, 0, 0, 10))
        assertTrue(gate.allowed("测试群-1", emptyList(), listOf("测试群"), true, 0, 0, 0, 10))
    }

    @Test fun cooldownFloodAndHourlyLimitAreIndependent() {
        val gate = AiGroupGate()
        assertTrue(gate.allowed("群", emptyList(), emptyList(), false, 0, 3, 0, 2))
        gate.markSent("群", 0)
        assertFalse(gate.allowed("群", emptyList(), emptyList(), false, 2_000, 3, 0, 2))
        assertFalse(gate.allowed("群", emptyList(), emptyList(), false, 2_000, 0, 180, 2))
        assertTrue(gate.allowed("群", emptyList(), emptyList(), false, 181_000, 0, 0, 2))
        gate.markSent("群", 181_000)
        assertFalse(gate.allowed("群", emptyList(), emptyList(), false, 182_000, 0, 0, 2))
    }

    @Test fun whitelistReportsExactAndBidirectionalPrefixMatches() {
        val gate = AiGroupGate()
        assertTrue(gate.check("猫娘", emptyList(), listOf("猫娘"), true, 0, 0, 0, 0).reason.contains("完全一样"))
        assertTrue(gate.check("很长的猫娘测试群", emptyList(), listOf("很长的猫娘"), true, 0, 0, 0, 0).reason.contains("开头一样"))
        assertTrue(gate.check("很长的猫娘", emptyList(), listOf("很长的猫娘测试群"), true, 0, 0, 0, 0).reason.contains("开头一样"))
    }

    /** 规则侧在白名单为空时传 whitelistOnly=false（退化为不限制）；AI 侧仍传 true（留空=不回任何群）。 */
    @Test fun whitelistOnlyFlagDecidesEmptyWhitelistBehaviour() {
        val gate = AiGroupGate()
        assertFalse(gate.whitelistDecision("任意群", emptyList(), true).allowed)
        assertTrue(gate.whitelistDecision("任意群", emptyList(), false).allowed)
        assertFalse(gate.whitelistDecision("任意群", listOf("别的群"), true).allowed)
        assertTrue(gate.whitelistDecision("别的群", listOf("别的群"), true).allowed)
    }
}
