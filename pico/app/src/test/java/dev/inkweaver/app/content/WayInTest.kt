package dev.inkweaver.app.content

import dev.inkweaver.app.content.EnterWorldTimeline.Phase
import dev.inkweaver.app.paint.InkHandover
import dev.inkweaver.app.paint.Metamorphosis
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.inkShare
import dev.inkweaver.app.TestSeed
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wait for the AI's answer, the opening of the world and the paper round the person. */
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

    /** From the answer: the unseen own world is exchanged at once, and the true one opens in its colours, once. */
    private fun comesUp(tl: EnterWorldTimeline) {
        tl.tick(0.02f)
        assertEquals(Phase.SWELL_AND_HOLD, tl.phase)
        assertEquals("a world is seen before it opens", 0f, tl.worldOpacity, 0f)
        advance(tl, 0.1f)
        assertEquals(Phase.BLOOMING, tl.phase)
        advance(tl, EnterWorldTimeline.BLOOM_SECONDS)
        assertEquals(Phase.STEADY, tl.phase)
        assertEquals(1f, tl.worldOpacity, 0f)
        assertEquals(0f, tl.windOpacity, 0f)
    }

    @Test
    fun earlyAnswerShowsNothingThenOpensOnce() {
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
        advance(tl, 2.0f)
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
                if (tl.worldOpacity < 0.15f) assertEquals("$said: nothing but sheet at $t", 1f, tl.windOpacity, 0f)
                if (t < minOf(delay, 60f)) assertTrue("$said: clear before the answer at $t", tl.worldOpacity == 0f)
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

    /** Whatever the distance: nothing at the start, all at the end, never back, the thing first and the sky last. */
    @Test
    fun theWorldOpensFromTheThingOutwardToTheSky() {
        val random = Random(TestSeed.value)
        repeat(200) {
            val a = random.nextFloat() * 0.8f
            val b = a + random.nextFloat() * (0.8f - a)
            val q = random.nextFloat()
            val said = "seed ${TestSeed.value}: $a before $b at $q"
            assertTrue(said, Metamorphosis.openShare(a, q) >= Metamorphosis.openShare(b, q))
            assertTrue(said, Metamorphosis.openShare(b, q) <= Metamorphosis.openShare(b, q + 0.05f))
            assertEquals(said, 0f, Metamorphosis.openShare(b, 0f), 0f)
            assertEquals(said, 1f, Metamorphosis.openShare(b, 1f), 0f)
            assertTrue(said, Metamorphosis.openSky(q) <= Metamorphosis.openShare(0f, q))
            assertTrue(said, Metamorphosis.openSky(q) <= Metamorphosis.openGround(q))
        }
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

    /** Where the material leaves out back faces, a triangle turned away from the visitor leaves a hole in the paper. */
    @Test
    fun everyTriangleOfTheCalmShellFacesTheVisitor() {
        val shell = CalmPaper.shape()
        var seen = 0
        for (i in 0 until shell.triangles) {
            val (a, b, c) = shell.indices.subList(3 * i, 3 * i + 3).map { shell.positions[it] }
            val ux = b.x - a.x; val uy = b.y - a.y; val uz = b.z - a.z
            val vx = c.x - a.x; val vy = c.y - a.y; val vz = c.z - a.z
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            // At the two poles one triangle of each pair has no area and shows nothing.
            if (nx * nx + ny * ny + nz * nz < 1e-10f) continue
            seen++
            // The shell is built about the visitor, at the mesh's own zero.
            assertTrue("triangle $i faces away", nx * (a.x + b.x + c.x) + ny * (a.y + b.y + c.y) + nz * (a.z + b.z + c.z) < 0f)
        }
        assertEquals("the whole ball", 2 * CalmPaper.COLUMNS * (CalmPaper.ROWS - 1), seen)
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

    /** However long the wait: the same few meshes, always two or three in view, and none appears or goes with a cut. */
    @Test
    fun theRibbonsOfTheWaitGoOnForEverOnTheSameFewMeshesWithoutACut() {
        val before = FloatArray(CocoonMotion.WAIT)
        var s = 0f
        while (s < 90f) {
            var inView = 0
            for (slot in 0 until CocoonMotion.WAIT) {
                val k = CocoonMotion.ribbonIn(slot, s)
                val alpha = CocoonMotion.waitAlpha(k, s)
                assertTrue("slot $slot cuts at $s: ${before[slot]} to $alpha", abs(alpha - before[slot]) < 0.1f)
                before[slot] = alpha
                if (alpha > 0.15f) inView++
            }
            if (s > CocoonMotion.WAIT_FROM + 3f) assertTrue("$inView ribbons at $s", inView in 2..4)
            s += 0.01f
        }
    }

    /** The turns that wrap: three to five at once, each new one paler and softer, none with a cut. */
    @Test
    fun fromTheThirdTurnToTheSixthSeveralRibbonsAreSeenAtOnce() {
        val before = FloatArray(CocoonMotion.TURNS)
        var s = 0f
        while (s < 10f) {
            var seen = 0
            for (k in 0 until CocoonMotion.TURNS) {
                val alpha = CocoonMotion.turnAlpha(k, s)
                assertTrue("ribbon $k cuts at $s", abs(alpha - before[k]) < 0.1f)
                before[k] = alpha
                if (alpha > 0.15f) seen++
            }
            if (s in 4.2f..6.2f) assertTrue("$seen ribbons at $s", seen in 3..5)
            s += 0.01f
        }
        for (k in 1 until CocoonMotion.TURNS) assertTrue("ribbon $k", CocoonMotion.turnSoft(k) > CocoonMotion.turnSoft(k - 1))
    }

    /** The end of a slanting ribbon lies along its rod: any point of the cut is on the line of the rod's own axis. */
    @Test
    fun theEndOfASlantingRibbonRunsAlongTheLeaningRod() {
        val random = Random(TestSeed.value)
        val lean = kotlin.math.atan2(CocoonMotion.SECOND_SLOPE, 1f)
        repeat(100) {
            val i = random.nextInt(2)
            val head = random.nextFloat() * 3f - 1.5f
            val high = (random.nextFloat() - 0.5f) * 2f * CocoonMotion.HALF_HIGH
            val r = CocoonMotion.RADIUS
            val (az, y) = CocoonMotion.leaning(i, head, high, r)
            val across = (az - head) * r
            val up = y - CocoonMotion.secondHeight(i, head)
            assertEquals("seed ${TestSeed.value}: off the rod", 0f, across * kotlin.math.cos(lean) - up * kotlin.math.sin(lean), 1e-4f)
        }
    }

    /** The silk way back from any moment: the paper starts no further than melted and ends as the bare sheet. */
    @Test
    fun theSilkWayBackUnwindsThePaper() {
        val random = Random(TestSeed.value)
        repeat(100) {
            val way = random.nextFloat() * 80f
            val said = "seed ${TestSeed.value}: from $way"
            var last = CocoonMotion.unwound(way, 0f)
            assertEquals(said, minOf(way, CocoonMotion.MELTED), last, 0f)
            var back = 0f
            while (back < EnterWorldTimeline.SILK_RETURN_SECONDS) {
                val now = CocoonMotion.unwound(way, back)
                assertTrue(said, now <= last)
                last = now; back += 0.02f
            }
            assertEquals(said, 0f, last, 0f)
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

    @Test
    fun theRibbonsRestAndMeltIntoOneStillSheet() {
        assertEquals(0f, CocoonMotion.calmed(CocoonMotion.REST_FROM, 0f, -1f), 0f)
        var s = 9.6f
        while (s < 60f) {
            assertEquals("ribbons left at $s", 1f, CocoonMotion.calmed(s, 0f, -1f), 1e-5f)
            assertEquals("something moves at $s", CocoonMotion.rested(9.6f), CocoonMotion.rested(s), 1e-5f)
            // Through the opening it stays as it is, and fades with all the paper.
            assertEquals(1f, CocoonMotion.calmed(s + 1f, 1f, -1f), 1e-5f)
            s += 0.37f
        }
        var before = 0f
        s = 0f
        while (s < 12f) {
            val now = CocoonMotion.rested(s)
            assertTrue("a step at $s", now - before in 0f..1f / 80f)
            before = now
            s += 1f / 90f
        }
        // An answer before the ink wakes leaves the way as it was; on the way back the winding has its ribbons again.
        for (late in floatArrayOf(7f, 9f, 12f)) assertEquals(0f, CocoonMotion.calmed(late, late - 3f, -1f), 0f)
        assertEquals(0f, CocoonMotion.calmed(30f, 0f, 0.7f), 0f)
        assertEquals(1f, CocoonMotion.calmed(30f, 0f, 0f), 0f)
        assertEquals(0f, CocoonMotion.calmed(30f, 5f, 0f), 0f)
    }

    @Test
    fun theCalmSheetIsLitSoftlyInTheMiddleAndShowsNoBandOrSeam() {
        var before = CocoonMotion.calmLight(0f)
        var away = 0f
        while (away < 3.1f) {
            away += 0.02f
            val light = CocoonMotion.calmLight(away)
            assertTrue("a band at $away", light <= before && before - light < 0.007f)
            before = light
        }
        assertTrue(CocoonMotion.calmLight(0f) - CocoonMotion.calmLight(1.2f) in 0.1f..0.3f)
        // The grain goes round without a seam and keeps its mean, however light the paper's picture is.
        for (a in floatArrayOf(0.1f, 0.8f, 2f)) {
            val start = CalmPaper.at(a, 0f); val end = CalmPaper.at(a, 2f * Math.PI.toFloat())
            assertEquals(start.x, end.x, 1e-3f); assertEquals(start.y, end.y, 1e-3f)
        }
        for (level in intArrayOf(180, 236)) {
            val paper = IntArray(100) { val v = level + it % 5 * 4; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
            val grain = CalmPaper.grain(paper).map { it and 0xFF }
            assertEquals(240.0, grain.average(), 1.0)
            assertTrue("no grain", grain.max() - grain.min() > 15)
        }
        // A broad blotch, which would be seen again in every picture's width, is faint.
        val blotch = IntArray(64 * 64) { val v = if (it % 64 < 32) 220 else 240; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val faint = CalmPaper.grain(blotch).map { it and 0xFF }
        assertTrue("a blotch stays", faint[16] - faint[48] in -8..0)
    }
}
