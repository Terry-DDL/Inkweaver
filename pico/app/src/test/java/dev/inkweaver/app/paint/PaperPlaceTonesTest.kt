package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ridge
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PaperPlaceTonesTest {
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
        val seed = Random.nextLong()
        val ranges = Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, seed, detail = 0.3f)
        val horizon = PaperPlaceTones.linear(PaperPlaceTones.HORIZON)
        assertTrue("triangles, seed=$seed", ranges.sumOf { it.triangles } in 1..10_000)
        for (batch in ranges) for (v in 0 until batch.positions.size / 3) {
            val c = FloatArray(3) { PaperPlaceTones.paleColor(batch.inkColors[v * 4 + it], horizon[it]) }
            // Never darker than a middle tone: what is drawn on the sheet stays the darkest thing in sight.
            assertTrue("dark vertex ${light(c)}, seed=$seed", light(c) > light(horizon) * 0.6f)
        }
    }
}
