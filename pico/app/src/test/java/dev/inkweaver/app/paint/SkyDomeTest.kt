package dev.inkweaver.app.paint

import org.junit.Assert.assertEquals
import org.junit.Test

class SkyDomeTest {
    @Test
    fun aHemisphereTextureKeepsEveryUpperRowAndClampsBelowTheHorizon() {
        val dome = WorldSkyGround.buildSkyDome().model
        val sphere = checkNotNull(dome.uv0)
        val painted = checkNotNull(dome.uv1) { "The painted hemisphere needs its own UV channel" }
        assertEquals(sphere.size, painted.size)
        for ((full, upper) in sphere.zip(painted)) {
            assertEquals(full.x, upper.x, 0f)
            // Convert both coordinates to the row of the original upper image.
            val oldRow = (2f * (1f - full.y)).coerceAtMost(1f)
            val newRow = 1f - upper.y.coerceIn(0f, 1f)
            assertEquals(oldRow, newRow, 1e-6f)
        }
    }
}
