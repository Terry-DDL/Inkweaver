package dev.inkweaver.app.ai

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.FormLimits

/**
 * The window on the drawing that the AI sees, in the world metres of the form engine, so that a design lands
 * exactly on the drawing. The prompt of the bridge names the same window: change both together.
 */
object PictureFrame {
    const val WIDTH = 768
    const val HEIGHT = 640
    const val PIXELS_PER_METRE = 160f
    const val LEFT = -2.4f
    const val TOP = 3.8f

    /** The transform does not depend on the limits, so the coarsest drawing gives it at little cost. */
    private val COARSE = FormLimits(inflatedTriangles = 1000, inflateStep = 0.2f)

    /**
     * @param strokes x, y pairs in sheet units with y down, exactly as [FormEngine.inflate] takes them.
     * @return the same strokes in pixels, or null when nothing usable is drawn.
     */
    fun lines(strokes: List<FloatArray>): List<FloatArray>? {
        val sheet = FormEngine.inflate(strokes, COARSE)?.transform ?: return null
        return strokes.map { s ->
            val points = (0 until s.size / 2).filter { s[it * 2].isFinite() && s[it * 2 + 1].isFinite() }
            FloatArray(points.size * 2) {
                val i = points[it / 2] * 2
                if (it % 2 == 0) (sheet.x(s[i]) - LEFT) * PIXELS_PER_METRE else (TOP - sheet.y(s[i + 1])) * PIXELS_PER_METRE
            }
        }.filter { it.isNotEmpty() }
    }
}
