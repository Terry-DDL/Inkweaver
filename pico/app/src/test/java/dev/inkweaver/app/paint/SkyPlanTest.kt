package dev.inkweaver.app.paint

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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyPlanTest {
    @After
    fun resetSample() {
        AirSample.active = AirSample.TODAY
    }

    private fun airDesign(mood: Mood, rng: Random): FormDesign {
        val places = buildList {
            if (rng.nextBoolean()) add(Placement(WorldKind.MOUNTAIN, -22f - rng.nextFloat() * 14f, -26f - rng.nextFloat() * 14f, 10f + rng.nextFloat() * 5f))
            if (rng.nextBoolean()) add(Placement(WorldKind.PAGODA, 10f + rng.nextFloat() * 8f, -18f - rng.nextFloat() * 10f, 1f))
        }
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
                scatter = listOf(
                    Scatter(WorldKind.CLOUD, 10 + rng.nextInt(8)),
                    Scatter(WorldKind.PINE, 4 + rng.nextInt(5)),
                    Scatter(WorldKind.ROCK, 3 + rng.nextInt(4)),
                    Scatter(WorldKind.CRANE, 4 + rng.nextInt(5)),
                ),
                place = places,
                setting = Setting.AIR,
            ),
        )
    }

    @Test
    fun parseAcceptsAllSwitchNamesAndDefaultsToToday() {
        assertEquals(AirSample.TODAY, AirSample.parse(null))
        assertEquals(AirSample.TODAY, AirSample.parse(""))
        assertEquals(AirSample.TODAY, AirSample.parse("today"))
        assertEquals(AirSample.SEA_OF_CLOUDS, AirSample.parse("a"))
        assertEquals(AirSample.SEA_OF_CLOUDS, AirSample.parse("sea_of_clouds"))
        assertEquals(AirSample.PEAK_ABOVE_CLOUDS, AirSample.parse("B"))
        assertEquals(AirSample.PEAK_ABOVE_CLOUDS, AirSample.parse("peak"))
    }

    @Test
    fun todayLeavesAirWorldUnchangedAndWithinLimits() {
        val limits = PaintLimits()
        val design = airDesign(Mood.DAWN, Random(17))
        AirSample.active = AirSample.TODAY
        val built = FormEngine.build(design, 101L, PaintLimits.FORM)
        val world = PaintedWorld.of(built, design.skin, 101L, limits)
        assertNull(world.airMist)
        assertTrue("today triangles=${world.triangles}", world.triangles <= limits.triangles)
    }

    @Test
    fun samplesAAndBWorkAcrossRandomSeedsAndMoodsWithinTriangleLimits() {
        val limits = PaintLimits()
        val rng = Random(20261226)
        val moods = listOf(Mood.DAWN, Mood.NOON, Mood.DUSK, Mood.NIGHT, Mood.STORM)
        for (mood in moods) {
            val seed = rng.nextLong(1L, 100_000L)
            val design = airDesign(mood, rng)
            val built = FormEngine.build(design, seed, PaintLimits.FORM)
            for (sample in listOf(AirSample.SEA_OF_CLOUDS, AirSample.PEAK_ABOVE_CLOUDS)) {
                AirSample.active = sample
                val world = PaintedWorld.of(built, design.skin, seed, limits)
                assertTrue("$mood/$sample exceeded limit: ${world.triangles}", world.triangles <= limits.triangles)
                assertNotNull("$mood/$sample missing drifting mist ParticleComponent data", world.airMist)
                val mistBatches = world.batches.filter { it.texture == PaintTexture.MIST }
                assertTrue("$mood/$sample should have drifting mist batches", mistBatches.isNotEmpty())
                for (b in world.batches) {
                    assertTrue("$mood/$sample non-finite pos", b.positions.all { it.isFinite() })
                    assertTrue("$mood/$sample non-finite color", b.colors.all { it.isFinite() })
                }
            }
        }
    }

    @Test
    fun sampleALowersTreesAndPaintsNonSnowValleyDepth() {
        val design = airDesign(Mood.DAWN, Random(91))
        val built = FormEngine.build(design, 303L, PaintLimits.FORM)
        AirSample.active = AirSample.TODAY
        val todayGround = PaintedWorld.of(built, design.skin, 303L).paintGround()
        AirSample.active = AirSample.SEA_OF_CLOUDS
        val worldA = PaintedWorld.of(built, design.skin, 303L)
        val groundA = worldA.paintGround()

        // GroundPainting must genuinely differ from today's snowy plain and include deeper blue-green valley tones.
        assertFalse("Sample A near ground matches today", todayGround.color.contentEquals(groundA.color))
        var deepValleyPixels = 0
        for (i in groundA.color.indices step 17) {
            val c = groundA.color[i]
            val a = (c ushr 24) and 0xff
            if (a < 180) continue
            val r = (c ushr 16) and 0xff
            val g = (c ushr 8) and 0xff
            val b = c and 0xff
            if (r < 170 && g > r && b > r) deepValleyPixels++
        }
        assertTrue("Sample A should show blue-green valley depth between cloud banks (found $deepValleyPixels)", deepValleyPixels > 100)

        // Trees are lowered into the cloud sea so their tops emerge while lower trunks hide in mist.
        val sampleTree = built.world.items.firstOrNull { it.kind == WorldKind.PINE }
        if (sampleTree != null) {
            val adjusted = SkyPlan.adjustItem(sampleTree, AirSample.SEA_OF_CLOUDS)
            assertTrue("Tree should sink into cloud sea: was=${sampleTree.y} now=${adjusted.y}", adjusted.y < sampleTree.y - 0.5f)
        }
    }

    @Test
    fun sampleBStandsOnGreenPeakAboveSunkenCloudSea() {
        for (seed in longArrayOf(42L, 101L, 777L, 4219L)) {
            val summitCenterY = SkyPlan.summitHeight(0f, 7f, seed)
            assertTrue("Summit center must support viewer near y=0, got $summitCenterY", summitCenterY in -0.06f..0.06f)

            // Cliff perimeter drops steeply below the summit rim.
            val cliffDropY = SkyPlan.summitHeight(0f, 1.0f, seed)
            assertTrue("Cliff front must plunge below y=-2.5 m, got $cliffDropY", cliffDropY < -2.5f)

            // Cloud sea directly ahead under the subject lies clearly below the viewer's peak.
            val cloudUnderSubjectY = SkyPlan.cloudDeckY(0f, 0f, seed, AirSample.PEAK_ABOVE_CLOUDS)
            assertTrue("Cloud sea under chasm must lie below peak (y<-0.6 m), got $cloudUnderSubjectY", cloudUnderSubjectY < -0.6f)
        }

        // Verify opaque summit peak geometry exists right around the viewer (0, 7) and stays within triangle budget.
        val dragonJson = checkNotNull(javaClass.getResourceAsStream("/ai/answer-dragon.json")).bufferedReader().use { it.readText() }
        val dragon = (DesignParser.parse(dragonJson) as DesignResult.Success).design
        val built = FormEngine.build(dragon, 101L, PaintLimits.FORM)
        val limits = PaintLimits()

        AirSample.active = AirSample.PEAK_ABOVE_CLOUDS
        val worldB = PaintedWorld.of(built, dragon.skin, 101L, limits)
        assertTrue("Dragon B triangles=${worldB.triangles} > ${limits.triangles}", worldB.triangles <= limits.triangles)

        val opaqueNear = worldB.batches.filter { !it.transparent && it.layer == PaintLayer.NEAR }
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
    }
}
