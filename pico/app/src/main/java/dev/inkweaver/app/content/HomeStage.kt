package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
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
import androidx.compose.ui.platform.LocalContext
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
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.WorldSceneController
import kotlinx.coroutines.CancellationException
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
@Composable
fun HomeStage(
    inkState: FreeInkState = rememberFreeInkState(),
) {
    val context = LocalContext.current
    var isEntered by remember { mutableStateOf(false) }
    var entrySnapshot by remember { mutableStateOf<FreeInkEntrySnapshot?>(null) }
    var worldOpacity by remember { mutableFloatStateOf(0f) }
    var paperOpacity by remember { mutableFloatStateOf(1f) }
    var bloomProgress by remember { mutableFloatStateOf(0f) }
    var swellScaleZ by remember { mutableFloatStateOf(0.04f) }
    var sharedReady by remember { mutableStateOf(false) }
    var moverTimeSec by remember { mutableFloatStateOf(0f) }

    val timeline = remember { EnterWorldTimeline() }
    val worldController = remember { WorldSceneController() }

    // Pre-warm shared textures (GRAIN, NEEDLES, WILLOW, MIST) and sky/ground geometry once.
    LaunchedEffect(Unit) {
        val (sharedBmp, sharedMeshes) = worldController.prepareSharedAssets(context)
        val queue = worldController.buildSharedUploadQueue(sharedBmp, sharedMeshes)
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

    // Enter / Return orchestration driven by EnterWorldTimeline:
    // - Room-to-world fades smoothly over 0.55 s (no 1-frame cut).
    // - Swell / 1.0 s ink hold / 3.0 s outward bloom clock starts ONLY on solid mount.
    // - Returning during build or bloom cancels work and frees GPU resources immediately.
    LaunchedEffect(isEntered, entrySnapshot) {
        if (isEntered) {
            val snap = entrySnapshot ?: return@LaunchedEffect
            val enterStartMs = SystemClock.elapsedRealtime()
            timeline.onEnter()
            val gen = timeline.generation
            worldOpacity = timeline.worldOpacity
            paperOpacity = timeline.paperOpacity
            bloomProgress = timeline.bloomProgress
            swellScaleZ = timeline.swellScaleZ

            var prepared: PreparedKitScene? = null
            var uploadQueue = ArrayDeque<UploadTask>()
            var buildCancelled = false
            try {
                while (!worldController.isSharedReady) {
                    withFrameNanos { }
                }
                val cancel = CancelCheck { !isActive }
                prepared = worldController.prepareDrawingScene(snap.strokes, cancel)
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

            var enterMaxMs = 0L
            var enterSlowest = "none"
            var lastNanos = 0L
            var solidLogged = false
            var spreadLogged = false
            var completeLogged = false

            while (isActive) {
                val now = withFrameNanos { it }
                if (uploadQueue.isNotEmpty()) {
                    val (nm, ns) = PaintedBatchRenderer.drainQueueStep(uploadQueue, budgetMs = 18L, enterMaxMs, enterSlowest)
                    enterMaxMs = nm
                    enterSlowest = ns
                }
                if (uploadQueue.isEmpty() && !timeline.isSolidMounted) {
                    if (timeline.onSolidMounted(gen) && !solidLogged) {
                        solidLogged = true
                        val totalMs = SystemClock.elapsedRealtime() - enterStartMs
                        Log.i(
                            TAG,
                            "enter_to_solid_ms=$totalMs build_ms=${prepared?.buildMs ?: 0} " +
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
                timeline.onReturn()
                var lastNanos = 0L
                while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
                    val now = withFrameNanos { it }
                    if (lastNanos != 0L) {
                        val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        timeline.tick(dt)
                        worldOpacity = timeline.worldOpacity
                        paperOpacity = timeline.paperOpacity
                        swellScaleZ = timeline.swellScaleZ
                        bloomProgress = timeline.bloomProgress
                    }
                    lastNanos = now
                }
            }
            worldOpacity = 0f
            paperOpacity = 1f
            bloomProgress = 0f
            swellScaleZ = 0.04f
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
            content.addEntity(worldController.rootEntity)
            content.addEntity(paperEntity)
            content.addEntity(enteredControlsEntity)
            Log.i(
                TAG,
                String.format(
                    Locale.US,
                    "Mounted Inkweaver IW-11A stage (paperBaseScale=%.4f, naturalW=%.3fm)",
                    paperBaseScale,
                    paperNaturalWidthM,
                ),
            )
        },
        update = { _, _ ->
            val w = worldOpacity.coerceIn(0f, 1f)
            val pAlpha = paperOpacity.coerceIn(0f, 1f)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            paperEntity.components[OpacityControllerComponent::class.java]?.opacity = pAlpha
            paperEntity.components[TransformComponent::class.java]?.apply {
                if (pAlpha <= 0.01f) {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                } else {
                    setPosition(Vector3(c.x, c.y, c.z - w * 0.45f))
                    setScaleVector(Vector3(paperBaseScale * (1f - 0.14f * w)))
                }
            }

            if (sharedReady) {
                worldController.applyState(bloomProgress, w, swellScaleZ)
                worldController.updateMovers(moverTimeSec)
            }

            val ctrlAlpha = ((w - 0.55f) / 0.45f).coerceIn(0f, 1f)
            enteredControlsEntity.components[OpacityControllerComponent::class.java]?.opacity = ctrlAlpha
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                if (ctrlAlpha <= 0.01f) {
                    setPosition(Vector3(0f, -10f, 5f))
                    setScaleVector(Vector3(0.001f))
                } else {
                    setPosition(Vector3(0f, 0.88f, -1.65f))
                    setScaleVector(Vector3(controlsBaseScale))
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
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xE8EFE7D8))
            .border(1.2.dp, ControlsBorder, RoundedCornerShape(28.dp))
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
            FreeInkCanvas(
                inkState = inkState,
                sumiBrush = brushes.sumiBrush,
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
