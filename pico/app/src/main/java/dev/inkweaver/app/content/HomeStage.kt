package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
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
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.paint.runWorldBuildSafely
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private const val TAG = "InkweaverFreeInk"
private const val CONTROLS_PANEL_WIDTH_DP = 440f
private const val CONTROLS_PANEL_HEIGHT_DP = 96f
private const val CONTROLS_PANEL_WIDTH_M = 0.54f

private fun buildTiledShaderBrush(bitmap: Bitmap, scale: Float): ShaderBrush =
    ShaderBrush(
        BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, scale) })
        },
    )

/**
 * Thin coordinator connecting [FreeInkState], [FloatingFreeInkSheet], [EnteredControlsBar],
 * [PreparedSceneCache], [PaperProxyOverlay], [TransitionDriver], and [WorldSceneController].
 */
@Composable
fun HomeStage(
    inkState: FreeInkState = rememberFreeInkState(),
) {
    val context = LocalContext.current
    var isEntered by remember { mutableStateOf(false) }
    var entrySnapshot by remember { mutableStateOf<FreeInkEntrySnapshot?>(null) }
    var frame by remember { mutableStateOf(TransitionFrame(0f, 1f, 0f, 0f, 0.04f)) }
    var sharedReady by remember { mutableStateOf(false) }
    var moverTimeSec by remember { mutableFloatStateOf(0f) }
    var proxyActive by remember { mutableStateOf(false) }
    var isReturning by remember { mutableStateOf(false) }
    var canvasBounds by remember { mutableStateOf(CanvasPanelBounds()) }

    val timeline = remember { EnterWorldTimeline() }
    val worldController = remember { WorldSceneController() }
    val sceneCache = remember { PreparedSceneCache<PreparedKitScene>() }
    val paperProxy = remember { PaperProxyOverlay() }
    val driver = remember { TransitionDriver(timeline, worldController, sceneCache, paperProxy) }

    val paperBrushes = remember(context) {
        val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val xuan = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts))
        val sumi = requireNotNull(BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_sumi, opts))
        InkPaperBrushes(
            xuanBrush = buildTiledShaderBrush(xuan, PaperSheetStyle.XUAN_SHADER_SCALE),
            sumiBrush = buildTiledShaderBrush(sumi, PaperSheetStyle.SUMI_SHADER_SCALE),
            vignetteBrush = Brush.radialGradient(
                0.0f to Color.Transparent, 0.72f to Color(0x045A4832), 1.0f to Color(0x1452412C),
            ),
        )
    }

    LaunchedEffect(Unit) {
        val queue = worldController.buildSharedUploadQueue(worldController.prepareSharedAssets(context))
        var maxMs = 0L; var slowest = "none"
        while (queue.isNotEmpty()) {
            withFrameNanos { }
            val (nm, ns) = PaintedBatchRenderer.drainQueueStep(queue, budgetMs = 18L, maxMs, slowest)
            maxMs = nm; slowest = ns
        }
        sharedReady = true
        Log.i(TAG, "Shared world assets ready (max_main_block_ms=$maxMs slowest=$slowest)")
    }

    val currentRev = inkState.revision
    LaunchedEffect(currentRev, isEntered, isReturning, sharedReady) {
        if (isEntered || isReturning || !sharedReady) return@LaunchedEffect
        val strokesCopy = inkState.strokes.toList()
        if (strokesCopy.isEmpty()) { sceneCache.clear()?.recycleUnusedBitmaps(); return@LaunchedEffect }
        if (sceneCache.revision == currentRev) return@LaunchedEffect
        delay(350L)
        val built = worldController.prepareDrawingScene(strokesCopy, CancelCheck { !isActive }) ?: return@LaunchedEffect
        val toRecycle = sceneCache.storeIfCurrent(currentRev, inkState.revision, inkState.strokes.isNotEmpty() && isActive, built)
        toRecycle?.recycleUnusedBitmaps()
        if (toRecycle === built) return@LaunchedEffect
        Log.i(TAG, "build_ahead_ready rev=$currentRev build_ms=${built.buildMs} tris=${built.totalTris}")
        // The scene is usable without its near ground. An Enter during this step paints it again.
        runWorldBuildSafely("near_ground_ahead", { Log.w(TAG, it) }) { worldController.prepareNearGround(built) }
    }

    LaunchedEffect(isEntered, entrySnapshot) {
        if (isEntered) {
            val snap = entrySnapshot ?: return@LaunchedEffect
            proxyActive = true
            with(driver) {
                runEnter(
                    snap = snap,
                    brushes = paperBrushes,
                    bounds = canvasBounds,
                    onBuildFailed = {
                        isEntered = false
                        entrySnapshot = null
                        isReturning = false
                        proxyActive = false
                        frame = TransitionFrame(0f, 1f, 0f, 0f, 0.04f)
                    },
                ) { next ->
                    moverTimeSec += next.moverDeltaSec
                    frame = next
                }
            }
        } else {
            if (timeline.isActiveWorld) {
                isReturning = true; proxyActive = true
                driver.runReturn { next -> frame = next }
            }
            isReturning = false; proxyActive = false
            frame = TransitionFrame(0f, 1f, 0f, 0f, 0.04f)
            worldController.releaseDynamicWorld()
        }
    }

    val converter = LocalPhysicalLengthConverter.current
    val paperBaseScale = ContractToWorldTransform.PAPER_PANEL_WIDTH_M /
        converter.dpToLength(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)
    val controlsBaseScale = CONTROLS_PANEL_WIDTH_M /
        converter.dpToLength(CONTROLS_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)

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
                entrySnapshot = captured; isEntered = true
                Log.i(TAG, "Enter spatial artwork: rev=${captured.sourceRevision} strokes=${captured.strokes.size}")
            },
        )
    }
    val controlsPanel = attachmentPanelComponent(size = panelSize(CONTROLS_PANEL_WIDTH_DP.dp, CONTROLS_PANEL_HEIGHT_DP.dp)) {
        EnteredControlsBar(
            onReturn = { isEntered = false; Log.i(TAG, "Return to paper: rev=${inkState.revision} strokes=${inkState.strokes.size}") },
            onReset = { inkState.reset(); entrySnapshot = null; isEntered = false; Log.i(TAG, "Reset from entered view to blank paper") },
        )
    }

    val paperEntity = remember {
        Entity().apply { setName("InkPaperEntity"); components[AttachmentPanelComponent::class.java] = paperPanel }
    }
    val enteredControlsEntity = remember {
        Entity().apply { setName("InkEnteredControlsEntity"); components[AttachmentPanelComponent::class.java] = controlsPanel }
    }

    DisposableEffect(Unit) {
        onDispose { sceneCache.clear()?.recycleUnusedBitmaps(); paperProxy.release(); worldController.release() }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            paperEntity.components[TransformComponent::class.java]?.apply { setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(paperBaseScale)) }
            enteredControlsEntity.components[TransformComponent::class.java]?.apply { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            content.addEntity(worldController.rootEntity)
            paperProxy.attachTo { content.addEntity(it) }
            content.addEntity(paperEntity)
            content.addEntity(enteredControlsEntity)
            Log.i(TAG, String.format(Locale.US, "Mounted Inkweaver stage (paperBaseScale=%.4f)", paperBaseScale))
        },
        update = { _, _ ->
            val w = frame.worldOpacity.coerceIn(0f, 1f)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            val showRealPanel = !proxyActive && w <= 0.005f
            paperEntity.components[TransformComponent::class.java]?.apply {
                if (showRealPanel) { setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(paperBaseScale)) }
                else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            }
            paperProxy.update(proxyActive, frame.paperOpacity.coerceIn(0f, 1f), w, timeline.phase, frame.inkWaitProgress)
            if (sharedReady) {
                worldController.applyState(frame.bloomProgress, w, frame.swellScaleZ)
                worldController.animate(moverTimeSec)
            }
            val showControls = isEntered && w >= 0.99f
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                if (showControls) { setPosition(Vector3(0f, 0.88f, -1.65f)); setScaleVector(Vector3(controlsBaseScale)) }
                else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            }
        },
    )
}
