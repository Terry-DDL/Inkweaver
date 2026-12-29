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
    fun peaksHaveSteppedRockFormSilverBodyUnevenMineralWashMistAndCrownPines() {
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
            var malachiteCount = 0
            var azuriteCount = 0
            var midWarmSum = 0.0; var midN = 0
            var lowLumaSum = 0.0; var lowN = 0
            var highLumaSum = 0.0; var highN = 0
            var nearB = 0.0; var nearLuma = 0.0; var nearN = 0
            var farB = 0.0; var farLuma = 0.0; var farBlueShift = 0.0; var farN = 0
            val sectorBlue = DoubleArray(8)
            val sectorCount = IntArray(8)

            for (i in pos.indices step 3) {
                val x = pos[i]
                val y = pos[i + 1]
                val z = pos[i + 2]
                val ny = nrm[i + 1]
                val r = col[i]; val g = col[i + 1]; val b = col[i + 2]
                val luma = r * 0.30 + g * 0.59 + b * 0.11
                if (y > 0.12f) {
                    if (abs(ny) < 0.35f) steepCount++
                    if (ny > 0.50f) shelfCount++
                }
                if (y > 0.25f) {
                    if (g > r + 0.12f && g >= b - 0.02f) malachiteCount++
                    if (b > r + 0.16f && b > g + 0.04f) azuriteCount++
                }
                if (y in 0.28f..0.56f && ny < 0.45f) {
                    midWarmSum += (r - b); midN++
                    val ang = atan2(-z, x)
                    val bin = (((ang / (2.0 * Math.PI) + 1.0) % 1.0) * 8).toInt().coerceIn(0, 7)
                    sectorBlue[bin] += (b - r)
                    sectorCount[bin]++
                }
                if (y in 0.03f..0.22f && ny > -0.2f) { lowLumaSum += luma; lowN++ }
                if (y in 0.55f..0.88f && ny < 0.55f) { highLumaSum += luma; highN++ }
                if (y in 0.22f..0.60f && ny < 0.45f) {
                    if (z > 0.14f) { nearB += b; nearLuma += luma; nearN++ }
                    if (z < -0.14f) { farB += b; farLuma += luma; farBlueShift += (b - r); farN++ }
                }
            }

            assertTrue("variant $variant seed $seed needs steep cliff walls: $steepCount", steepCount >= 200)
            assertTrue("variant $variant seed $seed needs horizontal ledge/crown shelves: $shelfCount", shelfCount >= 40)
            assertTrue("variant $variant seed $seed needs distinct malachite green wash: $malachiteCount", malachiteCount >= 18)
            assertTrue("variant $variant seed $seed needs distinct azurite blue wash: $azuriteCount", azuriteCount >= 18)
            val midWarmMean = if (midN > 0) midWarmSum / midN else 1.0
            assertTrue("variant $variant seed $seed body must be silver-cool, not clay brown (r-b=$midWarmMean)",
                midN > 0 && midWarmMean <= 0.02)

            // No level line: mineral wash at mid-height varies across azimuth sectors (clefts/tilt/ledges).
            val sectorMeans = (0 until 8).mapNotNull { k -> if (sectorCount[k] >= 4) sectorBlue[k] / sectorCount[k] else null }
            assertTrue("variant $variant seed $seed mid-height wash must vary around peak (no level belt): $sectorMeans",
                sectorMeans.size >= 4 && (sectorMeans.max() - sectorMeans.min()) > 0.04)

            val lowLuma = if (lowN > 0) lowLumaSum / lowN else 0.0
            val highLuma = if (highN > 0) highLumaSum / highN else 1.0
            assertTrue("variant $variant seed $seed lower third ($lowLuma) must dissolve paler than upper wash ($highLuma)",
                lowN > 0 && highN > 0 && lowLuma > highLuma + 0.04)

            val nearBMean = if (nearN > 0) nearB / nearN else 0.0
            val farBMean = if (farN > 0) farB / farN else 0.0
            val farShiftMean = if (farN > 0) farBlueShift / farN else 0.0
            assertTrue("variant $variant seed $seed far side must carry brighter silver-blue air ($farBMean vs near $nearBMean, b-r=$farShiftMean)",
                nearN > 0 && farN > 0 && farBMean > nearBMean + 0.03 && farShiftMean > 0.14)

            // Layered mist: both in front of foreground crag and weaving between front/rear pillars.
            val mistZs = mesh.sheets.filter { it.texture == PaintTexture.MIST }
                .flatMap { s -> (0 until s.positions.size step 3).map { s.positions[it + 2] } }
            assertTrue("variant $variant seed $seed needs mist before front peak and between peaks: min=${mistZs.minOrNull()} max=${mistZs.maxOrNull()}",
                mistZs.any { it > 0.35f } && mistZs.any { it < 0.25f })

            // Fine cunfa brushwork + small far pines perched on the upper crowns.
            assertTrue("variant $variant seed $seed needs brushwork & crown pines piece", mesh.pieces.size >= 2)
            val maxRockY = (0 until pos.size step 3).maxOfOrNull { pos[it + 1] } ?: 0f
            val detailPos = mesh.pieces[1].mesh.positions
            val maxDetailY = (0 until detailPos.size step 3).maxOfOrNull { detailPos[it + 1] } ?: 0f
            assertTrue("variant $variant seed $seed needs small far pines at summit crown (maxDetailY=$maxDetailY, maxRockY=$maxRockY)",
                maxDetailY in (maxRockY - 0.12f)..(maxRockY + 0.065f) && maxDetailY > 0.85f)
        }
    }

    @Test
    fun drawnPeaksHaveRicePaperLightCoolShadeAndDeepBlueMoonlitNight() {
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
            var shadeLuma = 0.0; var shadeBlue = 0.0; var shadeN = 0
            var rimLuma = 0.0; var rimN = 0
            for (t in idx.indices step 3) {
                val a = idx[t]; val b = idx[t + 1]; val c = idx[t + 2]
                val avgX = (p[a * 3] + p[b * 3] + p[c * 3]) / 3f
                val avgY = (p[a * 3 + 1] + p[b * 3 + 1] + p[c * 3 + 1]) / 3f
                val avgZ = (p[a * 3 + 2] + p[b * 3 + 2] + p[c * 3 + 2]) / 3f
                if (avgY < 2.5f) continue
                val ux = p[b * 3] - p[a * 3]; val uy = p[b * 3 + 1] - p[a * 3 + 1]; val uz = p[b * 3 + 2] - p[a * 3 + 2]
                val vx = p[c * 3] - p[a * 3]; val vy = p[c * 3 + 1] - p[a * 3 + 1]; val vz = p[c * 3 + 2] - p[a * 3 + 2]
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                if (len < 1e-5f) continue
                val dot = (nx * light[0] + ny * light[1] + nz * light[2]) / len
                val r = (grain.colors[a * 4] + grain.colors[b * 4] + grain.colors[c * 4]) / 3.0
                val g = (grain.colors[a * 4 + 1] + grain.colors[b * 4 + 1] + grain.colors[c * 4 + 1]) / 3.0
                val bl = (grain.colors[a * 4 + 2] + grain.colors[b * 4 + 2] + grain.colors[c * 4 + 2]) / 3.0
                val luma = r * 0.30 + g * 0.59 + bl * 0.11
                if (dot > 0.45f) { litLuma += luma; litN++ }
                if (dot < -0.35f) { shadeLuma += luma; shadeBlue += (bl - r); shadeN++ }
                // Glancing edge facing the light (moon rim at night).
                val dx = -avgX; val dy = 1.6f - avgY; val dz = WorldLayout.VIEWER_Z - avgZ
                val dLen = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
                val front = abs((nx * dx + ny * dy + nz * dz) / (len * dLen))
                if (front < 0.42f && dot > 0.20f) { rimLuma += luma; rimN++ }
            }
            val litMean = if (litN > 0) litLuma / litN else 0.0
            val shadeMean = if (shadeN > 0) shadeLuma / shadeN else 0.0
            val shadeBlueMean = if (shadeN > 0) shadeBlue / shadeN else 0.0
            assertTrue("${palette.mood} seed $seed lit ($litMean, n=$litN) must exceed shaded ($shadeMean, n=$shadeN)",
                litN > 20 && shadeN > 20 && litMean > shadeMean * 1.25)
            assertTrue("${palette.mood} seed $seed shaded rock must stay cool blue (b-r=$shadeBlueMean)",
                shadeBlueMean > 0.03)
            if (palette == MoodPalette.NIGHT) {
                assertTrue("NIGHT seed $seed shaded body must be deep blue (b-r=$shadeBlueMean)", shadeBlueMean > 0.06)
                val rimMean = if (rimN > 0) rimLuma / rimN else 0.0
                assertTrue("NIGHT seed $seed moon-facing edge ($rimMean, n=$rimN) must shine silver over deep blue shade ($shadeMean)",
                    rimN > 10 && rimMean > shadeMean * 1.35)
            }
        }
    }

    @Test
    fun fartherPeakIsAlwaysPalerAndBluer() {
        val random = Random(TestSeed.value)
        for (palette in listOf(MoodPalette.DAWN, MoodPalette.NOON)) repeat(4) { run ->
            val seed = random.nextLong(1L, 1_000_000L)
            val plan = PlacePlan.of(seed, palette.mood)
            val painter = Painter(palette, deep = true, light = plan.lightDir)
            val mesh = WorldKit.build(WorldKind.MOUNTAIN, run % WorldKit.variants(WorldKind.MOUNTAIN), level = 0, seed = seed, drawn = true)
            fun meanLumaAndBlue(z: Float): Pair<Double, Double> {
                val item = WorldItem(WorldKind.MOUNTAIN, 0f, 0f, z, 0f, 14f, drawnScenery = true)
                val batches = Batches()
                Placer(Placed(item, run % 4, 0f, seed), painter, palette, batches).add(mesh)
                val grain = batches.build().single { b -> b.texture == PaintTexture.GRAIN && !b.twoSided }
                var lumaSum = 0.0; var blueSum = 0.0; var n = 0
                for (i in 0 until grain.positions.size / 3) {
                    if (grain.positions[i * 3 + 1] < 3f) continue
                    val r = grain.colors[i * 4]; val g = grain.colors[i * 4 + 1]; val b = grain.colors[i * 4 + 2]
                    lumaSum += r * 0.30 + g * 0.59 + b * 0.11
                    blueSum += b
                    n++
                }
                return (lumaSum / n) to (blueSum / n)
            }
            val (nearLuma, nearBlue) = meanLumaAndBlue(-18f)
            val (farLuma, farBlue) = meanLumaAndBlue(-48f)
            assertTrue("${palette.mood} seed $seed far peak ($farLuma) must be paler than near peak ($nearLuma)", farLuma > nearLuma)
            assertTrue("${palette.mood} seed $seed far peak ($farBlue) must be bluer than near peak ($nearBlue)", farBlue > nearBlue)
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
                if (level == 0) assertTrue("variant $variant level 0 tris $tris within pre-IW-373 budget", tris <= 2200)
                if (level == WorldKit.COARSEST) assertTrue("variant $variant coarsest tris $tris <= 265", tris <= 265)
                prev = tris
            }
        }
    }

    @Test
    fun singleDrawnPeakStaysWithinSightlineAndFullStatureAcrossRandomSeeds() {
        val random = Random(TestSeed.value)
        repeat(80) { trial ->
            val scale = 14f + random.nextFloat() * 11f
            val places = (-2..2).joinToString(",") { n ->
                val kind = if (n == 0) "mountain" else "pine"
                val s = if (n == 0) scale else 0.8f + random.nextFloat() * 0.4f
                val x = n * (4f + random.nextFloat() * 4f)
                val z = -20f - random.nextFloat() * 25f
                """{"k":"$kind","x":$x,"z":$z,"s":$s}"""
            }
            val d = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"land","ground":"grass","place":[$places]}}""")
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            val subject = world.worldItems.filter { it.drawnScenery }
            val mountain = subject.single { it.kind == WorldKind.MOUNTAIN }
            val vertices = subject.flatMap { item ->
                world.itemRanges.getValue(item).filter { !it.batch.transparent && it.batch.texture == PaintTexture.GRAIN }.flatMap { range ->
                    (range.from until range.to).map { v ->
                        val p = range.batch.positions
                        floatArrayOf(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
                    }
                }
            }
            val peak = vertices.maxBy { it[1] }
            val rise = Math.toDegrees(atan2(peak[1] - 1.6f, hypot(peak[0], 7f - peak[2])).toDouble())
            assertTrue("trial $trial (seed=$seed, scale=$scale) peak rise $rise deg outside 35..50", rise in 35.0..50.0)
            val stature = (peak[1] - mountain.y) / mountain.scale
            assertTrue("trial $trial peak shrank to $stature of its scale", stature >= 0.94f)
        }
    }

    @Test
    fun crownCapContinuesWashWithoutStepAndStrokesNeverFormBlades() {
        val random = Random(TestSeed.value)
        for (variant in 0 until WorldKit.variants(WorldKind.MOUNTAIN)) repeat(8) {
            val seed = random.nextLong(1L, 1_000_000L)
            val mesh = WorldKit.build(WorldKind.MOUNTAIN, variant, level = 0, seed = seed, drawn = true, waterfall = true)
            val rock = mesh.pieces.first()
            val pos = rock.mesh.positions
            val nrm = rock.mesh.normals
            val col = (rock.pigment as Pigment.Each).colors

            // Colocated vertices where the broken crown cap meets the upper wall must continue the wash smoothly.
            val wallTop = ArrayList<Int>()
            val capTop = ArrayList<Int>()
            for (i in pos.indices step 3) {
                if (pos[i + 1] < 0.78f) continue
                if (nrm[i + 1] > 0.75f) capTop.add(i) else if (nrm[i + 1] < 0.50f) wallTop.add(i)
            }
            var jumpSum = 0.0
            var pairs = 0
            for (ci in capTop) {
                val cx = pos[ci]; val cy = pos[ci + 1]; val cz = pos[ci + 2]
                val match = wallTop.firstOrNull { wi ->
                    abs(pos[wi] - cx) < 1e-4f && abs(pos[wi + 1] - cy) < 1e-4f && abs(pos[wi + 2] - cz) < 1e-4f
                } ?: continue
                val dr = col[ci] - col[match]
                val dg = col[ci + 1] - col[match + 1]
                val db = col[ci + 2] - col[match + 2]
                jumpSum += kotlin.math.sqrt((dr * dr + dg * dg + db * db).toDouble())
                pairs++
            }
            val meanJump = if (pairs > 0) jumpSum / pairs else 0.0
            assertTrue("variant $variant seed $seed crown cap jumps from wall wash (mean RGB diff=$meanJump over $pairs pairs)",
                pairs >= 4 && meanJump < 0.09)

            // No cunfa brushwork or waterfall thread triangle may spike off the rock as a long blade.
            fun checkEdges(name: String, positions: FloatArray, indices: IntArray, maxEdge: Float) {
                for (t in indices.indices step 3) {
                    val a = indices[t] * 3; val b = indices[t + 1] * 3; val c = indices[t + 2] * 3
                    for (v in intArrayOf(a, b, c)) {
                        assertTrue("$name non-finite coord", positions[v].isFinite() && positions[v + 1].isFinite() && positions[v + 2].isFinite())
                    }
                    fun edge(u: Int, v: Int): Float {
                        val dx = positions[u] - positions[v]
                        val dy = positions[u + 1] - positions[v + 1]
                        val dz = positions[u + 2] - positions[v + 2]
                        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                    }
                    val longest = maxOf(edge(a, b), edge(b, c), edge(c, a))
                    assertTrue("variant $variant seed $seed $name blade edge $longest > $maxEdge", longest <= maxEdge)
                }
            }
            checkEdges("cunfa/pines", mesh.pieces[1].mesh.positions, mesh.pieces[1].mesh.indices, 0.30f)
            for (fol in mesh.foliage) checkEdges("waterfall", fol.positions, fol.indices, 0.30f)
        }
    }

    @Test
    fun drawnPeakFootDepthMatchesSolidShareAndLeavesRoomForSetPieces() {
        val random = Random(TestSeed.value)
        val squeezeLimit = WorldKind.MOUNTAIN.reach * 0.97f
        for (variant in 0 until WorldKit.variants(WorldKind.MOUNTAIN)) {
            var frontSum = 0.0
            val runs = 12
            repeat(runs) { run ->
                val seed = random.nextLong(1L, 1_000_000L)
                val mesh = WorldKit.build(WorldKind.MOUNTAIN, variant, level = 0, seed = seed, drawn = true)
                val pos = mesh.pieces.first().mesh.positions
                val maxZ = (0 until pos.size step 3).maxOf { pos[it + 2] }
                assertTrue("variant $variant seed $seed rock depth $maxZ too shallow for solidPart=$solidPart", maxZ >= 0.54f)
                assertTrue("variant $variant seed $seed rock depth $maxZ exceeds reach", maxZ <= 0.95f)
                frontSum += maxZ
                val checkLevels = if (run < 3) 0..WorldKit.COARSEST else 0..0
                for (level in checkLevels) for (drawn in booleanArrayOf(true, false)) {
                    val m = WorldKit.build(WorldKind.MOUNTAIN, variant, level = level, seed = seed, drawn = drawn, waterfall = drawn && run == 0)
                    val allPositions = m.pieces.map { it.mesh.positions } + m.sheets.map { it.positions } + m.foliage.map { it.positions }
                    val maxHypot = allPositions.maxOf { arr ->
                        (0 until arr.size step 3).maxOfOrNull { hypot(arr[it], arr[it + 2]) } ?: 0f
                    }
                    // ItemBuilder.build squeezes all X/Z to reach * 0.97f when any vertex crosses it; staying strictly below proves no squeeze occurred.
                    assertTrue(
                        "variant $variant level $level drawn=$drawn seed $seed vertex hypot $maxHypot hit squeeze limit $squeezeLimit",
                        maxHypot <= squeezeLimit - 0.005f,
                    )
                    if (drawn && level > 0) {
                        val coarsePos = m.pieces.first().mesh.positions
                        val coarseMaxZ = (0 until coarsePos.size step 3).maxOf { coarsePos[it + 2] }
                        assertTrue(
                            "variant $variant level $level seed $seed coarse front $coarseMaxZ protrudes past level-0 front $maxZ",
                            coarseMaxZ <= maxZ + 0.005f,
                        )
                    }
                }
            }
            val meanMaxZ = frontSum / runs
            assertTrue("variant $variant mean rock depth $meanMaxZ outside 0.60..0.82", meanMaxZ in 0.60..0.82)
        }

        // Regression for IW-439 point 1: uncomposed answer-land at seed 1 (plus random seeds) must fit >= 5 set pieces.
        val landAnswer = parsed(checkNotNull(javaClass.getResource("/ai/answer-land.json")).readText())
        for (seed in listOf(1L, 0L, random.nextLong(), random.nextLong())) {
            val world = FormEngine.build(landAnswer, seed, PaintLimits.FORM).world
            if (world.land.summit) continue
            val placed = world.items.drop(world.planned).filter { it.piece in 1..20 }.groupBy { it.piece }
            assertTrue("answer-land seed $seed left room for only ${placed.size} set pieces", placed.size >= 5)
        }

        // Multi-peak drawn landscapes across random seeds must leave room beside the peaks for at least 5 set pieces.
        repeat(12) { trial ->
            val span = 9f + random.nextFloat() * 4f
            val nearZ = -31f - random.nextFloat() * 3f
            val mountains = listOf(
                """{"k":"mountain","x":${-28f + random.nextFloat() * 6f},"z":$nearZ,"s":${12f + random.nextFloat() * 2f}}""",
                """{"k":"mountain","x":${-14f + random.nextFloat() * 6f},"z":${nearZ - 2f},"s":${15f + random.nextFloat() * 2f}}""",
                """{"k":"mountain","x":${-36f + random.nextFloat() * 6f},"z":${nearZ - span},"s":${16f + random.nextFloat() * 2f}}""",
                """{"k":"mountain","x":${16f + random.nextFloat() * 6f},"z":${nearZ - span + 2f},"s":${13f + random.nextFloat() * 2f}}""",
            )
            val props = listOf(
                """{"k":"house","x":5.5,"z":-11,"s":1.15}""",
                """{"k":"pine","x":9.5,"z":-10.5,"s":1.2}""",
                """{"k":"rock","x":-6.5,"z":-11,"s":1.2}""",
                """{"k":"willow","x":-8.5,"z":-13.5,"s":1}""",
            )
            val design = parsed("""{"kind":"landscape","parts":[],"world":{"setting":"land","ground":"grass","place":[${(mountains + props).joinToString()}]}}""")
            val seed = random.nextLong()
            val world = FormEngine.build(design, seed, PaintLimits.FORM).world
            if (world.land.summit) return@repeat
            val placed = world.items.drop(world.planned).filter { it.piece in 1..20 }.groupBy { it.piece }
            assertTrue("trial $trial (seed=$seed) left room for only ${placed.size} set pieces", placed.size >= 5)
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
