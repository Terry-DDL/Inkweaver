package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Slow, comfort-safe motion curves for the black-and-white world while the AI works (IW-49).
 * Driven purely by layer and time — never by kind names, and with zero horizon sway or flicker.
 */
internal object WorldInMaking {
    /** Seconds over which the loose initial surge settles into a calmer rhythm (never completely still). */
    const val SETTLE_SECONDS = 30f

    /** Amplitude factor: starts at 1.0 (loose) and settles toward 0.38 (calm, still alive). */
    fun energy(elapsedSec: Float): Float {
        val t = elapsedSec.coerceAtLeast(0f)
        return 0.38f + 0.62f * exp(-t / 22f)
    }

    /**
     * Vertical build-in-progress scale for a layer (`0.004..1.20`): ridges, trees and plants are absent at first,
     * rise out of the ground, sink back and come again more certain over time. The middle sculpture stays calm.
     */
    fun layerScaleY(layer: PaintLayer, elapsedSec: Float): Float = groupScaleY(layer, elapsedSec, phaseOffset = 0f)

    /**
     * Progressive stroke-by-stroke emergence per group (IW-69 Point 2): ridges draw up first out of bare paper,
     * framing trees/buildings follow branch by branch, then near drifts settle in, all with a calm hand-drawn breath.
     */
    fun groupScaleY(layer: PaintLayer, elapsedSec: Float, phaseOffset: Float): Float {
        if (layer == PaintLayer.SCULPTURE) {
            return 1f + sin(elapsedSec * 0.55f + phaseOffset) * (0.02f * energy(elapsedSec))
        }
        val t = elapsedSec.coerceAtLeast(0f)
        val e = energy(t)
        // Stagger arrival window: mountains draw in first, mid-ground trees/pavilion next, near foreground last.
        val (delay, span) = when (layer) {
            PaintLayer.RIDGES -> 0.4f to 5.2f
            PaintLayer.MIDDLE -> 2.1f to 6.0f
            PaintLayer.NEAR -> 3.8f to 6.4f
            PaintLayer.SCULPTURE -> 0f to 1f
        }
        val localDelay = (delay + (phaseOffset % 2.4f).coerceAtLeast(0f) * 0.55f).coerceAtMost(8.5f)
        val riseRaw = ((t - localDelay) / span).coerceIn(0f, 1f)
        val rise = riseRaw * riseRaw * (3f - 2f * riseRaw)
        // Once drawn, keep breathing calmly (never collapsing back to blank paper).
        val breath = sin(t * 0.65f + phaseOffset) * (0.08f * e * rise)
        val surge = if (t < localDelay + span) 0f else sin(t * 0.42f + phaseOffset * 0.7f) * (0.06f * e)
        return (GONE + (1f - GONE) * rise + breath + surge).coerceIn(GONE, 1.16f)
    }

    /** Gentle vertical lift/sink in metres (ridges draw cleanly up from ground level, sculpture stays planted). */
    fun layerOffsetY(layer: PaintLayer, elapsedSec: Float): Float {
        val e = energy(elapsedSec)
        return when (layer) {
            PaintLayer.RIDGES -> sin(elapsedSec * 0.36f) * (0.28f * e)
            PaintLayer.MIDDLE -> sin(elapsedSec * 0.52f - 0.8f) * (0.14f * e)
            PaintLayer.NEAR -> sin(elapsedSec * 0.68f - 1.6f) * (0.08f * e)
            PaintLayer.SCULPTURE -> 0f
        }
    }

    /**
     * Soft hand-searching ink outline tremble shift in metres (`-0.012..0.012`), independent of distance from origin.
     */
    fun inkTrembleShift(elapsedSec: Float, phase: Float = 0f): Float {
        val e = energy(elapsedSec)
        return 0.0115f * e * (0.68f * sin(elapsedSec * 1.85f + phase) + 0.32f * sin(elapsedSec * 3.1f + phase * 1.9f))
    }

    /** Multiplier (0..1) that pulls the waiting surge smoothly down to rest as the new world arrives. */
    fun gather(handover: Float): Float = 1f - smoothstep(0f, 0.45f, handover)

    /** True if the horizon rotation would be safe (always 0: the horizon never sways). */
    fun horizonSwayDeg(@Suppress("UNUSED_PARAMETER") elapsedSec: Float): Float = 0f

    /** Combines [groupScaleY] with [InkHandover] so there is no jump when the answer arrives. */
    fun blendedScaleY(layer: PaintLayer, elapsedSec: Float, weight: Float, phaseOffset: Float = 0f): Float {
        val w = weight.coerceIn(0f, 1f)
        if (w <= 1e-4f) return 1f
        val s = 1f + (groupScaleY(layer, elapsedSec, phaseOffset) - 1f) * w
        return if (abs(s - 1f) < 1e-4f) 1f else s
    }

    const val GONE = 0.004f
}
