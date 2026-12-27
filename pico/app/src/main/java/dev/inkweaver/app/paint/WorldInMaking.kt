package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import kotlin.math.exp
import kotlin.math.sin

/**
 * Slow, comfort-safe motion curves for the black-and-white world while the AI works (IW-49).
 * Driven purely by layer and time, never by kind names; no shape is squeezed and the horizon never moves.
 */
internal object WorldInMaking {
    /** Amplitude factor: starts at 1.0 (loose) and settles toward 0.38 (calm, still alive). */
    fun energy(elapsedSec: Float): Float {
        val t = elapsedSec.coerceAtLeast(0f)
        return 0.38f + 0.62f * exp(-t / 22f)
    }

    /**
     * How far a layer of the scenery has come out of the mist after [elapsedSec] of waiting: it only ever grows.
     * The far ranges are there from the start, then what stands in the middle distance comes, then what is near.
     */
    fun reveal(layer: PaintLayer, elapsedSec: Float): Float = when (layer) {
        PaintLayer.RIDGES, PaintLayer.SCULPTURE -> 1f
        PaintLayer.MIDDLE -> smoothstep(1.5f, 7.5f, elapsedSec)
        PaintLayer.NEAR -> smoothstep(3f, 10f, elapsedSec)
    }

    /** One frame from [now] toward [goal], so that an early answer brings in the rest within a second and not at once. */
    fun towards(now: Float, goal: Float): Float = now + (goal - now).coerceIn(-STEP, STEP)

    /** How much of a blade or blossom shows at [bloom] of its colour: faint and few in ink, whole in colour. */
    fun inkShare(flower: Boolean, bloom: Float): Float {
        val ink = if (flower) 0f else INK_GRASS
        return ink + (1f - ink) * bloom.coerceIn(0f, 1f)
    }

    private const val STEP = 0.012f
    private const val INK_GRASS = 0.3f

    /**
     * Soft hand-searching ink outline tremble shift in metres (`-0.012..0.012`), independent of distance from origin.
     */
    fun inkTrembleShift(elapsedSec: Float, phase: Float = 0f): Float {
        val e = energy(elapsedSec)
        return 0.0115f * e * (0.68f * sin(elapsedSec * 1.85f + phase) + 0.32f * sin(elapsedSec * 3.1f + phase * 1.9f))
    }

    /** Multiplier (0..1) that pulls the waiting surge smoothly down to rest as the new world arrives. */
    fun gather(handover: Float): Float = 1f - smoothstep(0f, 0.45f, handover)
}
