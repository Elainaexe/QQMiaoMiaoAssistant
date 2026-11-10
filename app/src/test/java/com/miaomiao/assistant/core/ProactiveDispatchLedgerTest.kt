package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class ProactiveDispatchLedgerTest {
    private val settings = ProactivePolicy.Settings(enabled = true, postEnabled = true, forwardEnabled = true,
        timeWindowEnabled = false, sensitiveGuard = false, targetGuard = false)
    private fun post(text: String = "测试说说") = ProactivePolicy.Action.PostMoment(text, "测试", .9)
    private fun forward(target: String = "目标甲", text: String = "测试正文") =
        ProactivePolicy.Action.Forward("来源", listOf(text), target, "测试", .9)

    @Test fun knownClickFailureReleasesOnlyItsReservationAndRestoresPreviousPublication() {
        val old = ProactiveDispatchLedger.Ledger(postAt = 100, postText = "旧正文")
        val reserved = ProactiveDispatchLedger.reserve(old, post(), settings, 2_000_000)
        val saved = ProactiveDispatchLedger.decode(ProactiveDispatchLedger.encode(reserved.ledger!!))
        val released = ProactiveDispatchLedger.release(saved, reserved.ticket!!)!!
        assertEquals(100L, released.postAt)
        assertEquals("旧正文", released.postText)
        assertNotNull(ProactiveDispatchLedger.reserve(released, post(), settings, 2_000_001).ticket)
        assertNull(ProactiveDispatchLedger.release(released, reserved.ticket!!))
    }

    @Test fun knownForwardFailureAllowsImmediateRetryAndPreservesOtherTargets() {
        val first = ProactiveDispatchLedger.reserve(ProactiveDispatchLedger.Ledger(), forward(), settings, 1000)
        val other = ProactiveDispatchLedger.reserve(first.ledger!!, forward("目标乙"), settings, 1001)
        val released = ProactiveDispatchLedger.release(other.ledger!!, first.ticket!!)!!
        assertEquals(1001L, released.forwards["目标乙"])
        assertNotNull(ProactiveDispatchLedger.reserve(released, forward(), settings, 1002).ticket)
        assertNull(ProactiveDispatchLedger.reserve(released, forward("目标乙"), settings, 1002).ticket)
    }

    @Test fun oldTicketCannotReleaseANewerReservationEvenAtTheSameTimestamp() {
        val zeroInterval = settings.copy(forwardMinIntervalMs = 0, postMinIntervalMs = 0)
        for (action in listOf(forward(), post())) {
            val old = ProactiveDispatchLedger.reserve(ProactiveDispatchLedger.Ledger(), action, zeroInterval, 1000)
            val next = ProactiveDispatchLedger.reserve(old.ledger!!, action, zeroInterval, 1000)
            assertNotEquals(old.ticket!!.id, next.ticket!!.id)
            assertNull(ProactiveDispatchLedger.release(next.ledger!!, old.ticket!!))
            val released = ProactiveDispatchLedger.release(next.ledger!!, next.ticket!!)!!
            assertNull(ProactiveDispatchLedger.release(released, old.ticket!!))
        }
    }

    @Test fun versionOneCooldownsMigrateWithoutBeingReleased() {
        val restored = ProactiveDispatchLedger.decode("""{"version":1,"postAt":1000,"postText":"旧版","forwards":{"目标甲":1000}}""")
        assertNull(ProactiveDispatchLedger.reserve(restored, post(), settings, 1001).ticket)
        assertNull(ProactiveDispatchLedger.reserve(restored, forward(), settings, 1001).ticket)
        assertEquals(restored, ProactiveDispatchLedger.decode(ProactiveDispatchLedger.encode(restored)))
    }

    @Test fun publicationCooldownSurvivesRestartAndAppliesToDifferentText() {
        val reserved = ProactiveDispatchLedger.reserve(ProactiveDispatchLedger.Ledger(), post(), settings, 1000).ledger!!
        val restored = ProactiveDispatchLedger.decode(ProactiveDispatchLedger.encode(reserved))
        assertEquals(reserved, restored)
        assertNull(ProactiveDispatchLedger.reserve(restored, post("另一段正文"), settings, 1001).ledger)
        val context = ProactiveDispatchLedger.context(restored, ProactivePolicy.Context(nowMs = 1001))
        assertFalse(ProactivePolicy.guard(post("另一段正文"), settings, context).allowed)
        assertNotNull(ProactiveDispatchLedger.reserve(restored, post("另一段正文"), settings, 1000 + settings.postMinIntervalMs).ledger)
    }

    @Test fun targetCooldownSurvivesRestartButDoesNotBlockAnotherTarget() {
        val reserved = ProactiveDispatchLedger.reserve(ProactiveDispatchLedger.Ledger(), forward(), settings, 1000).ledger!!
        val restored = ProactiveDispatchLedger.decode(ProactiveDispatchLedger.encode(reserved))
        assertNull(ProactiveDispatchLedger.reserve(restored, forward(text = "不同正文"), settings, 1001).ledger)
        assertNotNull(ProactiveDispatchLedger.reserve(restored, forward("目标乙"), settings, 1001).ledger)
        val base = ProactivePolicy.Context(nowMs = 1001, sourceChat = "来源", sourceIsPrivate = true,
            sourceTexts = listOf("不同正文"), targets = listOf(ProactivePolicy.Target("目标甲")))
        assertFalse(ProactivePolicy.guard(forward(text = "不同正文"), settings, ProactiveDispatchLedger.context(restored, base)).allowed)
    }

    @Test fun rollbackAndSwitchChangesCannotBypassReservation() {
        val old = ProactiveDispatchLedger.Ledger(postAt = 2000, forwards = mapOf("目标甲" to 2000))
        assertNull(ProactiveDispatchLedger.reserve(old, post(), settings.copy(postMinIntervalMs = 0), 1000).ledger)
        assertNull(ProactiveDispatchLedger.reserve(old, forward(), settings.copy(forwardMinIntervalMs = 0), 1000).ledger)
        assertNull(ProactiveDispatchLedger.reserve(old, post(), settings.copy(postEnabled = false), 3000).ledger)
        assertNull(ProactiveDispatchLedger.reserve(old, forward(), settings.copy(enabled = false), 3000).ledger)
        assertNull(ProactiveDispatchLedger.reserve(old, forward("我的电脑"), settings, 3000).ledger)
    }

    @Test fun corruptRecordsAreRejectedAndEmptyInstallStartsWithEmptyLedger() {
        assertEquals(ProactiveDispatchLedger.Ledger(), ProactiveDispatchLedger.decode(""))
        for (json in listOf("bad", "{}", "{\"version\":1,\"forwards\":{\"目标\":-1}}"))
            assertTrue(runCatching { ProactiveDispatchLedger.decode(json) }.isFailure)
    }

    @Test fun fullLedgerNeverEvictsATargetStillInsideItsInterval() {
        val now = 1_000_000L
        val full = ProactiveDispatchLedger.Ledger(forwards = (1..ProactiveDispatchLedger.MAX_TARGETS).associate { "目标$it" to now })
        assertNull(ProactiveDispatchLedger.reserve(full, forward("新目标"), settings, now + 1).ledger)
        assertNotNull(ProactiveDispatchLedger.reserve(full, forward("新目标"), settings, now + 24 * 60 * 60_000L).ledger)
        val longInterval = settings.copy(forwardMinIntervalMs = 48 * 60 * 60_000L)
        assertNull(ProactiveDispatchLedger.reserve(full, forward("新目标"), longInterval, now + 24 * 60 * 60_000L).ledger)
    }
}
