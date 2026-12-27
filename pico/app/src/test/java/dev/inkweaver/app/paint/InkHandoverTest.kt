package dev.inkweaver.app.paint

import dev.inkweaver.app.ai.ANSWERED
import dev.inkweaver.app.ai.drawing
import dev.inkweaver.app.ai.resource
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.parsed
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkHandoverTest {
    private val moments = (0..200).map { it / 200f }

    @Test
    fun theHandoverStartsWithTheOldWorldEndsWithTheNewOneAndNeverJumps() {
        for (layer in PaintLayer.entries) {
            assertEquals(1f, InkHandover.leaving(layer, 0f), 0f); assertEquals(0f, InkHandover.leaving(layer, 1f), 0f)
            assertEquals(0f, InkHandover.arriving(layer, 0f), 0f); assertEquals(1f, InkHandover.arriving(layer, 1f), 0f)
        }
        val curves: List<(Float) -> Float> = PaintLayer.entries.flatMap { l -> listOf<(Float) -> Float>({ InkHandover.leaving(l, it) }, { InkHandover.arriving(l, it) }) } +
            listOf(InkHandover::oldLines, InkHandover::newLines, InkHandover::loosened)
        for (c in curves) moments.zipWithNext { a, b -> assertTrue("jump at $a", abs(c(a) - c(b)) < 0.05f) }
    }

    @Test
    fun theSubjectNeverDisappears() {
        for (k in moments) assertTrue("empty at $k", maxOf(InkHandover.oldLines(k), InkHandover.newLines(k)) >= 0.5f)
    }

    @Test
    fun theHorizonIsNeverBare() {
        for (k in moments) assertTrue("bare at $k", maxOf(InkHandover.leaving(PaintLayer.RIDGES, k), InkHandover.arriving(PaintLayer.RIDGES, k)) >= 0.99f)
    }

    /** Both worlds are on the stage together, and the headset must hold every moment of it. */
    @Test
    fun noPairOfWorldsPassesTheLimitOfTheHeadset() {
        val own = ANSWERED.associateWith { PaintedWorld.of(FormEngine.inflate(drawing(it), PaintLimits.FORM)!!, 101L, setting = Setting.LAND) }
        val completed = ANSWERED.associateWith { name -> parsed(resource("answer-$name.json")).let { PaintedWorld.of(FormEngine.build(it, 101L, PaintLimits.FORM), it.skin, 101L) } }
        for ((from, old) in own + completed.mapKeys { "answer ${it.key}" }) for ((to, new) in completed) {
            val peak = moments.maxOf { k -> standing(old, InkHandover.oldLines(k)) { InkHandover.leaving(it, k) } + standing(new, InkHandover.newLines(k)) { InkHandover.arriving(it, k) } }
            assertTrue("$from to $to: $peak triangles", peak + BloomPeakTest.FLAT_TRIANGLES <= 350_000)
        }
    }

    /** The triangles that `MountedWorld` draws of one world in ink. */
    private fun standing(w: PaintedWorld, lines: Float, height: (PaintLayer) -> Float): Int {
        fun shown(layer: PaintLayer) = if (layer == PaintLayer.SCULPTURE) lines > 0.005f else height(layer) > InkHandover.GONE
        return (w.batches + listOfNotNull(w.shadows)).filter { shown(it.layer) }.sumOf { it.triangles } +
            w.fields.filter { shown(it.batch.layer) }.sumOf { it.triangles } + w.movers.filter { shown(it.batch.layer) }.sumOf { it.batch.triangles * it.items.size }
    }
}
