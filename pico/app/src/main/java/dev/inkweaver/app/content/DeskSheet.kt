package dev.inkweaver.app.content

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** A red seal with a cut brush stroke instead of characters, [side] wide from [at]. */
internal fun DrawScope.drawRedSeal(at: Offset, side: Float) {
    drawRect(PaperSheetStyle.SealVermilion, at, Size(side, side))
    val paper: Color = PaperSheetStyle.PaperWarmFallback
    val u = side / 8
    fun cut(x: Float, y: Float, w: Float, h: Float) = drawRect(paper, at + Offset(u * x, u * y), Size(u * w, u * h))
    cut(1f, 1f, 6f, 0.7f)
    cut(3.6f, 1f, 0.8f, 6f)
    cut(1.6f, 3.2f, 0.7f, 3.8f)
    cut(5.7f, 3.2f, 0.7f, 3.8f)
    cut(1.6f, 6.3f, 4.8f, 0.7f)
}

/** The stamp's side as a share of the canvas's width. */
private const val STAMP_SHARE = 0.075f

/** What lies on the sheet beside the person's own lines: the story's strokes and their stamp. */
internal fun DrawScope.drawSheetAdditions(
    metrics: FreeInkCanvasMetrics,
    story: List<InkStroke>,
    stamp: PaperSpot?,
    stampScale: Float = 1f,
) {
    for (stroke in story) {
        if (stroke.points.size < 2) continue
        drawPath(
            buildSmoothStrokePath(stroke.points, metrics),
            PaperSheetStyle.InkPrimary.copy(alpha = 0.6f),
            style = Stroke(width = metrics.canvasWidth * 0.005f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    if (stamp != null) {
        val side = metrics.canvasWidth * STAMP_SHARE * stampScale
        // Whole on the canvas, also when the touch was at its edge.
        fun within(centre: Float, length: Float) = (centre - side / 2).coerceIn(0f, (length - side).coerceAtLeast(0f))
        drawRedSeal(Offset(within(stamp.u * metrics.canvasWidth, metrics.canvasWidth), within(stamp.v * metrics.canvasHeight, metrics.canvasHeight)), side)
    }
}

/** The first [share] of [strokes], drawn one after another, each in proportion to its number of points. */
internal fun storyReveal(strokes: List<InkStroke>, share: Float): List<InkStroke> {
    if (share >= 1f) return strokes
    var left = (strokes.sumOf { it.points.size } * share.coerceAtLeast(0f)).toInt()
    val shown = ArrayList<InkStroke>()
    for (stroke in strokes) {
        if (left <= 0) break
        shown += if (left >= stroke.points.size) stroke else stroke.copy(points = stroke.points.take(left))
        left -= stroke.points.size
    }
    return shown
}
