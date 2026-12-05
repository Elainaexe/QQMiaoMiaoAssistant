package com.miaomiao.assistant.pet

import kotlin.math.*

/** Android port of dsh-pet's throw/contact and speed-score rules, in density-independent units. */
object PetPhysics {
    const val THROW_MIN = 500f
    const val SCORE_MIN = 400f
    const val MAX_SPEED = 3600f
    private const val RESTITUTION = .78f
    data class State(val x: Float, val y: Float, val vx: Float, val vy: Float) {
        val speed: Float get() = hypot(vx, vy)
    }
    data class Step(val state: State, val impact: Float, val resting: Boolean)

    fun release(x: Float, y: Float, vx: Float, vy: Float): State? {
        if (!listOf(x, y, vx, vy).all { it.isFinite() }) return null
        val raw = hypot(vx, vy)
        val speed = MAX_SPEED * (1f - exp(-raw / MAX_SPEED))
        if (speed < THROW_MIN) return null
        return State(x, y, vx / raw * speed, vy / raw * speed)
    }

    fun step(state: State, dt: Float, maxX: Float, maxY: Float): Step {
        val right = maxX.coerceAtLeast(0f)
        val floor = maxY.coerceAtLeast(0f)
        var x = state.x.coerceIn(0f, right); var y = state.y.coerceIn(0f, floor)
        var vx = state.vx; var vy = state.vy; var impact = 0f
        val duration = if (dt.isFinite()) dt.coerceIn(0f, .05f) else 0f
        val count = ceil(max(duration * 120f, state.speed * duration / 8f)).toInt().coerceIn(1, 64)
        val delta = duration / count
        repeat(count) {
            val grounded = y >= floor && abs(vy) < 40f
            if (grounded) { vy = 0f; vx *= exp(-2.5f * delta) } else vy += 1400f * delta
            x += vx * delta; y += vy * delta
            if (right == 0f) { x = 0f; vx = 0f }
            else if (x <= 0f && vx < 0f || x >= right && vx > 0f) {
                impact = max(impact, abs(vx)); x = x.coerceIn(0f, right); vx *= -RESTITUTION
            }
            if (floor == 0f) { y = 0f; vy = 0f }
            else if (y <= 0f && vy < 0f || y >= floor && vy > 0f) {
                impact = max(impact, abs(vy)); y = y.coerceIn(0f, floor)
                vy = if (abs(vy) < 40f) 0f else -vy * RESTITUTION
            }
        }
        val resting = y >= floor - .01f && abs(vx) < 15f && abs(vy) < 1f
        return Step(State(x, y, if (resting) 0f else vx, if (resting) 0f else vy), impact, resting)
    }

    /** Upstream score.ts: round(speed / 100 * 462 / pet width). */
    fun score(speed: Float, width: Float): Int = if (!speed.isFinite() || !width.isFinite() || speed < SCORE_MIN || width <= 0f) 0
        else (speed / 100f * 462f / width).roundToInt().coerceAtLeast(1)
}
