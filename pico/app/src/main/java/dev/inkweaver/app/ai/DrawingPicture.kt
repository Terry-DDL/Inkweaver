package dev.inkweaver.app.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.io.ByteArrayOutputStream

/** Draws the lines of [PictureFrame] in black on white, as a PNG. */
object DrawingPicture {
    private const val LINE_WIDTH = 9f

    fun png(lines: List<FloatArray>): ByteArray {
        val bitmap = Bitmap.createBitmap(PictureFrame.WIDTH, PictureFrame.HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeWidth = LINE_WIDTH
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            for (line in lines) {
                val path = Path()
                path.moveTo(line[0], line[1])
                // A single point still needs a segment, or it would leave no dot.
                if (line.size == 2) path.lineTo(line[0], line[1])
                for (i in 2 until line.size step 2) path.lineTo(line[i], line[i + 1])
                canvas.drawPath(path, pen)
            }
            return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }
}
