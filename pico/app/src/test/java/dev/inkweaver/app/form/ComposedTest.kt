package dev.inkweaver.app.form

import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.touch.LifePlayer
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-46 / IW-54: per-world spatial composition, `world.space` + `landmark`, and new AI fixtures. */
class ComposedTest {
    @Test
    fun everyWayHasOneLandmarkAheadAndOpenSides() {
        for (name in listOf("design-beast", "design-carp", "design-bird", "design-wreck")) {
            val design = (DesignParser.parse(File("src/test/resources/form/$name.json").readText()) as DesignResult.Success).design
            for (way in Composition.entries) {
                val layout = WorldLayout.of(design, 7L, composition = way)
                assertEquals(way, layout.composition)
                val big = layout.items.filter { !it.kind.airborne && !it.kind.schooling }.maxByOrNull { it.scale * if (it.kind == WorldKind.MOUNTAIN) 1f else 3f }!!
                assertTrue("$name $way: landmark ahead at ${big.x}, ${big.z}", big.z < -10f && kotlin.math.abs(big.x) > 0.5f)
                // Seen from the middle, the widest stretch with nothing tall within 40 m.
                val ways = layout.items.filter { !it.kind.airborne && !it.kind.schooling && it.kind.height * it.scale >= 1f && hypot(it.x, it.z) < 40f }
                    .map { atan2(it.z, it.x) }.sorted()
                var open = if (ways.isEmpty()) 2f * PI.toFloat() else ways.first() + 2f * PI.toFloat() - ways.last()
                for (i in 1 until ways.size) open = maxOf(open, ways[i] - ways[i - 1])
                assertTrue("$name $way: widest open ${open * 57.3f} degrees", open > 100f / 57.3f)
                assertTrue("$name $way: one path to the landmark", layout.paths.size == 1)
            }
        }
    }

    @Test
    fun twoWorldsWithDifferentCompositionsLiveSideBySide() {
        val base = (DesignParser.parse(File("src/test/resources/form/design-beast.json").readText()) as DesignResult.Success).design
        val peak = WorldLayout.of(base, 11L, composition = Composition.TALL_PEAK)
        val open = WorldLayout.of(base, 11L, composition = Composition.OPEN_SHORE)
        val land = (DesignParser.parse(File("src/test/resources/form/design-land.json").readText()) as DesignResult.Success).design
        val direct = WorldLayout.of(land, 11L)

        assertEquals(Composition.TALL_PEAK, peak.composition)
        assertEquals(Composition.OPEN_SHORE, open.composition)
        assertNull("landscape without space keeps direct placement", direct.composition)
        assertNotEquals(peak.items, open.items)
        // Re-evaluating with same args is deterministic and unaffected by other layouts built in between.
        assertEquals(peak.items, WorldLayout.of(base, 11L, composition = Composition.TALL_PEAK).items)
    }

    @Test
    fun worldSpaceAndLandmarkSchemaAndSeedFallback() {
        fun parse(worldExtra: String, kind: String = "object"): FormDesign {
            val json = """{"name":"a","kind":"$kind","parts":[{"k":"ball","c":[0,1,0],"s":[0.5,0.4,0.4]}],"world":{"setting":"land"$worldExtra}}"""
            return (DesignParser.parse(json) as DesignResult.Success).design
        }
        assertEquals(Composition.TALL_PEAK, parse(""","space":"peak","landmark":"pagoda"""").world.space)
        assertEquals(WorldKind.PAGODA, parse(""","space":"peak","landmark":"pagoda"""").world.landmark)
        assertEquals(Composition.DEEP_VALLEY, parse(""","space":"valley"""").world.space)
        assertEquals(Composition.OPEN_SHORE, parse(""","space":"open","landmark":"unknown_kind"""").world.space)
        assertNull(parse(""","space":"open","landmark":"unknown_kind"""").world.landmark)
        val missing = parse(""","space":"mystery"""")
        assertNull(missing.world.space)
        assertEquals(Composition.fromSeed(42L), WorldLayout.of(missing, 42L).composition)
        assertEquals(Composition.fromSeed(43L), WorldLayout.of(missing, 43L).composition)
        val landscape = parse("", kind = "landscape")
        assertNull(WorldLayout.of(landscape, 42L).composition)
        val landscapeWithSpace = parse(""","space":"open"""", kind = "landscape")
        assertEquals(Composition.OPEN_SHORE, WorldLayout.of(landscapeWithSpace, 42L).composition)
        // Settings.enforce preserves space and landmark.
        val enforced = Settings.enforce(parse(""","space":"valley","landmark":"bridge""""))
        assertEquals(Composition.DEEP_VALLEY, enforced.world.space)
        assertEquals(WorldKind.BRIDGE, enforced.world.landmark)
    }

    @Test
    fun wingedAndLongBodyFixturesSupportSpaceFlightAndCurl() {
        val wingedRaw = (DesignParser.parse(File("src/test/resources/ai/answer-winged.json").readText()) as DesignResult.Success).design
        val winged = Settings.enforce(wingedRaw)
        assertEquals(Composition.OPEN_SHORE, winged.world.space)
        assertEquals(WorldKind.PAGODA, winged.world.landmark)
        assertNotNull(winged.life?.can)
        assertTrue(winged.life!!.can!!.fly >= 0.8f)
        val wingedForm = FormEngine.build(winged, 17L)
        assertEquals(Composition.OPEN_SHORE, wingedForm.world.composition)
        assertTrue(wingedForm.world.items.any { it.kind == WorldKind.PAGODA })
        val wingedWorld = PaintedWorld.of(wingedForm, winged.skin, 17L)
        assertTrue(wingedWorld.batches.isNotEmpty())
        val flyer = LifePlayer(winged.effectiveLife(), radius = 1f, obstacles = emptyList(), seed = 17L, can = winged.life!!.can)
        flyer.triggerTouch(0f, 3f)
        var maxAlt = 0f
        repeat(60 * 14) {
            flyer.advance(1f / 60f, 0f, 3f)
            if (flyer.altitude > maxAlt) maxAlt = flyer.altitude
        }
        assertTrue("winged fixture should take off (maxAlt=$maxAlt)", maxAlt > 0.3f)
        repeat(60 * 15) { flyer.advance(1f / 60f, 30f, 30f) }
        assertEquals("winged fixture should land cleanly", 0f, flyer.altitude, 0f)

        val longRaw = (DesignParser.parse(File("src/test/resources/ai/answer-long.json").readText()) as DesignResult.Success).design
        val longBody = Settings.enforce(longRaw)
        assertEquals(Composition.DEEP_VALLEY, longBody.world.space)
        assertEquals(WorldKind.SCHOLAR_ROCK, longBody.world.landmark)
        assertNotNull(longBody.life?.can)
        assertTrue(longBody.life!!.can!!.coil >= 0.8f)
        val longForm = FormEngine.build(longBody, 23L)
        assertEquals(Composition.DEEP_VALLEY, longForm.world.composition)
        assertTrue(longForm.world.items.any { it.kind == WorldKind.SCHOLAR_ROCK })
        val longWorld = PaintedWorld.of(longForm, longBody.skin, 23L)
        assertTrue(longWorld.batches.isNotEmpty())
        val coiler = LifePlayer(longBody.effectiveLife(), radius = 1f, obstacles = emptyList(), seed = 23L, can = longBody.life!!.can)
        coiler.triggerTouch(0f, 3f)
        var coiled = false
        repeat(60 * 4) {
            coiler.advance(1f / 60f, 0f, 3f)
            if (coiler.posture == Posture.COIL) coiled = true
        }
        assertTrue("long fixture should curl when touched", coiled)
    }
}
