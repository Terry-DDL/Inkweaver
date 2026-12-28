package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The schedule of the world being made while the AI works (IW-223), driven by time and distance alone. Times are seconds
 * since the person stands in the painting. A [Blow] is what is seen and heard at one step; the view, the ground underfoot
 * and the true horizon never move.
 */
internal object WorldInMaking {
    enum class Part { GROUND, RANGE, SKY_STROKE, TREES, SKY_WASH, ROCKS, WATERFALL, BIRDS, GATE }

    /** [index] counts the blows of one [part]. [strength] is `0..1`. */
    data class Blow(val atSec: Float, val strength: Float, val part: Part, val index: Int = 0)

    /**
     * One step at least every three seconds until the answer is due, the greatest, the near peak and the sky, at about
     * 12 and 24 seconds; after 35 seconds small ones.
     */
    val BLOWS = listOf(
        Blow(0.3f, 0.9f, Part.GROUND),
        Blow(2.6f, 0.8f, Part.RANGE, 0),
        Blow(5.2f, 0.85f, Part.RANGE, 1),
        Blow(7.8f, 0.7f, Part.SKY_STROKE, 0),
        Blow(10f, 0.7f, Part.TREES),
        Blow(12.2f, 1f, Part.RANGE, 2),
        Blow(14.8f, 0.6f, Part.SKY_STROKE, 1),
        Blow(17.2f, 0.7f, Part.ROCKS),
        Blow(19.6f, 0.6f, Part.SKY_STROKE, 2),
        Blow(22f, 0.6f, Part.WATERFALL),
        Blow(24.2f, 1f, Part.SKY_WASH),
        Blow(26.8f, 0.5f, Part.BIRDS, 0),
        Blow(29.4f, 0.65f, Part.SKY_STROKE, 3),
        Blow(32f, 0.6f, Part.GATE),
        Blow(34.6f, 0.5f, Part.BIRDS, 1),
        Blow(38f, 0.3f, Part.SKY_STROKE, 4),
        Blow(43f, 0.3f, Part.SKY_STROKE, 5),
        Blow(49f, 0.25f, Part.BIRDS, 2),
        Blow(56f, 0.2f, Part.SKY_STROKE, 6),
        Blow(64f, 0.15f, Part.GROUND, 1),
    )

    /** An early answer runs the making up to here. */
    const val END = 60f
    const val RUSH_SECONDS = 2f
    /** The held breath between the made world and its colour. */
    const val STILL_SECONDS = 0.8f

    fun at(part: Part, index: Int = 0): Float = BLOWS.first { it.part == part && it.index == index }.atSec

    /** How far something that started at [atSec] stands: 0, then past 1 by [overshoot] and settling on exactly 1. */
    fun rise(t: Float, atSec: Float, seconds: Float = 1.5f, overshoot: Float = 1.2f): Float {
        val u = ((t - atSec) / seconds).coerceIn(0f, 1f)
        val v = u - 1f
        return if (u <= 0f) 0f else 1f + (overshoot + 1f) * v * v * v + overshoot * v * v
    }

    /** How far the ink has run out over the ground, in metres from the person. It only ever grows. */
    fun front(t: Float): Float {
        val u = ((t - at(Part.GROUND)) / GROUND_SECONDS).coerceIn(0f, 1f)
        return GROUND_REACH * (1f - (1f - u) * (1f - u) * (1f - u))
    }

    /** The shudder of all blows at [distance] metres, `-1..1`: it reaches far things later than near ones. */
    fun tremble(t: Float, distance: Float): Float {
        var sum = 0f
        for (b in BLOWS) {
            val since = t - b.atSec - distance / SHOCK_SPEED
            if (since <= 0f || since > 1.6f) continue
            sum += b.strength * exp(-since / 0.35f) * sin(since * 2f * PI.toFloat() * 7f)
        }
        return sum.coerceIn(-1f, 1f)
    }

    /** The world's own sky, ground and trace of grass, as far as they have come. */
    fun skyShare(t: Float) = smoothstep(at(Part.SKY_WASH) + 1f, at(Part.SKY_WASH) + 3.5f, t)
    fun groundShare(t: Float) = smoothstep(at(Part.GROUND) + 2.2f, at(Part.GROUND) + 3.8f, t)

    /** How much of a blade or blossom shows at [bloom] of its colour: faint and few in ink, whole in colour. */
    fun inkShare(flower: Boolean, bloom: Float): Float {
        val ink = if (flower) 0f else INK_GRASS
        return ink + (1f - ink) * bloom.coerceIn(0f, 1f)
    }

    /**
     * Soft hand-searching ink outline tremble shift in metres (`-0.012..0.012`), independent of distance from origin.
     */
    fun inkTrembleShift(elapsedSec: Float, phase: Float = 0f): Float {
        val e = 0.38f + 0.62f * exp(-elapsedSec.coerceAtLeast(0f) / 22f)
        return 0.0115f * e * (0.68f * sin(elapsedSec * 1.85f + phase) + 0.32f * sin(elapsedSec * 3.1f + phase * 1.9f))
    }

    /** Multiplier (0..1) that pulls the waiting surge smoothly down to rest as the new world arrives. */
    fun gather(handover: Float): Float = 1f - smoothstep(0f, 0.45f, handover)

    private const val INK_GRASS = 0.3f
    private const val GROUND_SECONDS = 3f
    const val GROUND_REACH = 90f
    private const val SHOCK_SPEED = 60f
}
