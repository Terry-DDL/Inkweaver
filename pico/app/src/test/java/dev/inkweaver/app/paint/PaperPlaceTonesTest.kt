package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Ridge
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PaperPlaceTonesTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    /** The colour of the sheet, PaperSheetStyle.PaperWarmFallback. */
    private val sheet = 0xF0E6D2

    private fun light(rgb: FloatArray) = 0.21f * rgb[0] + 0.72f * rgb[1] + 0.07f * rgb[2]

    @Test
    fun theSheetIsBrighterThanAllRoundIt() {
        val paper = light(PaperPlaceTones.linear(sheet))
        for (tone in listOf(PaperPlaceTones.HORIZON, PaperPlaceTones.ZENITH, PaperPlaceTones.FLOOR)) {
            assertTrue("tone ${Integer.toHexString(tone)}", light(PaperPlaceTones.linear(tone)) < paper * 0.95f)
        }
    }

    @Test
    fun theRangesArePaleAndFew() {
        val seed = TestSeed.value
        val ranges = Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, seed, detail = 0.3f)
        val horizon = PaperPlaceTones.linear(PaperPlaceTones.HORIZON)
        assertTrue("triangles, seed=$seed", ranges.sumOf { it.triangles } in 1..10_000)
        for (batch in ranges) for (v in 0 until batch.positions.size / 3) {
            val c = FloatArray(3) { PaperPlaceTones.paleColor(batch.inkColors[v * 4 + it], horizon[it]) }
            // Never darker than a middle tone: what is drawn on the sheet stays the darkest thing in sight.
            assertTrue("dark vertex ${light(c)}, seed=$seed", light(c) > light(horizon) * 0.6f)
        }
    }

    @Test
    fun aDrawingWaitsAmongThePaperPlacesMountains() {
        val seed = TestSeed.value
        val dice = Random(seed)
        val line = List(12) { floatArrayOf(dice.nextFloat() - 0.5f, dice.nextFloat()) }
        val stroke = FloatArray(line.size * 2) { line[it / 2][it % 2] }
        val world = PaintedWorld.of(dev.inkweaver.app.form.FormEngine.inflate(listOf(stroke))!!, dice.nextLong(), setting = dev.inkweaver.app.form.Setting.LAND)
        val waiting = world.batches.filter { it.layer == PaintLayer.RIDGES && it.texture == PaintTexture.GRAIN }
        val paper = Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, PaperPlace.SEED, detail = 0.3f)
        assertTrue("seed=$seed", waiting.size >= paper.size)
        fun summit(b: PaintedBatch) = (0 until b.positions.size / 3).maxBy { b.positions[it * 3 + 1] }.let { v -> FloatArray(3) { b.positions[v * 3 + it] } }
        for ((n, range) in paper.withIndex()) {
            val want = summit(range)
            var there = 0f
            for (b in waiting) for (v in 0 until b.positions.size / 3) {
                if (kotlin.math.hypot(b.positions[v * 3] - want[0], b.positions[v * 3 + 2] - want[2]) < 4f) there = maxOf(there, b.positions[v * 3 + 1])
            }
            assertTrue("range $n: paper ${want[1]} m, waiting $there m, seed=$seed", there > 0.9f * want[1])
        }
    }
}
