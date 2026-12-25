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
     * Per-group vertical build scale so different batches/fields rise and sink independently in slow waves.
     * In any two moments 2 s apart the difference is unmistakable at a glance.
     */
    fun groupScaleY(layer: PaintLayer, elapsedSec: Float, phaseOffset: Float): Float {
        if (layer == PaintLayer.SCULPTURE) {
            return 1f + sin(elapsedSec * 0.55f + phaseOffset) * (0.02f * energy(elapsedSec))
        }
        val t = elapsedSec.coerceAtLeast(0f)
        // Gradually more of the world stays visible, while still surging cleanly down and back up.
        val settle = (t / SETTLE_SECONDS).coerceIn(0f, 1f)
        val (speed, basePhase) = when (layer) {
            PaintLayer.RIDGES -> 0.58f to -0.9f
            PaintLayer.MIDDLE -> 0.78f to -2.2f
            PaintLayer.NEAR -> 0.96f to -3.4f
            PaintLayer.SCULPTURE -> 0.55f to 0f
        }
        val raw = sin(t * speed + basePhase + phaseOffset)
        val floor = 0.004f + 0.16f * settle
        val crest = 1.05f + 0.10f * (1f - settle)
        // Ease wave so parts linger briefly while absent and briefly while full.
        val shaped = ((raw + 0.15f) / 1.15f).coerceIn(0f, 1f)
        val smooth = shaped * shaped * (3f - 2f * shaped)
        return (floor + (crest - floor) * smooth).coerceIn(GONE, 1.25f)
    }

    /** Gentle vertical lift/sink in metres (ridges draw cleanly up from ground level, sculpture stays planted). */
    fun layerOffsetY(layer: PaintLayer, elapsedSec: Float): Float {
        val e = energy(elapsedSec)
        return when (layer) {
            PaintLayer.RIDGES -> sin(elapsedSec * 0.42f) * (0.35f * e)
            PaintLayer.MIDDLE -> sin(elapsedSec * 0.62f - 0.8f) * (0.18f * e)
            PaintLayer.NEAR -> sin(elapsedSec * 0.82f - 1.6f) * (0.10f * e)
            PaintLayer.SCULPTURE -> 0f
        }
    }

    /**
     * Soft outline tremble shift in metres (`-0.012..0.012`), independent of distance from the world origin so distant
     * trees and stones never get their black outline pushed in front of their body (IW-52).
     */
    fun inkTrembleShift(elapsedSec: Float, phase: Float = 0f): Float {
        val e = energy(elapsedSec)
        return 0.011f * e * sin(elapsedSec * 1.9f + phase)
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
