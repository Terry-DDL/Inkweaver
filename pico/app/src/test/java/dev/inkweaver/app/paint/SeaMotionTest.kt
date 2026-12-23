package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.design
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeaMotionTest {
    private val column = WorldItem(WorldKind.BUBBLES, 6f, 0f, -9f, 0f, 1.3f)
    private val pearls = InstancePose.fromWorldItems(BubbleColumn.pearls(column))

    private fun paint(name: String) = design(name).let { PaintedWorld.of(FormEngine.build(it, 7, PaintLimits.FORM), it.skin, 7) }

    @Test
    fun bubblesRiseWithoutAVisibleJump() {
        for ((n, base) in pearls.withIndex()) {
            var last = BubbleColumn.climb(base, n, 0f); var restarts = 0
            for (i in 1..3000) {
                val now = BubbleColumn.climb(base, n, i * 0.02f)
                val moved = maxOf(abs(now.y - last.y), hypot(now.x - last.x, now.z - last.z))
                if (moved > 0.02f) {
                    restarts++
                    val size = maxOf(now.scale, last.scale) * BubbleColumn.PEARL
                    assertTrue("pearl $n of $size m is seen while it jumps", size < 0.0005f)
                } else assertTrue("pearl $n sinks", now.y > last.y)
                assertTrue("pearl $n changes size at once", abs(now.scale - last.scale) < 0.03f)
                last = now
            }
            assertTrue("pearl $n starts again $restarts times", restarts in 2..3)
        }
    }

    @Test
    fun aColumnStandsAsPaintedBeforeItMoves() {
        assertEquals(BubbleColumn.COUNT, pearls.size)
        assertTrue(pearls.zipWithNext().all { (a, b) -> a.y < b.y })
        for ((n, p) in pearls.withIndex()) BubbleColumn.climb(p, n, 0f).let { assertEquals(p.y, it.y, 1e-4f); assertTrue(hypot(it.x - p.x, it.z - p.z) < 0.1f) }
        for (p in pearls) assertTrue("close to its item", hypot(p.x - column.x, p.z - column.z) < WorldKind.BUBBLES.reach * column.scale)
    }

    @Test
    fun aSlantMovesOnlySidewaysAndByTheHeight() {
        for (share in listOf(-0.07f, -0.01f, 0f, 0.03f, 0.07f)) for ((x, y) in listOf(0f to 0f, 2f to 0f, -3f to 4f, 1f to 6f)) {
            val s = Slant.of(share)
            val ix = (x * cos(s.innerTurn) - y * sin(s.innerTurn)) * s.stretch; val iy = (x * sin(s.innerTurn) + y * cos(s.innerTurn)) / s.stretch
            assertEquals(x + share * y, ix * cos(s.outerTurn) - iy * sin(s.outerTurn), 1e-4f)
            assertEquals(y, ix * sin(s.outerTurn) + iy * cos(s.outerTurn), 1e-4f)
        }
    }

    @Test
    fun onlyWeedsAreInTheBatchesThatSway() {
        val w = design("carp").let { d ->
            val form = FormEngine.build(d, 7, PaintLimits.FORM)
            val weeds = form.world.items.filter { WorldKit.sways(it.kind) }
            PaintedWorld.of(form, d.skin, 7).also { w ->
                for (b in w.batches.filter { it.sways }) for (i in b.positions.indices step 3) {
                    assertTrue("something else sways", weeds.any { hypot(b.positions[i] - it.x, b.positions[i + 2] - it.z) <= it.reach + 0.1f })
                }
            }
        }
        assertTrue("no weeds", w.batches.any { it.sways && it.layer == PaintLayer.NEAR })
        assertFalse("the sculpture or a ridge sways", w.batches.any { it.sways && (it.layer == PaintLayer.SCULPTURE || it.layer == PaintLayer.RIDGES) })
    }

    @Test
    fun aFishFloatsAndAWreckRests() {
        assertTrue(subjectFloats(paint("carp"))); assertTrue(subjectFloats(paint("whale"))); assertFalse(subjectFloats(paint("wreck")))
    }

    @Test
    fun theSeabedMeltsIntoTheWater() {
        var last = 0f
        for (r in 0..120) WaterPictures.seaHazeAt(r.toFloat()).let { assertTrue("clearer at $r", it >= last && it - last < 0.06f); last = it }
        for (r in 0..12) assertEquals("another colour than the fine picture", GroundPainting.seaHaze(r.toFloat()), WaterPictures.seaHazeAt(r.toFloat()), 0.01f)
        assertEquals(1f, WaterPictures.seaHazeAt(WaterPictures.GONE), 0f)
    }

    @Test
    fun theNetOfLightRepeatsWithoutASeam() {
        val n = 128; val net = WaterPictures.netAlpha(n)
        fun step(a: Int, b: Int) = abs(net[a] - net[b])
        val inside = (0 until n).maxOf { y -> (1 until n).maxOf { x -> step(y * n + x, y * n + x - 1) } }
        for (i in 0 until n) { assertTrue("side at $i", step(i * n, i * n + n - 1) <= inside); assertTrue("top at $i", step(i, (n - 1) * n + i) <= inside) }
        assertTrue(net.all { it in 0f..1f } && net.average() in 0.03..0.35)
    }
}
