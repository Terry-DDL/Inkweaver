package dev.inkweaver.app.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize

/** A small red seal with a cut brush stroke instead of characters, [side] wide from [at], on the story scroll. */
internal fun DrawScope.drawRedSeal(at: Offset, side: Float) {
    drawRect(PaperSheetStyle.SealVermilion, at, Size(side, side))
    val u = side / 8
    fun cut(x: Float, y: Float, w: Float, h: Float) = drawRect(PaperSheetStyle.PaperWarmFallback, at + Offset(u * x, u * y), Size(u * w, u * h))
    cut(1f, 1f, 6f, 0.7f)
    cut(3.6f, 1f, 0.8f, 6f)
    cut(1.6f, 3.2f, 0.7f, 3.8f)
    cut(5.7f, 3.2f, 0.7f, 3.8f)
    cut(1.6f, 6.3f, 4.8f, 0.7f)
}

/** A seal's mark, [side] wide from [at]: the first cut out of a red square, the second red lines in a ring. */
internal fun DrawScope.drawSealMark(kind: SealKind, at: Offset, side: Float) {
    val red = PaperSheetStyle.SealVermilion
    val centre = at + Offset(side / 2, side / 2)
    if (kind == SealKind.FIRST) {
        drawRect(red, at, Size(side, side))
    } else {
        drawCircle(red, side * 0.47f, centre, style = Stroke(side * 0.06f))
    }
    val ink = if (kind == SealKind.FIRST) PaperSheetStyle.PaperWarmFallback else red
    drawIntoCanvas { it.nativeCanvas.drawSign(kind.sign, centre.x, centre.y, side * if (kind == SealKind.FIRST) 0.8f else 0.64f, ink.toArgb()) }
}

/** The mark's side as a share of the canvas's width. */
private const val STAMP_SHARE = 0.075f

/**
 * The story's lines on the sheet. They are never among the strokes of [ink], and so never part of the drawing; as
 * soon as that changes they are gone.
 */
internal class StoryOnSheet(private val ink: FreeInkState) {
    private var laid by mutableStateOf(emptyList<InkStroke>())
    private var on by mutableIntStateOf(-1)

    val lines: List<InkStroke> get() = if (ink.revision == on) laid else emptyList()

    /** Takes [lines] made for the sheet as it was at [revision]. */
    fun lay(lines: List<InkStroke>, revision: Int) {
        if (ink.revision != revision) return
        laid = lines
        on = revision
    }

    fun drop() {
        laid = emptyList()
    }
}

/** What lies on the sheet beside the person's own lines: the story's ink and the seals' marks. */
internal fun DrawScope.drawSheetAdditions(
    metrics: FreeInkCanvasMetrics,
    story: ImageBitmap?,
    marks: List<SealMark>,
    stampScale: Float = 1f,
) {
    // The same ink as the person's own lines.
    if (story != null) {
        drawImage(story, dstSize = IntSize(metrics.canvasWidth.toInt().coerceAtLeast(1), metrics.canvasHeight.toInt().coerceAtLeast(1)))
    }
    for (mark in marks) {
        val side = metrics.canvasWidth * STAMP_SHARE * if (mark === marks.last()) stampScale else 1f
        // Whole on the canvas, also when its place is at the edge.
        fun within(centre: Float, length: Float) = (centre - side / 2).coerceIn(0f, (length - side).coerceAtLeast(0f))
        val at = Offset(within(mark.at.u * metrics.canvasWidth, metrics.canvasWidth), within(mark.at.v * metrics.canvasHeight, metrics.canvasHeight))
        drawSealMark(mark.kind, at, side)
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
