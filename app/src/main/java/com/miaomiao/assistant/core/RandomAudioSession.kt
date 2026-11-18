package com.miaomiao.assistant.core

enum class DisturbanceMode(val title: String, val streams: Int) {
    MINUTE("打扰模式", 1), CONTINUOUS("强打扰模式", 1), NOISE("噪音模式", 3);

    companion object {
        fun parse(value: String?): DisturbanceMode? = values().firstOrNull { it.name == value }
    }
}

/** Main-thread playback coordinator. Android owns players; this owns timing and stale callbacks. */
class RandomAudioSession(
    clips: List<String>,
    private val schedule: (Long, () -> Unit) -> Cancel,
    private val play: (String, Float, (Boolean) -> Unit) -> Playback,
    private val choose: (Int) -> Int,
    private val changed: (DisturbanceMode?, Int, String?) -> Unit
) {
    fun interface Cancel { fun cancel() }
    fun interface Playback { fun release() }
    private class Slot(val clip: String) { var playback: Playback? = null }
    private val clips = clips.distinct()
    private val slots = mutableMapOf<Int, Slot>()
    private val failed = mutableSetOf<String>()
    private val previous = mutableMapOf<Int, String>()
    private val refills = mutableMapOf<Int, Cancel>()
    private var minuteTick: Cancel? = null
    private var generation = 0L
    var mode: DisturbanceMode? = null
        private set

    fun start(selected: DisturbanceMode) {
        clear()
        mode = selected
        failed.clear()
        previous.clear()
        if (clips.isEmpty()) { stop("没有可播放的音频"); return }
        repeat(selected.streams) { fill(it) }
        if (mode == DisturbanceMode.MINUTE) scheduleMinute()
        publish()
    }

    fun stop(reason: String? = null) {
        clear()
        changed(null, 0, reason)
    }

    private fun clear() {
        generation++
        mode = null
        minuteTick?.cancel()
        minuteTick = null
        refills.values.forEach { it.cancel() }
        refills.clear()
        val old = slots.values.toList()
        slots.clear()
        old.forEach { it.playback?.release() }
    }

    private fun scheduleMinute() {
        val ticket = generation
        minuteTick = schedule(60_000L) {
            if (ticket != generation || mode != DisturbanceMode.MINUTE) return@schedule
            minuteTick = null
            // One start per minute: a long clip is replaced, never layered.
            refills.remove(0)?.cancel()
            slots.remove(0)?.playback?.release()
            fill(0)
            if (mode == DisturbanceMode.MINUTE) scheduleMinute()
        }
    }

    private fun fill(index: Int) {
        val selected = mode ?: return
        val available = clips.filterNot { it in failed }
        if (available.isEmpty()) { stop("音频均无法播放，请重新启动或检查资源"); return }
        val occupied = slots.values.map { it.clip }.toSet()
        val free = available.filterNot { it in occupied }
        val distinct = free.ifEmpty { available }
        val fresh = distinct.filterNot { it == previous[index] }
        val candidates = fresh.ifEmpty { distinct }
        val clip = candidates[choose(candidates.size).coerceIn(candidates.indices)]
        val ticket = generation
        val slot = Slot(clip)
        previous[index] = clip
        slots[index] = slot
        try {
            val playback = play(clip, 1f / selected.streams) { success ->
                if (ticket == generation && slots[index] === slot) finish(index, slot, success)
            }
            if (ticket == generation && slots[index] === slot) slot.playback = playback else playback.release()
        } catch (_: Exception) {
            if (ticket == generation && slots[index] === slot) finish(index, slot, false)
        }
        if (ticket == generation) publish()
    }

    private fun finish(index: Int, slot: Slot, success: Boolean) {
        slots.remove(index)
        slot.playback?.release()
        if (!success) failed += slot.clip
        if (mode == null) return
        if (failed.containsAll(clips)) { stop("音频均无法播放，请重新启动或检查资源"); return }
        if (mode != DisturbanceMode.MINUTE || !success) {
            val ticket = generation
            refills[index]?.cancel()
            refills[index] = schedule(if (success) 0L else 500L) {
                if (ticket != generation) return@schedule
                refills.remove(index)
                fill(index)
            }
        }
        publish()
    }

    private fun publish() { changed(mode, slots.size, null) }
}
