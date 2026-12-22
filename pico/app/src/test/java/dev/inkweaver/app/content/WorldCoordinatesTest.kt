package dev.inkweaver.app.content

import org.junit.Assert.assertEquals
import org.junit.Test

class WorldCoordinatesTest {

    @Test
    fun smoothstepSupportsRisingAndFallingEdges() {
        // Rising edge (edge0 < edge1)
        assertEquals(0f, smoothstep(0.2f, 0.8f, 0.0f), 1e-5f)
        assertEquals(0f, smoothstep(0.2f, 0.8f, 0.2f), 1e-5f)
        assertEquals(0.5f, smoothstep(0.2f, 0.8f, 0.5f), 1e-5f)
        assertEquals(1f, smoothstep(0.2f, 0.8f, 0.8f), 1e-5f)
        assertEquals(1f, smoothstep(0.2f, 0.8f, 1.0f), 1e-5f)

        // Falling edge (edge0 > edge1) — used by WorldTextures for soft sun, mist, and needles.
        assertEquals(1f, smoothstep(0.8f, 0.2f, 0.0f), 1e-5f)
        assertEquals(1f, smoothstep(0.8f, 0.2f, 0.2f), 1e-5f)
        assertEquals(0.5f, smoothstep(0.8f, 0.2f, 0.5f), 1e-5f)
        assertEquals(0f, smoothstep(0.8f, 0.2f, 0.8f), 1e-5f)
        assertEquals(0f, smoothstep(0.8f, 0.2f, 1.0f), 1e-5f)

        // Degenerate zero-width edge.
        assertEquals(0f, smoothstep(0.5f, 0.5f, 0.4f), 1e-5f)
        assertEquals(1f, smoothstep(0.5f, 0.5f, 0.5f), 1e-5f)
        assertEquals(1f, smoothstep(0.5f, 0.5f, 0.6f), 1e-5f)
    }
}
