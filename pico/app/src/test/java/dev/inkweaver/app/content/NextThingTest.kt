package dev.inkweaver.app.content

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
        val drawn = desk.copy(strokes = 1 + random.nextInt(30), restSec = REST_SEC)
        assertNull("still resting", learned.line(drawn.copy(restSec = REST_SEC * random.nextFloat() * 0.99f)))
        assertEquals(Step.SEAL, learned.line(drawn))
        learned.did(Step.SEAL)
        val world = Doing(inWorld = true, ready = true, handNew = true, brushSec = 0f)
        assertNull("not at once", learned.line(world.copy(worldSec = HAND_FROM_SEC * 0.9f)))
        assertEquals(Step.HAND, learned.line(world.copy(worldSec = HAND_FROM_SEC)))
        learned.did(Step.HAND)
        val after = world.copy(handNew = false, worldSec = 8f)
        assertEquals(Step.BRUSH, learned.line(after))
        learned.did(Step.BRUSH)
        assertEquals(Step.HOME, learned.line(after.copy(brushUsed = true)))
        learned.did(Step.HOME)
        assertEquals(Step.SCROLL, learned.line(desk.copy(strokes = 2, marked = true, finished = true)))
        learned.did(Step.SCROLL)
        for (step in Step.entries) assertTrue(learned.has(step))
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
