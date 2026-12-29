package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** What one sky picture and its sun or moon are made of. Two worlds share them only when all of it is the same. */
internal data class SkyKey(
    val palette: MoodPalette, val light: SkyLight, val toward: List<Float>, val panorama: SkyPanorama?,
    /** The sea of cloud below the horizon, above the clouds only. */
    val sea: CloudSea? = null,
) {
    /** A painted sea has neither sun nor moon, and one surround whatever the direction. */
    companion object {
        fun of(palette: MoodPalette, light: SkyLight, toward: FloatArray, panorama: SkyPanorama? = null, sea: CloudSea? = null) =
            SkyKey(palette, light, if (palette.water != null || (light == SkyLight.NONE && sea == null)) emptyList() else toward.asList(), panorama, sea)
    }
}

/**
 * The picture of a whole sky with a sea of cloud under it: twice as wide as high, the sky above the middle and the sea
 * below. [skyBottom] is the row where the given sky ends. A painting of the sky covers only the upper half; a sky made
 * here covers all, and the sea is then laid over its lower half.
 */
internal class SeaSky(val width: Int, val height: Int, val skyBottom: Int) {
    companion object {
        fun of(skyWidth: Int, upperOnly: Boolean): SeaSky {
            val width = if (upperOnly) skyWidth else MADE_WIDE
            return SeaSky(width, width / 2, if (upperOnly) width / 4 else width / 2)
        }

        /** A sky made here is small; the sea needs more. */
        private const val MADE_WIDE = 2048
    }
}

/** The paintings of the sea of cloud, each lit from the azimuth of the sky painting it goes with. */
internal enum class CloudSea(val sky: SkyPanorama) {
    DAWN(SkyPanorama.DAWN), NOON(SkyPanorama.NOON), DUSK(SkyPanorama.DUSK), NIGHT(SkyPanorama.NIGHT), STORM(SkyPanorama.NIGHT);

    companion object {
        fun of(mood: Mood): CloudSea = when (mood) {
            Mood.DAWN -> DAWN
            Mood.NOON, Mood.SNOW -> NOON
            Mood.DUSK -> DUSK
            Mood.NIGHT -> NIGHT
            Mood.STORM -> STORM
        }
    }
}

/** Radius of the painted evening sun in radians, so that the hills can leave it free. */
internal const val EVENING_DISC = 0.060f

/** The light position in each upper-hemisphere painting, before rotating it into a world. */
internal enum class SkyPanorama(
    val azimuth: Float, val elevation: Float, val discColor: Int,
    /** The lowest hundredth of the painting in sixteen equal columns from its left edge, for the water that reflects it. */
    private val horizon: IntArray,
) {
    DAWN(0.697f, 0.243f, 0xfff5df, intArrayOf(
        0xecd19a, 0xe9cf98, 0xe8cb96, 0xe6c993, 0xe2c892, 0xe0c590, 0xe4c993, 0xe4c993,
        0xe7ca94, 0xe9cc97, 0xe9d199, 0xedd49d, 0xe7dda9, 0xefe5b2, 0xefdfac, 0xe8d8a5)),
    NOON(0.481f, 0.669f, 0xfff8ed, intArrayOf(
        0xe5dfc1, 0xe1dbbd, 0xddd9bd, 0xdad7bb, 0xd9d7bc, 0xd9d7bc, 0xdbd8bc, 0xddd9bd,
        0xe1dbbd, 0xe4dec0, 0xe6e0c2, 0xe9e4c5, 0xe8e5c6, 0xe8e5c6, 0xebe5c6, 0xe8e2c4)),
    DUSK(0.735f, 0.161f, 0xffd391, intArrayOf(
        0xedc882, 0xe9c47e, 0xe8c17c, 0xe6be7a, 0xe2bc7b, 0xe0ba78, 0xe4bd7b, 0xe4bd7b,
        0xe7c07b, 0xe9c27d, 0xe8c47e, 0xedc983, 0xe6d394, 0xf2dfa0, 0xf0db9d, 0xe5d091)),
    NIGHT(0.626f, 0.347f, 0xdce8ff, intArrayOf(
        0x567492, 0x537190, 0x506e8f, 0x506e8f, 0x4d6c8c, 0x4f6d8d, 0x4f6d8d, 0x506e8f,
        0x516f8d, 0x537190, 0x567492, 0x5a7897, 0x66829d, 0x6f8ba6, 0x6884a1, 0x5e7a97));

    fun direction(az: Float = azimuth): FloatArray =
        floatArrayOf(sin(az) * cos(elevation), sin(elevation), -cos(az) * cos(elevation))

    /** Screen azimuth increases in the same sense as the dome's texture longitude. */
    fun offsetU(toward: FloatArray): Float = (atan2(toward[0], -toward[2]) - azimuth) / (2f * PI.toFloat())

    /** Into [out] as red, green, blue: the sky on the horizon toward ([x], [z]), with the painting turned to [toward]. */
    fun horizonToward(x: Float, z: Float, toward: FloatArray, out: FloatArray) {
        // The dome's longitude starts a quarter turn from the azimuth.
        val u = (atan2(x, -z) - PI.toFloat() / 2f) / (2f * PI.toFloat()) - offsetU(toward)
        val at = (u - floor(u)) * horizon.size - 0.5f
        val i = floor(at).toInt()
        val t = at - i
        val a = horizon[Math.floorMod(i, horizon.size)]
        val b = horizon[Math.floorMod(i + 1, horizon.size)]
        for (k in 0..2) {
            val shift = 16 - 8 * k
            out[k] = ((a shr shift and 0xff) * (1f - t) + (b shr shift and 0xff) * t) / 255f
        }
    }

    /**
     * Colours this painting is multiplied by, from its top row to its lowest, at [GRADE_AT]; null leaves it as painted.
     * The evening picture is grey mauve overhead: it is turned to slate blue there, with a band of rose over the honey
     * of its horizon.
     */
    val grade: IntArray? get() = if (this == DUSK) intArrayOf(0x80b8f4, 0x8cc0f0, 0xf4c4cc, 0xffe4b4, 0xffffff) else null

    companion object {
        val GRADE_AT = floatArrayOf(0f, 0.62f, 0.79f, 0.90f, 1f)

        /** Every world above the water has these skies, whatever its ground; storm, mist and snowfall have no painting. */
        fun of(mood: Mood, light: SkyLight, setting: Setting?): SkyPanorama? {
            if (setting == Setting.UNDERWATER) return null
            return when {
                mood == Mood.DAWN && light == SkyLight.SUN -> DAWN
                mood == Mood.NOON && light == SkyLight.SUN -> NOON
                mood == Mood.DUSK && light == SkyLight.SUN -> DUSK
                mood == Mood.NIGHT && light == SkyLight.MOON -> NIGHT
                else -> null
            }
        }
    }
}
