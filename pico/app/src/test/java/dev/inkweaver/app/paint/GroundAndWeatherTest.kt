package dev.inkweaver.app.paint

import org.junit.Assert.assertEquals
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
    fun weatherCurtainMeshesAreNonEmptyAndSlanted() {
        val rain = WeatherCurtain.buildRainMesh(
            count = 115, seed = 701L, zMin = 1.6f, zMax = 5.4f, xSpan = 8.5f, ySpan = 7.2f,
            width = 0.014f, lenMin = 0.42f, lenMax = 0.78f, slant = 0.16f, tipAlpha = 0.72f,
        )
        assertEquals(115 * 4, rain.model.positions.size)
        assertEquals(115 * 6, rain.model.triangleIndices.size)
        // Lower tip shifts horizontally relative to top (slant > 0).
        val topX = (rain.model.positions[0].x + rain.model.positions[1].x) * 0.5f
        val botX = (rain.model.positions[2].x + rain.model.positions[3].x) * 0.5f
        assertTrue("Expected positive rain slant, topX=$topX botX=$botX", botX > topX)

        val snow = WeatherCurtain.buildFlakeMesh(
            count = 75, seed = 911L, zMin = 1.2f, zMax = 5.4f, xSpan = 8.5f, ySpan = 6.2f,
            rMin = 0.024f, rMax = 0.044f, color = 0xfafcff, alpha = 0.88f,
        )
        assertEquals(75 * 9, snow.model.positions.size)
        assertEquals(75 * 24, snow.model.triangleIndices.size)
    }

    @Test
    fun groundPaintingRipplesFlowWithoutFlipping() {
        // Sample the continuous sea-current bend noise at two neighbouring points to prove smooth sign coherence.
        val shift = 14.2f
        val b0 = (Noise.value(3.0f * 0.20f + shift, 5.2f, 2.0f * 0.20f) * 2f - 1f)
        val b1 = (Noise.value(3.15f * 0.20f + shift, 5.2f, 2.05f * 0.20f) * 2f - 1f)
        assertTrue("Adjacent ripple bends jumped abruptly: $b0 vs $b1", kotlin.math.abs(b1 - b0) < 0.25f)
    }
}
