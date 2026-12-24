package dev.inkweaver.app.content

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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import dev.inkweaver.app.ai.AiDesigner
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.sound.SoundEvent
import dev.inkweaver.app.sound.WorldSound
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

private const val TAG = "InkweaverFreeInk"
private const val CONTROLS_PANEL_WIDTH_DP = 440f
private const val CONTROLS_PANEL_HEIGHT_DP = 96f
private const val CONTROLS_PANEL_WIDTH_M = 0.54f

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
    val worldSound = remember { WorldSound(worldController.originOffset) }
    // The head pose turns a touched creature toward the person (IW-16A).
    val hmdTracking = remember { HMDTrackingProvider() }
    // Kept so the tap gesture can turn a view-space hit into stage metres (IW-16A).
    val viewContent = remember { mutableStateOf<SpatialViewContent?>(null) }
    val sceneCache = remember { PreparedSceneCache<PreparedKitScene>() }
    val paperProxy = remember { PaperProxyOverlay() }
    val scenes = remember { EntryScenes(worldController, AiDesigner.of(context), worldSound::onWorldCommitted) }
    val driver = remember { TransitionDriver(timeline, worldController, sceneCache, paperProxy, scenes, worldSound) }
    val inscription = rememberInscription(frame.title)
    val lifecycleOwner = LocalLifecycleOwner.current

    val paperBrushes = rememberInkPaperBrushes()

    // Track longest frame while entered and report real timings for automated whole-way tests (IW-41).
    LaunchedEffect(isEntered) {
        if (!isEntered) return@LaunchedEffect
        var prevN = 0L
        var maxFrameMs = 0L
        var peakPlayers = 0
        var lastLogSec = 0L
        while (isEntered) {
            val n = withFrameNanos { it }
            if (prevN != 0L) {
                val fms = (n - prevN) / 1_000_000L
                if (fms in 1..2000) maxFrameMs = maxOf(maxFrameMs, fms)
            }
            prevN = n
            peakPlayers = maxOf(peakPlayers, worldSound.activePlayerCount)
            val nowSec = n / 1_000_000_000L
            if (nowSec - lastLogSec >= 2L) {
                lastLogSec = nowSec
                Log.i(TAG, "ww_stats max_frame_ms=$maxFrameMs peak_players=$peakPlayers open_ctrl=${worldSound.openControllerCount} moving=${worldController.creatureMoves}")
            }
        }
        Log.i(TAG, "ww_round_end max_frame_ms=$maxFrameMs peak_players=$peakPlayers open_ctrl=${worldSound.openControllerCount}")
    }

    LaunchedEffect(Unit) {
        WholeWayHook.commands.collect { cmd ->
            when {
                cmd.startsWith("enter") -> {
                    val idx = cmd.substringAfter(":", "0").toIntOrNull() ?: 0
                    val shift = (idx % 20) * 0.006f
                    inkState.reset()
                    inkState.beginStroke(PaperPoint(-0.18f + shift, 0.04f))
                    inkState.appendStrokePoint(PaperPoint(0.0f + shift, 0.14f))
                    inkState.appendStrokePoint(PaperPoint(0.18f, 0.04f))
                    inkState.appendStrokePoint(PaperPoint(0.0f, -0.08f))
                    inkState.appendStrokePoint(PaperPoint(-0.18f + shift, 0.04f))
                    inkState.endStroke()
                    inkState.beginStroke(PaperPoint(-0.10f, -0.06f))
                    inkState.appendStrokePoint(PaperPoint(-0.12f - shift * 0.5f, -0.22f))
                    inkState.endStroke()
                    inkState.beginStroke(PaperPoint(0.10f, -0.06f))
                    inkState.appendStrokePoint(PaperPoint(0.12f + shift * 0.5f, -0.22f))
                    inkState.endStroke()
                    if (!isEntered && sharedReady) {
                        val captured = inkState.captureEntrySnapshot()
                        entrySnapshot = captured; isEntered = true
                        Log.i(TAG, "ww_enter idx=$idx rev=${captured.sourceRevision} strokes=${captured.strokes.size}")
                    }
                }
                cmd == "touch" -> {
                    val hit = worldController.reportTouchOfKind("CREATURE", moverTimeSec)
                        ?: worldController.reportTouchOfKind("SUBJECT", moverTimeSec)
                    Log.i(TAG, "ww_touch kind=${hit ?: "none"} players=${worldSound.activePlayerCount} t=${"%.2f".format(moverTimeSec)}")
                }
                cmd == "near" -> {
                    WholeWayHook.headOverride = floatArrayOf(0f, 1.6f, 2.1f)
                    Log.i(TAG, "ww_near players=${worldSound.activePlayerCount}")
                }
                cmd == "far" -> {
                    WholeWayHook.headOverride = null
                    Log.i(TAG, "ww_far")
                }
                cmd == "return" -> {
                    WholeWayHook.headOverride = null
                    isEntered = false
                    Log.i(TAG, "ww_return players=${worldSound.activePlayerCount} open_ctrl=${worldSound.openControllerCount}")
                }
            }
        }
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
        worldSound.preload()
    }

    val currentRev = inkState.revision
    val isInteracting = inkState.isInteracting
    LaunchedEffect(currentRev, isInteracting, isEntered, isReturning, sharedReady) {
        // Never build or pre-upload while the pen is down; cancel at pen down and wait for a short pause after lift.
        if (isEntered || isReturning || !sharedReady || isInteracting) return@LaunchedEffect
        val strokesCopy = inkState.strokes.toList()
        if (strokesCopy.isEmpty()) { sceneCache.clear()?.recycleUnusedBitmaps(); return@LaunchedEffect }
        if (sceneCache.revision == currentRev) return@LaunchedEffect
        delay(350L)
        val built = scenes.first(strokesCopy) ?: return@LaunchedEffect
        val toRecycle = sceneCache.storeIfCurrent(currentRev, inkState.revision, inkState.strokes.isNotEmpty() && isActive, built)
        toRecycle?.recycleUnusedBitmaps()
        if (toRecycle === built) return@LaunchedEffect
        Log.i(TAG, "build_ahead_ready rev=$currentRev build_ms=${built.buildMs} tris=${built.totalTris}")
        // The scene is usable without its near ground. An Enter during this step paints it again.
        worldController.prepareNearGroundSafely(built)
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
            worldSound.silenceWorld()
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
            onStrokeStart = { worldSound.play(SoundEvent.BRUSH) },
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

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    worldSound.setForeground(false)
                    hmdTracking.stop()
                }
                Lifecycle.Event.ON_RESUME -> {
                    worldSound.setForeground(true)
                    val res = hmdTracking.start()
                    Log.i(TAG, "hmd_tracking start=$res support=${hmdTracking.supportState}")
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            hmdTracking.stop()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        // A reported touch plays the sound of its kind unless a moving creature's voice owns the call (IW-30 R1).
        worldController.onTouch { ev -> dev.inkweaver.app.touch.TouchSound.soundFor(ev.target.kind, worldController.creatureMoves)?.let(worldSound::play) }
        // A living subject calls as it moves (IW-30); the voice of its design plays from where it is.
        worldController.onCreatureVoice { place, voice -> worldSound.playCreatureVoice(voice, place) }
        // One sound engine for every drawn subject: shaped voice calls and motor foley from live position (IW-40).
        worldController.onSubjectVoice { place, lv, size, gain -> worldSound.playSubjectVoice(lv, size, gain, place) }
        worldController.onMotionSound { place, cue -> worldSound.playMotionSound(cue, place) }
        // Painted world FX cues play gentle paired one-shots (IW-34).
        worldController.onLifeFxSound { ev -> worldSound.play(ev) }
        onDispose {
            sceneCache.clear()?.recycleUnusedBitmaps(); paperProxy.release(); worldSound.release(); worldController.release()
        }
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // Touch (IW-16A): a tap on an invisible world collider is reported once to the controller, which decides
                // whether the world stands. Drawing on the paper and the control bar keep their own input.
                detectSpatialTapGesture(context, TargetEntity.any { it.getName().startsWith(worldController.touchColliderPrefix) }) { tap ->
                    val w = subjectLocalOf(viewContent.value, worldController, Vector3(tap.position.x, tap.position.y, tap.position.z))
                    worldController.reportTouch(tap.targetEntity, w?.x, w?.y, w?.z, moverTimeSec)?.let { Log.i(TAG, "touch $it") }
                }
            },
        initial = { content, _ ->
            viewContent.value = content
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            paperEntity.components[TransformComponent::class.java]?.apply { setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(paperBaseScale)) }
            enteredControlsEntity.components[TransformComponent::class.java]?.apply { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            content.addEntity(worldController.rootEntity)
            worldSound.attachTo(content::addEntity, worldController.rootEntity::addChild)
            paperProxy.attachTo { content.addEntity(it) }
            content.addEntity(paperEntity)
            content.addEntity(enteredControlsEntity)
            content.addEntity(inscription.entity)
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
                worldController.applyState(frame.bloomProgress, w, frame.swellScaleZ, frame.handover)
                worldController.animate(moverTimeSec, frame.painting, WholeWayHook.headOverride ?: headInSubjectLocal(hmdTracking, worldController))
            }
            val showControls = isEntered && w >= 0.99f
            enteredControlsEntity.components[TransformComponent::class.java]?.apply {
                if (showControls) { setPosition(Vector3(0f, 0.88f, -1.65f)); setScaleVector(Vector3(controlsBaseScale)) }
                else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            }
        },
    )
}

/**
 * Turns a tap's view-space hit (`ViewCoordinateSpace.Local`: pixels, origin top-left-back, y down) into the standing
 * subject's own metres, in two steps the SDK pages show: view -> the SpatialView's spatial space, then -> the subject.
 */
private fun subjectLocalOf(content: SpatialViewContent?, controller: WorldSceneController, hit: Vector3): Vector3? {
    val stage = content?.convertPosition(hit, ViewCoordinateSpace.Local, content.localSpatialCoordinateSpace) ?: return null
    return controller.stageToSubjectLocal(stage)
}

/** The person's head in the standing subject's own metres, or null when the HMD pose or world is not available yet. */
private fun headInSubjectLocal(provider: HMDTrackingProvider, controller: WorldSceneController): FloatArray? {
    val pose = provider.latestData?.hmdPose ?: return null
    val local = controller.stageToSubjectLocal(pose.position) ?: return null
    return floatArrayOf(local.x, local.y, local.z)
}
