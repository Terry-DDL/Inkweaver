package dev.inkweaver.app.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GroundBloomWeightsTest {

    @Test
    fun endpointsArePureInkAndPureColour() {
        val start = GroundBloomWeights.compute(0f)
        assertEquals(1f, start.inkWeight, 1e-4f)
        assertEquals(0f, start.colorWeight, 1e-4f)
        for (rw in start.ringWeights) {
            assertEquals(0f, rw, 1e-4f)
        }

        val end = GroundBloomWeights.compute(1f)
        assertEquals(0f, end.inkWeight, 1e-4f)
        assertEquals(1f, end.colorWeight, 1e-4f)
        for (rw in end.ringWeights) {
            assertEquals(0f, rw, 1e-4f)
        }
    }

    @Test
    fun allGroundWeightsAreContinuousAcrossEveryThreshold() {
        val steps = 500
        var prev = GroundBloomWeights.compute(0f)
        for (i in 1..steps) {
            val p = i.toFloat() / steps
            val cur = GroundBloomWeights.compute(p)
            assertTrue("inkWeight jumped at p=$p: ${prev.inkWeight} -> ${cur.inkWeight}", abs(cur.inkWeight - prev.inkWeight) <= 0.04f)
            assertTrue("colorWeight jumped at p=$p: ${prev.colorWeight} -> ${cur.colorWeight}", abs(cur.colorWeight - prev.colorWeight) <= 0.04f)
            for (r in cur.ringWeights.indices) {
                assertTrue(
                    "ring[$r] jumped at p=$p: ${prev.ringWeights[r]} -> ${cur.ringWeights[r]}",
                    abs(cur.ringWeights[r] - prev.ringWeights[r]) <= 0.04f,
                )
            }
            // Full coloured ground must completely cover ink & rings before they begin fading out.
            if (cur.inkWeight < 0.999f) {
                assertEquals("Expected full colour before fading ink/rings at p=$p", 1f, cur.colorWeight, 1e-4f)
            }
            prev = cur
        }
    }
}
