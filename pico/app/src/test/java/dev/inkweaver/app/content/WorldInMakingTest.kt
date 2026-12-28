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
        assertTrue("run up took $took s", took in 0.5f..1.3f)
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
        assertTrue(answer(tl, gen) <= 1.3f)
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
        advance(tl, 3.0f)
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
        advance(tl, 0.8f)
        assertEquals("still writing the rest", Phase.WAITING_INK, tl.phase)
        advance(tl, 0.6f)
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
    fun theWorldOnlyEverGrowsAndComesSoftly() {
        var front = 0f
        var stands = 0f
        var t = 0f
        while (t < 90f) {
            assertTrue("the ink goes back at $t", WorldInMaking.front(t) >= front)
            front = WorldInMaking.front(t)
            val now = WorldInMaking.rise(t, WorldInMaking.at(WorldInMaking.Part.RANGE, 1))
            assertTrue("shakes or overshoots at $t", now >= stands && now <= 1f && now - stands < 0.05f)
            stands = now
            t += 0.05f
        }
        assertEquals(WorldInMaking.GROUND_REACH, front, 1e-3f)
        assertEquals(1f, stands, 0f)
    }

    @Test
    fun theRodsPartThenGoRoundFiveTimesEverFasterWithoutGoingBack() {
        val angle = { s: Float -> CocoonMotion.angle(s) }
        val pi = Math.PI.toFloat()
        assertEquals("they start at the sheet's edges", CocoonMotion.HALF_SHEET, angle(0f), 0f)
        var at = CocoonMotion.GLIDE_SECONDS
        assertEquals("parted and behind", pi, angle(at), 1e-3f)
        for ((turn, seconds) in CocoonMotion.TURN_SECONDS.withIndex()) {
            at += seconds
            assertEquals("turn ${turn + 1} ends behind the person", pi + (turn + 1) * 2f * pi, angle(at), 1e-2f)
        }
        assertEquals(CocoonMotion.WIND_SECONDS, at, 1e-4f)
        var s = 0.01f
        while (s <= CocoonMotion.WIND_SECONDS) {
            val speed = (angle(s) - angle(s - 0.01f)) / 0.01f
            val before = (angle(s - 0.01f) - angle(s - 0.02f)) / 0.01f
            assertTrue("back at $s", speed >= 0f)
            assertTrue("a jolt at $s: $before to $speed", abs(speed - before) < 1f)
            s += 0.01f
        }
    }

    @Test
    fun eachTurnLiesOverAThirdOfTheLastOneWindingUpOneDown() {
        val pi = Math.PI.toFloat()
        for (side in 0..1) for (turn in 1 until CocoonMotion.TURNS) {
            val a = turn * 2f * pi
            val apart = CocoonMotion.middle(side, a + 2f * pi) - CocoonMotion.middle(side, a)
            assertEquals(if (side == 0) 1f else -1f, Math.signum(apart), 0f)
            val shared = CocoonMotion.half(side, a) + CocoonMotion.half(side, a + 2f * pi) - abs(apart)
            assertEquals(CocoonMotion.BAND_HALF * 2f / 3f, shared, 1e-3f)
        }
    }

    /** Every direction from the eye, down to near the feet, is painted paper once the winding ends, and never nearer than 1.6 m. */
    @Test
    fun theClosedCocoonLeavesNoPlaceOpen() {
        for (elDeg in -45..89) for (azDeg in -179..179 step 3) {
            val el = Math.toRadians(elDeg.toDouble()).toFloat()
            val az = Math.toRadians(azDeg.toDouble()).toFloat()
            val layers = (0..1).sumOf { side ->
                (0..CocoonMotion.TURNS).count { turn ->
                    val a = (if (side == 0) az else -az).mod(2f * Math.PI.toFloat()) + turn * 2f * Math.PI.toFloat()
                    a <= CocoonMotion.END_ANGLE && abs(el - CocoonMotion.middle(side, a)) <= CocoonMotion.half(side, a)
                }
            }
            assertTrue("open at azimuth $azDeg elevation $elDeg", layers >= 1)
            assertTrue("$layers see-through layers at azimuth $azDeg elevation $elDeg", layers <= 3)
        }
        assertTrue(CocoonMotion.RADIUS - 0.02f >= 1.6f)
        assertEquals(0f, CocoonMotion.middle(0, Math.PI.toFloat()), 0f)
        assertEquals(0f, CocoonMotion.middle(1, Math.PI.toFloat()), 0f)
        for (turn in 1 until CocoonMotion.TURNS) assertTrue(CocoonMotion.edge(turn + 0.5f) < CocoonMotion.edge(turn - 0.5f))
        for (turn in 0 until CocoonMotion.TURNS) assertEquals(1f, CocoonMotion.drawnBack(turn.toFloat(), 1f), 0f)
        // Neighbouring pieces stay alike while the paper draws back, also straight ahead where one turn ends.
        for (i in 0 until CocoonMotion.TURNS * 16) for (out in floatArrayOf(0.2f, 0.5f, 0.8f)) {
            val here = CocoonMotion.drawnBack(i / 16f, out)
            assertTrue(abs(here - CocoonMotion.drawnBack((i + 1) / 16f, out)) < 0.1f)
            assertTrue(abs(CocoonMotion.edge(i / 16f) - CocoonMotion.edge((i + 1) / 16f)) < 0.02f)
        }
    }

    @Test
    fun aStrokeSetsDownOftenEnoughAndNoneCrossesThePersonsLines() {
        for (seed in 1..200) {
            val strokes = BrushPlan.strokes(seed)
            for (stroke in strokes) {
                assertTrue(stroke.seconds in 1f..2.5f)
                val most = (0..20).maxOf { stroke.width(it / 20f) }
                assertTrue(stroke.width(0f) in 0.3f * most..0.8f * most)
                assertTrue(stroke.width(1f) < 0.15f * most)
                for (p in 0 until stroke.path.size / 2) {
                    val az = stroke.path[p * 2]
                    val el = stroke.path[p * 2 + 1]
                    assertTrue(
                        "seed $seed: a ${stroke.kind} stroke crosses the lines at $az $el",
                        abs(az) - stroke.wide > CocoonMotion.HALF_SHEET || abs(el) - stroke.wide > CocoonMotion.SHEET_BAND,
                    )
                }
            }
            val times = strokes.map { it.atSec }.sorted().filter { it < BrushPlan.END_SEC - 3f }
            for ((a, b) in times.zipWithNext()) assertTrue("a pause at $a", b - a <= 1.5f)
            assertTrue("written too soon or too late: ${times.last()}", times.last() in 24f..WorldInMaking.END)
            assertEquals("a pavilion in eight strokes", 8, strokes.count { it.kind == Written.PAVILION })
            assertEquals("each thing's strokes follow one another", strokes.map { it.thing }, strokes.map { it.thing }.sorted())
            assertTrue("colour comes as the paper draws back", strokes.filter { it.kind == Written.WASH }.all { it.atSec >= WorldInMaking.DRAW_BACK_FROM })
            assertTrue("never the same twice", BrushPlan.strokes(seed + 1).first().path.toList() != strokes.first().path.toList())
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
        advance(tl, EnterWorldTimeline.WAY_IN_SECONDS + 4f)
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
        assertTrue(WorldInMaking.inkShare(flower = false, bloom = 0f) < 0.5f)
        assertEquals(0f, WorldInMaking.inkShare(flower = true, bloom = 0f), 0f)
        for (flower in listOf(true, false)) assertEquals(1f, WorldInMaking.inkShare(flower, 1f), 1e-6f)
    }

    @Test
    fun theWaitingMotionComesToRest() {
        assertEquals(1f, WorldInMaking.gather(0f), 1e-4f)
        assertEquals(0f, WorldInMaking.gather(0.5f), 1e-4f)
    }
}
