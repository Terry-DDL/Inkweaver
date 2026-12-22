package dev.inkweaver.app.ai

import dev.inkweaver.app.form.FormEngine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureFrameTest {
    @Test
    fun thePictureUsesTheFramingOfTheFormEngine() {
        for (name in ANSWERED) {
            val strokes = drawing(name)
            val sheet = FormEngine.inflate(strokes)!!.transform
            val lines = PictureFrame.lines(strokes)!!
            assertEquals(strokes.size, lines.size)
            for ((stroke, line) in strokes.zip(lines)) for (i in stroke.indices step 2) {
                val x = line[i] / PictureFrame.PIXELS_PER_METRE + PictureFrame.LEFT
                val y = PictureFrame.TOP - line[i + 1] / PictureFrame.PIXELS_PER_METRE
                assertEquals("$name x", sheet.x(stroke[i]), x, 1e-3f)
                assertEquals("$name y", sheet.y(stroke[i + 1]), y, 1e-3f)
                assertTrue("$name leaves the picture", line[i] in 9f..PictureFrame.WIDTH - 9f && line[i + 1] in 9f..PictureFrame.HEIGHT - 9f)
            }
        }
    }

    /** Worked out by hand: 4.4 m wide around x = 0, and 6 cm above the ground. */
    @Test
    fun aWideLineSpansThePicture() {
        val line = PictureFrame.lines(listOf(floatArrayOf(100f, 50f, 500f, 50f)))!!.single()
        assertEquals(32f, line[0], 0.01f)
        assertEquals(736f, line[2], 0.01f)
        assertEquals(598.4f, line[1], 0.01f)
    }

    @Test
    fun unusablePointsAreLeftOut() {
        assertNull(PictureFrame.lines(emptyList()))
        assertNull(PictureFrame.lines(listOf(floatArrayOf(Float.NaN, 1f))))
        val lines = PictureFrame.lines(listOf(floatArrayOf(0f, 0f, Float.NaN, 5f, 100f, 0f), floatArrayOf(Float.NaN, 0f)))!!
        assertEquals(4, lines.single().size)
    }

    /** The model reads positions off the picture, so the prompt must name the same window. */
    @Test
    fun thePromptNamesTheSameWindow() {
        val prompt = File("../../tools/ai-bridge/prompt.md").readText()
        val right = PictureFrame.LEFT + PictureFrame.WIDTH / PictureFrame.PIXELS_PER_METRE
        val bottom = PictureFrame.TOP - PictureFrame.HEIGHT / PictureFrame.PIXELS_PER_METRE
        val window = "left edge is x = ${PictureFrame.LEFT}, its right edge x = %.1f, its bottom edge y = %.1f and its top edge y = ${PictureFrame.TOP}".format(right, bottom)
        assertTrue("expected: $window", window in prompt)
        assertTrue("${PictureFrame.PIXELS_PER_METRE.toInt()} pixels are one metre" in prompt)
    }
}
