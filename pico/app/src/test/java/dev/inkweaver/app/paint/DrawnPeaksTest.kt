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
    @get:Rule val seed = TestSeed

    @Test
    fun denseForegroundStaysInFrontAndInsideTheStagingAngle() {
        val random = Random(TestSeed.value)
        val kinds = listOf("house", "pine", "bamboo", "pavilion", "plum")
        repeat(12) {
            val height = 9f + random.nextFloat() * 5f
            val props = List(12) {
                val x = 0.4f + random.nextFloat() * 2f
                val z = -16f - random.nextFloat() * 12f
                val size = 0.55f + random.nextFloat() * 0.85f
                """{"k":"${kinds.random(random)}","x":$x,"z":$z,"s":$size}"""
            }
            val scene = paint("grass", random.nextLong(), """{"k":"mountain","x":0,"z":-30,"s":$height}""", *props.toTypedArray())
            val drawn = scene.worldItems.filter { it.drawnScenery }
            val peak = drawn.single { it.kind == WorldKind.MOUNTAIN }
            val foot = scene.itemRanges.getValue(peak).filter { it.batch.texture == PaintTexture.GRAIN && !it.batch.twoSided }
                .minOf { range -> (range.from until range.to).minOf { WorldLayout.VIEWER_Z - range.batch.positions[it * 3 + 2] } }
                .coerceAtLeast(5.5f)
            val foreground = drawn - peak
            assertEquals(props.size, foreground.size)
            for (prop in foreground) {
                val depth = WorldLayout.VIEWER_Z - prop.z
                assertTrue("${prop.kind} at $depth, foot at $foot", depth > 0f && depth <= foot + 0.01f)
                val angle = abs(atan2(prop.x, depth))
                assertTrue("${prop.kind} at ${Math.toDegrees(angle.toDouble())} degrees", angle <= Math.toRadians(50.01))
            }
            assertTrue("The crowded flank should use the free side", foreground.any { it.x < 0f })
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

    private fun rockOver(batch: PaintedBatch, x: Float, z: Float): Boolean {
        val p = batch.positions
        val indices = batch.indices
        for (i in indices.indices step 3) {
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
