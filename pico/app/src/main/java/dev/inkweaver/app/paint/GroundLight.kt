package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import kotlin.math.hypot

/**
 * Broad patches of sun and shade on dry land. Plants choose their colours by [sun], and the renderer multiplies the
 * ground picture by [tint], so that both show the same patches.
 */
class GroundLight internal constructor(ground: Ground, palette: MoodPalette, seed: Long) {
    private val tone = Painter.rgb(palette.tone)
    private val shade = when (ground) {
        Ground.SNOW -> floatArrayOf(0.86f, 0.92f, 0.98f)
        // Pale ochre Silk Road desert sunlight and shade — halfway between chalk white and strong yellow (IW-76 PM).
        Ground.SAND -> floatArrayOf(0.98f, 0.97f, 1.00f)
        else -> floatArrayOf(0.78f, 0.87f, 0.88f)
    }
    private val bright = when (ground) {
        Ground.SNOW -> floatArrayOf(1.03f, 1.01f, 0.98f)
        Ground.SAND -> floatArrayOf(1.10f, 1.08f, 1.04f)
        else -> floatArrayOf(1.08f, 1.06f, 1.00f)
    }
    private val shift = Dice(seed * 13 + 5).range(0f, 400f)

    /** 0 in full shade, 1 in full sun. Patches are 5 to 10 m wide and even out in the distance. */
    fun sun(x: Float, z: Float): Float {
        val n = Noise.value(x * 0.15f + shift, 3.7f, z * 0.19f + shift) * 0.72f + Noise.value(x * 0.42f + shift, 8.1f, z * 0.5f) * 0.28f
        return Painter.mix(Painter.step(0.36f, 0.62f, n), 0.55f, Painter.step(28f, 60f, hypot(x, z)))
    }

    /** Factors for the sRGB red, green and blue of the ground picture. They include the tone of the mood. */
    fun tint(x: Float, z: Float, out: FloatArray = FloatArray(3)): FloatArray {
        val s = sun(x, z)
        for (k in 0..2) out[k] = Painter.mix(shade[k], bright[k], s) * tone[k]
        return out
    }

    /** The same for the ink version: a pale wash in the shade. */
    fun ink(x: Float, z: Float): Float = Painter.mix(0.94f, 1f, sun(x, z))

    /** The sunny or the shaded one of two plants, with a ragged edge between light and shade. */
    internal fun <T> pick(pair: Pair<T, T>, x: Float, z: Float, dice: Dice) = if (sun(x, z) + dice.range(-0.18f, 0.18f) > 0.5f) pair.first else pair.second
}
