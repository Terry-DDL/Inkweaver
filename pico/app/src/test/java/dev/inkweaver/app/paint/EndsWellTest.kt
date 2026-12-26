package dev.inkweaver.app.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EndsWellTest {
    @Test
    fun aFlightOfNoLengthStillHasPlaces() {
        for (length in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val flight = Flight(length)
            val at = FloatArray(3)
            flight.start(0f, 1f, -2f, 0f)
            for (n in 0..600) {
                flight.step(0.05f, true, 0f, 1.5f, 0f, 0f, -2f)
                for (s in listOf(0f, 0.3f)) {
                    flight.behind(s, at)
                    assertTrue("length $length at $n: ${at.toList()}", at.all { it.isFinite() })
                }
            }
        }
    }

    @Test
    fun aValueThatStaysIsAppliedOnce() {
        val applied = LastApplied()
        assertEquals(listOf(true, false, false, true, false, true), listOf(0f, 0f, 0f, 0.5f, 0.5f, 0f).map(applied::changes))
    }
}
