package dev.inkweaver.app.content

import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.ToggleButtonDefaults
import java.util.Locale
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "InkweaverFreeInk"

/** Cached 2D tiled paper and sumi pigment brushes decoded once from app resources. */
internal data class InkPaperBrushes(
    val xuanBrush: ShaderBrush,
    val sumiBrush: ShaderBrush,
    val vignetteBrush: Brush,
)

/**
 * Floating Xuan paper sheet with header (Draw/Edit), interactive canvas, and footer (Undo/Reset/Enter).
 * Visual constants come exclusively from [PaperSheetStyle] so the live panel and 3D proxy stay aligned.
 */
@Composable
internal fun FloatingFreeInkSheet(
    inkState: FreeInkState,
    brushes: InkPaperBrushes,
    onCanvasBounds: (CanvasPanelBounds) -> Unit,
    onEnter: () -> Unit,
) {
    val mode = inkState.mode
    val hasStrokes = canEnterWorld(inkState.strokes)
    val density = LocalDensity.current.density.coerceAtLeast(0.5f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(PaperSheetStyle.PaperWarmFallback)
            .drawBehind {
                drawRect(brush = brushes.xuanBrush)
                drawRect(brush = brushes.vignetteBrush)
                drawRoundRect(
                    color = PaperSheetStyle.PaperEdgeBorder,
                    cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
                    style = Stroke(width = 3.dp.toPx()),
                )
                val inset = 12.dp.toPx()
                drawRoundRect(
                    color = PaperSheetStyle.MarginHairline,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .padding(horizontal = 36.dp, vertical = 24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            SheetHeader(inkState = inkState, mode = mode)
            FreeInkCanvas(
                inkState = inkState,
                sumiBrush = brushes.sumiBrush,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 8.dp)
                    .onGloballyPositioned { coords ->
                        val p = coords.positionInRoot()
                        val s = coords.size
                        if (s.width > 0 && s.height > 0) {
                            onCanvasBounds(
                                CanvasPanelBounds(
                                    left = p.x / density,
                                    top = p.y / density,
                                    width = s.width.toFloat() / density,
                                    height = s.height.toFloat() / density,
                                ),
                            )
                        }
                    },
            )
            SheetFooter(inkState = inkState, hasStrokes = hasStrokes, onEnter = onEnter)
        }
    }
}

@Composable
private fun SheetHeader(inkState: FreeInkState, mode: InkToolMode) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = "Inkweaver", color = PaperSheetStyle.InkPrimary, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            Text(
                text = if (mode == InkToolMode.DRAW) "Draw on paper" else "Drag any stroke to move",
                color = PaperSheetStyle.InkMuted,
                fontSize = 16.sp,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            ToggleButton(
                checked = mode == InkToolMode.DRAW,
                onCheckedChange = { inkState.setMode(InkToolMode.DRAW); Log.i(TAG, "Mode switched to DRAW") },
                size = ToggleButtonDefaults.toggleButtonSize(width = 124.dp, height = 52.dp),
                colors = ToggleButtonDefaults.toggleButtonColors(
                    checkedContainerColor = PaperSheetStyle.InkPrimary,
                    checkedContentColor = PaperSheetStyle.PaperWarmFallback,
                    uncheckedContainerColor = PaperSheetStyle.PaperStone,
                    uncheckedContentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) { Text(text = "Draw", fontSize = 18.sp, fontWeight = FontWeight.Medium) }
            ToggleButton(
                checked = mode == InkToolMode.EDIT,
                onCheckedChange = { inkState.setMode(InkToolMode.EDIT); Log.i(TAG, "Mode switched to EDIT") },
                size = ToggleButtonDefaults.toggleButtonSize(width = 124.dp, height = 52.dp),
                colors = ToggleButtonDefaults.toggleButtonColors(
                    checkedContainerColor = PaperSheetStyle.SealVermilion,
                    checkedContentColor = PaperSheetStyle.PaperWarmFallback,
                    uncheckedContainerColor = PaperSheetStyle.PaperStone,
                    uncheckedContentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) { Text(text = "Edit", fontSize = 18.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
private fun SheetFooter(inkState: FreeInkState, hasStrokes: Boolean, onEnter: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = {
                    val undone = inkState.undo()
                    Log.i(TAG, "Undo invoked (changed=$undone, strokes=${inkState.strokes.size}, rev=${inkState.revision})")
                },
                enabled = inkState.canUndo,
                size = ButtonDefaults.buttonSize(width = 124.dp, height = 54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.PaperStone,
                    contentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) { Text(text = "Undo", fontSize = 19.sp, fontWeight = FontWeight.Medium) }
            Button(
                onClick = { inkState.reset(); Log.i(TAG, "Reset cleared canvas to blank paper") },
                enabled = hasStrokes,
                size = ButtonDefaults.buttonSize(width = 124.dp, height = 54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.PaperStone,
                    contentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) { Text(text = "Reset", fontSize = 19.sp, fontWeight = FontWeight.Medium) }
        }
        Button(
            onClick = onEnter,
            enabled = hasStrokes,
            size = ButtonDefaults.buttonSize(width = 168.dp, height = 54.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (hasStrokes) PaperSheetStyle.SealVermilion else PaperSheetStyle.PaperStone,
                contentColor = if (hasStrokes) PaperSheetStyle.PaperWarmFallback else PaperSheetStyle.InkMuted.copy(alpha = 0.65f),
            ),
        ) { Text(text = "Enter", fontSize = 19.sp, fontWeight = FontWeight.Medium) }
    }
}

@Composable
private fun FreeInkCanvas(
    inkState: FreeInkState,
    sumiBrush: ShaderBrush,
    modifier: Modifier = Modifier,
) {
    var latestMetrics by remember { mutableStateOf(FreeInkCanvasMetrics(960f, 480f)) }
    val currentMetrics by rememberUpdatedState(latestMetrics)

    Canvas(
        modifier = modifier.pointerInput(inkState) {
            handleFreeInkPointerInput(inkState = inkState, metricsProvider = { currentMetrics })
        },
    ) {
        val metrics = FreeInkCanvasMetrics(size.width, size.height)
        latestMetrics = metrics

        @Suppress("UNUSED_VARIABLE")
        val rev = inkState.revision
        drawMarginAndSeal(metrics)
        for (stroke in inkState.strokes) {
            val isSelected = inkState.mode == InkToolMode.EDIT && stroke.id == inkState.selectedStrokeId
            drawInkStroke(
                stroke = stroke,
                metrics = metrics,
                sumiBrush = sumiBrush,
                highlightSelected = isSelected,
                selectedPointIndex = if (isSelected) inkState.selectedPointIndex else null,
                isDragging = isSelected && inkState.isInteracting,
            )
        }
        inkState.activeStroke?.let { active ->
            drawInkStroke(active, metrics, sumiBrush, false, null, false)
        }
    }
}

private fun DrawScope.drawMarginAndSeal(metrics: FreeInkCanvasMetrics) {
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

private fun DrawScope.drawInkStroke(
    stroke: InkStroke,
    metrics: FreeInkCanvasMetrics,
    sumiBrush: ShaderBrush,
    highlightSelected: Boolean,
    selectedPointIndex: Int?,
    isDragging: Boolean,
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

private fun buildSmoothStrokePath(points: List<PaperPoint>, metrics: FreeInkCanvasMetrics): Path =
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

private suspend fun PointerInputScope.handleFreeInkPointerInput(
    inkState: FreeInkState,
    metricsProvider: () -> FreeInkCanvasMetrics,
) {
    val editHitRadiusPx = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val metrics = metricsProvider()
        val downPaper = metrics.canvasToPaper(down.position)
        if (inkState.mode == InkToolMode.DRAW) {
            down.consume()
            if (!inkState.beginStroke(downPaper)) return@awaitEachGesture
            var cancelled = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        cancelled = true
                        break
                    }
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                        inkState.appendStrokePoint(metricsProvider().canvasToPaper(change.position))
                        if (change.isConsumed) cancelled = true else change.consume()
                        break
                    }
                    inkState.appendStrokePoint(metricsProvider().canvasToPaper(change.position))
                    change.consume()
                }
            } catch (t: Throwable) {
                cancelled = true; throw t
            } finally {
                val c = inkState.endStroke(cancelled = cancelled)
                if (c != null) {
                    Log.i(TAG, String.format(Locale.US, "Stroke #%d committed (pts=%d, cancelled=%s, total=%d)", c.id, c.points.size, cancelled, inkState.strokes.size))
                } else {
                    Log.i(TAG, "Stroke discarded (cancelled=$cancelled)")
                }
            }
        } else {
            val hit = inkState.findNearestStrokeHit(downPaper, editHitRadiusPx / metrics.pxPerMeter)
            if (hit == null) {
                inkState.recordMissedHit()
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) break
                }
                return@awaitEachGesture
            }
            down.consume()
            if (!inkState.beginEdit(hit.strokeId, hit.pointIndex)) return@awaitEachGesture
            var cancelled = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        cancelled = true
                        break
                    }
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                        if (change.isConsumed) cancelled = true else change.consume()
                        break
                    }
                    val deltaPx = change.positionChange()
                    if (deltaPx != Offset.Zero) {
                        val ppm = metricsProvider().pxPerMeter
                        inkState.applyEditStep(deltaPx.x / ppm, -deltaPx.y / ppm)
                        change.consume()
                    }
                }
            } catch (t: Throwable) {
                cancelled = true; throw t
            } finally {
                inkState.endEdit(cancelled = cancelled)
            }
        }
    }
}
