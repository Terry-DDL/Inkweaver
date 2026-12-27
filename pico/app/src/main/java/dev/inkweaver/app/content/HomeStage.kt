package dev.inkweaver.app.content

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.EulerAngles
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
import dev.inkweaver.app.paint.WorldInMaking
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.runWorldBuildSafely
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.sound.SoundEvent
import dev.inkweaver.app.sound.WorldSound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.hypot

private const val TAG = "InkweaverFreeInk"
internal const val CONTROLS_PANEL_WIDTH_DP = 444f
internal const val CONTROLS_PANEL_HEIGHT_DP = 76f
internal const val CONTROLS_PANEL_WIDTH_M = 0.42f
private const val SEAL_PAD_DP = 100f
private const val SHEET_UNSEEN = 0.005f
/** Ends below the canvas, so that it takes no stroke from it. */
private const val SEAL_PAD_M = 0.09f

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
    var sharedFailed by remember { mutableStateOf(false) }
    var moverTimeSec by remember { mutableFloatStateOf(0f) }
    var proxyActive by remember { mutableStateOf(false) }
    var isReturning by remember { mutableStateOf(false) }
    var canvasBounds by remember { mutableStateOf(CanvasPanelBounds()) }
    val barFollow = remember { BarFollow() }

    val timeline = remember { EnterWorldTimeline() }
    val worldController = remember { WorldSceneController() }
    val worldSound = remember { WorldSound(worldController.originOffset) }
    // The head pose turns a touched creature toward the person (IW-16A).
    val hmdTracking = remember { HMDTrackingProvider() }
    // Kept so the tap gesture can turn a view-space hit into stage metres (IW-16A).
    val viewContent = remember { mutableStateOf<SpatialViewContent?>(null) }
    val sceneCache = remember { PreparedSceneCache<PreparedKitScene>() }
    val paperProxy = remember { PaperProxyOverlay() }
    val paperDeskProp = remember { PaperDeskProp() }
    val scenes = remember { EntryScenes(worldController, AiDesigner.of(context), worldSound::onWorldCommitted) }
    val driver = remember { TransitionDriver(timeline, worldController, sceneCache, paperProxy, scenes, worldSound) }
    // One root for sheet, desk, world, sound and touch, so that the place can come to the person (IW-201).
    val homeRoot = remember { Entity().apply { setName("InkHome") } }
    // Holds the world where it was while the home moves under it, and lets it go as it gathers into the sheet.
    val worldCarry = remember { Entity().apply { setName("InkWorldCarry") } }
    val home = remember { arrayOf(Home()) }
    val carriedFrom = remember { arrayOf<Home?>(null) }
    val carry: (Float) -> Unit = { left -> worldCarry.place(carriedFrom[0]?.let { home[0].holding(it, left) } ?: Home()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    // The stage draws beside where the head tracking measures (IW-210). What is placed by the head hangs under this,
    // and so is seen where it was placed.
    val byHead = remember { Entity().apply { setName("InkByHead") } }
    val stageOff = {
        val at = homeRoot.convertPositionTo(Vector3(0f, 0f, 0f), null)
        if (at == null) Home() else Home(at.x - home[0].x, at.z - home[0].z)
    }

    val paperBrushes = rememberInkPaperBrushes()
    val deskFlow = remember {
        DeskFlow(inkState, paperDeskProp, paperProxy, paperBrushes, { canvasBounds }) { worldSound.play(SoundEvent.FX_WOOD) }
    }
    // "New drawing" without a stamp: the sheet comes back and then goes away as it is.
    val putAway = remember { booleanArrayOf(false) }
    // True from Enter until the sheet is back.
    var away by remember { mutableStateOf(false) }
    // What the visit will write on the sheet.
    val visit = remember { arrayOf(VisitStory()) }
    val storyJob = remember { arrayOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val onEnterDrawing: () -> Unit = {
        // Only a sheet that lies open goes: not one on its way, and not the one still coming back.
        if (!isEntered && !away && deskFlow.step == DeskStep.OPEN && deskFlow.seal.at == null && canEnterWorld(inkState.strokes)) {
            away = true
            storyJob[0]?.cancel(); deskFlow.dropStory(); visit[0] = VisitStory()
            val captured = inkState.captureEntrySnapshot()
            entrySnapshot = captured; isEntered = true
            Log.i(TAG, "Enter spatial artwork: rev=${captured.sourceRevision} strokes=${captured.strokes.size}")
        }
    }
    val debugHeadOverride = rememberDebugWholeWay(
        inkState = inkState,
        isEntered = isEntered,
        sharedReady = sharedReady,
        moverTimeSec = { moverTimeSec },
        worldSound = worldSound,
        worldController = worldController,
        isAiReady = { timeline.phase == EnterWorldTimeline.Phase.STEADY && !frame.painting && frame.title != null },
        rawHmdHead = { headInSubjectLocal(hmdTracking, worldController) },
        hmdStatus = { "state=${hmdTracking.state} support=${hmdTracking.supportState}" },
        onEnter = { deskFlow.skip(); onEnterDrawing() },
        onReturn = { isEntered = false },
        onDesk = { command ->
            when (command) {
                "seal" -> deskFlow.takeSeal()
                "stamp" -> deskFlow.stamp(PaperSpot(0.82f, 0.74f))
                "skip" -> deskFlow.skip()
                "new" -> { putAway[0] = true; isEntered = false }
            }
        },
    )

    LaunchedEffect(Unit) { worldController.paperPlace.addRanges() }

    LaunchedEffect(Unit) {
        var maxMs = 0L; var slowest = "none"
        // A failed asset ends the wait of Enter, which gives the drawing back.
        runWorldBuildSafely("shared", { Log.w(TAG, it) }, onFailure = { sharedFailed = true }) {
            val queue = worldController.buildSharedUploadQueue(worldController.prepareSharedAssets(context))
            while (queue.isNotEmpty()) {
                withFrameNanos { }
                val (nm, ns) = PaintedBatchRenderer.drainQueueStep(queue, budgetMs = 18L, maxMs, slowest)
                maxMs = nm; slowest = ns
            }
        } ?: return@LaunchedEffect
        sharedReady = true
        Log.i(TAG, "Shared world assets ready (max_main_block_ms=$maxMs slowest=$slowest)")
        worldSound.preload()
        // One soft note as the sheet waits for the first line.
        if (!isEntered && inkState.strokes.isEmpty()) worldSound.play(SoundEvent.CHIME)
    }

    val currentRev = inkState.revision
    val isInteracting = inkState.isInteracting
    // The desk music (IW-222): it begins a little after the paper lies open, gives way while a stroke is drawn, and is
    // kept going here while no world is entered; the transitions tick the sound while one is.
    val paperLiesOpen = deskFlow.step == DeskStep.OPEN && !isEntered && !away && !isReturning
    LaunchedEffect(paperLiesOpen) { worldSound.setPaperOpen(paperLiesOpen) }
    LaunchedEffect(isInteracting) { worldSound.setStroking(isInteracting) }
    LaunchedEffect(isEntered, isReturning) {
        if (isEntered || isReturning) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            worldSound.tick(((now - last) / 1_000_000_000f).coerceIn(0f, 0.25f))
            last = now
        }
    }
    LaunchedEffect(currentRev, isInteracting, isEntered, isReturning, sharedReady) {
        // Never build or pre-upload while the pen is down; cancel at pen down and wait for a short pause after lift.
        if (isEntered || isReturning || !sharedReady || isInteracting) return@LaunchedEffect
        val strokesCopy = inkState.strokes.toList()
        if (strokesCopy.isEmpty()) { sceneCache.clear()?.recycleUnusedBitmaps(); return@LaunchedEffect }
        if (sceneCache.revision == currentRev) return@LaunchedEffect
        delay(350L)
        // Ahead of Enter a fault is only logged: Enter builds again.
        val built = runWorldBuildSafely("ahead", { Log.w(TAG, it) }) { scenes.first(strokesCopy) } ?: return@LaunchedEffect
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
            carriedFrom[0] = null; carry(0f)
            with(driver) {
                runEnter(
                    snap = snap,
                    brushes = paperBrushes,
                    bounds = canvasBounds,
                    onBuildFailed = {
                        away = false
                        isEntered = false
                        entrySnapshot = null
                        isReturning = false
                        proxyActive = false
                        frame = TransitionFrame(0f, 1f, 0f, 0f, 0.04f)
                    },
                    sharedFailed = { sharedFailed },
                    atReturn = { headView(hmdTracking)?.let(barFollow::isAimedAt) == true },
                ) { next ->
                    moverTimeSec += next.moverDeltaSec
                    frame = next
                }
            }
        } else {
            // Seen now, written beside the way back: it never holds up Return, and a fault leaves the sheet as it was.
            val drawn = entrySnapshot
            val write = drawn?.takeIf { away && !putAway[0] }?.let { visit[0].ending(it.strokes) }
            visit[0] = VisitStory()
            val written = write?.let { work ->
                scope.async(Dispatchers.Default) {
                    runCatching(work).onFailure { Log.w(TAG, "story failed: $it") }.getOrNull()
                }
            }
            if (timeline.isActiveWorld) {
                // Button, back key and "New drawing" all come here. The place moves only while the sheet is not seen.
                val old = home[0]
                val off = stageOff()
                val moveHome = {
                    home[0] = Home.of(headView(hmdTracking), home[0], off.x, off.z)
                    carriedFrom[0] = old
                    homeRoot.place(home[0])
                }
                if (frame.paperOpacity <= 0.5f) { moveHome(); carry(1f) }
                isReturning = true; proxyActive = true
                driver.runReturn { next ->
                    // Taken again in every frame before the sheet shows, so that it is where the person is then.
                    if (next.paperOpacity <= SHEET_UNSEEN) moveHome()
                    frame = next
                    carry(1f - next.worldGather)
                }
                Log.i(TAG, "home x=${home[0].x} z=${home[0].z} yaw=${home[0].yawDeg}")
            }
            isReturning = false; proxyActive = false
            frame = TransitionFrame(0f, 1f, 0f, 0f, 0.04f)
            worldSound.silenceWorld()
            worldController.releaseDynamicWorld()
            carriedFrom[0] = null; carry(0f)
            if (away) {
                deskFlow.returned()
                if (putAway[0]) deskFlow.putAway()
            }
            if (written != null && drawn != null) storyJob[0] = scope.launch {
                val lines = written.await() ?: return@launch
                deskFlow.tell(lines, drawn.sourceRevision)
                Log.i(TAG, "story strokes=${lines.size}")
            }
            away = false
            putAway[0] = false
        }
    }

    // The system's back leads to the paper, as the button does. While the sheet or a scroll is on its way it is held;
    // only on a sheet that lies still is it left to the system.
    val returnOnBack = @Composable {
        SystemBack(enabled = isEntered || away || deskFlow.step != DeskStep.OPEN) {
            if (isEntered) { isEntered = false; Log.i(TAG, "Return to paper by back key") } else Log.i(TAG, "back key held")
        }
    }
    returnOnBack()
    var barPose by remember { mutableStateOf<BarPose?>(null) }
    // Measured by the drawn places, told in those of the head.
    val being = {
        worldController.subjectStageSpan()?.also { span ->
            val off = stageOff()
            span[0] -= off.x; span[1] -= off.z
            if (span.size >= 7) { span[3] -= off.x; span[5] -= off.z }
        }
    }
    val inscription = rememberInscription(
        entered = isEntered,
        name = frame.title,
        story = frame.story,
        mood = frame.mood,
        head = { headView(hmdTracking) },
        barPose = { barPose },
        inPanel = returnOnBack,
        being = being,
        ready = { worldController.subjectSettled() },
    )

    val converter = LocalPhysicalLengthConverter.current
    val paperBaseScale = ContractToWorldTransform.PAPER_PANEL_WIDTH_M /
        converter.dpToLength(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)
    val controlsBaseScale = CONTROLS_PANEL_WIDTH_M /
        converter.dpToLength(CONTROLS_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)

    val paperPanel = attachmentPanelComponent(
        size = panelSize(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp),
    ) {
        returnOnBack()
        FloatingFreeInkSheet(
            inkState = inkState,
            brushes = paperBrushes,
            onCanvasBounds = { canvasBounds = it },
            onStrokeStart = { worldSound.play(SoundEvent.BRUSH) },
            onEnter = onEnterDrawing,
            story = deskFlow.story,
            seal = deskFlow.seal,
            onStamp = deskFlow::stamp,
            onSkip = deskFlow::skip,
        )
    }
    val controlsPanel = attachmentPanelComponent(size = panelSize(CONTROLS_PANEL_WIDTH_DP.dp, CONTROLS_PANEL_HEIGHT_DP.dp)) {
        returnOnBack()
        EnteredControlsBar(
            onReturn = { isEntered = false; Log.i(TAG, "Return to paper: rev=${inkState.revision} strokes=${inkState.strokes.size}") },
            onReset = { putAway[0] = true; isEntered = false; Log.i(TAG, "New drawing: the sheet is put away") },
            scroll = inscription.buttonState,
            onScrollClick = inscription::onRolledScrollClick,
        )
    }

    // Flat places to tap, for the pointer does not reach the desk's solid things: the seal, and a scroll in flight.
    val sealPad = attachmentPanelComponent(size = panelSize(SEAL_PAD_DP.dp, SEAL_PAD_DP.dp)) {
        returnOnBack()
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { deskFlow.takeSeal() } })
    }
    val skipPad = attachmentPanelComponent(
        size = panelSize(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp),
    ) {
        returnOnBack()
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { deskFlow.skip() } })
    }
    val sealPadScale = SEAL_PAD_M / converter.dpToLength(SEAL_PAD_DP.dp, LengthUnit.Meters).coerceAtLeast(0.005f)
    val sealPadEntity = remember {
        Entity().apply { setName("InkSealPad"); components[AttachmentPanelComponent::class.java] = sealPad }
    }
    val skipPadEntity = remember {
        Entity().apply { setName("InkSkipPad"); components[AttachmentPanelComponent::class.java] = skipPad }
    }

    val paperEntity = remember {
        Entity().apply { setName("InkPaperEntity"); components[AttachmentPanelComponent::class.java] = paperPanel }
    }
    val enteredControlsEntity = remember {
        Entity().apply {
            setName("InkEnteredControlsEntity")
            components[AttachmentPanelComponent::class.java] = controlsPanel
            // Drawn as interface, over the grass and whoever stands near.
            components[SortAsUIElementComponent::class.java] = SortAsUIElementComponent(0f)
        }
    }

    LaunchedEffect(Unit) { deskFlow.run() }

    // The bar is there from Enter on, also while the world and the AI are still coming.
    LaunchedEffect(isEntered) {
        val transform = enteredControlsEntity.components[TransformComponent::class.java] ?: return@LaunchedEffect
        if (!isEntered) {
            barPose = null
            transform.setPosition(Vector3(0f, -10f, 5f))
            transform.setScaleVector(Vector3(0.001f))
            return@LaunchedEffect
        }
        var last = 0L
        var told = false
        while (isActive) {
            val now = withFrameNanos { it }
            val eyes = headView(hmdTracking)
            val dt = if (last == 0L) 0f else (now - last) / 1e9f
            barFollow.makeWay(eyes, being(), dt)
            val pose = barFollow.step(eyes, dt)
            barPose = pose
            last = now
            val off = stageOff()
            byHead.place(Home(-off.x, -off.z))
            if (hypot(off.x, off.z) > 0.01f && !told) { told = true; Log.i(TAG, "by_head off x=${off.x} z=${off.z}") }
            transform.setPosition(Vector3(pose.x, pose.y, pose.z))
            transform.setEulerAngles(EulerAngles(pose.pitchDeg, pose.yawDeg, 0f))
            transform.setScaleVector(Vector3(controlsBaseScale))
        }
    }

    // What is mounted, to tell a stage that lost its content from one that the system does not draw.
    val logStage = { what: String -> Log.i(TAG, "stage $what phase=${timeline.phase} entities=${homeRoot.count()}") }
    LaunchedEffect(frame.title != null) { if (frame.title != null) logStage("world_named") }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            logStage(event.name)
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
            driver.dispose(); sceneCache.clear()?.recycleUnusedBitmaps(); paperProxy.release(); paperDeskProp.release(); worldSound.release(); worldController.release()
        }
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // Touch (IW-16A): a tap on an invisible world collider is reported once to the controller, which decides
                // whether the world stands. Drawing on the paper, the desk's pads and the control bar keep their own input.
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
            content.addEntity(homeRoot)
            worldController.paperPlace.build()
            homeRoot.addChild(worldController.paperPlace.root)
            homeRoot.addChild(worldCarry)
            worldCarry.addChild(worldController.rootEntity)
            worldSound.attachTo(homeRoot::addChild, worldController.rootEntity::addChild)
            paperProxy.attachTo { homeRoot.addChild(it) }
            paperDeskProp.attachTo { homeRoot.addChild(it) }
            homeRoot.addChild(paperEntity)
            homeRoot.addChild(sealPadEntity)
            homeRoot.addChild(skipPadEntity)
            deskFlow.start()
            // The bar follows the head in stage metres, so it hangs in the stage itself.
            content.addEntity(byHead)
            byHead.addChild(enteredControlsEntity)
            // The scroll is placed before the head in stage metres too: under the home it would be moved twice.
            byHead.addChild(inscription.entity)
            Log.i(TAG, String.format(Locale.US, "Mounted Inkweaver stage (paperBaseScale=%.4f)", paperBaseScale))
        },
        update = { _, _ ->
            val w = frame.worldOpacity.coerceIn(0f, 1f)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            val showRealPanel = !proxyActive && w <= 0.005f && deskFlow.sheetThere
            paperEntity.components[TransformComponent::class.java]?.apply {
                if (showRealPanel) { setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(paperBaseScale)) }
                else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
            }
            val onDesk = !isEntered && !proxyActive && w <= 0.005f
            sealPadEntity.layPad(
                onDesk && deskFlow.step == DeskStep.OPEN && deskFlow.seal.at == null,
                Vector3(c.x + DeskLayout.SEAL_X, c.y + DeskLayout.LEDGE_TOP + SEAL_PAD_M * 0.4f, c.z + DeskLayout.SEAL_Z + 0.03f),
                sealPadScale,
            )
            skipPadEntity.layPad(onDesk && !deskFlow.sheetThere, Vector3(c.x, c.y, c.z + 0.04f), paperBaseScale)
            paperProxy.update(proxyActive, frame.paperOpacity.coerceIn(0f, 1f), w, timeline.phase, frame.inkWaitProgress, frame.waitElapsedSec, frame.wayIn)
            paperDeskProp.setVisible(w <= 0.85f, frame.paperOpacity.coerceIn(0f, 1f), backed = !proxyActive)
            // Stays whole under a world that fades, so that nothing else shows through; gone only under a whole one.
            worldController.paperPlace.setShown(w < 0.999f || worldController.isBeingMade)
            worldController.paperPlace.setRangesShown(!(worldController.isBeingMade && frame.makingElapsedSec > WorldInMaking.at(WorldInMaking.Part.RANGE)))
            if (sharedReady) {
                worldController.applyState(frame.bloomProgress, w, frame.swellScaleZ, frame.handover, frame.inColour, frame.worldGather)
                val head = if (frame.waitingInk) null else (debugHeadOverride() ?: headInSubjectLocal(hmdTracking, worldController))
                worldController.animate(moverTimeSec, head, frame.waitingInk, frame.makingElapsedSec)
                if (isEntered && !frame.waitingInk) worldController.tellStory(visit[0])
            }
        },
    )
}

/** This entity and all below it. */
private fun Entity.count(): Int = 1 + getChildren().sumOf { it.count() }

/** A tap pad is at [at] while [there], and else far out of reach. */
private fun Entity.layPad(there: Boolean, at: Vector3, scale: Float) {
    components[TransformComponent::class.java]?.apply {
        setPosition(if (there) at else Vector3(0f, -10f, 5f))
        setScaleVector(Vector3(if (there) scale else 0.001f))
    }
}

/** Stands an entity as [at] says, over the floor. */
private fun Entity.place(at: Home) {
    PaintedBatchRenderer.setTransform(this, pos = Vector3(at.x, 0f, at.z), eulerDeg = EulerAngles(0f, at.yawDeg, 0f))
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
    // Where the head is turned, over the ground: a point a metre along the view, taken into the same frame.
    val q = pose.rotation
    val at = pose.position
    val ahead = controller.stageToSubjectLocal(
        Vector3(at.x - 2f * (q.x * q.z + q.w * q.y), at.y, at.z - (1f - 2f * (q.x * q.x + q.y * q.y))),
    ) ?: return floatArrayOf(local.x, local.y, local.z)
    return floatArrayOf(local.x, local.y, local.z, ahead.x - local.x, ahead.z - local.z)
}

/** The person's head in stage metres, or null without head data. */
private fun headView(provider: HMDTrackingProvider): HeadView? {
    val pose = provider.latestData?.hmdPose ?: return null
    val p = pose.position
    val q = pose.rotation
    return HeadView.of(p.x, p.y, p.z, q.x, q.y, q.z, q.w)
}
