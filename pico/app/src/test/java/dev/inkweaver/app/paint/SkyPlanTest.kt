package dev.inkweaver.app.paint

import org.junit.Assert.assertNotEquals
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.PI
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.Land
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
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyPlanTest {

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
        val rng = Random(System.nanoTime())
        val seeds = List(40) { rng.nextLong(1L, 1_000_000L) }
        for ((n, seed) in seeds.withIndex()) {
            val mood = Mood.entries[n % Mood.entries.size]
            val w = world(seed, mood, Random(seed))
            val land = w.land
            val label = "seed=$seed mood=$mood"
            assertTrue(label, land.summit)
            assertEquals(label, Ground.GRASS, w.ground)
            assertTrue("$label triangles ${w.triangles}", w.triangles <= PaintLimits().triangles)
            for (item in w.worldItems) if (!item.kind.airborne && !WorldKit.moves(item.kind)) {
                assertTrue("$label a mountain stands on the summit", item.kind != WorldKind.MOUNTAIN)
                val wide = if (item.kind == WorldKind.ROCK || item.kind.core >= 1f) item.reach else item.core
                assertStands("$label ${item.kind}", land, item.x, item.z, wide)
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
                assertTrue("$label top ${high(rim - 0.05f)}", high(rim - 0.05f) in -0.01f..0.36f)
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
    fun thePersonIsHeldShortOfTheRimWhereverTheyWalk() {
        val rng = Random(System.nanoTime())
        repeat(50) {
            val land = Land(null, Land.RIM_AHEAD, seed = rng.nextLong(1L, 1_000_000L), summit = true)
            var shift = floatArrayOf(0f, 0f)
            repeat(40) { step ->
                // Where the person is in the room, and so in the world if it had not moved.
                val x = rng.nextFloat() * 30f - 15f; val z = rng.nextFloat() * 30f - 8f
                shift = SkyPlan.rimShift(land, floatArrayOf(x - shift[0], 1.65f, z - shift[1]), shift)
                assertTrue("step $step: past the rim at $x, $z", land.onTop(x - shift[0], z - shift[1], 0.3f))
                if (land.onTop(x, z, 0.5f)) assertEquals("the world stays moved", 0f, hypot(shift[0], shift[1]), 0f)
            }
            assertEquals(0f, hypot(SkyPlan.rimShift(land, null, shift)[0], 0f), 0f)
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
                p.palette, p.light, p.sunDir, SkyPanorama.of(p.mood, p.light, p.setting, p.ground),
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
