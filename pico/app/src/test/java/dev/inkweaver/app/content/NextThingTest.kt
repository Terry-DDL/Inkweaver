package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BeingSpace
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.unit
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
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
        val world = Doing(inWorld = true, ready = true, handDue = true, pathNew = true, putBackNew = true, storyNew = true)
        assertNull("not at once", learned.line(world.copy(quietSec = CALM_GAP_SEC * 0.9f)))
        assertEquals(Step.HAND, learned.line(world))
        learned.did(Step.HAND)
        val after = world.copy(handDue = false, signTaken = true, freeSec = BRUSH_FREE_SEC, worldSec = BRUSH_ALONE_SEC)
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
        assertEquals(Step.HOME, learned.line(back.copy(storyNew = false, worldSec = HOME_BY_SEC)))
        learned.did(Step.HOME)
        assertEquals(Step.SCROLL, learned.line(desk.copy(strokes = 2, marked = true, finished = true)))
        learned.did(Step.SCROLL)
        for (step in Step.entries) assertTrue(step.name, learned.has(step))
    }

    @Test
    fun aStoryNobodyOpenedComesBeforeTheWayHomeAlsoWithoutTheBrush() {
        val beforeHome = HOME_BY_SEC - CALM_GAP_SEC
        val world = Doing(
            inWorld = true, ready = true, brushOver = true, storyNew = true,
            worldSec = BRUSH_ALONE_SEC + random.nextFloat() * (beforeHome - BRUSH_ALONE_SEC) * 0.99f,
        )
        assertEquals(Next.STORY, nextThing(world))
        assertNull(nextThing(world.copy(storyNew = false)))
        assertEquals(Next.JADE_SEAL, nextThing(world.copy(worldSec = HOME_BY_SEC, quietSec = 0f)))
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

    /** A visit frame by frame, as the stage runs it: what is said and what glows, with the second each began. */
    private inner class World(val learned: Learned = learned(), val storyRolled: Boolean = true) {
        val visit = Visit()
        val glows = ArrayList<Pair<Float, Next>>()
        val words = ArrayList<Pair<Float, Step>>()
        val ends = ArrayList<Float>()
        val wordEnds = ArrayList<Float>()
        private val saying = Saying(learned)
        private var next: Next? = null
        private var line: Step? = null
        val dt = 0.02f + random.nextFloat() * 0.08f
        /** A path has been drawn, and how long ago while its words are still to be said. */
        private var used = false
        private var followSec: Float? = null
        private var follows = false
        private var idleSec = 0f
        private var wasHeld = false

        /** The words wait out the renderer fade before they count as presented. */
        var wordsLate = false
        private var pending: Step? = null
        private var pendingFor = 0f
        private var onScreen: Step? = null

        fun draw(followsLine: Boolean = random.nextBoolean()) {
            used = true
            follows = followsLine
            followSec = 0f.takeIf { !learned.has(if (follows) Step.FOLLOW else Step.BLOOM) }
        }

        fun until(
            sec: Float, signs: Boolean = false, scenery: Boolean = false, onThing: Boolean = false, acting: Boolean = false,
            held: Boolean = false, petted: Boolean = false, busy: Boolean = false, stroke: Boolean = false,
            frame: (Next?) -> Unit = {},
        ) {
            while (visit.sec < sec) {
                if (held || used) learned.did(Step.BRUSH)
                if (used) learned.did(Step.PATH)
                if (wasHeld && !held) learned.did(Step.PUT_BACK)
                wasHeld = held
                idleSec = if (held && used) idleSec + dt else 0f
                followSec = followSec?.plus(dt)
                visit.hear(dt, signs, ofBeing = signs && !scenery, petted = petted, onThing = onThing || held, acting = acting, brushHeld = held)
                val now = nextThing(
                    Doing(
                        inWorld = true, ready = true, brushHeld = held, brushUsed = used, followSec = followSec, follows = follows,
                        idleSec = idleSec, pathNew = !learned.has(Step.PATH), putBackNew = !learned.has(Step.PUT_BACK),
                        worldSec = visit.sec, handDue = !visit.handOver,
                        handUsed = visit.handUsed, signTaken = visit.signTaken, freeSec = visit.freeSec, signSec = visit.signSec,
                        brushOver = visit.brushOver, storyOver = visit.storyOver, turn = visit.turn, quietSec = visit.quietSec,
                        storyNew = storyRolled && !learned.has(Step.STORY), busy = busy,
                    ),
                )
                val silent = keptBack(now, signs, held, visit.sec)
                val drawing = drawsNow(inWorld = true, now.ofBrush, dragged = stroke, penDown = false, brushHome = !held)
                val (showLight, showWords) = cueVisible(now, silent, drawing, stroke)
                visit.showed(now, showLight, dt)
                // What can be seen: under the signs nothing glows.
                val lit = now.takeIf { showLight }
                if (lit != next) {
                    if (next != null) ends += visit.sec
                    lit?.let { glows += visit.sec to it }
                    next = lit
                }
                val asked = learned.line(now, silent = !showWords)
                if (asked != Step.HOME) { pending = null; pendingFor = 0f }
                val there = if (!wordsLate || asked != Step.HOME) true else {
                    if (pending != Step.HOME) { pending = Step.HOME; pendingFor = 0f } else pendingFor += dt
                    if (pendingFor >= WORD_FADE_SEC) onScreen = Step.HOME
                    onScreen == Step.HOME
                }
                val said = visit.once(asked, there = there)
                saying.hear(said, dt, penDown = false)
                val shown = said.takeIf { there }
                if (shown != line) {
                    if (line != null) wordEnds += visit.sec
                    shown?.let { words += visit.sec to it }
                    line = shown
                }
                frame(lit)
            }
        }

        fun began(next: Next) = glows.firstOrNull { it.second == next }?.first

        /** Between the end of one light or line and the start of the next there is a calm moment. */
        fun assertCalm() {
            for ((at, what) in glows) {
                // At its latest time the way back glows, whatever was there just before.
                if (what == Next.JADE_SEAL && at >= HOME_BY_SEC) continue
                // The brush is due on the clock, and does not wait out another quiet gap.
                if (what == Next.BRUSH && at + 2 * dt >= BRUSH_ALONE_SEC) continue
                // What answers the brush comes at once.
                if (what.ofBrush) continue
                val before = ends.lastOrNull { it < at - dt / 2f } ?: 0f
                assertTrue("$what at $at after $before", at - before >= CALM_GAP_SEC - 2 * dt)
            }
        }
    }

    @Test
    fun whateverAVisitorDoesInWhateverOrder() {
        val answers = setOf(Step.PATH, Step.FOLLOW, Step.BLOOM, Step.PUT_BACK)
        repeat(500) { run ->
            saved = emptySet()
            val seed = random.nextLong()
            val some = Random(seed)
            val world = World(storyRolled = some.nextBoolean())
            var held = false
            var glowed: Next? = null
            // One who does much, or one who does hardly anything.
            val pace = 0.5f + some.nextFloat() * 30f
            fun go(sec: Float, signs: Boolean = false, scenery: Boolean = false, onThing: Boolean = false, acting: Boolean = false, petted: Boolean = false) =
                world.until(world.visit.sec + sec, signs, scenery, onThing, acting, held, petted) { lit ->
                    val at = "seed $seed run $run at ${world.visit.sec}"
                    if (world.visit.sec >= HOME_BY_SEC && !signs && !lit.ofBrush) assertEquals("home, $at", Next.JADE_SEAL, lit)
                    if (lit == Next.BRUSH && glowed != Next.BRUSH)
                        assertTrue("brush too soon, $at", world.visit.sec >= BRUSH_ALONE_SEC)
                    glowed = lit
                }
            while (world.visit.sec < HOME_BY_SEC + 20f) {
                val long = 0.1f + some.nextFloat() * pace
                when (some.nextInt(7)) {
                    0 -> go(long, onThing = true)
                    1 -> go(world.dt, petted = true, onThing = true)
                    2 -> {
                        val scenery = some.nextBoolean()
                        go(minOf(long, 6f), signs = true, scenery = scenery, onThing = true)
                        if (!held && some.nextBoolean()) {
                            world.visit.signTaken = true
                            world.learned.did(Step.HAND)
                            go(minOf(long, 8f), acting = true)
                        }
                    }
                    3 -> { held = !held; go(long) }
                    4 -> { if (held) world.draw(); go(long) }
                    5 -> { if (world.words.any { it.second == Step.STORY }) world.learned.did(Step.STORY); go(long) }
                    else -> go(long)
                }
            }
            val said = world.words.map { it.second }
            assertEquals("a line twice, seed $seed: $said", said.distinct(), said.filterIndexed { i, step -> i == 0 || said[i - 1] != step })
            for ((at, step) in world.words) {
                if (step in answers || step == Step.HOME && at >= HOME_BY_SEC || step == Step.BRUSH && at + 2 * world.dt >= BRUSH_ALONE_SEC) continue
                val before = world.wordEnds.lastOrNull { it < at - world.dt / 2f } ?: continue
                assertTrue("two lines, seed $seed: $step at $at after $before", at - before >= CALM_GAP_SEC - 2 * world.dt)
            }
        }
    }

    @Test
    fun aStrokeLeavesTheWordsAboutTheHandAndTheBrushStillComes() {
        val world = World()
        world.until(CALM_GAP_SEC + 1f + random.nextFloat() * 5f)
        world.until(world.visit.sec + world.dt, petted = true, onThing = true)
        assertTrue(!world.visit.handOver)
        world.until(HOME_BY_SEC + 1f)
        assertEquals(listOf(Next.HAND, Next.BRUSH, Next.JADE_SEAL), world.glows.map { it.second })
        assertEquals(BRUSH_ALONE_SEC, world.began(Next.BRUSH)!!, 2 * world.dt)
        assertEquals(HOME_BY_SEC, world.began(Next.JADE_SEAL)!!, 2 * world.dt)
    }

    @Test
    fun aBrushTakenAndPutBackHasHadItsTurn() {
        val world = World()
        world.until(4f)
        world.until(6f, held = true)
        world.draw()
        world.until(8f, held = true)
        world.until(HOME_BY_SEC + 1f)
        assertTrue(world.glows.none { it.second == Next.BRUSH })
        assertEquals(HOME_BY_SEC, world.began(Next.JADE_SEAL)!!, 2 * world.dt)
    }

    @Test
    fun aGroundStrokeAcrossTheWayHomeHidesBothPartsUntilTheLineAndItsAnswerEnd() {
        saved = emptySet()
        val idle = World()
        idle.until(HOME_BY_SEC + 0.5f, held = true)
        assertEquals(HOME_BY_SEC, idle.began(Next.JADE_SEAL)!!, 2 * idle.dt)
        assertEquals(HOME_BY_SEC, idle.words.first { it.second == Step.HOME }.first, 2 * idle.dt)

        saved = emptySet()
        val world = World()
        world.until(HOME_BY_SEC - 1f, held = true)
        world.until(HOME_BY_SEC + 2f, held = true, stroke = true)
        assertNull(world.began(Next.JADE_SEAL))
        assertTrue(world.words.none { it.second == Step.HOME })
        world.draw()
        val ended = world.visit.sec
        world.until(ended + FOLLOW_SEC - world.dt, held = true) { lit ->
            assertTrue(lit == Next.FOLLOW || lit == Next.BLOOM)
        }
        assertNull(world.began(Next.JADE_SEAL))
        world.until(ended + FOLLOW_SEC + 2 * world.dt, held = true)
        val at = world.began(Next.JADE_SEAL)!!
        val said = world.words.first { it.second == Step.HOME }.first
        assertEquals(at, said, world.dt)
        assertTrue(at >= ended + FOLLOW_SEC - 2 * world.dt)
    }

    @Test
    fun aStrokeDuringTheFadeKeepsTheFirstReturnWords() {
        for (followsLine in listOf(true, false)) {
            saved = emptySet()
            val world = World()
            world.wordsLate = true
            world.until(HOME_BY_SEC - 0.5f, held = true)
            assertTrue(world.words.any { it.second == Step.PATH })
            world.until(HOME_BY_SEC + WORD_FADE_SEC * 0.4f, held = true)
            assertTrue("not yet on screen", world.words.none { it.second == Step.HOME })
            world.draw(followsLine)
            val strokeAt = world.visit.sec
            world.until(strokeAt + WORD_FADE_SEC * 0.5f, held = true, stroke = true)
            world.until(strokeAt + FOLLOW_SEC + WORD_FADE_SEC + 0.5f, held = true)
            val homes = world.words.filter { it.second == Step.HOME }
            assertEquals("follows $followsLine", 1, homes.size)
            assertTrue(homes[0].first >= strokeAt + FOLLOW_SEC)
            val light = world.glows.last { it.second == Next.JADE_SEAL }.first
            assertTrue("light after the answer", light >= strokeAt + FOLLOW_SEC - world.dt)
            val answer = if (followsLine) Step.FOLLOW else Step.BLOOM
            assertTrue(world.words.any { it.second == answer && it.first > strokeAt && it.first < homes[0].first })
            world.draw(!followsLine)
            world.until(world.visit.sec + WORD_FADE_SEC * 0.5f, held = true, stroke = true)
            world.until(world.visit.sec + FOLLOW_SEC + WORD_FADE_SEC + 0.5f, held = true)
            assertEquals("already presented", 1, world.words.count { it.second == Step.HOME })
        }
    }

    @Test
    fun theWayHomeGlowsWithTheBrushStillInTheHand() {
        for (drawn in listOf(false, true)) {
            saved = emptySet()
            val world = World()
            world.until(5f + random.nextFloat() * 10f)
            if (drawn) world.draw()
            world.until(HOME_BY_SEC + 1f, held = true)
            assertEquals("drawn $drawn", Next.JADE_SEAL, world.glows.last().second)
            assertEquals("drawn $drawn", HOME_BY_SEC, world.began(Next.JADE_SEAL)!!, 2 * world.dt)
        }
    }

    @Test
    fun signsOpenedAndLeftStillBringTheBrushAndTheWayHome() {
        val world = World()
        world.until(10f)
        world.until(10f + 2f + random.nextFloat() * 8f, signs = true, onThing = true)
        assertTrue(world.visit.handUsed)
        assertTrue(!world.visit.signTaken)
        world.until(HOME_BY_SEC + 1f)
        assertEquals(BRUSH_ALONE_SEC, world.began(Next.BRUSH)!!, 2 * world.dt)
        assertEquals(HOME_BY_SEC, world.began(Next.JADE_SEAL)!!, 2 * world.dt)
        world.assertCalm()
        val late = Doing(inWorld = true, ready = true, handUsed = true, storyNew = true, worldSec = 57f, quietSec = CALM_GAP_SEC)
        assertNull("the old minute still has no brush", lateAsBefore(late))
        assertEquals(Next.STORY, lateAsBefore(late.copy(worldSec = 60f)))
        assertEquals(Next.JADE_SEAL, lateAsBefore(late.copy(worldSec = 120f, quietSec = 0f)))
        assertEquals(Next.BRUSH, nextThing(late.copy(worldSec = BRUSH_ALONE_SEC, quietSec = 0f)))
        assertEquals(Next.JADE_SEAL, nextThing(late.copy(worldSec = HOME_BY_SEC, quietSec = 0f, handDue = true, storyNew = true)))
    }

    @Test
    fun theBrushComesAfterATakenSignItsActAndARestingHand() {
        repeat(20) {
            saved = emptySet()
            val world = World()
            world.until(1.2f + random.nextFloat() * 0.8f)
            world.until(world.visit.sec + 0.4f + random.nextFloat() * 0.4f, signs = true, onThing = true)
            world.visit.signTaken = true
            world.learned.did(Step.HAND)
            val took = world.visit.sec
            world.until(took + 0.3f + random.nextFloat() * 0.4f, acting = true)
            val early = minOf(world.visit.sec + BRUSH_FREE_SEC, took + BRUSH_BY_SEC)
            assertTrue("the old sign time is before the clock: $early", early < BRUSH_ALONE_SEC - 1f)
            world.until(BRUSH_ALONE_SEC - 0.3f)
            assertNull(world.began(Next.BRUSH))
            world.until(BRUSH_ALONE_SEC + 1f)
            assertEquals(BRUSH_ALONE_SEC, world.began(Next.BRUSH)!!, 2 * world.dt)
        }
    }

    @Test
    fun earlyActsDoNotBringTheBrushOrTheWayHomeBeforeTheyAreDue() {
        val world = World()
        world.until(3f)
        world.until(5f, signs = true, onThing = true)
        world.visit.signTaken = true
        world.learned.did(Step.HAND)
        world.until(7f, acting = true)
        world.until(9f, held = true)
        world.draw()
        world.until(12f, held = true)
        world.until(BRUSH_ALONE_SEC - 0.2f)
        assertNull(world.began(Next.BRUSH))
        assertNull(world.began(Next.JADE_SEAL))
        assertTrue(world.began(Next.FOLLOW) != null || world.began(Next.BLOOM) != null)
        world.until(HOME_BY_SEC + 1f)
        assertNull(world.began(Next.BRUSH))
        assertEquals(HOME_BY_SEC, world.began(Next.JADE_SEAL)!!, 2 * world.dt)

        val early = Doing(
            inWorld = true, ready = true, brushOver = true, brushUsed = true, storyNew = false,
            worldSec = BRUSH_ALONE_SEC, quietSec = CALM_GAP_SEC,
        )
        assertNull(nextThing(early))
        assertEquals(Next.JADE_SEAL, nextThing(early.copy(worldSec = HOME_BY_SEC, quietSec = 0f)))
        val signed = Doing(
            inWorld = true, ready = true, signTaken = true, freeSec = BRUSH_FREE_SEC, signSec = BRUSH_BY_SEC,
            worldSec = BRUSH_ALONE_SEC - 1f, quietSec = CALM_GAP_SEC,
        )
        assertNull(nextThing(signed))
        assertEquals(Next.BRUSH, nextThing(signed.copy(worldSec = BRUSH_ALONE_SEC, quietSec = 0f)))

        saved = emptySet()
        val covered = World()
        covered.until(HOME_BY_SEC - 1f, held = true)
        covered.draw()
        val started = covered.visit.sec
        covered.until(HOME_BY_SEC + FOLLOW_SEC + 1f, held = true) { lit ->
            if (covered.visit.sec >= HOME_BY_SEC && covered.visit.sec < started + FOLLOW_SEC - covered.dt)
                assertTrue(lit == Next.FOLLOW || lit == Next.BLOOM)
        }
        val homeAt = covered.began(Next.JADE_SEAL)!!
        assertTrue(homeAt >= HOME_BY_SEC)
        assertTrue(homeAt <= started + FOLLOW_SEC + 2 * covered.dt)
    }

    @Test
    fun theBrushComesAfterASignAlsoWhenTheHandIsAlwaysOnSomething() {
        val world = World()
        world.until(6f)
        world.until(8f, signs = true, onThing = true)
        world.visit.signTaken = true
        val took = world.visit.sec
        world.until(BRUSH_ALONE_SEC + 1f, onThing = true)
        assertTrue(took + BRUSH_BY_SEC > BRUSH_ALONE_SEC)
        assertEquals(BRUSH_ALONE_SEC, world.began(Next.BRUSH)!!, 2 * world.dt)
        saved = emptySet()
        val covered = World()
        covered.until(22f)
        covered.until(30f, signs = true, onThing = true)
        assertNull(covered.began(Next.BRUSH))
        val cleared = covered.visit.sec
        covered.until(cleared + covered.dt)
        assertEquals(cleared + covered.dt, covered.began(Next.BRUSH)!!, covered.dt)
    }

    @Test
    fun nobodyDoesAnything() {
        val world = World()
        world.until(HOME_BY_SEC + 1f)
        assertEquals(listOf(Next.HAND, Next.BRUSH, Next.JADE_SEAL), world.glows.map { it.second })
        assertEquals(CALM_GAP_SEC, world.began(Next.HAND)!!, 2 * world.dt)
        assertEquals(BRUSH_ALONE_SEC, world.began(Next.BRUSH)!!, 2 * world.dt)
        assertEquals(BRUSH_ALONE_SEC, world.ends[0], 2 * world.dt)
        assertEquals(HOME_BY_SEC, world.began(Next.JADE_SEAL)!!, 2 * world.dt)
        assertEquals(HOME_BY_SEC, world.ends[1], 2 * world.dt)
        world.assertCalm()
    }

    @Test
    fun theWayHomeGlowsInTimeWhateverIsDone() {
        repeat(100) {
            saved = emptySet()
            val world = World(storyRolled = random.nextBoolean())
            while (world.visit.sec < HOME_BY_SEC + 1f) {
                val till = world.visit.sec + 0.5f + random.nextFloat() * 12f
                val signs = random.nextInt(4) == 0
                if (random.nextInt(8) == 0) world.visit.signTaken = true
                world.until(minOf(till, HOME_BY_SEC + 1f), signs, onThing = random.nextBoolean(), held = random.nextInt(9) == 0)
            }
            // Signs that are out cover every light; once they are gone it is there.
            world.until(world.visit.sec + 0.2f)
            assertEquals(Next.JADE_SEAL, world.glows.last().second)
            world.assertCalm()
        }
        saved = emptySet()
        val covered = World()
        covered.until(HOME_BY_SEC + 4f, signs = true, onThing = true)
        assertNull(covered.began(Next.JADE_SEAL))
        val signsClear = covered.visit.sec
        covered.until(signsClear + covered.dt)
        assertEquals(signsClear + covered.dt, covered.began(Next.JADE_SEAL)!!, covered.dt)
        saved = emptySet()
        val drawing = World()
        drawing.until(HOME_BY_SEC + 3f, busy = true)
        assertTrue(drawing.glows.isEmpty())
        val drawn = drawing.visit.sec
        drawing.until(drawn + drawing.dt)
        assertEquals(drawn + drawing.dt, drawing.began(Next.JADE_SEAL)!!, drawing.dt)
    }

    @Test
    fun aHandBeforeTheWordsNeedsNone() {
        val world = World()
        world.until(random.nextFloat() * CALM_GAP_SEC * 0.5f)
        world.until(world.visit.sec + 2f, signs = true, onThing = true)
        world.until(150f)
        assertNull(world.began(Next.HAND))
        assertTrue("learned only once a sign is taken", !world.learned.has(Step.HAND))
    }

    @Test
    fun theSignsOfATreeAreNotAHandOnTheBeing() {
        val world = World()
        world.until(1f + random.nextFloat() * 4f, signs = true, scenery = true, onThing = true)
        world.until(CALM_GAP_SEC + world.visit.sec + 1f)
        assertEquals(listOf(Step.HAND), world.words.map { it.second })
    }

    @Test
    fun aSecondVisitKeepsTheOrderWithoutTheWords() {
        Step.entries.filter { it != Step.STORY }.forEach { learned().did(it) }
        val world = World()
        world.until(HOME_BY_SEC + 1f)
        assertEquals(listOf(Next.HAND, Next.BRUSH, Next.JADE_SEAL), world.glows.map { it.second })
        assertTrue(world.words.isEmpty())
        world.assertCalm()
    }

    @Test
    fun returnInTheMiddleBeginsAgain() {
        val first = World()
        first.until(CALM_GAP_SEC + random.nextFloat() * 20f)
        // The stage takes a new Visit at the desk; what was not done is said again, after the same calm.
        val again = World()
        again.until(CALM_GAP_SEC - 0.2f)
        assertTrue(again.glows.isEmpty())
        again.until(CALM_GAP_SEC + 1f)
        assertEquals(listOf(Step.HAND), again.words.map { it.second })
    }

    @Test
    fun aHandOnTheWordsTheThreadOrTheDotRestsOnThem() {
        repeat(500) {
            // The words were made facing where the person stood; the person has walked on since.
            val made = P3(range(-0.3f, 0.3f), range(1f, 2f), range(-0.3f, 0.3f))
            val tip = P3(range(-1f, 1f), range(0f, 1.5f), -range(2f, 5f))
            val at = P3(tip.x + range(-0.8f, 0.8f), tip.y + range(0.6f, 1.2f), tip.z)
            val normal = (made - at).unit()!!
            val right = P3(normal.z, 0f, -normal.x).unit()!!
            val from = at - normal.cross(right) * 0.05f
            val spot = GuideSpot(at, normal, range(0.2f, 0.9f), range(0.05f, 0.2f), from, tip)
            val eye = made + P3(range(-1.5f, 1.5f), 0f, range(-0.5f, 0.5f))
            fun ray(to: P3) = HandRay(eye, to - eye)
            for (t in listOf(0f, random.nextFloat(), 1f)) assertTrue("thread $t", spot.under(ray(sag(from, tip, t))))
            for (side in listOf(-0.95f, 0.95f)) assertTrue("an end of the words", spot.under(ray(at + right * (spot.halfWide * side))))
            assertTrue("far over them", !spot.under(ray(at + P3(0f, 2f, 0f))))
            assertTrue("away", !spot.under(HandRay(eye, eye - at)))
        }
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

    /**
     * The world schedule before these deadlines: follow, then home at two minutes, then the calm turn.
     * A hand that opened signs and took none got no brush at a minute, and the story instead.
     */
    private fun lateAsBefore(d: Doing): Next? {
        val brushAlone = 60f
        val homeBy = 120f
        if (!d.ready || d.busy || !d.inWorld) return null
        if (d.followSec != null && d.followSec < FOLLOW_SEC) return if (d.follows) Next.FOLLOW else Next.BLOOM
        if (d.worldSec >= homeBy) return Next.JADE_SEAL
        if (d.brushHeld && !d.brushUsed && d.pathNew) return Next.PATH
        if (d.brushHeld && d.brushUsed && d.putBackNew && d.idleSec >= PUT_BACK_SEC) return Next.PUT_BACK
        if (d.worldSec > homeBy - CALM_GAP_SEC) return d.turn.takeIf { it == Next.JADE_SEAL }
        if (d.brushHeld && !d.brushUsed) return null
        fun calm(): Next? {
            if (d.handDue) return Next.HAND
            if (!d.brushUsed && !d.brushHeld && !d.brushOver) {
                if (d.turn == Next.BRUSH) return Next.BRUSH
                if (d.signTaken) return Next.BRUSH.takeIf { d.freeSec >= BRUSH_FREE_SEC || d.signSec >= BRUSH_BY_SEC }
                if (d.worldSec < brushAlone) return null
                if (!d.handUsed) return Next.BRUSH
            }
            return if (d.storyNew && !d.storyOver) Next.STORY else Next.JADE_SEAL
        }
        return calm()?.takeIf { it == d.turn || d.quietSec >= CALM_GAP_SEC }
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
            // Half the height of the words about the hand is 0.074 for each metre away: they and a thread are over it.
            if (step == Step.HAND && at.y - eye.y < 0.4f * away && !beside) assertTrue("clear", at.y - 0.074f * away > maxOf(top, being.top) + 0.05f * away)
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
