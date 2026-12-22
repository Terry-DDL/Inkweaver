package dev.inkweaver.app.content

import dev.inkweaver.app.form.FormEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class StrokeToFormAdapterTest {

    @Test
    fun singleDotInflatesCentredAboveGround() {
        val strokes = listOf(InkStroke(1L, listOf(PaperPoint(0.12f, -0.05f))))
        val formStrokes = StrokeToFormAdapter.toFormStrokes(strokes)
        assertEquals(1, formStrokes.size)
        assertEquals(2, formStrokes[0].size)

        val drawing = FormEngine.inflate(formStrokes)
        assertNotNull(drawing?.body)
        val b = drawing!!.body!!.bounds
        val centerX = (b.minX + b.maxX) * 0.5f
        assertTrue("Expected dot centred near x=0, got $centerX", abs(centerX) < 0.25f)
        assertTrue("Expected feet just above y=0, got minY=${b.minY}", b.minY in -0.2f..0.25f)
        assertTrue("Expected bounded width <= 4.65 m, got ${b.maxX - b.minX}", b.maxX - b.minX <= 4.65f)
        assertTrue("Expected bounded height <= 3.85 m, got ${b.maxY - b.minY}", b.maxY - b.minY <= 3.85f)
    }

    @Test
    fun singleHorizontalAndVerticalLinesInflateSafely() {
        val hLine = listOf(InkStroke(1L, listOf(PaperPoint(-0.3f, 0.0f), PaperPoint(0.3f, 0.0f))))
        val vLine = listOf(InkStroke(2L, listOf(PaperPoint(0.0f, -0.2f), PaperPoint(0.0f, 0.2f))))

        val hDraw = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(hLine))
        assertNotNull(hDraw?.body)
        val hb = hDraw!!.body!!.bounds
        assertTrue("Horizontal line width=${hb.maxX - hb.minX}", (hb.maxX - hb.minX) in 1.0f..4.65f)
        assertTrue("Horizontal line centred x=${(hb.minX + hb.maxX) * 0.5f}", abs((hb.minX + hb.maxX) * 0.5f) < 0.25f)

        val vDraw = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(vLine))
        assertNotNull(vDraw?.body)
        val vb = vDraw!!.body!!.bounds
        assertTrue("Vertical line height=${vb.maxY - vb.minY}", (vb.maxY - vb.minY) in 1.0f..3.85f)
        assertTrue("Vertical line foot minY=${vb.minY}", vb.minY in -0.2f..0.25f)
    }

    @Test
    fun veryWideDrawingClampsToWorldBounds() {
        val wide = listOf(
            InkStroke(
                1L,
                listOf(
                    PaperPoint(FreeInkState.PAPER_MIN_X, -0.01f),
                    PaperPoint(FreeInkState.PAPER_MAX_X, 0.01f),
                ),
            ),
        )
        val drawing = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(wide))
        assertNotNull(drawing?.body)
        val b = drawing!!.body!!.bounds
        assertTrue("Expected wide drawing width <= 4.65 m, got ${b.maxX - b.minX}", b.maxX - b.minX <= 4.65f)
        assertTrue("Expected wide drawing height <= 3.85 m, got ${b.maxY}", b.maxY <= 3.85f)
        assertTrue("Expected wide drawing centred near x=0, got ${(b.minX + b.maxX) * 0.5f}", abs((b.minX + b.maxX) * 0.5f) < 0.25f)
    }

    @Test
    fun veryTallDrawingClampsToWorldBounds() {
        val tall = listOf(
            InkStroke(
                1L,
                listOf(
                    PaperPoint(-0.01f, FreeInkState.PAPER_MIN_Y),
                    PaperPoint(0.01f, FreeInkState.PAPER_MAX_Y),
                ),
            ),
        )
        val drawing = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(tall))
        assertNotNull(drawing?.body)
        val b = drawing!!.body!!.bounds
        assertTrue("Expected tall drawing height <= 3.90 m, got ${b.maxY}", b.maxY <= 3.90f)
        assertTrue("Expected tall drawing width <= 4.65 m, got ${b.maxX - b.minX}", b.maxX - b.minX <= 4.65f)
        assertTrue("Expected tall drawing feet near y=0, got minY=${b.minY}", b.minY in -0.2f..0.2f)
    }

    @Test
    fun multiStrokeInvertsYUpToYDownProperly() {
        val topDot = InkStroke(1L, listOf(PaperPoint(0.0f, 0.20f)))
        val bottomDot = InkStroke(2L, listOf(PaperPoint(0.0f, -0.20f)))
        val formStrokes = StrokeToFormAdapter.toFormStrokes(listOf(topDot, bottomDot))
        assertTrue("Top paper point should have smaller sheet Y than bottom point", formStrokes[0][1] < formStrokes[1][1])

        val drawing = FormEngine.inflate(formStrokes)
        assertNotNull(drawing)
        val topWorldY = drawing!!.transform.y(formStrokes[0][1])
        val bottomWorldY = drawing.transform.y(formStrokes[1][1])
        assertTrue("Top paper point must stay higher in 3D world Y", topWorldY > bottomWorldY)
        assertEquals(0.06f, bottomWorldY, 1e-4f)
    }

    @Test
    fun emptyAndNonFiniteInputsAreHandledSafely() {
        assertTrue(StrokeToFormAdapter.toFormStrokes(emptyList()).isEmpty())
        assertNull(FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(emptyList())))

        val bad = listOf(
            InkStroke(1L, listOf(PaperPoint(Float.NaN, 0f), PaperPoint(0f, Float.POSITIVE_INFINITY))),
            InkStroke(2L, emptyList()),
        )
        assertTrue(StrokeToFormAdapter.toFormStrokes(bad).isEmpty())
        assertNull(FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(bad)))
    }
}
