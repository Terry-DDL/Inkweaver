package dev.inkweaver.app.paint

import dev.inkweaver.app.cpuNanos
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.WorldPlan
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.overlaps
import dev.inkweaver.app.form.parsed
import dev.inkweaver.app.form.strokes
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** No direction is empty, and nothing that fills a world gets in the way of the subject, the viewer or the design. */
class FullWorldTest {
    private val answers = listOf("cat", "fish", "bird", "house", "flower", "land").associateWith { name ->
        parsed(checkNotNull(javaClass.getResource("/ai/answer-$name.json")).readText())
    }
    private val designs = Ground.entries.associate { "$it" to beastOn(it) } + ("SEA" to design("carp")) + answers

    private fun uncomposed(d: FormDesign) = FormDesign(
        d.name, d.story, DesignKind.LANDSCAPE, d.viewDistance, d.skin, d.parts, d.details,
        d.world, d.nature, d.life, d.declaredLegs, d.others, d.atX, d.atZ,
    )

    @Test
    fun everyDirectionHasSomethingNear() = designs.entries.parallelStream().forEach { (name, d) ->
        // IW-54/IW-61: composed worlds leave open space by design, so check the 360-degree gap rule on uncomposed worlds
        // and still check clear(first-view sightline) on every composed world.
        (0L..9L).toList().parallelStream().forEach { seed ->
            val w = paint(d, seed)
            // Beyond the rim of a summit there is nothing but the picture of the cloud.
            if (w.land.summit) return@forEach
            val still = w.batches.filter { it.layer != PaintLayer.RIDGES && it.layer != PaintLayer.SCULPTURE }
            clear("$name $seed", w, still)
            if (d.kind == DesignKind.LANDSCAPE) full("$name $seed", w) else full("$name uncomposed $seed", paint(uncomposed(d), seed))
        }
    }

    @Test
    fun aDrawingGetsAFullWorldToo() {
        val sheet = FormEngine.inflate(strokes("beast"))!!
        // IW-54/IW-61: drawings are composed with open space and a landmark, so verify nothing covers the subject from the first view.
        (Setting.entries + null).parallelStream().forEach { setting ->
            for (seed in 0L..9L) {
                val w = PaintedWorld.of(sheet, seed, setting = setting)
                val still = w.batches.filter { it.layer != PaintLayer.RIDGES && it.layer != PaintLayer.SCULPTURE }
                clear("drawing $setting $seed", w, still)
                assertTrue("drawing $setting $seed has items", w.worldItems.isNotEmpty())
            }
        }
    }

    /** Looks at the finished meshes, so a wrong height in the layout cannot hide a gap. */
    private fun full(label: String, w: PaintedWorld) {
        val seen = BooleanArray(360)
        fun look(x: Float, y: Float, z: Float) {
            // What floats high above the ground, such as a cloud, does not count.
            if (y in 0.5f..2.5f && hypot(x, z) in WorldLayout.RING_OUTER..WorldLayout.RING_OUTER + 7) seen[degree(atan2(x, -z))] = true
        }
        val still = w.batches.filter { it.layer != PaintLayer.RIDGES && it.layer != PaintLayer.SCULPTURE }
        for (b in still) for (i in b.positions.indices step 3) look(b.positions[i], b.positions[i + 1], b.positions[i + 2])
        w.eachPlant { _, x, y, z -> look(x, y, z) }
        var gap = 0; var widest = 0
        for (n in 0 until 720) { gap = if (seen[n % 360]) 0 else gap + 1; widest = maxOf(widest, gap) }
        assertTrue("$label is empty for $widest degrees", widest <= 25)
        clear(label, w, still)
    }

    private fun degree(a: Float) = ((a / (2 * PI) + 1) * 360).toInt() % 360

    /** From the first viewpoint, nothing that stands on the ground covers a part of the subject. */
    internal fun clear(label: String, w: PaintedWorld, still: List<PaintedBatch>) {
        val depth = HashMap<Pair<Int, Int>, Float>()
        fun cell(x: Float, y: Float, z: Float): Pair<Int, Int> = (atan2(x, 7 - z) * 100).roundToInt() to (atan2(y - 1.6f, hypot(x, 7 - z)) * 100).roundToInt()
        for (b in w.batches) if (b.layer == PaintLayer.SCULPTURE) for (i in b.positions.indices step 3) {
            depth.merge(cell(b.positions[i], b.positions[i + 1], b.positions[i + 2]), hypot(b.positions[i], 7 - b.positions[i + 2]), ::minOf)
        }
        for (b in still) for (i in b.positions.indices step 3) {
            val x = b.positions[i]; val y = b.positions[i + 1]; val z = b.positions[i + 2]
            if (z > 7) continue
            val at = depth[cell(x, y, z)] ?: continue
            if (hypot(x, 7 - z) < at) {
                val owner = w.worldItems.minByOrNull { hypot(it.x - x, it.z - z) }
                throw AssertionError("$label: something at $x $y $z (nearest=$owner, reach=${owner?.reach}, core=${owner?.core}) covers the subject")
            }
        }
    }

    @Test
    fun aTreeInFrontOfTheSubjectWouldBeNoticed() {
        val w = paint(beastOn(Ground.GRASS))
        val tree = PaintedWorld.item(WorldKind.PINE, 0, 0).map { it.at(WorldItem(WorldKind.PINE, 0f, 0f, 4f, 0f, 1f)) }
        clear("without", w, emptyList())
        assertThrows(AssertionError::class.java) { clear("with", w, tree) }
    }

    @Test
    fun everyGroundHasFiveDifferentSetPiecesAndAGuqin() {
        val cat = answers.getValue("cat")
        val grounds = Ground.entries.associate { g -> "$g" to WorldPlan(cat.world.mood, g, cat.world.ridge, cat.world.light, cat.world.scatter, cat.world.place) }
            .mapValues { FormDesign(cat.name, cat.story, cat.kind, null, cat.skin, cat.parts, cat.details, it.value) }
        // IW-54/IW-61: composed worlds omit stock Filler set pieces; keep the 5-set-piece check on the uncomposed path.
        for ((name, d) in grounds + answers + ("SEA" to design("carp"))) for (seed in 0L..9L) {
            val w = FormEngine.build(uncomposed(d), seed, PaintLimits.FORM).world
            // A summit holds only what fits on it.
            if (w.land.summit) continue
            val placed = w.items.drop(w.planned).filter { it.piece in 1..20 }.groupBy { it.piece }
            assertTrue("$name $seed has only ${placed.size}", placed.size >= 5)
            for (p in placed.values) assertTrue("$name $seed", p.size in 3..8)
        }
        for ((name, d) in designs) {
            val pieces = SetPieces.of(d.world)
            assertEquals(pieces.size, pieces.map { it.name }.toSet().size)
            if (name != "SEA" && d.world.setting != Setting.UNDERWATER) assertEquals("$name guqins", 1, pieces.sumOf { p -> p.props.count { it.kind == WorldKind.GUQIN } })
        }
    }

    @Test
    fun fillingNeverTouchesTheDesign() {
        designs.entries.flatMap { e -> (0L..9L).map { e to it } }.parallelStream().forEach { (entry, seed) ->
            val (name, d) = entry
            val w = FormEngine.build(d, seed, PaintLimits.FORM).world
            assertTrue(w.items.size <= PaintLimits.FORM.worldItems)
            val own = w.items.take(w.planned)
            for (i in w.items.drop(w.planned)) for (o in own) assertFalse("$name $seed $i on $o", overlaps(i, o))
        }
    }

    @Test
    fun theNearGroundIsPaintedQuicklyAndFadesOut() {
        designs.entries.parallelStream().forEach { (name, d) ->
            val w = paint(d)
            val start = cpuNanos(); val g = w.paintGround(); val ms = (cpuNanos() - start) / 1_000_000
            assertTrue("$name took $ms ms", ms < 1500)
            assertEquals(2048 * 2048, g.color.size); assertEquals(g.color.size, g.ink.size)
            val solid = w.ground != Ground.WATER && w.ground != Ground.CLOUD
            for (n in 0 until g.size) {
                for (edge in intArrayOf(n, (g.size - 1) * g.size + n, n * g.size, n * g.size + g.size - 1)) assertTrue("$name edge", g.color[edge] ushr 24 <= 2 && g.ink[edge] ushr 24 <= 2)
            }
            val middle = g.size / 2 * g.size + g.size / 2
            if (solid) assertEquals(name, 255, g.color[middle] ushr 24)
            assertTrue("$name is flat", (0 until g.size step 3).map { g.color[g.size / 3 * g.size + it] }.toSet().size > if (solid) 60 else 8)
        }
    }

    @Test
    fun theNearGroundIsTheSameForTheSameSeedAndCanBeCancelled() {
        val d = beastOn(Ground.GRASS)
        assertArrayEquals(paint(d, 3).paintGround().color, paint(d, 3).paintGround().color)
        assertFalse(paint(d, 3).paintGround().ink.contentEquals(paint(d, 4).paintGround().ink))
        val w = paint(d); var checks = 0
        w.paintGround { checks++; false }
        assertTrue("only $checks checks", checks > 100)
        for (stop in listOf(1, checks / 2, checks)) { var seen = 0; assertThrows(CancellationException::class.java) { w.paintGround { ++seen >= stop } }; assertEquals(stop, seen) }
    }
}
