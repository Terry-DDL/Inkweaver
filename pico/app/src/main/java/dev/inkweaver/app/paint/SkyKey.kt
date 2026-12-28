package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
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

/** The light position in each upper-hemisphere painting, before rotating it into a world. */
internal enum class SkyPanorama(val azimuth: Float, val elevation: Float, val discColor: Int) {
    DAWN(0.697f, 0.243f, 0xfff5df),
    NOON(0.481f, 0.669f, 0xfff8ed),
    DUSK(0.735f, 0.161f, 0xffd391),
    NIGHT(0.626f, 0.347f, 0xdce8ff);

    fun direction(az: Float = azimuth): FloatArray =
        floatArrayOf(sin(az) * cos(elevation), sin(elevation), -cos(az) * cos(elevation))

    /** Screen azimuth increases in the same sense as the dome's texture longitude. */
    fun offsetU(toward: FloatArray): Float = (atan2(toward[0], -toward[2]) - azimuth) / (2f * PI.toFloat())

    companion object {
        fun of(mood: Mood, light: SkyLight, setting: Setting?, ground: Ground, summit: Boolean = false): SkyPanorama? {
            // Above the clouds the sky is the same painting as over a meadow.
            // A summit is painted as meadow, so its ground alone does not tell.
            val cloud = ground == Ground.CLOUD || (summit && setting == Setting.AIR)
            if (setting != null && setting != Setting.LAND && !(setting == Setting.AIR && cloud)) return null
            if (ground != Ground.GRASS && ground != Ground.CLOUD) return null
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
