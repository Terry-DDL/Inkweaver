package dev.inkweaver.app.content

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin

private const val TAG = "InkweaverFreeInk"
// The person's own lines alone for a second, then the story round them: four seconds in all.
private const val STORY_WAIT_MS = 1000
private const val STORY_MS = 3000
private const val PRESS_MS = 220

/** Cached 2D tiled paper and sumi pigment brushes decoded once from app resources. */
internal data class InkPaperBrushes(
    val xuanBrush: ShaderBrush,
    val sumiBrush: ShaderBrush,
    val vignetteBrush: Brush,
)

/**
 * Floating deckle-edged Xuan paper sheet resting on dark wood with minimal ink-and-cinnabar edge controls
 * and a carved vermilion seal (`Enter`) in the lower right corner.
 */
@Composable
internal fun FloatingFreeInkSheet(
    inkState: FreeInkState,
    brushes: InkPaperBrushes,
    onCanvasBounds: (CanvasPanelBounds) -> Unit,
    onEnter: () -> Unit,
    onStrokeStart: () -> Unit = {},
    story: List<InkStroke> = emptyList(),
    seal: SheetSeal = SheetSeal(),
    onStamp: (PaperSpot) -> Unit = {},
    onSkip: () -> Unit = {},
) {
    val told = remember(story) { Animatable(0f) }
    LaunchedEffect(story) { told.animateTo(1f, tween(STORY_MS, delayMillis = STORY_WAIT_MS, easing = LinearEasing)) }
    val writing by remember(story) { derivedStateOf { story.isNotEmpty() && told.value < 1f } }
    val finishing = rememberCoroutineScope()
    val storyInk = remember(story) { StoryInk() }
    // A stamp ends the writing.
    LaunchedEffect(story, seal.at) { if (seal.at != null) told.snapTo(1f) }
    // The sheet gives a little under the stamp and the stamp settles.
    val press = remember { Animatable(0f) }
    LaunchedEffect(seal.at) {
        if (seal.at == null) return@LaunchedEffect press.snapTo(0f)
        press.snapTo(1f)
        press.animateTo(0f, tween(PRESS_MS))
    }
    val mode = inkState.mode
    val hasStrokes = canEnterWorld(inkState.strokes)
    val density = LocalDensity.current.density.coerceAtLeast(0.5f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { val k = 1f - 0.02f * press.value; scaleX = k; scaleY = k }
            .drawBehind {
                drawPaperSheetBackground(brushes.xuanBrush, brushes.vignetteBrush)
            }
            .padding(horizontal = 36.dp, vertical = 22.dp),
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
                    sealTaken = { seal.stamps && canEnterWorld(inkState.strokes) },
                    onStamp = onStamp,
                    additions = { metrics ->
                        drawSheetAdditions(metrics, storyInk.at(story, told.value), seal.at, 1f + 0.25f * press.value)
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp)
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
                // Quiet invitation disappears on the first stroke and never blocks pointer input.
                if (mode == InkToolMode.DRAW && inkState.strokes.isEmpty() && inkState.activeStroke == null) Invitation()
            }
            SheetFooter(inkState = inkState, hasStrokes = hasStrokes, onEnter = onEnter)
        }
        // While the story writes itself a touch only finishes it.
        if (writing) {
            Box(Modifier.fillMaxSize().pointerInput(story) { detectTapGestures(onPress = { finishing.launch { told.snapTo(1f) } }) })
        }
        // A stamped sheet is finished: nothing on it changes any more, and a touch sends it on.
        if (seal.at != null) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onSkip() } })
    }
}

/** One quiet serif phrase and a self-drawing calligraphic line. */
@Composable
private fun Invitation() {
    val turn by rememberInfiniteTransition(label = "invite").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing)),
        label = "stroke",
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = UiText.INVITE,
            color = PaperSheetStyle.InkMuted,
            fontSize = 21.sp,
            fontFamily = FontFamily.Serif,
            fontWeight = FontWeight.Normal,
        )
        Canvas(modifier = Modifier.size(width = 168.dp, height = 40.dp)) {
            val drawn = (turn / 0.7f).coerceAtMost(1f)
            val fade = 1f - ((turn - 0.8f) / 0.2f).coerceIn(0f, 1f)
            var last = Offset(0f, size.height / 2)
            var tip = last
            for (i in 1..(48 * drawn).toInt()) {
                val t = i / 48f
                tip = Offset(size.width * t, size.height * (0.5f - 0.32f * sin(t * 2f * PI.toFloat()) * (1f - 0.45f * t)))
                drawLine(PaperSheetStyle.InkPrimary.copy(alpha = 0.50f * fade), last, tip, strokeWidth = (6.2f - 4.4f * t).dp.toPx(), cap = StrokeCap.Round)
                last = tip
            }
            drawCircle(PaperSheetStyle.SealVermilion.copy(alpha = fade), radius = 4.2.dp.toPx(), center = tip)
        }
    }
}

@Composable
private fun SheetHeader(inkState: FreeInkState, mode: InkToolMode) {
    Row(
        modifier = Modifier.fillMaxWidth().height(54.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = UiText.TITLE,
                color = PaperSheetStyle.InkMuted,
                fontSize = 19.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Normal,
            )
            if (mode == InkToolMode.EDIT) {
                Text(text = UiText.EDIT_HINT, color = PaperSheetStyle.SealVermilion.copy(alpha = 0.85f), fontSize = 14.sp, fontFamily = FontFamily.Serif)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            InkEdgeAction(
                label = UiText.DRAW,
                active = mode == InkToolMode.DRAW,
                accentColor = PaperSheetStyle.InkPrimary,
                enabled = true,
                onClick = { inkState.setMode(InkToolMode.DRAW); Log.i(TAG, "Mode switched to DRAW") },
            )
            InkEdgeAction(
                label = UiText.EDIT,
                active = mode == InkToolMode.EDIT,
                accentColor = PaperSheetStyle.SealVermilion,
                enabled = true,
                onClick = { inkState.setMode(InkToolMode.EDIT); Log.i(TAG, "Mode switched to EDIT") },
            )
        }
    }
}

@Composable
private fun SheetFooter(inkState: FreeInkState, hasStrokes: Boolean, onEnter: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(72.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            InkEdgeAction(
                label = UiText.UNDO,
                active = false,
                accentColor = PaperSheetStyle.InkPrimary,
                enabled = inkState.canUndo,
                onClick = {
                    val undone = inkState.undo()
                    Log.i(TAG, "Undo invoked (changed=$undone, strokes=${inkState.strokes.size}, rev=${inkState.revision})")
                },
            )
            InkEdgeAction(
                label = UiText.CLEAR,
                active = false,
                accentColor = PaperSheetStyle.InkPrimary,
                enabled = hasStrokes,
                onClick = { inkState.reset(); Log.i(TAG, "Reset cleared canvas to blank paper") },
            )
        }
        // Enter is a carved vermilion seal chop that breathes gently once a stroke exists.
        EnterSealButton(hasStrokes = hasStrokes, onClick = onEnter)
    }
}

/** Minimal borderless spatial edge action large enough for hand-controller pointing (88×52 dp hit box). */
@Composable
private fun InkEdgeAction(
    label: String,
    active: Boolean,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 88.dp, height = 52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) accentColor.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.34f),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = label,
                color = if (active) accentColor else PaperSheetStyle.PaperStoneText,
                fontSize = 17.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            )
            Box(
                modifier = Modifier
                    .width(if (active) 34.dp else 0.dp)
                    .height(2.dp)
                    .background(accentColor.copy(alpha = 0.85f), RoundedCornerShape(1.dp)),
            )
        }
    }
}

/** Carved vermilion seal stamp (`Enter`, 96×66 dp hit target for effortless spatial controller press). */
@Composable
private fun EnterSealButton(hasStrokes: Boolean, onClick: () -> Unit) {
    val breath by rememberInfiniteTransition(label = "enter").animateFloat(
        initialValue = 1f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(1150), RepeatMode.Reverse),
        label = "breath",
    )
    val density = LocalDensity.current.density.coerceAtLeast(0.5f)
    var sealLogged by remember { mutableStateOf(false) }
    val sealShape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .onGloballyPositioned { coords ->
                if (!sealLogged && coords.size.width > 0 && coords.size.height > 0) {
                    sealLogged = true
                    val p = coords.positionInRoot()
                    val cxDp = (p.x + coords.size.width * 0.5f) / density
                    val cyDp = (p.y + coords.size.height * 0.5f) / density
                    logDebugSealPlacement(cxDp, cyDp, ContractToWorldTransform.PAPER_PANEL_WIDTH_DP, ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP)
                }
            }
            .graphicsLayer {
                val k = if (hasStrokes) breath else 1f
                scaleX = k; scaleY = k
            }
            .size(width = 96.dp, height = 64.dp)
            .clip(sealShape)
            .background(if (hasStrokes) PaperSheetStyle.SealVermilion else PaperSheetStyle.PaperStone.copy(alpha = 0.6f))
            .border(
                width = 2.dp,
                color = if (hasStrokes) PaperSheetStyle.SealHighlight else PaperSheetStyle.MarginHairline,
                shape = sealShape,
            )
            .clickable(enabled = hasStrokes, onClick = onClick)
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = 1.dp,
                    color = if (hasStrokes) PaperSheetStyle.PaperWarmFallback.copy(alpha = 0.55f) else Color.Transparent,
                    shape = RoundedCornerShape(5.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = UiText.ENTER,
                color = if (hasStrokes) PaperSheetStyle.PaperWarmFallback else PaperSheetStyle.InkMuted.copy(alpha = 0.60f),
                fontSize = 19.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** The story's ink as far as it is written: whole strokes are kept, only the one under the brush is drawn anew. */
private class StoryInk {
    private val sheet by lazy { SumiInkSheet() }
    private var whole: List<InkStroke> = emptyList()

    fun at(story: List<InkStroke>, share: Float): ImageBitmap? {
        val shown = storyReveal(story, share)
        if (shown.isEmpty()) return null
        val last = shown.lastIndex
        val growing = shown[last].takeIf { it.points.size < story[last].points.size }
        val done = if (growing == null) shown.size else last
        if (done != whole.size) whole = story.subList(0, done).toList()
        sheet.sync(whole, growing)
        return sheet.imageBitmap
    }
}

private class SumiInkSheet(val width: Int = 1008, val height: Int = 492) {
    val engine = SumiInkEngine(width, height)
    val metrics = FreeInkCanvasMetrics(width.toFloat(), height.toFloat())
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val premulScratch = IntArray(width * height)
    val imageBitmap: ImageBitmap = bitmap.asImageBitmap()
    private var syncedIds: List<Long> = emptyList()
    private var syncedStrokesRef: List<InkStroke> = emptyList()

    fun sync(strokes: List<InkStroke>, active: InkStroke?) {
        var dirty: IntArray? = null
        if (strokes !== syncedStrokesRef) {
            val newIds = strokes.map { it.id }
            val appendedOne = newIds.size == syncedIds.size + 1 &&
                syncedIds.indices.all { newIds[it] == syncedIds[it] }
            if (appendedOne) {
                dirty = engine.commitActiveIfMatches(strokes.last(), metrics)
            } else {
                engine.rebuildCommitted(strokes, metrics)
                dirty = intArrayOf(0, 0, width, height)
            }
            syncedIds = newIds
            syncedStrokesRef = strokes
        }
        val activeDirty = engine.updateActive(active, metrics)
        if (activeDirty != null) {
            dirty = if (dirty == null) activeDirty else intArrayOf(
                minOf(dirty[0], activeDirty[0]),
                minOf(dirty[1], activeDirty[1]),
                maxOf(dirty[2], activeDirty[2]),
                maxOf(dirty[3], activeDirty[3]),
            )
        }
        if (dirty != null) uploadDirtyRect(dirty)
    }

    private fun uploadDirtyRect(rect: IntArray) {
        val x0 = rect[0].coerceIn(0, width)
        val y0 = rect[1].coerceIn(0, height)
        val x1 = rect[2].coerceIn(0, width)
        val y1 = rect[3].coerceIn(0, height)
        val w = x1 - x0
        val h = y1 - y0
        if (w <= 0 || h <= 0) return
        val src = engine.display
        for (y in y0 until y1) {
            val row = y * width
            for (x in x0 until x1) {
                premulScratch[row + x] = premultiplyArgb(src[row + x])
            }
        }
        bitmap.setPixels(premulScratch, y0 * width + x0, width, x0, y0, w, h)
    }
}

@Composable
private fun FreeInkCanvas(
    inkState: FreeInkState,
    @Suppress("UNUSED_PARAMETER") sumiBrush: ShaderBrush,
    onStrokeStart: () -> Unit,
    sealTaken: () -> Boolean,
    onStamp: (PaperSpot) -> Unit,
    additions: DrawScope.(FreeInkCanvasMetrics) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentSealTaken by rememberUpdatedState(sealTaken)
    val currentOnStamp by rememberUpdatedState(onStamp)
    var latestMetrics by remember { mutableStateOf(FreeInkCanvasMetrics(1008f, 492f)) }
    val currentMetrics by rememberUpdatedState(latestMetrics)
    val currentOnStrokeStart by rememberUpdatedState(onStrokeStart)
    var lastPointInputNanos by remember { mutableLongStateOf(0L) }
    val sheet = remember { SumiInkSheet(1008, 492) }

    Canvas(
        modifier = modifier.pointerInput(inkState) {
            handleFreeInkPointerInput(
                inkState = inkState,
                metricsProvider = { currentMetrics },
                onStrokeStart = { currentOnStrokeStart() },
                onPointEventNanos = { lastPointInputNanos = it },
                sealTaken = { currentSealTaken() },
                onStamp = { currentOnStamp(it) },
            )
        },
    ) {
        val metrics = FreeInkCanvasMetrics(size.width, size.height)
        latestMetrics = metrics

        @Suppress("UNUSED_VARIABLE")
        val rev = inkState.revision
        sheet.sync(inkState.strokes, inkState.activeStroke)

        drawMarginAndSeal(metrics)
        // Draw the unified physical sumi ink layer (zero hard rings, pixel-identical after lifting).
        drawImage(
            image = sheet.imageBitmap,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(sheet.width, sheet.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
        )
        additions(metrics)
        if (inkState.mode == InkToolMode.EDIT) {
            inkState.strokes.firstOrNull { it.id == inkState.selectedStrokeId }?.let { sel ->
                drawStrokeSelectionOverlay(sel, metrics, inkState.selectedPointIndex, inkState.isInteracting)
            }
        }
        inkState.activeStroke?.let { active ->
            if (lastPointInputNanos > 0L) {
                val latMs = (System.nanoTime() - lastPointInputNanos) / 1_000_000f
                if (latMs in 0f..500f && active.points.size % 12 == 1) {
                    Log.i(TAG, String.format(Locale.US, "ink_latency_ms=%.2f pts=%d", latMs, active.points.size))
                }
            }
        }
    }
}

private suspend fun PointerInputScope.handleFreeInkPointerInput(
    inkState: FreeInkState,
    metricsProvider: () -> FreeInkCanvasMetrics,
    onStrokeStart: () -> Unit,
    onPointEventNanos: (Long) -> Unit,
    sealTaken: () -> Boolean,
    onStamp: (PaperSpot) -> Unit,
) {
    val editHitRadiusPx = 56.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val metrics = metricsProvider()
        val downPaper = metrics.canvasToPaper(down.position)
        val downPress = down.pressure.takeIf { it.isFinite() && it > 0.05f } ?: 0.65f
        val downNs = System.nanoTime()
        // With the seal in hand the sheet takes no line: the stamp is set where and when the finger lifts.
        if (sealTaken()) {
            down.consume()
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                    if (!change.isConsumed) {
                        change.consume()
                        onStamp(PaperSpot(
                            (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                            (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f),
                        ))
                    }
                    break
                }
                change.consume()
            }
            return@awaitEachGesture
        }
        if (inkState.mode == InkToolMode.DRAW) {
            down.consume()
            onPointEventNanos(downNs)
            if (!inkState.beginStroke(downPaper, pressure = downPress, timeNanos = downNs)) return@awaitEachGesture
            onStrokeStart()
            var cancelled = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id }
                    if (change == null) {
                        cancelled = true
                        break
                    }
                    val tNs = System.nanoTime()
                    val prs = change.pressure.takeIf { it.isFinite() && it > 0.05f } ?: 0.65f
                    if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                        onPointEventNanos(tNs)
                        inkState.appendStrokePoint(metricsProvider().canvasToPaper(change.position), pressure = prs, timeNanos = tNs)
                        if (change.isConsumed) cancelled = true else change.consume()
                        break
                    }
                    onPointEventNanos(tNs)
                    inkState.appendStrokePoint(metricsProvider().canvasToPaper(change.position), pressure = prs, timeNanos = tNs)
                    change.consume()
                }
            } catch (t: Throwable) {
                cancelled = true; throw t
            } finally {
                val endNs = System.nanoTime()
                val c = inkState.endStroke(cancelled = cancelled, timeNanos = endNs)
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
