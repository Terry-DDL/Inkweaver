package dev.inkweaver.app.content

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Single source of truth for Xuan paper sheet colours, stroke geometry, and drawing functions.
 * Both the live Compose panel ([FloatingFreeInkSheet]) and the 3D transition proxy
 * ([PaperProxyOverlay], via `CanvasDrawScope`) execute these exact same functions.
 */
internal object PaperSheetStyle {
    val PaperWarmFallback = Color(0xFFEFE7D8)
    val InkPrimary = Color(0xFF1A1816)
    val InkWashOuter = Color(0xFF332C25)
    val InkMuted = Color(0xFF62594D)
    val PaperStone = Color(0xFFE1D5C1)
    val PaperStoneText = Color(0xFF3B352D)
    val SealVermilion = Color(0xFFB33928)
    val PaperEdgeBorder = Color(0xFFCCBEAA)
    val MarginHairline = Color(0x2E5E4F3D)
    val ControlsBorder = Color(0x3D5E4F3D)

    const val XUAN_SHADER_SCALE = 0.58f
    const val SUMI_SHADER_SCALE = 0.42f

    const val MARGIN_CORNER_RADIUS_PX = 8f
    const val MARGIN_STROKE_WIDTH_PX = 1.4f

    const val SEAL_WIDTH_PX = 18f
    const val SEAL_HEIGHT_PX = 24f
    const val SEAL_INSET_RIGHT_PX = 14f
    const val SEAL_INSET_BOTTOM_PX = 12f
    const val SEAL_CORNER_RADIUS_PX = 2.5f
    const val SEAL_FILL_ALPHA = 0.10f
    const val SEAL_STROKE_ALPHA = 0.78f
    const val SEAL_STROKE_WIDTH_PX = 1.9f

    const val WET_BLEED_WIDTH_PX = 12.5f
    const val WET_BLEED_ALPHA = 0.14f
    const val SINGLE_POINT_BLEED_RADIUS_PX = 10.5f
    const val SINGLE_POINT_CORE_RADIUS_PX = 5.4f

    const val SPREAD_WASH_RGB = 0x0024201C
}

/** Exact `FreeInkCanvas` bounds inside the `1080 × 680` panel for 1:1 proxy alignment. */
internal data class CanvasPanelBounds(
    val left: Float = 36f,
    val top: Float = 96f,
    val width: Float = 1008f,
    val height: Float = 492f,
)

/**
 * Isotropic coordinate mapping between paper metres (`x in [-0.50, 0.50]`, `y in [-0.26, 0.26]`,
 * +Y up) and canvas pixels (+Y down).
 */
internal data class FreeInkCanvasMetrics(
    val canvasWidth: Float,
    val canvasHeight: Float,
) {
    private val padX = 18f
    private val padY = 14f
    val pxPerMeter: Float = min(
        (canvasWidth - 2f * padX).coerceAtLeast(1f) / FreeInkState.PAPER_WIDTH,
        (canvasHeight - 2f * padY).coerceAtLeast(1f) / FreeInkState.PAPER_HEIGHT,
    )
    private val centerX = canvasWidth * 0.5f
    private val centerY = canvasHeight * 0.5f

    fun paperToCanvas(point: PaperPoint): Offset = Offset(
        x = centerX + point.x * pxPerMeter,
        y = centerY - point.y * pxPerMeter,
    )

    fun canvasToPaper(offset: Offset): PaperPoint = PaperPoint(
        x = (offset.x - centerX) / pxPerMeter,
        y = (centerY - offset.y) / pxPerMeter,
    )

    fun paperRectTopLeft(): Offset = paperToCanvas(
        PaperPoint(FreeInkState.PAPER_MIN_X, FreeInkState.PAPER_MAX_Y),
    )

    fun paperRectSize(): Size = Size(
        width = FreeInkState.PAPER_WIDTH * pxPerMeter,
        height = FreeInkState.PAPER_HEIGHT * pxPerMeter,
    )

    fun sealTopLeft(): Offset {
        val tl = paperRectTopLeft()
        val sz = paperRectSize()
        return Offset(
            x = tl.x + sz.width - PaperSheetStyle.SEAL_WIDTH_PX - PaperSheetStyle.SEAL_INSET_RIGHT_PX,
            y = tl.y + sz.height - PaperSheetStyle.SEAL_HEIGHT_PX - PaperSheetStyle.SEAL_INSET_BOTTOM_PX,
        )
    }
}

/** Shared empty-paper guard so Enter stays disabled until at least one stroke exists. */
internal fun canEnterWorld(strokes: List<InkStroke>): Boolean = strokes.isNotEmpty()

/** Draws the Xuan paper background, vignette, and outer border used by the 3D proxy snapshot. */
internal fun DrawScope.drawPaperSheetBackground(
    xuanBrush: ShaderBrush,
    vignetteBrush: Brush,
    cornerRadiusPx: Float = 20f,
) {
    drawRect(color = PaperSheetStyle.PaperWarmFallback)
    drawRect(brush = xuanBrush)
    drawRect(brush = vignetteBrush)
    drawRoundRect(
        color = PaperSheetStyle.PaperEdgeBorder,
        cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
        style = Stroke(width = 3f),
    )
}

/** Shared Compose `DrawScope` margin hairline and vermilion seal chop. */
internal fun DrawScope.drawMarginAndSeal(metrics: FreeInkCanvasMetrics) {
    val tl = metrics.paperRectTopLeft()
    val sz = metrics.paperRectSize()
    drawRoundRect(
        color = PaperSheetStyle.MarginHairline,
        topLeft = tl,
        size = sz,
        cornerRadius = CornerRadius(PaperSheetStyle.MARGIN_CORNER_RADIUS_PX, PaperSheetStyle.MARGIN_CORNER_RADIUS_PX),
        style = Stroke(width = PaperSheetStyle.MARGIN_STROKE_WIDTH_PX),
    )
    val sl = metrics.sealTopLeft()
    val sealSize = Size(PaperSheetStyle.SEAL_WIDTH_PX, PaperSheetStyle.SEAL_HEIGHT_PX)
    val sealCr = CornerRadius(PaperSheetStyle.SEAL_CORNER_RADIUS_PX, PaperSheetStyle.SEAL_CORNER_RADIUS_PX)
    drawRoundRect(PaperSheetStyle.SealVermilion.copy(alpha = PaperSheetStyle.SEAL_FILL_ALPHA), sl, sealSize, sealCr)
    drawRoundRect(
        PaperSheetStyle.SealVermilion.copy(alpha = PaperSheetStyle.SEAL_STROKE_ALPHA),
        sl, sealSize, sealCr,
        style = Stroke(width = PaperSheetStyle.SEAL_STROKE_WIDTH_PX),
    )
    drawLine(PaperSheetStyle.SealVermilion.copy(alpha = 0.72f), Offset(sl.x + 4.5f, sl.y + 7.5f), Offset(sl.x + PaperSheetStyle.SEAL_WIDTH_PX - 4.5f, sl.y + 7.5f), strokeWidth = 1.4f)
    drawLine(PaperSheetStyle.SealVermilion.copy(alpha = 0.72f), Offset(sl.x + PaperSheetStyle.SEAL_WIDTH_PX * 0.5f, sl.y + 7.5f), Offset(sl.x + PaperSheetStyle.SEAL_WIDTH_PX * 0.5f, sl.y + PaperSheetStyle.SEAL_HEIGHT_PX - 5.5f), strokeWidth = 1.4f)
    drawLine(PaperSheetStyle.SealVermilion.copy(alpha = 0.66f), Offset(sl.x + 5f, sl.y + 15.5f), Offset(sl.x + PaperSheetStyle.SEAL_WIDTH_PX - 5f, sl.y + 15.5f), strokeWidth = 1.3f)
}

/** Shared Compose `DrawScope` calligraphic ink stroke renderer (wet bleed, ribbon, bristle). */
internal fun DrawScope.drawInkStroke(
    stroke: InkStroke,
    metrics: FreeInkCanvasMetrics,
    sumiBrush: ShaderBrush,
    highlightSelected: Boolean = false,
    selectedPointIndex: Int? = null,
    isDragging: Boolean = false,
) {
    val pts = stroke.points
    if (pts.isEmpty()) return
    if (pts.size == 1) {
        val center = metrics.paperToCanvas(pts[0])
        if (highlightSelected) drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = if (isDragging) 0.28f else 0.18f), 18f, center)
        drawCircle(PaperSheetStyle.InkWashOuter.copy(alpha = PaperSheetStyle.WET_BLEED_ALPHA), PaperSheetStyle.SINGLE_POINT_BLEED_RADIUS_PX, center)
        drawCircle(brush = sumiBrush, radius = PaperSheetStyle.SINGLE_POINT_CORE_RADIUS_PX, center = center, alpha = 0.96f)
        drawCircle(PaperSheetStyle.InkPrimary.copy(alpha = 0.45f), 2.8f, center)
        if (highlightSelected) drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = 0.88f), if (isDragging) 14f else 12f, center, style = Stroke(2.8f))
        return
    }
    val canvasPts = pts.map { metrics.paperToCanvas(it) }
    val path = buildSmoothStrokePath(pts, metrics)
    if (highlightSelected) {
        drawPath(path, PaperSheetStyle.SealVermilion.copy(alpha = if (isDragging) 0.24f else 0.16f), style = Stroke(17f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    drawPath(path, PaperSheetStyle.InkWashOuter.copy(alpha = PaperSheetStyle.WET_BLEED_ALPHA), style = Stroke(PaperSheetStyle.WET_BLEED_WIDTH_PX, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val ribbonPath = buildCalligraphicRibbonPath(canvasPts)
    if (ribbonPath != null) {
        drawPath(ribbonPath, brush = sumiBrush, alpha = 0.94f)
        drawCircle(brush = sumiBrush, radius = 2.0f, center = canvasPts.first(), alpha = 0.90f)
        drawCircle(brush = sumiBrush, radius = 1.9f, center = canvasPts.last(), alpha = 0.90f)
    } else {
        drawPath(path, brush = sumiBrush, style = Stroke(5.8f, cap = StrokeCap.Round, join = StrokeJoin.Round), alpha = 0.94f)
    }
    buildOffsetBristlePath(canvasPts, 1.9f)?.let {
        drawPath(it, brush = sumiBrush, style = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round), alpha = 0.26f)
    }
    if (highlightSelected && selectedPointIndex != null) {
        val anchor = canvasPts[selectedPointIndex.coerceIn(0, pts.lastIndex)]
        drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = if (isDragging) 0.22f else 0.12f), if (isDragging) 24f else 20f, anchor)
        drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = 0.88f), if (isDragging) 11f else 9f, anchor, style = Stroke(2.8f))
        drawCircle(PaperSheetStyle.PaperWarmFallback, 3.5f, anchor)
    }
}

/** Shared smooth quadratic stroke path builder used by both `drawInkStroke` and the wait spread wash. */
internal fun buildSmoothStrokePath(points: List<PaperPoint>, metrics: FreeInkCanvasMetrics): Path =
    Path().apply {
        val first = metrics.paperToCanvas(points[0])
        moveTo(first.x, first.y)
        if (points.size == 2) {
            val second = metrics.paperToCanvas(points[1])
            lineTo(second.x, second.y)
            return@apply
        }
        for (i in 1 until points.size - 1) {
            val curr = metrics.paperToCanvas(points[i])
            val next = metrics.paperToCanvas(points[i + 1])
            quadraticTo(curr.x, curr.y, (curr.x + next.x) * 0.5f, (curr.y + next.y) * 0.5f)
        }
        val last = metrics.paperToCanvas(points.last())
        lineTo(last.x, last.y)
    }

private fun buildCalligraphicRibbonPath(points: List<Offset>): Path? {
    val n = points.size
    if (n < 2) return null
    val arcLens = FloatArray(n)
    var totalLen = 0f
    for (i in 1 until n) {
        totalLen += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        arcLens[i] = totalLen
    }
    if (totalLen < 1.5f) return null
    val leftEdge = ArrayList<Offset>(n)
    val rightEdge = ArrayList<Offset>(n)
    var lastNx = 0f; var lastNy = -1f
    for (i in 0 until n) {
        val prev = points[(i - 1).coerceAtLeast(0)]
        val curr = points[i]
        val next = points[(i + 1).coerceAtMost(n - 1)]
        val tx = next.x - prev.x; val ty = next.y - prev.y
        val tLen = sqrt(tx * tx + ty * ty)
        val nx = if (tLen > 1e-4f) (-ty / tLen).also { lastNx = it } else lastNx
        val ny = if (tLen > 1e-4f) (tx / tLen).also { lastNy = it } else lastNy
        val u = arcLens[i] / totalLen
        val taper = sin(PI * u).toFloat().coerceIn(0f, 1f).pow(0.55f)
        val cornerScale = if (i in 1 until n - 1) {
            val ax = curr.x - prev.x; val ay = curr.y - prev.y
            val bx = next.x - curr.x; val by = next.y - curr.y
            val al = sqrt(ax * ax + ay * ay); val bl = sqrt(bx * bx + by * by)
            if (al > 1e-4f && bl > 1e-4f) 0.68f + 0.32f * (((ax * bx + ay * by) / (al * bl)).coerceIn(-1f, 1f) + 1f) * 0.5f else 1f
        } else 0.72f
        val halfW = (1.8f + 3.0f * taper) * cornerScale
        leftEdge.add(Offset(curr.x + nx * halfW, curr.y + ny * halfW))
        rightEdge.add(Offset(curr.x - nx * halfW, curr.y - ny * halfW))
    }
    return Path().apply {
        moveTo(leftEdge[0].x, leftEdge[0].y)
        for (i in 1 until n) lineTo(leftEdge[i].x, leftEdge[i].y)
        for (i in n - 1 downTo 0) lineTo(rightEdge[i].x, rightEdge[i].y)
        close()
    }
}

private fun buildOffsetBristlePath(points: List<Offset>, offsetPx: Float): Path? {
    if (points.size < 2) return null
    val path = Path()
    var lastNx = 0f; var lastNy = -1f
    for (i in points.indices) {
        val prev = points[(i - 1).coerceAtLeast(0)]
        val curr = points[i]
        val next = points[(i + 1).coerceAtMost(points.lastIndex)]
        val tx = next.x - prev.x; val ty = next.y - prev.y
        val tLen = sqrt(tx * tx + ty * ty)
        val nx = if (tLen > 1e-4f) (-ty / tLen).also { lastNx = it } else lastNx
        val ny = if (tLen > 1e-4f) (tx / tLen).also { lastNy = it } else lastNy
        val px = curr.x + nx * offsetPx; val py = curr.y + ny * offsetPx
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    return path
}
