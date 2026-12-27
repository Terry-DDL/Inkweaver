package dev.inkweaver.app.content

import dev.inkweaver.app.content.EnterWorldTimeline.Phase
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.WorldInMaking
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-49: black-and-white world in the making while waiting for the AI. */
class WorldInMakingTest {
    private fun advance(tl: EnterWorldTimeline, seconds: Float, dt: Float = 0.05f, check: () -> Unit = {}) {
        var left = seconds
        while (left > 1e-5f) {
            val step = minOf(dt, left)
            tl.tick(step)
            check()
            left -= step
        }
    }

    @Test
    fun earlyAnswerStaysPureInkThenHandsOverAndBloomsOnce() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        val gen = tl.generation
        assertTrue(tl.onWorldUploaded(gen))

        // Wait 3 s: strictly zero colour the whole time.
        advance(tl, 3.0f) {
            assertEquals("no colour before answer", 0f, tl.bloomProgress, 0f)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.isWaitingInk)
        assertTrue(tl.makingElapsedSec > 1.0f)

        // Answer arrives: skips DRAINING, goes straight into HANDING_OVER, then one bloom.
        assertTrue(tl.onChange(gen))
        assertEquals(Phase.HANDING_OVER, tl.phase)
        assertEquals(0f, tl.bloomProgress, 0f)
        advance(tl, EnterWorldTimeline.HANDOVER_SECONDS + 0.05f)
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.1f)
        assertEquals(Phase.STEADY, tl.phase)
        assertEquals(1f, tl.bloomProgress, 0f)
    }

    @Test
    fun lateAnswerAtThirtySecondsHasNoColourUntilChange() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        val gen = tl.generation
        assertTrue(tl.onWorldUploaded(gen))
        advance(tl, 30.0f) {
            assertEquals(0f, tl.bloomProgress, 0f)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.makingElapsedSec > 25f)
        assertTrue(tl.onChange(gen))
        assertEquals(Phase.HANDING_OVER, tl.phase)
        advance(tl, EnterWorldTimeline.HANDOVER_SECONDS + EnterWorldTimeline.BLOOM_SECONDS + 0.2f)
        assertEquals(Phase.STEADY, tl.phase)
    }

    @Test
    fun neverAnswersBloomsOwnWorldAfterSixtySeconds() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, 59.0f) {
            assertEquals(0f, tl.bloomProgress, 0f)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        advance(tl, 4.0f)
        assertEquals(Phase.BLOOMING, tl.phase)
        assertTrue("expected colour blooming after timeout, got ${tl.bloomProgress}", tl.bloomProgress > 0.1f)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.5f)
        assertEquals(Phase.STEADY, tl.phase)
        assertEquals(1f, tl.bloomProgress, 0f)
    }

    @Test
    fun releaseWaitOnAiFailureBloomsOwnWorldImmediately() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        val gen = tl.generation
        assertTrue(tl.onWorldUploaded(gen))
        advance(tl, 5.0f)
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.releaseWait(gen))
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.1f)
        assertEquals(Phase.STEADY, tl.phase)
    }

    @Test
    fun returnInMiddleOfWaitingInkReturnsCleanlyToPaper() {
        for (waitSec in listOf(3f, 15f, 45f)) {
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            val gen = tl.generation
            assertTrue(tl.onWorldUploaded(gen))
            advance(tl, waitSec)
            assertEquals(Phase.WAITING_INK, tl.phase)
            tl.onReturn()
            assertEquals(Phase.RETURNING, tl.phase)
            assertFalse(tl.onChange(gen))
            advance(tl, EnterWorldTimeline.RETURN_SECONDS + 0.1f, dt = EnterWorldTimeline.MAX_RETURN_STEP_SECONDS)
            assertEquals(Phase.PAPER, tl.phase)
            assertEquals(0f, tl.makingElapsedSec, 0f)
            assertFalse(tl.waitForAi)
        }
    }

    @Test
    fun theSceneryComesOutOfTheMistWithoutEverGoingBackOrJumping() {
        for (layer in PaintLayer.entries) {
            var before = WorldInMaking.reveal(layer, 0f)
            var t = 0f
            while (t < 60f) {
                t += 0.05f
                val now = WorldInMaking.reveal(layer, t)
                assertTrue("$layer goes back at $t", now >= before)
                assertTrue("$layer jumps at $t", now - before < 0.02f)
                before = now
            }
            assertEquals("$layer is whole after the wait", 1f, before, 1e-4f)
        }
        assertEquals("the ranges never leave the person", 1f, WorldInMaking.reveal(PaintLayer.RIDGES, 0f), 0f)
        assertEquals(0f, WorldInMaking.reveal(PaintLayer.NEAR, 0f), 0f)
        assertEquals(0.012f, WorldInMaking.towards(0f, 1f), 1e-6f)
        assertEquals(1f, WorldInMaking.towards(0.999f, 1f), 1e-6f)
    }

    @Test
    fun inInkBladesAreFaintAndInColourWhole() {
        assertTrue(WorldInMaking.inkShare(flower = false, bloom = 0f) < 0.5f)
        assertEquals(0f, WorldInMaking.inkShare(flower = true, bloom = 0f), 0f)
        for (flower in listOf(true, false)) assertEquals(1f, WorldInMaking.inkShare(flower, 1f), 1e-6f)
    }

    @Test
    fun theLinesOfTheBeingBreatheCalmly() {
        assertEquals(1f, WorldInMaking.energy(0f), 1e-4f)
        assertTrue(WorldInMaking.energy(30f) < WorldInMaking.energy(0f))
        assertTrue(WorldInMaking.energy(600f) >= 0.37f)
        var previous = WorldInMaking.inkTrembleShift(0f)
        var t = 0f
        while (t < 60f) {
            val tr = WorldInMaking.inkTrembleShift(t)
            assertTrue("tremble shift too large: $tr", tr in -0.012f..0.012f)
            assertTrue("tremble flickers too fast", abs(tr - previous) < 0.005f)
            previous = tr
            t += 0.05f
        }
        assertEquals(1f, WorldInMaking.gather(0f), 1e-4f)
        assertEquals(0f, WorldInMaking.gather(0.5f), 1e-4f)
    }
}
