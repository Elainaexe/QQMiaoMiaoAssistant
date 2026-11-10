package com.miaomiao.assistant.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundWindowPolicyTest {
    private val qq = listOf("com.tencent.mobileqq")
    private val own = "com.miaomiao.assistant"

    @Test fun safetyCenterPopupBlocksNavigationEvenWhenQqIsVisible() {
        // 日志/miaomiao_history_20261002_200505.txt:52.
        assertFalse(ForegroundWindowPolicy.canInteractWithQq(
            "com.oplus.safecenter", own, listOf("com.oplus.safecenter"), qq
        ))
        assertFalse(ForegroundWindowPolicy.canInteractWithQq(
            "com.oplus.safecenter", own, listOf("com.oplus.safecenter", qq[0]), qq
        ))
        assertFalse(ForegroundWindowPolicy.canInteractWithQq(
            "com.android.systemui", own, listOf("com.android.systemui", qq[0]), qq
        ))
    }

    @Test fun ownOverlayMayCoverAVisibleQqWindow() {
        assertTrue(ForegroundWindowPolicy.canInteractWithQq(own, own, listOf(own, qq[0]), qq))
        assertTrue(ForegroundWindowPolicy.canInteractWithQq("", own, listOf(qq[0]), qq))
        assertFalse(ForegroundWindowPolicy.canInteractWithQq(own, own, listOf(own), qq))
    }
}
