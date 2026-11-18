package com.miaomiao.assistant.core

import org.junit.Assert.*
import org.junit.Test

class RandomAudioSessionTest {
    private class Harness(clips: List<String> = listOf("a", "b", "c", "d", "e")) {
        data class Job(val time: Long, val action: () -> Unit, var cancelled: Boolean = false)
        inner class Sound(val name: String, val volume: Float, val ended: (Boolean) -> Unit) : RandomAudioSession.Playback {
            val started = now
            var released = false
            override fun release() { released = true }
            fun complete(success: Boolean = true) { ended(success) }
        }
        var now = 0L
        var throwOnPlay = false
        val jobs = mutableListOf<Job>()
        val sounds = mutableListOf<Sound>()
        var reason: String? = null
        val active get() = sounds.filterNot { it.released }
        val session = RandomAudioSession(clips, schedule = { delay, action ->
            val job = Job(now + delay, action)
            jobs += job
            RandomAudioSession.Cancel { job.cancelled = true }
        }, play = { clip, volume, ended ->
            if (throwOnPlay) throw IllegalStateException("decoder failed")
            Sound(clip, volume, ended).also { sounds += it }
        }, choose = { 0 }, changed = { _, _, error -> if (error != null) reason = error })

        fun advance(to: Long) {
            var steps = 0
            while (true) {
                val next = jobs.filter { !it.cancelled && it.time <= to }.minByOrNull { it.time } ?: break
                check(++steps < 1000) { "Unbounded playback loop" }
                jobs.remove(next)
                now = next.time
                next.action()
            }
            now = to
        }
    }

    @Test fun minuteStartsImmediatelyAndWaitsForMinuteAfterShortClip() {
        val h = Harness()
        h.session.start(DisturbanceMode.MINUTE)
        assertEquals(1, h.active.size)
        h.advance(5000)
        h.active.single().complete()
        h.advance(59999)
        assertEquals(1, h.sounds.size)
        assertTrue(h.active.isEmpty())
        h.advance(60000)
        assertEquals(2, h.sounds.size)
        assertEquals(60000L, h.active.single().started)
    }

    @Test fun minuteReplacesLongAudioInsteadOfLayeringIt() {
        val h = Harness()
        h.session.start(DisturbanceMode.MINUTE)
        val old = h.active.single()
        h.advance(60000)
        assertTrue(old.released)
        assertEquals(1, h.active.size)
        assertNotEquals(old.name, h.active.single().name)
        old.complete()
        h.advance(60000)
        assertEquals(2, h.sounds.size)
    }

    @Test fun continuousRefillsWithoutAOneMinuteWait() {
        val h = Harness()
        h.session.start(DisturbanceMode.CONTINUOUS)
        h.advance(8000)
        val old = h.active.single()
        old.complete()
        h.advance(8000)
        assertTrue(old.released)
        assertEquals(1, h.active.size)
        assertNotEquals(old.name, h.active.single().name)
        assertEquals(8000L, h.active.single().started)
    }

    @Test fun noiseHasThreeDistinctStreamsAndOnlyReplacesTheFinishedOne() {
        val h = Harness()
        h.session.start(DisturbanceMode.NOISE)
        val old = h.active.toList()
        assertEquals(3, old.map { it.name }.distinct().size)
        old.forEach { assertEquals(1f / 3f, it.volume, 0.0001f) }
        old[1].complete()
        h.advance(0)
        assertEquals(3, h.active.size)
        assertTrue(old[1].released)
        assertTrue(old[0] in h.active && old[2] in h.active)
        assertEquals(3, h.active.map { it.name }.distinct().size)
    }

    @Test fun simultaneousCompletionsRefillExactlyThreeSlots() {
        val h = Harness()
        h.session.start(DisturbanceMode.NOISE)
        h.active.toList().forEach { it.complete() }
        h.advance(0)
        assertEquals(3, h.active.size)
        assertEquals(6, h.sounds.size)
        assertEquals(3, h.active.map { it.name }.distinct().size)
    }

    @Test fun switchingModesReleasesOldPlayersAndRejectsTheirCallbacksAndTimer() {
        val h = Harness()
        h.session.start(DisturbanceMode.MINUTE)
        val old = h.active.single()
        h.session.start(DisturbanceMode.NOISE)
        old.complete(false)
        h.advance(60000)
        assertTrue(old.released)
        assertEquals(3, h.active.size)
        assertEquals(4, h.sounds.size)
        assertEquals(DisturbanceMode.NOISE, h.session.mode)
    }

    @Test fun stopCancelsPendingReplacementAndLateCallbacks() {
        val h = Harness()
        h.session.start(DisturbanceMode.NOISE)
        val old = h.active.toList()
        old[0].complete()
        h.session.stop()
        old.forEach { it.complete() }
        h.advance(120000)
        assertNull(h.session.mode)
        assertTrue(h.active.isEmpty())
        assertEquals(3, h.sounds.size)
    }

    @Test fun brokenFilesAreSkippedWithDelayAndAllBrokenStopsTheSession() {
        val h = Harness(listOf("broken-a", "broken-b"))
        h.session.start(DisturbanceMode.CONTINUOUS)
        h.active.single().complete(false)
        h.advance(499)
        assertEquals(1, h.sounds.size)
        h.advance(500)
        assertEquals("broken-b", h.active.single().name)
        h.active.single().complete(false)
        h.advance(10000)
        assertNull(h.session.mode)
        assertTrue(h.active.isEmpty())
        assertNotNull(h.reason)
        assertEquals(2, h.sounds.size)
    }

    @Test fun errorRetryAtMinuteBoundaryCannotProduceTwoPlayers() {
        val h = Harness()
        h.session.start(DisturbanceMode.MINUTE)
        h.advance(59500)
        h.active.single().complete(false)
        h.advance(60000)
        assertEquals(1, h.active.size)
        assertEquals(2, h.sounds.size)
    }

    @Test fun synchronousDecoderExceptionsDoNotSpinAndDoNotLeaveTheSessionRunning() {
        val h = Harness(listOf("broken-a", "broken-b"))
        h.throwOnPlay = true
        h.session.start(DisturbanceMode.NOISE)
        h.advance(5000)
        assertNull(h.session.mode)
        assertNotNull(h.reason)
        assertTrue(h.active.isEmpty())
    }

    @Test fun staleCallbackForTheSameFileCannotFinishItsNewPlayer() {
        val h = Harness(listOf("only"))
        h.session.start(DisturbanceMode.CONTINUOUS)
        val old = h.active.single()
        old.complete()
        h.advance(0)
        old.complete(false)
        h.advance(500)
        assertEquals(1, h.active.size)
        assertEquals(2, h.sounds.size)
    }

    @Test fun manualRestartClearsFailureQuarantine() {
        val h = Harness(listOf("one"))
        h.session.start(DisturbanceMode.CONTINUOUS)
        h.active.single().complete(false)
        assertNull(h.session.mode)
        h.session.start(DisturbanceMode.CONTINUOUS)
        assertEquals(1, h.active.size)
    }

    @Test fun emptyLibraryStopsAndInvalidModeDoesNotStartAnything() {
        val h = Harness(emptyList())
        h.session.start(DisturbanceMode.NOISE)
        assertNull(h.session.mode)
        assertTrue(h.sounds.isEmpty())
        assertNotNull(h.reason)
        assertNull(DisturbanceMode.parse("unknown"))
        assertNull(DisturbanceMode.parse(null))
    }
}
