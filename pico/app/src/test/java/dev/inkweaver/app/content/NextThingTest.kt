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
}
