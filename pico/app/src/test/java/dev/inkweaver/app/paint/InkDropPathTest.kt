package dev.inkweaver.app.paint

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkDropPathTest {
    @Test
    fun theDropsAreOneThinningLineAroundTheSculptureAboveTheGround() {
        val line = List(InkDropPath.COUNT, InkDropPath::drop)
        for ((a, b) in line.zipWithNext()) {
            assertTrue(hypot(a.x - b.x, a.z - b.z) in 0.1f..0.35f); assertTrue(b.scale < a.scale)
        }
        for (d in line) { assertEquals(2.75f, hypot(d.x, d.z), 1e-3f); for (t in 0..600) assertTrue(d.y + InkDropPath.height(t / 10f) in 0.8f..3.2f) }
        assertTrue("it moves slowly", InkDropPath.yaw(0f) - InkDropPath.yaw(1f) in 0.3f..1f)
    }
}
