package dev.inkweaver.app.content

import android.util.Log
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlin.math.sin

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
    onStrokeStart: () -> Unit = {},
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
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            FreeInkCanvas(
                inkState = inkState,
                sumiBrush = brushes.sumiBrush,
                onStrokeStart = onStrokeStart,
                modifier = Modifier
                    .fillMaxSize()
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
                // Gone with the first stroke. It takes no input, so the pen goes through it.
                if (mode == InkToolMode.DRAW && inkState.strokes.isEmpty() && inkState.activeStroke == null) Invitation()
            }
            SheetFooter(inkState = inkState, hasStrokes = hasStrokes, onEnter = onEnter)
        }
    }
}

/** One sentence, and under it a brush line that draws itself again and again. */
@Composable
private fun Invitation() {
    val turn by rememberInfiniteTransition(label = "invite").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing)),
        label = "stroke",
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(text = UiText.INVITE, color = PaperSheetStyle.InkPrimary, fontSize = 24.sp, fontWeight = FontWeight.Medium)
        Canvas(modifier = Modifier.size(width = 180.dp, height = 46.dp)) {
            val drawn = (turn / 0.7f).coerceAtMost(1f)
            val fade = 1f - ((turn - 0.8f) / 0.2f).coerceIn(0f, 1f)
            var last = Offset(0f, size.height / 2)
            var tip = last
            for (i in 1..(48 * drawn).toInt()) {
                val t = i / 48f
                tip = Offset(size.width * t, size.height * (0.5f - 0.34f * sin(t * 2f * PI.toFloat()) * (1f - 0.4f * t)))
                drawLine(PaperSheetStyle.InkPrimary.copy(alpha = 0.55f * fade), last, tip, strokeWidth = (6f - 4f * t).dp.toPx(), cap = StrokeCap.Round)
                last = tip
            }
            drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = fade), radius = 5.dp.toPx(), center = tip)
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
            Text(text = UiText.TITLE, color = PaperSheetStyle.InkPrimary, fontSize = 26.sp, fontWeight = FontWeight.Medium)
            if (mode == InkToolMode.EDIT) Text(text = UiText.EDIT_HINT, color = PaperSheetStyle.InkMuted, fontSize = 16.sp)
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
            ) { Text(text = UiText.DRAW, fontSize = 18.sp, fontWeight = FontWeight.Medium) }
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
            ) { Text(text = UiText.EDIT, fontSize = 18.sp, fontWeight = FontWeight.Medium) }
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
            ) { Text(text = UiText.UNDO, fontSize = 19.sp, fontWeight = FontWeight.Medium) }
            Button(
                onClick = { inkState.reset(); Log.i(TAG, "Reset cleared canvas to blank paper") },
                enabled = hasStrokes,
                size = ButtonDefaults.buttonSize(width = 124.dp, height = 54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperSheetStyle.PaperStone,
                    contentColor = PaperSheetStyle.PaperStoneText,
                ),
            ) { Text(text = UiText.CLEAR, fontSize = 19.sp, fontWeight = FontWeight.Medium) }
        }
        // Once something is drawn, the way in breathes a little.
        val breath by rememberInfiniteTransition(label = "enter").animateFloat(
            initialValue = 1f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
            label = "breath",
        )
        Button(
            modifier = Modifier.graphicsLayer {
                val k = if (hasStrokes) breath else 1f
                scaleX = k; scaleY = k
            },
            onClick = onEnter,
            enabled = hasStrokes,
            size = ButtonDefaults.buttonSize(width = 168.dp, height = 54.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (hasStrokes) PaperSheetStyle.SealVermilion else PaperSheetStyle.PaperStone,
                contentColor = if (hasStrokes) PaperSheetStyle.PaperWarmFallback else PaperSheetStyle.InkMuted.copy(alpha = 0.65f),
            ),
        ) { Text(text = UiText.ENTER, fontSize = 19.sp, fontWeight = FontWeight.Medium) }
    }
}

@Composable
private fun FreeInkCanvas(
    inkState: FreeInkState,
    sumiBrush: ShaderBrush,
    onStrokeStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var latestMetrics by remember { mutableStateOf(FreeInkCanvasMetrics(960f, 480f)) }
    val currentMetrics by rememberUpdatedState(latestMetrics)
    val currentOnStrokeStart by rememberUpdatedState(onStrokeStart)

    Canvas(
        modifier = modifier.pointerInput(inkState) {
            handleFreeInkPointerInput(
                inkState = inkState,
                metricsProvider = { currentMetrics },
                onStrokeStart = { currentOnStrokeStart() },
            )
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

private suspend fun PointerInputScope.handleFreeInkPointerInput(
    inkState: FreeInkState,
    metricsProvider: () -> FreeInkCanvasMetrics,
    onStrokeStart: () -> Unit,
) {
    val editHitRadiusPx = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val metrics = metricsProvider()
        val downPaper = metrics.canvasToPaper(down.position)
        if (inkState.mode == InkToolMode.DRAW) {
            down.consume()
            if (!inkState.beginStroke(downPaper)) return@awaitEachGesture
            onStrokeStart()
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
