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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import dev.inkweaver.app.R
import java.util.Locale
import kotlin.math.hypot

private const val TAG = "InkweaverHomeStage"

private val PaperWarmFallback = Color(0xFFF4EDE0)
private val InkPrimary = Color(0xFF1E1D1B)
private val InkMuted = Color(0xFF6B6256)
private val InkSubtle = Color(0xFF9C9182)
private val GripSealRed = Color(0xFFB83B2A)

private const val CONTROLS_PANEL_WIDTH_DP = 460f
private const val CONTROLS_PANEL_HEIGHT_DP = 96f
private const val CONTROLS_PANEL_WIDTH_M = 0.56f

/**
 * Integrated Inkweaver IW-04 stage:
 * - Connects live editable [WhaleStrokeState] to [StrokeGeometryAdapter.solve] (single result
 *   shared across 3D lifted ink tube, reference-eye depth veil, live ridge preview, and entry).
 * - Unfolds the paper into a layered original Chinese ink-wash mountainscape around a stationary
 *   viewer, preserving the exact edited side and relative peak height.
 */
@Composable
fun HomeStage(
    strokeState: WhaleStrokeState = rememberWhaleStrokeState(),
) {
    val revision = strokeState.revision
    // Single coherent StrokeGeometry.shape result per revision.
    val frameSnapshot = remember(revision) {
        StrokeGeometryAdapter.solve(strokeState.snapshot(), revision)
    }

    var isEntered by remember { mutableStateOf(false) }
    var entrySnapshot by remember { mutableStateOf<EntrySnapshot?>(null) }

    val enterProgress by animateFloatAsState(
        targetValue = if (isEntered) 1f else 0f,
        animationSpec = tween(durationMillis = 1350, easing = FastOutSlowInEasing),
        label = "enterPaintingProgress",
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

    val scene = remember { InkSpatialScene(sampleCount = WhaleStrokeState.SAMPLE_COUNT) }

    val paperPanel = attachmentPanelComponent(
        size = panelSize(
            ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp,
            ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp,
        )
    ) {
        FloatingPaperSheet(
            strokeState = strokeState,
            frameSnapshot = frameSnapshot,
            onEnter = {
                val captured = StrokeGeometryAdapter.captureEntry(frameSnapshot)
                entrySnapshot = captured
                isEntered = true
                logPeakSummary("Enter landscape", captured.frameSnapshot)
            },
        )
    }

    val controlsPanel = attachmentPanelComponent(
        size = panelSize(CONTROLS_PANEL_WIDTH_DP.dp, CONTROLS_PANEL_HEIGHT_DP.dp)
    ) {
        EnteredControlsBar(
            onReturn = {
                isEntered = false
                Log.i(TAG, "Returned to preserved paper (rev=${strokeState.revision}, peak=${String.format(Locale.US, "%.2f", strokeState.maxDepthMeters)}m)")
            },
            onReset = {
                strokeState.reset()
                isEntered = false
                entrySnapshot = null
                Log.i(TAG, "Reset from entered view to clean 0.00 m paper")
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
            scene.initialize(frameSnapshot)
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
            content.addEntity(scene.edit3DRoot)
            content.addEntity(enteredControlsEntity)
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "Mounted Inkweaver IW-04 stage (paperBaseScale=%.4f, naturalW=%.3fm, center=(%.2f,%.2f,%.3f))",
                    paperBaseScale,
                    paperNaturalWidthM,
                    ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.x,
                    ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.y,
                    ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z,
                ),
            )
        },
        update = { _, _ ->
            scene.applyEditFrame(frameSnapshot)
            val heroSource = entrySnapshot?.frameSnapshot ?: frameSnapshot
            scene.applyHeroFrame(heroSource)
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

private fun logPeakSummary(action: String, snapshot: StrokeFrameSnapshot) {
    val src = snapshot.paperSnapshot.sourcePoints
    val ridge = snapshot.frame.ridge
    var peakIdx = 0
    var maxAdd = -1.0
    for (i in src.indices) {
        val add = ridge[i].y - src[i].y.toDouble()
        if (add > maxAdd) {
            maxAdd = add
            peakIdx = i
        }
    }
    val peakU = WhaleStrokeState.indexToU(peakIdx)
    Log.i(
        TAG,
        String.format(
            Locale.US,
            "%s: rev=%d peakIndex=%d u=%.2f maxDepth=%.3fm addedRidge=%.3fm peakRidgeY=%.3fm",
            action,
            snapshot.revision,
            peakIdx,
            peakU,
            snapshot.paperSnapshot.depthsMeters[peakIdx],
            maxAdd,
            ridge[peakIdx].y,
        ),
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
                modifier = Modifier
                    .width(220.dp)
                    .height(60.dp),
            ) {
                Text(
                    text = "Return to Paper",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Button(
                onClick = onReset,
                modifier = Modifier
                    .width(148.dp)
                    .height(60.dp),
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
private fun FloatingPaperSheet(
    strokeState: WhaleStrokeState,
    frameSnapshot: StrokeFrameSnapshot,
    onEnter: () -> Unit,
) {
    val revision = strokeState.revision
    val selectedU = strokeState.selectedU
    val selectedDepth = strokeState.selectedDepthMeters
    val peakDepth = strokeState.maxDepthMeters
    val statusNote = strokeState.statusNote

    var panelRootSize by remember { mutableStateOf(IntSize.Zero) }
    var canvasBoundsInRoot by remember { mutableStateOf(Rect.Zero) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { panelRootSize = it }
            .clip(RoundedCornerShape(20.dp))
            .background(PaperWarmFallback)
            .paint(
                painter = painterResource(id = R.drawable.ink_paper_surface),
                contentScale = ContentScale.FillBounds,
            )
            .padding(horizontal = 36.dp, vertical = 26.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Quiet top header with live numeric feedback.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Inkweaver",
                        color = InkPrimary,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Pinch and drag the stroke up or down to lift ink and raise the ridge",
                        color = InkMuted,
                        fontSize = 18.sp,
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "u %.2f  |  %.2f m",
                            selectedU,
                            selectedDepth,
                        ),
                        color = if (strokeState.isDragging) GripSealRed else InkPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Peak %.2f m  |  %s",
                            peakDepth,
                            statusNote,
                        ),
                        color = InkMuted,
                        fontSize = 17.sp,
                    )
                }
            }

            // Central interactive canvas aligned directly with the 3D ink curve in world space.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 8.dp),
            ) {
                WhaleStrokeCanvas(
                    strokeState = strokeState,
                    revision = revision,
                    frameSnapshot = frameSnapshot,
                    panelRootSize = panelRootSize,
                    canvasBoundsInRoot = canvasBoundsInRoot,
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            canvasBoundsInRoot = coords.boundsInRoot()
                        },
                )
            }

            // Quiet footer with depth scale cue, Reset, and instant offline Enter button.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "129 samples  |  depth 0.00 to 0.40 m",
                    color = InkSubtle,
                    fontSize = 16.sp,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            strokeState.reset()
                            Log.i(TAG, "Reset stroke depths to 0.00 m")
                        },
                        modifier = Modifier
                            .width(156.dp)
                            .height(58.dp),
                    ) {
                        Text(
                            text = "Reset",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Button(
                        onClick = onEnter,
                        modifier = Modifier
                            .width(172.dp)
                            .height(58.dp),
                    ) {
                        Text(
                            text = "Enter",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Exact canvas layout metrics mapping contract paper points onto the pixels corresponding to
 * [ContractToWorldTransform.paperToWorld] projected onto the paper panel plane.
 */
private data class SheetMetrics(
    val canvasWidth: Float,
    val canvasHeight: Float,
    val panelWidth: Float,
    val panelHeight: Float,
    val canvasLeft: Float,
    val canvasTop: Float,
) {
    fun paperToCanvas(point: PaperPoint): Offset {
        if (panelWidth <= 1f || panelHeight <= 1f) {
            // Safe fallback before first layout pass.
            val pad = canvasWidth * 0.14f
            val drawW = (canvasWidth - 2f * pad).coerceAtLeast(1f)
            return Offset(
                x = pad + (point.x + 0.5f) * drawW,
                y = canvasHeight * 0.62f - point.y * drawW * 0.8f,
            )
        }
        val worldPt = ContractToWorldTransform.paperToWorld(point)
        val panelPt = ContractToWorldTransform.projectFromEyeToZ(
            eyeWorld = ContractToWorldTransform.REFERENCE_EYE_WORLD,
            pointWorld = worldPt,
            planeZ = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD.z,
        )
        val (uPanel, vPanel) = ContractToWorldTransform.paperWorldToPanelNormalized(panelPt)
        val rootX = uPanel * panelWidth
        val rootY = vPanel * panelHeight
        return Offset(rootX - canvasLeft, rootY - canvasTop)
    }
}

@Composable
private fun WhaleStrokeCanvas(
    strokeState: WhaleStrokeState,
    revision: Int,
    frameSnapshot: StrokeFrameSnapshot,
    panelRootSize: IntSize,
    canvasBoundsInRoot: Rect,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.pointerInput(strokeState, panelRootSize, canvasBoundsInRoot) {
            val metrics = SheetMetrics(
                canvasWidth = size.width.toFloat(),
                canvasHeight = size.height.toFloat(),
                panelWidth = panelRootSize.width.toFloat(),
                panelHeight = panelRootSize.height.toFloat(),
                canvasLeft = canvasBoundsInRoot.left,
                canvasTop = canvasBoundsInRoot.top,
            )
            handleStrokePinchDrag(strokeState, metrics)
        },
    ) {
        @Suppress("UNUSED_VARIABLE")
        val rev = revision
        @Suppress("UNUSED_VARIABLE")
        val frame = frameSnapshot

        val metrics = SheetMetrics(
            canvasWidth = size.width,
            canvasHeight = size.height,
            panelWidth = panelRootSize.width.toFloat(),
            panelHeight = panelRootSize.height.toFloat(),
            canvasLeft = canvasBoundsInRoot.left,
            canvasTop = canvasBoundsInRoot.top,
        )
        val points = strokeState.sourcePoints

        // 1. Faint horizon guideline aligned with contract y = 0.
        val leftBase = metrics.paperToCanvas(PaperPoint(-0.52f, 0f))
        val rightBase = metrics.paperToCanvas(PaperPoint(0.52f, 0f))
        drawLine(
            color = InkSubtle.copy(alpha = 0.25f),
            start = leftBase,
            end = rightBase,
            strokeWidth = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), 0f),
        )

        // 2. Flat reference whale-back curve on the paper plane (NO fake 2D hump!).
        // At d = 0 the real 3D ink tube rests directly over this trace; pulling forward
        // reveals physical separation between the 3D ink and this quiet paper trace.
        val hasLift = strokeState.maxDepthMeters > 0.002f
        val basePath = buildCurvePath(points) { pt -> metrics.paperToCanvas(pt) }
        drawPath(
            path = basePath,
            color = InkPrimary.copy(alpha = if (hasLift) 0.26f else 0.42f),
            style = Stroke(
                width = if (hasLift) 5f else 7f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )

        // 3. Localized vermilion seal anchor at the selected curve position on the paper plane.
        val selIdx = strokeState.selectedIndex
        val selPoint = points[selIdx]
        val selAnchor = metrics.paperToCanvas(selPoint)

        val outerRadius = if (strokeState.isDragging) 36f else 28f
        drawCircle(
            color = GripSealRed.copy(alpha = if (strokeState.isDragging) 0.22f else 0.12f),
            radius = outerRadius,
            center = selAnchor,
        )
        drawCircle(
            color = GripSealRed.copy(alpha = 0.85f),
            radius = if (strokeState.isDragging) 14f else 11f,
            center = selAnchor,
            style = Stroke(width = 3.5f),
        )
        drawCircle(
            color = PaperWarmFallback,
            radius = 4.5f,
            center = selAnchor,
        )
    }
}

private inline fun buildCurvePath(
    points: List<PaperPoint>,
    mapper: (PaperPoint) -> Offset,
): Path {
    val path = Path()
    points.forEachIndexed { index, point ->
        val pos = mapper(point)
        if (index == 0) path.moveTo(pos.x, pos.y) else path.lineTo(pos.x, pos.y)
    }
    return path
}

/**
 * Preserved IW-02 pinch-and-drag gesture handler with a generous hit band around the
 * whale-back curve on the paper plane.
 *
 * - Missed grabs outside the hit band never lock or trap subsequent input.
 * - Vertical drag maps linearly to axial depth change (up = pull forward, down = push back),
 *   bounded to [0.0, 0.4] m via [WhaleStrokeState.applyDragStep] (no overshoot dead zones).
 * - Cancelled or interrupted pointers always release cleanly via try/finally.
 */
private suspend fun PointerInputScope.handleStrokePinchDrag(
    strokeState: WhaleStrokeState,
    metrics: SheetMetrics,
) {
    val hitRadiusPx = 76.dp.toPx()
    val fullRangeDragPx = 220.dp.toPx()

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val hitIndex = findNearestStrokeIndex(
            pointer = down.position,
            strokeState = strokeState,
            metrics = metrics,
            maxDistancePx = hitRadiusPx,
        )

        if (hitIndex == null) {
            strokeState.recordMissedGrab()
            Log.i(TAG, "Missed grab at (${down.position.x.toInt()}, ${down.position.y.toInt()})")
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (change.changedToUpIgnoreConsumed() || !change.pressed) break
            }
            return@awaitEachGesture
        }

        val grabbedU = WhaleStrokeState.indexToU(hitIndex)
        strokeState.beginDrag(grabbedU)
        Log.i(
            TAG,
            String.format(
                Locale.US,
                "Grabbed stroke at u=%.2f (index=%d) depth=%.2fm",
                grabbedU,
                hitIndex,
                strokeState.selectedDepthMeters,
            ),
        )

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
                val delta = change.positionChange()
                if (delta != Offset.Zero) {
                    val stepDeltaMeters =
                        (-delta.y / fullRangeDragPx) * WhaleStrokeState.MAX_DEPTH_METERS
                    strokeState.applyDragStep(stepDeltaMeters)
                    change.consume()
                }
            }
        } catch (t: Throwable) {
            cancelled = true
            throw t
        } finally {
            strokeState.endDrag(cancelled = cancelled)
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "Ended drag (cancelled=%s) at u=%.2f depth=%.2fm peak=%.2fm",
                    cancelled,
                    strokeState.selectedU,
                    strokeState.selectedDepthMeters,
                    strokeState.maxDepthMeters,
                ),
            )
        }
    }
}

private fun findNearestStrokeIndex(
    pointer: Offset,
    strokeState: WhaleStrokeState,
    metrics: SheetMetrics,
    maxDistancePx: Float,
): Int? {
    var bestIndex = -1
    var bestDist = Float.MAX_VALUE
    val points = strokeState.sourcePoints
    for (i in points.indices) {
        val pos = metrics.paperToCanvas(points[i])
        val dist = hypot(pointer.x - pos.x, pointer.y - pos.y)
        if (dist < bestDist) {
            bestDist = dist
            bestIndex = i
        }
    }
    return if (bestIndex >= 0 && bestDist <= maxDistancePx) bestIndex else null
}
