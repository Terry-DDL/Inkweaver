package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private const val TAG = "InkweaverFreeInk"
private const val CONTROLS_PANEL_WIDTH_DP = 440f
private const val CONTROLS_PANEL_HEIGHT_DP = 96f
private const val CONTROLS_PANEL_WIDTH_M = 0.54f

private fun buildTiledShaderBrush(bitmap: Bitmap, scale: Float): ShaderBrush {
    val shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    shader.setLocalMatrix(Matrix().apply { setScale(scale, scale) })
    return ShaderBrush(shader)
}

/**
 * Thin coordinator connecting the floating Xuan paper sheet, build-ahead cache,
 * Enter/Return timeline, 3D paper-proxy transition overlay, controls bar, and [WorldSceneController].
 */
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
    val paperProxy = remember { PaperProxyOverlay() }
    var canvasBounds by remember { mutableStateOf(CanvasPanelBounds()) }

    val xuanBmpForProxy = remember(context) {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts)) {
            "Failed to decode R.drawable.ink_material_xuan"
        }
    }

    val paperBrushes = remember(context) {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val sumiBmp = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_sumi, opts)) {
            "Failed to decode R.drawable.ink_material_sumi"
        }
        InkPaperBrushes(
            xuanBrush = buildTiledShaderBrush(xuanBmpForProxy, scale = PaperSheetStyle.XUAN_SHADER_SCALE),
            sumiBrush = buildTiledShaderBrush(sumiBmp, scale = PaperSheetStyle.SUMI_SHADER_SCALE),
            vignetteBrush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.72f to Color(0x045A4832),
                    1.0f to Color(0x1452412C),
                ),
            ),
        )
    }

    // Pre-warm shared textures, default sky/ground, and water ripples once at startup.
    LaunchedEffect(Unit) {
        val sharedAssets = worldController.prepareSharedAssets(context)
        val queue = worldController.buildSharedUploadQueue(sharedAssets)
        var maxMs = 0L; var slowest = "none"
        while (queue.isNotEmpty()) {
            withFrameNanos { }
            val (nm, ns) = PaintedBatchRenderer.drainQueueStep(queue, budgetMs = 18L, maxMs, slowest)
            maxMs = nm; slowest = ns
        }
        sharedReady = true
        Log.i(TAG, "Shared world assets ready (max_main_block_ms=$maxMs slowest=$slowest)")
    }

    // Build ahead only while idle on paper (never during Return, keeping Return smooth).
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
        val built = try {
            worldController.prepareDrawingScene(strokesCopy, CancelCheck { !isActive })
        } catch (_: CancellationException) {
            null
        } ?: return@LaunchedEffect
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

    // Enter / Return transition loop driven strictly by EnterWorldTimeline.
    LaunchedEffect(isEntered, entrySnapshot) {
        if (isEntered) {
            val snap = entrySnapshot ?: return@LaunchedEffect
            val enterStartMs = SystemClock.elapsedRealtime()
            timeline.onEnter()
            val gen = timeline.generation
            proxyActive = true
            worldOpacity = timeline.worldOpacity; paperOpacity = timeline.paperOpacity
            inkWaitProgress = timeline.inkWaitProgress; bloomProgress = timeline.bloomProgress
            swellScaleZ = timeline.swellScaleZ
            paperProxy.uploadSnapshot(xuanBmpForProxy, snap.strokes, canvasBounds)

            var prepared: PreparedKitScene? = null
            var uploadQueue = ArrayDeque<UploadTask>()
            var cacheHit = false
            try {
                while (!worldController.isSharedReady) withFrameNanos { }
                val (cachedHit, stale) = sceneCache.takeIfMatches(snap.sourceRevision)
                stale?.recycleUnusedBitmaps()
                prepared = cachedHit?.also { cacheHit = true }
                    ?: worldController.prepareDrawingScene(snap.strokes, CancelCheck { !isActive })
                if (prepared != null && isActive) {
                    uploadQueue = worldController.beginMountScene(prepared)
                }
            } catch (_: CancellationException) {
                prepared?.recycleUnusedBitmaps()
                worldController.releaseDynamicWorld()
                return@LaunchedEffect
            }
            if (!isActive) {
                prepared?.recycleUnusedBitmaps()
                worldController.releaseDynamicWorld()
                return@LaunchedEffect
            }

            val uploadStartMs = SystemClock.elapsedRealtime()
            var enterMaxMs = 0L; var enterSlowest = "none"; var lastNanos = 0L
            var uploadedLogged = false; var spreadLogged = false; var completeLogged = false
            while (isActive) {
                val now = withFrameNanos { it }
                if (uploadQueue.isNotEmpty()) {
                    val (nm, ns) = PaintedBatchRenderer.drainQueueStep(uploadQueue, budgetMs = 18L, enterMaxMs, enterSlowest)
                    enterMaxMs = nm; enterSlowest = ns
                }
                if (uploadQueue.isEmpty() && !timeline.isUploaded && timeline.onWorldUploaded(gen) && !uploadedLogged) {
                    uploadedLogged = true
                    val nowMs = SystemClock.elapsedRealtime()
                    Log.i(
                        TAG,
                        "enter_to_solid_ms=${nowMs - enterStartMs} build_ms=${prepared?.buildMs ?: 0} " +
                            "upload_ms=${nowMs - uploadStartMs} cache_hit=$cacheHit sculp_tris=${prepared?.totalTris ?: 0} " +
                            "max_main_block_ms=$enterMaxMs slowest_sdk_call=$enterSlowest",
                    )
                }
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val prevPhase = timeline.phase
                    timeline.tick(dt)
                    moverTimeSec += dt
                    worldOpacity = timeline.worldOpacity; paperOpacity = timeline.paperOpacity
                    inkWaitProgress = timeline.inkWaitProgress; swellScaleZ = timeline.swellScaleZ
                    bloomProgress = timeline.bloomProgress
                    if (prevPhase == EnterWorldTimeline.Phase.SWELL_AND_HOLD && timeline.phase == EnterWorldTimeline.Phase.BLOOMING && !spreadLogged) {
                        spreadLogged = true; Log.i(TAG, "bloom_spread_start mounted_s=${timeline.mountedElapsedSec}")
                    }
                    if (timeline.phase == EnterWorldTimeline.Phase.STEADY && !completeLogged) {
                        completeLogged = true
                        val (tris, draws) = worldController.computeDrawnStats()
                        Log.i(TAG, "bloom_complete mounted_s=${timeline.mountedElapsedSec} steady_tris=$tris peak_bloom_tris=${worldController.activePeakBloomTris} steady_draws=$draws peak_draws=${worldController.activePeakDrawCalls}")
                    }
                }
                lastNanos = now
            }
        } else {
            if (timeline.isActiveWorld) {
                isReturning = true; proxyActive = true; inkWaitProgress = 0f
                timeline.onReturn()
                var lastNanos = 0L
                while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
                    val now = withFrameNanos { it }
                    if (lastNanos != 0L) {
                        timeline.tick((now - lastNanos) / 1_000_000_000f)
                        worldOpacity = timeline.worldOpacity; paperOpacity = timeline.paperOpacity
                        inkWaitProgress = 0f; swellScaleZ = timeline.swellScaleZ
                        bloomProgress = timeline.bloomProgress
                    }
                    lastNanos = now
                }
            }
            isReturning = false; worldOpacity = 0f; paperOpacity = 1f
            inkWaitProgress = 0f; bloomProgress = 0f; swellScaleZ = 0.04f; proxyActive = false
            worldController.releaseDynamicWorld()
        }
    }

    val lengthConverter = LocalPhysicalLengthConverter.current
    val paperNaturalWidthM = remember(lengthConverter) {
        lengthConverter.dpToLength(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)
    }
    val paperBaseScale = ContractToWorldTransform.PAPER_PANEL_WIDTH_M / paperNaturalWidthM
    val controlsNaturalWidthM = remember(lengthConverter) {
        lengthConverter.dpToLength(CONTROLS_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)
    }
    val controlsBaseScale = CONTROLS_PANEL_WIDTH_M / controlsNaturalWidthM

    val paperPanel = attachmentPanelComponent(
        size = panelSize(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp),
    ) {
        FloatingFreeInkSheet(
            inkState = inkState,
            brushes = paperBrushes,
            onCanvasBounds = { canvasBounds = it },
            onEnter = {
                if (!canEnterWorld(inkState.strokes)) return@FloatingFreeInkSheet
                val captured = inkState.captureEntrySnapshot()
                entrySnapshot = captured
                isEntered = true
                Log.i(TAG, "Enter spatial artwork: rev=${captured.sourceRevision} strokes=${captured.strokes.size}")
            },
        )
    }

    val controlsPanel = attachmentPanelComponent(
        size = panelSize(CONTROLS_PANEL_WIDTH_DP.dp, CONTROLS_PANEL_HEIGHT_DP.dp),
    ) {
        EnteredControlsBar(
            onReturn = { isEntered = false; Log.i(TAG, "Return to paper: rev=${inkState.revision} strokes=${inkState.strokes.size}") },
            onReset = { inkState.reset(); entrySnapshot = null; isEntered = false; Log.i(TAG, "Reset from entered view to blank paper") },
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
            paperProxy.release()
            worldController.release()
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            paperEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(paperBaseScale))
            }
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f))
            }
            content.addEntity(worldController.rootEntity)
            paperProxy.attachTo { content.addEntity(it) }
            content.addEntity(paperEntity)
            content.addEntity(enteredControlsEntity)
            Log.i(TAG, String.format(Locale.US, "Mounted Inkweaver stage (paperBaseScale=%.4f, naturalW=%.3fm)", paperBaseScale, paperNaturalWidthM))
        },
        update = { _, _ ->
            val w = worldOpacity.coerceIn(0f, 1f)
            val pAlpha = paperOpacity.coerceIn(0f, 1f)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD

            val showRealPanel = !proxyActive && w <= 0.005f
            paperEntity.components[OpacityControllerComponent::class.java]?.opacity = if (showRealPanel) 1f else 0f
            paperEntity.components[TransformComponent::class.java]?.apply {
                if (showRealPanel) { setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(paperBaseScale)) }
                else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            }

            paperProxy.update(proxyActive, pAlpha, w, timeline.phase, inkWaitProgress)
            if (sharedReady) {
                worldController.applyState(bloomProgress, w, swellScaleZ)
                worldController.updateMovers(moverTimeSec)
            }

            val showControls = isEntered && w >= 0.99f
            enteredControlsEntity.components[OpacityControllerComponent::class.java]?.opacity = if (showControls) 1f else 0f
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                if (showControls) { setPosition(Vector3(0f, 0.88f, -1.65f)); setScaleVector(Vector3(controlsBaseScale)) }
                else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            }
        },
    )
}
