package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BuiltForm
import dev.inkweaver.app.form.FIXTURES
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Scatter
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintedWorldTest {
    private val preview = File("build/paint-preview")

    private fun built(name: String) = FormEngine.build(design(name), 7, PaintLimits.FORM)

    private fun check(label: String, w: PaintedWorld, limit: Int = 120_000) {
        for (b in w.batches + w.movers.map { it.batch }) checkBatch("$label ${b.texture} ${b.layer}", b)
        assertTrue("$label ${w.triangles} triangles", w.triangles <= limit)
        assertTrue("$label ${w.batchCount} batches", w.batchCount <= 24)
        assertEquals("$label ridges", 3, w.batches.count { it.layer == PaintLayer.RIDGES })
    }

    @Test
    fun everySceneBuildsWithinBudget() {
        val report = StringBuilder("Triangles and median times in a warm JVM on this computer. These are not headset times.\n")
        val scenes = FIXTURES.associateWith<String, () -> PaintedWorld> { name -> { PaintedWorld.of(built(name), design(name).skin, 7) } } +
            FIXTURES.associate { name -> "drawing-$name" to { PaintedWorld.of(FormEngine.inflate(strokes(name))!!, 7) } }
        repeat(4) { for (s in scenes.values) s() }
        for ((name, build) in scenes) {
            val times = ArrayList<Double>()
            var w = build()
            repeat(5) {
                val t = System.nanoTime()
                w = build()
                times.add((System.nanoTime() - t) / 1e6)
            }
            check(name, w)
            assertEquals("$name skin", if (name.startsWith("drawing") || name == "land") 0 else 1, w.batches.count { it.texture == PaintTexture.SKIN })
            val median = times.sorted()[2]
            assertTrue("$name took $median ms", median < 1500)
            report.append("%-19s %6d triangles, %2d batches, %2d moving copies, %.0f ms with the form engine\n".format(name, w.triangles, w.batchCount, w.movers.sumOf { it.items.size }, median))
            writePaintObj(File(preview, "$name.obj"), w.everything())
            writePaintObj(File(preview, "$name-ink.obj"), w.everything(), ink = true)
        }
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
            check("crowded", w)
            assertEquals(form.world.items.count { WorldKit.moves(it.kind) }, w.movers.sumOf { it.items.size })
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
        val rich = PaintedWorld.of(form, d.skin, 7, PaintLimits(400_000))
        val poor = PaintedWorld.of(form, d.skin, 7, PaintLimits(95_000))
        check("limited", poor, 95_000)
        assertTrue(rich.triangles > poor.triangles)
        fun kept(item: WorldItem) = around(poor, item).toFloat() / around(rich, item)
        assertTrue("near ${kept(rocks.first())}, far ${kept(rocks.last())}", kept(rocks.first()) >= kept(rocks.last()))
    }

    @Test
    fun aFullSizeSculptureStillFits() {
        val d = design("beast")
        check("default form limits", PaintedWorld.of(FormEngine.build(d, 7), d.skin, 7))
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

    /** All batches, with every copy of the moving items put in its place. */
    private fun PaintedWorld.everything() = batches + movers.flatMap { m -> m.items.map { m.batch.at(it) } }

    private fun PaintedBatch.at(p: WorldItem): PaintedBatch {
        val c = cos(p.yaw); val s = sin(p.yaw)
        val q = FloatArray(positions.size)
        for (i in q.indices step 3) {
            q[i] = (positions[i] * c + positions[i + 2] * s) * p.scale + p.x
            q[i + 1] = positions[i + 1] * p.scale + p.y
            q[i + 2] = (positions[i + 2] * c - positions[i] * s) * p.scale + p.z
        }
        return PaintedBatch(texture, layer, q, uvs, colors, inkColors, indices, transparent, twoSided)
    }
}
