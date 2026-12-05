package com.miaomiao.assistant.pet

/** The overlay still moves every vsync; formatting/layout of its score needs only 10 Hz. */
internal class PetFramePolicy {
    private var lastHudAt: Long? = null

    fun updateHud(nowMs: Long): Boolean {
        val last = lastHudAt
        if (last != null && nowMs >= last && nowMs - last < 100L) return false
        lastHudAt = nowMs
        return true
    }
}
