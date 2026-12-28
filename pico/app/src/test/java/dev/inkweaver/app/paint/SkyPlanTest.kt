package dev.inkweaver.app.paint

import org.junit.Assert.assertNotEquals
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.PI
import dev.inkweaver.app.touch.LifePlayer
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
            var farthest = 0f
            for (f in w.fields) for (c in f.items()) {
                assertStands("$label ${f.name}", land, c.x, c.z, 0f)
                farthest = max(farthest, hypot(c.x, c.z))
            }
            assertTrue("$label grass ends $farthest m out, short of the rim", farthest > Land.LEVEL - 0.5f)
        }
    }

    @Test
    fun theRimIsUnevenNineToElevenMetresThenFallsAndTheGroundEnds() {
        val rng = Random(System.nanoTime())
        repeat(20) {
            val seed = rng.nextLong(1L, 1_000_000L)
            val land = Land(null, Land.LEVEL, seed = seed, summit = true)
            val rims = FloatArray(128) { land.edge(it * PI.toFloat() / 64f) }
            assertTrue("seed=$seed rim ${rims.min()}..${rims.max()}", rims.min() >= 9f && rims.max() <= 11f && rims.max() - rims.min() > 0.4f)
            for ((n, rim) in rims.withIndex()) {
                val a = n * PI.toFloat() / 64f
                assertEquals(0f, land.height(cos(a) * (rim - 0.05f), sin(a) * (rim - 0.05f)), 1e-6f)
                val foot = land.height(cos(a) * land.end(a), sin(a) * land.end(a))
                assertTrue("seed=$seed falls $foot", foot in -10.001f..-5.999f)
            }
            val meshes = WorldSkyGround.buildBloomRings(land) + WorldSkyGround.buildGroundDisc(land = land) + NearGround.prepareMeshes(land)
            for (m in meshes) for (p in m.model.positions) {
                assertTrue("seed=$seed ground beyond the summit", hypot(p.x, p.z) <= land.end(atan2(p.z, p.x)) + 0.01f)
            }
        }
    }

    @Test
    fun nobodyWalksOffTheSummit() {
        val rng = Random(System.nanoTime())
        repeat(200) {
            val land = Land(null, Land.LEVEL, seed = rng.nextLong(1L, 1_000_000L), summit = true)
            // Where the person starts, and as far as a being goes from its home on its longest leash.
            assertTrue(land.onTop(0f, SkyPlan.VIEWER_Z, 1f))
            for (n in 0 until 64) assertTrue(land.edge(n * PI.toFloat() / 32f) > LifePlayer.OWN_LEASH + 1.5f)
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
