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

    /** Vertical breathing scale of a layer (`>= 0.25f`). Calm in the middle, stronger further out. */
    fun layerScaleY(layer: PaintLayer, elapsedSec: Float): Float {
        val e = energy(elapsedSec)
        val wave = when (layer) {
            PaintLayer.RIDGES -> sin(elapsedSec * 0.42f) * (0.20f * e)
            PaintLayer.MIDDLE -> sin(elapsedSec * 0.68f - 1.1f) * (0.24f * e)
            PaintLayer.NEAR -> sin(elapsedSec * 0.92f - 2.0f) * (0.28f * e)
            PaintLayer.SCULPTURE -> sin(elapsedSec * 0.50f) * (0.015f * e)
        }
        return (1f + wave).coerceIn(0.25f, 1.35f)
    }

    /** Gentle vertical lift/sink in metres (zero for ridges so the horizon never jumps, calm for sculpture). */
    fun layerOffsetY(layer: PaintLayer, elapsedSec: Float): Float {
        val e = energy(elapsedSec)
        return when (layer) {
            PaintLayer.RIDGES -> sin(elapsedSec * 0.35f) * (0.18f * e)
            PaintLayer.MIDDLE -> sin(elapsedSec * 0.58f - 0.8f) * (0.10f * e)
            PaintLayer.NEAR -> sin(elapsedSec * 0.80f - 1.6f) * (0.06f * e)
            PaintLayer.SCULPTURE -> 0f
        }
    }

    /**
     * Soft outline tremble scale (`1.0 .. 1.018`), oscillating slowly (~1.9 Hz) as if redrawn by hand without flickering.
     */
    fun inkTrembleScale(elapsedSec: Float, phase: Float = 0f): Float {
        val e = energy(elapsedSec)
        val wobble = 0.5f + 0.5f * sin(elapsedSec * 1.9f + phase)
        return 1f + 0.016f * e * wobble
    }

    /** Multiplier (0..1) that pulls the waiting surge smoothly down to rest as the new world arrives. */
    fun gather(handover: Float): Float = 1f - smoothstep(0f, 0.45f, handover)

    /** True if the horizon rotation would be safe (always 0: the horizon never sways). */
    fun horizonSwayDeg(@Suppress("UNUSED_PARAMETER") elapsedSec: Float): Float = 0f

    /** Combines [layerScaleY] with [InkHandover] so there is no jump when the answer arrives. */
    fun blendedScaleY(layer: PaintLayer, elapsedSec: Float, weight: Float): Float {
        val w = weight.coerceIn(0f, 1f)
        if (w <= 1e-4f) return 1f
        val s = 1f + (layerScaleY(layer, elapsedSec) - 1f) * w
        return if (abs(s - 1f) < 1e-4f) 1f else s
    }
}
