package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyPlanTest {
    @get:org.junit.Rule val seedSaid = TestSeed


    private fun airDesign(mood: Mood, rng: Random, seed: Long, adversarial: Boolean = false, only: List<Placement>? = null): FormDesign {
        val places = buildList {
            if (rng.nextBoolean()) add(Placement(WorldKind.MOUNTAIN, -22f - rng.nextFloat() * 14f, -26f - rng.nextFloat() * 14f, 10f + rng.nextFloat() * 5f))
            if (rng.nextBoolean()) add(Placement(WorldKind.PAGODA, 10f + rng.nextFloat() * 8f, -18f - rng.nextFloat() * 10f, 1f))
            if (rng.nextBoolean()) add(Placement(WorldKind.PAVILION, -12f - rng.nextFloat() * 8f, -16f - rng.nextFloat() * 10f, 0.9f))
            if (adversarial) {
                // Deliberately try to block the sun and the middle corridor.
                val sun = PlacePlan.of(seed, mood).lightDir
                add(Placement(WorldKind.PINE, sun[0] * 18f, 7f + sun[2] * 18f, 1.3f))
                add(Placement(WorldKind.CLOUD, sun[0] * 32f, 7f + sun[2] * 32f, 1.4f))
                add(Placement(WorldKind.ROCK, sun[0] * 15f, 7f + sun[2] * 15f, 1.6f))
                add(Placement(WorldKind.PINE, 0.3f, 2.5f, 1.2f))
                add(Placement(WorldKind.PAGODA, -0.4f, 1.5f, 1.0f))
            }
        }
        val composed = if (rng.nextBoolean()) Composition.entries[rng.nextInt(Composition.entries.size)] else null
        return FormDesign(
            name = "MadeUpAir",
            story = "",
            kind = DesignKind.LANDSCAPE,
            viewDistance = null,
            skin = Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f),
            parts = emptyList(),
            details = emptyList(),
            world = WorldPlan(
                mood = mood,
                ground = Ground.CLOUD,
                ridge = Ridge.PEAKS,
                light = if (mood == Mood.NIGHT) SkyLight.MOON else SkyLight.SUN,
                scatter = if (only != null) emptyList() else listOf(
                    Scatter(WorldKind.CLOUD, 6 + rng.nextInt(8)),
                    Scatter(WorldKind.PINE, 4 + rng.nextInt(5)),
                    Scatter(WorldKind.PLUM, 2 + rng.nextInt(3)),
                    Scatter(WorldKind.ROCK, 3 + rng.nextInt(4)),
                    Scatter(WorldKind.CRANE, 3 + rng.nextInt(4)),
                ),
                place = only ?: places,
                setting = Setting.AIR,
                space = composed,
            ),
        )
    }

    /** Exact 2D distance from origin `(0, 0)` to triangle `(ax,ay)-(bx,by)-(cx,cy)`. */
    private fun originToTri2D(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float {
        fun cross(px: Float, py: Float, qx: Float, qy: Float) = px * qy - py * qx
        val c1 = cross(bx - ax, by - ay, -ax, -ay)
        val c2 = cross(cx - bx, cy - by, -bx, -by)
        val c3 = cross(ax - cx, ay - cy, -cx, -cy)
        if ((c1 >= 0f && c2 >= 0f && c3 >= 0f) || (c1 <= 0f && c2 <= 0f && c3 <= 0f)) return 0f
        fun segDist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x2 - x1; val dy = y2 - y1
            val l2 = dx * dx + dy * dy
            val t = if (l2 > 1e-10f) ((-x1 * dx - y1 * dy) / l2).coerceIn(0f, 1f) else 0f
            return hypot(x1 + t * dx, y1 + t * dy)
        }
        return min(segDist(ax, ay, bx, by), min(segDist(bx, by, cx, cy), segDist(cx, cy, ax, ay)))
    }

    private fun PaintedWorld.drawnSpans(includeSideAnswers: Boolean = false): Map<PaintedBatch, List<ItemRange>> {
        val hasScenery = worldItems.any { it.drawnScenery }
        return itemRanges.filterKeys { it.drawnScenery || hasScenery && includeSideAnswers && it.nearAnswer != null }
            .values.flatten().groupBy { it.batch }
    }

    /** Counts background triangles whose projection from viewer eye covers the celestial disc. */
    private fun countSunBlockingTriangles(world: PaintedWorld): Int {
        val ex = 0f; val ey = 1.65f; val ez = 7f
        val d = world.sunDir
        val sx = d[0] * SkyCelestial.CELESTIAL_DIST - ex
        val sy = d[1] * SkyCelestial.CELESTIAL_DIST - ey
        val sz = d[2] * SkyCelestial.CELESTIAL_DIST - ez
        val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
        val fx = sx / sl; val fy = sy / sl; val fz = sz / sl
        // Tangent basis perpendicular to viewer-to-sun ray.
        val rl = hypot(fz, -fx).coerceAtLeast(1e-5f)
        val rx = fz / rl; val rz = -fx / rl
        val ux = fy * rz; val uy = fz * rx - fx * rz; val uz = -fy * rx
        val discTan = tan(SkyCelestial.DISC_ANGLE_RAD)

        var blocked = 0
        val drawn = world.drawnSpans()
        for (b in world.batches) {
            if (b.layer == PaintLayer.RIDGES || b.layer == PaintLayer.SCULPTURE) continue
            val pos = b.positions
            val idx = b.indices
            val spans = drawn[b].orEmpty()
            var i = 0
            while (i + 2 < idx.size) {
                val i0 = idx[i++] * 3; val i1 = idx[i++] * 3; val i2 = idx[i++] * 3
                if (spans.any { i0 / 3 in it.from until it.to }) continue
                val d0x = pos[i0] - ex; val d0y = pos[i0 + 1] - ey; val d0z = pos[i0 + 2] - ez
                val d1x = pos[i1] - ex; val d1y = pos[i1 + 1] - ey; val d1z = pos[i1 + 2] - ez
                val d2x = pos[i2] - ex; val d2y = pos[i2 + 1] - ey; val d2z = pos[i2 + 2] - ez
                val z0 = d0x * fx + d0y * fy + d0z * fz
                val z1 = d1x * fx + d1y * fy + d1z * fz
                val z2 = d2x * fx + d2y * fy + d2z * fz
                if (z0 > 0.25f && z1 > 0.25f && z2 > 0.25f) {
                    val u0 = (d0x * rx + d0z * rz) / z0
                    val v0 = (d0x * ux + d0y * uy + d0z * uz) / z0
                    val u1 = (d1x * rx + d1z * rz) / z1
                    val v1 = (d1x * ux + d1y * uy + d1z * uz) / z1
                    val u2 = (d2x * rx + d2z * rz) / z2
                    val v2 = (d2x * ux + d2y * uy + d2z * uz) / z2
                    if (originToTri2D(u0, v0, u1, v1, u2, v2) < discTan) blocked++
                }
            }
        }
        return blocked
    }

    @Test
    fun sunAndMiddleStayClearAcrossAllMoodsAnd200RandomSeeds() {
        val limits = PaintLimits()
        val rng = Random(20261226)
        val moods = Mood.entries
        val seenMoods = HashSet<Mood>()

        for (n in 0 until 200) {
            val mood = moods[n % moods.size]
            seenMoods += mood
            val seed = rng.nextLong(1L, 1_000_000L)
            val design = airDesign(mood, rng, seed, adversarial = n < 24)
            val built = FormEngine.build(design, seed, PaintLimits.FORM)
            val world = PaintedWorld.of(built, design.skin, seed, limits)

            assertTrue("seed=$seed mood=$mood exceeded limit: ${world.triangles}", world.triangles <= limits.triangles)
            assertNotNull("seed=$seed mood=$mood missing airMist", world.airMist)
            assertTrue("seed=$seed mood=$mood should have no meadow fields", world.fields.isEmpty())

            val sunBlocked = countSunBlockingTriangles(world)
            assertEquals("seed=$seed mood=$mood had $sunBlocked triangles blocking the sun", 0, sunBlocked)

            // The drawing and its two nearby answers are allowed in the previously empty flight stage.
            val middleHits = world.countMiddleIntruders(world.drawnSpans(includeSideAnswers = true))
            assertEquals("seed=$seed mood=$mood had $middleHits tall vertices in the open middle", 0, middleHits)

            for (b in world.batches) {
                assertTrue("seed=$seed non-finite pos", b.positions.all { it.isFinite() })
                assertTrue("seed=$seed non-finite color", b.colors.all { it.isFinite() })
            }
        }
        assertEquals(moods.toSet(), seenMoods)
    }

    @Test
    fun everyBuildingAndTreeInTheCloudsStandsOnOpaqueRockPlungingIntoClouds() {
        val rng = Random(778899)
        for (n in 0 until 24) {
            val mood = Mood.entries[n % Mood.entries.size]
            val seed = rng.nextLong(1L, 500_000L)
            val design = airDesign(mood, rng, seed, adversarial = n < 6)
            val built = FormEngine.build(design, seed, PaintLimits.FORM)
            val palette = MoodPalette.of(built.world.mood, built.world.setting, built.world.ground)
            val painter = Painter(palette, deep = built.world.composition != null, ground = built.world.ground, light = built.world.plan.lightDir)
            val sky = checkNotNull(SkyPlan.build(built.world, painter, palette, seed, CancelCheck.NEVER))

            var checkedItems = 0
            for (raw in built.world.items) {
                if (raw.kind !in SkyPlan.TREES && raw.kind !in SkyPlan.BUILDINGS) continue
                val item = sky.adjustItem(raw)
                val dViewer = hypot(item.x - SkyPlan.VIEWER_X, item.z - SkyPlan.VIEWER_Z)
                if (dViewer < 4.5f) continue
                checkedItems++

                var topSupportY = Float.NEGATIVE_INFINITY
                var bottomSupportY = Float.POSITIVE_INFINITY
                for (b in sky.opaqueBatches) {
                    val pos = b.positions
                    for (i in pos.indices step 3) {
                        val d = hypot(pos[i] - item.x, pos[i + 2] - item.z)
                        if (d <= max(1.6f, item.core * 0.9f)) {
                            topSupportY = max(topSupportY, pos[i + 1])
                        }
                        if (d <= max(4.2f, item.core * 2.6f)) {
                            bottomSupportY = min(bottomSupportY, pos[i + 1])
                        }
                    }
                }
                assertTrue(
                    "seed=$seed ${item.kind} at (${item.x},${item.y},${item.z}) has air gap under base (rock top=$topSupportY)",
                    topSupportY >= item.y - 0.05f,
                )
                val deckY = SkyPlan.cloudDeckY(item.x, item.z, seed)
                assertTrue(
                    "seed=$seed ${item.kind} support rock does not plunge below cloud deck (bottom=$bottomSupportY deck=$deckY)",
                    bottomSupportY <= deckY - 1.5f,
                )
            }
            assertTrue("seed=$seed expected trees/buildings to verify", checkedItems > 0)
        }
    }

    @Test
    fun noRockIsRaisedUnderWhatFloatsOrIsSmall() {
        val seed = TestSeed.value and 0x7ffffL
        val rng = Random(seed)
        val kinds = listOf(WorldKind.LANTERN, WorldKind.STONE_LANTERN, WorldKind.PEONY, WorldKind.FERN, WorldKind.JAR, WorldKind.CUSHION)
        repeat(6) { n ->
            val alone = kinds.shuffled(rng).take(3).mapIndexed { i, k ->
                Placement(k, (i - 1) * 11f + rng.nextFloat() * 4f - 2f, -16f - rng.nextFloat() * 14f, 1f)
            }
            val design = airDesign(Mood.entries[n % Mood.entries.size], rng, seed, only = alone)
            val built = FormEngine.build(design, seed, PaintLimits.FORM)
            val palette = MoodPalette.of(built.world.mood, built.world.setting, built.world.ground)
            val painter = Painter(palette, deep = built.world.composition != null, ground = built.world.ground, light = built.world.plan.lightDir)
            val sky = checkNotNull(SkyPlan.build(built.world, painter, palette, seed, CancelCheck.NEVER))
            for (raw in built.world.items.filter { it.kind in kinds }) {
                val item = sky.adjustItem(raw)
                // Far from the summit no rock comes up to just under the thing.
                if (hypot(item.x - SkyPlan.VIEWER_X, item.z - SkyPlan.VIEWER_Z) < 9f) continue
                for (b in sky.opaqueBatches) for (i in b.positions.indices step 3) {
                    val p = b.positions
                    val under = hypot(p[i] - item.x, p[i + 2] - item.z) < 0.9f && p[i + 1] <= item.y + 0.1f && p[i + 1] > item.y - 0.2f
                    assertTrue("seed=$seed rock under ${item.kind} at (${item.x},${item.y},${item.z})", !under)
                }
            }
        }
    }

    @Test
    fun peakAboveCloudsIsDefaultForCloudWorldsAndFitsDragonBudget() {
        assertTrue(SkyPlan.isActive(Ground.CLOUD))
        for (seed in longArrayOf(42L, 101L, 777L, 4219L)) {
            val summitCenterY = SkyPlan.summitHeight(0f, 7f, seed)
            assertTrue("Summit center must support viewer near y=0, got $summitCenterY", summitCenterY in -0.06f..0.06f)
            val cliffDropY = SkyPlan.summitHeight(0f, 1.0f, seed)
            assertTrue("Cliff front must plunge below y=-2.5 m, got $cliffDropY", cliffDropY < -2.5f)
            val cloudUnderSubjectY = SkyPlan.cloudDeckY(0f, 0f, seed)
            assertTrue("Cloud sea under chasm must lie below peak (y<-0.6 m), got $cloudUnderSubjectY", cloudUnderSubjectY < -0.6f)
        }

        val dragonJson = checkNotNull(javaClass.getResourceAsStream("/ai/answer-dragon.json")).bufferedReader().use { it.readText() }
        val dragon = (DesignParser.parse(dragonJson) as DesignResult.Success).design
        val built = FormEngine.build(dragon, 101L, PaintLimits.FORM)
        val limits = PaintLimits()
        val world = PaintedWorld.of(built, dragon.skin, 101L, limits)
        assertTrue("Dragon triangles=${world.triangles} > ${limits.triangles}", world.triangles <= limits.triangles)
        assertNotNull(world.airMist)
        assertEquals("Dragon sun must be completely unobstructed", 0, countSunBlockingTriangles(world))
        assertEquals("Dragon middle corridor must be open", 0, world.countMiddleIntruders())

        val opaqueNear = world.batches.filter { !it.transparent && it.layer == PaintLayer.NEAR }
        var summitVerts = 0
        var cliffVerts = 0
        for (b in opaqueNear) {
            for (i in b.positions.indices step 3) {
                val d = hypot(b.positions[i], b.positions[i + 2] - 7f)
                val y = b.positions[i + 1]
                if (d < 3.0f && y in -0.25f..0.25f) summitVerts++
                if (d in 3.5f..8.6f && y < -2.0f) cliffVerts++
            }
        }
        assertTrue("Expected opaque summit ground vertices under viewer, got $summitVerts", summitVerts > 20)
        assertTrue("Expected plunging cliff vertices below summit, got $cliffVerts", cliffVerts > 40)

        // GroundPainting must paint green mossy summit + blue-green valley depths instead of uniform snow.
        val ground = world.paintGround()
        var deepValleyPixels = 0
        for (i in ground.color.indices step 17) {
            val c = ground.color[i]
            val a = (c ushr 24) and 0xff
            if (a < 180) continue
            val r = (c ushr 16) and 0xff; val g = (c ushr 8) and 0xff; val b = c and 0xff
            if (r < 170 && g > r && b > r) deepValleyPixels++
        }
        assertTrue("Expected blue-green cloud valley depth in ground painting, got $deepValleyPixels", deepValleyPixels > 100)
    }

    @Test
    fun otherGroundsRemainCompletelyUnchangedBySkyPlan() {
        val limits = PaintLimits()
        for (ground in listOf(Ground.GRASS, Ground.SAND, Ground.SNOW, Ground.WATER)) {
            assertFalse("SkyPlan must not activate for $ground", SkyPlan.isActive(ground))
            val design = FormDesign(
                name = "GroundCheck",
                story = "",
                kind = DesignKind.LANDSCAPE,
                viewDistance = null,
                skin = Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f),
                parts = emptyList(),
                details = emptyList(),
                world = WorldPlan(
                    mood = Mood.DAWN,
                    ground = ground,
                    ridge = Ridge.PEAKS,
                    light = SkyLight.SUN,
                    scatter = listOf(Scatter(WorldKind.PINE, 3), Scatter(WorldKind.ROCK, 3)),
                    place = emptyList(),
                    setting = if (ground == Ground.WATER) Setting.WATER else Setting.LAND,
                ),
            )
            val built = FormEngine.build(design, 55L, PaintLimits.FORM)
            val palette = MoodPalette.of(built.world.mood, built.world.setting, built.world.ground)
            val painter = Painter(palette, deep = false, ground = built.world.ground, light = built.world.plan.lightDir)
            assertNull("SkyPlan.build must return null for $ground", SkyPlan.build(built.world, painter, palette, 55L, CancelCheck.NEVER))
            val world = PaintedWorld.of(built, design.skin, 55L, limits)
            assertNull("airMist must be null for $ground", world.airMist)
        }
    }
}
