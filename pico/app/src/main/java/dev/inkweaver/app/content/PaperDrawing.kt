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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Single source of truth for Xuan paper sheet colours, deckle border, calligraphic stroke geometry,
 * and drawing functions. Both the live Compose panel ([FloatingFreeInkSheet]) and the 3D transition proxy
 * ([PaperProxyOverlay], via `CanvasDrawScope`) execute these exact same functions.
 */
internal object PaperSheetStyle {
    val PaperWarmFallback = Color(0xFFF0E6D2)
    val InkPrimary = Color(0xFF171412)
    val InkWashOuter = Color(0xFF2B241D)
    val InkMuted = Color(0xFF6B5F50)
    val PaperStone = Color(0xFFE3D5BC)
    val PaperStoneText = Color(0xFF393127)
    val SealVermilion = Color(0xFFB33626)
    val SealHighlight = Color(0xFFC84936)
    val WoodDark = Color(0xFF3A291E)
    val WoodEdge = Color(0xFF563E2D)
    val PaperEdgeBorder = Color(0xFFC6B398)
    val MarginHairline = Color(0x30584936)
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
    const val SEAL_FILL_ALPHA = 0.12f
    const val SEAL_STROKE_ALPHA = 0.78f
    const val SEAL_STROKE_WIDTH_PX = 1.9f

    /** How long a released ink stroke softly bleeds into the paper fibres before standing dry. */
    const val WET_SPREAD_NANOS = 500_000_000L
    const val WET_BLEED_BASE_WIDTH_PX = 22.0f
    const val WET_BLEED_MAX_GROW_PX = 16.0f
    const val WET_BLEED_ALPHA = 0.16f
    const val SINGLE_POINT_BLEED_RADIUS_PX = 25.0f
    const val SINGLE_POINT_CORE_RADIUS_PX = 13.5f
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

/** Subtle hand-torn deckle edge path around a rectangular Xuan sheet so it never reads as a sterile UI card. */
internal fun buildDecklePaperPath(w: Float, h: Float, inset: Float = 8f, amp: Float = 3.2f): Path {
    val stepsX = 34
    val stepsY = 22
    fun jit(t: Float, seed: Float): Float =
        (sin(t * 17f + seed) * 0.5f + cos(t * 31f - seed * 1.4f) * 0.35f + sin(t * 53f + seed * 0.7f) * 0.15f) * amp
    return Path().apply {
        moveTo(inset, inset + jit(0f, 1.1f))
        for (i in 1..stepsX) {
            val t = i.toFloat() / stepsX
            lineTo(inset + (w - 2f * inset) * t, inset + jit(t, 1.1f))
        }
        for (i in 1..stepsY) {
            val t = i.toFloat() / stepsY
            lineTo(w - inset + jit(t, 2.7f), inset + (h - 2f * inset) * t)
        }
        for (i in stepsX - 1 downTo 0) {
            val t = i.toFloat() / stepsX
            lineTo(inset + (w - 2f * inset) * t, h - inset + jit(t, 4.3f))
        }
        for (i in stepsY - 1 downTo 1) {
            val t = i.toFloat() / stepsY
            lineTo(inset + jit(t, 5.9f), inset + (h - 2f * inset) * t)
        }
        close()
    }
}

/** Draws the Xuan paper background, subtle wood scroll edge shadow, fibres, and deckle outline. */
internal fun DrawScope.drawPaperSheetBackground(
    xuanBrush: ShaderBrush,
    vignetteBrush: Brush,
    cornerRadiusPx: Float = 18f,
) {
    val w = size.width
    val h = size.height
    val deckle = buildDecklePaperPath(w, h, inset = 7f, amp = 2.6f)
    // Dark wood shadow rim behind the deckle paper edge.
    drawRect(color = PaperSheetStyle.WoodDark)
    drawRect(
        color = PaperSheetStyle.WoodEdge.copy(alpha = 0.55f),
        topLeft = Offset(3f, 3f),
        size = Size(w - 6f, h - 6f),
        style = Stroke(width = 2.5f),
    )
    // Soft cast shadow under the floating sheet edge.
    drawPath(deckle, color = Color(0x55120B06), style = Stroke(width = 14f))
    // Warm fibrous Xuan paper sheet body.
    drawPath(deckle, color = PaperSheetStyle.PaperWarmFallback)
    drawPath(deckle, brush = xuanBrush)
    drawPath(deckle, brush = vignetteBrush, alpha = 0.72f)
    // Delicate natural deckle border + subtle inner fibre lines.
    drawPath(deckle, color = PaperSheetStyle.PaperEdgeBorder, style = Stroke(width = 2.2f))
    drawRoundRect(
        color = Color(0x1E7B6850),
        topLeft = Offset(18f, 18f),
        size = Size(w - 36f, h - 36f),
        cornerRadius = CornerRadius(cornerRadiusPx * 0.5f, cornerRadiusPx * 0.5f),
        style = Stroke(width = 0.9f),
    )
}

/** Shared Compose `DrawScope` margin hairline and faint painter's chop. */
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

/** Pure-Kotlin per-sample half-width curve driven by drawing speed, pressure, full beginning, and tapered dry end. */
internal fun strokeHalfWidths(
    pointCount: Int,
    arcFracs: FloatArray,
    speeds: List<Float>,
    pressures: List<Float>,
): FloatArray {
    val out = FloatArray(pointCount)
    val hasSpeed = speeds.size == pointCount
    val hasPressure = pressures.size == pointCount
    for (i in 0 until pointCount) {
        val u = arcFracs[i]
        val spd = if (hasSpeed) speeds[i].coerceIn(0f, 1f) else (0.25f + 0.38f * u)
        val prs = if (hasPressure) pressures[i].coerceIn(0.15f, 1f) else 0.72f
        // Full loaded ink start (0..0.16), generous calligraphic body, expressive tapered dry tip (0.56..1.0).
        val headPool = if (u < 0.16f) 1.0f + 0.38f * (1f - u / 0.16f) else 1.0f
        val tailTaper = if (u > 0.56f) (1f - ((u - 0.56f) / 0.44f).pow(1.22f) * 0.76f) else 1.0f
        val speedScale = (1.42f - 0.90f * spd).coerceIn(0.46f, 1.46f)
        val pressScale = (0.58f + 0.76f * prs).coerceIn(0.55f, 1.38f)
        out[i] = (8.8f * headPool * tailTaper * speedScale * pressScale).coerceIn(2.0f, 18.5f)
    }
    return out
}

/** Wet spread progress `[0..1]` over the first `500 ms` after lifting the brush off the paper. */
internal fun wetSpreadFraction(releasedAtNanos: Long, nowNanos: Long): Float {
    if (releasedAtNanos <= 0L || nowNanos <= 0L) return 0f
    val raw = ((nowNanos - releasedAtNanos).toFloat() / PaperSheetStyle.WET_SPREAD_NANOS.toFloat()).coerceIn(0f, 1f)
    // Ease-out capillary soak: spreads fast at first, then stands still.
    return 1f - (1f - raw) * (1f - raw)
}

/** Shared Compose `DrawScope` calligraphic ink stroke renderer (speed/pressure width, crossing darken, feibai dry end, 0.5 s wet bleed). */
internal fun DrawScope.drawInkStroke(
    stroke: InkStroke,
    metrics: FreeInkCanvasMetrics,
    sumiBrush: ShaderBrush,
    highlightSelected: Boolean = false,
    selectedPointIndex: Int? = null,
    isDragging: Boolean = false,
    nowNanos: Long = 0L,
) {
    val pts = stroke.points
    if (pts.isEmpty()) return
    val spread = wetSpreadFraction(stroke.releasedAtNanos, nowNanos)
    val bleedGrow = spread * PaperSheetStyle.WET_BLEED_MAX_GROW_PX
    val bleedAlpha = PaperSheetStyle.WET_BLEED_ALPHA * (0.78f + 0.32f * sin(spread * PI.toFloat()))
    if (pts.size == 1) {
        val center = metrics.paperToCanvas(pts[0])
        if (highlightSelected) drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = if (isDragging) 0.28f else 0.18f), 28f, center)
        drawCircle(PaperSheetStyle.InkWashOuter.copy(alpha = bleedAlpha), PaperSheetStyle.SINGLE_POINT_BLEED_RADIUS_PX + bleedGrow * 0.7f, center)
        drawCircle(brush = sumiBrush, radius = PaperSheetStyle.SINGLE_POINT_CORE_RADIUS_PX, center = center, alpha = 0.88f)
        drawCircle(PaperSheetStyle.InkPrimary.copy(alpha = 0.60f), 7.6f, center)
        if (highlightSelected) drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = 0.88f), if (isDragging) 20f else 17f, center, style = Stroke(2.8f))
        return
    }
    val canvasPts = pts.map { metrics.paperToCanvas(it) }
    val path = buildSmoothStrokePath(pts, metrics)
    if (highlightSelected) {
        drawPath(path, PaperSheetStyle.SealVermilion.copy(alpha = if (isDragging) 0.24f else 0.16f), style = Stroke(28f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    // Soft capillary wet-edge wash spreading for 0.5 s into Xuan fibres, then resting dry.
    drawPath(
        path,
        PaperSheetStyle.InkWashOuter.copy(alpha = bleedAlpha),
        style = Stroke(PaperSheetStyle.WET_BLEED_BASE_WIDTH_PX + bleedGrow, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    // Variable-width ribbon at translucent alpha so intersecting strokes darken clearly to deep carbon sumi.
    val ribbonPath = buildCalligraphicRibbonPath(canvasPts, stroke.speeds, stroke.pressures)
    if (ribbonPath != null) {
        drawPath(ribbonPath, brush = sumiBrush, alpha = 0.72f)
        // Rich inner core pools along the brush spine without flattening crossing contrast.
        drawPath(path, PaperSheetStyle.InkPrimary.copy(alpha = 0.48f), style = Stroke(4.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Soft rounded loaded start cap matches the ribbon edge cleanly (no square corner notch).
        val headR = strokeHeadRadius(stroke.speeds, stroke.pressures) * 0.96f
        drawCircle(brush = sumiBrush, radius = headR, center = canvasPts.first(), alpha = 0.78f)
        drawCircle(PaperSheetStyle.InkPrimary.copy(alpha = 0.42f), headR * 0.52f, canvasPts.first())
    } else {
        drawPath(path, brush = sumiBrush, style = Stroke(12.0f, cap = StrokeCap.Round, join = StrokeJoin.Round), alpha = 0.80f)
    }
    // Distinct dry feibai hair-bristle traces along the lifted tail and fast middle runs.
    val avgSpeed = if (stroke.speeds.isNotEmpty()) stroke.speeds.average().toFloat() else 0.35f
    val tailFrac = if (avgSpeed > 0.52f) 0.28f else 0.50f
    val tailStart = (canvasPts.size * tailFrac).toInt().coerceAtMost((canvasPts.lastIndex - 1).coerceAtLeast(0))
    val tailPts = canvasPts.subList(tailStart, canvasPts.size)
    if (tailPts.size >= 2) {
        val bristles = listOf(
            Triple(6.6f, 2.2f, 0.52f),
            Triple(-6.0f, 2.0f, 0.46f),
            Triple(3.4f, 1.8f, 0.48f),
            Triple(-3.1f, 1.6f, 0.42f),
            Triple(9.4f, 1.3f, 0.30f),
        )
        for ((idx, spec) in bristles.withIndex()) {
            val (offsetPx, w, al) = spec
            buildBrokenBristlePath(tailPts, offsetPx, skipSeed = idx)?.let {
                drawPath(it, brush = sumiBrush, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round), alpha = al)
            }
        }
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

private fun buildCalligraphicRibbonPath(
    points: List<Offset>,
    speeds: List<Float>,
    pressures: List<Float>,
): Path? {
    val n = points.size
    if (n < 2) return null
    val arcLens = FloatArray(n)
    var totalLen = 0f
    for (i in 1 until n) {
        totalLen += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        arcLens[i] = totalLen
    }
    if (totalLen < 1.5f) return null
    val arcFracs = FloatArray(n) { arcLens[it] / totalLen }
    val halfWidths = strokeHalfWidths(n, arcFracs, speeds, pressures)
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
        val hw = halfWidths[i]
        leftEdge.add(Offset(curr.x + nx * hw, curr.y + ny * hw))
        rightEdge.add(Offset(curr.x - nx * hw, curr.y - ny * hw))
    }
    return Path().apply {
        moveTo(leftEdge[0].x, leftEdge[0].y)
        for (i in 1 until n) lineTo(leftEdge[i].x, leftEdge[i].y)
        for (i in n - 1 downTo 0) lineTo(rightEdge[i].x, rightEdge[i].y)
        close()
    }
}

private fun strokeHeadRadius(speeds: List<Float>, pressures: List<Float>): Float {
    val s0 = speeds.firstOrNull()?.coerceIn(0f, 1f) ?: 0.2f
    val p0 = pressures.firstOrNull()?.coerceIn(0.2f, 1f) ?: 0.75f
    return (8.8f * (1.28f - 0.42f * s0) * (0.72f + 0.44f * p0)).coerceIn(6.0f, 15.5f)
}

private fun buildBrokenBristlePath(points: List<Offset>, offsetPx: Float, skipSeed: Int): Path? {
    if (points.size < 2) return null
    val path = Path()
    var lastNx = 0f; var lastNy = -1f
    var penDown = false
    for (i in points.indices) {
        val prev = points[(i - 1).coerceAtLeast(0)]
        val curr = points[i]
        val next = points[(i + 1).coerceAtMost(points.lastIndex)]
        val tx = next.x - prev.x; val ty = next.y - prev.y
        val tLen = sqrt(tx * tx + ty * ty)
        val nx = if (tLen > 1e-4f) (-ty / tLen).also { lastNx = it } else lastNx
        val ny = if (tLen > 1e-4f) (tx / tLen).also { lastNy = it } else lastNy
        val u = i.toFloat() / points.lastIndex.coerceAtLeast(1)
        // Fan slightly wider near the lifted tail and leave crisp dry paper skips between bristle touches.
        val fan = 0.65f + 0.75f * u
        val px = curr.x + nx * (offsetPx * fan)
        val py = curr.y + ny * (offsetPx * fan)
        val drySkip = u > 0.35f && (((i + skipSeed * 3) % 7 == 0) || (u > 0.72f && (i + skipSeed * 2) % 4 == 0))
        if (drySkip) {
            penDown = false
        } else if (!penDown) {
            path.moveTo(px, py)
            penDown = true
        } else {
            path.lineTo(px, py)
        }
    }
    return path
}
