package dev.inkweaver.app.content

import dev.inkweaver.app.content.EnterWorldTimeline.Phase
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

    /** Offers the answer in every frame, as the driver does, and says how long it was until it was taken. */
    private fun answer(tl: EnterWorldTimeline, gen: Int): Float {
        var waited = 0f
        while (!tl.onChange(gen)) {
            tl.tick(0.02f); waited += 0.02f
            assertEquals(0f, tl.bloomProgress, 0f)
            assertTrue("never taken", waited < 10f)
        }
        assertTrue("taken before the world was made", tl.makingSec >= WorldInMaking.END)
        return waited
    }

    @Test
    fun earlyAnswerStaysPureInkThenHandsOverAndBloomsOnce() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        val gen = tl.generation
        assertTrue(tl.onWorldUploaded(gen))

        // Wait 3 s: strictly zero colour the whole time.
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 3.0f) {
            assertEquals("no colour before answer", 0f, tl.bloomProgress, 0f)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.isWaitingInk)
        assertTrue(tl.makingElapsedSec > 1.0f)

        // The answer arrives early: the rest runs up, the world holds its breath, then it changes.
        val took = answer(tl, gen)
        assertTrue("run up and breath took $took s", took in 2.5f..3.2f)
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
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 30.0f) {
            assertEquals(0f, tl.bloomProgress, 0f)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.makingElapsedSec > 25f)
        assertTrue(answer(tl, gen) <= 3.2f)
        assertEquals(Phase.HANDING_OVER, tl.phase)
        advance(tl, EnterWorldTimeline.HANDOVER_SECONDS + EnterWorldTimeline.BLOOM_SECONDS + 0.2f)
        assertEquals(Phase.STEADY, tl.phase)
    }

    @Test
    fun neverAnswersBloomsOwnWorldAfterSixtySeconds() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 60.0f) {
            assertEquals(0f, tl.bloomProgress, 0f)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        advance(tl, 5.0f)
        assertEquals(Phase.BLOOMING, tl.phase)
        assertTrue("expected colour blooming after timeout, got ${tl.bloomProgress}", tl.bloomProgress > 0.1f)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.5f)
        assertEquals(Phase.STEADY, tl.phase)
        assertEquals(1f, tl.bloomProgress, 0f)
    }

    @Test
    fun anAiFailureFinishesTheWorldAndThenColoursIt() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        val gen = tl.generation
        assertTrue(tl.onWorldUploaded(gen))
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 5f)
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.releaseWait(gen))
        advance(tl, 2.4f)
        assertEquals("still making or holding its breath", Phase.WAITING_INK, tl.phase)
        advance(tl, 0.8f)
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.1f)
        assertEquals(Phase.STEADY, tl.phase)
    }

    @Test
    fun returnInMiddleOfWaitingInkReturnsCleanlyToPaper() {
        for (waitSec in listOf(0.3f, 2.5f, 7f, 20f, 50f, 66f)) {
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            val gen = tl.generation
            assertTrue(tl.onWorldUploaded(gen))
            advance(tl, waitSec)
            tl.onReturn()
            assertEquals(Phase.RETURNING, tl.phase)
            assertFalse(tl.onChange(gen))
            advance(tl, EnterWorldTimeline.RETURN_SECONDS + 0.1f, dt = EnterWorldTimeline.MAX_RETURN_STEP_SECONDS)
            assertEquals(Phase.PAPER, tl.phase)
            assertEquals(0f, tl.makingElapsedSec, 0f)
            assertEquals(0f, tl.makingSec, 0f)
            assertEquals(0f, tl.waySec, 0f)
            assertFalse(tl.waitForAi)
        }
    }

    @Test
    fun theWorldOnlyEverGrowsAndTheBigStepsComeFirst() {
        var front = 0f
        var t = 0f
        while (t < 90f) {
            val now = WorldInMaking.front(t)
            assertTrue("the ink goes back at $t", now >= front)
            front = now
            t += 0.05f
        }
        assertEquals(WorldInMaking.GROUND_REACH, front, 1e-3f)
        val blows = WorldInMaking.BLOWS
        assertEquals("in order of time", blows.sortedBy { it.atSec }, blows)
        for (from in 0 until 70 step 10) assertTrue("nothing new after $from s", blows.any { it.atSec > from && it.atSec <= from + 10 })
        for ((a, b) in blows.filter { it.atSec <= 35f }.zipWithNext()) assertTrue("still between ${a.atSec} and ${b.atSec}", b.atSec - a.atSec <= 3f)
        assertTrue(blows.last { it.atSec <= 35f }.atSec >= 32f)
        val greatest = blows.filter { it.strength == blows.maxOf { b -> b.strength } }
        assertEquals(listOf(WorldInMaking.Part.RANGE, WorldInMaking.Part.SKY_WASH), greatest.map { it.part })
        assertTrue(greatest[0].atSec in 11f..13f && greatest[1].atSec in 23f..25f)
        assertTrue(blows.filter { it.atSec > 35f }.maxOf { it.strength } < blows.filter { it.atSec <= 35f }.minOf { it.strength })
    }

    @Test
    fun aRangeOvershootsAndSettlesAndTheShudderDiesAway() {
        assertEquals(0f, WorldInMaking.rise(1f, 2f), 0f)
        assertTrue((0..30).maxOf { WorldInMaking.rise(2f + it * 0.05f, 2f) } > 1.02f)
        assertEquals(1f, WorldInMaking.rise(3.5f, 2f), 1e-6f)
        val blow = WorldInMaking.BLOWS.first()
        assertTrue((1..10).any { abs(WorldInMaking.tremble(blow.atSec + it * 0.02f, 0f)) > 0.2f })
        assertEquals("it has not reached 30 m yet", 0f, WorldInMaking.tremble(blow.atSec + 0.2f, 30f), 0f)
        assertEquals(0f, WorldInMaking.tremble(100f, 0f), 0f)
    }

    @Test
    fun theScrollPassesAtOneAndAHalfMetresOrMoreAndCloses() {
        var front = 0f
        var s = 0f
        while (s <= EnterWorldTimeline.WAY_IN_SECONDS) {
            val radius = ScrollMotion.RADIUS * ScrollMotion.scale(s)
            assertTrue("nearer than the sheet at $s", radius >= 1.3f)
            val now = ScrollMotion.front(s)
            assertTrue("the paper rolls up again at $s", now >= front || s > ScrollMotion.CLOSED_AT && now > Math.PI - 0.2)
            // Once paper is beside the person it is at arm's length and more.
            if (now > ScrollMotion.HALF_SHEET + 0.01f) assertTrue("near paper at $s: $radius", radius >= 1.5f)
            front = now
            s += 0.02f
        }
        assertEquals(Math.PI.toFloat(), front, 1e-3f)
        assertEquals(Math.PI.toFloat(), ScrollMotion.front(ScrollMotion.CLOSED_AT), 1e-3f)
    }

    @Test
    fun theRangesStandUpFarthestFirstAndThePaperTearsFromTheMiddle() {
        var out = 0f
        while (out <= 1f) {
            for (layer in 0..1) assertTrue("a nearer range leads at $out", ScrollMotion.standing(layer, 2.3f, out) >= ScrollMotion.standing(layer + 1, 2.3f, out))
            assertTrue(ScrollMotion.paperLeft(0.3f, out) <= ScrollMotion.paperLeft(2.8f, out))
            out += 0.02f
        }
        for (layer in 0..2) assertEquals(1f, ScrollMotion.standing(layer, 4.5f, 1f), 1e-4f)
        assertEquals(0f, ScrollMotion.paperLeft(Math.PI.toFloat(), 1f), 0f)
        for (side in 0..1) for (layer in 0..2) for (i in 0..100) {
            assertTrue(ScrollPainting.crest(side, layer, i / 100f) > ScrollPainting.FOOT[layer])
        }
    }

    @Test
    fun inInkBladesAreFaintAndInColourWhole() {
        assertTrue(WorldInMaking.inkShare(flower = false, bloom = 0f) < 0.5f)
        assertEquals(0f, WorldInMaking.inkShare(flower = true, bloom = 0f), 0f)
        for (flower in listOf(true, false)) assertEquals(1f, WorldInMaking.inkShare(flower, 1f), 1e-6f)
    }

    @Test
    fun theLinesOfTheBeingBreatheCalmly() {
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
