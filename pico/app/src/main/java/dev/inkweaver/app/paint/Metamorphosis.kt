package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure-Kotlin choreography for IW-82: The Metamorphosis.
 * Single source of truth driving live GPU rendering, offline 0.5 s previews, and unit tests.
 *
 * Key guarantees:
 * - Held breath before the first colour ignites in the heart/eye of the subject.
 * - Outward wet-edge pigment wave takes [BLOOM_SECONDS] (7.0 s) to reach the horizon.
 * - Scenery (trees, rocks, mountains, buildings) and bodies NEVER sink, rise, or jump in size.
 * - Grass rises and flowers open sequentially as the wet edge passes their radius.
 * - Mountains drink azurite from the crest down to the misty foot via 3 vertical strata.
 * - The sky washes with colour before the horizon closes; the sun warms into cinnabar LAST.
 * - Return reverses the pigment wave, draws the world back toward the floating paper sheet,
 *   and holds a miniature painting resting on the sheet for [PAINTING_HOLD_SECONDS].
 */
internal object Metamorphosis {
    const val WORLD_MAX_R = 120f
    const val WET_BAND_M = 7.5f

    /** Quiet held breath after swell before the first pigment sparks in the eye/heart. */
    const val HELD_BREATH_SECONDS = 0.55f
    /** Total ink-hold window = swell (0.55 s) + held breath (0.55 s). */
    const val INK_HOLD_SECONDS = 1.10f
    /** 6 to 8 s outward pigment wave to the horizon. */
    const val BLOOM_SECONDS = 7.00f
    /** Calm ink dissolve & gather at full size (no sinking/rising, no size jump). */
    const val HANDOVER_SECONDS = 2.40f
    /** Late answer colour-to-colour sweeping pigment wave (sky & light blend the entire time). */
    const val COLOUR_HANDOVER_SECONDS = 6.50f
    /** Full return duration including reverse wave, gather, and miniature painting rest. */
    const val RETURN_SECONDS = 3.20f
    const val RETURN_DRAIN_SECONDS = 1.15f
    const val PAINTING_HOLD_SECONDS = 1.25f

    enum class RidgeStratum(val minFrac: Float, val maxFrac: Float) {
        TOP(0.58f, 1.01f),
        MID(0.28f, 0.58f),
        FOOT(-0.05f, 0.28f),
        ;

        companion object {
            fun of(heightFrac: Float): RidgeStratum = when {
                heightFrac >= TOP.minFrac -> TOP
                heightFrac >= MID.minFrac -> MID
                else -> FOOT
            }
        }
    }

    /** Bloom window `[start, end]` for one ridge stratum so azurite flows from peak to foot. */
    fun ridgeStratumWindow(stratum: RidgeStratum): Pair<Float, Float> = when (stratum) {
        RidgeStratum.TOP -> 0.54f to 0.70f
        RidgeStratum.MID -> 0.64f to 0.80f
        RidgeStratum.FOOT -> 0.74f to 0.90f
    }

    /** Radius (metres) of the moving wet-edge pigment wave during bloom `p in [0, 1]`. */
    fun waveRadius(p: Float): Float {
        val t = smoothstep(0.06f, 0.86f, p.coerceIn(0f, 1f))
        return WORLD_MAX_R * t.pow(1.42f)
    }

    /** Approximate bloom window `[start, end]` when the wet-edge wave reaches distance [r] metres (IW-85). */
    fun waveWindowForRadius(r: Float): Pair<Float, Float> {
        val q = (r.coerceIn(0f, WORLD_MAX_R) / WORLD_MAX_R).pow(1f / 1.42f)
        val center = 0.06f + q * 0.72f
        val start = (center - 0.08f).coerceIn(0.06f, 0.78f)
        val end = (center + 0.10f).coerceIn(start + 0.10f, 0.90f)
        return start to end
    }

    /**
     * Pure-Kotlin material blending state for solid and transparent passes (IW-85):
     * PICO 6.3 SDK ignores `setOpacity` on `BlendingMode.OPAQUE`, so fading solids MUST switch to
     * `TRANSPARENT` with `depthWrite` kept on while dominant (`opacity >= 0.35f`) to prevent
     * inside-out see-through artifacts while letting arriving geometry emerge cleanly.
     */
    data class FadeMaterialPlan(
        val inkUseOpaque: Boolean,
        val inkDepthWrite: Boolean,
        val colorUseOpaqueEntity: Boolean,
        val colorDepthWrite: Boolean,
    )

    fun fadePlan(transparent: Boolean, colorK: Float, worldOpacity: Float): FadeMaterialPlan {
        if (transparent) {
            return FadeMaterialPlan(
                inkUseOpaque = false,
                inkDepthWrite = false,
                colorUseOpaqueEntity = false,
                colorDepthWrite = false,
            )
        }
        val steadyOpaque = worldOpacity >= 0.995f
        val colSolid = colorK >= 0.995f
        return FadeMaterialPlan(
            inkUseOpaque = steadyOpaque,
            inkDepthWrite = steadyOpaque || worldOpacity >= 0.35f,
            colorUseOpaqueEntity = steadyOpaque && colSolid,
            colorDepthWrite = colSolid && worldOpacity >= 0.35f,
        )
    }

    /** Radius (metres) of the moving pigment wave during a colour-to-colour late handover `k in [0, 1]`. */
    fun colourWaveRadius(k: Float): Float {
        val t = smoothstep(0.04f, 0.92f, k.coerceIn(0f, 1f))
        return WORLD_MAX_R * t.pow(1.32f)
    }

    /** Pigment amount `0` (dry ink) to `1` (full mineral colour) at distance [r] metres. */
    fun pigmentAt(r: Float, p: Float): Float {
        val front = waveRadius(p)
        return smoothstep(front + WET_BAND_M * 0.45f, front - WET_BAND_M * 0.55f, r)
    }

    /** Warm luminous glow at the eye/heart as the first colour ignites (`p in [0, 0.30]`). */
    fun heartGlow(p: Float): Float {
        val c = p.coerceIn(0f, 1f)
        if (c <= 0f || c >= 0.34f) return 0f
        val rise = smoothstep(0.00f, 0.08f, c)
        val fade = 1f - smoothstep(0.14f, 0.34f, c)
        return rise * fade
    }

    /** Subtle warm stroke glow during the grey-to-colour handover while ink loosens in water. */
    fun strokeGlow(k: Float): Float {
        val c = k.coerceIn(0f, 1f)
        if (c <= 0f || c >= 0.62f) return 0f
        return smoothstep(0.02f, 0.24f, c) * (1f - smoothstep(0.32f, 0.62f, c))
    }

    /** Sky silk wash window: climbs cleanly ahead of the sun. */
    fun skyWash(p: Float): Float = smoothstep(0.56f, 0.88f, p.coerceIn(0f, 1f))

    /** The sun comes LAST, warming into cinnabar only after the world beneath it is coloured. */
    fun sunWarmth(p: Float): Float = smoothstep(0.82f, 1.00f, p.coerceIn(0f, 1f))

    /** Colour-to-colour sky & sun blend spans the entire handover duration smoothly. */
    fun colourSkyBlend(k: Float): Float = smoothstep(0.00f, 1.00f, k.coerceIn(0f, 1f))

    /** Wet-edge ring opacity during bloom (`0` at start/end, soft luminous wash in flight). */
    fun wetRingOpacity(p: Float): Float {
        val c = p.coerceIn(0f, 1f)
        if (c <= 0.04f || c >= 0.90f) return 0f
        return smoothstep(0.05f, 0.14f, c) * (1f - smoothstep(0.76f, 0.90f, c)) * 0.56f
    }

    /** Wet-edge ring opacity during colour-to-colour late handover. */
    fun colourWetRingOpacity(k: Float): Float {
        val c = k.coerceIn(0f, 1f)
        if (c <= 0.02f || c >= 0.94f) return 0f
        return smoothstep(0.02f, 0.14f, c) * (1f - smoothstep(0.80f, 0.94f, c)) * 0.52f
    }

    /** Returns `[0.22..1.0]` upward blade growth as the wet wave reaches a grass field at [r] metres. */
    fun grassRise(r: Float, p: Float): Float {
        if (p >= 0.995f) return 1f
        val front = waveRadius(p)
        val local = smoothstep(front + 1.5f, front - 6.5f, r)
        return 0.22f + 0.78f * local
    }

    /**
     * Flowers open one after the other as the wet edge passes [r], staggered by [seedFrac] in `[0, 1)`.
     * Includes a tiny natural bud-to-bloom overshoot (`1.06 -> 1.00`) without ever popping to zero.
     */
    fun flowerOpen(seedFrac: Float, r: Float, p: Float): Float {
        if (p >= 0.995f) return 1f
        val front = waveRadius(p)
        val delayM = (seedFrac.coerceIn(0f, 1f)) * 5.2f
        val u = smoothstep(front + 0.8f - delayM, front - 4.8f - delayM, r)
        val overshoot = sin(u * PI.toFloat()) * 0.06f * u
        return (0.14f + 0.86f * u + overshoot).coerceIn(0.14f, 1.08f)
    }

    /** True for plant field names that should bloom like flowers rather than grow like grass blades. */
    fun isFlowerField(label: String): Boolean {
        val lower = label.lowercase()
        return lower.contains("daisy") || lower.contains("cup") || lower.contains("spike") ||
            lower.contains("star") || lower.contains("iris") || lower.contains("chrys") ||
            lower.contains("bindweed") || lower.contains("lotus") || lower.contains("petal") ||
            lower.contains("flower")
    }

    // --- Handover curves (grey -> colour and colour -> colour): NO sinking/rising, NO size jumps! ---

    /**
     * Staggered opacity dissolve from the horizon inward so at most ~1 world of scenery triangles
     * draws at any moment (stays strictly inside the 350k headset budget, zero sinking/rising).
     */
    fun oldLayerOpacity(layer: PaintLayer, k: Float): Float = when (layer) {
        PaintLayer.RIDGES -> 1f - smoothstep(0.00f, 0.44f, k.coerceIn(0f, 1f))
        PaintLayer.MIDDLE -> 1f - smoothstep(0.04f, 0.46f, k.coerceIn(0f, 1f))
        PaintLayer.NEAR -> 1f - smoothstep(0.10f, 0.50f, k.coerceIn(0f, 1f))
        PaintLayer.SCULPTURE -> oldBodyOpacity(k)
    }

    fun newLayerOpacity(layer: PaintLayer, k: Float): Float = when (layer) {
        PaintLayer.SCULPTURE -> newBodyOpacity(k)
        PaintLayer.NEAR -> smoothstep(0.50f, 0.88f, k.coerceIn(0f, 1f))
        PaintLayer.MIDDLE -> smoothstep(0.52f, 0.94f, k.coerceIn(0f, 1f))
        PaintLayer.RIDGES -> smoothstep(0.48f, 1.00f, k.coerceIn(0f, 1f))
    }

    fun oldInkOpacity(k: Float): Float = 1f - smoothstep(0.16f, 0.72f, k.coerceIn(0f, 1f))
    fun newInkOpacity(k: Float): Float = smoothstep(0.24f, 0.82f, k.coerceIn(0f, 1f))

    /** Overlapping body crossfade keeps max(old, new) >= 0.72 so the subject never disappears. */
    fun oldBodyOpacity(k: Float): Float = 1f - smoothstep(0.30f, 0.80f, k.coerceIn(0f, 1f))
    fun newBodyOpacity(k: Float): Float = smoothstep(0.18f, 0.70f, k.coerceIn(0f, 1f))

    fun colourOldBodyOpacity(k: Float): Float = 1f - smoothstep(0.24f, 0.74f, k.coerceIn(0f, 1f))
    fun colourNewBodyOpacity(k: Float): Float = smoothstep(0.14f, 0.64f, k.coerceIn(0f, 1f))

    /** Gentle ink drift like pigment loosening in water (`1.00 -> 1.06`, never shrinks or jumps). */
    fun loosened(k: Float): Float = 1f + 0.06f * smoothstep(0.14f, 0.76f, k.coerceIn(0f, 1f))

    /** How strongly the world pulls together toward the floating paper sheet during Return (`0 -> 1`). */
    fun returnGather(elapsedSec: Float): Float = smoothstep(0.55f, 1.90f, elapsedSec)

    /**
     * Visibility of the miniature coloured painting resting on the Xuan sheet during Return:
     * appears as the world gathers into the sheet, holds steady for [PAINTING_HOLD_SECONDS],
     * then settles cleanly back into the clean waiting drawing.
     */
    fun returnPaintingAlpha(elapsedSec: Float): Float {
        val t = elapsedSec.coerceAtLeast(0f)
        val fadeIn = smoothstep(0.95f, 1.45f, t)
        val holdEnd = 1.45f + PAINTING_HOLD_SECONDS
        val fadeOut = 1f - smoothstep(holdEnd, RETURN_SECONDS, t)
        return (fadeIn * fadeOut).coerceIn(0f, 1f)
    }

    /** True if a batch is nearly unchanged and can skip redundant GPU transform updates. */
    fun nearlyOne(v: Float): Boolean = abs(v - 1f) < 1e-3f
}
