package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Shader
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MaterialTextureParameter
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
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
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.paint.WorldSkyGround
import dev.inkweaver.app.paint.WorldTextures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "InkweaverFreeInk"

private val PaperWarmFallback = Color(0xFFEFE7D8)
private val InkPrimary = Color(0xFF1A1816)
private val InkWashOuter = Color(0xFF332C25)
private val InkMuted = Color(0xFF62594D)
private val PaperStone = Color(0xFFE1D5C1)
private val PaperStoneText = Color(0xFF3B352D)
private val QuietEnterBg = Color(0xFF5A5248)
private val SealVermilion = Color(0xFFB33928)
private val PaperEdgeBorder = Color(0xFFCCBEAA)
private val MarginHairline = Color(0x2E5E4F3D)
private val ControlsBorder = Color(0x3D5E4F3D)

private const val CONTROLS_PANEL_WIDTH_DP = 440f
private const val CONTROLS_PANEL_HEIGHT_DP = 96f
private const val CONTROLS_PANEL_WIDTH_M = 0.54f

/**
 * Cached 2D tiled paper and sumi pigment brushes decoded once from the accepted IW-06A assets.
 */
private data class InkPaperBrushes(
    val xuanBrush: ShaderBrush,
    val sumiBrush: ShaderBrush,
    val vignetteBrush: Brush,
)

private fun buildTiledShaderBrush(bitmap: Bitmap, scale: Float): ShaderBrush {
    val shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    val matrix = Matrix().apply { setScale(scale, scale) }
    shader.setLocalMatrix(matrix)
    return ShaderBrush(shader)
}

/**
 * Inkweaver IW-06B stage ("Free ink — enter a living ink artwork"):
 * - Cold-starts on blank warm Xuan paper textured with `ink_material_xuan.png`.
 * - Minimal Draw/Edit distinction: Draw creates ordered freehand strokes rendered with
 *   restrained wet bleed, variable-width textured sumi pigment (`ink_material_sumi.png`),
 *   and delicate dry-bristle character. Canonical [FreeInkState] data is unchanged.
 * - Enter unfolds the complete authored multi-stroke artwork into a serene, subject-neutral
 *   spatial ink-wash atmosphere driven solely by the canonical stroke store.
 */
/**
 * Pure-Kotlin freshness gate that prevents any scene built for an outdated drawing revision from
 * being stored or reused after a new stroke, Undo, or Reset.
 */
internal class PreparedSceneCache<T> {
    private var entryRevision: Int? = null
    private var entryValue: T? = null

    val revision: Int? get() = entryRevision

    /**
     * Stores [value] only when [builtForRevision] still matches [currentRevision] and the paper
     * has strokes. Returns any displaced or rejected value so the caller can release its resources.
     */
    fun storeIfCurrent(
        builtForRevision: Int,
        currentRevision: Int,
        hasStrokes: Boolean,
        value: T,
    ): T? {
        if (!hasStrokes || builtForRevision != currentRevision) {
            return value
        }
        val previous = entryValue
        entryRevision = builtForRevision
        entryValue = value
        return previous
    }

    /**
     * Consumes and returns `(hit, staleToDispose)`. A cached scene is returned ONLY when its
     * revision matches [requestedRevision]; any mismatched entry is cleared and returned for disposal.
     */
    fun takeIfMatches(requestedRevision: Int): Pair<T?, T?> {
        val current = entryValue
        val rev = entryRevision
        entryValue = null
        entryRevision = null
        return if (current != null && rev == requestedRevision) {
            current to null
        } else {
            null to current
        }
    }

    /** Clears the cache (e.g. on Reset, empty canvas, or dispose) and returns the removed value. */
    fun clear(): T? {
        val previous = entryValue
        entryValue = null
        entryRevision = null
        return previous
    }
}

/** Exact `FreeInkCanvas` bounds inside the `1080 × 680` panel for 1:1 proxy alignment. */
private data class CanvasPanelBounds(
    val left: Float = 36f,
    val top: Float = 96f,
    val width: Float = 1008f,
    val height: Float = 492f,
)

internal fun canEnterWorld(strokes: List<InkStroke>): Boolean = strokes.isNotEmpty()

/**
 * Renders the current Xuan paper and drawn strokes onto a `1080 × 680` proxy bitmap matching
 * the real `AttachmentPanelComponent` layout, stroke widths, wet bleed, margin hairline, and seal
 * so the swap is seamless in both directions.
 */
private fun renderPaperProxyBitmap(
    xuanBmp: Bitmap,
    strokes: List<InkStroke>,
    canvasBounds: CanvasPanelBounds,
    w: Int = 1080,
    h: Int = 680,
): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(out)
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(0xEF, 0xE7, 0xD8)
    }
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
    val shader = BitmapShader(xuanBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
        setLocalMatrix(Matrix().apply { setScale(0.58f, 0.58f) })
    }
    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader })

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = android.graphics.Color.rgb(0xCC, 0xBE, 0xAA)
    }
    canvas.drawRect(1.5f, 1.5f, w - 1.5f, h - 1.5f, borderPaint)

    val metrics = FreeInkCanvasMetrics(canvasBounds.width, canvasBounds.height)
    val ox = canvasBounds.left
    val oy = canvasBounds.top
    val tl = metrics.paperRectTopLeft()
    val sz = metrics.paperRectSize()

    // Subtle margin hairline matching FreeInkCanvas.
    canvas.drawRoundRect(
        ox + tl.x, oy + tl.y, ox + tl.x + sz.width, oy + tl.y + sz.height, 8f, 8f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
            color = android.graphics.Color.argb(0x2E, 0x5E, 0x4F, 0x3D)
        },
    )

    // Matching vermilion seal chop.
    val sealW = 18f; val sealH = 24f
    val sealLeft = ox + tl.x + sz.width - sealW - 14f
    val sealTop = oy + tl.y + sz.height - sealH - 12f
    canvas.drawRoundRect(
        sealLeft, sealTop, sealLeft + sealW, sealTop + sealH, 2.5f, 2.5f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(26, 0xB3, 0x39, 0x28) },
    )
    val sealLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
        color = android.graphics.Color.argb(192, 0xB3, 0x39, 0x28)
    }
    canvas.drawRoundRect(sealLeft, sealTop, sealLeft + sealW, sealTop + sealH, 2.5f, 2.5f, sealLine)
    canvas.drawLine(sealLeft + 4.5f, sealTop + 7.5f, sealLeft + sealW - 4.5f, sealTop + 7.5f, sealLine)
    canvas.drawLine(sealLeft + sealW * 0.5f, sealTop + 7.5f, sealLeft + sealW * 0.5f, sealTop + sealH - 5.5f, sealLine)
    canvas.drawLine(sealLeft + 5f, sealTop + 15.5f, sealLeft + sealW - 5f, sealTop + 15.5f, sealLine)

    // Match FreeInkCanvas Pass 1 (soft wet bleed) + Pass 2 (slim sumi core).
    val bleedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 12.5f
        color = android.graphics.Color.argb(36, 0x33, 0x2C, 0x25)
    }
    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 5.2f
        color = android.graphics.Color.argb(228, 0x26, 0x22, 0x1E)
    }
    for (stroke in strokes) {
        if (stroke.points.isEmpty()) continue
        if (stroke.points.size == 1) {
            val pt = metrics.paperToCanvas(stroke.points[0])
            canvas.drawCircle(ox + pt.x, oy + pt.y, 10.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(36, 0x33, 0x2C, 0x25) })
            canvas.drawCircle(ox + pt.x, oy + pt.y, 4.6f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(228, 0x26, 0x22, 0x1E) })
        } else {
            val path = AndroidPath()
            stroke.points.forEachIndexed { i, pt ->
                val c = metrics.paperToCanvas(pt)
                if (i == 0) path.moveTo(ox + c.x, oy + c.y) else path.lineTo(ox + c.x, oy + c.y)
            }
            canvas.drawPath(path, bleedPaint)
            canvas.drawPath(path, corePaint)
        }
    }
    return out
}

/**
 * Renders soft ink halos soaking outward directly from the user's own drawn strokes while Enter
 * waits for GPU upload. RGB stays fixed sumi ink everywhere with unpremultiplied alpha.
 */
private fun renderInkSpreadOverlayBitmap(
    strokes: List<InkStroke>,
    canvasBounds: CanvasPanelBounds,
    w: Int = 540,
    h: Int = 340,
): Bitmap {
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(out)
    val sx = w.toFloat() / 1080f
    val sy = h.toFloat() / 680f
    val metrics = FreeInkCanvasMetrics(canvasBounds.width * sx, canvasBounds.height * sy)
    val ox = canvasBounds.left * sx
    val oy = canvasBounds.top * sy

    val passes = listOf(
        54f to 28,
        32f to 46,
        16f to 68,
    )
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for ((sw, alpha) in passes) {
        paint.strokeWidth = sw
        paint.color = android.graphics.Color.argb(alpha, 0x24, 0x20, 0x1C)
        for (stroke in strokes) {
            if (stroke.points.isEmpty()) continue
            if (stroke.points.size == 1) {
                val pt = metrics.paperToCanvas(stroke.points[0])
                canvas.drawCircle(ox + pt.x, oy + pt.y, sw * 0.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = paint.color })
            } else {
                val path = AndroidPath()
                stroke.points.forEachIndexed { i, pt ->
                    val c = metrics.paperToCanvas(pt)
                    if (i == 0) path.moveTo(ox + c.x, oy + c.y) else path.lineTo(ox + c.x, oy + c.y)
                }
                canvas.drawPath(path, paint)
            }
        }
    }
    out.isPremultiplied = false
    return out
}

/** Tiny blank transparent texture placeholder before the user's stroke-spread overlay is uploaded. */
private fun buildInkWaitWashBitmap(size: Int = 16): Bitmap =
    Bitmap.createBitmap(IntArray(size * size), size, size, Bitmap.Config.ARGB_8888).apply {
        isPremultiplied = false
    }

@Composable
fun HomeStage(
    inkState: FreeInkState = rememberFreeInkState(),
) {
    val context = LocalContext.current
    var isEntered by remember { mutableStateOf(false) }
    var entrySnapshot by remember { mutableStateOf<FreeInkEntrySnapshot?>(null) }
    var worldOpacity by remember { mutableFloatStateOf(0f) }
    var paperOpacity by remember { mutableFloatStateOf(1f) }
    var inkWaitProgress by remember { mutableFloatStateOf(0f) }
    var bloomProgress by remember { mutableFloatStateOf(0f) }
    var swellScaleZ by remember { mutableFloatStateOf(0.04f) }
    var sharedReady by remember { mutableStateOf(false) }
    var moverTimeSec by remember { mutableFloatStateOf(0f) }
    var proxyActive by remember { mutableStateOf(false) }
    var isReturning by remember { mutableStateOf(false) }

    val timeline = remember { EnterWorldTimeline() }
    val worldController = remember { WorldSceneController() }
    val sceneCache = remember { PreparedSceneCache<PreparedKitScene>() }
    val paperProxyTexHolder = remember { arrayOfNulls<TextureResource>(1) }
    val paperWaitTexHolder = remember { arrayOfNulls<TextureResource>(1) }
    val paperProxyMeshHolder = remember { arrayOfNulls<MeshResource>(1) }
    val paperProxyMatHolder = remember { arrayOfNulls<UnlitMaterial>(1) }
    val paperWaitMatHolder = remember { arrayOfNulls<UnlitMaterial>(1) }
    val paperProxyEntityHolder = remember { arrayOfNulls<Entity>(1) }
    val paperWaitEntityHolder = remember { arrayOfNulls<Entity>(1) }
    val canvasBoundsHolder = remember { arrayOf(CanvasPanelBounds()) }
    val proxySampler = remember { WorldTextures.makeClampSampler() }
    val proxyDrawOrder = remember { DrawOrderGroup.create() }

    val xuanBmpForProxy = remember(context) {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        requireNotNull(
            BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts)
        ) { "Failed to decode R.drawable.ink_material_xuan" }
    }

    // Pre-warm shared textures, default DAWN/SUN sky, DAWN/WATER ground, and ripples once.
    LaunchedEffect(Unit) {
        val sharedAssets = worldController.prepareSharedAssets(context)
        val queue = worldController.buildSharedUploadQueue(sharedAssets)
        var maxMs = 0L
        var slowest = "none"
        while (queue.isNotEmpty()) {
            withFrameNanos { }
            val (nm, ns) = PaintedBatchRenderer.drainQueueStep(queue, budgetMs = 18L, maxMs, slowest)
            maxMs = nm
            slowest = ns
        }
        sharedReady = true
        Log.i(TAG, "Shared world assets ready (max_main_block_ms=$maxMs slowest=$slowest)")
    }

    // Build ahead: ONLY run after Return finishes and the user is actually idle on paper
    // (never during RETURNING, where background allocations stall Return frames).
    val currentRev = inkState.revision
    LaunchedEffect(currentRev, isEntered, isReturning, sharedReady) {
        if (isEntered || isReturning || !sharedReady) return@LaunchedEffect
        val strokesCopy = inkState.strokes.toList()
        if (strokesCopy.isEmpty()) {
            sceneCache.clear()?.recycleUnusedBitmaps()
            return@LaunchedEffect
        }
        if (sceneCache.revision == currentRev) return@LaunchedEffect
        delay(350L)
        val cancel = CancelCheck { !isActive }
        val built = try {
            worldController.prepareDrawingScene(strokesCopy, cancel)
        } catch (_: CancellationException) {
            null
        }
        if (built != null) {
            val toRecycle = sceneCache.storeIfCurrent(
                builtForRevision = currentRev,
                currentRevision = inkState.revision,
                hasStrokes = inkState.strokes.isNotEmpty() && isActive,
                value = built,
            )
            toRecycle?.recycleUnusedBitmaps()
            if (toRecycle !== built) {
                Log.i(TAG, "build_ahead_ready rev=$currentRev build_ms=${built.buildMs} tris=${built.totalTris}")
            }
        }
    }

    // Enter / Return orchestration driven by EnterWorldTimeline:
    // Strictly ordered: everything uploaded -> fade (using 3D paper proxy) -> swell -> hold -> bloom.
    LaunchedEffect(isEntered, entrySnapshot) {
        if (isEntered) {
            val snap = entrySnapshot ?: return@LaunchedEffect
            val enterStartMs = SystemClock.elapsedRealtime()
            timeline.onEnter()
            val gen = timeline.generation
            proxyActive = true
            worldOpacity = timeline.worldOpacity
            paperOpacity = timeline.paperOpacity
            inkWaitProgress = timeline.inkWaitProgress
            bloomProgress = timeline.bloomProgress
            swellScaleZ = timeline.swellScaleZ

            // Upload 1:1 Xuan paper + strokes proxy AND stroke-spread wait overlay immediately.
            val bounds = canvasBoundsHolder[0]
            val proxyBmp = renderPaperProxyBitmap(xuanBmpForProxy, snap.strokes, bounds)
            paperProxyTexHolder[0]?.close()
            val newProxyTex = WorldTextures.uploadBitmap(proxyBmp, "inkweaver_paper_proxy", global = true)
            paperProxyTexHolder[0] = newProxyTex
            paperProxyMatHolder[0]?.setBaseColorTextureParameter(
                MaterialTextureParameter(newProxyTex, proxySampler),
            )

            val spreadBmp = renderInkSpreadOverlayBitmap(snap.strokes, bounds)
            paperWaitTexHolder[0]?.close()
            val newSpreadTex = WorldTextures.uploadBitmap(spreadBmp, "inkweaver_paper_spread", global = true, premultiplied = false)
            paperWaitTexHolder[0] = newSpreadTex
            paperWaitMatHolder[0]?.setBaseColorTextureParameter(
                MaterialTextureParameter(newSpreadTex, proxySampler),
            )

            var prepared: PreparedKitScene? = null
            var uploadQueue = ArrayDeque<UploadTask>()
            var cacheHit = false
            var buildCancelled = false
            try {
                while (!worldController.isSharedReady) {
                    withFrameNanos { }
                }
                val (cachedHit, stale) = sceneCache.takeIfMatches(snap.sourceRevision)
                stale?.recycleUnusedBitmaps()
                if (cachedHit != null) {
                    prepared = cachedHit
                    cacheHit = true
                } else {
                    val cancel = CancelCheck { !isActive }
                    prepared = worldController.prepareDrawingScene(snap.strokes, cancel)
                }
                if (prepared != null && isActive) {
                    uploadQueue = worldController.beginMountScene(prepared)
                }
            } catch (_: CancellationException) {
                buildCancelled = true
                prepared?.recycleUnusedBitmaps()
                worldController.releaseDynamicWorld()
                return@LaunchedEffect
            }

            if (buildCancelled || !isActive) {
                prepared?.recycleUnusedBitmaps()
                worldController.releaseDynamicWorld()
                return@LaunchedEffect
            }

            val uploadStartMs = SystemClock.elapsedRealtime()
            var enterMaxMs = 0L
            var enterSlowest = "none"
            var lastNanos = 0L
            var uploadedLogged = false
            var spreadLogged = false
            var completeLogged = false

            while (isActive) {
                val now = withFrameNanos { it }
                if (uploadQueue.isNotEmpty()) {
                    val (nm, ns) = PaintedBatchRenderer.drainQueueStep(uploadQueue, budgetMs = 18L, enterMaxMs, enterSlowest)
                    enterMaxMs = nm
                    enterSlowest = ns
                }
                if (uploadQueue.isEmpty() && !timeline.isUploaded) {
                    if (timeline.onWorldUploaded(gen) && !uploadedLogged) {
                        uploadedLogged = true
                        val nowMs = SystemClock.elapsedRealtime()
                        val totalMs = nowMs - enterStartMs
                        val uploadMs = nowMs - uploadStartMs
                        Log.i(
                            TAG,
                            "enter_to_solid_ms=$totalMs build_ms=${prepared?.buildMs ?: 0} " +
                                "upload_ms=$uploadMs cache_hit=$cacheHit " +
                                "sculp_tris=${prepared?.totalTris ?: 0} steady_tris=${worldController.activeSteadyTris} " +
                                "peak_bloom_tris=${worldController.activePeakBloomTris} " +
                                "draw_calls=${worldController.activeDrawCalls} " +
                                "max_main_block_ms=$enterMaxMs slowest_sdk_call=$enterSlowest",
                        )
                    }
                }
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val prevPhase = timeline.phase
                    timeline.tick(dt)
                    moverTimeSec += dt
                    worldOpacity = timeline.worldOpacity
                    paperOpacity = timeline.paperOpacity
                    inkWaitProgress = timeline.inkWaitProgress
                    swellScaleZ = timeline.swellScaleZ
                    bloomProgress = timeline.bloomProgress
                    if (prevPhase == EnterWorldTimeline.Phase.SWELL_AND_HOLD && timeline.phase == EnterWorldTimeline.Phase.BLOOMING && !spreadLogged) {
                        spreadLogged = true
                        Log.i(TAG, "bloom_spread_start mounted_s=${timeline.mountedElapsedSec}")
                    }
                    if (timeline.phase == EnterWorldTimeline.Phase.STEADY && !completeLogged) {
                        completeLogged = true
                        Log.i(TAG, "bloom_complete mounted_s=${timeline.mountedElapsedSec}")
                    }
                }
                lastNanos = now
            }
        } else {
            if (timeline.isActiveWorld) {
                isReturning = true
                proxyActive = true
                inkWaitProgress = 0f
                timeline.onReturn()
                var lastNanos = 0L
                while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
                    val now = withFrameNanos { it }
                    if (lastNanos != 0L) {
                        val rawDt = (now - lastNanos) / 1_000_000_000f
                        timeline.tick(rawDt)
                        worldOpacity = timeline.worldOpacity
                        paperOpacity = timeline.paperOpacity
                        inkWaitProgress = 0f
                        swellScaleZ = timeline.swellScaleZ
                        bloomProgress = timeline.bloomProgress
                    }
                    lastNanos = now
                }
            }
            isReturning = false
            worldOpacity = 0f
            paperOpacity = 1f
            inkWaitProgress = 0f
            bloomProgress = 0f
            swellScaleZ = 0.04f
            proxyActive = false
            worldController.releaseDynamicWorld()
        }
    }

    val paperBrushes = remember(context) {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val xuanBmp = requireNotNull(
            BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts)
        ) { "Failed to decode R.drawable.ink_material_xuan" }
        val sumiBmp = requireNotNull(
            BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_sumi, opts)
        ) { "Failed to decode R.drawable.ink_material_sumi" }
        InkPaperBrushes(
            xuanBrush = buildTiledShaderBrush(xuanBmp, scale = 0.58f),
            sumiBrush = buildTiledShaderBrush(sumiBmp, scale = 0.42f),
            vignetteBrush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.72f to Color(0x045A4832),
                    1.0f to Color(0x1452412C),
                ),
            ),
        )
    }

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

    val scenePlaceholder = remember { Unit }

    val paperPanel = attachmentPanelComponent(
        size = panelSize(
            ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp,
            ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp,
        )
    ) {
        FloatingFreeInkSheet(
            inkState = inkState,
            brushes = paperBrushes,
            onCanvasBounds = { canvasBoundsHolder[0] = it },
            onEnter = {
                if (!canEnterWorld(inkState.strokes)) return@FloatingFreeInkSheet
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
            sceneCache.clear()?.recycleUnusedBitmaps()
            paperProxyMatHolder[0]?.close(); paperProxyMatHolder[0] = null
            paperWaitMatHolder[0]?.close(); paperWaitMatHolder[0] = null
            paperProxyMeshHolder[0]?.close(); paperProxyMeshHolder[0] = null
            paperProxyTexHolder[0]?.close(); paperProxyTexHolder[0] = null
            paperWaitTexHolder[0]?.close(); paperWaitTexHolder[0] = null
            worldController.release()
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            paperEntity.components[TransformComponent::class.java]?.apply {
                val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
                setPosition(Vector3(c.x, c.y, c.z))
                setScaleVector(Vector3(paperBaseScale))
            }
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, -10f, 5f))
                setScaleVector(Vector3(0.001f))
            }

            // Ordinary 3D quad used to fade the Xuan paper smoothly without AttachmentPanel cutouts.
            val quadData = WorldSkyGround.buildPaperProxyQuad(
                ContractToWorldTransform.PAPER_PANEL_WIDTH_M,
                ContractToWorldTransform.PAPER_PANEL_HEIGHT_M,
            )
            val quadMesh = PaintedBatchRenderer.uploadMesh(quadData, "inkweaver_paper_proxy_quad")
            val proxyMat = PaintedBatchRenderer.makeMaterial(
                tex = null,
                sampler = proxySampler,
                blending = BlendingMode.TRANSPARENT,
                culling = MaterialCullingMode.NONE,
                depthWrite = false,
                opacity = 0f,
            )
            val proxyEnt = ModelEntity(quadMesh, proxyMat).apply {
                setName("InkPaperProxyQuad")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(proxyDrawOrder, 100)
                components[ModelComponent::class.java]?.isVisible = false
            }

            val waitBmp = buildInkWaitWashBitmap()
            val waitTex = WorldTextures.uploadBitmap(waitBmp, "inkweaver_paper_wait_wash", global = true, premultiplied = false)
            val waitMat = PaintedBatchRenderer.makeMaterial(
                tex = waitTex,
                sampler = proxySampler,
                blending = BlendingMode.TRANSPARENT,
                culling = MaterialCullingMode.NONE,
                depthWrite = false,
                opacity = 0f,
            )
            val waitEnt = ModelEntity(quadMesh, waitMat).apply {
                setName("InkPaperWaitWash")
                components[OpacityControllerComponent::class.java] = OpacityControllerComponent(0f)
                components[DrawOrderGroupComponent::class.java] = DrawOrderGroupComponent(proxyDrawOrder, 101)
                components[ModelComponent::class.java]?.isVisible = false
            }

            paperProxyMeshHolder[0] = quadMesh
            paperProxyMatHolder[0] = proxyMat
            paperProxyEntityHolder[0] = proxyEnt
            paperWaitTexHolder[0] = waitTex
            paperWaitMatHolder[0] = waitMat
            paperWaitEntityHolder[0] = waitEnt

            content.addEntity(worldController.rootEntity)
            content.addEntity(proxyEnt)
            content.addEntity(waitEnt)
            content.addEntity(paperEntity)
            content.addEntity(enteredControlsEntity)
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "Mounted Inkweaver stage (paperBaseScale=%.4f, naturalW=%.3fm)",
                    paperBaseScale,
                    paperNaturalWidthM,
                ),
            )
        },
        update = { _, _ ->
            val w = worldOpacity.coerceIn(0f, 1f)
            val pAlpha = paperOpacity.coerceIn(0f, 1f)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

            // Never render AttachmentPanelComponent at partial opacity in front of the 3D world:
            // swap immediately to the 3D paper proxy quad on Enter and swap back only when world == 0.
            val showRealPanel = !proxyActive && w <= 0.005f
            paperEntity.components[OpacityControllerComponent::class.java]?.opacity = if (showRealPanel) 1f else 0f
            paperEntity.components[TransformComponent::class.java]?.apply {
                if (showRealPanel) {
                    setPosition(Vector3(c.x, c.y, c.z))
                    setScaleVector(Vector3(paperBaseScale))
                } else {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                }
            }

            val showProxy = proxyActive && pAlpha > 0.005f
            paperProxyEntityHolder[0]?.let { ent ->
                ent.components[ModelComponent::class.java]?.isVisible = showProxy
                ent.components[OpacityControllerComponent::class.java]?.opacity = if (showProxy) pAlpha else 0f
                paperProxyMatHolder[0]?.setOpacity(if (showProxy) pAlpha else 0f)
                if (showProxy) {
                    PaintedBatchRenderer.setTransform(
                        ent,
                        pos = Vector3(c.x, c.y, c.z - w * 0.45f),
                        scale = Vector3(1f - 0.14f * w),
                    )
                }
            }

            val waitVisible = showProxy &&
                timeline.phase == EnterWorldTimeline.Phase.ENTERING_BUILD &&
                inkWaitProgress > 0.01f &&
                w <= 0.01f
            paperWaitEntityHolder[0]?.let { ent ->
                val wa = if (waitVisible) {
                    (0.28f + 0.62f * sin(inkWaitProgress.coerceIn(0f, 1f) * PI.toFloat()).coerceIn(0f, 1f))
                } else 0f
                ent.components[ModelComponent::class.java]?.isVisible = wa > 0.01f
                ent.components[OpacityControllerComponent::class.java]?.opacity = wa
                paperWaitMatHolder[0]?.setOpacity(wa)
                if (wa > 0.01f) {
                    PaintedBatchRenderer.setTransform(
                        ent,
                        pos = Vector3(c.x, c.y, c.z + 0.004f),
                        scale = Vector3.ONE,
                    )
                }
            }

            if (sharedReady) {
                worldController.applyState(bloomProgress, w, swellScaleZ)
                worldController.updateMovers(moverTimeSec)
            }

            // Return bar snaps straight to opacity 1.0 once world is solid, and offscreen immediately on Return.
            val showControls = isEntered && w >= 0.99f
            enteredControlsEntity.components[OpacityControllerComponent::class.java]?.opacity = if (showControls) 1f else 0f
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                if (showControls) {
                    setPosition(Vector3(0f, 0.88f, -1.65f))
                    setScaleVector(Vector3(controlsBaseScale))
                } else {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                }
            }
        },
    )
}

@Composable
private fun EnteredControlsBar(
    onReturn: () -> Unit,
    onReset: () -> Unit,
) {
    // Fill the entire rectangular AttachmentPanelComponent corner-to-corner with opaque colour
    // so dark room pixels can never peek through rounded transparent corners.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PaperWarmFallback)
            .border(1.5.dp, ControlsBorder)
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
    brushes: InkPaperBrushes,
    onCanvasBounds: (CanvasPanelBounds) -> Unit,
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
            .drawBehind {
                drawRect(brush = brushes.xuanBrush)
                drawRect(brush = brushes.vignetteBrush)
                drawRoundRect(
                    color = PaperEdgeBorder,
                    cornerRadius = CornerRadius(20.dp.toPx(), 20.dp.toPx()),
                    style = Stroke(width = 3.dp.toPx()),
                )
                val inset = 12.dp.toPx()
                drawRoundRect(
                    color = MarginHairline,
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
            val density = LocalDensity.current.density.coerceAtLeast(0.5f)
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
                    enabled = hasStrokes,
                    size = ButtonDefaults.buttonSize(width = 168.dp, height = 54.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hasStrokes) SealVermilion else PaperStone,
                        contentColor = if (hasStrokes) PaperWarmFallback else InkMuted.copy(alpha = 0.65f),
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
    sumiBrush: ShaderBrush,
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

        val paperTopLeft = metrics.paperRectTopLeft()
        val paperSize = metrics.paperRectSize()

        // Delicate paper margin hairline (no grid, no horizon line, no template).
        drawRoundRect(
            color = MarginHairline,
            topLeft = paperTopLeft,
            size = paperSize,
            cornerRadius = CornerRadius(8f, 8f),
            style = Stroke(width = 1.4f),
        )

        // Quiet non-interactive vermilion seal chop anchoring the lower-right paper margin.
        val sealW = 18f
        val sealH = 24f
        val sealLeft = paperTopLeft.x + paperSize.width - sealW - 14f
        val sealTop = paperTopLeft.y + paperSize.height - sealH - 12f
        drawRoundRect(
            color = SealVermilion.copy(alpha = 0.10f),
            topLeft = Offset(sealLeft, sealTop),
            size = Size(sealW, sealH),
            cornerRadius = CornerRadius(2.5f, 2.5f),
        )
        drawRoundRect(
            color = SealVermilion.copy(alpha = 0.78f),
            topLeft = Offset(sealLeft, sealTop),
            size = Size(sealW, sealH),
            cornerRadius = CornerRadius(2.5f, 2.5f),
            style = Stroke(width = 1.9f),
        )
        drawLine(
            color = SealVermilion.copy(alpha = 0.72f),
            start = Offset(sealLeft + 4.5f, sealTop + 7.5f),
            end = Offset(sealLeft + sealW - 4.5f, sealTop + 7.5f),
            strokeWidth = 1.4f,
        )
        drawLine(
            color = SealVermilion.copy(alpha = 0.72f),
            start = Offset(sealLeft + sealW * 0.5f, sealTop + 7.5f),
            end = Offset(sealLeft + sealW * 0.5f, sealTop + sealH - 5.5f),
            strokeWidth = 1.4f,
        )
        drawLine(
            color = SealVermilion.copy(alpha = 0.66f),
            start = Offset(sealLeft + 5f, sealTop + 15.5f),
            end = Offset(sealLeft + sealW - 5f, sealTop + 15.5f),
            strokeWidth = 1.3f,
        )

        // Render completed strokes in exact authored order.
        for (stroke in completedStrokes) {
            val isSelected = mode == InkToolMode.EDIT && stroke.id == selectedStrokeId
            drawInkStroke(
                stroke = stroke,
                metrics = metrics,
                sumiBrush = sumiBrush,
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
                sumiBrush = sumiBrush,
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
    sumiBrush: ShaderBrush,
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
            color = InkWashOuter.copy(alpha = 0.14f),
            radius = 10.5f,
            center = center,
        )
        drawCircle(
            brush = sumiBrush,
            radius = 5.4f,
            center = center,
            alpha = 0.96f,
        )
        drawCircle(
            color = InkPrimary.copy(alpha = 0.45f),
            radius = 2.8f,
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

    val canvasPts = ArrayList<Offset>(pts.size)
    for (p in pts) {
        canvasPts.add(metrics.paperToCanvas(p))
    }
    val path = buildSmoothStrokePath(pts, metrics)

    if (highlightSelected) {
        drawPath(
            path = path,
            color = SealVermilion.copy(alpha = if (isDragging) 0.24f else 0.16f),
            style = Stroke(width = 17f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }

    // Pass 1: Soft wet ink bleed absorbed into the Xuan paper fibers.
    drawPath(
        path = path,
        color = InkWashOuter.copy(alpha = 0.14f),
        style = Stroke(width = 12.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // Pass 2: Restrained variable-width calligraphic sumi body textured with ink_material_sumi.
    val ribbonPath = buildCalligraphicRibbonPath(canvasPts)
    if (ribbonPath != null) {
        drawPath(
            path = ribbonPath,
            brush = sumiBrush,
            alpha = 0.94f,
        )
        // Soft rounded tip seals so short marks never look square-ended.
        drawCircle(brush = sumiBrush, radius = 2.0f, center = canvasPts.first(), alpha = 0.90f)
        drawCircle(brush = sumiBrush, radius = 1.9f, center = canvasPts.last(), alpha = 0.90f)
    } else {
        drawPath(
            path = path,
            brush = sumiBrush,
            style = Stroke(width = 5.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            alpha = 0.94f,
        )
    }

    // Pass 3: Delicate dry-bristle offset hairline along stroke normal for hand-brushed character.
    val bristlePath = buildOffsetBristlePath(canvasPts, offsetPx = 1.9f)
    if (bristlePath != null) {
        drawPath(
            path = bristlePath,
            brush = sumiBrush,
            style = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            alpha = 0.26f,
        )
    }

    if (highlightSelected && selectedPointIndex != null) {
        val idx = selectedPointIndex.coerceIn(0, pts.lastIndex)
        val anchor = canvasPts[idx]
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

/**
 * Builds a closed variable-width polygon ribbon directly around canonical screen-space stroke
 * points without altering stroke geometry or position. Kept slim (half-width 1.6..3.9 px) so
 * closely spaced marks and crisp corners never merge.
 */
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
    var lastNx = 0f
    var lastNy = -1f

    for (i in 0 until n) {
        val prev = points[(i - 1).coerceAtLeast(0)]
        val curr = points[i]
        val next = points[(i + 1).coerceAtMost(n - 1)]
        val tx = next.x - prev.x
        val ty = next.y - prev.y
        val tLen = sqrt(tx * tx + ty * ty)
        val nx: Float
        val ny: Float
        if (tLen > 1e-4f) {
            nx = -ty / tLen
            ny = tx / tLen
            lastNx = nx
            lastNy = ny
        } else {
            nx = lastNx
            ny = lastNy
        }

        val u = arcLens[i] / totalLen
        val taper = sin(PI * u).toFloat().coerceIn(0f, 1f).pow(0.55f)
        val cornerScale = if (i in 1 until n - 1) {
            val ax = curr.x - prev.x
            val ay = curr.y - prev.y
            val bx = next.x - curr.x
            val by = next.y - curr.y
            val al = sqrt(ax * ax + ay * ay)
            val bl = sqrt(bx * bx + by * by)
            if (al > 1e-4f && bl > 1e-4f) {
                val dot = ((ax * bx + ay * by) / (al * bl)).coerceIn(-1f, 1f)
                0.68f + 0.32f * ((dot + 1f) * 0.5f)
            } else {
                1f
            }
        } else {
            0.72f
        }
        val halfW = (1.8f + 3.0f * taper) * cornerScale
        leftEdge.add(Offset(curr.x + nx * halfW, curr.y + ny * halfW))
        rightEdge.add(Offset(curr.x - nx * halfW, curr.y - ny * halfW))
    }

    val path = Path()
    path.moveTo(leftEdge[0].x, leftEdge[0].y)
    for (i in 1 until n) {
        path.lineTo(leftEdge[i].x, leftEdge[i].y)
    }
    for (i in n - 1 downTo 0) {
        path.lineTo(rightEdge[i].x, rightEdge[i].y)
    }
    path.close()
    return path
}

/**
 * Subtle parallel dry-bristle hairline offset along the local normal for hand-brushed flank texture.
 */
private fun buildOffsetBristlePath(points: List<Offset>, offsetPx: Float): Path? {
    val n = points.size
    if (n < 2) return null
    val path = Path()
    var lastNx = 0f
    var lastNy = -1f
    for (i in 0 until n) {
        val prev = points[(i - 1).coerceAtLeast(0)]
        val curr = points[i]
        val next = points[(i + 1).coerceAtMost(n - 1)]
        val tx = next.x - prev.x
        val ty = next.y - prev.y
        val tLen = sqrt(tx * tx + ty * ty)
        val nx: Float
        val ny: Float
        if (tLen > 1e-4f) {
            nx = -ty / tLen
            ny = tx / tLen
            lastNx = nx
            lastNy = ny
        } else {
            nx = lastNx
            ny = lastNy
        }
        val px = curr.x + nx * offsetPx
        val py = curr.y + ny * offsetPx
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    return path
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
