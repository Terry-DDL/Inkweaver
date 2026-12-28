package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Mood
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic composition blueprint derived from each drawing's seed and mood (IW-87),
 * so no two worlds share the same pine-on-left, peak-behind-head, pavilion-on-right framing.
 */
internal data class PlacePlan(
    /** `-1f` = heavy mass on left / empty right; `+1f` = heavy mass on right / empty left. */
    val heavySide: Float,
    /** Normalized sun/moon direction matching composition and cast shadows. */
    val lightDir: FloatArray,
    /** Horizon ridge height multiplier (`0.78..1.24`: low sweeping flat vs tall dramatic peaks). */
    val horizonScale: Float,
    /** Azimuth (radians) around the viewer where the far ridges part to frame the subject. */
    val openingAngle: Float,
) {
    /** Azimuth of the sun or moon around the middle: 0 is straight ahead (-z), positive to the right. */
    val sunAzimuth: Float get() = atan2(lightDir[0], -lightDir[2])

    companion object {
        fun of(seed: Long, mood: Mood, panorama: SkyPanorama? = null): PlacePlan {
            val d = Dice(seed * 7919L + 31L)
            val heavySide = if ((seed and 1L) == 0L) -1f else 1f
            // Light stands generally opposite the heavy framing mass, with organic variation per seed.
            val az = -heavySide * d.range(0.42f, 0.96f)
            val baseElev = when (mood) {
                Mood.DAWN -> 0.24f
                Mood.NOON -> 0.62f
                Mood.DUSK -> 0.16f
                Mood.NIGHT -> 0.34f
                Mood.STORM -> 0.30f
                Mood.SNOW -> 0.32f
            }
            val elev = (baseElev + d.range(-0.05f, 0.06f)).coerceIn(0.14f, 0.72f)
            val horiz = sqrt((1f - elev * elev).coerceAtLeast(0.05f))
            val lx = sin(az) * horiz
            val lz = -cos(az) * horiz
            val len = sqrt(lx * lx + elev * elev + lz * lz).coerceAtLeast(1e-6f)
            val horizonScale = d.range(0.78f, 1.24f)
            val openingAngle = d.range(-0.28f, 0.28f)
            return PlacePlan(
                heavySide = heavySide,
                lightDir = panorama?.direction(az) ?: floatArrayOf(lx / len, elev / len, lz / len),
                horizonScale = horizonScale,
                openingAngle = openingAngle,
            )
        }
    }
}
