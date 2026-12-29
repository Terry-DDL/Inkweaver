package dev.inkweaver.app.content

import dev.inkweaver.app.content.EnterWorldTimeline.Phase
import dev.inkweaver.app.paint.InkHandover
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.inkShare
import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-49: black-and-white world in the making while waiting for the AI. */
class WayInTest {
    @get:org.junit.Rule val seedSaid = TestSeed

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
        assertTrue("taken before the paper had wound", tl.waySec >= EnterWorldTimeline.OPEN_SECONDS)
        return waited
    }

    /** From the answer: the true world comes up in ink, then gets its colour, once. */
    private fun comesUp(tl: EnterWorldTimeline) {
        advance(tl, EnterWorldTimeline.HANDOVER_SECONDS + 0.05f) { assertEquals(0f, tl.bloomProgress, 0f) }
        assertEquals(Phase.SWELL_AND_HOLD, tl.phase)
        advance(tl, EnterWorldTimeline.INK_HOLD_SECONDS + 0.05f)
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.1f)
        assertEquals(Phase.STEADY, tl.phase)
        assertEquals(1f, tl.worldOpacity, 0f)
        assertEquals(0f, tl.windOpacity, 0f)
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

        answer(tl, gen)
        assertEquals(Phase.HANDING_OVER, tl.phase)
        comesUp(tl)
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
        assertEquals(0f, answer(tl, gen), 0f)
        assertEquals(Phase.HANDING_OVER, tl.phase)
        comesUp(tl)
    }

    @Test
    fun neverAnswersBloomsOwnWorldAfterSixtySeconds() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, EnterWorldTimeline.OPEN_SECONDS + 60.0f) {
            assertEquals(0f, tl.bloomProgress, 0f)
            assertTrue("the own world stays in ink behind the paper", tl.worldOpacity <= EnterWorldTimeline.INK_WAIT_MOST)
        }
        assertEquals(Phase.WAITING_INK, tl.phase)
        advance(tl, 2.0f + EnterWorldTimeline.INK_HOLD_SECONDS + 0.5f)
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.5f)
        assertEquals(Phase.STEADY, tl.phase)
        assertEquals(1f, tl.bloomProgress, 0f)
    }

    @Test
    fun anAiFailureShowsTheOwnWorldAndColoursIt() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        val gen = tl.generation
        assertTrue(tl.onWorldUploaded(gen))
        advance(tl, 5f)
        assertEquals(Phase.WAITING_INK, tl.phase)
        assertTrue(tl.releaseWait(gen))
        advance(tl, 0.1f)
        assertEquals(Phase.SWELL_AND_HOLD, tl.phase)
        advance(tl, EnterWorldTimeline.INK_HOLD_SECONDS)
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS + 0.1f)
        assertEquals(Phase.STEADY, tl.phase)
    }

    /** Any answer after 0 to 60 s, or none: the paper is there while nothing is, and nothing jumps. */
    @Test
    fun withAnyDelayThePaperWindsUntilTheWorldIsThereWithoutACut() {
        val random = Random(TestSeed.value)
        repeat(40) { run ->
            val delay = random.nextFloat() * 60f
            val load = random.nextFloat() * 4f
            val answers = random.nextInt(4) != 0
            val said = "seed ${TestSeed.value} run $run delay $delay load $load answers $answers"
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            val gen = tl.generation
            var t = 0f
            var wound = 0f
            var seen = 0f
            var cover = 1f
            var taken = false
            while (tl.phase != Phase.STEADY) {
                if (tl.phase == Phase.ENTERING_BUILD && t >= load) tl.onWorldUploaded(gen)
                if (!taken && t >= delay) taken = if (answers) tl.onChange(gen) else tl.releaseWait(gen)
                tl.tick(0.02f); t += 0.02f
                assertTrue("$said: the winding stands at $t", tl.waySec > wound)
                assertTrue("$said: the world goes back at $t", tl.worldOpacity >= seen)
                assertTrue("$said: the world cuts in at $t", tl.worldOpacity - seen < 0.05f)
                assertTrue("$said: the paper returns or cuts at $t", tl.windOpacity <= cover && cover - tl.windOpacity < 0.05f)
                if (tl.worldOpacity < 0.5f) assertEquals("$said: nothing but sheet at $t", 1f, tl.windOpacity, 0f)
                if (t < minOf(delay, 60f)) assertTrue("$said: clear before the answer at $t", tl.worldOpacity <= EnterWorldTimeline.INK_WAIT_MOST)
                wound = tl.waySec; seen = tl.worldOpacity; cover = tl.windOpacity
                assertTrue("$said: never ends", t < 80f)
            }
            assertEquals(said, 0f, tl.windOpacity, 0f)
        }
    }

    /** One picture every two seconds: however long the wait, each shows more of the person's own world than the last. */
    @Test
    fun whileTheAnswerIsAwaitedEveryPictureShowsMoreOfTheOwnWorld() {
        val random = Random(TestSeed.value)
        repeat(20) { run ->
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            advance(tl, random.nextFloat() * 6f)
            assertTrue(tl.onWorldUploaded(tl.generation))
            // From the first sight on: before it, both worlds stay unseen.
            advance(tl, maxOf(0f, EnterWorldTimeline.OPEN_SECONDS - tl.waySec) + 0.05f)
            var before = tl.worldOpacity
            repeat(22) { picture ->
                advance(tl, 2f)
                val said = "seed ${TestSeed.value} run $run picture $picture: ${tl.worldOpacity} after $before"
                assertTrue(said, tl.worldOpacity > before + 0.003f && tl.worldOpacity <= EnterWorldTimeline.INK_WAIT_MOST)
                assertTrue(said, tl.paperOpacity <= 1f - tl.worldOpacity + 1e-6f)
                before = tl.worldOpacity
            }
            assertTrue("half clear in the end: $before", before >= 0.5f)
        }
    }

    /** The upload takes 20 seconds: from the third turn on, every picture still shows the desk fainter and the hills clearer. */
    @Test
    fun whileTheWorldIsStillBuiltTheDeskFadesAndTheHillsGrow() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        advance(tl, EnterWorldTimeline.OPEN_SECONDS)
        var paper = tl.paperOpacity
        var hills = CocoonMotion.hills(tl.waySec)
        repeat(8) { picture ->
            advance(tl, 2.5f)
            val said = "picture $picture at ${tl.waySec}"
            assertEquals(said, EnterWorldTimeline.Phase.ENTERING_BUILD, tl.phase)
            assertTrue("$said: the desk stands at ${tl.paperOpacity}", tl.paperOpacity < paper - 0.05f)
            assertTrue("$said: the hills stand at ${CocoonMotion.hills(tl.waySec)}", CocoonMotion.hills(tl.waySec) > hills + 0.01f)
            paper = tl.paperOpacity
            hills = CocoonMotion.hills(tl.waySec)
        }
        // The upload ends: nothing jumps back.
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, 0.1f)
        assertTrue("the desk comes back: ${tl.paperOpacity} after $paper", tl.paperOpacity <= paper)
        // Back from here brings the desk back softly.
        var before = tl.paperOpacity
        tl.onReturn()
        while (tl.phase == EnterWorldTimeline.Phase.RETURNING) {
            tl.tick(1f / 60f)
            assertTrue("the desk cuts", abs(tl.paperOpacity - before) < 0.08f)
            before = tl.paperOpacity
        }
        assertEquals(1f, tl.paperOpacity, 0f)
    }

    @Test
    fun aWorldNeverSeenInInkTakesThreeSecondsToComeThrough() {
        val tl = EnterWorldTimeline()
        tl.onEnter()
        assertTrue(tl.onWorldUploaded(tl.generation))
        advance(tl, EnterWorldTimeline.OPEN_SECONDS + 1.7f)
        assertTrue("there too soon: ${tl.worldOpacity}", tl.worldOpacity < 0.8f)
        assertEquals(0f, tl.bloomProgress, 0f)
        advance(tl, EnterWorldTimeline.UNSEEN_INK_SECONDS)
        assertEquals(1f, tl.worldOpacity, 0f)
        assertTrue(tl.bloomProgress > 0f)
    }

    /** An answer before anything is seen takes the own world's place, whether that was still going up or stood unseen. */
    @Test
    fun anAnswerBeforeAnythingIsSeenBringsTheFirstWorldSeen() {
        for (uploaded in listOf(false, true)) {
            val tl = EnterWorldTimeline()
            tl.onEnter()
            advance(tl, EnterWorldTimeline.OPEN_SECONDS)
            tl.waitForAi = true
            if (uploaded) assertTrue(tl.onWorldUploaded(tl.generation))
            assertTrue("uploaded=$uploaded", tl.takeBack())
            tl.waitForAi = false
            advance(tl, 1f)
            assertEquals("the own world is seen: uploaded=$uploaded", 0f, tl.worldOpacity, 0f)
            assertTrue(tl.onWorldUploaded(tl.generation))
            advance(tl, 1f)
            assertTrue(tl.worldOpacity > 0f && !tl.isWaitingInk)
            assertTrue("seen, so it stays", !tl.takeBack())
        }
        val own = EnterWorldTimeline()
        own.onEnter(waitForAi = true)
        assertTrue(own.onWorldUploaded(own.generation))
        advance(own, EnterWorldTimeline.OPEN_SECONDS + 1f)
        assertTrue("the own world is seen: it gives way softly, not by being taken back", !own.takeBack())
    }

    /** An answer at any moment before the first turns are over takes the first place, cached own world or not. */
    @Test
    fun anAnswerAtAnyMomentBeforeTheFirstSightTakesTheOwnWorldsPlace() {
        val random = Random(TestSeed.value)
        repeat(60) { run ->
            val answer = random.nextFloat() * (EnterWorldTimeline.OPEN_SECONDS - 0.05f)
            // Cached and uploaded at any time, or still going up when the answer arrives.
            val load = if (run % 2 == 0) random.nextFloat() * answer else answer + 5f
            val said = "seed ${TestSeed.value} run $run answer $answer load $load"
            val tl = EnterWorldTimeline()
            tl.onEnter()
            var t = 0f
            while (t < answer) {
                if (tl.phase == Phase.ENTERING_BUILD && t >= load) { tl.waitForAi = true; tl.onWorldUploaded(tl.generation) }
                tl.tick(0.02f); t += 0.02f
                assertEquals("$said: the own world is seen at $t", 0f, tl.worldOpacity, 0f)
            }
            assertTrue("$said: it cannot be taken back", tl.takeBack())
        }
    }

    /** What the hills lose the true outlines have gained: no picture of the wait shows less than the one before. */
    @Test
    fun theHillsGoOnlyAsFastAsTheTrueOutlinesCome() {
        val random = Random(TestSeed.value)
        repeat(30) { run ->
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            val load = random.nextFloat() * 25f
            var t = 0f
            var shown = 0f
            while (t < 50f) {
                if (tl.phase == Phase.ENTERING_BUILD && t >= load) tl.onWorldUploaded(tl.generation)
                tl.tick(0.05f); t += 0.05f
                val now = CocoonMotion.hillsLeft(tl.waySec, tl.worldOpacity) + tl.worldOpacity
                val said = "seed ${TestSeed.value} run $run load $load at $t"
                assertTrue("$said: $now after $shown", now >= shown - 1e-4f)
                assertTrue("$said: less than the hills were", now >= CocoonMotion.hills(tl.waySec) - 1e-4f)
                shown = now
            }
            assertEquals("hills left under clear outlines", 0f, CocoonMotion.hillsLeft(t, EnterWorldTimeline.INK_WAIT_MOST), 1e-6f)
        }
    }

    /** In the change from the own world to the answer's, the land never goes before the new land stands. */
    @Test
    fun inInkTheOldLandGivesWayOnlyAsTheNewOneStands() {
        for (layer in PaintLayer.entries.filter { it != PaintLayer.SCULPTURE }) {
            for (i in 0..100) {
                val k = i / 100f
                assertTrue("$layer at $k", InkHandover.leavingInk(layer, k) + InkHandover.arriving(layer, k) >= 1f - 1e-4f)
            }
        }
    }

    /** The way back at any moment of the way in, by key or by the crushed seal. */
    @Test
    fun returnAtAnyMomentFadesThePaperWithoutACut() {
        val random = Random(TestSeed.value)
        repeat(60) { run ->
            val at = random.nextFloat() * 70f
            val delay = random.nextFloat() * 60f
            val silk = random.nextBoolean()
            val said = "seed ${TestSeed.value} run $run return $at delay $delay silk $silk"
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            val gen = tl.generation
            tl.onWorldUploaded(gen)
            var t = 0f
            var taken = false
            while (t < at) {
                if (!taken && t >= delay) taken = tl.onChange(gen)
                tl.tick(0.02f); t += 0.02f
            }
            var cover = tl.windOpacity
            var seen = tl.worldOpacity
            var paper = tl.paperOpacity
            tl.onReturn(silk)
            while (tl.phase == Phase.RETURNING) {
                tl.tick(1f / 60f)
                assertTrue("$said: the paper cuts", abs(tl.windOpacity - cover) < 0.08f)
                assertTrue("$said: the world cuts", abs(tl.worldOpacity - seen) < 0.08f)
                assertTrue("$said: the sheet cuts", abs(tl.paperOpacity - paper) < 0.08f)
                cover = tl.windOpacity; seen = tl.worldOpacity; paper = tl.paperOpacity
            }
            assertEquals(said, 0f, tl.windOpacity, 0f)
            assertEquals(said, 1f, tl.paperOpacity, 0f)
        }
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
            assertEquals(0f, tl.waySec, 0f)
            assertFalse(tl.waitForAi)
        }
    }

    /** A picture every three seconds, from any moment on: every ring has moved. */
    @Test
    fun theRingsTurnEvenlyForEverAndNeverStandInTheSamePlaceThreeSecondsOn() {
        val random = Random(TestSeed.value)
        val tau = 2f * Math.PI.toFloat()
        for ((turn, seconds) in CocoonMotion.TURN_SECONDS.withIndex()) {
            assertTrue("one turn in $seconds s", seconds in 1.2f..1.8f)
            repeat(100) {
                val s = random.nextFloat() * 60f
                val moved = (CocoonMotion.turned(turn, s + 3f) - CocoonMotion.turned(turn, s)).mod(tau)
                assertTrue("ring $turn stands at $s", minOf(moved, tau - moved) > 0.4f)
                assertEquals(tau * 0.02f / seconds, CocoonMotion.turned(turn, s + 0.02f) - CocoonMotion.turned(turn, s), 1e-3f)
            }
        }
    }

    @Test
    fun thePaperStartsAlmostClearOnlyGrowsAndNeverClosesAndTheHillsAreNeverFinished() {
        var s = 0f
        while (s < 120f) {
            assertTrue("less white at $s", CocoonMotion.veil(s + 0.5f) >= CocoonMotion.veil(s))
            assertTrue("hills go back at $s", CocoonMotion.hills(s + 0.5f) >= CocoonMotion.hills(s))
            assertTrue("hills finished at $s", CocoonMotion.hills(s) < CocoonMotion.HILLS_MOST)
            // The sum, the hills and two rings over one another.
            var through = (1f - CocoonMotion.veil(s)) * (1f - CocoonMotion.hills(s))
            through *= (1f - CocoonMotion.ring(0, s)) * (1f - CocoonMotion.ring(1, s))
            assertTrue("an opaque sheet at $s", through > 0.1f)
            s += 0.5f
        }
        assertTrue("first turn", CocoonMotion.veil(CocoonMotion.TURN_SECONDS[0]) < 0.15f)
        for (i in 0..99) assertTrue("a hard edge in a ring", abs(CocoonMotion.along(i / 100f) - CocoonMotion.along((i + 1) / 100f)) < 0.4f)
        assertEquals(0f, CocoonMotion.along(0f), 0f)
        assertEquals(0f, CocoonMotion.along(1f), 0f)
    }

    @Test
    fun theSealBurstsOnlyWhenHeldLongEnough() {
        val crush = SealCrush()
        crush.held = true
        repeat(20) { assertFalse(crush.tick(0.02f)) }
        assertTrue(crush.cracks > 0.5f)
        crush.held = false
        repeat(20) { assertFalse(crush.tick(0.02f)) }
        assertEquals("the cracks close again", 0f, crush.cracks, 0f)
        crush.held = true
        var bursts = 0
        var at = 0f
        for (i in 1..100) if (crush.tick(0.02f)) { bursts++; at = i * 0.02f }
        assertEquals(1, bursts)
        assertEquals(SealCrush.CRACK_SECONDS, at, 0.03f)
    }

    @Test
    fun theSilkWayBackTakesUnderThreeSecondsAndTheSheetComesLast() {
        val tl = EnterWorldTimeline()
        tl.onEnter(waitForAi = true)
        assertTrue(tl.onWorldUploaded(tl.generation))
        val gen = tl.generation
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 4f)
        tl.releaseWait(gen)
        advance(tl, 12f)
        tl.onReturn(silk = true)
        var took = 0f
        while (tl.phase == Phase.RETURNING) {
            tl.tick(1f / 60f); took += 1f / 60f
            if (tl.returnSec in 0f..2.1f) assertEquals("the sheet shows too early", 0f, tl.paperOpacity, 0f)
        }
        assertTrue("took $took", took in 2.5f..3f)
        assertEquals(1f, tl.paperOpacity, 0f)
        assertEquals(-1f, tl.returnSec, 0f)
    }

    @Test
    fun inInkBladesAreFaintAndInColourWhole() {
        assertTrue(inkShare(flower = false, bloom = 0f) < 0.5f)
        assertEquals(0f, inkShare(flower = true, bloom = 0f), 0f)
        for (flower in listOf(true, false)) assertEquals(1f, inkShare(flower, 1f), 1e-6f)
    }
}
