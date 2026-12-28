package dev.inkweaver.app.paint

import dev.inkweaver.app.cpuNanos
import java.util.stream.Collectors
import dev.inkweaver.app.form.BuiltForm
import dev.inkweaver.app.form.FIXTURES
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Placement
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintedWorldTest {
    private val preview = File("build/paint-preview")

    private fun built(name: String) = FormEngine.build(design(name), 7, PaintLimits.FORM)

    @Test
    fun drawnFishPointAlongTheirUnderwaterTravel() {
        val random = kotlin.random.Random(274)
        val kinds = listOf(WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI)
        repeat(8) { trial ->
            val base = design("land")
            val scale = 0.65f + random.nextFloat() * 0.3f
            val placements = kinds.mapIndexed { index, kind ->
                val radius = 12f + index * 3f + random.nextFloat()
                // A drawn heading can coincide with the yaw reserved for the visitor-side school.
                val angle = if (trial % 2 == 0) -WorldLayout.NEAR_SCHOOL_YAW.toDouble() else random.nextDouble() * 2 * Math.PI
                Placement(kind, (radius * kotlin.math.cos(angle)).toFloat(), (radius * kotlin.math.sin(angle)).toFloat(), scale)
            }
            val w = base.world
            val plan = WorldPlan(w.mood, w.ground, w.ridge, w.light, emptyList(), placements, Setting.UNDERWATER)
            val d = FormDesign(base.name, base.story, base.kind, base.viewDistance, base.skin, emptyList(), emptyList(), plan)
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            for (kind in kinds) {
                val mover = world.movers.single { it.kind == kind }
                val index = mover.items.indexOfFirst { it.scale == scale }
                assertTrue("$kind is painted", index >= 0)
                val poses = InstancePose.fromWorldItems(mover.items)
                val turn = MoverAnimator.schoolTurns(poses)[index]
                assertTrue("$kind circles the world", kotlin.math.abs(turn) > 0f)
                for (at in listOf(0f, 5f, 17f)) {
                    val a = MoverAnimator.computePose(kind, poses[index], index, at, turn)
                    val b = MoverAnimator.computePose(kind, poses[index], index, at + 0.1f, turn)
                    val dx = b.x - a.x
                    val dz = b.z - a.z
                    val forward = dx * kotlin.math.sin(a.yawRad) + dz * kotlin.math.cos(a.yawRad)
                    val distance = hypot(dx, dz)
                    assertTrue("$kind changes position at $at", distance > 0.005f)
                    assertTrue("$kind moves nose first at $at (forward $forward, travel $distance)", forward > 0.99f * distance)
                }
            }
        }
    }

    @Test
    fun drawnMoversAnimateAtTheirPlacementHeights() {
        val random = kotlin.random.Random(261)
        val habitats = listOf(
            Setting.LAND to listOf(WorldKind.CRANE, WorldKind.BUTTERFLY, WorldKind.DRAGONFLY, WorldKind.SONGBIRD),
            Setting.UNDERWATER to listOf(WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI, WorldKind.JELLYFISH),
        )
        for ((setting, kinds) in habitats) repeat(8) {
            val base = design("land")
            val w = base.world
            val placements = listOf(Placement(WorldKind.ROCK, 0f, -22f, 2f)) + kinds.mapIndexed { n, kind ->
                Placement(kind, (n - 1.5f) * 5f, -12f - random.nextFloat() * 8f, 0.65f + random.nextFloat() * 0.3f)
            }
            val plan = WorldPlan(w.mood, w.ground, w.ridge, w.light, emptyList(), placements, setting)
            val d = FormDesign(base.name, base.story, base.kind, base.viewDistance, base.skin, base.parts, base.details, plan)
            val seed = random.nextLong()
            val world = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)
            assertTrue(world.worldItems.any { it.kind == WorldKind.ROCK && it.drawnScenery })
            for (placement in placements.drop(1)) {
                val kind = placement.kind
                val mover = world.movers.single { it.kind == kind }
                val index = mover.items.indexOfFirst { it.nearAnswer == null && it.scale == placement.scale }
                assertTrue("drawn $kind is a mover with its requested scale", index >= 0)
                val basePose = InstancePose.fromWorldItems(mover.items)[index]
                val a = MoverAnimator.computePose(kind, basePose, index, 0f)
                val b = MoverAnimator.computePose(kind, basePose, index, 12f)
                assertTrue("drawn $kind moves", a != b)
                if (kind == WorldKind.SONGBIRD) {
                    val ground = world.layout.land.height(a.x, a.z)
                    assertEquals("the songbird sits on the ground", ground, a.y, 1e-5f)
                    assertEquals("the songbird stays seated", ground, b.y, 1e-5f)
                } else {
                    assertTrue("drawn $kind stays above the ground", minOf(a.y, b.y) > 0.25f)
                }
                assertTrue("drawn $kind keeps its height", kotlin.math.abs(a.y - b.y) < 1.1f)
            }
        }
    }

    @Test
    fun everySceneBuildsWithinBudget() {
        val report = StringBuilder("Triangles and median times in a warm JVM on this computer. These are not headset times.\n")
        val scenes = FIXTURES.associateWith<String, () -> PaintedWorld> { name -> { PaintedWorld.of(built(name), design(name).skin, 7) } } +
            FIXTURES.associate { name -> "drawing-$name" to { PaintedWorld.of(FormEngine.inflate(strokes(name))!!, 7) } }
        for (s in scenes.values) s()
        val lines = scenes.entries.toList().parallelStream().map { (name, build) ->
            val times = ArrayList<Double>()
            var w = build()
            repeat(3) {
                val t = cpuNanos()
                w = build()
                times.add((cpuNanos() - t) / 1e6)
            }
            checkWorld(name, w)
            assertEquals("$name skin", if (name == "land") 0 else 1, w.batches.count { it.texture == PaintTexture.SKIN })
            val median = times.sorted()[1]
            assertTrue("$name took $median ms", median < 1500)
            "%-19s %6d triangles, %2d batches, %2d moving copies, %.0f ms with the form engine\n".format(name, w.triangles, w.batchCount, w.movers.sumOf { it.items.size }, median)
        }.collect(Collectors.toList())
        lines.forEach { report.append(it) }
        preview.mkdirs()
        File(preview, "report.txt").writeText(report.toString())
        println(report)
    }

    @Test
    fun theSameSeedGivesTheSamePicture() {
        val form = built("land")
        val skin = design("land").skin
        val a = PaintedWorld.of(form, skin, 7).batches
        val b = PaintedWorld.of(form, skin, 7).batches
        assertEquals(a.size, b.size)
        for (i in a.indices) {
            assertTrue(a[i].positions.contentEquals(b[i].positions) && a[i].uvs.contentEquals(b[i].uvs) && a[i].indices.contentEquals(b[i].indices))
            assertTrue(a[i].colors.contentEquals(b[i].colors) && a[i].inkColors.contentEquals(b[i].inkColors))
        }
        val c = PaintedWorld.of(form, skin, 8).batches
        assertTrue("another seed differs", a.indices.any { !a[it].positions.contentEquals(c[it].positions) })
    }

    /** A world with as much as the format allows, around a full sculpture. */
    private fun crowded(kinds: List<Pair<WorldKind, Int>>): Pair<FormDesign, BuiltForm> {
        val d = design("beast")
        val w = d.world
        val full = FormDesign(
            d.name, d.story, d.kind, null, d.skin, d.parts, d.details,
            WorldPlan(w.mood, w.ground, w.ridge, w.light, kinds.map { Scatter(it.first, it.second) }, emptyList()),
        )
        return full to FormEngine.build(full, 7, PaintLimits.FORM)
    }

    @Test
    fun aCrowdedWorldKeepsEveryItemAndTheBudget() {
        val worlds = listOf(
            listOf(WorldKind.PAGODA to 22, WorldKind.PLUM to 22, WorldKind.MOUNTAIN to 22, WorldKind.HOUSE to 22, WorldKind.REED to 90, WorldKind.LOTUS to 90, WorldKind.CRANE to 22, WorldKind.LANTERN to 22, WorldKind.CLOUD to 22),
            WorldKind.entries.map { it to 22 },
        )
        for (kinds in worlds) {
            val (d, form) = crowded(kinds)
            val w = PaintedWorld.of(form, d.skin, 7)
            checkWorld("crowded", w)
            assertEquals(form.world.items.filter { WorldKit.moves(it.kind) }.sumOf { WorldKit.copies(it).size }, w.movers.sumOf { it.items.size })
            for (item in form.world.items) if (!WorldKit.moves(item.kind)) {
                assertTrue("${item.kind} is missing", w.batches.any { b ->
                    b.layer != PaintLayer.RIDGES && b.layer != PaintLayer.SCULPTURE &&
                        (b.positions.indices step 3).any { hypot(b.positions[it] - item.x, b.positions[it + 2] - item.z) < item.reach }
                })
            }
        }
    }

    @Test
    fun distantItemsLoseDetailFirst() {
        val (d, form) = crowded(listOf(WorldKind.ROCK to 22, WorldKind.PINE to 22, WorldKind.PLUM to 22))
        fun around(w: PaintedWorld, item: WorldItem) = w.batches.filter { it.texture == PaintTexture.GRAIN && it.layer != PaintLayer.RIDGES && it.layer != PaintLayer.SCULPTURE }
            .sumOf { b -> (b.positions.indices step 3).count { hypot(b.positions[it] - item.x, b.positions[it + 2] - item.z) < item.kind.core * item.scale * 0.5f } }
        val rocks = form.world.items.filter { it.kind == WorldKind.ROCK }.sortedBy { hypot(it.x, it.z) }
        val rich = PaintedWorld.of(form, d.skin, 7, PaintLimits(water = 400_000))
        val poor = PaintedWorld.of(form, d.skin, 7, PaintLimits(water = 150_000))
        checkWorld("limited", poor, 150_000)
        assertTrue(rich.triangles > poor.triangles)
        fun kept(item: WorldItem) = around(poor, item).toFloat() / around(rich, item)
        // The limit leaves the richer trees of today room for one step of detail.
        // Neighbours may overlap a single rock, so the nearest third stands against the farthest third.
        val third = rocks.size / 3
        val near = rocks.take(third).map(::kept).average()
        val far = rocks.takeLast(third).map(::kept).average()
        assertTrue("near $near, far $far", near >= far)
    }

    @Test
    fun aFullSizeSculptureStillFits() {
        val d = design("beast")
        checkWorld("default form limits", PaintedWorld.of(FormEngine.build(d, 7), d.skin, 7))
    }

    @Test
    fun cancellingStopsAtOnce() {
        val form = built("beast")
        val skin = design("beast").skin
        var checks = 0
        PaintedWorld.of(form, skin, 7, cancel = { checks++; false })
        assertTrue("only $checks checks", checks > 50)
        for (stop in listOf(1, checks / 2, checks - 1)) {
            var seen = 0
            assertThrows(CancellationException::class.java) { PaintedWorld.of(form, skin, 7, cancel = { ++seen >= stop }) }
            assertEquals(stop, seen)
        }
        val drawing = FormEngine.inflate(strokes("beast"))!!
        assertThrows(CancellationException::class.java) { PaintedWorld.of(drawing, 7, cancel = { true }) }
    }
}
