package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallRepairsTest {
    private fun top(mesh: ItemMesh) = (mesh.pieces.map { it.mesh.positions } + mesh.foliage.map { it.positions })
        .maxOf { p -> (1 until p.size step 3).maxOf { p[it] } }

    /** Level 3 is the bare thing: nothing grows on it there. */
    @Test
    fun growthNeverMakesAThingMuchTaller() {
        val seed = System.nanoTime()
        val random = Random(seed)
        for (kind in listOf(WorldKind.ROCK, WorldKind.REEF_ARCH, WorldKind.COLUMN)) repeat(40) {
            val variant = random.nextInt(WorldKit.variants(kind))
            val s = random.nextLong(1_000_000)
            val habitat = if (kind == WorldKind.ROCK) WorldHabitat.SEA else WorldHabitat.entries.random(random)
            val bare = top(WorldKit.build(kind, variant, WorldKit.COARSEST, s, habitat))
            val most = maxOf(bare, kind.height * MOST_GROWTH)
            for (level in 0 until WorldKit.COARSEST) {
                val high = top(WorldKit.build(kind, variant, level, s, habitat))
                assertTrue("seed $seed: $kind $variant $s level $level is $high m high, most $most", high <= most * 1.08f)
            }
        }
    }

    /** The heights of the painted thing, as it is drawn on [land]. */
    private fun drawn(item: WorldItem, land: Land): List<Float> {
        val out = Batches()
        val palette = MoodPalette.DAWN
        Placer(Placed(item, 0, 0f), Painter(palette), palette, out, composed = true, land = land).add(WorldKit.build(item.kind, 0, 0))
        return out.build().flatMap { b -> (1 until b.positions.size step 3).map { b.positions[it] } }
    }

    @Test
    fun whatStandsOnAThingMovesWithItOnASlope() {
        val seed = System.nanoTime()
        val random = Random(seed)
        fun range(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        var moved = 0
        repeat(120) {
            val land = Land(Composition.entries.random(random), 9f, random.nextBoolean(), random.nextLong(1_000_000))
            val x = range(-24f, 24f); val z = range(-32f, 8f); val scale = range(0.7f, 1.4f)
            // A bird on a roof or a lantern, at a height that belongs to what carries it.
            val roof = listOf(WorldKind.HUT to 2.44f, WorldKind.GATE to 3.2f, WorldKind.STONE_LANTERN to 1.76f).random(random)
            val host = WorldItem(roof.first, x, 0f, z, range(0f, 6f), scale)
            val bird = WorldItem(WorldKind.SONGBIRD, x, roof.second * scale, z, 0f, 1.2f)
            val (stood, sat) = WorldLayout.standAll(listOf(host, bird), land)
            assertEquals("seed $seed: a bird on a ${roof.first} at $x $z", drawn(stood, land).max() - drawn(host, Land.FLAT).max(), sat.y - bird.y, 0.02f)
            if (abs(stood.y) > 0.3f) moved++
            val ground = (0 until 8).minOf { land.height(x + cos(it * PI.toFloat() / 4) * host.core * 0.5f, z + sin(it * PI.toFloat() / 4) * host.core * 0.5f) }
            assertTrue("seed $seed: the ${roof.first} at $x $z floats", drawn(stood, land).min() <= ground)

            // A table on the floor of a building and a qin on the table, listed in any order.
            val floor = 0.32f * scale
            val set = listOf(
                WorldItem(WorldKind.PAVILION, x, 0f, z, 0f, scale, 1),
                WorldItem(WorldKind.LOW_TABLE, x + 0.2f, floor, z, 0f, scale, 1),
                WorldItem(WorldKind.GUQIN, x + 0.25f, floor + 0.44f * scale, z, 0f, scale, 1),
            ).shuffled(random)
            val after = WorldLayout.standAll(set, land)
            fun y(list: List<WorldItem>, kind: WorldKind) = list.first { it.kind == kind }.y
            for (kind in listOf(WorldKind.LOW_TABLE, WorldKind.GUQIN)) assertEquals(
                "seed $seed: $kind in a pavilion at $x $z",
                y(set, kind) - y(set, WorldKind.PAVILION), y(after, kind) - y(after, WorldKind.PAVILION), 1e-3f,
            )
            // Away from any building, the qin stays on its table.
            val table = WorldItem(WorldKind.LOW_TABLE, x, 0f, z, 0f, scale, 2)
            val qin = WorldItem(WorldKind.GUQIN, x + 0.3f, 0.44f * scale, z + 0.2f, 0f, scale, 2)
            val (low, lies) = WorldLayout.standAll(listOf(table, qin), land)
            assertEquals("seed $seed: a qin on its table at $x $z", qin.y, lies.y - low.y, 1e-3f)
        }
        assertTrue("seed $seed: only $moved of the places were on a slope", moved > 30)
    }
}
