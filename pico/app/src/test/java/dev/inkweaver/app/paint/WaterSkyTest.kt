package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.Mood
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

class WaterSkyTest {
    /** Measured on the two pictures the eye sees: the far water and the sky standing on it. */
    @Test
    fun farWaterHasTheColourOfTheSkyOnItsHorizon() {
        for (sky in SkyPanorama.entries) {
            val mood = Mood.valueOf(sky.name)
            // A sun that the painting has to be turned a long way for.
            val toward = sky.direction(sky.azimuth + 2.1f)
            val ground = WorldTextures.groundPixels(
                dev.inkweaver.app.form.Ground.WATER, MoodPalette.of(mood, Setting.WATER, dev.inkweaver.app.form.Ground.WATER),
                w = 257, h = 257, light = toward, sky = sky,
            ).first
            val expected = FloatArray(3)
            // Away from the sun, where no glint lies on the water.
            for (turn in listOf(1.6f, 2.6f, PI.toFloat(), 3.9f, 4.7f)) {
                val az = sky.azimuth + 2.1f + turn
                val x = sin(az) * 100f
                val z = -cos(az) * 100f
                val pixel = ground[
                    ((x / (2 * WorldSkyGround.GROUND_RADIUS) + 0.5f) * 256).toInt() +
                    ((z / (2 * WorldSkyGround.GROUND_RADIUS) + 0.5f) * 256).toInt() * 257
                ]
                sky.horizonToward(x, z, toward, expected)
                val got = listOf(pixel shr 16 and 0xff, pixel shr 8 and 0xff, pixel and 0xff)
                for (k in 0..2) assertEquals("$sky turned $turn channel $k", expected[k] * 255f, got[k].toFloat(), 4f)
            }
        }
    }

    /** The table of horizon colours is turned with the painting: the brightest of it lies under the sun. */
    @Test
    fun theHorizonTurnsWithTheSun() {
        val out = FloatArray(3)
        for (sky in listOf(SkyPanorama.DAWN, SkyPanorama.DUSK)) for (turn in listOf(0f, 1f, 3f, 5f)) {
            val az = sky.azimuth + turn
            val toward = sky.direction(az)
            val bright = (0 until 72).maxBy { n ->
                val at = n * PI.toFloat() / 36f
                sky.horizonToward(sin(at), -cos(at), toward, out)
                out.sum()
            } * PI.toFloat() / 36f
            val off = Math.floorMod(Math.round((bright - az) * 180f / PI.toFloat()) + 180, 360) - 180
            assertEquals("$sky at $turn: brightest $off degrees from the sun", 0f, off.toFloat(), 35f)
        }
    }
}
