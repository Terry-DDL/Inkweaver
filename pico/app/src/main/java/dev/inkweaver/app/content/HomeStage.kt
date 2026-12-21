package dev.inkweaver.app.content

import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.ToggleButton
import com.pico.spatial.ui.design.ToggleButtonDefaults
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import dev.inkweaver.app.R
import java.util.Locale
import kotlin.math.min

private const val TAG = "InkweaverFreeInk"

private val PaperWarmFallback = Color(0xFFF4EDE0)
private val InkPrimary = Color(0xFF1C1B19)
private val InkWashOuter = Color(0xFF2C2824)
private val InkMuted = Color(0xFF6B6256)
private val PaperStone = Color(0xFFE5DAC7)
private val PaperStoneText = Color(0xFF3E3830)
private val QuietEnterBg = Color(0xFF5B5349)
private val SealVermilion = Color(0xFFB83B2A)
private val MarginHairline = Color(0x226B5B45)

private const val CONTROLS_PANEL_WIDTH_DP = 440f
private const val CONTROLS_PANEL_HEIGHT_DP = 96f
private const val CONTROLS_PANEL_WIDTH_M = 0.54f

/**
 * Inkweaver IW-05 stage ("Free ink — draw anything, enter the work"):
 * - Cold-starts on blank warm Xuan paper with no forced whale, mountain, or grid.
 * - Minimal Draw/Edit distinction: Draw creates ordered freehand strokes; Edit drags
 *   selected stroke geometry directly in the 2D (x, y) paper plane.
 * - Enter unfolds the complete authored multi-stroke artwork into a restrained 3D
 *   ink-wash spatial scene driven solely by the canonical [FreeInkState] stroke store.
 */
@Composable
fun HomeStage(
    inkState: FreeInkState = rememberFreeInkState(),
) {
    var isEntered by remember { mutableStateOf(false) }
    var entrySnapshot by remember { mutableStateOf<FreeInkEntrySnapshot?>(null) }

    val enterProgress by animateFloatAsState(
        targetValue = if (isEntered) 1f else 0f,
        animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
        label = "enterFreeInkProgress",
    )

    val lengthConverter = LocalPhysicalLengthConverter.current
    val paperNaturalWidthM = remember(lengthConverter) {
        lengthConverter.dpToLength(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, LengthUnit.Meters)
            .coerceAtLeast(0.05f)
    }
    val paperBaseScale = ContractToWorldTransform.PAPER_PANEL_WIDTH_M / paperNaturalWidthM

    val controlsNaturalWidthM = remember(lengthConverter) {
        lengthConverter.dpToLength(CONTROLS_PANEL_WIDTH_DP.dp, LengthUnit.Meters)
            .coerceAtLeast(0.05f)
    }
    val controlsBaseScale = CONTROLS_PANEL_WIDTH_M / controlsNaturalWidthM

    val scene = remember { InkSpatialScene() }

    val paperPanel = attachmentPanelComponent(
        size = panelSize(
            ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp,
            ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp,
        )
    ) {
        FloatingFreeInkSheet(
            inkState = inkState,
            onEnter = {
                val captured = inkState.captureEntrySnapshot()
                entrySnapshot = captured
                isEntered = true
                Log.i(
                    TAG,
                    "Enter spatial artwork: rev=${captured.sourceRevision} strokes=${captured.strokes.size}",
                )
            },
        )
    }

    val controlsPanel = attachmentPanelComponent(
        size = panelSize(CONTROLS_PANEL_WIDTH_DP.dp, CONTROLS_PANEL_HEIGHT_DP.dp)
    ) {
        EnteredControlsBar(
            onReturn = {
                isEntered = false
                Log.i(
                    TAG,
                    "Return to paper: rev=${inkState.revision} strokes=${inkState.strokes.size}",
                )
            },
            onReset = {
                inkState.reset()
                entrySnapshot = null
                isEntered = false
                Log.i(TAG, "Reset from entered view to blank paper")
            },
        )
    }

    val paperEntity = remember {
        Entity().apply {
            setName("InkPaperEntity")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(1f)
            components[AttachmentPanelComponent::class.java] = paperPanel
        }
    }

    val enteredControlsEntity = remember {
        Entity().apply {
            setName("InkEnteredControlsEntity")
            components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
            components[AttachmentPanelComponent::class.java] = controlsPanel
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            scene.release()
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            scene.initialize(entrySnapshot)
            paperEntity.components[TransformComponent::class.java]?.apply {
                val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
                setPosition(Vector3(c.x, c.y, c.z))
                setScaleVector(Vector3(paperBaseScale))
            }
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, -10f, 5f))
                setScaleVector(Vector3(0.001f))
            }
            content.addEntity(scene.enteredWorldRoot)
            content.addEntity(paperEntity)
            content.addEntity(enteredControlsEntity)
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "Mounted Inkweaver IW-05 stage (paperBaseScale=%.4f, naturalW=%.3fm, center=(%.2f,%.2f,%.3f))",
                    paperBaseScale,
                    paperNaturalWidthM,
                    ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.x,
                    ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y,
                    ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z,
                ),
            )
        },
        update = { _, _ ->
            scene.applyEnteredArtwork(entrySnapshot)
            scene.applyTransition(
                enterProgress = enterProgress,
                paperEntity = paperEntity,
                paperBaseScale = paperBaseScale,
                enteredControlsEntity = enteredControlsEntity,
                controlsBaseScale = controlsBaseScale,
            )
        },
    )
}

@Composable
private fun EnteredControlsBar(
    onReturn: () -> Unit,
    onReset: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xE8F4EDE0))
            .padding(horizontal = 24.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onReturn,
                size = ButtonDefaults.buttonSize(width = 200.dp, height = 58.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = InkPrimary,
                    contentColor = PaperWarmFallback,
                ),
            ) {
                Text(
                    text = "Return",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Button(
                onClick = onReset,
                size = ButtonDefaults.buttonSize(width = 148.dp, height = 58.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = PaperStone,
                    contentColor = PaperStoneText,
                ),
            ) {
                Text(
                    text = "Reset",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun FloatingFreeInkSheet(
    inkState: FreeInkState,
    onEnter: () -> Unit,
) {
    val mode = inkState.mode
    val hasStrokes = inkState.strokes.isNotEmpty()
    val canUndo = inkState.canUndo

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(PaperWarmFallback)
            .paint(
                painter = painterResource(id = R.drawable.ink_paper_surface),
                contentScale = ContentScale.FillBounds,
            )
            .padding(horizontal = 36.dp, vertical = 24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Minimal header: title, concise mode hint, and clear Draw/Edit distinction.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Inkweaver",
                        color = InkPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (mode == InkToolMode.DRAW) {
                            "Draw on paper"
                        } else {
                            "Drag any stroke to move"
                        },
                        color = InkMuted,
                        fontSize = 16.sp,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToggleButton(
                        checked = mode == InkToolMode.DRAW,
                        onCheckedChange = {
                            inkState.setMode(InkToolMode.DRAW)
                            Log.i(TAG, "Mode switched to DRAW")
                        },
                        size = ToggleButtonDefaults.toggleButtonSize(width = 124.dp, height = 52.dp),
                        colors = ToggleButtonDefaults.toggleButtonColors(
                            checkedContainerColor = InkPrimary,
                            checkedContentColor = PaperWarmFallback,
                            uncheckedContainerColor = PaperStone,
                            uncheckedContentColor = PaperStoneText,
                        ),
                    ) {
                        Text(
                            text = "Draw",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    ToggleButton(
                        checked = mode == InkToolMode.EDIT,
                        onCheckedChange = {
                            inkState.setMode(InkToolMode.EDIT)
                            Log.i(TAG, "Mode switched to EDIT")
                        },
                        size = ToggleButtonDefaults.toggleButtonSize(width = 124.dp, height = 52.dp),
                        colors = ToggleButtonDefaults.toggleButtonColors(
                            checkedContainerColor = SealVermilion,
                            checkedContentColor = PaperWarmFallback,
                            uncheckedContainerColor = PaperStone,
                            uncheckedContentColor = PaperStoneText,
                        ),
                    ) {
                        Text(
                            text = "Edit",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Open blank Xuan-paper drawing surface.
            FreeInkCanvas(
                inkState = inkState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 8.dp),
            )

            // Quiet footer: Undo / Reset on the left, Enter on the right (always enabled).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            val undone = inkState.undo()
                            Log.i(
                                TAG,
                                "Undo invoked (changed=$undone, strokes=${inkState.strokes.size}, rev=${inkState.revision})",
                            )
                        },
                        enabled = canUndo,
                        size = ButtonDefaults.buttonSize(width = 124.dp, height = 54.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PaperStone,
                            contentColor = PaperStoneText,
                        ),
                    ) {
                        Text(
                            text = "Undo",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Button(
                        onClick = {
                            inkState.reset()
                            Log.i(TAG, "Reset cleared canvas to blank paper")
                        },
                        enabled = hasStrokes,
                        size = ButtonDefaults.buttonSize(width = 124.dp, height = 54.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = PaperStone,
                            contentColor = PaperStoneText,
                        ),
                    ) {
                        Text(
                            text = "Reset",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Button(
                    onClick = onEnter,
                    size = ButtonDefaults.buttonSize(width = 168.dp, height = 54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hasStrokes) SealVermilion else QuietEnterBg,
                        contentColor = PaperWarmFallback,
                    ),
                ) {
                    Text(
                        text = "Enter",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * Isotropic coordinate mapping between paper metres (`x in [-0.50, 0.50]`, `y in [-0.26, 0.26]`,
 * +Y up) and Compose Canvas pixels (+Y down).
 */
private data class FreeInkCanvasMetrics(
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
        PaperPoint(FreeInkState.PAPER_MIN_X, FreeInkState.PAPER_MAX_Y)
    )

    fun paperRectSize(): Size = Size(
        width = FreeInkState.PAPER_WIDTH * pxPerMeter,
        height = FreeInkState.PAPER_HEIGHT * pxPerMeter,
    )
}

@Composable
private fun FreeInkCanvas(
    inkState: FreeInkState,
    modifier: Modifier = Modifier,
) {
    // Keep pointerInput keyed only on inkState so layout recompositions never cancel an active drag.
    var latestMetrics by remember { mutableStateOf(FreeInkCanvasMetrics(960f, 480f)) }
    val currentMetrics by rememberUpdatedState(latestMetrics)

    Canvas(
        modifier = modifier.pointerInput(inkState) {
            handleFreeInkPointerInput(
                inkState = inkState,
                metricsProvider = { currentMetrics },
            )
        },
    ) {
        val metrics = FreeInkCanvasMetrics(size.width, size.height)
        latestMetrics = metrics

        // Read Compose state inside draw scope so edits redraw immediately.
        @Suppress("UNUSED_VARIABLE")
        val rev = inkState.revision
        val completedStrokes = inkState.strokes
        val activeStroke = inkState.activeStroke
        val mode = inkState.mode
        val selectedStrokeId = inkState.selectedStrokeId
        val selectedPointIndex = inkState.selectedPointIndex
        val isInteracting = inkState.isInteracting

        // Delicate paper margin hairline (no grid, no horizon line, no template).
        drawRoundRect(
            color = MarginHairline,
            topLeft = metrics.paperRectTopLeft(),
            size = metrics.paperRectSize(),
            cornerRadius = CornerRadius(8f, 8f),
            style = Stroke(width = 1.5f),
        )

        // Render completed strokes in exact authored order.
        for (stroke in completedStrokes) {
            val isSelected = mode == InkToolMode.EDIT && stroke.id == selectedStrokeId
            drawInkStroke(
                stroke = stroke,
                metrics = metrics,
                highlightSelected = isSelected,
                selectedPointIndex = if (isSelected) selectedPointIndex else null,
                isDragging = isSelected && isInteracting,
            )
        }

        // Render in-progress stroke on top.
        if (activeStroke != null) {
            drawInkStroke(
                stroke = activeStroke,
                metrics = metrics,
                highlightSelected = false,
                selectedPointIndex = null,
                isDragging = false,
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawInkStroke(
    stroke: InkStroke,
    metrics: FreeInkCanvasMetrics,
    highlightSelected: Boolean,
    selectedPointIndex: Int?,
    isDragging: Boolean,
) {
    val pts = stroke.points
    if (pts.isEmpty()) return

    if (pts.size == 1) {
        val center = metrics.paperToCanvas(pts[0])
        if (highlightSelected) {
            drawCircle(
                color = SealVermilion.copy(alpha = if (isDragging) 0.28f else 0.18f),
                radius = 18f,
                center = center,
            )
        }
        drawCircle(
            color = InkWashOuter.copy(alpha = 0.16f),
            radius = 9f,
            center = center,
        )
        drawCircle(
            color = InkPrimary.copy(alpha = 0.94f),
            radius = 4.8f,
            center = center,
        )
        if (highlightSelected) {
            drawCircle(
                color = SealVermilion.copy(alpha = 0.88f),
                radius = if (isDragging) 14f else 12f,
                center = center,
                style = Stroke(width = 2.8f),
            )
        }
        return
    }

    val path = buildSmoothStrokePath(pts, metrics)

    if (highlightSelected) {
        drawPath(
            path = path,
            color = SealVermilion.copy(alpha = if (isDragging) 0.24f else 0.16f),
            style = Stroke(width = 18f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    // Restrained two-pass sumi character: soft outer wash + crisp core stroke.
    drawPath(
        path = path,
        color = InkWashOuter.copy(alpha = 0.14f),
        style = Stroke(width = 12f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
    drawPath(
        path = path,
        color = InkPrimary.copy(alpha = 0.94f),
        style = Stroke(width = 6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    if (highlightSelected && selectedPointIndex != null) {
        val idx = selectedPointIndex.coerceIn(0, pts.lastIndex)
        val anchor = metrics.paperToCanvas(pts[idx])
        drawCircle(
            color = SealVermilion.copy(alpha = if (isDragging) 0.22f else 0.12f),
            radius = if (isDragging) 24f else 20f,
            center = anchor,
        )
        drawCircle(
            color = SealVermilion.copy(alpha = 0.88f),
            radius = if (isDragging) 11f else 9f,
            center = anchor,
            style = Stroke(width = 2.8f),
        )
        drawCircle(
            color = PaperWarmFallback,
            radius = 3.5f,
            center = anchor,
        )
    }
}

private fun buildSmoothStrokePath(
    points: List<PaperPoint>,
    metrics: FreeInkCanvasMetrics,
): Path {
    val path = Path()
    val first = metrics.paperToCanvas(points[0])
    path.moveTo(first.x, first.y)
    if (points.size == 2) {
        val second = metrics.paperToCanvas(points[1])
        path.lineTo(second.x, second.y)
        return path
    }
    for (i in 1 until points.size - 1) {
        val curr = metrics.paperToCanvas(points[i])
        val next = metrics.paperToCanvas(points[i + 1])
        val midX = (curr.x + next.x) * 0.5f
        val midY = (curr.y + next.y) * 0.5f
        path.quadraticTo(curr.x, curr.y, midX, midY)
    }
    val last = metrics.paperToCanvas(points.last())
    path.lineTo(last.x, last.y)
    return path
}

private suspend fun PointerInputScope.handleFreeInkPointerInput(
    inkState: FreeInkState,
    metricsProvider: () -> FreeInkCanvasMetrics,
) {
    val editHitRadiusPx = 56.dp.toPx()

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val metrics = metricsProvider()
        val gestureMode = inkState.mode
        val downPaper = metrics.canvasToPaper(down.position)

        if (gestureMode == InkToolMode.DRAW) {
            down.consume()
            val started = inkState.beginStroke(downPaper)
            if (!started) return@awaitEachGesture

            var cancelled = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        cancelled = true
                        break
                    }
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                        val upPaper = metricsProvider().canvasToPaper(change.position)
                        inkState.appendStrokePoint(upPaper)
                        if (change.isConsumed) {
                            cancelled = true
                        } else {
                            change.consume()
                        }
                        break
                    }
                    val currPaper = metricsProvider().canvasToPaper(change.position)
                    inkState.appendStrokePoint(currPaper)
                    change.consume()
                }
            } catch (t: Throwable) {
                cancelled = true
                throw t
            } finally {
                val committed = inkState.endStroke(cancelled = cancelled)
                if (committed != null) {
                    val minX = committed.points.minOf { it.x }
                    val maxX = committed.points.maxOf { it.x }
                    val minY = committed.points.minOf { it.y }
                    val maxY = committed.points.maxOf { it.y }
                    Log.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "Stroke #%d committed (pts=%d, cancelled=%s, x=[%.3f,%.3f], y=[%.3f,%.3f], total=%d)",
                            committed.id,
                            committed.points.size,
                            cancelled,
                            minX,
                            maxX,
                            minY,
                            maxY,
                            inkState.strokes.size,
                        ),
                    )
                } else {
                    Log.i(TAG, "Stroke discarded (cancelled=$cancelled)")
                }
            }
        } else {
            val hitRadiusPaper = editHitRadiusPx / metrics.pxPerMeter
            val hit = inkState.findNearestStrokeHit(downPaper, hitRadiusPaper)
            if (hit == null) {
                inkState.recordMissedHit()
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "Edit missed hit at paper (%.3f, %.3f)",
                        downPaper.x,
                        downPaper.y,
                    ),
                )
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) break
                }
                return@awaitEachGesture
            }

            down.consume()
            if (!inkState.beginEdit(hit.strokeId, hit.pointIndex)) return@awaitEachGesture
            val startStroke = inkState.strokes.firstOrNull { it.id == hit.strokeId }
            val startPt = startStroke?.points?.getOrNull(hit.pointIndex)
            var totalDx = 0f
            var totalDy = 0f
            var cancelled = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        cancelled = true
                        break
                    }
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                        if (change.isConsumed) {
                            cancelled = true
                        } else {
                            change.consume()
                        }
                        break
                    }
                    val deltaPx = change.positionChange()
                    if (deltaPx != Offset.Zero) {
                        val ppm = metricsProvider().pxPerMeter
                        val dxPaper = deltaPx.x / ppm
                        // Screen Y increases downward; paper Y increases upward.
                        val dyPaper = -deltaPx.y / ppm
                        totalDx += dxPaper
                        totalDy += dyPaper
                        inkState.applyEditStep(dxPaper, dyPaper)
                        change.consume()
                    }
                }
            } catch (t: Throwable) {
                cancelled = true
                throw t
            } finally {
                inkState.endEdit(cancelled = cancelled)
                val endStroke = inkState.strokes.firstOrNull { it.id == hit.strokeId }
                val endPt = endStroke?.points?.getOrNull(hit.pointIndex)
                Log.i(
                    TAG,
                    String.format(
                        Locale.US,
                        "Edit stroke #%d idx=%d (cancelled=%s, dragDelta=(%.3f,%.3f), start=(%.3f,%.3f), end=(%.3f,%.3f))",
                        hit.strokeId,
                        hit.pointIndex,
                        cancelled,
                        totalDx,
                        totalDy,
                        startPt?.x ?: Float.NaN,
                        startPt?.y ?: Float.NaN,
                        endPt?.x ?: Float.NaN,
                        endPt?.y ?: Float.NaN,
                    ),
                )
            }
        }
    }
}
