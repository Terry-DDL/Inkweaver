package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryOnSheetTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.int
    private val rng = Random(seed)

    private fun FreeInkState.draw(strokes: Int) {
        repeat(strokes) {
            val x = 0.2f + rng.nextFloat() * 0.5f
            val y = 0.15f + rng.nextFloat() * 0.25f
            beginStroke(PaperPoint(x, y))
            for (i in 1..6) appendStrokePoint(PaperPoint(x + i * 0.02f, y + rng.nextFloat() * 0.05f))
            endStroke()
        }
    }

    private fun lines(): List<InkStroke> = List(9) { InkStroke(9000L + it, listOf(PaperPoint(0.1f, 0.1f), PaperPoint(0.2f, 0.1f))) }

    private fun written(): Pair<FreeInkState, StoryOnSheet> {
        val ink = FreeInkState().apply { draw(1 + rng.nextInt(5)) }
        val sheet = StoryOnSheet(ink)
        sheet.lay(lines(), ink.revision)
        return ink to sheet
    }

    @Test
    fun theStoryIsNeverPartOfTheDrawing() {
        val (ink, sheet) = written()
        assertEquals("seed $seed", 9, sheet.lines.size)
        val sent = StrokeToFormAdapter.toFormStrokes(ink.captureEntrySnapshot().strokes)
        assertEquals("seed $seed", ink.strokes.size, sent.size)
        assertTrue("seed $seed", ink.strokes.none { it.id >= 9000L })
    }

    @Test
    fun drawingOnTakesTheStoryAwayFirstAndForGood() {
        val (ink, sheet) = written()
        ink.beginStroke(PaperPoint(0.3f, 0.3f))
        assertTrue("seed $seed: gone at pen down", sheet.lines.isEmpty())
        ink.appendStrokePoint(PaperPoint(0.4f, 0.3f))
        ink.endStroke()
        ink.washLast()
        assertTrue("seed $seed", sheet.lines.isEmpty())
    }

    @Test
    fun aSmallFigureIsWrittenHalfAsWideAndWithoutKnobs() {
        val w = 1008
        val h = 492
        val metrics = FreeInkCanvasMetrics(w.toFloat(), h.toFloat())
        val long = 0.06f + rng.nextFloat() * 0.04f
        val line = InkStroke(1L, List(9) { PaperPoint(-long + it * long / 4f, 0f) }, List(9) { 0.2f }, List(9) { 0.7f })
        val being = listOf(InkStroke(2L, listOf(PaperPoint(-0.3f, 0.05f), PaperPoint(0.3f, 0.2f))))
        val fine = fineWhereSmall(listOf(line), being).single()
        fun thickness(stroke: InkStroke, share: Float): Int {
            val pixels = SumiInkEngine.renderStrokesToPixels(w, h, listOf(stroke), metrics)
            val from = metrics.paperToCanvas(stroke.points.first()).x
            val to = metrics.paperToCanvas(stroke.points.last()).x
            val x = (from + (to - from) * share).toInt()
            return (0 until h).count { y -> (pixels[y * w + x] ushr 24) > 100 }
        }
        val broad = thickness(line, 0.5f)
        val middle = thickness(fine, 0.5f)
        assertTrue("seed $seed: $middle of $broad", middle * 10 <= broad * 7 && middle > 0)
        for (end in listOf(0.03f, 0.97f)) assertTrue("seed $seed: end ${thickness(fine, end)} of $middle", thickness(fine, end) < middle)
    }

    @Test
    fun aVisitInWhichNoBeingCameAddsNothing() {
        val ink = FreeInkState().apply { draw(1 + rng.nextInt(5)) }
        assertTrue("seed $seed", VisitStory().ending(ink.strokes) == null)
    }

    @Test
    fun linesMadeForAnEarlierSheetAreNotLaid() {
        val (ink, sheet) = written()
        val before = ink.revision
        sheet.drop()
        ink.draw(1)
        sheet.lay(lines(), before)
        assertTrue("seed $seed", sheet.lines.isEmpty())
    }
}
