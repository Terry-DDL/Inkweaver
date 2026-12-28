package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.Press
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

    @Test fun stoneAndPotAreSmallMeshesOfTheAskedSize() {
        for (land in StoneLand.entries) {
            val stone = StoneShapes.stone(land)
            val pot = StoneShapes.pot()
            assertTrue("${stone.triangles} + ${pot.triangles}", stone.triangles + pot.triangles <= 6_000)
            for (mesh in listOf(stone, pot, StoneShapes.shadow())) {
                assertEquals(mesh.positions.size / 3 * 4, mesh.colors.size)
                assertTrue(mesh.indices.all { it in 0 until mesh.positions.size / 3 })
            }
            val p = points(stone)
            assertEquals(StoneShapes.TOP_M, p.maxOf { it.y }, 1e-4f)
            assertTrue("it reaches into the ground", p.minOf { it.y } < -0.1f)
            val top = p.filter { it.y == StoneShapes.TOP_M }
            assertTrue("width", top.maxOf { it.x } - top.minOf { it.x } in 0.3f..0.45f)
            assertTrue("about 0.55 m wide", p.maxOf { it.x } - p.minOf { it.x } >= 0.5f)
        }
    }

    @Test fun theStoneFacesOutward() {
        // The signed volume of the closed side of the rock and of the pot's wall: faces wound outward count as positive.
        val mesh = StoneShapes.stone(StoneLand.MEADOW)
        val p = points(mesh)
        var volume = 0f
        for (t in 0 until StoneShapes.ROCK_TRIANGLES) {
            val a = p[mesh.indices[t * 3]]; val b = p[mesh.indices[t * 3 + 1]]; val c = p[mesh.indices[t * 3 + 2]]
            volume += (a.x * (b.y * c.z - b.z * c.y) + a.y * (b.z * c.x - b.x * c.z) + a.z * (b.x * c.y - b.y * c.x)) / 6f
        }
        assertTrue("volume $volume", volume > 0.07f)
    }

    @Test fun itStandsAheadAndToTheRightAndClearOfWhatGrows() {
        repeat(300) {
            val head = head()
            val spot = StoneSpot.beside(head) { _, _ -> true }
            val dx = spot.x - head.x; val dz = spot.z - head.z
            assertEquals("seed $seed", 2.45f, dx * head.rz - dz * head.rx, 1e-3f)
            assertEquals("seed $seed", 1.15f, dx * head.rx + dz * head.rz, 1e-3f)
            // Its front is towards the person.
            val front = spot.at(P3(0f, 0f, 1f), 0f) - P3(spot.x, 0f, spot.z)
            assertTrue("seed $seed", front.x * -dx + front.z * -dz > 0.99f * hypot(dx, dz))
            // A tree stands where it would be.
            val clear = { x: Float, z: Float -> hypot(x - spot.x, z - spot.z) > 0.4f }
            val moved = StoneSpot.beside(head, clear = clear)
            assertTrue("seed $seed", clear(moved.x, moved.z))
            assertTrue("seed $seed: still at the right", (moved.x - head.x) * head.rx + (moved.z - head.z) * head.rz > 0.5f)
            val nowhere = StoneSpot.beside(head) { _, _ -> false }
            assertEquals("seed $seed", spot.x, nowhere.x, 1e-4f)
        }
    }

    @Test fun whereTheFirstPlacesAreTakenItFindsAnotherClearOne() {
        repeat(300) {
            val head = head()
            // Everything within some way of the wanted place is taken: trees, or a steep slope.
            val first = StoneSpot.beside(head) { _, _ -> true }
            val taken = range(0.5f, 0.9f)
            val clear = { x: Float, z: Float -> hypot(x - first.x, z - first.z) > taken }
            val spot = StoneSpot.beside(head, clear = clear)
            assertTrue("seed $seed", clear(spot.x, spot.z))
            assertTrue("seed $seed: at the right", (spot.x - head.x) * head.rx + (spot.z - head.z) * head.rz > 0f)
            assertTrue("seed $seed: near", hypot(spot.x - head.x, spot.z - head.z) < 3.5f)
        }
    }

    @Test fun whereNoPlaceIsClearItStandsFreeAndInReach() {
        repeat(300) {
            val head = head()
            // The place the world keeps free: somewhere before the person.
            val kept = StoneSpot.beside(head) { _, _ -> true }.let { it.x + range(-0.5f, 0.5f) to it.z + range(-0.5f, 0.5f) }
            val free = { x: Float, z: Float -> hypot(x - kept.first, z - kept.second) < 0.05f }
            val spot = StoneSpot.beside(head, kept, free) { _, _ -> false }
            assertEquals("seed $seed", kept.first, spot.x, 1e-4f)
            assertEquals("seed $seed", kept.second, spot.z, 1e-4f)
            // Far from it, the left side is taken before anything that is not clear.
            val far = head.x + 20f to head.z
            val left = { x: Float, z: Float -> (x - head.x) * head.rx + (z - head.z) * head.rz < -0.3f }
            val other = StoneSpot.beside(head, far, free, left)
            assertTrue("seed $seed", left(other.x, other.z))
            assertTrue("seed $seed: near", hypot(other.x - head.x, other.z - head.z) < StoneSpot.REACH_M)
        }
    }

    @Test fun lettingGoLeavesNothingHeldAndDrawsNoWay() {
        val lines = ArrayList<LineStep>()
        val brush = BrushHold { step, _ -> lines.add(step) }
        val crush = SealCrush()
        val press = Press()
        val pads = booleanArrayOf(true)
        val seal = SealPress().also { it.pointed = true }
        brush.tapPot(0)
        brush.press(1, P3(0f, 0f, -1f))
        brush.drag(2, P3(range(-1f, 1f), 0f, -2f))
        crush.held = true
        repeat(10) { crush.tick(1f / 60f) }
        press.down()
        letGoOfHolds(brush, crush, pads, press, listOf(seal))
        brush.release(3)
        assertEquals("seed $seed: an unfinished line is not ended", listOf(LineStep.BEGIN, LineStep.MOVE), lines)
        assertFalse(brush.held || brush.drawing || crush.held || pads[0] || press.down || seal.pointed)
        assertEquals(0f, crush.cracks, 0f)
        // Nothing breaks it unless it is pressed anew.
        repeat(600) { assertFalse(crush.tick(1f / 60f)) }
    }

    @Test fun aBrokenSealStaysBrokenWhenLetGo() {
        val crush = SealCrush().also { it.held = true }
        repeat(600) { crush.tick(1f / 60f) }
        val burst = crush.burst
        letGoOfHolds(BrushHold { _, _ -> }, crush, booleanArrayOf(false), Press(), emptyList())
        assertEquals(burst, crush.burst, 0f)
    }

    @Test fun itIsLeftBehindOnlyWhenFarAndUnseen() {
        repeat(300) {
            val spot = StoneSpot(range(-2f, 2f), range(-2f, 2f), 0f)
            val way = range(-3.14f, 3.14f)
            fun looking(far: Float, at: Boolean): HeadView {
                val x = spot.x + far * sin(way); val z = spot.z + far * cos(way)
                val view = (P3(spot.x - x, StoneShapes.TOP_M - 1.6f, spot.z - z)).unit()!! * if (at) 1f else -1f
                return HeadView(x, 1.6f, z, view.x, view.y, view.z)
            }
            assertFalse("seed $seed", spot.leftBehind(looking(range(0.3f, 5.9f), at = false)))
            assertFalse("seed $seed: seen", spot.leftBehind(looking(range(6.1f, 30f), at = true)))
            assertTrue("seed $seed", spot.leftBehind(looking(range(6.1f, 30f), at = false)))
        }
    }

    @Test fun onASlopeEverythingStandsOnTheStone() {
        repeat(100) {
            val spot = StoneSpot(range(-4f, 4f), range(-4f, 4f), range(-180f, 180f))
            val ground = range(-2f, 3f)
            val on = spot.at(StoneThings.SEAL, ground)
            assertEquals("seed $seed", ground + StoneShapes.TOP_M, on.y, 1e-4f)
            assertTrue("seed $seed", hypot(on.x - spot.x, on.z - spot.z) < StoneShapes.HALF_WIDE_M)
        }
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

    @Test fun onlyAHeldBrushDrawsAndItGoesBack() {
        val lines = ArrayList<LineStep>()
        val brush = BrushHold { step, _ -> lines.add(step) }
        val at = P3(0f, 0f, -1f)
        brush.press(0, at); brush.drag(10, at); brush.release(20)
        assertTrue("an empty hand draws nothing", lines.isEmpty())
        brush.tapPot(100)
        assertTrue(brush.held)
        brush.press(200, at); brush.drag(300, at)
        brush.tick(20_000)
        assertTrue("not while it draws", brush.held)
        brush.release(20_000)
        assertEquals(listOf(LineStep.BEGIN, LineStep.MOVE, LineStep.END), lines)
        brush.tick(20_000 + BrushHold.BACK_AFTER_MS - 1)
        assertTrue(brush.held)
        brush.tick(20_000 + BrushHold.BACK_AFTER_MS)
        assertFalse(brush.held)
    }

    @Test fun aDragThatMissedTheGroundAtFirstDrawsFromWhereItFindsIt() {
        repeat(100) {
            val lines = ArrayList<Pair<LineStep, P3?>>()
            val brush = BrushHold { step, at -> lines.add(step to at) }
            brush.tapPot(0)
            // The ground does not answer when the drag begins. Then it does, some moves later.
            brush.press(1, null)
            val places = List(1 + random.nextInt(20)) { P3(range(-3f, 3f), 0f, range(-3f, 3f)) }
            places.forEachIndexed { i, p -> brush.drag(10L + i, p) }
            brush.release(100); brush.release(101)
            assertEquals("seed $seed", listOf(LineStep.BEGIN) + List(places.size - 1) { LineStep.MOVE } + LineStep.END, lines.map { it.first })
            assertSame("seed $seed", places.first(), lines.first().second)
            assertSame("seed $seed", places.last(), lines.last().second)
        }
    }

    @Test fun whileADragHasTheBrushNoTimerAndNoPotTapTakesIt() {
        repeat(100) {
            val lines = ArrayList<LineStep>()
            val brush = BrushHold { step, _ -> lines.add(step) }
            fun at() = P3(range(-3f, 3f), 0f, range(-3f, 3f))
            brush.tapPot(0)
            brush.press(1, at().takeIf { random.nextBoolean() })
            var now = 1L
            // It waits for the ground or draws, however long, and the other input taps the pot.
            repeat(1 + random.nextInt(10)) {
                now += random.nextLong(3 * BrushHold.BACK_AFTER_MS)
                if (random.nextBoolean()) brush.tapPot(now)
                brush.tick(now)
                if (random.nextBoolean()) brush.drag(now, at().takeIf { random.nextBoolean() })
                assertTrue("seed $seed: still in the hand", brush.held)
            }
            brush.drag(now, at())
            brush.release(now)
            assertEquals("seed $seed: $lines", listOf(LineStep.BEGIN), lines.filter { it != LineStep.MOVE && it != LineStep.END })
            assertEquals("seed $seed: $lines", LineStep.END, lines.last())
            brush.tick(now + BrushHold.BACK_AFTER_MS)
            assertFalse("seed $seed: idle, it goes back", brush.held)
        }
    }

    @Test fun onceTheBrushLeftTheHandThatDragIsOver() {
        repeat(100) {
            val lines = ArrayList<LineStep>()
            val brush = BrushHold { step, _ -> lines.add(step) }
            fun at() = P3(range(-3f, 3f), 0f, range(-3f, 3f))
            brush.tapPot(0)
            brush.press(1, at().takeIf { random.nextBoolean() })
            repeat(random.nextInt(5)) { brush.drag(2, at()) }
            // Return, pause or a cancelled drag; then the brush is taken again while the old drag still moves.
            brush.drop()
            brush.tapPot(3)
            val before = lines.toList()
            repeat(1 + random.nextInt(5)) { brush.drag(4, at()) }
            brush.release(5)
            assertEquals("seed $seed: a new line needs a new down", before, lines)
            brush.press(6, at()); brush.release(7)
            assertEquals("seed $seed", before + LineStep.BEGIN + LineStep.END, lines)
        }
    }

    /** The way back: whatever is done with the brush, holding the seal breaks it. */
    @Test fun theSealStillBreaksWithTheBrushInTheHand() {
        val brush = BrushHold { _, _ -> }
        brush.tapPot(0)
        brush.press(1, P3(0f, 0f, -1f))
        val crush = SealCrush()
        crush.held = true
        var burst = false
        repeat(600) { burst = crush.tick(1f / 60f) || burst }
        assertTrue(burst)
    }
}
