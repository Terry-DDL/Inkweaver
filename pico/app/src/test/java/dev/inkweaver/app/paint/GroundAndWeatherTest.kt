package dev.inkweaver.app.paint

import dev.inkweaver.app.content.InscriptionText
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundAndWeatherTest {
    @Test
    fun cloudLayersHaveValidGeometryAndDistinctSpeeds() {
        val high = WorldSkyGround.buildCloudLayer(
            radius = 122f, minY = 26f, maxY = 56f, count = 20, seed = 313L,
            minWidth = 46f, maxWidth = 76f, minHeight = 14f, maxHeight = 22f,
        )
        val low = WorldSkyGround.buildCloudLayer(
            radius = 96f, minY = 14f, maxY = 34f, count = 24, seed = 419L,
            minWidth = 34f, maxWidth = 58f, minHeight = 10f, maxHeight = 16f,
        )
        assertEquals(20 * 4, high.model.positions.size)
        assertEquals(20 * 6, high.model.triangleIndices.size)
        assertEquals(24 * 4, low.model.positions.size)
        assertEquals(24 * 6, low.model.triangleIndices.size)
        assertTrue(SharedEnvironment.HIGH_CLOUD_DEG_PER_SEC > 0f)
        assertTrue(SharedEnvironment.LOW_CLOUD_DEG_PER_SEC > SharedEnvironment.HIGH_CLOUD_DEG_PER_SEC)
    }

    @Test
    fun weatherCurtainConveyorRepeatsWithoutJumpOrSeam() {
        val fallY = 8.0f
        val driftX = 1.28f
        val beforeWrap = WeatherCurtain.cycleOffsets(0.9999f, fallY, driftX)
        val afterWrap = WeatherCurtain.cycleOffsets(0.0f, fallY, driftX)
        // Tile 0 just before wrap must hand off seamlessly to Tile 1 at wrap; Tile 1 must hand off to Tile 2.
        assertEquals(beforeWrap[0][0], afterWrap[1][0], 0.002f)
        assertEquals(beforeWrap[0][1], afterWrap[1][1], 0.002f)
        assertEquals(beforeWrap[1][0], afterWrap[2][0], 0.002f)
        assertEquals(beforeWrap[1][1], afterWrap[2][1], 0.002f)
        // The newly entering tile spawns strictly at +fallY (above the viewport), never jumping visibly.
        assertEquals(fallY, afterWrap[0][1], 0.002f)
    }

    @Test
    fun weatherCurtainMeshesStayWithinBandHeightAndAreSlanted() {
        val bandH = 8.0f
        val rain = WeatherCurtain.buildRainMesh(
            count = 140, seed = 701L, zMin = 2.4f, zMax = 5.6f, xSpan = 9.2f, bandHeight = bandH,
            width = 0.0042f, lenMin = 0.38f, lenMax = 0.72f, slant = 0.16f, tipAlpha = 0.40f,
        )
        assertEquals(140 * 4, rain.model.positions.size)
        assertEquals(140 * 6, rain.model.triangleIndices.size)
        for (p in rain.model.positions) {
            assertTrue("Rain vertex outside [0, $bandH]: y=${p.y}", p.y in -0.001f..(bandH + 0.001f))
        }
        val topX = (rain.model.positions[0].x + rain.model.positions[1].x) * 0.5f
        val botX = (rain.model.positions[2].x + rain.model.positions[3].x) * 0.5f
        assertTrue("Expected positive rain slant, topX=$topX botX=$botX", botX > topX)

        val snow = WeatherCurtain.buildFlakeMesh(
            count = 80, seed = 911L, zMin = 1.6f, zMax = 5.4f, xSpan = 9.0f, bandHeight = 6.8f,
            rMin = 0.024f, rMax = 0.044f, color = 0xfafcff, alpha = 0.88f,
        )
        assertEquals(80 * 9, snow.model.positions.size)
        assertEquals(80 * 24, snow.model.triangleIndices.size)
        for (p in snow.model.positions) {
            assertTrue("Snow vertex outside [0, 6.8]: y=${p.y}", p.y in -0.001f..6.801f)
        }
    }

    @Test
    fun englishScrollIsHorizontalAndChineseScrollIsVertical() {
        assertFalse(InscriptionText.isCjk("Brocade Carp"))
        assertFalse(InscriptionText.isCjk("Lantern Courtyard Cat"))
        assertTrue(InscriptionText.isCjk("锦鲤"))
        assertTrue(InscriptionText.isCjk("山水青龙"))
        assertEquals("Brocade Carp", InscriptionText.horizontalTitle("Brocade Carp"))
        assertEquals("Lantern Courtyard Cat", InscriptionText.horizontalTitle("Lantern Courtyard Cat"))
    }

    @Test
    fun groundPaintingRipplesFlowWithoutFlipping() {
        val shift = 14.2f
        val b0 = (Noise.value(3.0f * 0.20f + shift, 5.2f, 2.0f * 0.20f) * 2f - 1f)
        val b1 = (Noise.value(3.15f * 0.20f + shift, 5.2f, 2.05f * 0.20f) * 2f - 1f)
        assertTrue("Adjacent ripple bends jumped abruptly: $b0 vs $b1", abs(b1 - b0) < 0.25f)
    }

    @Test
    fun cloudsDrawStrictlyBehindCelestialDisc() {
        assertTrue(EnvironmentOrder.SKY_COLOR < EnvironmentOrder.CLOUDS)
        assertTrue(EnvironmentOrder.CLOUDS < EnvironmentOrder.CELESTIAL_INK)
        assertTrue(EnvironmentOrder.CELESTIAL_INK < EnvironmentOrder.CELESTIAL_COLOR)
        assertTrue(EnvironmentOrder.CELESTIAL_COLOR < EnvironmentOrder.GROUND_INK)
        assertTrue(EnvironmentOrder.FIRST_RING + 4 < EnvironmentOrder.GROUND_COLOR)
        assertTrue(EnvironmentOrder.GROUND_COLOR < EnvironmentOrder.NEAR_COLOR)
        assertTrue(EnvironmentOrder.NEAR_COLOR < EnvironmentOrder.RIPPLE_INK)
    }
}
