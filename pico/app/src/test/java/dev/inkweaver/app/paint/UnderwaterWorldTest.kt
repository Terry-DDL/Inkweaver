package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SEA
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Settings
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.form.strokes
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UnderwaterWorldTest {
    private val preview = File("build/paint-preview/underwater")

    private fun paint(d: FormDesign, seed: Long = 7) = PaintedWorld.of(FormEngine.build(d, seed, PaintLimits.FORM), d.skin, seed)

    private fun moved(name: String, setting: Setting): FormDesign {
        val d = design(name)
        val w = d.world
        return Settings.enforce(
            FormDesign(d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts, d.details, WorldPlan(w.mood, w.ground, w.ridge, w.light, w.scatter, w.place, setting)),
        )
    }

    private fun check(label: String, w: PaintedWorld) {
        checkWorld(label, w)
        if (SkyPlan.isActive(w.ground)) {
            // The cloud world starts on a summit with foothill rocks and opens onto a flight corridor.
            // A drawn landscape is the subject itself and may stand there, with what answers it.
            val scenery = w.worldItems.any { it.drawnScenery }
            val drawn = w.itemRanges.filterKeys { it.drawnScenery || scenery && it.nearAnswer != null }.values.flatten().groupBy { it.batch }
            assertEquals("$label flight corridor must be open", 0, w.countMiddleIntruders(drawn))
            return
        }
        val nearPieces = w.worldItems.filter { it.nearAnswer != null }.map { it.piece }.toSet()
        // A drawn landscape is itself the subject and is brought within reach.
        val near = w.itemRanges.filterKeys { it.piece in nearPieces || it.drawnScenery }.values.flatten().groupBy { it.batch }
        for (b in w.everything { it.piece !in nearPieces }) if (b.layer != PaintLayer.SCULPTURE && b.layer != PaintLayer.RIDGES) for (i in b.positions.indices step 3) {
            if (near[b]?.any { i / 3 in it.from until it.to } == true) continue
            val r = hypot(b.positions[i], b.positions[i + 2])
            if (r > WorldLayout.RING_INNER && r < WorldLayout.RING_OUTER && b.positions[i + 1] > Meadow.ANKLE + 1e-5f) throw AssertionError("$label ${b.texture} is ${b.positions[i + 1]} m high in the ring at $r")
        }
    }

    @Test
    fun theSeaFixturesBuildWithinBudget() {
        val report = StringBuilder("Triangles and median times in a warm JVM on this computer. These are not headset times.\n")
        val scenes = SEA.associateWith<String, () -> PaintedWorld> { name -> { paint(design(name)) } } +
            ("drawing" to { PaintedWorld.of(FormEngine.inflate(strokes("fish"))!!, 7, setting = Setting.UNDERWATER) })
        repeat(4) { for (s in scenes.values) s() }
        for ((name, build) in scenes) {
            val times = List(5) { val t = System.nanoTime(); build(); (System.nanoTime() - t) / 1e6 }
            val w = build()
            check(name, w)
            val median = times.sorted()[2]
            assertTrue("$name took $median ms", median < 1500)
            report.append("%-8s %6d triangles, %2d batches, %2d moving copies, %.0f ms with the form engine\n".format(name, w.triangles, w.batchCount, w.movers.sumOf { it.items.size }, median))
            writePaintObj(File(preview, "$name.obj"), w.everything())
            writePaintObj(File(preview, "$name-ink.obj"), w.everything(), ink = true)
        }
        File(preview, "report.txt").writeText(report.toString())
        println(report)
    }

    @Test
    fun everySettingWorksForASculptureALandscapeAndADrawing() {
        val drawing = FormEngine.inflate(strokes("fish"))!!
        for (setting in Setting.entries) {
            for (name in listOf("beast", "land")) {
                val d = moved(name, setting)
                val form = FormEngine.build(d, 7, PaintLimits.FORM)
                val w = PaintedWorld.of(form, d.skin, 7)
                check("$name $setting", w)
                assertEquals(setting, w.setting)
                assertEquals("$name $setting", form.world.items.filter { WorldKit.moves(it.kind) }.sumOf { WorldKit.copies(it).size }, w.movers.sumOf { it.items.size })
                same("$name $setting", w, paint(d))
            }
            val w = PaintedWorld.of(drawing, 7, setting = setting)
            check("drawing $setting", w)
            assertEquals(setting, w.setting)
            same("drawing $setting", w, PaintedWorld.of(drawing, 7, setting = setting))
            val low = w.batches.filter { it.layer == PaintLayer.SCULPTURE && it.texture == PaintTexture.GRAIN }.minOf { b -> (1 until b.positions.size step 3).minOf { b.positions[it] } }
            if (setting == Setting.UNDERWATER || setting == Setting.AIR) assertTrue("drawing $setting hangs at $low", low >= 0.59f)
        }
    }

    private fun same(label: String, a: PaintedWorld, b: PaintedWorld) {
        val x = a.batches + a.movers.map { it.batch }
        val y = b.batches + b.movers.map { it.batch }
        assertEquals(label, x.size, y.size)
        for (i in x.indices) assertTrue(label, x[i].positions.contentEquals(y[i].positions) && x[i].colors.contentEquals(y[i].colors) && x[i].inkColors.contentEquals(y[i].inkColors) && x[i].indices.contentEquals(y[i].indices))
        assertEquals(label, a.movers.map { it.items }, b.movers.map { it.items })
    }

    @Test
    fun theFullestReefKeepsEveryItemAndTheBudget() {
        val all = WorldKind.entries.filter { it.marine || it == WorldKind.ROCK }.joinToString(",") { """{"k":"${it.name.lowercase()}","n":99}""" }
        // IW-54/IW-61: composed reefs intentionally place landmarks and calm groups (~70 items), while uncomposed reefs pack > 220.
        for ((label, kind, minItems) in listOf(Triple("fullest", "creature", 40), Triple("fullest uncomposed", "landscape", 220))) {
            val body = """{"kind":"$kind","parts":[{"k":"ball","c":[0,2,0],"s":[2,1,1]}],"world":{"setting":"underwater","scatter":[$all]}}"""
            val d = parsed(body)
            val form = FormEngine.build(d, 7, PaintLimits.FORM)
            val w = PaintedWorld.of(form, d.skin, 7)
            check(label, w)
            assertTrue("$label: ${form.world.items.size} items, ${form.world.dropped} dropped", form.world.items.size > minItems)
            for (item in form.world.items) if (!WorldKit.moves(item.kind)) assertTrue("$label ${item.kind} is missing", w.batches.any { b ->
                (b.layer == PaintLayer.NEAR || b.layer == PaintLayer.MIDDLE) && (b.positions.indices step 3).any { hypot(b.positions[it] - item.x, b.positions[it + 2] - item.z) < item.reach }
            })
        }
    }

    @Test
    fun theWaterHasColoursForEveryMood() {
        fun light(c: Int) = Painter.luma(Painter.rgb(c))
        for (mood in Mood.entries) {
            assertNull(MoodPalette.of(mood).water)
            for (setting in listOf(Setting.LAND, Setting.WATER, Setting.AIR)) assertEquals(MoodPalette.of(mood), MoodPalette.of(mood, setting))
            val p = MoodPalette.of(mood, Setting.UNDERWATER)
            for (w in listOf(p.water!!, p.inkWater!!)) assertTrue("$mood is lit from above", light(w.above) > light(w.level) && light(w.level) > light(w.below))
            assertEquals(p.water.level, p.paper)
            assertEquals(p.water.above, p.top)
            assertTrue(p.water.at(0f).contentEquals(Painter.rgb(p.paper)) && p.water.at(1f).contentEquals(Painter.rgb(p.top)))
        }
        assertTrue(light(MoodPalette.SEA_NOON.paper) > 2 * light(MoodPalette.SEA_NIGHT.paper))
        assertEquals(Ground.SAND, paint(design("whale")).ground)
    }

    @Test
    fun thingsSinkIntoTheWaterBehindThem() {
        val p = MoodPalette.SEA_NOON
        // A red wall far away, seen above, at and below eye level.
        val at = floatArrayOf(0f, 31.6f, -40f, 0f, 1.6f, -50f, 0f, -28.4f, -40f)
        val paint = Painter(p).paint(at, floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f), Pigment.Flat(0xc03020), floatArrayOf(0f, 1.6f, 0f))
        for ((n, up) in listOf(0.6f, 0f, -0.6f).withIndex()) {
            val water = p.water!!.at(up)
            for (k in 0..2) assertTrue("$n $k", abs(paint.color[n * 4 + k] - Painter.linear(water[k])) < 0.09f)
        }
    }

    @Test
    fun cancellingStopsAtOnce() {
        val d = design("carp")
        val form = FormEngine.build(d, 7, PaintLimits.FORM)
        var checks = 0
        PaintedWorld.of(form, d.skin, 7, cancel = { checks++; false })
        for (stop in listOf(1, checks / 2, checks - 1)) {
            var seen = 0
            assertThrows(CancellationException::class.java) { PaintedWorld.of(form, d.skin, 7, cancel = { ++seen >= stop }) }
            assertEquals(stop, seen)
        }
        assertThrows(CancellationException::class.java) { WorldLayout.of(d, 7, cancel = { true }) }
    }

    @Test
    fun writesTheKindsForThePreview() {
        for (kind in WorldKind.entries.filter { it.marine }) for (v in 0 until WorldKit.variants(kind)) for (ink in listOf(false, true)) {
            val file = File("build/paint-preview/kinds/${kind.name.lowercase()}-$v${if (ink) "-ink" else ""}.obj")
            writePaintObj(file, PaintedWorld.item(kind, v, 0, palette = MoodPalette.SEA_NOON), ink)
        }
    }
}
