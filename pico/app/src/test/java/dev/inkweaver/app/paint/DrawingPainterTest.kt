package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Mood
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DrawingPainterTest {
    @Test
    fun aCancelledBuildStopsBakingThePicture() {
        val loop = floatArrayOf(-0.5f, -0.5f, 0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, -0.5f, -0.5f)
        val drawing = FormEngine.inflate(listOf(loop))
        val body = drawing?.body
        assertNotNull(body)
        assertThrows(CancellationException::class.java) {
            DrawingPainter.paintBody(
                BatchBuffer(PaintTexture.SKIN, PaintLayer.SCULPTURE), drawing!!, body!!, MoodPalette.of(Mood.DAWN), 1L, cancel = { true },
            )
        }
    }
}
