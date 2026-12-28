package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-32D: sharp procedural sun/moon disc mesh replacing the pixelated sky-bitmap disc. */
class SkyCelestialTest {

    @Test
    fun noneLightBuildsNoDisc() {
        assertNull(SkyCelestial.buildDisc(Mood.DAWN, SkyLight.NONE, MoodPalette.of(Mood.DAWN), inkOnly = false))
    }

    @Test
    fun sunAndMoonDiscsAreHighResolutionRoundAndFadeGlowToZero() {
        for (mood in Mood.entries) for (light in listOf(SkyLight.SUN, SkyLight.MOON)) for (ink in listOf(false, true)) {
            val data = SkyCelestial.buildDisc(mood, light, MoodPalette.of(mood), inkOnly = ink)
            assertNotNull("$mood/$light/$ink", data)
            val m = data!!.model
            assertTrue("smooth rim segment count", m.positions.size == 1 + SkyCelestial.SEGMENTS * 4)
            assertEquals(SkyCelestial.SEGMENTS * 21, m.triangleIndices.size)
            val cols = m.colors!!
            // Centre is solid/opaque; outer glow ring (every 4th vertex after index 0) fades to alpha 0.
            assertTrue(cols[0].alpha > 0.8f)
            for (i in 0 until SkyCelestial.SEGMENTS) {
                val outer = cols[1 + i * 4 + 3]
                assertEquals(0f, outer.alpha, 1e-4f)
            }
            // Bounds centre lies on SUN_DIR at CELESTIAL_DIST.
            val c = data.bounds.center
            val len = sqrt(c.x * c.x + c.y * c.y + c.z * c.z)
            assertTrue("distance matches CELESTIAL_DIST", abs(len - SkyCelestial.CELESTIAL_DIST) < 0.01f)
            val dir = SkyCelestial.sunDirFor(mood)
            assertTrue("aligns with sunDirFor($mood)", abs(c.x / len - dir[0]) < 1e-3f && abs(c.y / len - dir[1]) < 1e-3f)
        }
    }

    @Test
    fun nightMoonIsCoolSilverWithTightHalo() {
        val data = SkyCelestial.buildDisc(Mood.NIGHT, SkyLight.MOON, MoodPalette.NIGHT, inkOnly = false)!!
        val core = data.model.colors!![0]
        assertTrue("moon should be cool silver-white, not yellow ($core)", core.blue >= core.red && core.blue >= core.green)
        val glow = data.model.colors!![1 + 2]
        assertTrue("moon halo should stay faint (alpha=${glow.alpha})", glow.alpha <= 0.12f)
        val moonOuter = data.model.positions[1 + 3]
        val mc = data.bounds.center
        val moonHalf = sqrt((moonOuter.x - mc.x) * (moonOuter.x - mc.x) + (moonOuter.y - mc.y) * (moonOuter.y - mc.y) + (moonOuter.z - mc.z) * (moonOuter.z - mc.z))
        val sunData = SkyCelestial.buildDisc(Mood.NOON, SkyLight.SUN, MoodPalette.NOON, inkOnly = false)!!
        val sunOuter = sunData.model.positions[1 + 3]
        val sc = sunData.bounds.center
        val sunHalf = sqrt((sunOuter.x - sc.x) * (sunOuter.x - sc.x) + (sunOuter.y - sc.y) * (sunOuter.y - sc.y) + (sunOuter.z - sc.z) * (sunOuter.z - sc.z))
        assertTrue("moon halo ($moonHalf) should be tighter than sun halo ($sunHalf)", moonHalf < sunHalf)
    }
    @Test
    fun approvedPanoramasMoveTheGlowAndDiscToThePlansLight() {
        val cases = listOf(
            Triple(Mood.DAWN, SkyLight.SUN, 0.243f),
            Triple(Mood.NOON, SkyLight.SUN, 0.669f),
            Triple(Mood.DUSK, SkyLight.SUN, 0.161f),
            Triple(Mood.NIGHT, SkyLight.MOON, 0.347f),
        )
        for ((mood, light, elevation) in cases) {
            val panorama = checkNotNull(SkyPanorama.of(mood, light, Setting.LAND))
            for (seed in listOf(14L, 53L, 96L, 127L)) {
                val plan = PlacePlan.of(seed, mood, panorama)
                val original = PlacePlan.of(seed, mood)
                assertEquals(original.sunAzimuth, plan.sunAzimuth, 1e-5f)
                val data = SkyCelestial.buildDisc(mood, light, MoodPalette.of(mood), false,
                    dir = plan.lightDir, paintedColor = panorama.discColor)!!
                val center = data.bounds.center
                val distance = SkyCelestial.CELESTIAL_DIST
                assertEquals(elevation, asin(center.y / distance), 1e-5f)
                val azimuth = atan2(center.x, -center.z)
                assertEquals(azimuth, panorama.azimuth + panorama.offsetU(plan.lightDir) * (2f * PI.toFloat()), 1e-5f)
                if (light == SkyLight.SUN) {
                    val core = data.model.colors!![0]
                    assertTrue(core.red >= core.green && core.green >= core.blue && core.green > 0.60f)
                }
            }
            assertNull(SkyPanorama.of(mood, SkyLight.NONE, Setting.LAND))
            // Land, water, the legacy worlds that name no setting and the air above: one sky each.
            for (setting in listOf(Setting.WATER, Setting.AIR, null)) assertEquals(panorama, SkyPanorama.of(mood, light, setting))
            assertNull(SkyPanorama.of(mood, light, Setting.UNDERWATER))
            assertNull(SkyPanorama.of(Mood.STORM, light, Setting.WATER))
            assertNull(SkyPanorama.of(Mood.SNOW, light, Setting.LAND))
        }
    }

}
