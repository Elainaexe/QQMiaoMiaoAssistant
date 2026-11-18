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

    /** 开启名单限制时留空不放行；显式关闭限制才允许名单外的群。 */
    @Test fun whitelistOnlyFlagDecidesEmptyWhitelistBehaviour() {
        val gate = AiGroupGate()
        assertFalse(gate.whitelistDecision("任意群", emptyList(), true).allowed)
        assertTrue(gate.whitelistDecision("任意群", emptyList(), false).allowed)
        assertFalse(gate.whitelistDecision("任意群", listOf("别的群"), true).allowed)
        assertTrue(gate.whitelistDecision("别的群", listOf("别的群"), true).allowed)
    }

    @Test fun overlappingBlacklistEntriesStillBlockAGroupOrTruncatedGroupName() {
        val gate = AiGroupGate()
        assertFalse(gate.allowed("工作群一", listOf("工作", "工作群"), emptyList(), false, 0, 0, 0, 0))
        assertFalse(gate.allowed("工作", listOf("工作群一", "工作群二"), listOf("工作"), true, 0, 0, 0, 0))
        assertTrue(gate.allowed("朋友群", listOf("工作群一", "工作群二"), emptyList(), false, 0, 0, 0, 0))
        assertFalse(gate.whitelistDecision("工作", listOf("工作群一", "工作群二"), true).allowed)
    }

    @Test fun hourlyLimitsAboveOneHundredRemainEnforceableAndExpire() {
        val gate = AiGroupGate()
        repeat(120) { index ->
            assertTrue(gate.allowed("测试群", emptyList(), emptyList(), false, index.toLong(), 0, 0, 120))
            gate.markSent("测试群", index.toLong())
        }
        assertFalse(gate.allowed("测试群", emptyList(), emptyList(), false, 120, 0, 0, 120))
        assertTrue(gate.allowed("测试群", emptyList(), emptyList(), false, 3_600_000, 0, 0, 120))
        gate.markSent("测试群", 3_600_000)
        assertFalse(gate.allowed("测试群", emptyList(), emptyList(), false, 3_600_000, 0, 0, 120))
        assertTrue(gate.allowed("测试群", emptyList(), emptyList(), false, 3_600_120, 0, 0, 120))
    }
}
