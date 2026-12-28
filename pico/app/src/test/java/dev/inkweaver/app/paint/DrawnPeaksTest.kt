package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.parsed
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DrawnPeaksTest {
    /** The part of a crag's foot that is rock; the rest runs out thin over the ground. */
    private val solidPart = 0.76f

    @get:Rule val seed = TestSeed

    @Test
    fun denseForegroundStandsApartInFrontAndInsideTheStagingAngle() {
        val random = Random(TestSeed.value)
        val kinds = listOf("house", "pine", "bamboo", "pavilion", "plum", "pagoda", "rock", "willow")
        for (peaks in listOf(1, 3)) repeat(12) { run ->
            val mountains = List(peaks) {
                val x = if (peaks == 1) 0f else (it - 1) * 18f + random.nextFloat() * 4f
                """{"k":"mountain","x":$x,"z":${-30 - random.nextInt(10)},"s":${10 + random.nextInt(14)}}"""
            }
            val count = if (run % 2 == 0) 12 else 5 + random.nextInt(7)
            val props = List(count) {
                """{"k":"${kinds.random(random)}","x":${random.nextInt(-15, 16)},"z":${-random.nextInt(8, 22)},"s":${0.7f + random.nextFloat() * 0.6f}}"""
            }
            val scene = paint("grass", random.nextLong(), *(mountains + props).toTypedArray())
            val drawn = scene.worldItems.filter { it.drawnScenery }
            val rocks = drawn.filter { it.kind == WorldKind.MOUNTAIN }
            val foreground = drawn - rocks.toSet()
            assertEquals("Nothing drawn is left out", count, foreground.size)
            for (a in foreground.indices) for (b in a + 1 until foreground.size) {
                val p = foreground[a]
                val q = foreground[b]
                val apart = hypot(p.x - q.x, p.z - q.z)
                assertTrue("${p.kind} and ${q.kind} are $apart m apart", apart >= p.core + q.core)
            }
            for (prop in foreground) {
                val depth = WorldLayout.VIEWER_Z - prop.z
                val angle = abs(atan2(prop.x, depth))
                assertTrue("${prop.kind} at $depth", depth > 0f)
                // Measured on the painted rock: nothing stands within its solid part, inside the thin apron.
                for (rock in rocks) for (range in scene.itemRanges.getValue(rock)) {
                    if (range.batch.texture != PaintTexture.GRAIN || range.batch.twoSided) continue
                    assertTrue("${prop.kind} at ${prop.x}, $depth stands in the rock", !rockOver(range.batch,
                        rock.x + (prop.x - rock.x) / solidPart, rock.z + (prop.z - rock.z) / solidPart, range.from until range.to))
                }
                assertTrue("${prop.kind} at ${Math.toDegrees(angle.toDouble())} degrees", angle <= Math.toRadians(50.01))
            }
        }
    }

    @Test
    fun aBuildingKeepsItsWholeOutlineOutOfTheRock() {
        val random = Random(TestSeed.value)
        val buildings = listOf("house", "pavilion", "pagoda", "hut", "gate")
        repeat(16) {
            // Drawn behind the peaks, so the layout brings them forward as far as the foot of the rock.
            val peaks = if (it % 2 == 0) 1 else 3
            val mountains = List(peaks) { n ->
                val x = if (peaks == 1) 0f else (n - 1) * 14f + random.nextFloat() * 4f
                """{"k":"mountain","x":$x,"z":${-30 - random.nextInt(10)},"s":${14 + random.nextInt(12)}}"""
            }
            val props = List(1 + random.nextInt(8)) {
                """{"k":"${buildings.random(random)}","x":${random.nextInt(-9, 10)},"z":${-random.nextInt(10, 60)},"s":${0.7f + random.nextFloat() * 0.6f}}"""
            }
            val scene = paint("grass", random.nextLong(), *(mountains + props).toTypedArray())
            val drawn = scene.worldItems.filter { item -> item.drawnScenery }
            val rocks = drawn.filter { item -> item.kind == WorldKind.MOUNTAIN }
            for (prop in drawn - rocks.toSet()) {
                // Every painted point of the building, not only its middle.
                val walls = scene.itemRanges.getValue(prop).filter { r -> !r.batch.transparent }
                    .flatMap { r -> (r.from until r.to).map { v -> r.batch.positions[v * 3] to r.batch.positions[v * 3 + 2] } }
                for (rock in rocks) for (range in scene.itemRanges.getValue(rock)) {
                    if (range.batch.texture != PaintTexture.GRAIN || range.batch.twoSided) continue
                    for ((x, z) in walls) {
                        assertTrue("scene $it: ${prop.kind} at ${prop.x}, ${prop.z} reaches into the rock at $x, $z", !rockOver(range.batch,
                            rock.x + (x - rock.x) / solidPart, rock.z + (z - rock.z) / solidPart, range.from until range.to))
                    }
                }
            }
        }
    }

    @Test
    fun thePaintedDesertFootprintMatchesTheBudgetedRock() {
        val random = Random(TestSeed.value)
        for (limit in listOf(0, Int.MAX_VALUE)) repeat(4) {
            val item = WorldItem(WorldKind.MOUNTAIN, -0.3f, 0f, -7.5f, random.nextFloat(), 8f,
                drawnScenery = true, widthScale = 1.2f, depthScale = 0.75f, heightScale = 0.9f)
            val plan = DetailBudget(emptyList(), listOf(item), random.nextLong(), limit, false, CancelCheck.NEVER, habitat = WorldHabitat.DESERT)
            val p = plan.items.single()
            assertEquals(if (limit == 0) WorldKit.COARSEST else 0, p.level)
            val batches = Batches()
            Placer(p, Painter(MoodPalette.DESERT_NOON), MoodPalette.DESERT_NOON, batches).add(plan.mesh(p))
            val stone = batches.build().single { it.texture == PaintTexture.GRAIN && !it.twoSided }
            val mask = DrawnRock(plan, Land.FLAT, CancelCheck.NEVER)
            var covered = 0
            for (row in -57..6) for (column in -31..30) {
                val x = (column + 0.5f) * 0.3f
                val z = (row + 0.5f) * 0.3f
                val inRock = rockOver(stone, x, z)
                if (inRock) covered++
                assertEquals("detail ${p.level}, cell ($column, $row)", inRock, mask.at(x, z))
            }
            assertTrue("Expected both rock and open sand", covered in 1 until 64 * 62)
        }
    }

    @Test
    fun aCascadeAppearsOnlyOnThePeakMarkedInTheAnswer() {
        val random = Random(TestSeed.value)
        for (ground in listOf("grass", "sand")) repeat(6) { trial ->
            val left = trial % 2 == 0
            val a = """{"k":"mountain","x":-5,"z":-30,"s":12,"waterfall":$left}"""
            val rightWater = if (left) "" else ""","waterfall":true"""
            val b = """{"k":"mountain","x":5,"z":-30,"s":10$rightWater}"""
            val scene = paint(ground, random.nextLong(), a, b)
            val peaks = scene.worldItems.filter { it.drawnScenery }
            assertEquals(2, peaks.size)
            for ((index, peak) in peaks.withIndex()) {
                val cascade = scene.itemRanges.getValue(peak).any { it.batch.texture == PaintTexture.GRAIN && it.batch.twoSided }
                assertEquals("$ground peak $index, trial $trial", index == if (left) 0 else 1, cascade)
            }
        }
    }

    private fun paint(ground: String, seed: Long, vararg places: String): PaintedWorld {
        val design = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"land","ground":"$ground","place":[${places.joinToString()}]}}""")
        return PaintedWorld.of(FormEngine.build(design, seed, PaintLimits.FORM), design.skin, seed)
    }

    private fun rockOver(batch: PaintedBatch, x: Float, z: Float, vertices: IntRange = 0 until batch.positions.size / 3): Boolean {
        val p = batch.positions
        val indices = batch.indices
        for (i in indices.indices step 3) {
            if (indices[i] !in vertices) continue
            val a = indices[i] * 3
            val b = indices[i + 1] * 3
            val c = indices[i + 2] * 3
            val ax = p[a] - p[c]
            val az = p[a + 2] - p[c + 2]
            val bx = p[b] - p[c]
            val bz = p[b + 2] - p[c + 2]
            val area = ax * bz - az * bx
            if (abs(area) < 1e-9f) continue
            val u = ((x - p[c]) * bz - (z - p[c + 2]) * bx) / area
            val v = (ax * (z - p[c + 2]) - az * (x - p[c])) / area
            if (u >= 0f && v >= 0f && u + v <= 1f &&
                u * p[a + 1] + v * p[b + 1] + (1f - u - v) * p[c + 1] > Meadow.ANKLE) return true
        }
        return false
    }
}
