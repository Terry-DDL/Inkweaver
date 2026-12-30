package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BeingSpace
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextThingTest {
    private val random = Random(System.nanoTime())
    private var saved = emptySet<String>()
    private fun learned() = Learned(saved) { saved = it }

    private fun Learned.line(d: Doing, silent: Boolean = false) = line(nextThing(d), silent)

    @Test
    fun aFirstVisitShowsEachLineOnceInItsOrder() {
        val learned = learned()
        val desk = Doing(inWorld = false, ready = true)
        assertEquals(Step.DRAW, learned.line(desk))
        learned.did(Step.DRAW)
        // The first stroke, the pen up: the bowl, at once and not together with the seal.
        val drawn = desk.copy(strokes = 1 + random.nextInt(30), restSec = REST_SEC, undoNew = true)
        assertEquals(Step.UNDO, learned.line(drawn.copy(restSec = 0f)))
        assertEquals(Step.UNDO, learned.line(drawn))
        learned.did(Step.UNDO)
        val washed = drawn.copy(undoNew = false)
        assertNull("still resting", learned.line(washed.copy(restSec = REST_SEC * random.nextFloat() * 0.99f)))
        assertEquals(Step.SEAL, learned.line(washed))
        learned.did(Step.SEAL)
        val world = Doing(inWorld = true, ready = true, handNew = true, brushSec = 0f, pathNew = true, putBackNew = true, storyNew = true)
        assertNull("not at once", learned.line(world.copy(worldSec = HAND_FROM_SEC * 0.9f)))
        assertEquals(Step.HAND, learned.line(world.copy(worldSec = HAND_FROM_SEC)))
        learned.did(Step.HAND)
        val after = world.copy(handNew = false, worldSec = 8f)
        assertEquals(Step.BRUSH, learned.line(after))
        learned.did(Step.BRUSH)
        val held = after.copy(brushHeld = true)
        assertEquals(Step.PATH, learned.line(held))
        learned.did(Step.PATH)
        val drew = held.copy(pathNew = false, brushUsed = true)
        assertEquals(Step.FOLLOW, learned.line(drew.copy(followSec = 0f, follows = true)))
        assertEquals(Step.BLOOM, learned.line(drew.copy(followSec = 0f, follows = false)))
        learned.did(Step.FOLLOW)
        learned.did(Step.BLOOM)
        assertNull("not yet", learned.line(drew.copy(followSec = FOLLOW_SEC, idleSec = PUT_BACK_SEC * random.nextFloat() * 0.99f), silent = false)
            .takeIf { it == Step.PUT_BACK })
        assertEquals(Step.PUT_BACK, learned.line(drew.copy(idleSec = PUT_BACK_SEC)))
        learned.did(Step.PUT_BACK)
        val back = drew.copy(brushHeld = false, putBackNew = false)
        assertEquals(Step.STORY, learned.line(back))
        learned.did(Step.STORY)
        assertEquals(Step.HOME, learned.line(back.copy(storyNew = false)))
        learned.did(Step.HOME)
        assertEquals(Step.SCROLL, learned.line(desk.copy(strokes = 2, marked = true, finished = true)))
        learned.did(Step.SCROLL)
        for (step in Step.entries) assertTrue(step.name, learned.has(step))
    }

    @Test
    fun aStoryNobodyOpenedComesBeforeTheWayHomeAlsoWithoutTheBrush() {
        val world = Doing(inWorld = true, ready = true, worldSec = BRUSH_GLOWS_SEC + random.nextFloat() * 100f, storyNew = true)
        assertEquals(Next.STORY, nextThing(world))
        assertEquals(Next.JADE_SEAL, nextThing(world.copy(storyNew = false)))
    }

    @Test
    fun someLinesGoByThemselvesAndCountAsDone() {
        for (step in Step.entries) {
            saved = emptySet()
            val learned = learned()
            val saying = Saying(learned)
            val dt = 0.02f + random.nextFloat() * 0.1f
            var seen = 0f
            saying.hear(step, dt, penDown = false)
            while (!learned.has(step) && seen < 60f) { saying.hear(step, dt, penDown = false); seen += dt }
            val lasts = step.lasts
            if (lasts == null) assertTrue("$step stays", !learned.has(step)) else assertEquals("$step", lasts, seen, dt + 0.01f)
        }
    }

    @Test
    fun theWordsAboutALineAreLearnedWhenItsTurnIsOver() {
        repeat(200) {
            val learned = learned()
            val saying = Saying(learned)
            val dt = 0.005f + random.nextFloat() * 0.1f
            val follows = random.nextBoolean()
            var since = 0f
            while (since < FOLLOW_SEC + 1f) {
                val next = nextThing(Doing(inWorld = true, ready = true, brushHeld = true, brushUsed = true, followSec = since, follows = follows))
                saying.hear(learned.line(next, silent = false), dt, penDown = false)
                since += dt
            }
            assertTrue("dt $dt", learned.has(if (follows) Step.FOLLOW else Step.BLOOM))
        }
    }

    @Test
    fun theWordsAtTheDeskAreReadWithTheHandOverThePaper() {
        for (home in listOf(true, false)) for (dragged in listOf(true, false)) {
            assertTrue("a hand over the sheet draws nothing yet", !drawsNow(inWorld = false, ofBrush = false, dragged, penDown = false, home))
            assertTrue("a pen on it does", drawsNow(inWorld = false, ofBrush = false, dragged, penDown = true, home))
            assertEquals(dragged, drawsNow(inWorld = true, ofBrush = true, dragged, penDown = false, home))
            assertEquals(!home, drawsNow(inWorld = true, ofBrush = false, dragged, penDown = false, home))
        }
    }

    @Test
    fun wordsCutOffEarlyAreNotLearned() {
        val learned = learned()
        val saying = Saying(learned)
        repeat(20) { saying.hear(Step.FOLLOW, 0.05f, penDown = false) }
        saying.hear(null, 0.05f, penDown = false)
        assertTrue(!learned.has(Step.FOLLOW))
    }

    @Test
    fun theNextStrokeEndsTheWordsOfTheBowlButOnlyIfTheyWereSeen() {
        val learned = learned()
        val saying = Saying(learned)
        saying.hear(null, 0.02f, penDown = true)
        assertTrue(!learned.has(Step.UNDO))
        saying.hear(Step.UNDO, random.nextFloat(), penDown = false)
        assertTrue(!learned.has(Step.UNDO))
        saying.hear(null, 0.02f, penDown = true)
        assertTrue(learned.has(Step.UNDO))
    }

    @Test
    fun theWordsAboutTheGroundLieUnderAFarBeingOrBesideANearOne() {
        repeat(500) {
            val eye = P3(random.nextFloat() * 6f - 3f, 1.6f, random.nextFloat() * 6f - 3f)
            val look = random.nextFloat() * 6.28f
            val being = look + random.nextFloat() * 1.6f - 0.8f
            val far = 1f + random.nextFloat() * 5f
            val (x, z) = beforeThem(eye, sin(look), cos(look), eye.x + sin(being) * far to eye.z + cos(being) * far)
            val at = atan2(x - eye.x, z - eye.z)
            val words = hypot(x - eye.x, z - eye.z)
            val aside = abs(atan2(sin(at - being), cos(at - being)))
            assertTrue("clear of it: far=$far aside=$aside", far - words > 0.7f || aside > 0.45f)
            assertTrue("in view", abs(atan2(sin(at - look), cos(at - look))) < 1.35f)
        }
    }

    @Test
    fun aLineDrawnTowardsTheViewNeverGoesOverTheBeing() {
        repeat(500) {
            val eye = P3(0f, 1.6f, 0f)
            fun at(bearing: Float, far: Float) = P3(sin(bearing) * far, 0.5f, cos(bearing) * far)
            val body = at(random.nextFloat() - 0.5f, 2f + random.nextFloat() * 3f)
            val being = BeingSpace(body.x, body.z, 0.1f + random.nextFloat() * 0.8f, 1f)
            val to = atan2(body.x, body.z)
            // The thing stands to one side of the being, the person looks towards it.
            val side = if (random.nextBoolean()) 1f else -1f
            val own = to + side * (0.05f + random.nextFloat())
            val pulled = own - side * random.nextFloat() * 1.5f
            val step = Step.entries.random(random)
            val result = clearOf(eye, at(own, 1.5f), at(pulled, 1.5f), being, step)
            val got = atan2(result.x, result.z)
            val apart = atan2(being.radius, hypot(body.x, body.z)) + step.words.length * 0.0115f
            val want = minOf(apart, abs(own - to))
            assertTrue("over the being", side * (got - to) >= want - 0.001f)
        }
    }

    @Test
    fun aStepNotDoneStaysAndOnlyTheTimeMovesOn() {
        val world = Doing(inWorld = true, ready = true, handNew = true, brushSec = 0f)
        assertEquals(Next.BRUSH, nextThing(world.copy(worldSec = HAND_UNTIL_SEC)))
        assertEquals(Next.JADE_SEAL, nextThing(world.copy(worldSec = HAND_UNTIL_SEC + BRUSH_GLOWS_SEC, brushSec = BRUSH_GLOWS_SEC)))
        assertEquals("the next time it is said again", Step.HAND, learned().line(world.copy(worldSec = 5f)))
    }

    @Test
    fun aStepDoneEarlyOrAtSomeEarlierTimeIsNeverSaidButStillGlows() {
        val done = Step.entries.filter { random.nextBoolean() }
        done.forEach { learned().did(it) }
        val again = learned()
        for (next in Next.entries) {
            assertEquals(next.step.takeIf { it !in done }, again.line(next, silent = false))
            assertNull("silent", again.line(next, silent = true))
        }
        again.forget()
        assertTrue(saved.isEmpty())
        assertEquals(Step.DRAW, learned().line(Next.SHEET, silent = false))
    }

    @Test
    fun aNewScrollIsTakenWhenABlankSheetFollowsAFinishedOne() {
        val learned = learned()
        learned.sheet(finished = false, blank = true)
        learned.sheet(finished = false, blank = false)
        assertTrue("the first sheet of all is none", !learned.has(Step.SCROLL))
        learned.sheet(finished = true, blank = false)
        learned.sheet(finished = false, blank = false)
        assertTrue("an unfinished one taken up again is not new", !learned.has(Step.SCROLL))
        learned.sheet(finished = false, blank = true)
        assertTrue(learned.has(Step.SCROLL))
    }

    @Test
    fun theLightGoesBetweenFifteenPercentAndFullOnceInItsPeriod() {
        val seen = (0..1300).map { pulse(it / 1000f) }
        assertEquals(0.15f, seen.min(), 0.001f)
        assertEquals(1f, seen.max(), 0.001f)
        val at = random.nextFloat() * 100f
        assertEquals(pulse(at), pulse(at + PULSE_S), 0.001f)
    }

    private fun range(low: Float, high: Float) = low + random.nextFloat() * (high - low)

    private fun angle(a: Float) = atan2(sin(a), cos(a))

    @Test
    fun theWordsOverABeingClearItOrStandBesideIt() {
        repeat(400) {
            val eye = P3(range(-0.3f, 0.3f), range(1f, 2f), range(-0.3f, 0.3f))
            val bearing = range(-3f, 3f)
            val far = range(1.5f, 6f)
            // A head may end far under the body, and a being may be taller than anyone.
            val being = BeingSpace(eye.x + sin(bearing) * far, eye.z + cos(bearing) * far, range(0.1f, 0.8f), range(0.1f, 1.5f))
            val top = range(0.1f, 5f)
            val step = if (it % 2 == 0) Step.HAND else Step.FOLLOW
            val look = bearing + range(-0.6f, 0.6f)
            val at = overBeing(eye, being, top, step, sin(look), cos(look))
            val away = hypot(at.x - eye.x, at.z - eye.z)
            val apart = abs(angle(atan2(at.x - eye.x, at.z - eye.z) - bearing))
            // The lower edge of a line is this far under its middle for each metre away.
            val over = at.y - 0.052f * away > maxOf(top, being.top)
            val beside = apart >= atan2(being.radius, far)
            assertTrue("never across the being", over || beside)
            assertTrue("in sight", at.y - eye.y <= 0.4f * away + 0.001f)
        }
    }

    @Test
    fun aLineAtTheDeskStandsWhollyInAViewOfNinetyDegrees() {
        repeat(400) {
            val eye = P3(range(-0.2f, 0.2f), range(-0.1f, 0.5f), range(0.5f, 1.2f))
            val middle = P3(0f, 0f, 0f)
            val place = P3(range(-1.2f, 1.2f), range(-0.4f, 0.4f), range(0f, 0.15f))
            val step = listOf(Step.UNDO, Step.SEAL, Step.SCROLL)[it % 3]
            val at = inView(eye, middle, place, step)
            val ahead = atan2(middle.x - eye.x, middle.z - eye.z)
            val off = angle(atan2(at.x - eye.x, at.z - eye.z) - ahead)
            val was = angle(atan2(place.x - eye.x, place.z - eye.z) - ahead)
            // Half the line as its letters are seen: 0.036 of the distance high and under half as wide.
            val half = atan2(step.words.length * 0.45f * 0.036f * 0.5f, 1f)
            assertTrue(abs(off) + half < Math.PI.toFloat() / 4f)
            assertTrue("moved only towards the sheet", abs(off) <= abs(was) + 0.001f && off * was >= -0.001f)
            assertEquals(place.y, at.y, 0.0001f)
        }
    }

    @Test
    fun onlyTheContourIsWarmed() {
        val count = 3 + random.nextInt(200)
        val colors = FloatArray(count * 4) { random.nextFloat() * 0.1f }
        val contour = BooleanArray(count) { random.nextBoolean() }
        val extrude = FloatArray(count * 3) { if (contour[it / 3] && it % 3 == random.nextInt(1)) 0.002f else 0f }
        val warm = warmedContour(colors, extrude, 1f)
        for (v in 0 until count) {
            if (contour[v]) assertTrue("warm", warm[v * 4] > 0.5f && warm[v * 4] > warm[v * 4 + 2])
            else for (c in 0..2) assertEquals(colors[v * 4 + c], warm[v * 4 + c], 0f)
            assertEquals(colors[v * 4 + 3], warm[v * 4 + 3], 0f)
        }
        assertTrue(colors.contentEquals(warmedContour(colors, extrude, 0f).also { out ->
            for (i in out.indices) if (abs(out[i] - colors[i]) < 1e-6f) out[i] = colors[i]
        }))
    }
}
