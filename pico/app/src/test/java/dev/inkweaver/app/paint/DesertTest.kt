package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.hypot
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The painted desert: water as its jewel, great dunes, and calm sand between few dense places. */
class DesertTest {
    @Test
    fun theSpringIsTheFirstSetPieceAndNearlyAlwaysThere() {
        val pieces = SetPieces.of(beastOn(Ground.SAND).world)
        assertEquals(WorldKind.SPRING, pieces.first().props.first().kind)
        val kinds = pieces.flatMap { p -> p.props.map { it.kind } }
        for (k in listOf(WorldKind.POPLAR, WorldKind.BEACON, WorldKind.CAMEL, WorldKind.GROTTO, WorldKind.CART, WorldKind.BANNER)) assertTrue("$k", k in kinds)
        for (k in listOf(WorldKind.STONE_LANTERN, WorldKind.BOAT, WorldKind.POND)) assertFalse("$k", k in kinds)
        // IW-54/IW-61: composed worlds omit stock Filler set pieces; keep the full spring check on the uncomposed path.
        val with = SEEDS.count { seed -> layout(seed, composed = false).items.any { it.kind == WorldKind.SPRING } }
        assertTrue("$with of ${SEEDS.count()}", with >= SEEDS.count() - 1)
    }

    /** Low dunes behind the ring, tall ones farther away, and none that buries a set piece. */
    @Test
    fun dunesStandBehindTheSetPiecesAllTheWayRound() {
        // IW-54/IW-61: composed deserts frame open sand with FarDunes and a landmark instead of a 360-degree ring of DUNE items.
        // Keep the full 360-degree dune ring check on the uncomposed path (DesignKind.LANDSCAPE).
        for (seed in SEEDS) {
            val dunes = layout(seed, composed = false).items.filter { it.kind == WorldKind.DUNE && it.scale > 2 }
            assertTrue("$seed: ${dunes.size}", dunes.size >= 12)
            for (d in dunes) assertTrue("$seed", hypot(d.x, d.z) - d.reach > WorldLayout.RING_OUTER + 5)
            for (quarter in 0..3) assertTrue("$seed $quarter", dunes.any { (it.x > 0) == (quarter % 2 == 0) && (it.z > 0) == (quarter < 2) })
        }
    }

    /** Sky at the horizon, sand and the two sides of the far dunes differ in lightness, not only in hue. */
    @Test
    fun skyDunesAndSandDifferInLightnessInEveryMood() {
        for (mood in Mood.entries) {
            val w = paint(beastOn(Ground.SAND, mood)); val g = w.paintGround()
            val sand = (0 until g.size step 9).flatMap { y -> (0 until g.size step 9).map { x -> x to y } }
                .filter { (x, y) -> hypot(x - g.size / 2f, y - g.size / 2f) * g.width / g.size in 2f..9f }.map { (x, y) -> light(g.color[y * g.size + x]) }.average()
            assertTrue("$mood: sand $sand, horizon ${light(w.palette.paper)}", sand - light(w.palette.paper) > 0.05)
            assertTrue("$mood: horizon and zenith", light(w.palette.paper) - light(w.palette.top) > 0.05)
            val near = w.batches.last { it.layer == PaintLayer.RIDGES && it.transparent }
            val dunes = (near.colors.indices step 4).filter { near.colors[it + 3] > 0.8f }.map { i -> light(srgb(near.colors[i]), srgb(near.colors[i + 1]), srgb(near.colors[i + 2])) }.sorted()
            assertTrue("$mood: lit ${dunes[dunes.size * 9 / 10]} and shaded ${dunes[dunes.size / 10]}", dunes[dunes.size * 9 / 10] - dunes[dunes.size / 10] > 0.15)
        }
    }

    /** Full does not mean strewn: plants and stones gather, and most square metres of the ring hold none. */
    @Test
    fun mostOfTheSandIsCalm() {
        for (seed in SEEDS) {
            val taken = paint(beastOn(Ground.SAND), seed).fields.filter { "ripples" !in it.name }.flatMap { it.items() }.map { Math.floor(it.x.toDouble()).toInt() to Math.floor(it.z.toDouble()).toInt() }.toSet()
            val ring = (-9..8).flatMap { x -> (-9..8).map { z -> x to z } }.filter { (x, z) -> hypot(x + 0.5f, z + 0.5f) in WorldLayout.RING_INNER..WorldLayout.RING_OUTER }
            assertTrue("$seed: ${ring.count { it in taken }} of ${ring.size}", ring.count { it in taken } < ring.size * 0.4f)
        }
    }

    /** The ripples are what this ground is about, so a crowded design must not push them out of the triangle limit. */
    @Test
    fun ripplesStayInEveryWorld() {
        for (seed in SEEDS) assertTrue("$seed", paint(beastOn(Ground.SAND), seed).fields.filter { "ripples" in it.name }.sumOf { it.items().size } > 200)
    }

    @Test
    fun onlyDrySandGetsTheColoursOfTheDesert() {
        for (mood in Mood.entries) {
            assertEquals("DESERT_$mood", MoodPalette.of(mood, null, Ground.SAND).name)
            assertEquals("SEA_$mood", MoodPalette.of(mood, Setting.UNDERWATER, Ground.SAND).name)
            for (g in Ground.entries - Ground.SAND) assertEquals(MoodPalette.of(mood), MoodPalette.of(mood, Setting.LAND, g))
        }
    }

    private fun layout(seed: Long, composed: Boolean = true) = beastOn(Ground.SAND).let { d ->
        val target = if (composed) d else FormDesign(d.name, d.story, DesignKind.LANDSCAPE, d.viewDistance, d.skin, d.parts, d.details, d.world, d.nature, d.life, d.declaredLegs, d.others, d.atX, d.atZ)
        FormEngine.build(target, seed, PaintLimits.FORM).world
    }
    private fun light(r: Float, g: Float, b: Float) = 0.299f * r + 0.587f * g + 0.114f * b
    private fun light(c: Int) = light((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f).toDouble()
    private fun srgb(v: Float) = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1 / 2.4f) - 0.055f

    private companion object {
        val SEEDS = 0L..9L
    }
}
