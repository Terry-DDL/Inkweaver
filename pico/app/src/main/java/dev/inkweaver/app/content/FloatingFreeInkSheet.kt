package dev.inkweaver.app.content

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import kotlinx.coroutines.launch
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.derivedStateOf
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import java.util.Locale

private const val TAG = "InkweaverFreeInk"
// The person's own lines alone for a second, then the story round them: four seconds in all.
private const val STORY_WAIT_MS = 1000
private const val STORY_MS = 3000
private const val PRESS_MS = 220
private const val WASH_MS = 400
/** Cached 2D tiled paper and sumi pigment brushes decoded once from app resources. */
internal data class InkPaperBrushes(
    val xuanBrush: ShaderBrush,
    val sumiBrush: ShaderBrush,
    val vignetteBrush: Brush,
)

/**
 * Floating deckle-edged Xuan paper sheet resting on dark wood. It is empty but for the drawing: the brush always draws,
 * and everything that is pressed stands on the desk below.
 */
@Composable
internal fun FloatingFreeInkSheet(
    inkState: FreeInkState,
    brushes: InkPaperBrushes,
    onCanvasBounds: (CanvasPanelBounds) -> Unit,
    onStrokeStart: () -> Unit = {},
    story: List<InkStroke> = emptyList(),
    marks: List<SealMark> = emptyList(),
    ended: Boolean = false,
    washed: InkStroke? = null,
    onSkip: () -> Unit = {},
    /** Not to be seen yet, but the pen already draws on it. */
    unseen: Boolean = false,
    /** The story was written before: a sheet taken up again shows it whole. */
    storyTold: Boolean = false,
) {
    val told = remember(story) { Animatable(if (storyTold) 1f else 0f) }
    LaunchedEffect(story) { told.animateTo(1f, tween(STORY_MS, delayMillis = STORY_WAIT_MS, easing = LinearEasing)) }
    val writing by remember(story) { derivedStateOf { story.isNotEmpty() && told.value < 1f } }
    val finishing = rememberCoroutineScope()
    val storyInk = remember(story) { StoryInk() }
    // The sheet gives a little under the stamp and the stamp settles.
    val press = remember { Animatable(0f) }
    LaunchedEffect(marks) {
        if (marks.isEmpty()) return@LaunchedEffect press.snapTo(0f)
        press.snapTo(1f)
        press.animateTo(0f, tween(PRESS_MS))
    }
    // The washed stroke runs down and fades.
    val washing = remember(washed) { Animatable(if (washed == null) 1f else 0f) }
    LaunchedEffect(washed) { washing.animateTo(1f, tween(WASH_MS, easing = LinearEasing)) }
    val washedInk = remember(washed) { washed?.let { StoryInk().at(listOf(it), 1f) } }
    // Both marks are on the sheet when it is first seen again: the sign that one was in that world.
    val shownMarks = marks
    val density = LocalDensity.current.density.coerceAtLeast(0.5f)
    // The whole sheet takes the pen, its margins too; the ink lies within the canvas, whose place and size these are.
    val canvasAt = remember { arrayOf(Offset.Zero) }
    val canvasMetrics = remember { arrayOf(FreeInkCanvasMetrics(1008f, 492f)) }
    var lastPointInputNanos by remember { mutableLongStateOf(0L) }
    val currentOnStrokeStart by rememberUpdatedState(onStrokeStart)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .alpha(if (unseen) 0f else 1f)
            .graphicsLayer { val k = 1f - 0.02f * press.value; scaleX = k; scaleY = k }
            .drawBehind {
                drawPaperSheetBackground(brushes.xuanBrush, brushes.vignetteBrush)
            }
            .pointerInput(inkState) {
                handleFreeInkPointerInput(
                    inkState = inkState,
                    metricsProvider = { canvasMetrics[0] },
                    originProvider = { canvasAt[0] },
                    onStrokeStart = { currentOnStrokeStart() },
                    onPointEventNanos = { lastPointInputNanos = it },
                )
            }
            .padding(horizontal = 36.dp, vertical = 22.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(Modifier.height(54.dp))
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                FreeInkCanvas(
                    inkState = inkState,
                    sumiBrush = brushes.sumiBrush,
                    onSize = { canvasMetrics[0] = it },
                    lastPointInputNanos = { lastPointInputNanos },
                    additions = { metrics ->
                        drawSheetAdditions(metrics, storyInk.at(story, told.value), shownMarks, 1f + 0.25f * press.value)
                        val run = washing.value
                        if (washedInk != null && run < 1f) {
                            drawImage(
                                washedInk,
                                dstOffset = IntOffset(0, (14.dp.toPx() * run * run).toInt()),
                                dstSize = IntSize(metrics.canvasWidth.toInt().coerceAtLeast(1), metrics.canvasHeight.toInt().coerceAtLeast(1)),
                                alpha = 1f - run,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = 4.dp)
                        .onGloballyPositioned { coords ->
                            val p = coords.positionInRoot()
                            val s = coords.size
                            canvasAt[0] = p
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
                Invitation()
            }
            Spacer(Modifier.height(72.dp))
        }
        // While the story writes itself a touch only finishes it.
        if (writing) {
            Box(Modifier.fillMaxSize().pointerInput(story) { detectTapGestures(onPress = { finishing.launch { told.snapTo(1f) } }) })
        }
        // A finished sheet takes no more lines, and a touch sends it on.
        if (ended && !writing) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onSkip() } })
    }
}

/** The first line of all, written on the empty paper from left to right, a square of vermilion for its full stop. */
@Composable
private fun Invitation() {
    val ink = remember { Animatable(0f) }
    val there = remember { Animatable(0f) }
    LaunchedEffect(SheetWords.show) {
        if (SheetWords.show) {
            ink.snapTo(0f)
            there.snapTo(1f)
            ink.animateTo(1f, tween((WRITE_S * 1000).toInt(), easing = LinearEasing))
        } else there.animateTo(0f, tween(WASH_MS))
    }
    if (there.value <= 0f) return
    val context = LocalContext.current
    val face = remember { AppFont.load(context); FontFamily(AppFont.face) }
    Row(
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier
            .graphicsLayer { alpha = there.value; val k = 1.08f - 0.08f * there.value; scaleX = k; scaleY = k; compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // The ink comes from the left with a soft edge.
                val soft = size.width * 0.12f
                val edge = ink.value * (size.width + soft)
                drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = edge - soft, endX = edge), blendMode = BlendMode.DstIn)
            },
    ) {
        Text(text = UiText.DRAW, color = PaperSheetStyle.InkPrimary, fontSize = 88.sp, fontFamily = face)
        Box(Modifier.padding(start = 14.dp, bottom = 26.dp).size(18.dp).background(PaperSheetStyle.SealVermilion))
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
    onSize: (FreeInkCanvasMetrics) -> Unit,
    lastPointInputNanos: () -> Long,
    additions: DrawScope.(FreeInkCanvasMetrics) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheet = remember { SumiInkSheet(1008, 492) }

    Canvas(modifier = modifier) {
        val metrics = FreeInkCanvasMetrics(size.width, size.height)
        onSize(metrics)

        @Suppress("UNUSED_VARIABLE")
        val rev = inkState.revision
        sheet.sync(inkState.strokes, inkState.activeStroke)

        drawMargin(metrics)
        // Draw the unified physical sumi ink layer (zero hard rings, pixel-identical after lifting).
        drawImage(
            image = sheet.imageBitmap,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(sheet.width, sheet.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1)),
        )
        additions(metrics)
        inkState.activeStroke?.let { active ->
            val inputNanos = lastPointInputNanos()
            if (inputNanos > 0L) {
                val latMs = (System.nanoTime() - inputNanos) / 1_000_000f
                if (latMs in 0f..500f && active.points.size % 12 == 1) {
                    Log.i(TAG, String.format(Locale.US, "ink_latency_ms=%.2f pts=%d", latMs, active.points.size))
                }
            }
        }
    }
}

/** Where on the paper the pen is at [onSheet]; in the margin round the canvas it is at the paper's nearest edge. */
internal fun penOnPaper(onSheet: Offset, canvasAt: Offset, canvas: FreeInkCanvasMetrics): PaperPoint =
    canvas.canvasToPaper(onSheet - canvasAt)

private suspend fun PointerInputScope.handleFreeInkPointerInput(
    inkState: FreeInkState,
    metricsProvider: () -> FreeInkCanvasMetrics,
    originProvider: () -> Offset,
    onStrokeStart: () -> Unit,
    onPointEventNanos: (Long) -> Unit,
) {
    awaitEachGesture {
        // What lies over the sheet (the story being written, a finished sheet) has consumed it.
        val down = awaitFirstDown()
        val downPaper = penOnPaper(down.position, originProvider(), metricsProvider())
        val downPress = down.pressure.takeIf { it.isFinite() && it > 0.05f } ?: 0.65f
        val downNs = System.nanoTime()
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
                    inkState.appendStrokePoint(penOnPaper(change.position, originProvider(), metricsProvider()), pressure = prs, timeNanos = tNs)
                    if (change.isConsumed) cancelled = true else change.consume()
                    break
                }
                onPointEventNanos(tNs)
                inkState.appendStrokePoint(penOnPaper(change.position, originProvider(), metricsProvider()), pressure = prs, timeNanos = tNs)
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
    }
}
