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
            assertEquals("no world behind the paper", 0f, tl.worldOpacity, 0f)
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

    /** However long the wait, no world is seen before it is there, and the desk is gone within a second or so. */
    @Test
    fun whileTheAnswerIsAwaitedNothingOfAWorldIsSeenAndTheDeskIsGone() {
        val random = Random(TestSeed.value)
        repeat(20) { run ->
            val tl = EnterWorldTimeline()
            tl.onEnter(waitForAi = true)
            val load = random.nextFloat() * 25f
            var t = 0f
            var paper = 1f
            while (t < 55f) {
                if (tl.phase == Phase.ENTERING_BUILD && t >= load) tl.onWorldUploaded(tl.generation)
                tl.tick(0.02f); t += 0.02f
                val said = "seed ${TestSeed.value} run $run load $load at $t"
                assertEquals("$said: a world is seen", 0f, tl.worldOpacity, 0f)
                assertTrue("$said: the desk cuts or returns", tl.paperOpacity <= paper && paper - tl.paperOpacity < 0.05f)
                if (tl.waySec >= EnterWorldTimeline.DESK_GONE_SECONDS) assertEquals("$said: the desk stands", 0f, tl.paperOpacity, 0f)
                paper = tl.paperOpacity
            }
        }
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
        own.onEnter()
        assertTrue(own.onWorldUploaded(own.generation))
        advance(own, EnterWorldTimeline.OPEN_SECONDS + 1f)
        assertTrue("the own world is seen: it is not taken back", !own.takeBack())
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

    /** The paper is laid from the sheet outwards, gently at first, and never goes back. */
    @Test
    fun theSheetGrowsOutOfItsEdgesGentlyAndGoesAllRound() {
        assertEquals(CocoonMotion.EDGE, CocoonMotion.firstHead(0f), 0f)
        assertEquals("the ends start at the sheet's own edges", CocoonMotion.EDGE, CocoonMotion.firstHead(CocoonMotion.FIRST_FROM), 0f)
        var head = CocoonMotion.EDGE
        var s = 0f
        var early = 0f
        while (s < 8f) {
            val now = CocoonMotion.firstHead(s)
            assertTrue("goes back at $s", now >= head)
            assertTrue("jumps at $s", now - head < 0.06f)
            if (s < CocoonMotion.FIRST_FROM + 0.3f) early = now - CocoonMotion.EDGE
            head = now; s += 0.01f
        }
        assertEquals("all round", Math.PI.toFloat(), head, 1e-5f)
        assertTrue("starts at once: $early", early < 0.08f)
        assertTrue("the second turn is quicker", (CocoonMotion.secondHead(0, CocoonMotion.SECOND_FROM[0] + 0.3f) - CocoonMotion.secondHead(0, CocoonMotion.SECOND_FROM[0])) >
            2f * (CocoonMotion.firstHead(CocoonMotion.FIRST_FROM + 0.6f) - CocoonMotion.firstHead(CocoonMotion.FIRST_FROM + 0.3f)))
    }

    /** The seam: the sheet is the middle of the first ribbon, on one curve through its edges. */
    @Test
    fun theSheetsEdgesLieOnTheRibbonsCurve() {
        val x = CocoonMotion.RADIUS * kotlin.math.sin(CocoonMotion.EDGE)
        val z = CocoonMotion.RADIUS * kotlin.math.cos(CocoonMotion.EDGE)
        assertEquals(ContractToWorldTransform.PAPER_PANEL_WIDTH_M / 2f, x, 1e-5f)
        assertEquals(CocoonMotion.AHEAD, z, 1e-5f)
    }

    @Test
    fun sheetAndRibbonMeltFromFarAwayTowardTheMiddle() {
        val random = Random(TestSeed.value)
        repeat(300) {
            val s = random.nextFloat() * 8f
            val a = random.nextFloat() * Math.PI.toFloat()
            val b = random.nextFloat() * a
            val said = "seed ${TestSeed.value} at $s: $b nearer than $a"
            assertTrue(said, CocoonMotion.meltLeft(b, s) >= CocoonMotion.meltLeft(a, s))
            assertTrue(said, CocoonMotion.meltLeft(a, s) >= CocoonMotion.meltLeft(a, s + 0.1f))
        }
        assertEquals(1f, CocoonMotion.meltLeft(0f, 3f), 0f)
        assertEquals(0f, CocoonMotion.meltLeft(0f, CocoonMotion.MELTED), 0f)
    }

    /** However long the wait: the same few meshes, something always glides by, pale, and none appears or goes with a cut. */
    @Test
    fun softRibbonsGoOnForEverOnTheSameFewMeshesWithoutACut() {
        val before = FloatArray(CocoonMotion.SOFT)
        var s = 0f
        while (s < 90f) {
            var sum = 0f
            for (slot in 0 until CocoonMotion.SOFT) {
                val k = CocoonMotion.ribbonIn(slot, s)
                val alpha = CocoonMotion.softAlpha(k, s)
                assertTrue("slot $slot cuts at $s: ${before[slot]} to $alpha", abs(alpha - before[slot]) < 0.1f)
                if (k >= 0 && k >= CocoonMotion.SOFT) assertTrue("pale at $s", alpha <= 0.4f)
                before[slot] = alpha
                sum += alpha
            }
            // A ribbon is over before its mesh is taken for the next one.
            val newest = (0..400).last { CocoonMotion.born(it) <= s || it == 0 }
            for (k in 0..newest - CocoonMotion.SOFT) assertEquals("ribbon $k is cut off at $s", 0f, CocoonMotion.softAlpha(k, s), 0f)
            if (s > 4f) assertTrue("nothing glides at $s", sum > 0.1f)
            s += 0.01f
        }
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
