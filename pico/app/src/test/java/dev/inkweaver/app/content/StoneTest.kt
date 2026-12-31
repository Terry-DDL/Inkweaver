package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.MoodPalette
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.length
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class StoneTest {
    private val seed = System.nanoTime()
    private val random = Random(seed)
    private fun range(a: Float, b: Float) = a + (b - a) * random.nextFloat()

    private fun head(x: Float = range(-3f, 3f), z: Float = range(-3f, 3f), turn: Float = range(-3.14f, 3.14f), down: Float = range(-0.6f, 0.2f)) =
        HeadView(x, range(1.0f, 1.8f), z, -sin(turn) * cos(down), sin(down), -cos(turn) * cos(down), cos(turn), -sin(turn))

    private fun points(mesh: StoneMesh) = List(mesh.positions.size / 3) { P3(mesh.positions[it * 3], mesh.positions[it * 3 + 1], mesh.positions[it * 3 + 2]) }

    @Test fun theStoneIsASmallRockThatFloats() {
        for (land in StoneLand.entries) for (hour in StoneHour.entries) {
            val stone = StoneShapes.stone(land, hour)
            val pot = StoneShapes.pot()
            val mist = StoneShapes.mist(hour)
            val all = stone.triangles + pot.triangles + mist.triangles
            assertTrue("$all triangles", all <= 2_600)
            for (mesh in listOf(stone, pot, mist)) {
                assertEquals(mesh.positions.size / 3 * 4, mesh.colors.size)
                assertTrue(mesh.indices.all { it in 0 until mesh.positions.size / 3 })
            }
            val p = points(stone)
            assertTrue("only small plants over its top", p.maxOf { it.y } in 0.01f..StoneShapes.POT_HIGH_M)
            assertEquals("its foot", -StoneShapes.DEPTH_M, p.minOf { it.y }, 0.06f)
            val wide = (p.maxOf { it.x } - p.minOf { it.x }) * StoneShapes.SIZE
            assertTrue("about a third of a metre: $wide", wide in 0.28f..0.42f)
        }
    }

    @Test fun theRockIsOneClosedBodyThatNarrowsToAFoot() {
        for (land in StoneLand.entries) {
            val rock = StoneShapes.body(land)
            assertTrue("${rock.triangles}", rock.triangles in 800..1_100)
            val edges = HashMap<Pair<Int, Int>, Int>()
            val p = points(rock)
            var volume = 0f
            for (f in rock.indices.toList().chunked(3)) {
                for (k in 0..2) edges.merge(f[k] to f[(k + 1) % 3], 1, Int::plus)
                volume += p[f[0]].dot(p[f[1]].cross(p[f[2]])) / 6f
            }
            assertTrue("no plate and no hole: every edge has its other side", edges.all { (e, n) -> n == 1 && edges[e.second to e.first] == 1 })
            assertTrue("seen from outside: $volume", volume > 0.01f)
            fun wide(y: ClosedFloatingPointRange<Float>) = p.filter { it.y in y }.let { at -> at.maxOf { it.x } - at.minOf { it.x } }
            val d = StoneShapes.DEPTH_M
            assertTrue("shoulder over foot", wide(-0.3f * d..0f) > 1.6f * wide(-1.1f * d..-0.8f * d))
        }
    }

    @Test fun theThingsStandOnItsTopAndNothingOfItBuriesThem() {
        for (land in StoneLand.entries) {
            val p = points(StoneShapes.stone(land))
            val rock = points(StoneShapes.body(land))
            for (thing in listOf(StoneThings.POT, StoneThings.SEAL)) {
                fun near(at: List<P3>, far: Float) = at.filter { hypot(it.x - thing.x, it.z - thing.z) < far }
                assertEquals("flat under it", 0f, near(rock, 0.09f).maxOf { it.y }, 0.003f)
                assertTrue("not sunk in the moss", near(p, 0.035f).all { it.y < 0.02f })
            }
        }
    }

    @Test fun inAStormItIsDullAndGreyButNotNight() {
        for (land in StoneLand.entries) {
            fun colours(hour: StoneHour) = StoneShapes.stone(land, hour).colors.toList().chunked(4)
            fun light(hour: StoneHour) = colours(hour).map { it[0] * 0.3f + it[1] * 0.59f + it[2] * 0.11f }.average()
            fun colour(hour: StoneHour) = colours(hour).map { (it.take(3).max() - it.take(3).min()) / it.take(3).max().coerceAtLeast(1e-4f) }.average()
            val day = light(StoneHour.DAY); val storm = light(StoneHour.STORM)
            assertTrue("$land: storm $storm day $day", storm < 0.6 * day)
            assertTrue("$land: storm $storm night ${light(StoneHour.NIGHT)}", storm > light(StoneHour.NIGHT))
            assertTrue("$land: greyer", colour(StoneHour.STORM) < 0.85 * colour(StoneHour.DAY))
        }
        for (palette in MoodPalette.entries) assertEquals("$palette", palette.name.endsWith("STORM"), StoneHour.of(palette) == StoneHour.STORM)
    }

    @Test fun byNightItIsDark() {
        for (land in StoneLand.entries) {
            fun light(hour: StoneHour) = StoneShapes.stone(land, hour).colors.let { c -> (c.indices step 4).map { c[it] * 0.3f + c[it + 1] * 0.59f + c[it + 2] * 0.11f }.average() }
            assertTrue("night ${light(StoneHour.NIGHT)} day ${light(StoneHour.DAY)}", light(StoneHour.NIGHT) < 0.45 * light(StoneHour.DAY))
        }
        for (palette in MoodPalette.entries) {
            val hour = StoneHour.of(palette)
            assertEquals("$palette", palette.name.endsWith("NIGHT"), hour == StoneHour.NIGHT)
        }
    }

    @Test fun itFloatsLowAtTheRightAboutAMetreOffWhereverTheHeadLooks() {
        repeat(300) {
            val head = head()
            val stone = StoneFloat().also { it.step(head, 0f) }
            val to = P3(stone.x - head.x, stone.y - head.y, stone.z - head.z)
            assertEquals("seed $seed", 1.12f, to.length(), 0.08f)
            assertTrue("seed $seed: right", to.x * head.rx + to.z * head.rz > 0.35f)
            val ahead = to.dot(P3(head.fx, head.fy, head.fz))
            assertTrue("seed $seed: ahead", ahead > 0.8f)
            // Under the line of sight.
            val up = P3(head.rx, 0f, head.rz).cross(P3(head.fx, head.fy, head.fz))
            assertTrue("seed $seed: low", to.dot(up) < -0.3f)
            // Its front is towards the person, its things on its top.
            val front = stone.at(P3(0f, 0f, 1f)) - P3(stone.x, stone.y, stone.z)
            assertTrue("seed $seed", front.x * -to.x + front.z * -to.z > 0.99f * front.length() * hypot(to.x, to.z))
            val on = stone.at(StoneThings.SEAL)
            assertEquals("seed $seed", stone.y, on.y, 1e-5f)
            assertTrue("seed $seed", hypot(on.x - stone.x, on.z - stone.z) < StoneShapes.HALF_WIDE_M * StoneShapes.SIZE)
        }
    }

    @Test fun itComesAfterATurningHeadLateAndSoftly() {
        repeat(100) {
            val from = range(-3.14f, 3.14f)
            val by = range(0.4f, 2.5f) * if (random.nextBoolean()) 1f else -1f
            val down = range(-0.6f, 0.2f)
            val x = range(-2f, 2f); val z = range(-2f, 2f)
            fun looking(turn: Float) = HeadView(x, 1.6f, z, -sin(turn) * cos(down), sin(down), -cos(turn) * cos(down), cos(turn), -sin(turn))
            val stone = StoneFloat().also { it.step(looking(from), 0f) }
            val goal = StoneFloat().also { it.step(looking(from + by), 0f) }
            fun far() = hypot(stone.x - goal.x, stone.z - goal.z)
            val all = far()
            var last = P3(stone.x, stone.y, stone.z)
            var most = 0f
            repeat(12) { stone.step(looking(from + by), 1f / 90f) }
            assertTrue("seed $seed: late", far() > all * 0.6f)
            last = P3(stone.x, stone.y, stone.z)
            repeat(360) {
                stone.step(looking(from + by), 1f / 90f)
                val now = P3(stone.x, stone.y, stone.z)
                most = maxOf(most, (now - last).length())
                last = now
            }
            assertTrue("seed $seed: there in four seconds, ${far()}", far() < 0.05f)
            assertTrue("seed $seed: never a jump, $most", most < 0.06f)
        }
    }

    @Test fun oneThingGlowsAtATime() {
        val desk = Doing(inWorld = false, ready = true)
        assertEquals("an empty sheet", Next.SHEET, nextThing(desk))
        assertNull(nextThing(desk.copy(strokes = 1, restSec = REST_SEC - 0.1f)))
        assertEquals(Next.RED_SEAL, nextThing(desk.copy(strokes = 1 + random.nextInt(40), restSec = REST_SEC)))
        assertNull("sealed", nextThing(desk.copy(strokes = 3, restSec = 9f, marked = true)))
        assertEquals(Next.PAPER, nextThing(desk.copy(strokes = 3, marked = true, finished = true)))
        val world = Doing(inWorld = true, ready = true)
        assertEquals(Next.BRUSH, nextThing(world.copy(worldSec = range(BRUSH_ALONE_SEC, 90f))))
        assertNull("he has it", nextThing(world.copy(brushHeld = true)))
        assertEquals(Next.JADE_SEAL, nextThing(world.copy(brushHeld = random.nextBoolean(), brushUsed = true)))
        assertEquals(Next.JADE_SEAL, nextThing(world.copy(worldSec = HOME_BY_SEC)))
        assertNull(nextThing(world.copy(ready = false)))
        assertNull(nextThing(world.copy(brushUsed = true, busy = true)))
    }

    @Test fun lettingGoLeavesNothingHeldAndDrawsNoWay() {
        val lines = ArrayList<LineStep>()
        val brush = BrushHold { step, _ -> lines.add(step) }
        val crush = SealCrush()
        val press = Press()
        val seal = SealPress().also { it.pointed = true }
        brush.tapPot()
        brush.press(P3(0f, 0f, -1f))
        brush.drag(P3(range(-1f, 1f), 0f, -2f))
        crush.take()
        crush.gripped = true
        repeat(10) { crush.tick(1f / 60f) }
        press.down()
        letGoOfHolds(brush, crush, press, listOf(seal))
        brush.release()
        assertEquals("seed $seed: an unfinished line is not ended", listOf(LineStep.BEGIN, LineStep.MOVE), lines)
        assertFalse(brush.held || brush.drawing || crush.held || press.down || seal.pointed)
        assertEquals(0f, crush.cracks, 0f)
        // Nothing breaks it unless it is touched anew.
        repeat(600) { assertFalse(crush.tick(1f / 60f)) }
    }

    @Test fun aBrokenSealStaysBrokenWhenLetGo() {
        val crush = SealCrush().also { it.take() }
        repeat(600) { crush.tick(1f / 60f) }
        val burst = crush.burst
        letGoOfHolds(BrushHold { _, _ -> }, crush, Press(), emptyList())
        assertEquals(burst, crush.burst, 0f)
    }

    @Test fun thePadsLieOverTheThingsAsThePersonSeesThem() {
        repeat(300) {
            val middle = P3(range(-2f, 2f), range(0f, 1f), range(-2f, 2f))
            val eyes = middle + P3(range(-2f, 2f), range(0.3f, 1.5f), range(-2f, 2f))
            val thing = middle + P3(range(-0.1f, 0.1f), range(-0.1f, 0.1f), range(-0.1f, 0.1f))
            val (right, up) = onPad(thing, middle, eyes) ?: return@repeat
            val n = (eyes - middle).unit()!!
            val side = P3(n.z, 0f, -n.x).unit()!!
            val high = P3(n.y * side.z - n.z * side.y, n.z * side.x - n.x * side.z, n.x * side.y - n.y * side.x)
            val place = middle + side * right + high * up
            val a = (place - eyes).unit()!!; val b = (thing - eyes).unit()!!
            assertTrue("seed $seed: ${a.x - b.x} ${a.y - b.y}", abs(a.x - b.x) + abs(a.y - b.y) + abs(a.z - b.z) < 1e-3f)
            assertTrue("seed $seed: up is up", high.y >= 0f)
        }
    }

    @Test fun onlyAHeldBrushDrawsAndNothingButThePotTakesIt() {
        val lines = ArrayList<LineStep>()
        val brush = BrushHold { step, _ -> lines.add(step) }
        val at = P3(0f, 0f, -1f)
        brush.press(at); brush.drag(at); brush.release()
        assertTrue("an empty hand draws nothing", lines.isEmpty())
        brush.tapPot()
        assertTrue(brush.held)
        brush.press(at); brush.drag(at)
        brush.tapPot()
        assertTrue("not while it draws", brush.held)
        brush.release()
        assertEquals(listOf(LineStep.BEGIN, LineStep.MOVE, LineStep.END), lines)
        assertTrue("it stays in the hand", brush.held)
        brush.tapPot()
        assertFalse(brush.held)
    }

    @Test fun aDragThatMissedTheGroundAtFirstDrawsFromWhereItFindsIt() {
        repeat(100) {
            val lines = ArrayList<Pair<LineStep, P3?>>()
            val brush = BrushHold { step, at -> lines.add(step to at) }
            brush.tapPot()
            // The ground does not answer when the drag begins. Then it does, some moves later.
            brush.press(null)
            val places = List(1 + random.nextInt(20)) { P3(range(-3f, 3f), 0f, range(-3f, 3f)) }
            places.forEach { brush.drag(it) }
            brush.release(); brush.release()
            assertEquals("seed $seed", listOf(LineStep.BEGIN) + List(places.size - 1) { LineStep.MOVE } + LineStep.END, lines.map { it.first })
            assertSame("seed $seed", places.first(), lines.first().second)
            assertSame("seed $seed", places.last(), lines.last().second)
        }
    }

    @Test fun onceTheBrushLeftTheHandThatDragIsOver() {
        repeat(100) {
            val lines = ArrayList<LineStep>()
            val brush = BrushHold { step, _ -> lines.add(step) }
            fun at() = P3(range(-3f, 3f), 0f, range(-3f, 3f))
            brush.tapPot()
            brush.press(at().takeIf { random.nextBoolean() })
            repeat(random.nextInt(5)) { brush.drag(at()) }
            // Return, pause or a cancelled drag; then the brush is taken again while the old drag still moves.
            brush.drop()
            brush.tapPot()
            val before = lines.toList()
            repeat(1 + random.nextInt(5)) { brush.drag(at()) }
            brush.release()
            assertEquals("seed $seed: a new line needs a new down", before, lines)
            brush.press(at()); brush.release()
            assertEquals("seed $seed", before + LineStep.BEGIN + LineStep.END, lines)
        }
    }

    /** Frames of any length until it bursts, and how long that took; null when it never does. */
    private fun SealCrush.run(brushHome: () -> Boolean = { true }, each: () -> Unit = {}): Float? {
        var sec = 0f
        repeat(2_000) {
            each()
            val dt = range(0.005f, 0.05f)
            sec += dt
            if (tick(dt, brushHome())) return sec
        }
        return null
    }

    @Test fun oneTouchBreaksTheSealByItselfInTheTimeOfAFullHold() {
        repeat(100) {
            val crush = SealCrush()
            assertTrue(tapSeal(crush) { false })
            // Nothing more is told to it: that the finger left it early changes nothing.
            val took = crush.run()!!
            assertEquals("seed $seed", SealCrush.CRACK_SECONDS, took, 0.051f)
        }
    }

    @Test fun moreTouchesWhileItBreaksDoNothingAndItBurstsOnce() {
        repeat(100) {
            val crush = SealCrush()
            crush.take()
            val took = crush.run(each = { if (random.nextBoolean()) assertFalse("seed $seed", crush.take()) })!!
            assertEquals("seed $seed", SealCrush.CRACK_SECONDS, took, 0.051f)
            repeat(200) {
                assertFalse("seed $seed", crush.take())
                assertFalse("seed $seed: home once", crush.tick(range(0f, 0.05f)))
            }
        }
    }

    @Test fun aFistThatOpensEarlyLeavesTheSealWhole() {
        repeat(100) {
            val crush = SealCrush()
            // A few short grips one after another, each let go before the end.
            repeat(1 + random.nextInt(4)) {
                crush.gripped = true
                var sec = range(0.02f, SealCrush.CRACK_SECONDS - 0.06f)
                while (sec > 0f) { assertFalse("seed $seed", crush.tick(0.02f)); sec -= 0.02f }
                crush.gripped = false
                repeat(40) { assertFalse("seed $seed", crush.tick(0.02f)) }
                assertEquals("seed $seed", 0f, crush.cracks, 0f)
            }
            assertNull("seed $seed", crush.run())
        }
    }

    @Test fun aFistThatStaysClosedBreaksTheSealOnceInTheSameTime() {
        repeat(100) {
            val crush = SealCrush().also { it.gripped = true }
            assertEquals("seed $seed", SealCrush.CRACK_SECONDS, crush.run()!!, 0.051f)
            // The fist is still closed in the next frames.
            repeat(200) {
                crush.gripped = true
                assertFalse("seed $seed: home once", crush.tick(range(0f, 0.05f)))
            }
        }
    }

    @Test fun aTouchStaysWhenAFistOnItOpens() {
        repeat(100) {
            val crush = SealCrush().also { it.gripped = true }
            repeat(random.nextInt(10)) { crush.tick(0.02f) }
            crush.take()
            crush.gripped = false
            assertNotNull("seed $seed", crush.run())
        }
    }

    @Test fun aTouchWithTheBrushInTheHandSendsItHomeAndThenTheSealBreaks() {
        repeat(100) {
            val brush = BrushHold { _, _ -> }
            val crush = SealCrush()
            brush.tapPot()
            crush.take()
            assertTrue(brushBackFirst(crush.taken, brush))
            // It flies for a while: no crack runs before it stands in its pot.
            repeat(random.nextInt(200)) { assertFalse(crush.tick(0.02f, brushHome = false)) }
            assertEquals("seed $seed", 0f, crush.cracks, 0f)
            assertNotNull("seed $seed", crush.run())
            assertFalse(brush.held)
        }
    }

    @Test fun aClickThatIsOnASignTakesTheSignAndNotTheSeal() {
        val crush = SealCrush()
        var signs = 0
        assertFalse(tapSeal(crush) { signs++; true })
        assertEquals(1, signs)
        assertNull("the seal stands", crush.run())
    }

    @Test fun returnWhileItBreaksLeavesItWholeAndItNeverBursts() {
        repeat(100) {
            val crush = SealCrush()
            crush.take()
            var sec = range(0f, SealCrush.CRACK_SECONDS - 0.06f)
            while (sec > 0f) { assertFalse(crush.tick(0.02f)); sec -= 0.02f }
            letGoOfHolds(BrushHold { _, _ -> }, crush, Press(), emptyList())
            assertNull("seed $seed", crush.run())
            assertEquals(0f, crush.cracks, 0f)
        }
    }
}
