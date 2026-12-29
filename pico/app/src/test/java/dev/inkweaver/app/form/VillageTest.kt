package dev.inkweaver.app.form

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.HouseCraft
import dev.inkweaver.app.paint.WorldKit
import dev.inkweaver.app.paint.placedItems
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VillageTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private class Case(val design: FormDesign, val seed: Long, val asked: List<Placement>, val drawn: Boolean)

    /** Worlds with one to four houses anywhere, drawn alone or around a sculpture, on several grounds. */
    private fun cases(): List<Case> {
        val rng = Random(TestSeed.value)
        return List(36) { n ->
            val houses = List(1 + n % 4) {
                Placement(WorldKind.HOUSE, rng.nextFloat() * 30f - 15f, -5f - rng.nextFloat() * 18f, 0.75f + rng.nextFloat() * 0.5f)
            }
            val others = List(rng.nextInt(3)) {
                Placement(WorldKind.ROCK, rng.nextFloat() * 30f - 15f, -rng.nextFloat() * 20f, 1f)
            }
            val ground = listOf(Ground.GRASS, Ground.SNOW, Ground.CLOUD)[n / 4 % 3]
            val plan = WorldPlan(Mood.NOON, ground, Ridge.PEAKS, SkyLight.NONE, emptyList(), houses + others)
            val skin = Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f)
            val drawn = n % 2 == 0
            val parts = if (drawn) emptyList<Part>() else listOf(Ball(P3(0f, 1f, 0f), P3(0.6f, 0.6f, 0.6f), false, 0.1f, false, 0xefe4cf))
            Case(FormDesign("", "", DesignKind.LANDSCAPE, null, skin, parts, emptyList(), plan), rng.nextLong(1, 1_000_000), houses, drawn)
        }
    }

    private fun houses(layout: WorldLayout) = layout.items.filter { it.kind == WorldKind.HOUSE }

    private fun turn(it: WorldItem): Float {
        val d = it.yaw - atan2(-it.x, WorldLayout.VIEWER_Z - it.z)
        return (atan2(kotlin.math.sin(d), kotlin.math.cos(d)) * 180f / PI.toFloat())
    }

    @Test
    fun everyHouseHasItsOwnTurnSoThatASideIsSeen() {
        for (case in cases()) {
            // A drawn house keeps the way it was drawn, but for a small turn.
            val turns = houses(WorldLayout.of(case.design, case.seed)).filter { !it.drawnScenery }.map(::turn)
            for (t in turns) assertTrue("turned $t at ${case.seed}", abs(t) in 14.9f..50.1f)
            for (i in turns.indices) for (j in 0 until i) {
                assertTrue("equal turn ${turns[i]} at ${case.seed}", abs(abs(turns[i]) - abs(turns[j])) > 1f)
            }
        }
    }

    @Test
    fun noThreeStandInARowAndNearStandsBeforeFar() {
        var villages = 0
        var inRow = 0
        var deep = 0
        var asked = 0
        var seen = 0
        var stood = 0
        for (case in cases()) {
            // The houses the request asked for; above the clouds some stand out in the sea of cloud.
            val all = houses(WorldLayout.of(case.design, case.seed)).filter { !it.adrift && it.piece == 0 }
            if (all.size < 2) continue
            villages++
            stood += all.size
            seen += all.count { abs(atan2(it.x, WorldLayout.VIEWER_Z - it.z)) <= 0.91f }
            // Three that were drawn in a row stay in a row.
            for (i in all.indices) for (j in 0 until i) for (k in 0 until j) {
                if (listOf(all[i], all[j], all[k]).all { it.drawnScenery }) continue
                if (WorldLayout.rowOf(all[i], all[j], all[k])) inRow++
            }
            val far = all.map { WorldLayout.fromStart(it.x, it.z) }
            // Drawn houses stand as deep as they were drawn; only the asked ones are set near and far.
            if (all.any { it.drawnScenery }) continue
            asked++
            // The walking ring lets no house in the first view stand much under 17 m and none goes beyond 24 m, so 1.35
            // times the nearest cannot always be had: then the farthest has to stand where the back begins, at 20 m.
            if (far.max() >= minOf(far.min() * 1.35f, 20f)) deep++
        }
        assertTrue("only $villages villages", villages >= 12)
        assertEquals("rows of three", 0, inRow)
        assertTrue("$seen of $stood houses in the first view", seen * 10 >= stood * 8)
        assertTrue("$deep of $asked villages reach from near to far", asked >= 6 && deep * 10 >= asked * 8)
    }

    @Test
    fun aDrawnHouseKeepsItsPlace() {
        val places = listOf(-9f to -18f, 1f to -22f, 10f to -16f).map { Placement(WorldKind.HOUSE, it.first, it.second, 1f) }
        val plan = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), places)
        val design = FormDesign("", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(), plan)
        val rng = Random(TestSeed.value)
        repeat(8) {
            val seed = rng.nextLong(1, 1_000_000)
            val built = houses(WorldLayout.of(design, seed))
            // The scene composer sets the drawing before the person; from there the village moves nothing.
            val drawn = composeScenery(
                places.map { WorldItem(it.kind, it.x, 0f, it.z, 0f, it.scale, drawnScenery = true) },
                emptyList(), plan, Land.FLAT, seed, CancelCheck.NEVER,
            )
            for (p in drawn) assertTrue(
                "drawn house at ${p.x}, ${p.z} moved at $seed: ${built.map { it.x to it.z }}",
                built.any { hypot(it.x - p.x, it.z - p.z) < 0.5f },
            )
        }
    }

    @Test
    fun theLongHouseIsNearestAndNoAskedHouseStandsFarAway() {
        val rng = Random(TestSeed.value)
        val grounds = listOf(Ground.GRASS to Ridge.HILLS, Ground.GRASS to Ridge.KARST, Ground.SNOW to Ridge.PEAKS)
        repeat(18) { n ->
            val (ground, ridge) = grounds[n % 3]
            val plan = WorldPlan(Mood.NOON, ground, ridge, SkyLight.SUN, listOf(Scatter(WorldKind.HOUSE, 3), Scatter(WorldKind.ROCK, 4)), emptyList())
            val design = FormDesign("", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(), plan)
            val seed = rng.nextLong(1, 1_000_000)
            val placed = placedItems(WorldLayout.of(design, seed).items, seed).filter { it.item.kind == WorldKind.HOUSE }
                .sortedBy { WorldLayout.fromStart(it.item.x, it.item.z) }
            assertEquals("near one at $seed", HouseCraft.LONG, placed.first().variant % HouseCraft.SHAPES)
            val far = placed.map { WorldLayout.fromStart(it.item.x, it.item.z) }
            assertTrue("too far $far at $seed", far.all { it <= 24.1f })
        }
    }

    @Test
    fun twoHousesAreReadInTheFirstViewOfEachDrawnWorld() {
        // The three worlds of the picture sheet.
        val worlds = listOf(
            Triple(Ground.GRASS, Ridge.HILLS, listOf(-9f to -8f, 0f to -10f, 9f to -8f)),
            Triple(Ground.GRASS, Ridge.KARST, listOf(-12f to -10f, -5f to -12f, 8f to -11f)),
            Triple(Ground.SNOW, Ridge.PEAKS, listOf(3f to -9f, 10f to -10f, -10f to -12f)),
        )
        val rng = Random(TestSeed.value)
        for ((ground, ridge, at) in worlds) repeat(6) {
            val places = at.map { Placement(WorldKind.HOUSE, it.first, it.second, 1f) }
            val plan = WorldPlan(Mood.NOON, ground, ridge, SkyLight.SUN, emptyList(), places)
            val design = FormDesign("", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(), plan)
            val seed = rng.nextLong(1, 1_000_000)
            val read = houses(WorldLayout.of(design, seed)).count {
                WorldLayout.fromStart(it.x, it.z) <= 19f && abs(atan2(it.x, WorldLayout.VIEWER_Z - it.z)) <= 0.75f
            }
            assertTrue("$read houses read on $ground $ridge at $seed", read >= 2)
        }
    }

    @Test
    fun aDrawnHouseThatStandsNearInViewStaysNear() {
        val places = listOf(-9f to -8f, 0f to -10f, 9f to -8f).map { Placement(WorldKind.HOUSE, it.first, it.second, 1f) }
        val plan = WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), places)
        val design = FormDesign("", "", DesignKind.LANDSCAPE, null, Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f), emptyList(), emptyList(), plan)
        val rng = Random(TestSeed.value)
        repeat(8) {
            val seed = rng.nextLong(1, 1_000_000)
            val near = houses(WorldLayout.of(design, seed)).count {
                WorldLayout.fromStart(it.x, it.z) < 14f && abs(atan2(it.x, WorldLayout.VIEWER_Z - it.z)) <= 0.9f
            }
            assertTrue("no house near in view at $seed", near >= 1)
        }
    }

    @Test
    fun askedHousesAreSeenBehindTheBeing() {
        val cat = java.io.File("src/test/resources/motion/lantern-cat.json").readText()
        val worlds = mutableListOf("lantern cat" to (DesignParser.parse(cat) as DesignResult.Success).design)
        val skin = Skin(SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f)
        val being = listOf<Part>(Ball(P3(0f, 1f, 0f), P3(0.6f, 0.6f, 0.6f), false, 0.1f, false, 0xefe4cf))
        for ((ground, ridge) in listOf(Ground.GRASS to Ridge.HILLS, Ground.GRASS to Ridge.KARST, Ground.SNOW to Ridge.PEAKS)) {
            val plan = WorldPlan(Mood.NOON, ground, ridge, SkyLight.SUN, listOf(Scatter(WorldKind.HOUSE, 3), Scatter(WorldKind.ROCK, 4)), emptyList())
            worlds += "$ground $ridge" to FormDesign("", "", DesignKind.LANDSCAPE, null, skin, being, emptyList(), plan)
        }
        // The same three with trees and clouds and no being: the worlds of the picture sheet.
        val beside = listOf(
            listOf(Scatter(WorldKind.PLUM, 4), Scatter(WorldKind.ROCK, 6)),
            listOf(Scatter(WorldKind.PINE, 4), Scatter(WorldKind.BAMBOO, 4), Scatter(WorldKind.ROCK, 6)),
            listOf(Scatter(WorldKind.PINE, 6), Scatter(WorldKind.PLUM, 3), Scatter(WorldKind.ROCK, 5)),
        )
        worlds.drop(1).forEachIndexed { n, (name, design) ->
            val w = design.world
            val scatter = listOf(Scatter(WorldKind.HOUSE, 3), Scatter(WorldKind.CLOUD, 5)) + beside[n]
            val plan = WorldPlan(Mood.NOON, w.ground, w.ridge, SkyLight.SUN, scatter, emptyList())
            worlds += "open $name" to FormDesign("", "", DesignKind.LANDSCAPE, null, skin, emptyList(), emptyList(), plan)
        }
        val rng = Random(TestSeed.value)
        for ((name, design) in worlds) repeat(8) {
            val seed = rng.nextLong(1, 1_000_000)
            val items = WorldLayout.of(design, seed).items
            fun bearing(it: WorldItem) = atan2(it.x, WorldLayout.VIEWER_Z - it.z)
            fun far(it: WorldItem) = WorldLayout.fromStart(it.x, it.z)
            val seen = items.count { house ->
                house.kind == WorldKind.HOUSE && abs(bearing(house)) <= 0.75f && far(house) > WorldLayout.VIEWER_Z &&
                    items.none { "ROCK" in it.kind.name && it.kind.height * it.scale >= 1.4f && far(it) < far(house) && abs(bearing(it) - bearing(house)) < it.core / far(it) }
            }
            assertTrue("$seen houses seen in $name at $seed", seen >= 2)
        }
    }

    @Test
    fun noTwoOfThreeHousesAreAlikeAndTheRequestKeepsItsNumber() {
        for (case in cases()) {
            val layout = WorldLayout.of(case.design, case.seed)
            val built = houses(layout)
            // A layout may add a house of its own, but never takes one of the request away.
            assertTrue("houses lost at ${case.seed}", built.size >= case.asked.size - layout.dropped)
            val variants = placedItems(layout.items, case.seed).filter { it.item.kind == WorldKind.HOUSE }.map { it.variant }
            assertEquals("alike at ${case.seed}", minOf(variants.size, HouseCraft.SHAPES), variants.map { it % HouseCraft.SHAPES }.toSet().size)
        }
    }

    @Test
    fun theSameWorldGivesTheSameVillage() {
        for (case in cases()) assertEquals(
            WorldLayout.of(case.design, case.seed).items, WorldLayout.of(case.design, case.seed).items,
        )
    }

    @Test
    fun theFamilyStaysWithinItsPlaceAndItsRoofsDiffer() {
        val seed = TestSeed.value * 1009L
        val roofs = (0 until HouseCraft.SHAPES).map { variant ->
            val mesh = WorldKit.build(WorldKind.HOUSE, variant, 0, seed)
            var red = 0f; var green = 0f; var blue = 0f
            for (piece in mesh.pieces) {
                val p = piece.mesh.positions
                for (i in p.indices step 3) {
                    assertTrue(hypot(p[i], p[i + 2]) <= WorldKind.HOUSE.reach)
                    val c = piece.mesh.colors
                    if (p[i + 1] > 1.6f && c[i + 2] > c[i] * 1.05f) { red += c[i]; green += c[i + 1]; blue += c[i + 2] }
                }
            }
            (blue - green) / (red + green + blue)
        }
        for (i in roofs.indices) for (j in 0 until i) assertTrue("roofs $roofs", abs(roofs[i] - roofs[j]) > 0.02f)
    }
}
