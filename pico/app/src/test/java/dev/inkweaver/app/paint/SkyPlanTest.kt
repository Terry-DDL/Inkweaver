package dev.inkweaver.app.paint

import org.junit.Assert.assertNotEquals
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.PI
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.Land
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
import dev.inkweaver.app.form.parsed
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.Assert.assertNull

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
                    Scatter(WorldKind.MOUNTAIN, rng.nextInt(5)),
                ),
                place = only ?: places,
                setting = Setting.AIR,
                space = composed,
            ),
        )
    }

    private fun world(seed: Long, mood: Mood, rng: Random): PaintedWorld {
        val design = airDesign(mood, rng, seed, adversarial = rng.nextBoolean())
        return PaintedWorld.of(FormEngine.build(design, seed, PaintLimits.FORM), design.skin, seed, PaintLimits())
    }

    /**
     * How far the thing that was put really stands. A tree is its trunk: branches may hang past the rim.
     * This is not [SkyPlan.foot], so a wrong placing rule cannot mark itself right.
     */
    private fun putWide(item: dev.inkweaver.app.form.WorldItem) = when {
        item.kind in SkyPlan.TREES -> item.core
        item.kind == WorldKind.ROCK || item.kind.core >= 1f -> item.reach
        else -> item.core
    }

    /** Asks the ground itself, around the foot, and not the rule that placed the thing. */
    private fun assertStands(label: String, land: Land, x: Float, z: Float, wide: Float) {
        for (n in 0 until 24) {
            val a = n * PI.toFloat() / 12f
            val h = land.height(x + cos(a) * wide, z + sin(a) * wide)
            assertTrue("$label at ($x, $z) stands over air: ground is $h m", h > -0.25f)
        }
    }

    @Test
    fun nothingStandsOnAirAboveTheCloudsForRandomSeeds() {
        val pinned = 762547L
        val pick = Random(pinned)
        val seeds = listOf(pinned) + List(39) { pick.nextLong(1L, 1_000_000L) }
        for ((n, seed) in seeds.withIndex()) {
            val mood = if (n == 0) Mood.DAWN else Mood.entries[n % Mood.entries.size]
            val w = world(seed, mood, Random(seed))
            val land = w.land
            val label = "seed=$seed mood=$mood"
            assertTrue(label, land.summit)
            assertEquals(label, Ground.GRASS, w.ground)
            assertTrue("$label triangles ${w.triangles}", w.triangles <= PaintLimits().triangles)
            for (item in w.worldItems) if (!item.adrift && SkyPlan.grounded(item)) {
                assertTrue("$label a mountain stands on the summit", item.kind != WorldKind.MOUNTAIN)
                assertStands("$label ${item.kind}", land, item.x, item.z, putWide(item))
            }
            assertTrue("$label has no meadow", w.fields.isNotEmpty())
            var ahead = 0; var behind = 0
            for (f in w.fields) for (c in f.items()) {
                assertStands("$label ${f.name}", land, c.x, c.z, 0f)
                if (c.z < SkyPlan.VIEWER_Z - 1.5f) ahead++
                if (c.z > SkyPlan.VIEWER_Z + 1.5f) behind++
            }
            assertTrue("$label grass: $ahead ahead of the person, $behind behind", ahead > 0 && behind > 0)
        }
        val held = LinkedHashSet<Long>()
        held.add(pinned)
        while (held.size < 2001) held.add(pick.nextLong(1L, 1_000_000L))
        for ((n, seed) in held.withIndex()) {
            if (n == 0) continue
            val mood = Mood.entries[n % Mood.entries.size]
            val layout = WorldLayout.of(airDesign(mood, Random(seed), seed), seed)
            val label = "layout seed=$seed mood=$mood"
            for (item in layout.items) if (!item.adrift && SkyPlan.grounded(item)) {
                assertTrue("$label a mountain stands on the summit", item.kind != WorldKind.MOUNTAIN)
                assertStands("$label ${item.kind}", layout.land, item.x, item.z, putWide(item))
            }
        }
    }

    @Test
    fun theRimRunsCloseBeforeThePersonThenFallsAndTheGroundEnds() {
        val rng = Random(System.nanoTime())
        repeat(20) {
            val seed = rng.nextLong(1L, 1_000_000L)
            val land = Land(null, Land.RIM_AHEAD, seed = seed, summit = true)
            val label = "seed=$seed"
            val rims = FloatArray(128) { land.edge(it * PI.toFloat() / 64f) }
            assertTrue("$label rim is even", rims.max() - rims.min() > 2f)
            for ((n, rim) in rims.withIndex()) {
                val a = n * PI.toFloat() / 64f
                fun high(r: Float) = land.height(cos(a) * r, SkyPlan.VIEWER_Z + sin(a) * r)
                // Within 30 degrees of straight ahead (toward -z) and straight behind.
                if (sin(a) < -0.87f) assertTrue("$label rim ahead $rim", rim in 3.5f..5f)
                if (sin(a) > 0.87f) assertTrue("$label meadow behind $rim", rim in 6f..8f)
                assertTrue("$label top ${high(rim - 0.05f)}", high(rim - 0.05f) in -0.01f..0.46f)
                assertTrue("$label not steep ${high(rim + 1.5f)}", high(rim + 1.5f) < -2f)
                assertTrue("$label falls ${high(land.end(a))}", high(land.end(a)) in -10.001f..-6f)
            }
            assertTrue("$label sides are not higher", land.height(land.edge(0f) - 0.1f, SkyPlan.VIEWER_Z) > 0.2f)
            val meshes = WorldSkyGround.buildBloomRings(land) + WorldSkyGround.buildGroundDisc(land = land) + NearGround.prepareMeshes(land)
            for (m in meshes) for (i in m.model.triangleIndices) {
                val p = m.model.positions[i]
                val dz = p.z - SkyPlan.VIEWER_Z
                assertTrue("$label ground beyond the summit", hypot(p.x, dz) <= land.end(atan2(dz, p.x)) + 0.01f)
                assertEquals("$label mesh off the ground", land.height(p.x, p.z), p.y, 0.03f)
            }
        }
    }

    @Test
    fun theWorldNeverStepsFartherThanThePersonAndKeepsThemOnTheSummit() {
        val rng = Random(TestSeed.value)
        repeat(30) { n ->
            val seed = rng.nextLong(1L, 1_000_000L)
            val land = Land(null, Land.RIM_AHEAD, seed = seed, summit = true)
            // The person in the room, and so in the world if it had not moved.
            var x = 0f; var z = SkyPlan.VIEWER_Z
            var shift = floatArrayOf(0f, 0f)
            var heading = rng.nextFloat() * 6.283f
            repeat(600) { step ->
                heading += rng.nextFloat() - 0.5f
                val pace = 0.002f + rng.nextFloat() * 0.15f
                x = (x + cos(heading) * pace).coerceIn(-20f, 20f); z = (z + sin(heading) * pace).coerceIn(-13f, 27f)
                val was = shift
                val inside = land.onTop(x - was[0], z - was[1], 0.5f)
                shift = SkyPlan.rimShift(land, floatArrayOf(x - was[0], 1.65f, z - was[1]), was)
                val label = "seed=${TestSeed.value} walk $n step $step"
                val moved = hypot(shift[0] - was[0], shift[1] - was[1])
                assertTrue("$label world stepped $moved for a step of $pace", moved <= pace + 0.001f)
                val lx = x - shift[0]; val lz = z - shift[1] - SkyPlan.VIEWER_Z
                assertTrue("$label past the rim", hypot(lx, lz) <= land.edge(atan2(lz, lx)) - 0.35f)
                if (inside) assertEquals("$label world moved under a person short of the rim", 0f, moved, 0f)
            }
            // Lost tracking keeps the world where it is.
            assertTrue(shift === SkyPlan.rimShift(land, null, shift))
            assertTrue(shift === SkyPlan.rimShift(land, floatArrayOf(Float.NaN, 1.65f, 0f), shift))
            assertTrue(shift === SkyPlan.rimShift(null, floatArrayOf(90f, 1.65f, 90f), shift))
        }
    }

    @Test
    fun aFootNeverHangsOverTheCliff() {
        val rng = Random(TestSeed.value)
        var passed = 0
        repeat(4000) {
            val land = Land(null, Land.RIM_AHEAD, seed = rng.nextLong(1L, 1_000_000L), summit = true)
            val a = rng.nextFloat() * 6.283f; val r = rng.nextFloat() * 8f; val wide = 0.1f + rng.nextFloat() * 1.5f
            val x = cos(a) * r; val z = SkyPlan.VIEWER_Z + sin(a) * r
            if (!land.onTop(x, z, wide)) return@repeat
            passed++
            for (k in 0 until 90) {
                val b = k * PI.toFloat() / 45f
                assertTrue("seed=${TestSeed.value} overhang at $x, $z wide $wide", land.onTop(x + cos(b) * (wide - 0.01f), z + sin(b) * (wide - 0.01f)))
            }
        }
        assertTrue(passed > 200)
    }

    @Test
    fun aWideDrawingKeepsAllItsPiecesOnTheSummit() {
        val rng = Random(TestSeed.value)
        val kinds = listOf(WorldKind.PINE, WorldKind.ROCK, WorldKind.HOUSE, WorldKind.PEONY, WorldKind.WILLOW, WorldKind.PAVILION)
        repeat(12) { n ->
            val drawn = List(2 + rng.nextInt(4)) {
                Placement(kinds[rng.nextInt(kinds.size)], rng.nextFloat() * 40f - 20f, -4f - rng.nextFloat() * 40f, 0.7f + rng.nextFloat())
            }
            val plan = WorldPlan(Mood.NOON, Ground.CLOUD, Ridge.PEAKS, SkyLight.SUN, emptyList(), drawn, Setting.LAND)
            val layout = WorldLayout.of(FormDesign("Wide", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0, 0, 0f), emptyList(), emptyList(), plan), 1L + n)
            val pieces = layout.items.filter { it.drawnScenery }
            assertEquals("seed=${TestSeed.value} world $n lost a drawn piece", drawn.size, pieces.size)
        }
    }

    /** Every thing with a place of its own was drawn. Above the clouds it is on the meadow or rises from the cloud. */
    @Test
    fun everyDrawnThingIsInTheWorldAboveTheClouds() {
        val rng = Random(TestSeed.value)
        val kinds = WorldKind.entries.filter { it.askable }
        var beyond = 0; var meadow = 0
        repeat(200) { n ->
            val places = List(1 + rng.nextInt(if (n % 10 == 0) 30 else 6)) {
                val kind = kinds[rng.nextInt(kinds.size)]
                val scale = if (kind == WorldKind.MOUNTAIN) 4f + rng.nextFloat() * 20f else 0.4f + rng.nextFloat() * 1.6f
                """{"k":"${kind.name.lowercase()}","x":${rng.nextFloat() * 60f - 30f},"z":${6f - rng.nextFloat() * 50f},"s":$scale}"""
            }
            val being = if (n % 3 == 0) """{"k":"ball","b":0,"c":[0,1.6,0],"s":[${0.3f + rng.nextFloat()},0.8,0.6]}""" else ""
            val kind = if (being.isEmpty()) "landscape" else "creature"
            val d = parsed("""{"kind":"$kind","parts":[$being],"world":{"setting":"air","place":[${places.joinToString(",")}]}}""")
            val label = "seed=${TestSeed.value} drawing $n ${places.joinToString()}"
            assertEquals("$label lost by the setting", places.size, d.world.place.size)
            val layout = WorldLayout.of(d, rng.nextLong(1L, 1_000_000L))
            val drawn = if (being.isEmpty()) layout.items.filter { it.drawnScenery } else layout.items.take(d.world.place.size)
            assertEquals("$label is not in the world", d.world.place.map { it.kind }.sorted(), drawn.map { it.kind }.sorted())
            val land = layout.land
            for (item in drawn) if (SkyPlan.grounded(item)) {
                val dz = item.z - SkyPlan.VIEWER_Z
                val far = hypot(item.x, dz)
                if (!item.adrift) {
                    meadow++
                    assertStands("$label ${item.kind}", land, item.x, item.z, SkyPlan.foot(item))
                    continue
                }
                beyond++
                val rim = land.edge(atan2(dz, item.x))
                assertTrue("$label ${item.kind} is not before the person: $item", dz < 0f)
                assertTrue("$label ${item.kind} is not beyond the rim: $far of $rim", far > rim)
                assertTrue("$label ${item.kind} has its foot over the meadow: ${item.y}", item.y < -0.5f)
                val high = if (item.kind == WorldKind.MOUNTAIN) item.scale else item.kind.height * item.scale
                // The line of sight from the start over the rim: what lies below it cannot be seen.
                val sight = SkyPlan.VIEWER_Y - far * SkyPlan.VIEWER_Y / rim
                assertTrue("$label ${item.kind} is hidden behind the rim", item.y + high > sight)
                if (high >= 5f) assertTrue("$label ${item.kind} does not stand high: ${item.y + high}", item.y + high > SkyPlan.VIEWER_Y)
            }
        }
        assertTrue("$beyond beyond the rim, $meadow on the meadow", beyond > 100 && meadow > 20)
    }

    @Test
    fun whoEntersFarPastTheRimFindsTheSummitAroundThem() {
        val rng = Random(TestSeed.value)
        repeat(100) {
            val land = Land(null, Land.RIM_AHEAD, seed = rng.nextLong(1L, 1_000_000L), summit = true)
            val a = rng.nextFloat() * 6.283f; val r = 9f + rng.nextFloat() * 20f
            val head = floatArrayOf(cos(a) * r, 1.65f, SkyPlan.VIEWER_Z + sin(a) * r)
            val shift = SkyPlan.rimShift(land, head, floatArrayOf(0f, 0f), entering = true)
            assertEquals("seed=${TestSeed.value}", 0f, head[0] - shift[0], 1e-4f)
            assertEquals("seed=${TestSeed.value}", SkyPlan.VIEWER_Z, head[2] - shift[1], 1e-4f)
        }
    }

    @Test
    fun aCloudWorldWithoutACompositionStandsOnItsSummit() {
        val rng = Random(TestSeed.value)
        var raised = 0
        repeat(12) { n ->
            val scatter = listOf(Scatter(WorldKind.PEONY, 12), Scatter(WorldKind.ROCK, 8), Scatter(WorldKind.PINE, 6))
            val plan = WorldPlan(Mood.NOON, Ground.CLOUD, Ridge.PEAKS, SkyLight.SUN, scatter, emptyList(), Setting.LAND)
            val layout = WorldLayout.of(FormDesign("Bare", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0, 0, 0f), emptyList(), emptyList(), plan), rng.nextLong(1L, 1_000_000L) + n)
            val flat = layout.items.filter { SkyPlan.grounded(it) && it.kind == WorldKind.PEONY }
            raised += flat.count { layout.land.height(it.x, it.z) > 0.1f }
            for (i in flat) assertEquals("seed=${TestSeed.value} ${i.kind} off the ground at ${i.x}, ${i.z}", layout.land.lowest(i.x, i.z, SkyPlan.foot(i)), i.y, 0.05f)
        }
    }

    @Test
    fun theWayIntoTheCloudsAndBackChangesSkyAndGround() {
        for (mood in Mood.entries) {
            val cloud = world(101L, mood, Random(3))
            val design = airDesign(mood, Random(3), 101L)
            val w = design.world
            val meadow = PaintedWorld.of(
                FormEngine.build(
                    FormDesign(design.name, "", design.kind, null, design.skin, emptyList(), emptyList(),
                        WorldPlan(mood, Ground.GRASS, w.ridge, w.light, w.scatter, emptyList(), Setting.LAND)),
                    101L, PaintLimits.FORM,
                ),
                design.skin, 101L,
            )
            assertFalse(meadow.land.summit)
            fun key(p: PaintedWorld) = SkyKey.of(
                p.palette, p.light, p.sunDir, SkyPanorama.of(p.mood, p.light, p.setting),
                if (p.land.summit) CloudSea.of(p.mood) else null,
            )
            assertNotEquals("$mood keeps one sky picture for both worlds", key(meadow), key(cloud))
            assertEquals("$mood sky over the summit is not the meadow's painting", key(meadow).panorama, key(cloud).panorama)
        }
    }

    @Test
    fun otherGroundsHaveNoSummit() {
        for (ground in listOf(Ground.GRASS, Ground.SAND, Ground.SNOW, Ground.WATER)) {
            val design = FormDesign(
                "GroundCheck", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(),
                WorldPlan(Mood.DAWN, ground, Ridge.PEAKS, SkyLight.SUN, listOf(Scatter(WorldKind.PINE, 3)), emptyList(),
                    if (ground == Ground.WATER) Setting.WATER else Setting.LAND),
            )
            assertFalse("$ground", FormEngine.build(design, 55L, PaintLimits.FORM).world.land.summit)
        }
    }
}
