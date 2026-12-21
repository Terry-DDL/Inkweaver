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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import dev.inkweaver.app.R
import java.util.Locale
import kotlin.math.hypot

private const val TAG = "InkweaverHomeStage"

private val PaperWarmFallback = Color(0xFFF4EDE0)
private val InkPrimary = Color(0xFF1E1D1B)
private val InkMuted = Color(0xFF6B6256)
private val InkSubtle = Color(0xFF9C9182)
private val InkLiftTint = Color(0xFF2F4554)
private val GripSealRed = Color(0xFFB83B2A)

/**
 * Floating paper sheet stage for Inkweaver IW-02.
 *
 * Exposes [strokeState] so the future IW-04 geometry adapter can observe the
 * live 129-point source curve and bounded [0.0, 0.4] m depth sequence directly.
 */
@Composable
fun HomeStage(
    strokeState: WhaleStrokeState = rememberWhaleStrokeState(),
) {
    val paperPanel = attachmentPanelComponent(size = panelSize(1080.dp, 680.dp)) {
        FloatingPaperSheet(strokeState = strokeState)
    }

    val paperEntity = remember {
        Entity().apply {
            components[AttachmentPanelComponent::class.java] = paperPanel
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            paperEntity.components[TransformComponent::class.java]?.setPosition(
                Vector3(0f, 1.48f, -1.25f)
            )
            content.addEntity(paperEntity)
            Log.i(TAG, "Mounted floating paper sheet at (0.0, 1.48, -1.25)")
        },
    )
}

@Composable
private fun FloatingPaperSheet(
    strokeState: WhaleStrokeState,
) {
    // Read revision so Compose recomposes readouts and canvas on every stroke update.
    val revision = strokeState.revision
    val selectedU = strokeState.selectedU
    val selectedDepth = strokeState.selectedDepthMeters
    val peakDepth = strokeState.maxDepthMeters
    val statusNote = strokeState.statusNote

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(PaperWarmFallback)
            .paint(
                painter = painterResource(id = R.drawable.ink_paper_surface),
                contentScale = ContentScale.FillBounds,
            )
            .padding(horizontal = 36.dp, vertical = 28.dp),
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
                        text = "Pinch and drag the stroke up or down to shape depth",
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

            // Generous central drawing canvas with ample quiet space around the whale-back curve.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 12.dp),
            ) {
                WhaleStrokeCanvas(
                    strokeState = strokeState,
                    revision = revision,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Quiet footer with depth scale cue and reversible Reset button.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "129 samples  |  depth range 0.00 to 0.40 m",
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
                            .width(172.dp)
                            .height(58.dp),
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
    }
}

/**
 * Canvas layout metrics mapping paper coordinates (x in [-0.5, 0.5], y in [0.0, 0.20])
 * onto the central sheet with generous empty margins around the stroke and grip.
 */
private data class SheetMetrics(
    val width: Float,
    val height: Float,
    val horizontalPad: Float,
    val baselineY: Float,
    val meterScale: Float,
    val maxLiftVisualPx: Float,
) {
    fun paperToCanvas(point: PaperPoint): Offset {
        val drawWidth = (width - 2f * horizontalPad).coerceAtLeast(1f)
        val cx = horizontalPad + (point.x + 0.5f) * drawWidth
        val cy = baselineY - point.y * meterScale
        return Offset(cx, cy)
    }

    fun liftedCanvasPoint(point: PaperPoint, depthMeters: Float): Offset {
        val base = paperToCanvas(point)
        val liftFraction = (depthMeters / WhaleStrokeState.MAX_DEPTH_METERS).coerceIn(0f, 1f)
        return Offset(base.x, base.y - liftFraction * maxLiftVisualPx)
    }
}

private fun computeSheetMetrics(width: Float, height: Float): SheetMetrics {
    val horizontalPad = width * 0.12f
    val drawWidth = (width - 2f * horizontalPad).coerceAtLeast(1f)
    return SheetMetrics(
        width = width,
        height = height,
        horizontalPad = horizontalPad,
        baselineY = height * 0.72f,
        meterScale = drawWidth * 0.85f,
        maxLiftVisualPx = height * 0.34f,
    )
}

@Composable
private fun WhaleStrokeCanvas(
    strokeState: WhaleStrokeState,
    revision: Int,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.pointerInput(strokeState) {
            handleStrokePinchDrag(strokeState)
        },
    ) {
        // Bind revision to DrawScope so Canvas invalidates immediately on every edit.
        @Suppress("UNUSED_VARIABLE")
        val rev = revision

        val metrics = computeSheetMetrics(size.width, size.height)
        val points = strokeState.sourcePoints

        // 1. Faint horizon guideline on the paper for spatial reference.
        drawLine(
            color = InkSubtle.copy(alpha = 0.28f),
            start = Offset(metrics.horizontalPad * 0.75f, metrics.baselineY),
            end = Offset(size.width - metrics.horizontalPad * 0.75f, metrics.baselineY),
            strokeWidth = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 10f), 0f),
        )

        // 2. Original unlifted reference curve (faint ink trace when lifted, full sumi ink at rest).
        val basePath = buildCurvePath(points) { pt, _ -> metrics.paperToCanvas(pt) }
        val hasLift = strokeState.maxDepthMeters > 0.002f

        if (hasLift) {
            // Subtle shadow trace left on the paper plane.
            drawPath(
                path = basePath,
                color = InkPrimary.copy(alpha = 0.22f),
                style = Stroke(
                    width = 6f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            // Soft wash curtain connecting the paper stroke to its lifted depth cue.
            drawDepthWash(
                points = points,
                strokeState = strokeState,
                metrics = metrics,
            )
        }

        // 3. Active ink stroke with localized lift feedback.
        val liftedPath = buildCurvePath(points) { pt, index ->
            metrics.liftedCanvasPoint(pt, strokeState.depthAt(index))
        }

        // Soft sumi ink outer halo for organic brush presence.
        drawPath(
            path = liftedPath,
            color = (if (hasLift) InkLiftTint else InkPrimary).copy(alpha = 0.16f),
            style = Stroke(
                width = 24f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )

        // Primary dark sumi brushstroke.
        drawPath(
            path = liftedPath,
            color = InkPrimary,
            style = Stroke(
                width = 13f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )

        // 4. Visible grip and depth cue at the selected curve position.
        val selIdx = strokeState.selectedIndex
        val selPoint = points[selIdx]
        val selDepth = strokeState.depthAt(selIdx)
        val baseGrip = metrics.paperToCanvas(selPoint)
        val liftedGrip = metrics.liftedCanvasPoint(selPoint, selDepth)

        if (selDepth > 0.002f) {
            // Depth stem connecting the paper anchor to the lifted grip.
            drawLine(
                color = GripSealRed.copy(alpha = 0.70f),
                start = baseGrip,
                end = liftedGrip,
                strokeWidth = 4f,
                cap = StrokeCap.Round,
            )
            // Small paper anchor dot.
            drawCircle(
                color = InkMuted.copy(alpha = 0.60f),
                radius = 6f,
                center = baseGrip,
            )
        }

        // Generous outer aura around the grip for clear affordance.
        val outerRadius = if (strokeState.isDragging) 40f else 32f
        drawCircle(
            color = GripSealRed.copy(alpha = if (strokeState.isDragging) 0.24f else 0.14f),
            radius = outerRadius,
            center = liftedGrip,
        )
        drawCircle(
            color = GripSealRed,
            radius = if (strokeState.isDragging) 17f else 14f,
            center = liftedGrip,
            style = Stroke(width = 4.5f),
        )
        drawCircle(
            color = PaperWarmFallback,
            radius = if (strokeState.isDragging) 7.5f else 6f,
            center = liftedGrip,
        )
    }
}

private inline fun buildCurvePath(
    points: List<PaperPoint>,
    mapper: (PaperPoint, Int) -> Offset,
): Path {
    val path = Path()
    points.forEachIndexed { index, point ->
        val pos = mapper(point, index)
        if (index == 0) {
            path.moveTo(pos.x, pos.y)
        } else {
            path.lineTo(pos.x, pos.y)
        }
    }
    return path
}

private fun DrawScope.drawDepthWash(
    points: List<PaperPoint>,
    strokeState: WhaleStrokeState,
    metrics: SheetMetrics,
) {
    val washPath = Path()
    points.forEachIndexed { index, point ->
        val pos = metrics.liftedCanvasPoint(point, strokeState.depthAt(index))
        if (index == 0) washPath.moveTo(pos.x, pos.y) else washPath.lineTo(pos.x, pos.y)
    }
    for (index in points.lastIndex downTo 0) {
        val pos = metrics.paperToCanvas(points[index])
        washPath.lineTo(pos.x, pos.y)
    }
    washPath.close()
    drawPath(
        path = washPath,
        color = InkLiftTint.copy(alpha = 0.14f),
    )
}

/**
 * Pinch-and-drag gesture handler with a generous hit band around the whale-back curve.
 *
 * - Missed grabs outside the generous target band never lock or trap subsequent input.
 * - Vertical drag maps linearly to axial depth change in metres (up = pull forward,
 *   down = push back), bounded to [0.0, 0.4] m.
 * - Cancelled or interrupted pointers always release cleanly via try/finally.
 */
private suspend fun PointerInputScope.handleStrokePinchDrag(
    strokeState: WhaleStrokeState,
) {
    val hitRadiusPx = 72.dp.toPx()
    val fullRangeDragPx = 240.dp.toPx()

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val metrics = computeSheetMetrics(size.width.toFloat(), size.height.toFloat())
        val hitIndex = findNearestStrokeIndex(
            pointer = down.position,
            strokeState = strokeState,
            metrics = metrics,
            maxDistancePx = hitRadiusPx,
        )

        if (hitIndex == null) {
            strokeState.recordMissedGrab()
            Log.i(TAG, "Missed grab at (${down.position.x.toInt()}, ${down.position.y.toInt()})")
            // Drain until release/cancel without consuming, so no gesture is ever trapped.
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
        val pt = points[i]
        // Check distance to both the lifted curve and the base paper curve so regrabbing is generous.
        val liftedPos = metrics.liftedCanvasPoint(pt, strokeState.depthAt(i))
        val basePos = metrics.paperToCanvas(pt)
        val distLifted = hypot(pointer.x - liftedPos.x, pointer.y - liftedPos.y)
        val distBase = hypot(pointer.x - basePos.x, pointer.y - basePos.y)
        val dist = minOf(distLifted, distBase)
        if (dist < bestDist) {
            bestDist = dist
            bestIndex = i
        }
    }

    return if (bestIndex >= 0 && bestDist <= maxDistancePx) bestIndex else null
}
