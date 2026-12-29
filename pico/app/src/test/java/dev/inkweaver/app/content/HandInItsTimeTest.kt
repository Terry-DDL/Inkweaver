package dev.inkweaver.app.content

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandInItsTimeTest {
    @Test
    fun theStoneWaitsForTheWorldsColourThenComesSoftlyAndGoesFirst() {
        val random = Random(System.nanoTime())
        repeat(50) {
            var share = 0f
            var bloom = 0f
            var sec = 0f
            var since = 0f
            while (bloom < 1f || share < 1f) {
                val dt = 0.005f + random.nextFloat() * 0.04f
                bloom = (bloom + dt * 0.2f).coerceAtMost(1f)
                val was = share
                share = stoneShare(share, bloom, dt)
                if (bloom < 0.5f) assertEquals("no colour of the stone before the world's own", 0f, share, 0f)
                else {
                    if (was < 1f) since += dt
                    assertTrue("softly", share - was <= dt * 1.05f)
                }
                sec += dt
                assertTrue("it comes", sec < 10f)
            }
            assertEquals("in about a second", 1f, since, 0.1f)
            assertEquals("gone as the colour drains", 0f, stoneShare(share, 0.45f, 0.02f), 0f)
        }
    }

    @Test
    fun theSealsAndTheBowlFadeWithTheDesk() {
        val random = Random(System.nanoTime())
        repeat(200) {
            val paper = random.nextFloat()
            // On the way in the ink covers all before the world shows: the desk goes, and they with it.
            assertEquals(paper, deskThingsShare(random.nextFloat() * 0.85f, paper), 0f)
            assertEquals(0f, deskThingsShare(random.nextFloat() * 0.5f, 0f), 0f)
            assertEquals(0f, deskThingsShare(0.86f + random.nextFloat() * 0.14f, paper), 0f)
        }
    }
}
