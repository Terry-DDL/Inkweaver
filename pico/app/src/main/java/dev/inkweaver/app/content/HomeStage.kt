package dev.inkweaver.app.content

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import kotlin.math.cos
import kotlin.math.sin
import dev.inkweaver.app.form.SignV
import dev.inkweaver.app.form.padPoint
import dev.inkweaver.app.touch.HandThing
import dev.inkweaver.app.touch.BrushAt
import dev.inkweaver.app.touch.SheetPlane
import dev.inkweaver.app.touch.Seen
import dev.inkweaver.app.touch.meets
import dev.inkweaver.app.touch.unit
import dev.inkweaver.app.touch.HandRay
import dev.inkweaver.app.touch.HandSide
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.length
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.PressFor
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import kotlin.math.atan2
import kotlin.math.roundToInt
import android.util.Log
import dev.inkweaver.app.touch.BeingSpace
import dev.inkweaver.app.form.P3
import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SortAsUIElementComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.input.pointer.InteractionKindExtra
import com.pico.spatial.ui.input.pointer.interactionKindExtra
import com.pico.spatial.ui.input.pointer.position3d
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import dev.inkweaver.app.ai.AiDesigner
import dev.inkweaver.app.paint.PaperPlaceTones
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
/** A held pointer strokes so often. */
private const val STROKE_EVERY_MS = 450L
private const val SEAL_PAD_DP = 100f
/** The jade seal on the stone comes this far to the fingers while it cracks. */
private const val COME_M = 0.08f
/** The stone's middle is at the middle of its pad. */
private const val SEAL_MIDDLE_M = 0.055f
/** The places on the stone that can be tapped: how wide and high each is, seen by the person. */
private const val SEAL_PAD_WIDE_M = 0.08f
private const val SEAL_PAD_HIGH_M = 0.13f
private const val POT_PAD_WIDE_M = 0.09f
private const val POT_PAD_HIGH_M = 0.34f
/** The brush's middle, over the pot's foot. */
private const val POT_MIDDLE_M = 0.19f
private const val SCROLL_PAD_WIDE_M = 0.27f
private const val SCROLL_PAD_HIGH_M = 0.07f
/** The pads are laid out on one flat panel before this place over the stone's top. */
private const val PADS_OVER_TOP_M = 0.07f
/** A pad that is not on the stone is laid aside, out of reach. */
private const val PAD_STEP_M = 0.005f
/** Between the parts of the stage, as it is mounted, the main thread is given back for this long. */
private const val STEP_MS = 16L
/** A red seal let go this near before the sheet stamps it. */
private const val SEAL_OFF_SHEET_M = 0.15f
/** How far a shard flies out before it turns towards the sheet. */
private const val SCATTER = 2.5f
/** The pointer's hand in the world follows things this far off. */
private const val WORLD_FAR_M = 3f
/** The floating stone's middle under its top, and how near to it the pointer counts as over its things. */
private const val ISLE_MIDDLE_M = 0.06f
private const val ISLE_REACH_M = 0.2f
private const val BEING_NEAR_M = 0.3f
/** The desk's brush stays in the hand this far past the paper's edge. */
private const val PAPER_SPARE_M = 0.05f
private const val SCROLL_PAD_NEARER_M = 0.005f
private const val FLIGHT_ARC_M = 0.05f
private const val SHEET_UNSEEN = 0.005f
/** Ends below the canvas, so that it takes no stroke from it. */
private const val SEAL_PAD_M = 0.085f
/** The seals' and the bowl's places stand a little over the ledge. */
private val SEAL_PAD_Y = DeskLayout.LEDGE_TOP + SEAL_PAD_M * 0.4f
/** The desk's one panel reaches from the blank pile to the last place for a finished scroll. */
private val BLANK_PAD = (0 until DeskLayout.BLANKS).map { DeskLayout.padOver(DeskLayout.blankSlot(it)) }.let { pile ->
    val left = pile.minOf { it.left }
    val right = pile.maxOf { it.right }
    val bottom = pile.minOf { it.bottom }
    val top = pile.maxOf { it.top }
    DeskLayout.Pad((left + right) * 0.5f, (bottom + top) * 0.5f, right - left, top - bottom)
}
/** The pile of blank paper as one mesh, from the sheet's middle: every roll where it lies. */
private fun pileShape(): Pair<FloatArray, IntArray> {
    val roll = PaperDeskProp.buildScroll(sealed = false).model
    val positions = ArrayList<Float>()
    val indices = ArrayList<Int>()
    for (i in 0 until DeskLayout.BLANKS) {
        val at = DeskLayout.blankSlot(i)
        val base = positions.size / 3
        val turn = 90f * at.along * (Math.PI / 180.0).toFloat()
        for (p in roll.positions) {
            val x = p.x * at.length
            positions += listOf(at.x + x * cos(turn) + p.z * sin(turn), at.y + p.y, at.z - x * sin(turn) + p.z * cos(turn))
        }
        for (corner in roll.triangleIndices) indices += base + corner
    }
    return positions.toFloatArray() to indices.toIntArray()
}
/** How far the light of what comes next reaches past a thing's outline: on the desk, and on the stone. */
private const val DESK_LIGHT_M = 0.009f
private const val WORLD_LIGHT_M = 0.012f
/** The stone is this far from its pads: it has left them. */
private const val PADS_LEFT_M = 0.15f
private val LAST_PAD = DeskLayout.padOver(DeskLayout.finishedSlot(DeskLayout.ROOM - 1, DeskLayout.ROOM))
private val DESK_PADS = run {
    val left = BLANK_PAD.left
    val right = LAST_PAD.right
    val bottom = minOf(BLANK_PAD.bottom, LAST_PAD.bottom, SEAL_PAD_Y - SEAL_PAD_M * 0.5f)
    val top = maxOf(BLANK_PAD.top, LAST_PAD.top, SEAL_PAD_Y + SEAL_PAD_M * 0.5f)
    DeskLayout.Pad((left + right) * 0.5f, (bottom + top) * 0.5f, right - left, top - bottom)
}

/** A length in a pad panel, which is [SEAL_PAD_DP] wide for [SEAL_PAD_M]. */
private fun dpOf(metres: Float) = (metres * SEAL_PAD_DP / SEAL_PAD_M).dp

/**
 * The desk's panel is wide and holds only clear places: it has fewer dp to the metre, for a panel some thousand dp wide
 * is not served and then nothing on it answers.
 */
private const val DESK_PAD_DP = 40f
private fun deskDp(metres: Float) = (metres * DESK_PAD_DP / SEAL_PAD_M).dp

/** The help beside the second seal is shown once. */
/**
 * Thin coordinator connecting [FreeInkState], [FloatingFreeInkSheet], [DeskSeals],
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
    var unseen by remember { mutableStateOf(true) }
    // Just after the way back: the painted sheet stays until the panel is seen.
    var handOver by remember { mutableStateOf(false) }
    LaunchedEffect(handOver) { if (handOver) { delay(PaperProxyOverlay.HAND_OVER_MS); handOver = false } }
    // The same when a sheet has just unrolled: its panel was away until now.
    var justOpened by remember { mutableStateOf(false) }
    LaunchedEffect(justOpened) { if (justOpened) { delay(PaperProxyOverlay.HAND_OVER_MS); justOpened = false } }
    val returnedAt = remember { intArrayOf(0) }
    var canvasBounds by remember { mutableStateOf(CanvasPanelBounds()) }

    val timeline = remember { EnterWorldTimeline() }
    val worldController = remember { WorldSceneController() }
    val worldSound = remember { WorldSound(worldController.originOffset) }
    // The head pose turns a touched creature toward the person (IW-16A).
    val hmdTracking = remember { HMDTrackingProvider() }
    // Kept so the tap gesture can turn a view-space hit into scene metres (IW-16A).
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
    val headStill = remember { HeadStill() }
    val wayHome = remember { WayHome() }
    val carriedFrom = remember { arrayOf<Home?>(null) }
    // What belongs to the desk hangs under this, and stands as high as the eyes were when one came to it (IW-397).
    val deskRise = remember { Entity().apply { setName("InkDeskRise") } }
    val deskHeight = remember { DeskHeight() }
    val carry: (Float) -> Unit = { left -> worldCarry.place(carriedFrom[0]?.let { home[0].holding(it, left) } ?: Home()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    // The stage draws beside where the head tracking measures (IW-210). What is placed by the head hangs under this,
    // and so is seen where it was placed.
    val byHead = remember { Entity().apply { setName("InkByHead") } }
    val stageOff = { StageOff.of(homeRoot.tracked(Vector3(0f, 0f, 0f)), home[0]) }

    val paperBrushes = rememberInkPaperBrushes()
    val deskFlow = remember {
        val stage = object : DeskStage {
            override fun picture(sheet: SheetKept) =
                runCatching { paperProxy.uploadSnapshot(paperBrushes, sheet.strokes, canvasBounds, sheet.story, sheet.marks) }
                    .onFailure { Log.w(TAG, "desk picture failed: $it") }
                    .isSuccess
            override fun show(desk: ScrollDesk) {
                val pose = desk.pose()
                paperDeskProp.show(desk, pose)
                paperProxy.showRolled(pose?.open ?: -1f)
            }
            override fun lift(pointed: Int?, dtSec: Float) = paperDeskProp.lift(pointed, dtSec)
            override fun log(line: String) { Log.i(TAG, line) }
            override fun heard(from: DeskStep, to: DeskStep) {
                if (to == DeskStep.OPEN) {
                    justOpened = true
                    // At once: the unrolled strips are gone already.
                    paperProxy.update(false, frame, timeline.phase, held = true, panelShown = true)
                }
                if (from == DeskStep.LEAVING) worldSound.play(SoundEvent.SCROLL_LAY)
                when (to) {
                    DeskStep.ROLLING -> worldSound.play(SoundEvent.SCROLL_ROLL)
                    DeskStep.OPENING -> worldSound.play(SoundEvent.SCROLL_UNROLL)
                    DeskStep.OPEN -> worldSound.play(SoundEvent.SHEET_OPEN)
                    else -> Unit
                }
            }
        }
        DeskFlow(inkState, stage) { worldSound.play(SoundEvent.FX_WOOD) }
    }
    // What the visit will write on the sheet.
    val visit = remember { arrayOf(VisitStory()) }
    val storyJob = remember { arrayOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val hands = remember { HandStage(context) }
    val density = LocalDensity.current.density
    // The signs of what a thing under the resting hand can do; made with the stage.
    val choosing = remember { arrayOfNulls<RestChoose>(1) }
    // The brush in the pot on the stone, and where it is while it is in the hand.
    val groundLine = remember { GroundLine(worldController) }
    // Where the person's feet are, for the line.
    val feet = { headView(hmdTracking)?.let { P3(it.x, 0f, it.z) } ?: P3(0f, 0f, 0f) }
    val brush = remember {
        BrushHold { step, at ->
            val seconds = SystemClock.elapsedRealtime() / 1000f
            when (step) {
                LineStep.BEGIN -> at?.let { groundLine.begin(it, feet(), seconds) }
                LineStep.MOVE -> at?.let { groundLine.move(it, seconds) }
                LineStep.END -> groundLine.end(feet())
            }
        }
    }
    // Where the stone floats, once it is there.
    val floating = remember { arrayOfNulls<StoneFloat>(1) }
    val guide = remember { Guide() }
    val context0 = LocalContext.current
    // A sign was taken, however the click found it.
    val signTook = { guide.visit.signTaken = true }
    val learned = remember { AppFont.load(context0); Learned.of(context0) }
    val words = remember { arrayOfNulls<GuideWords>(1) }
    val saying = remember { Saying(learned) }
    // Where the grass is under the stone, in the measured places.
    val groundY = remember { floatArrayOf(0f) }
    // The red seal was tapped while the desk's brush was out: it strikes once the brush lies again.
    val pressWaits = remember { booleanArrayOf(false) }
    // Who owns the press that is down on the world.
    val press = remember { Press() }
    val stood = remember { arrayOf(Stood()) }
    // Where the red seal is carried, in the home's metres, and where the jade seal stands.
    val carried = remember { arrayOfNulls<Vector3>(1) }
    val jadeAt = remember { arrayOfNulls<P3>(1) }
    val standDesk = {
        deskRise.components[TransformComponent::class.java]?.setPosition(Vector3(0f, deskHeight.rise, 0f))
        paperDeskProp.standOn(deskHeight.rise)
        Log.i(TAG, "desk rise=${deskHeight.rise}")
    }
    val onEnterDrawing: () -> Unit = {
        // Only a sheet that lies open goes: not one on its way, and not the one still coming back.
        if (!isEntered && deskFlow.depart()) {
            storyJob[0]?.cancel(); visit[0] = VisitStory()
            if (!deskFlow.revisit) deskFlow.dropStory()
            val captured = inkState.captureEntrySnapshot()
            entrySnapshot = captured; isEntered = true
            Log.i(TAG, "Enter spatial artwork: rev=${captured.sourceRevision} strokes=${captured.strokes.size}")
        }
    }
    val seals = remember { DeskSeals() }
    val desk = remember { arrayOfNulls<DeskThings>(1) }
    val inside = remember { arrayOfNulls<InsideThings>(1) }
    // The lights of what comes next, each hung on its own thing; only those of one thing shine.
    val lights = remember { ArrayList<Pair<Next, Entity>>() }
    var scrollRest by remember { mutableStateOf<BarPose?>(null) }
    // The stone's pads, and the stone itself unless its dust still flies: nothing of them is left to be hit.
    val putAway = remember { arrayOf<() -> Unit>({}) }
    val inFront = remember { booleanArrayOf(true) }
    val firstPress = remember { SealPress() }
    // The second seal stands on the desk and, inside, in the world, where a touch bursts it.
    val restingPress = remember { SealPress() }
    val crush = remember { SealCrush() }
    val endPress = remember { SealPress() }
    // The way back was begun by the seal, not by the back key.
    val crushed = remember { booleanArrayOf(false) }
    // Return, pause, a cancelled drag and closing all let go of everything here, and nowhere else.
    val letGo = { leaving: Boolean ->
        letGoOfHolds(brush, crush, press, listOf(firstPress, restingPress, endPress))
        groundLine.lay(false, 0f, 0f, 0f)
        groundLine.close()
        // A cancelled drag leaves the person where they are: they see the brush fly back.
        hands.letGo(flying = !leaving)
        choosing[0]?.clear()
        paperDeskProp.brushThere(true)
        pressWaits[0] = false
        carried[0] = null
        deskFlow.pointed = null
        if (leaving) putAway[0]()
    }
    // The way back: the stone is done with before the desk takes input.
    val leave = {
        letGo(true)
        isEntered = false
    }
    // Every strike comes here, with its place: the way into the world is built upon this.
    val onStrike: (SealStrike) -> Unit = { strike ->
        Log.i(TAG, "seal strike ${strike.kind} x=${strike.x} y=${strike.y} z=${strike.z}")
        worldSound.play(SoundEvent.SEAL_STRIKE)
        if (strike.kind == SealKind.FIRST && deskFlow.mayEnter) {
            learned.did(Step.SEAL)
            deskFlow.mark(SealMark(strike.onPaper!!, strike.kind))
            onEnterDrawing()
        } else if (strike.kind == SealKind.SECOND && isEntered) {
            learned.did(Step.HOME)
            deskFlow.end()
            // On the sheet already when it is first seen again, beside the first.
            if (!deskFlow.revisit) {
                val strokes = entrySnapshot?.strokes.orEmpty()
                deskFlow.mark(SealMark(freeSpot(strokes, SECOND_MARK_PLACES, deskFlow.marks.map { it.at }), SealKind.SECOND))
            }
            crushed[0] = true
            leave()
        }
    }
    // A seal with nothing to do only rocks.
    val pressFirst = {
        if (deskFlow.mayEnter) {
            if (firstPress.press()) {
                worldSound.play(SoundEvent.FX_WOOD)
                driver.askEarly(inkState.revision, inkState.strokes.toList())
                paperProxy.prepareLines(inkState.strokes.toList(), canvasBounds)
            }
        } else firstPress.rock()
    }
    // One touch on the jade seal is enough: it rocks and knocks at once and breaks by itself. A sign under it comes first.
    val takeSeal = { onSign: () -> Boolean ->
        if (tapSeal(crush, onSign)) { endPress.rock(); worldSound.play(SoundEvent.FX_WOOD) }
    }
    // Only the debug command takes it without a hand.
    val pressSecond = { if (isEntered) takeSeal { false } else restingPress.rock() }
    val wash = { if (deskFlow.wash()) { learned.did(Step.UNDO); worldSound.play(SoundEvent.BRUSH) } }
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
        onReturn = { leave() },
        onDesk = { command ->
            when (command) {
                "seal" -> pressFirst()
                "stamp", "new" -> pressSecond()
                "brush" -> if (isEntered) brush.tapPot()
                "skip" -> deskFlow.skip()
                "wash" -> wash()
                "forget" -> learned.forget()
                // A line with the brush in the hand, without a controller: two metres ahead and a little aside.
                "line" -> if (isEntered && brush.held) headView(hmdTracking)?.let {
                    val me = feet()
                    groundLine.sweep(P3(me.x + it.fx * 2f - it.fz, 0f, me.z + it.fz * 2f + it.fx), me, SystemClock.elapsedRealtime() / 1000f)
                    guide.brushUsed = true
                }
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
    val paperLiesOpen = deskFlow.step == DeskStep.OPEN && !isEntered && !deskFlow.away && !isReturning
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
            proxyActive = true; handOver = false
            // A tilted place is for the eyes at the desk only: the world stands level, as from a level place, and
            // ground, hands and signs hold as ever.
            carriedFrom[0] = wayHome.flat.takeIf { home[0].pitchDeg != 0f || home[0].y != 0f }
            carry(1f)
            with(driver) {
                runEnter(
                    snap = snap,
                    brushes = paperBrushes,
                    bounds = canvasBounds,
                    marks = deskFlow.marks,
                    story = deskFlow.story,
                    mayAsk = !deskFlow.revisit,
                    onBuildFailed = {
                        deskFlow.stayed()
                        leave()
                        entrySnapshot = null
                        isReturning = false
                        proxyActive = false
                        frame = TransitionFrame(0f, 1f, 0f, 0f, 0.04f)
                    },
                    sharedFailed = { sharedFailed },
                    atReturn = { endPress.pointed || crush.taken || crush.cracks > 0f },
                    paused = { !inFront[0] },
                ) { next ->
                    moverTimeSec += next.moverDeltaSec
                    frame = next
                }
            }
        } else {
            // Seen now, written beside the way back: it never holds up Return, and a fault leaves the sheet as it was.
            val drawn = entrySnapshot
            // Only the second seal ends the sheet; after the back key the drawing is gone on with.
            val away = deskFlow.away
            val silk = crushed[0]
            crushed[0] = false
            val ending = away && deskFlow.ended && !deskFlow.revisit
            val write = drawn?.takeIf { ending }?.let { visit[0].ending(it.strokes) }
            visit[0] = VisitStory()
            val written = write?.let { work ->
                scope.async(Dispatchers.Default) {
                    runCatching(work).onFailure { Log.w(TAG, "story failed: $it") }.getOrNull()
                }
            }
            if (timeline.isActiveWorld) {
                // The second seal and the back key come here. The place moves only while the sheet is not seen.
                // Where the world stands now.
                val old = carriedFrom[0] ?: home[0]
                val off = stageOff()
                val moveHome = {
                    val head = headView(hmdTracking)
                    val still = head != null && headStill.still
                    if (if (still) deskHeight.takeAsAtStart() else deskHeight.take(head?.y)) standDesk()
                    home[0] = wayHome.arrive(head, still, home[0], off.x, off.z, deskHeight.eye)
                    carriedFrom[0] = old
                    homeRoot.place(home[0])
                }
                if (frame.paperOpacity <= 0.5f) { moveHome(); carry(1f) }
                returnedAt[0] = inkState.revision
                isReturning = true; proxyActive = true
                driver.runReturn(silk, { !inFront[0] }) { next ->
                    // Taken again in every frame before the sheet shows, so that it is where the person is then.
                    if (next.paperOpacity <= SHEET_UNSEEN) moveHome()
                    frame = next
                    carry(1f - next.worldGather)
                }
                Log.i(TAG, "home x=${home[0].x} y=${home[0].y} z=${home[0].z} yaw=${home[0].yawDeg} pitch=${home[0].pitchDeg} still=${headStill.still}")
                handOver = true
            }
            isReturning = false; proxyActive = false
            frame = TransitionFrame(0f, 1f, 0f, 0f, 0.04f)
            worldSound.silenceWorld()
            worldController.releaseDynamicWorld()
            carriedFrom[0] = null; carry(0f)
            if (away) deskFlow.returned()
            if (ending && drawn != null) storyJob[0] = scope.launch {
                val lines = written?.await().orEmpty()
                deskFlow.tell(lines, drawn.sourceRevision)
                val all = drawn.strokes + lines
                deskFlow.clearMarks(all)
                deskFlow.hold(deskFlow.marks.firstOrNull { it.kind == SealKind.SECOND } ?: SealMark(freeSpot(all, SECOND_MARK_PLACES, deskFlow.marks.map { it.at }), SealKind.SECOND))
                Log.i(TAG, "story strokes=${lines.size}")
            }
        }
    }

    // The system's back leads to the paper, as the button does. While the sheet or a scroll is on its way it is held;
    // only on a sheet that lies still is it left to the system.
    val returnOnBack = @Composable {
        SystemBack(enabled = isEntered || deskFlow.away || deskFlow.step != DeskStep.OPEN) {
            if (isEntered) { leave(); Log.i(TAG, "Return to paper by back key") } else Log.i(TAG, "back key held")
        }
    }
    returnOnBack()
    // In the hands' metres, which are those the stage reports: see [measured].
    val being = { worldController.subjectStageSpan() }
    val inscription = rememberInscription(
        entered = isEntered,
        name = frame.title,
        story = frame.story,
        mood = frame.mood,
        head = { headView(hmdTracking) },
        lies = { scrollRest },
        inPanel = returnOnBack,
        being = being,
        ready = { worldController.subjectSettled() },
    )

    val converter = LocalPhysicalLengthConverter.current
    val paperBaseScale = ContractToWorldTransform.PAPER_PANEL_WIDTH_M /
        converter.dpToLength(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, LengthUnit.Meters).coerceAtLeast(0.05f)
    val paperPanel = attachmentPanelComponent(
        size = panelSize(ContractToWorldTransform.PAPER_PANEL_WIDTH_DP.dp, ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP.dp),
    ) {
        returnOnBack()
        FloatingFreeInkSheet(
            inkState = inkState,
            brushes = paperBrushes,
            onCanvasBounds = { canvasBounds = it },
            onStrokeStart = { justOpened = false; deskFlow.penDown(); worldSound.play(SoundEvent.BRUSH) },
            unseen = unseen,
            story = deskFlow.story,
            marks = deskFlow.marks,
            ended = deskFlow.ended,
            washed = deskFlow.washed,
            onSkip = deskFlow::skip,
            storyTold = deskFlow.revisit,
        )
    }

    // Flat places to tap, for the pointer does not reach the desk's solid things: the seals, the bowl, the rolled
    // story and a scroll in flight. Larger than what they stand before.
    // Few panels, each with several places: the engine does not serve many.
    var storyRolled by remember { mutableStateOf(false) }
    // Where the jade seal, the scroll and the pot are seen on the pads' panel, right of its middle and up.
    var stonePads by remember { mutableStateOf(listOf(0f to 0f, 0f to 0f, 0f to 0f)) }
    val deskPads = attachmentPanelComponent(size = panelSize(deskDp(DESK_PADS.wide), deskDp(DESK_PADS.high))) {
        returnOnBack()
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val place = { pad: DeskLayout.Pad ->
                Modifier.offset(x = deskDp(pad.x - DESK_PADS.x), y = -deskDp(pad.y - DESK_PADS.y)).size(deskDp(pad.wide), deskDp(pad.high))
            }
            val at = { x: Float -> place(DeskLayout.Pad(x, SEAL_PAD_Y, SEAL_PAD_M, SEAL_PAD_M)) }
            // Every scroll that lies there can be taken.
            val points = { id: Int -> { on: Boolean -> if (on) deskFlow.pointed = id else if (deskFlow.pointed == id) deskFlow.pointed = null } }
            // A press that still waits for the brush was meant for the sheet that leaves.
            val take = { id: Int? -> if (deskFlow.take(id)) { pressWaits[0] = false; worldSound.play(SoundEvent.FX_WOOD) } }
            TapPad(place(BLANK_PAD), onPointed = points(DeskFlow.BLANK)) { take(null) }
            val lying = deskFlow.shelf
            lying.forEachIndexed { i, one ->
                val slot = DeskLayout.finishedSlot(i, lying.size)
                // No wider than to the next one, where they lie close.
                val wide = if (i < lying.lastIndex) DeskLayout.finishedSlot(i + 1, lying.size).x - slot.x else DeskLayout.GAP
                key(one.id) { TapPad(place(DeskLayout.padOver(slot, wide)), onPointed = points(one.id)) { take(one.id) } }
            }
            TapPad(at(DeskLayout.SEAL_X), onPointed = { firstPress.pointed = it }) {
                if (!hands.sealTaken(SystemClock.elapsedRealtime())) {
                    Log.i(TAG, "red seal tapped: brush home=${hands.brushHome}")
                    if (hands.brushHome) pressFirst() else pressWaits[0] = true
                }
            }
            TapPad(at(DeskLayout.SECOND_SEAL_X), onPointed = { restingPress.pointed = it }) { restingPress.rock() }
            TapPad(at(DeskLayout.BOWL_X)) { wash() }
        }
    }
    // While signs are out the stone's panels, which lie before them, give way to a click that is on one.
    val signFirst = {
        (choosing[0]?.takeUnder(hands.ray) == true).also { if (it) { signTook(); learned.did(Step.HAND) } }
    }
    // One panel to each place on the rock and none between them: nothing else of it stops a ray.
    val sealPad = attachmentPanelComponent(size = panelSize(dpOf(SEAL_PAD_WIDE_M * StoneShapes.SIZE), dpOf(SEAL_PAD_HIGH_M * StoneShapes.SIZE))) {
        returnOnBack()
        PressPad(Modifier.fillMaxSize(), onPointed = { endPress.pointed = it }) { takeSeal(signFirst) }
    }
    val scrollPad = attachmentPanelComponent(size = panelSize(dpOf(SCROLL_PAD_WIDE_M * StoneShapes.SIZE), dpOf(SCROLL_PAD_HIGH_M * StoneShapes.SIZE))) {
        returnOnBack()
        TapPad(Modifier.fillMaxSize()) { if (!signFirst()) { learned.did(Step.STORY); inscription.onRolledScrollClick() } }
    }
    val potPad = attachmentPanelComponent(size = panelSize(dpOf(POT_PAD_WIDE_M * StoneShapes.SIZE), dpOf(POT_PAD_HIGH_M * StoneShapes.SIZE))) {
        returnOnBack()
        TapPad(Modifier.fillMaxSize()) {
            if (signFirst()) return@TapPad
            val was = brush.held
            brush.tapPot()
            // A drag that draws keeps the brush: then nothing is heard.
            if (brush.held != was) worldSound.play(SoundEvent.BRUSH)
            Log.i(TAG, "pot tapped: brush held=${brush.held}")
        }
    }
    val padScale = SEAL_PAD_M / converter.dpToLength(SEAL_PAD_DP.dp, LengthUnit.Meters).coerceAtLeast(0.005f)
    val deskScale = SEAL_PAD_M / converter.dpToLength(DESK_PAD_DP.dp, LengthUnit.Meters).coerceAtLeast(0.002f)
    fun panelEntity(name: String, panel: AttachmentPanelComponent) =
        Entity().apply { setName(name); components[AttachmentPanelComponent::class.java] = panel }
    val deskPadsEntity = remember { panelEntity("InkDeskPads", deskPads) }
    // Inside, drawn as interface, over the grass and whoever stands near.
    fun overWorld(entity: Entity) = entity.apply { components[SortAsUIElementComponent::class.java] = SortAsUIElementComponent(0f) }
    // In the order of stonePads: seal, scroll, pot.
    val worldPads = remember {
        listOf("InkSealPad" to sealPad, "InkScrollPad" to scrollPad, "InkPotPad" to potPad).map { (name, pad) -> overWorld(panelEntity(name, pad)) }
    }

    val paperEntity = remember {
        Entity().apply { setName("InkPaperEntity"); components[AttachmentPanelComponent::class.java] = paperPanel }
    }
    // The stage is mounted over several frames: nothing that needs it begins before it is all there.
    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(mounted) { if (mounted) deskFlow.run() }
    // While the person draws, the cocoon is made ready, a little in each frame.
    LaunchedEffect(mounted) {
        if (!mounted) return@LaunchedEffect
        while (!paperProxy.buildAhead()) withFrameNanos { }
    }

    val scrollState by rememberUpdatedState(inscription.buttonState)
    putAway[0] = {
        scrollRest = null
        jadeAt[0] = null
        floating[0] = null
        if (crush.burst in 0f..SealCrush.DUST_SECONDS) inside[0]?.hideStanding() else inside[0]?.hide()
        worldPads.forEach { it.layPad(false, Vector3(0f, 0f, 0f), padScale) }
    }

    // The jade seal's pieces and cracks, made once the shared pictures are there and no way in is running.
    LaunchedEffect(sharedReady) {
        if (!sharedReady) return@LaunchedEffect
        val within = inside[0] ?: return@LaunchedEffect
        if (within.shards.isNotEmpty()) return@LaunchedEffect
        // A frame between the parts, for each is a fair piece of work.
        within.shards = seals.shards().onEach { it.entity.enabled = false; byHead.addChild(it.entity) }
        within.cracks = seals.cracks().also { it.entity.enabled = false; byHead.addChild(it.entity) }
    }

    // The stone stands beside the person from the first seal on, also while the world and the AI are still coming, with
    // the jade seal, the brush and the rolled scroll on it. After the seal has burst its dust flies to where the sheet
    // will hang.
    LaunchedEffect(isEntered) {
        var last = 0L
        var heldSec = 0f
                if (isEntered) { crush.mend(); stood[0] = Stood() }
        val kept = stood[0]
        var told = false
        val floats = StoneFloat()
        // What the ground said, and for which place and world: asked again only when one of them changes.
        var groundFor: Triple<Any, Int, Int>? = null
        var under: WorldSceneController.Footing? = null
        var laid: List<Any>? = null
        var laidAt: P3? = null
        var grownAsked: Pair<StoneLand, StoneHour>? = null
        var share = 0f
        while (isActive) {
            val now = withFrameNanos { it }
            val things = inside[0] ?: continue
            if (!inFront[0]) { last = 0L; continue }
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
            last = now
            // A fist that closes on it takes it as a touch does.
            if (isEntered && hands.jadeHeld) takeSeal { false }
            // With the brush in the hand it flies back first; then the seal cracks.
            if (brushBackFirst(crush.taken, brush)) worldSound.play(SoundEvent.BRUSH)
            val cracking = crush.taken && hands.brushHome
            val burstNow = crush.tick(dt, hands.brushHome)
            endPress.tick(dt)
            val dust = crush.burst in 0f..SealCrush.DUST_SECONDS
            if (!isEntered && !dust) break
            if (cracking && !burstNow) {
                if (heldSec == 0f) worldSound.play(SoundEvent.JADE_CRACK)
                heldSec += dt
            } else if (!burstNow) {
                heldSec = 0f
            }
            val head = headView(hmdTracking) ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.let { HeadView(it.x, it.y, it.z, 0f, 0f, -1f) }
            val off = stageOff()
            byHead.place(off.byHead())
            if (hypot(off.x, off.z) > 0.01f && !told) { told = true; Log.i(TAG, "by_head off x=${off.x} z=${off.z}") }
            // To the middle of the sheet, in these metres.
            fun flyDust() {
                val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
                val at = Vector3(c.x, c.y, c.z)
                val sheet = deskRise.tracked(at) ?: P3(at.x, at.y, at.z)
                scatter(things.shards, crush.burst, kept.seal, kept.sealYaw, Vector3(sheet.x, sheet.y, sheet.z))
            }
            // The burst seal begins the way back. Its place is that of the last frame, before it burst.
            if (burstNow) {
                worldSound.play(SoundEvent.JADE_BREAK)
                onStrike(SealStrike(SealKind.SECOND, kept.seal.x, kept.seal.y, kept.seal.z))
            }
            // Once Return has begun, by the seal or otherwise, nothing on the stone is drawn or enabled again: only the
            // dust of its seal still flies. Nothing below this line may begin the way back.
            if (!isEntered) { flyDust(); continue }
            floats.step(head, dt)
            floating[0] = floats
            val world = worldController.standingKey
            val asked = world?.let { Triple(it, (head.x * 2f).roundToInt(), (head.z * 2f).roundToInt()) }
            if (asked != groundFor) {
                groundFor = asked
                under = if (asked == null) null else worldController.footing(head.x, head.z)
                under?.let {
                    kept.ground = it.y
                    val grown = if (it.underWater) StoneLand.SEABED else if (it.sand) StoneLand.SAND else StoneLand.MEADOW
                    val next = grown to StoneHour.of(it.palette)
                    if (next != grownAsked) { grownAsked = next; scope.launch { things.props.grow(next.first, next.second) } }
                }
            }
            // Nothing of it is seen or touched before the world has its own colour.
            share = stoneShare(share, frame.bloomProgress, dt)
            if (share == 0f) {
                things.hideStanding()
                worldPads.forEach { it.layPad(false, Vector3(0f, 0f, 0f), padScale) }
                laid = null
                floating[0] = null
                jadeAt[0] = null
                continue
            }
            things.props.root.there(share)
            things.props.root.stand(floats.x, floats.y, floats.z, yaw = floats.yawDeg, scale = StoneShapes.SIZE)
            things.props.brushInPot(hands.out != Brush.STONE || hands.brushHome)
            groundY[0] = kept.ground
            groundLine.lay(brush.held, head.x, kept.ground, head.z)
            groundLine.frame(dt)
            // While it cracks, the seal comes towards the person.
            val ahead = floats.yawDeg * (Math.PI / 180.0).toFloat()
            val come = COME_M * smoothstep(0f, 0.5f, crush.cracks)
            val on = floats.at(StoneThings.SEAL)
            val sealScale = StoneShapes.THINGS * StoneShapes.SIZE
            kept.seal = Vector3(on.x + come * sin(ahead), on.y + 0.5f * come, on.z + come * cos(ahead))
            kept.sealYaw = floats.yawDeg
            jadeAt[0] = P3(kept.seal.x, kept.seal.y + SEAL_MIDDLE_M * StoneShapes.SIZE, kept.seal.z)
            things.stone.entity.stand(kept.seal.x, kept.seal.y, kept.seal.z, yaw = kept.sealYaw, roll = endPress.rockDeg(), scale = sealScale)
            things.stone.glow(maxOf(endPress.hover * 0.8f, crush.cracks))
            things.stone.entity.there(share)
            things.cracks?.let {
                it.entity.there(if (crush.cracks > 0f) share else 0f)
                it.entity.stand(kept.seal.x, kept.seal.y, kept.seal.z, yaw = kept.sealYaw, scale = sealScale)
                it.show(crush.cracks)
            }
            val rolled = scrollState == ScrollButtonState.ROLLED
            // Laid anew only when the person, the stone or what is done with it has changed.
            val look = listOf(
                (floats.x * 100f).roundToInt(), (floats.y * 50f).roundToInt(), (floats.z * 100f).roundToInt(),
                (head.x * 50f).roundToInt(), (head.y * 50f).roundToInt(), (head.z * 50f).roundToInt(),
                endPress.pointed || crush.taken || crush.cracks > 0f, rolled,
            )
            // The pads face the person; while the seal is pointed at or cracks they keep still.
            val eyes = P3(head.x, head.y, head.z)
            val middle = floats.at(P3(0f, PADS_OVER_TOP_M, 0f))
            val to = eyes - middle
            val facing = BarPose(
                middle.x, middle.y, middle.z,
                atan2(to.x, to.z) * (180f / Math.PI.toFloat()), atan2(-to.y, hypot(to.x, to.z)) * (180f / Math.PI.toFloat()),
            )
            // The stone follows the head. A pointer whose leaving never came would keep the pads where the stone was.
            if (!crush.taken && laidAt?.let { (middle - it).length() > PADS_LEFT_M } == true) endPress.pointed = false
            if (look != laid && !(endPress.pointed || crush.taken || crush.cracks > 0f)) {
                laidAt = middle
                stonePads = listOf(
                    StoneThings.SEAL + P3(0f, SEAL_MIDDLE_M, 0f),
                    StoneThings.SCROLL,
                    StoneThings.POT + P3(0f, POT_MIDDLE_M, 0f),
                ).map { thing ->
                    val (right, up) = onPad(floats.at(thing), middle, eyes) ?: (0f to 0f)
                    (right / PAD_STEP_M).roundToInt() * PAD_STEP_M to (up / PAD_STEP_M).roundToInt() * PAD_STEP_M
                }
                for ((i, pad) in worldPads.withIndex()) {
                    val (right, up) = stonePads[i]
                    // The scroll lies in front: where its pad and another cross, it is the nearer.
                    val at = padPoint(SignV(middle.x, middle.y, middle.z), SignV(eyes.x, eyes.y, eyes.z), right, up, if (i == 1) SCROLL_PAD_NEARER_M else 0f)
                    pad.layPad(i != 1 || rolled, Vector3(at.x, at.y, at.z), padScale, facing)
                }
            }
            laid = look
            val roll = floats.at(StoneThings.SCROLL)
            scrollRest = BarPose(roll.x, roll.y, roll.z, floats.yawDeg, facing.pitchDeg)
            things.story.there(if (rolled) share else 0f)
            things.story.stand(roll.x, roll.y, roll.z, yaw = floats.yawDeg, scale = sealScale)
            storyRolled = rolled
        }
        putAway[0]()
    }

    // The things on the desk: the first seal flies to the sheet and strikes it.
    LaunchedEffect(Unit) {
        var last = 0L
        var spot = FIRST_MARK_PLACES[0]
        var flying = false
        // Where the hand had it: from there it goes down, and not from its place on the desk.
        var from: Vector3? = null
        while (isActive) {
            val now = withFrameNanos { it }
            val things = desk[0] ?: continue
            // Nothing on the desk goes on while the app is away.
            if (!inFront[0]) { last = 0L; continue }
            val dt = if (last == 0L) 0f else (now - last) / 1e9f
            last = now
            if (firstPress.pressing && !flying) spot = freeSpot(inkState.strokes, FIRST_MARK_PLACES)
            flying = firstPress.pressing
            val struck = firstPress.tick(dt)
            worldController.paperPlace.setBeforeSeal(PaperPlaceTones.landBeforeSeal(firstPress.pressSec))
            restingPress.tick(dt)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            val target = onSheet(spot, canvasBounds)
            val share = firstPress.share()
            fun mix(from: Float, to: Float) = from + (to - from) * share
            val restY = c.y + DeskLayout.LEDGE_TOP + SealPress.LIFT_M * firstPress.hover
            val held = carried[0]
            if (held != null) from = held else if (struck || !firstPress.pressing) from = null
            things.first.entity.stand(
                held?.x ?: mix(from?.x ?: (c.x + DeskLayout.SEAL_X), target.x),
                held?.y ?: (mix(from?.y ?: restY, target.y) + FLIGHT_ARC_M * sin(share * Math.PI.toFloat())),
                held?.z ?: mix(from?.z ?: (c.z + DeskLayout.SEAL_Z), target.z),
                pitch = 90f * share, roll = firstPress.rockDeg(),
            )
            paperDeskProp.sealHome(share <= 0f && held == null)
            things.first.glow(firstPress.hover * 0.8f)
            things.second.entity.stand(
                c.x + DeskLayout.SECOND_SEAL_X, c.y + DeskLayout.LEDGE_TOP + SealPress.LIFT_M * restingPress.hover,
                c.z + DeskLayout.SEAL_Z, roll = restingPress.rockDeg(),
            )
            things.second.glow(restingPress.hover * 0.8f)
            if (struck) onStrike(SealStrike(SealKind.FIRST, target.x, target.y, target.z, spot))
        }
    }

    // The hands, once in every frame: what they see, and what they did.
    LaunchedEffect(Unit) {
        var handsMs = 0L
        while (isActive) {
            withFrameNanos { }
            if (!inFront[0]) continue
            val nowMs = SystemClock.elapsedRealtime()
            val dt = if (handsMs == 0L) 0f else ((nowMs - handsMs) / 1000f).coerceIn(0f, 0.1f)
            handsMs = nowMs
            headStill.step(headView(hmdTracking), dt)
            if (!proxyActive) wayHome.level(headView(hmdTracking), dt)?.let { home[0] = it; homeRoot.place(it) }
            val off = stageOff()
            byHead.place(off.byHead())
            // A place of the desk, as the head and the hands find it.
            fun measured(at: Vector3): P3 = deskRise.tracked(at) ?: P3(at.x, at.y, at.z)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            val eyes = headView(hmdTracking)?.let { P3(it.x, it.y, it.z) }
                ?: ContractToWorldTransform.REFERENCE_EYE_WORLD.let { P3(it.x, it.y, it.z) }
            val atDesk = !isEntered && !proxyActive && deskFlow.step == DeskStep.OPEN
            val resting = Vector3(c.x + DeskLayout.SEAL_X, c.y + DeskLayout.LEDGE_TOP + DeskSeals.HALF_M, c.z + DeskLayout.SEAL_Z)
            val busy = isEntered || proxyActive || inkState.activeStroke != null
            // The eyes' height over the floor of the place, which a still camera has moved.
            val overFloor = headView(hmdTracking)?.let { off.inHome(home[0], P3(it.x, it.y, it.z)).y }
            if (deskHeight.step(overFloor, dt, busy)) standDesk()
            val active = inkState.activeStroke?.points?.lastOrNull()
            val pen = if (!atDesk) null else active?.let {
                val spot = inkSpot(it.x, it.y, canvasBounds.width * density, canvasBounds.height * density)
                measured(onSheet(spot, canvasBounds))
            }
            val being = if (isEntered && !frame.waitingInk) being()?.let(BeingSpace::of) else null
            val stone = floating[0].takeIf { isEntered }
            val isle = stone?.at(P3(0f, ISLE_MIDDLE_M, 0f))
            // The sheet, as the eyes and the pointer's ray find it.
            val sheet = measured(onSheet(PaperSpot(0.5f, 0.5f), canvasBounds))
            val paper = SheetPlane(
                sheet,
                measured(onSheet(PaperSpot(1f, 0.5f), canvasBounds)),
                measured(onSheet(PaperSpot(0.5f, 0f), canvasBounds)),
            )
            val aim = hands.aim()
            val overPaper = atDesk && (active != null || aim?.let {
                // Once it holds the brush it keeps it a little past the edge.
                paper.under(it, if (hands.out == Brush.DESK && !hands.brushHome) PAPER_SPARE_M else 0f)
            } == true)
            // What the ray passes near, and how far off that is.
            fun passes(ray: HandRay, at: P3, radius: Float): Float? {
                val along = (at - ray.origin).dot(ray.direction)
                return along.takeIf { it > 0f && (ray.origin + ray.direction * it - at).length() <= radius }
            }
            fun near(ray: HandRay): Float? = isle?.let { passes(ray, it, ISLE_REACH_M) }
                ?: being?.let { passes(ray, P3(it.x, it.top * 0.5f, it.z), maxOf(it.radius, it.top * 0.5f) + BEING_NEAR_M) }
            val deskBrush = paperDeskProp.brushRest?.let { rest ->
                val held = measured(Vector3(rest.center.x, rest.center.y, rest.center.z))
                val on = measured(Vector3(rest.center.x + rest.axis.x, rest.center.y + rest.axis.y, rest.center.z + rest.axis.z))
                BrushAt(held, (on - held).unit() ?: rest.axis, rest.wide)
            }
            hands.frame(
                nowMs,
                HandScene(
                    eyes = eyes,
                    redSeal = measured(resting).takeIf { atDesk && !firstPress.pressing && hands.brushHome },
                    jadeSeal = jadeAt[0],
                    being = being,
                    pen = pen,
                    // On the way in, from the seal until the world stands in colour.
                    away = !isReturning && if (isEntered) frame.bloomProgress < 1f else deskFlow.step == DeskStep.STAMPED,
                    far = { ray -> if (!isEntered) paper.meets(ray)?.let { (it - ray.origin).length() } ?: 1.2f else near(ray) ?: WORLD_FAR_M },
                    open = !isEntered || aim?.let(::near) != null,
                    takes = if (isEntered) crush.taken else firstPress.pressing || pressWaits[0],
                    brush = when {
                        isEntered -> Brush.STONE.takeIf { brush.held }
                        else -> Brush.DESK.takeIf { overPaper && !pressWaits[0] && !firstPress.pressing }
                    },
                    deskBrush = deskBrush,
                    stoneBrush = stone?.let(StoneThings::brushHome),
                ),
            )
            paperDeskProp.brushThere(hands.out != Brush.DESK || hands.brushHome)
            // Who draws on while the brush is on its way back has not finished: the seal does not strike into that line.
            if (active != null) pressWaits[0] = false
            if (pressWaits[0] && hands.brushHome) {
                pressWaits[0] = false
                pressFirst()
            }

            // What comes next glows, one thing at a time.
            if (inkState.strokes.isNotEmpty() || active != null) learned.did(Step.DRAW)
            if (brush.held || guide.brushUsed) learned.did(Step.BRUSH)
            if (guide.brushUsed) learned.did(Step.PATH)
            // Put back, by whatever way: the person knows how.
            if (isEntered && guide.wasHeld && !brush.held) learned.did(Step.PUT_BACK)
            guide.wasHeld = isEntered && brush.held
            guide.idleSec = if (brush.held && guide.brushUsed && !brush.dragged) guide.idleSec + dt else 0f
            guide.followSec = guide.followSec?.plus(dt)
            groundLine.took?.let {
                groundLine.took = null
                guide.follows = it
                guide.followSec = 0f.takeIf { _ -> !learned.has(if (it) Step.FOLLOW else Step.BLOOM) }
            }
            if (!isEntered) guide.followSec = null
            if (!isEntered && deskFlow.step == DeskStep.OPEN) {
                learned.sheet(deskFlow.marks.any { it.kind == SealKind.SECOND }, deskFlow.marks.isEmpty() && inkState.strokes.isEmpty())
            }
            // The way in is over: until then nothing glows, nothing is said and no time runs.
            val there = !frame.waitingInk && frame.bloomProgress >= 1f
            val things = if (isEntered && there) worldController.handThings() else emptyList()
            val bodyBox = things.firstOrNull { it.being }?.corners
            val body = bodyBox?.let { box -> box.reduce { sum, p -> sum + p } * (1f / box.size) }
            if (isEntered) {
                if (there) {
                    val ray = hands.ray
                    guide.visit.hear(
                        dt,
                        signsOut = choosing[0]?.showing == true,
                        ofBeing = choosing[0]?.ofBeing == true,
                        petted = hands.petted != null,
                        onThing = brush.held || carried[0] != null ||
                            ray != null && things.any { ray.meets(Seen.of(it.corners, eyes)) != null },
                        acting = guide.visit.signTaken && things.any { it.busy() },
                        brushHeld = brush.held,
                    )
                }
                guide.strokes = 0
            } else {
                guide.visit = Visit()
                guide.onWords = false
                guide.brushUsed = false
                if (inkState.strokes.size != guide.strokes || active != null) { guide.strokes = inkState.strokes.size; guide.restSec = 0f }
                else guide.restSec += dt
            }
            val next = nextThing(
                Doing(
                    inWorld = isEntered,
                    ready = if (isEntered) there && stone != null else atDesk,
                    strokes = inkState.strokes.size,
                    marked = deskFlow.marks.isNotEmpty(),
                    finished = deskFlow.marks.any { it.kind == SealKind.SECOND },
                    restSec = guide.restSec,
                    brushHeld = brush.held,
                    brushUsed = guide.brushUsed,
                    worldSec = guide.visit.sec,
                    handDue = being != null && !guide.visit.handOver,
                    handUsed = guide.visit.handUsed,
                    signTaken = guide.visit.signTaken,
                    freeSec = guide.visit.freeSec,
                    signSec = guide.visit.signSec,
                    brushOver = guide.visit.brushOver,
                    storyOver = guide.visit.storyOver,
                    turn = guide.visit.turn,
                    quietSec = guide.visit.quietSec,
                    undoNew = !learned.has(Step.UNDO),
                    pathNew = !learned.has(Step.PATH),
                    putBackNew = !learned.has(Step.PUT_BACK),
                    storyNew = !learned.has(Step.STORY) && storyRolled,
                    followSec = guide.followSec,
                    follows = guide.follows,
                    idleSec = guide.idleSec,
                    busy = active != null || firstPress.pressing || pressWaits[0] || crush.taken || crush.cracks > 0f || carried[0] != null,
                ),
            )
            if (next != guide.shown) { guide.shown = next; guide.arrived = 0f; Log.i(TAG, "next glows: $next") }
            guide.arrived = minOf(1f, guide.arrived + dt)
            guide.seconds += dt
            choosing[0]?.let { choice ->
                val inWorld = isEntered && !frame.waitingInk
                // A hand on the words, the thread or the dot rests on the being, until its signs are out.
                val spot = words[0]?.spot
                val ray = hands.ray
                guide.onWords = !choice.showing && body != null && ray != null && spot?.under(ray) == true &&
                    (guide.shown == Next.HAND || guide.onWords)
                val aimed = if (!guide.onWords) ray else (body!! - ray!!.origin).unit()?.let { HandRay(ray.origin, it) }
                val busy = brush.held || !hands.brushHome || crush.taken || carried[0] != null
                choice.frame(nowMs, dt, aimed, eyes, things, blocked = !inWorld || busy)
                // The story's card never lies on the signs: it stays closed while they are out.
                inscription.entity.enabled = !choice.onScreen
            }
            // While the signs are out, or something is in the hand, nothing else calls for the eye. What is said of the
            // brush in the hand is the exception.
            val covered = choosing[0]?.onScreen == true || carried[0] != null || isReturning
            val silent = keptBack(next, covered, brush.held, guide.visit.sec)
            val stroke = isEntered && (brush.dragged || brush.drawing)
            val drawing = drawsNow(isEntered, next.ofBrush, brush.dragged, active != null, hands.brushHome)
            val (showLight, showWords) = cueVisible(next, silent, drawing, stroke)
            val lit = if (next == Next.PUT_BACK) Next.BRUSH else next
            for ((of, light) in lights) light.enabled = of == lit && showLight
            if (isEntered && there) guide.visit.showed(next, seen = showLight, dt)
            seals.breathe(guide.seconds, guide.arrived)
            // The resting hand's thing is the being: its own ink contour warms in the pulse.
            worldController.warmSubject(if (next == Next.HAND && showLight) pulse(guide.seconds) else 0f)
            // Nothing is said over a line while it is drawn. The way home's words follow [cueVisible].
            val asked = learned.line(next, !showWords || crush.taken)
            // Only the first return line waits until it is standing. Every other cue is spent when it is asked.
            val rendered = words[0]
            val homeThere = rendered == null || rendered.standing == Step.HOME
            val line = guide.visit.once(asked, there = asked != Step.HOME || homeThere)
            saying.hear(line, dt, penDown = active != null)
            SheetWords.show = line == Step.DRAW
            // Where the line floats, and at the desk what its thread goes down to.
            fun besideDesk(x: Float, y: Float, z: Float) = measured(Vector3(c.x + x, c.y + y, c.z + z))
            var tip: P3? = null
            val place: P3? = when (line) {
                // The bowl's and the seal's words stand left of the sheet, never over it; only their thread goes to the thing.
                Step.UNDO, Step.SEAL -> {
                    tip = if (line == Step.SEAL) measured(Vector3(resting.x - 0.035f, resting.y + 0.035f, resting.z))
                        else besideDesk(DeskLayout.BOWL_X, DeskLayout.LEDGE_TOP + 0.035f, DeskLayout.SEAL_Z)
                    besideDesk(-ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f - 0.21f, -ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.12f, DeskLayout.SEAL_Z)
                }
                Step.SCROLL -> {
                    val pile = DeskLayout.blankSlot(1)
                    tip = besideDesk(pile.x, pile.y + 0.06f, pile.z)
                    besideDesk(pile.x, pile.y + 0.24f, pile.z)
                }
                Step.HAND, Step.FOLLOW -> being?.let { b ->
                    if (line == Step.HAND) tip = body
                    val seen = headView(hmdTracking)
                    // Its box is as high as it is seen, head and all: the signs stand by the same.
                    val top = maxOf(worldController.subjectStageTop() ?: b.top, bodyBox?.maxOf { it.y } ?: b.top)
                    overBeing(eyes, b, top, line!!, seen?.fx ?: 0f, seen?.fz ?: 1f)
                }
                // Low before the person, over the grass they are to draw on; a little aside where the being stands there.
                Step.PATH, Step.BLOOM -> headView(hmdTracking)?.let { seen ->
                    val stands = being?.let { it.x to it.z }
                    val at = beforeThem(eyes, seen.fx, seen.fz, stands)
                    val example = beforeThem(eyes, seen.fx, seen.fz, stands, DASH_BEYOND_M)
                    tip = P3(example.first, groundY[0] + GRASS_M, example.second)
                    // Over the grass, but never so far under the eyes of a tall one that it is out of sight.
                    val far = kotlin.math.hypot(at.first - eyes.x, at.second - eyes.z)
                    P3(at.first, maxOf(groundY[0] + PATH_WORDS_M, eyes.y - LOOK_DOWN * far), at.second)
                }
                Step.STORY -> scrollRest?.let { P3(it.x, it.y + 0.2f, it.z) }
                Step.BRUSH, Step.PUT_BACK -> stone?.let(StoneThings::brushHome)?.center?.let { it + P3(0f, 0.2f, 0f) }
                Step.HOME -> jadeAt[0]?.let { it + P3(0f, 0.22f, 0f) }
                else -> null
            }
            // What stands beside the person says it a little nearer to where they look, so that the line is seen whole.
            val look = headView(hmdTracking)
            val shownAt = place?.let { p ->
                if (line == Step.UNDO || line == Step.SEAL || line == Step.SCROLL) inView(eyes, sheet, p, line)
                else if (look == null || line == null || line !in NUDGED) p else {
                    val far = kotlin.math.hypot(p.x - eyes.x, p.z - eyes.z) / kotlin.math.hypot(look.fx, look.fz).coerceAtLeast(0.1f)
                    val pulled = P3(p.x + (eyes.x + look.fx * far - p.x) * 0.3f, p.y, p.z + (eyes.z + look.fz * far - p.z) * 0.3f)
                    // Beside the being, never over it; what is said of the being itself stands over its top.
                    clearOf(eyes, p, pulled, being.takeIf { line != Step.FOLLOW }, line)
                }
            }
            val makeWay = choosing[0]?.onScreen == true || isReturning || crush.taken
            words[0]?.frame(dt, line, shownAt, tip, eyes, inDesk = !isEntered, atOnce = makeWay)
            val overSheet = carried[0]?.let {
                kotlin.math.abs(it.x - c.x) <= ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f &&
                    kotlin.math.abs(it.y - c.y) <= ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f &&
                    kotlin.math.abs(it.z - c.z) <= SEAL_OFF_SHEET_M
            } == true
            carried[0] = hands.sealAt?.let { deskRise.localOf(it) }
            if (hands.sealLetGo && overSheet) pressFirst()
            hands.petted?.let { p ->
                if (!press.stroke(hands.pettedBy ?: return@let)) return@let
                val at = worldController.stageToSubjectLocal(Vector3(p.x, p.y, p.z)) ?: return@let
                val hit = worldController.reportTouchOfKind("CREATURE", moverTimeSec, at.x, at.y, at.z)
                    ?: worldController.reportTouchOfKind("SUBJECT", moverTimeSec, at.x, at.y, at.z)
                Log.i(TAG, "hand stroke ${hit ?: "refused"}")
            }
            hands.pointed?.let { p -> worldController.pointAt(worldController.stageToSubjectLocal(Vector3(p.x, p.y, p.z))) }
            if (hands.calling) worldController.beckon()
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
                    inFront[0] = false
                    worldSound.setForeground(false)
                    hmdTracking.stop()
                    letGo(false)
                    hands.pause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    hands.resume()
                    inFront[0] = true
                    // A blank sheet may be met by another person, or by the same one now seated.
                    if (!isEntered && inkState.strokes.isEmpty()) deskHeight.comeToDesk()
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
            letGo(true); driver.dispose(); sceneCache.clear()?.recycleUnusedBitmaps(); paperProxy.release(); paperDeskProp.release(); seals.release(); inside[0]?.props?.close(); groundLine.release(); choosing[0]?.close(); words[0]?.close(); SheetWords.show = false; hands.close(); worldSound.release(); worldController.release()
        }
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var strokedMs = 0L
                    while (true) {
                        val event = awaitPointerEvent()
                        // One owner for each press, from the first finger down to the last one up.
                        if (event.type == PointerEventType.Press && event.changes.count { it.pressed } == 1) {
                            press.down(handTouching(event.changes.first { it.pressed }.interactionKindExtra))
                            choosing[0]?.press()
                        }
                        if (event.type == PointerEventType.Release && event.changes.none { it.pressed }) press.up()
                        // With the brush in the hand a drag draws, and neither strokes nor points.
                        if (brush.held) continue
                        // Held down and moving over the being strokes it.
                        val drag = event.changes.firstOrNull { it.pressed && it.interactionKindExtra != InteractionKindExtra.Unknown }
                        val nowMs = SystemClock.elapsedRealtime()
                        if (event.type == PointerEventType.Press) strokedMs = nowMs
                        if (event.type == PointerEventType.Move && drag != null && nowMs - strokedMs >= STROKE_EVERY_MS) {
                            val p = drag.position3d()
                            subjectLocalOf(viewContent.value, worldController, stageOff(), Vector3(p.x, p.y, p.z))?.let {
                                if (worldController.stroke(it, moverTimeSec)) { strokedMs = nowMs; press.claim(PressFor.STROKE) }
                            }
                        }
                        when (event.type) {
                            PointerEventType.Enter, PointerEventType.Move -> {
                                val hit = event.changes.firstOrNull { it.interactionKindExtra != InteractionKindExtra.Unknown }?.position3d()
                                worldController.pointAt(hit?.let {
                                    subjectLocalOf(viewContent.value, worldController, stageOff(), Vector3(it.x, it.y, it.z))
                                })
                            }
                            PointerEventType.Exit -> worldController.pointAt(null)
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                // With the brush a drag on the ground draws. The pointer's place is followed from where it took hold.
                var through = P3(0f, 0f, 0f)
                fun eyes(): P3? = headView(hmdTracking)?.let { P3(it.x, it.y, it.z) }
                fun pointed(view: Vector3): P3? = viewContent.value?.scenePoint(view)?.let(stageOff()::tracked)
                var taken = Vector3(0f, 0f, 0f)
                fun drawn(): P3? {
                    through = pointed(taken) ?: return null
                    return groundLine.onGround(eyes() ?: return null, through)
                }
                detectSpatialDragGesture(
                    context,
                    TargetEntity.any { brush.held && (it.getName() == GroundLine.PAD || it.getName().startsWith(worldController.touchColliderPrefix)) },
                    onDragStart = { at, _ ->
                        taken = Vector3(at.x, at.y, at.z)
                        if (brush.held && press.claim(PressFor.DRAW)) brush.press(drawn())
                    },
                    onDragEnd = { if (brush.drawing) guide.brushUsed = true; brush.release() },
                    onDragCancel = { letGo(false) },
                ) { value ->
                    val by = value.dragAmount
                    taken = Vector3(taken.x + by.x, taken.y + by.y, taken.z + by.z)
                    if (brush.dragged) brush.drag(drawn())
                }
            }
            .pointerInput(Unit) {
                // Touch (IW-16A): a tap on an invisible world collider is reported once to the controller, which decides
                // whether the world stands. Drawing on the paper, the desk's pads and the control bar keep their own input.
                detectSpatialTapGesture(context, TargetEntity.any { it.getName() == GroundLine.PAD || it.getName().startsWith(worldController.touchColliderPrefix) }) { tap ->
                    // A press that drew or stroked is no tap too.
                    if (!press.claim(PressFor.TAP)) return@detectSpatialTapGesture
                    // A hand that holds the brush draws; it touches nothing. A tap draws a gentle line to where it was.
                    if (brush.held) {
                        if (brush.dragged) return@detectSpatialTapGesture
                        val through = viewContent.value?.scenePoint(Vector3(tap.position.x, tap.position.y, tap.position.z))?.let(stageOff()::tracked)
                        val eyes = headView(hmdTracking)?.let { P3(it.x, it.y, it.z) }
                        if (through != null && eyes != null) groundLine.onGround(eyes, through)?.let {
                            groundLine.sweep(it, feet(), SystemClock.elapsedRealtime() / 1000f)
                            guide.brushUsed = true
                        }
                        return@detectSpatialTapGesture
                    }
                    choosing[0]?.takeIf { it.owns(tap.targetEntity) }?.let { choice ->
                        choice.tap(tap.targetEntity)
                        signTook()
                        learned.did(Step.HAND)
                        return@detectSpatialTapGesture
                    }
                    if (tap.targetEntity?.getName() == GroundLine.PAD) return@detectSpatialTapGesture
                    val hit = Vector3(tap.position.x, tap.position.y, tap.position.z)
                    val nowMs = SystemClock.elapsedRealtime()
                    val at = viewContent.value?.scenePoint(hit)?.let(stageOff()::tracked)
                    if (at != null) {
                        // A second tap soon after the first calls, and is not a touch too.
                        if (!hands.tapped(at, nowMs)) return@detectSpatialTapGesture
                    }
                    val w = subjectLocalOf(viewContent.value, worldController, stageOff(), hit)
                    worldController.reportTouch(tap.targetEntity, w?.x, w?.y, w?.z, moverTimeSec)?.let { Log.i(TAG, "touch $it") }
                }
            },
        initial = { content, _ ->
            viewContent.value = content
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            // Away until the first scroll has unrolled.
            paperEntity.standPanel(false, paperBaseScale)
            content.addEntity(homeRoot)
            homeRoot.addChild(deskRise)
            worldController.paperPlace.build()
            homeRoot.addChild(worldController.paperPlace.root)
            homeRoot.addChild(worldCarry)
            worldCarry.addChild(worldController.rootEntity)
            worldSound.attachTo(homeRoot::addChild, worldController.rootEntity::addChild)
            paperProxy.attachTo { deskRise.addChild(it) }
            delay(STEP_MS)
            paperDeskProp.attachTo(context) { deskRise.addChild(it) }
            delay(STEP_MS)
            deskRise.addChild(paperEntity)
            val onDesk = DeskThings(seals.stone(SealKind.FIRST), seals.stone(SealKind.SECOND), seals.bowl(paperDeskProp.thingSkin))
            desk[0] = onDesk
            for (thing in listOf(onDesk.first.entity, onDesk.second.entity, onDesk.bowl)) deskRise.addChild(thing)
            val c2 = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            onDesk.bowl.stand(c2.x + DeskLayout.BOWL_X, c2.y + DeskLayout.LEDGE_TOP, c2.z + DeskLayout.SEAL_Z)
            deskRise.addChild(deskPadsEntity)
            delay(STEP_MS)
            deskFlow.start()
            // The second seal follows the head in tracked metres, so it hangs under byHead.
            content.addEntity(byHead)
            // The hands are seen where they are measured.
            byHead.addChild(hands.root)
            choosing[0] = RestChoose(byHead, worldController.drawOrderGroup)
            words[0] = GuideWords(byHead, paperDeskProp.drawOrder, worldController.drawOrderGroup)
            delay(STEP_MS)
            val within = InsideThings(seals.stone(SealKind.SECOND), seals.rolledScroll(StoneThings.SCROLL_LONG), StoneThings())
            within.hide()
            // Owned before the wait below, so that closing during it closes these too.
            inside[0] = within
            fun light(name: String, positions: FloatArray, indices: IntArray, widthM: Float) =
                seals.light(name, positions, indices, widthM, paperDeskProp.drawOrder)
            val red = SealModels.mesh(SealKind.FIRST)
            lights += Next.RED_SEAL to light("RedSeal", red.positions, red.indices, DESK_LIGHT_M).also(onDesk.first.entity::addChild)
            val (pile, pileFaces) = pileShape()
            val paper = light("Paper", pile, pileFaces, DESK_LIGHT_M).also(deskRise::addChild)
            PaintedBatchRenderer.setTransform(paper, pos = Vector3(c2.x, c2.y, c2.z))
            lights += Next.PAPER to paper
            val (rim, rimFaces) = frameShape(ContractToWorldTransform.PAPER_PANEL_WIDTH_M * 0.5f, ContractToWorldTransform.PAPER_PANEL_HEIGHT_M * 0.5f, 0.003f)
            val frameLight = light("Sheet", rim, rimFaces, DESK_LIGHT_M).also(deskRise::addChild)
            PaintedBatchRenderer.setTransform(frameLight, pos = Vector3(c2.x, c2.y, c2.z + 0.004f))
            lights += Next.SHEET to frameLight
            val (bowl, bowlFaces) = seals.bowlShape()
            lights += Next.BOWL to light("Bowl", bowl, bowlFaces, DESK_LIGHT_M).also(onDesk.bowl::addChild)
            // In the world the things are smaller and farther off: the light is wider there, in the things' own metres.
            val onStoneM = WORLD_LIGHT_M / (StoneShapes.THINGS * StoneShapes.SIZE)
            val jade = SealModels.mesh(SealKind.SECOND)
            lights += Next.JADE_SEAL to light("JadeSeal", jade.positions, jade.indices, onStoneM).also(within.stone.entity::addChild)
            val (rolled, rolledFaces) = seals.rolledShape(StoneThings.SCROLL_LONG)
            lights += Next.STORY to light("Story", rolled, rolledFaces, onStoneM).also(within.story::addChild)
            within.props.light { name, positions, indices -> light(name, positions, indices, onStoneM) }
                .forEach { lights += Next.BRUSH to it }
            // The meadow's rock is there before the first way in.
            within.props.grow(StoneLand.MEADOW)
            if (within.props.closed) return@SpatialView
            for (thing in listOf(within.props.root, within.stone.entity, within.story, groundLine.pad) + worldPads) byHead.addChild(thing)
            worldPads.forEach { it.layPad(false, Vector3(0f, 0f, 0f), padScale) }
            // The scroll is placed before the head in tracked metres too: under the home it would be moved twice.
            byHead.addChild(inscription.entity)
            mounted = true
            Log.i(TAG, String.format(Locale.US, "Mounted Inkweaver stage (paperBaseScale=%.4f)", paperBaseScale))
        },
        update = update@{ _, _ ->
            if (!mounted) return@update
            val w = frame.worldOpacity.coerceIn(0f, 1f)
            val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
            val panel = sheetPanel(
                deskFlow.step, proxyActive, w,
                comingBack = isReturning && !deskFlow.ended && PaperProxyOverlay.sheetWhole(frame.paperOpacity), drawnSince = inkState.revision != returnedAt[0],
            )
            // Away too: it must not come back still showing the sheet.
            unseen = panel != SheetPanel.SHOWN
            val showRealPanel = panel != SheetPanel.AWAY
            paperEntity.standPanel(showRealPanel, paperBaseScale)
            val onDesk = !isEntered && !proxyActive && w <= 0.005f
            val usable = onDesk && deskFlow.step == DeskStep.OPEN
            deskPadsEntity.layPad(usable, Vector3(c.x + DESK_PADS.x, c.y + DESK_PADS.y, c.z + DeskLayout.PADS_Z), deskScale)
            // They go with the desk.
            desk[0]?.show(deskThingsShare(w, frame.paperOpacity))
            if (!usable) { firstPress.pointed = false; restingPress.pointed = false; deskFlow.pointed = null }
            paperProxy.update(proxyActive, frame, timeline.phase, held = handOver || justOpened, panelShown = panel == SheetPanel.SHOWN)
            paperDeskProp.setVisible(w < 0.999f, frame.paperOpacity.coerceIn(0f, 1f), backed = !proxyActive && !handOver,
                rods = !proxyActive || isReturning || frame.waySec < CocoonMotion.FIRST_FROM)
            // Stays whole under a world that fades, so that nothing else shows through; gone only under a whole one.
            worldController.paperPlace.setShown(w < 0.999f)
            worldController.paperPlace.setRangesShown(true)
            if (deskFlow.step == DeskStep.OPEN) worldController.paperPlace.open()
            worldController.paperPlace.setLandShare(PaperPlaceTones.land(frame.paperOpacity, isReturning, proxyActive))
            if (sharedReady) {
                worldController.applyState(
                    frame.bloomProgress, w, frame.swellScaleZ, frame.handover, frame.inColour, frame.worldGather,
                    deferPlacement = true, opening = frame.opening, openSolid = frame.openSolid,
                )
                worldController.holdAtRim(if (isEntered && !frame.waitingInk) debugHeadOverride() ?: headInSubjectLocal(hmdTracking, worldController) else null)
                val head = if (frame.waitingInk) null else (debugHeadOverride() ?: headInSubjectLocal(hmdTracking, worldController))
                worldController.animate(moverTimeSec, head, frame.waitingInk)
                if (isEntered && !frame.waitingInk) worldController.tellStory(visit[0])
            }
        },
    )
}

/** The sheet's panel in its place while [there], and else far out of reach and too small to hide anything. */
private fun Entity.standPanel(there: Boolean, scale: Float) {
    val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
    components[TransformComponent::class.java]?.apply {
        if (there) { setPosition(Vector3(c.x, c.y, c.z)); setScaleVector(Vector3(scale)) }
        else { setPosition(Vector3(0f, -10f, 5f)); setScaleVector(Vector3(0.001f)) }
    }
}

private fun Entity.count(): Int = 1 + getChildren().sumOf { it.count() }

/** A tap pad is at [at] while [there], and else far out of reach; with [facing] it is turned as the seal is. */
private fun Entity.layPad(there: Boolean, at: Vector3, scale: Float, facing: BarPose? = null) {
    components[TransformComponent::class.java]?.apply {
        setPosition(if (there) at else Vector3(0f, -10f, 5f))
        setEulerAngles(EulerAngles(facing?.pitchDeg ?: 0f, facing?.yawDeg ?: 0f, 0f))
        setScaleVector(Vector3(if (there) scale else 0.001f))
    }
}

/** A clear place to pinch; it tells while it is pointed at. */
@Composable
private fun TapPad(place: Modifier, onPointed: (Boolean) -> Unit = {}, onTap: () -> Unit) {
    val tap by rememberUpdatedState(onTap)
    val pointed by rememberUpdatedState(onPointed)
    Box(
        place
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> pointed(true)
                            PointerEventType.Exit -> pointed(false)
                        }
                    }
                }
            }
            .pointerInput(Unit) { detectTapGestures { tap() } },
    )
}

/** A place that acts as soon as it is pressed, however long it is then held; it tells while it is pointed at. */
@Composable
private fun PressPad(place: Modifier, onPointed: (Boolean) -> Unit, onPress: () -> Unit) {
    val press by rememberUpdatedState(onPress)
    val pointed by rememberUpdatedState(onPointed)
    Box(
        place
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        when (awaitPointerEvent().type) {
                            PointerEventType.Enter -> pointed(true)
                            PointerEventType.Exit -> pointed(false)
                        }
                    }
                }
            }
            .pointerInput(Unit) { detectTapGestures(onPress = { press() }) },
    )
}

/**
 * The broken seal [since] seconds after it burst: the pieces part, then flow as a band of jade dust from [from] to
 * [to], one after another; below zero none of them is there.
 */
private fun scatter(shards: List<DeskSeals.Piece>, since: Float, from: Vector3, yawDeg: Float, to: Vector3) {
    val yaw = yawDeg * (Math.PI / 180.0).toFloat()
    val c = cos(yaw)
    val s = sin(yaw)
    val middle = shards.fold(0f) { sum, it -> sum + it.home.y } / shards.size.coerceAtLeast(1)
    for ((i, piece) in shards.withIndex()) {
        val late = i.toFloat() / shards.size
        val go = smoothstep(0.25f + 0.7f * late, 1.5f + 0.7f * late, since)
        val part = 1f + SCATTER * smoothstep(0f, 0.3f, since)
        val x = piece.home.x * part * StoneShapes.THINGS * StoneShapes.SIZE
        val y = (middle + (piece.home.y - middle) * part) * StoneShapes.THINGS * StoneShapes.SIZE
        val z = piece.home.z * part * StoneShapes.THINGS * StoneShapes.SIZE
        val atX = from.x + x * c + z * s
        val atY = from.y + y
        val atZ = from.z - x * s + z * c
        fun mix(a: Float, b: Float) = a + (b - a) * go
        piece.entity.enabled = since >= 0f && go < 1f
        if (piece.entity.enabled) piece.entity.stand(
            mix(atX, to.x), mix(atY, to.y) + FLIGHT_ARC_M * 3f * sin(go * Math.PI.toFloat()), mix(atZ, to.z),
            pitch = 200f * go * late, yaw = yawDeg + 300f * go, scale = StoneShapes.THINGS * StoneShapes.SIZE * (1f - 0.75f * smoothstep(0f, 0.4f, go)),
        )
    }
}

/** The place on the sheet, in the home's metres, of [spot] on the canvas. */
private fun onSheet(spot: PaperSpot, canvas: CanvasPanelBounds): Vector3 {
    val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
    val x = (canvas.left + spot.u * canvas.width) / ContractToWorldTransform.PAPER_PANEL_WIDTH_DP - 0.5f
    val y = 0.5f - (canvas.top + spot.v * canvas.height) / ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP
    return Vector3(
        c.x + x * ContractToWorldTransform.PAPER_PANEL_WIDTH_M,
        c.y + y * ContractToWorldTransform.PAPER_PANEL_HEIGHT_M,
        c.z + 0.006f,
    )
}

/** The ground under the person and where the seal is; kept while the dust flies after the way back has begun. */
private class Stood {
    var ground = 0f
    var seal = Vector3(0f, 0f, 0f)
    var sealYaw = 0f
}

/** What has happened since a visit or a sheet began, as far as [nextThing] asks. */
private class Guide {
    var brushUsed = false
    var visit = Visit()
    /** The hand rests on the words about it, which counts as resting on the being. */
    var onWords = false
    var strokes = 0
    var restSec = 0f
    var wasHeld = false
    var idleSec = 0f
    var followSec: Float? = null
    var follows = false
    var seconds = 0f
    var shown: Next? = null
    var arrived = 0f
}

private class DeskThings(val first: DeskSeals.Stone, val second: DeskSeals.Stone, val bowl: Entity) {
    fun show(share: Float) {
        for (entity in listOf(first.entity, second.entity, bowl)) entity.there(share)
    }
}

private class InsideThings(val stone: DeskSeals.Stone, val story: Entity, val props: StoneThings) {
    var shards: List<DeskSeals.Piece> = emptyList()
    var cracks: DeskSeals.Cracks? = null
    /** Everything that stands: all but the pieces of the broken seal. */
    fun hideStanding() {
        props.root.enabled = false
        stone.entity.enabled = false
        story.enabled = false
        cracks?.entity?.enabled = false
    }
    fun hide() {
        hideStanding()
        shards.forEach { it.entity.enabled = false }
    }
}

/** The hand that makes a press of [kind] by touching the thing itself; null for any press from afar. */
private fun handTouching(kind: InteractionKindExtra): HandSide? = when (kind) {
    InteractionKindExtra.HandDirectInteractorLeft, InteractionKindExtra.HandDirectPokeInteractorLeft -> HandSide.LEFT
    InteractionKindExtra.HandDirectInteractorRight, InteractionKindExtra.HandDirectPokeInteractorRight -> HandSide.RIGHT
    else -> null
}

/** Stands an entity as [at] says. */
private fun Entity.place(at: Home) {
    val q = at.quaternion()
    components[TransformComponent::class.java]?.apply {
        setPosition(Vector3(at.x, at.y, at.z))
        setQuaternion(Quat(q[0], q[1], q[2], q[3]))
    }
}

/**
 * Turns a tap's view-space hit (`ViewCoordinateSpace.Local`: pixels, origin top-left-back, y down) into the standing
 * subject's own metres, in two steps the SDK pages show: view -> the SpatialView's spatial space, then -> the subject.
 */
private fun subjectLocalOf(content: SpatialViewContent?, controller: WorldSceneController, off: StageOff, hit: Vector3): Vector3? {
    val at = off.tracked(content?.scenePoint(hit) ?: return null)
    return controller.stageToSubjectLocal(Vector3(at.x, at.y, at.z))
}

/** The person's head in the standing subject's own metres, or null when the HMD pose or world is not available yet. */
private fun headInSubjectLocal(provider: HMDTrackingProvider, controller: WorldSceneController): FloatArray? {
    val pose = provider.latestData?.hmdPose ?: return null
    val local = controller.stageToSubjectLocal(pose.position) ?: return null
    // A point a metre along the view, taken into the same frame as the touch targets.
    val q = pose.rotation
    val at = pose.position
    val ahead = controller.stageToSubjectLocal(
        Vector3(
            at.x - 2f * (q.x * q.z + q.w * q.y),
            at.y - 2f * (q.y * q.z - q.w * q.x),
            at.z - (1f - 2f * (q.x * q.x + q.y * q.y)),
        ),
    ) ?: return floatArrayOf(local.x, local.y, local.z)
    return floatArrayOf(local.x, local.y, local.z, ahead.x - local.x, ahead.z - local.z, ahead.y - local.y)
}

/** The person's head in tracked metres, or null without head data. */
private fun headView(provider: HMDTrackingProvider): HeadView? {
    val pose = provider.latestData?.hmdPose ?: return null
    val p = pose.position
    val q = pose.rotation
    return HeadView.of(p.x, p.y, p.z, q.x, q.y, q.z, q.w)
}
