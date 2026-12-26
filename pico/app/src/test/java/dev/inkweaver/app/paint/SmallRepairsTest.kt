package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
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
    private fun drawn(item: WorldItem, sea: Boolean = false): List<Float> {
        val out = Batches()
        val palette = MoodPalette.of(Mood.DAWN, if (sea) Setting.UNDERWATER else null)
        val habitat = if (sea) WorldHabitat.SEA else WorldHabitat.LAND
        Placer(Placed(item, 0, 0f), Painter(palette), palette, out, composed = true)
            .add(WorldKit.build(item.kind, 0, 0, habitat = habitat))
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
            val (stood, sat) = WorldLayout.stand(listOf(host, bird), land, mapOf(1 to 0))
            assertEquals("seed $seed: a bird on a ${roof.first} at $x $z", drawn(stood).max() - drawn(host).max(), sat.y - bird.y, 0.02f)
            if (abs(stood.y) > 0.3f) moved++
            val ground = (0 until 8).minOf { land.height(x + cos(it * PI.toFloat() / 4) * host.core * 0.5f, z + sin(it * PI.toFloat() / 4) * host.core * 0.5f) }
            assertTrue("seed $seed: the ${roof.first} at $x $z floats", drawn(stood).min() <= ground)

            // A table on the floor of a building and a qin on the table, with carriers first.
            val floor = 0.32f * scale
            val set = listOf(
                WorldItem(WorldKind.PAVILION, x, 0f, z, 0f, scale, 1),
                WorldItem(WorldKind.LOW_TABLE, x + 0.2f, floor, z, 0f, scale, 1),
                WorldItem(WorldKind.GUQIN, x + 0.25f, floor + 0.44f * scale, z, 0f, scale, 1),
            )
            val after = WorldLayout.stand(set, land, mapOf(1 to 0, 2 to 1))
            fun y(list: List<WorldItem>, kind: WorldKind) = list.first { it.kind == kind }.y
            for (kind in listOf(WorldKind.LOW_TABLE, WorldKind.GUQIN)) assertEquals(
                "seed $seed: $kind in a pavilion at $x $z",
                y(set, kind) - y(set, WorldKind.PAVILION), y(after, kind) - y(after, WorldKind.PAVILION), 1e-3f,
            )
            // Away from any building, the qin stays on its table.
            val table = WorldItem(WorldKind.LOW_TABLE, x, 0f, z, 0f, scale, 2)
            val qin = WorldItem(WorldKind.GUQIN, x + 0.3f, 0.44f * scale, z + 0.2f, 0f, scale, 2)
            val (low, lies) = WorldLayout.stand(listOf(table, qin), land, mapOf(1 to 0))
            assertEquals("seed $seed: a qin on its table at $x $z", qin.y, lies.y - low.y, 1e-3f)
        }
        assertTrue("seed $seed: only $moved of the places were on a slope", moved > 30)
    }

    @Test
    fun nothingStandsInTheAirOnRandomSlopes() {
        val seed = System.nanoTime()
        val random = Random(seed)
        fun range(from: Float, to: Float) = from + (to - from) * random.nextFloat()
        val floats = setOf(
            WorldKind.CLOUD, WorldKind.CRANE, WorldKind.BUTTERFLY, WorldKind.DRAGONFLY, WorldKind.BOAT, WorldKind.LOTUS,
            WorldKind.LANTERN, WorldKind.BUBBLES, WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI, WorldKind.JELLYFISH,
        )
        val dryGrounds = listOf(dev.inkweaver.app.form.Ground.GRASS, dev.inkweaver.app.form.Ground.SAND, dev.inkweaver.app.form.Ground.SNOW)
        var slopedBuildings = 0
        var slopedSetPieces = 0

        // 1. Random worlds with placed buildings (every terraced kind, near and far) on random sloped land.
        repeat(40) {
            val groundKind = dryGrounds.random(random)
            val way = Composition.entries.random(random)
            val wSeed = random.nextLong(1_000_000)
            val building = WorldLayout.TERRACED.random(random)
            val dist = range(11f, 38f)
            val angle = range(0f, 2f * PI.toFloat())
            val bx = cos(angle) * dist
            val bz = sin(angle) * dist
            val bs = range(0.75f, 1.5f)
            val plan = dev.inkweaver.app.form.WorldPlan(
                dev.inkweaver.app.form.Mood.entries.random(random), groundKind, dev.inkweaver.app.form.Ridge.HILLS,
                dev.inkweaver.app.form.SkyLight.SUN, emptyList(),
                listOf(dev.inkweaver.app.form.Placement(building, bx, bz, bs)),
                space = way,
            )
            val design = dev.inkweaver.app.form.FormDesign(
                "slope", "", dev.inkweaver.app.form.DesignKind.OBJECT, null,
                dev.inkweaver.app.form.Skin(dev.inkweaver.app.form.SkinPattern.NONE, 0xefe4cf, 0x2a2220, 0f),
                listOf(dev.inkweaver.app.form.Ball(dev.inkweaver.app.form.P3(0f, 0.5f, 0f), dev.inkweaver.app.form.P3(0.4f, 0.4f, 0.4f), cut = false, blend = 0.1f, mirror = false)), emptyList(), plan,
            )
            val built = dev.inkweaver.app.form.FormEngine.build(design, wSeed, PaintLimits.FORM)
            val world = PaintedWorld.of(built, design.skin, wSeed)
            val numbers = dev.inkweaver.app.gate.Numbers()
            dev.inkweaver.app.gate.GateMeasures.world(dev.inkweaver.app.gate.GateBuild(design, built, lazyOf(world), 0f, 0f), numbers)
            assertEquals("seed $seed world $wSeed ($way $groundKind $building): gate inAir", 0f, numbers["inAir"] ?: -1f, 0f)
            for ((index, item) in world.worldItems.withIndex()) {
                if (item.kind in floats) continue
                val gCenter = world.land.height(item.x, item.z)
                val gFoot = minOf(gCenter, (0 until 8).minOf {
                    world.land.height(item.x + cos(it * PI.toFloat() / 4) * item.core * 0.5f, item.z + sin(it * PI.toFloat() / 4) * item.core * 0.5f)
                })
                val drawnLo = world.itemRanges[item]?.minOfOrNull { r ->
                    var lo = Float.POSITIVE_INFINITY
                    for (v in r.from until r.to) lo = minOf(lo, r.batch.positions[v * 3 + 1])
                    lo
                } ?: drawn(item).min()
                val carrier = world.worldCarriers[index]
                if (carrier == null) {
                    assertTrue(
                        "seed $seed world $wSeed ($way $groundKind): ${item.kind} at (${item.x}, ${item.y}, ${item.z}) floats: drawnLo=$drawnLo > gFoot=$gFoot",
                        drawnLo <= gFoot + 0.05f,
                    )
                } else {
                    val support = drawn(world.worldItems[carrier])
                    assertTrue("seed $seed world $wSeed: ${item.kind} misses its carrier", drawnLo in support.min() - 0.05f..support.max() + 0.15f)
                }
                if (item.kind in WorldLayout.TERRACED && abs(gCenter) > 0.2f) slopedBuildings++
            }
        }
        assertTrue("seed $seed: too few sloped buildings tested ($slopedBuildings)", slopedBuildings >= 15)

        // 2. Dry and sea set pieces on random slopes: props touch the ground or their declared carrier.
        repeat(60) {
            val groundKind = dryGrounds.random(random)
            val way = Composition.entries.random(random)
            val sea = it % 2 == 0
            val land = Land(way, Land.LEVEL, sea, random.nextLong(1_000_000))
            val plan = dev.inkweaver.app.form.WorldPlan(
                dev.inkweaver.app.form.Mood.DAWN, groundKind, dev.inkweaver.app.form.Ridge.HILLS,
                dev.inkweaver.app.form.SkyLight.SUN, emptyList(), emptyList(),
                setting = if (sea) dev.inkweaver.app.form.Setting.UNDERWATER else null,
            )
            val pieces = dev.inkweaver.app.form.SetPieces.of(plan)
            val sp = pieces[(it / 2) % pieces.size]
            val cx = range(-24f, 24f); val cz = range(-32f, 8f); val size = range(0.85f, 1.25f)
            val rot = range(0f, 2f * PI.toFloat()); val c = cos(rot); val s = sin(rot)
            val orig = sp.props.map { p ->
                WorldItem(p.kind, cx + (p.x * c + p.z * s) * size, p.y * size, cz + (p.z * c - p.x * s) * size, p.turn + rot, p.scale * size, piece = 1)
            }
            val carriers = sp.props.mapIndexedNotNull { i, prop -> prop.on?.let { i to it } }.toMap()
            val stood = WorldLayout.stand(orig, land, carriers)
            val spans = stood.map { item -> drawn(item, sea).let { it.min() to it.max() } }
            for (i in stood.indices) {
                val item = stood[i]
                if (item.kind in floats) continue
                val (bot, _) = spans[i]
                val g = land.height(item.x, item.z)
                val carrier = carriers[i]
                if (carrier == null) {
                    assertTrue("seed $seed: ${sp.name} raised prop ${item.kind} has no carrier", orig[i].y <= 0f)
                    assertTrue(
                        "seed $seed: ${sp.name} ground prop ${item.kind} floats at (${item.x},${item.z}): bot=$bot g=$g",
                        bot <= g + 0.05f,
                    )
                } else {
                    val host = stood[carrier]
                    val supported = host.kind !in floats &&
                        kotlin.math.hypot(item.x - host.x, item.z - host.z) < host.core &&
                        spans[carrier].first <= bot + 0.05f && bot <= spans[carrier].second + 0.15f
                    assertTrue("seed $seed: ${sp.name} raised prop ${item.kind} unsupported at (${item.x},${item.z})", supported)
                }
            }
            if (abs(land.height(cx, cz)) > 0.25f) slopedSetPieces++
        }
        assertTrue("seed $seed: too few sloped set pieces tested ($slopedSetPieces)", slopedSetPieces >= 20)
    }
}
