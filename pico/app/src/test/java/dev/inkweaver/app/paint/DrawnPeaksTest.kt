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

    @Test
    fun drawnPeaksHaveSteppedRockFormWarmLowerOchreUpperWashAndFarSideAir() {
        val random = Random(TestSeed.value)
        for (variant in 0 until WorldKit.variants(WorldKind.MOUNTAIN)) repeat(4) {
            val seed = random.nextLong(1L, 1_000_000L)
            val mesh = WorldKit.build(WorldKind.MOUNTAIN, variant, level = 0, seed = seed, drawn = true)
            val rock = mesh.pieces.first()
            val pos = rock.mesh.positions
            val nrm = rock.mesh.normals
            val col = (rock.pigment as Pigment.Each).colors

            var steepCount = 0
            var shelfCount = 0
            var lowWarmSum = 0.0; var lowN = 0
            var highCoolSum = 0.0; var highN = 0
            var nearBlueSum = 0.0; var nearN = 0
            var farBlueSum = 0.0; var farN = 0

            for (i in pos.indices step 3) {
                val y = pos[i + 1]
                val z = pos[i + 2]
                val ny = nrm[i + 1]
                val r = col[i]; val b = col[i + 2]
                if (y > 0.12f) {
                    if (abs(ny) < 0.35f) steepCount++
                    if (ny > 0.50f) shelfCount++
                }
                if (y in 0.16f..0.40f && ny < 0.45f) { lowWarmSum += (r - b); lowN++ }
                if (y > 0.65f && ny < 0.55f) { highCoolSum += (b - r); highN++ }
                if (y in 0.22f..0.55f && ny < 0.45f) {
                    if (z > 0.14f) { nearBlueSum += (b - r); nearN++ }
                    if (z < -0.14f) { farBlueSum += (b - r); farN++ }
                }
            }

            assertTrue("variant $variant seed $seed needs steep cliff walls: $steepCount", steepCount >= 200)
            assertTrue("variant $variant seed $seed needs horizontal ledge/crown shelves: $shelfCount", shelfCount >= 40)
            assertTrue("variant $variant seed $seed lower rock must be warm ochre (r > b)", lowN > 0 && lowWarmSum / lowN > 0.04)
            assertTrue("variant $variant seed $seed upper rock must shift cooler than lower rock",
                highN > 0 && lowN > 0 && (highCoolSum / highN) > -(lowWarmSum / lowN) + 0.08)
            val nearMean = if (nearN > 0) nearBlueSum / nearN else 0.0
            val farMean = if (farN > 0) farBlueSum / farN else 0.0
            assertTrue("variant $variant seed $seed far side ($farMean) must be bluer than near side ($nearMean)",
                nearN > 0 && farN > 0 && farMean > nearMean + 0.03)
        }
    }

    @Test
    fun drawnPeaksHaveLitAndShadedSidesAgreeingWithLowSunAcrossMoods() {
        val random = Random(TestSeed.value)
        val palettes = listOf(MoodPalette.DAWN, MoodPalette.NOON, MoodPalette.NIGHT)
        for (palette in palettes) repeat(3) {
            val seed = random.nextLong(1L, 1_000_000L)
            val plan = PlacePlan.of(seed, palette.mood)
            val light = plan.lightDir
            val painter = Painter(palette, deep = true, light = light)
            val mesh = WorldKit.build(WorldKind.MOUNTAIN, it % WorldKit.variants(WorldKind.MOUNTAIN), level = 0, seed = seed, drawn = true)
            val item = WorldItem(WorldKind.MOUNTAIN, 0f, 0f, -24f, 0f, 14f, drawnScenery = true)
            val placed = Placed(item, it % 4, 0f, seed)
            val batches = Batches()
            Placer(placed, painter, palette, batches).add(mesh)
            val grain = batches.build().single { b -> b.texture == PaintTexture.GRAIN && !b.twoSided }
            val p = grain.positions
            val idx = grain.indices

            var litLuma = 0.0; var litN = 0
            var shadeLuma = 0.0; var shadeN = 0
            for (t in idx.indices step 3) {
                val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
                val avgY = (p[a * 3 + 1] + p[b * 3 + 1] + p[c * 3 + 1]) / 3f
                if (avgY < 2.5f) continue
                val ux = p[b * 3] - p[a * 3]; val uy = p[b * 3 + 1] - p[a * 3 + 1]; val uz = p[b * 3 + 2] - p[a * 3 + 2]
                val vx = p[c * 3] - p[a * 3]; val vy = p[c * 3 + 1] - p[a * 3 + 1]; val vz = p[c * 3 + 2] - p[a * 3 + 2]
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                if (len < 1e-5f) continue
                val dot = (nx * light[0] + ny * light[1] + nz * light[2]) / len
                val luma = ((grain.colors[a * 4] + grain.colors[b * 4] + grain.colors[c * 4]) * 0.30 +
                    (grain.colors[a * 4 + 1] + grain.colors[b * 4 + 1] + grain.colors[c * 4 + 1]) * 0.59 +
                    (grain.colors[a * 4 + 2] + grain.colors[b * 4 + 2] + grain.colors[c * 4 + 2]) * 0.11) / 3.0
                if (dot > 0.45f) { litLuma += luma; litN++ }
                if (dot < -0.35f) { shadeLuma += luma; shadeN++ }
            }
            val litMean = if (litN > 0) litLuma / litN else 0.0
            val shadeMean = if (shadeN > 0) shadeLuma / shadeN else 0.0
            assertTrue("${palette.mood} seed $seed lit ($litMean, n=$litN) must exceed shaded ($shadeMean, n=$shadeN)",
                litN > 20 && shadeN > 20 && litMean > shadeMean * 1.25)
        }
    }

    @Test
    fun peakSolidBudgetStaysCompactAndConsistentAcrossLevels() {
        val random = Random(TestSeed.value)
        for (variant in 0 until WorldKit.variants(WorldKind.MOUNTAIN)) {
            val seed = random.nextLong(1L, 1_000_000L)
            var prev = Int.MAX_VALUE
            for (level in 0..WorldKit.COARSEST) {
                val mesh = WorldKit.build(WorldKind.MOUNTAIN, variant, level, seed, drawn = true)
                val tris = mesh.pieces.sumOf { it.mesh.indices.size / 3 }
                assertTrue("variant $variant level $level tris $tris after $prev", tris <= prev)
                if (level == 0) assertTrue("variant $variant level 0 tris $tris within budget", tris <= 2280)
                if (level == WorldKit.COARSEST) assertTrue("variant $variant coarsest tris $tris <= 520", tris <= 520)
                prev = tris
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
