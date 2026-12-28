package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep

/**
 * The schedule of the world being made while the AI works (IW-223, calm since IW-232). Times are seconds since the
 * cocoon has closed round the person. Nothing shakes and nothing overshoots: each thing comes softly.
 */
internal object WorldInMaking {
    enum class Part { GROUND, RANGE, TREES, ROCKS, SKY_WASH }

    /** When [part] begins; [index] counts the ranges, far first. */
    fun at(part: Part, index: Int = 0): Float = when (part) {
        Part.GROUND -> 14f
        Part.SKY_WASH -> 16f
        Part.RANGE -> 18f + 3f * index
        Part.TREES -> 22f
        Part.ROCKS -> 26f
    }

    /** An early answer runs the making up to here. */
    const val END = 32f
    const val RUSH_SECONDS = 1.2f

    /** How far something that started at [atSec] stands: from 0 softly to 1. */
    fun rise(t: Float, atSec: Float, seconds: Float = 3f): Float = smoothstep(0f, seconds, t - atSec)

    /** How far the ink has run out over the ground, in metres from the person. It only ever grows. */
    fun front(t: Float): Float {
        val u = ((t - at(Part.GROUND)) / GROUND_SECONDS).coerceIn(0f, 1f)
        return GROUND_REACH * u * u * (3f - 2f * u)
    }

    /** How far the painted paper has drawn back into depth and left the world to be seen. */
    fun drawnBack(t: Float): Float = smoothstep(DRAW_BACK_FROM, DRAW_BACK_FROM + DRAW_BACK_SECONDS, t)

    /** The world's own sky, ground and trace of grass, as far as they have come. */
    fun skyShare(t: Float) = smoothstep(at(Part.SKY_WASH), at(Part.SKY_WASH) + 5f, t)
    fun groundShare(t: Float) = smoothstep(at(Part.GROUND) + 3f, at(Part.GROUND) + 7f, t)

    /** How much of a blade or blossom shows at [bloom] of its colour: faint and few in ink, whole in colour. */
    fun inkShare(flower: Boolean, bloom: Float): Float {
        val ink = if (flower) 0f else INK_GRASS
        return ink + (1f - ink) * bloom.coerceIn(0f, 1f)
    }

    /** Multiplier (0..1) that pulls the waiting motion softly to rest as the new world arrives. */
    fun gather(handover: Float): Float = 1f - smoothstep(0f, 0.45f, handover)

    /** The paper stays while the landscape is written, then gives way to depth and the first colours. */
    const val DRAW_BACK_FROM = 17f
    const val DRAW_BACK_SECONDS = 11f
    private const val INK_GRASS = 0.3f
    private const val GROUND_SECONDS = 7f
    const val GROUND_REACH = 90f
}
