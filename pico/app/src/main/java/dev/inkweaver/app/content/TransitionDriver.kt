package dev.inkweaver.app.content

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.withFrameNanos
import dev.inkweaver.app.ai.AiResult
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.paint.runEnterWithGuard
import dev.inkweaver.app.paint.runWorldBuildSafely
import dev.inkweaver.app.sound.WorldSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TRANSITION_TAG = "InkweaverFreeInk"
/** The first turn of the winding: nothing heavy goes to the GPU before. */
private const val MOUNT_AT_SEC = 2f

/** Waits for the shared assets. False when they will never come. */
internal suspend fun awaitShared(ready: () -> Boolean, failed: () -> Boolean, nextFrame: suspend () -> Unit): Boolean {
    while (!ready()) {
        if (failed()) return false
        nextFrame()
    }
    return true
}

/** UI-facing transition values emitted by [TransitionDriver] each frame. */
internal data class TransitionFrame(
    val worldOpacity: Float,
    val paperOpacity: Float,
    val inkWaitProgress: Float,
    val bloomProgress: Float,
    val swellScaleZ: Float,
    val moverDeltaSec: Float = 0f,
    val handover: Float = 0f,
    /** [handover] changes one coloured world into another. */
    val inColour: Boolean = false,
    /** The AI is still at work on the drawing. */
    val painting: Boolean = false,
    /** True while the own world waits in pure ink for the AI (IW-49). */
    val waitingInk: Boolean = false,
    /** World gathering pull toward the floating sheet on Return (`0..1`, IW-82). */
    val worldGather: Float = 0f,
    /** The name of the completed drawing, once its world stands in all its colours. */
    val title: String? = null,
    /** One-sentence story of what the drawing became, once its world stands in all its colours. */
    val story: String? = null,
    /** Nature of the being (`life.mood`), once its world stands in all its colours. */
    val mood: String? = null,
    /** Total seconds spent waiting in `ENTERING_BUILD` (keeps the ink wash gently breathing on slow builds). */
    val waitElapsedSec: Float = 0f,
    /** Seconds since the strike on the paper. */
    val waySec: Float = 0f,
    /** How strong the thin paper is. */
    val windOpacity: Float = 0f,
    /** Seconds since the true world began to show. */
    val revealSec: Float = 0f,
    /** Goes to nothing on the way back. */
    val returnFade: Float = 1f,
    /** Seconds since the seal was crushed; below zero on any other way. */
    val returnSec: Float = -1f,
    /** The AI's design is there; its world may still be in the building. */
    val answered: Boolean = false,
    /** [EnterWorldTimeline.opening] and [EnterWorldTimeline.openSolid]. */
    val opening: Float = 1f,
    val openSolid: Float = 1f,
)

/** Drains uploads a little in each frame and remembers the longest step. */
private class UploadMeter {
    private var maxMs = 0L
    private var slowest = "none"
    private var drainMs = 0L
    private var frames = 0
    private val slowTasks = ArrayList<String>()

    fun drain(queue: ArrayDeque<UploadTask>) {
        frames++
        val (ms, label) = PaintedBatchRenderer.drainQueueStep(queue, budgetMs = 18L, maxMs, slowest) { name, dt ->
            drainMs += dt
            if (dt > 30L) slowTasks += "$name:$dt"
        }
        maxMs = ms
        slowest = label
    }

    override fun toString() =
        "max_main_block_ms=$maxMs slowest_sdk_call=$slowest drain_ms=$drainMs upload_frames=$frames slow=[${slowTasks.joinToString(",")}]"
}

/**
 * Runs the Enter loop with the change into the AI's world, and the Return drain loop, outside Compose UI
 * so [HomeStage] stays a thin state binder.
 */
internal class TransitionDriver(
    private val timeline: EnterWorldTimeline,
    private val worldController: WorldSceneController,
    private val sceneCache: PreparedSceneCache<PreparedKitScene>,
    private val paperProxy: PaperProxyOverlay,
    private val scenes: EntryScenes,
    private val worldSound: WorldSound,
) {
    private val requestScope = CoroutineScope(SupervisorJob())
    private val requests = LatestRequest<AiResult>(requestScope)

    /** The pinch on the seal: the answer is asked for before the seal has struck. */
    fun askEarly(revision: Int, strokes: List<InkStroke>) { requests.ask(revision) { scenes.answer(strokes) } }

    /** When the stage closes. */
    fun dispose() = requestScope.cancel()

    private fun snapshotFrame(dt: Float = 0f) = TransitionFrame(
        worldOpacity = timeline.worldOpacity,
        paperOpacity = timeline.paperOpacity,
        inkWaitProgress = timeline.inkWaitProgress,
        waitElapsedSec = timeline.waitElapsedSec,
        bloomProgress = timeline.bloomProgress,
        swellScaleZ = timeline.swellScaleZ,
        moverDeltaSec = dt,
        handover = timeline.handover,
        inColour = timeline.inColour,
        worldGather = timeline.worldGather,
        waySec = timeline.waySec,
        windOpacity = timeline.windOpacity,
        revealSec = timeline.revealSec,
        returnFade = timeline.returnFade,
        returnSec = timeline.returnSec,
        opening = timeline.opening,
        openSolid = timeline.openSolid,
    )

    suspend fun CoroutineScope.runEnter(
        snap: FreeInkEntrySnapshot,
        brushes: InkPaperBrushes,
        bounds: CanvasPanelBounds,
        marks: List<SealMark> = emptyList(),
        story: List<InkStroke> = emptyList(),
        /** False for a sheet taken up again: only a kept answer is used. */
        mayAsk: Boolean = true,
        onBuildFailed: () -> Unit,
        sharedFailed: () -> Boolean,
        /** True while the person is at the way back. */
        atReturn: () -> Boolean,
        /** True while the app is not in front: nothing of the way goes on. */
        paused: () -> Boolean,
        onFrame: (TransitionFrame) -> Unit,
    ) {
        val enterStartMs = SystemClock.elapsedRealtime()
        timeline.onEnter()
        worldSound.onEnter()
        worldSound.play(dev.inkweaver.app.sound.SoundEvent.PAPER_WIND)
        val gen = timeline.generation
        onFrame(snapshotFrame())

        val unshown = Owned<PreparedKitScene>()
        var uploadQueue = ArrayDeque<UploadTask>()
        var cacheHit = false
        val freeUnshown: () -> Unit = {
            unshown.free()
            uploadQueue.clear()
        }
        var completion: AiCompletion<PreparedKitScene>? = null
        val handleFailure: () -> Unit = {
            freeUnshown()
            worldSound.silenceWorld()
            worldController.releaseDynamicWorld()
            timeline.onReturn()
            onBuildFailed()
        }

        // World ownership: failures release immediately here; Return cancellation frees only unshown
        // resources and leaves releaseDynamicWorld() to HomeStage after runReturn (or onDispose).
        runEnterWithGuard(
            stage = "enter",
            logFailure = { Log.w(TRANSITION_TAG, it) },
            onFailure = handleFailure,
            onCancel = { freeUnshown(); completion?.cancel() },
        ) {
            paperProxy.uploadSnapshot(brushes, snap.strokes, bounds, story, marks)
            // The rods are off already and wind while the shared pictures are still on their way.
            var waited = 0L
            val unroll: suspend () -> Unit = {
                val now = withFrameNanos { it }
                if (waited != 0L && !paused()) {
                    timeline.tick((now - waited) / 1_000_000_000f)
                    onFrame(snapshotFrame())
                }
                waited = now
            }
            if (!awaitShared({ worldController.isSharedReady }, sharedFailed, unroll)) {
                handleFailure()
                return@runEnterWithGuard false
            }
            val (cachedHit, stale) = sceneCache.takeIfMatches(snap.sourceRevision)
            stale?.recycleUnusedBitmaps()
            var ready: PreparedKitScene? = cachedHit?.also { cacheHit = true; unshown.scene = it }
            var firstJob: Deferred<PreparedKitScene?>? = if (ready == null) {
                // A fault is a build that gave nothing: the drawing goes back to the paper.
                with(unshown) { build { runWorldBuildSafely("first", { Log.w(TRANSITION_TAG, it) }) { scenes.first(snap.strokes) } } }
            } else {
                null
            }
            var mountedFirst = false
            // Asked at once: the answer is on its way while the first world is still built. A fault waits for its turn.
            if (!mayAsk) Log.i(TRANSITION_TAG, "ai_call=none kept answer only")
            val request = requests.ask(snap.sourceRevision) { if (mayAsk) scenes.answer(snap.strokes) else scenes.kept(snap.strokes) }
            var nearPainting: Job? = null
            var asking: Job? = null
            /** The answer's world could not be made: it is not tried a second time. */
            var unbuildable = false
            val uploads = UploadMeter()
            fun mount(scene: PreparedKitScene) {
                timeline.waitForAi = scene.design == null
                worldSound.setPlan(scene.soundPlan)
                uploadQueue = worldController.beginMountScene(scene)
                // Painted ahead, the near ground is in the queue already. Otherwise the world shows first and the ground fades in.
                nearPainting = launch { worldController.prepareNearGroundSafely(scene) }
                if (scene.design != null) return
                val second = UploadMeter()
                val ai = AiCompletion(
                    timeline, scenes.second(snap.strokes),
                    { if (unbuildable) AiResult.Unavailable(AiResult.Reason.OFFLINE) else request.await().getOrThrow() }, second::drain,
                    log = { Log.i(TRANSITION_TAG, "$it since_enter_ms=${SystemClock.elapsedRealtime() - enterStartMs} $second") },
                    fallback = { scenes.local(snap.strokes) },
                    playedWith = worldController::isPlayedWith,
                    patienceMs = AiCompletion.patienceMs(SystemClock.elapsedRealtime() - enterStartMs),
                    lateMs = AiCompletion.lateMs(SystemClock.elapsedRealtime() - enterStartMs),
                    leaving = atReturn,
                )
                completion = ai
                asking = launch { ai.ask() }
            }
            var uploadStartMs = SystemClock.elapsedRealtime()
            var answerTaken = false
            var lastNanos = System.nanoTime()
            var uploadedLogged = false; var completeLogged = false; var sunChimed = false
            var windingOn = false
            while (isActive) {
                val now = withFrameNanos { it }
                if (paused()) { lastNanos = 0L; continue }
                // A large mesh can hold the main thread for a second: not before the paper has gone round.
                val unrolled = timeline.waySec >= MOUNT_AT_SEC
                // The answer before anything is seen: the own world is given up, also when it was cached or is going up.
                if (!answerTaken && request.isCompleted) {
                    answerTaken = true
                    val design = (request.await().getOrNull() as? AiResult.Designed)?.design
                    Log.i(TRANSITION_TAG, "answer_in designed=${design != null} since_enter_ms=${SystemClock.elapsedRealtime() - enterStartMs}")
                    if (design != null && ready?.design == null && timeline.takeBack()) {
                        asking?.cancel()
                        completion?.cancel()
                        completion = null
                        nearPainting?.cancel()
                        nearPainting = null
                        firstJob?.cancel()
                        freeUnshown()
                        if (mountedFirst) worldController.releaseDynamicWorld()
                        mountedFirst = false
                        ready = null
                        firstJob = with(unshown) {
                            build { scenes.answered(design, snap.strokes) ?: scenes.own(snap.strokes).also { unbuildable = true } }
                        }
                        Log.i(TRANSITION_TAG, "ai_before_own since_enter_ms=${SystemClock.elapsedRealtime() - enterStartMs}")
                    }
                }
                if (!mountedFirst && unrolled && firstJob?.isCompleted == true) {
                    val built = firstJob.await()
                    firstJob = null
                    if (built == null) {
                        handleFailure()
                        return@runEnterWithGuard false
                    }
                    ready = built
                    uploadStartMs = SystemClock.elapsedRealtime()
                    mount(built)
                    mountedFirst = true
                }
                val cached = ready
                if (!mountedFirst && unrolled && firstJob == null && cached != null) {
                    uploadStartMs = SystemClock.elapsedRealtime()
                    mount(cached)
                    mountedFirst = true
                }
                val activeReady = ready
                if (mountedFirst && activeReady != null && nearPainting?.isCompleted == true) {
                    nearPainting = null
                    // A failed painting is logged and leaves nothing to upload: the large ground is enough.
                    worldController.enqueueNearGround(uploadQueue, activeReady.nearGround)
                }
                if (mountedFirst && activeReady != null && uploadQueue.isNotEmpty()) {
                    val drain = { uploads.drain(uploadQueue) }
                    // Only the person's own world may lead back to the paper.
                    if (activeReady.design == null) drain() else if (runWorldBuildSafely("ai_first", { Log.w(TRANSITION_TAG, it) }, block = drain) == null) {
                        nearPainting?.cancel()
                        freeUnshown()
                        unbuildable = true
                        val own = scenes.own(snap.strokes).also { unshown.scene = it } ?: run {
                            handleFailure()
                            return@runEnterWithGuard false
                        }
                        ready = own
                        mount(own)
                    }
                }
                if (mountedFirst && activeReady != null && uploadQueue.isEmpty() && !timeline.isUploaded && timeline.onWorldUploaded(gen) && !uploadedLogged) {
                    uploadedLogged = true
                    val nowMs = SystemClock.elapsedRealtime()
                    Log.i(
                        TRANSITION_TAG,
                        "enter_to_solid_ms=${nowMs - enterStartMs} build_ms=${activeReady.buildMs} " +
                            "upload_ms=${nowMs - uploadStartMs} cache_hit=$cacheHit sculp_tris=${activeReady.totalTris} " +
                            "$uploads",
                    )
                }
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val prevPhase = timeline.phase
                    timeline.tick(dt)
                    worldSound.tick(dt)
                    completion?.frame(dt)
                    // The winding that outlasts its sound goes on softly.
                    if (!windingOn && !timeline.phase.let { it == EnterWorldTimeline.Phase.BLOOMING || it == EnterWorldTimeline.Phase.STEADY } && timeline.waySec >= CocoonMotion.WIND_SECONDS) {
                        windingOn = true
                        worldSound.play(dev.inkweaver.app.sound.SoundEvent.PAPER_WIND_TAIL)
                    }
                    val steady = timeline.phase == EnterWorldTimeline.Phase.STEADY
                    val design = activeReady?.design ?: completion?.shown
                    val waitingInk = timeline.isWaitingInk
                    onFrame(
                        snapshotFrame(dt).copy(
                            answered = answerTaken && !unbuildable,
                            painting = (waitingInk || steady) && completion?.isPainting == true,
                            waitingInk = waitingInk,
                            title = design?.name.takeIf { steady },
                            story = design?.story.takeIf { steady },
                            mood = design?.life?.mood.takeIf { steady },
                        ),
                    )
                    if (prevPhase != timeline.phase && timeline.phase == EnterWorldTimeline.Phase.BLOOMING) {
                        completeLogged = false
                        sunChimed = false
                        if (
                            prevPhase == EnterWorldTimeline.Phase.SWELL_AND_HOLD ||
                            prevPhase == EnterWorldTimeline.Phase.WAITING_INK ||
                            prevPhase == EnterWorldTimeline.Phase.HANDING_OVER
                        ) {
                            worldSound.onBloom()
                            worldSound.play(dev.inkweaver.app.sound.SoundEvent.COLOUR_COMES)
                        }
                        Log.i(TRANSITION_TAG, "bloom_spread_start mounted_s=${timeline.mountedElapsedSec}")
                    }
                    if (timeline.phase == EnterWorldTimeline.Phase.BLOOMING && !sunChimed && timeline.bloomProgress >= 0.82f) {
                        sunChimed = true
                        worldSound.play(dev.inkweaver.app.sound.SoundEvent.SUN)
                    }
                    if (timeline.phase == EnterWorldTimeline.Phase.STEADY && !completeLogged) {
                        completeLogged = true
                        val (tris, draws) = worldController.computeDrawnStats()
                        Log.i(TRANSITION_TAG, "bloom_complete mounted_s=${timeline.mountedElapsedSec} steady_tris=$tris peak_bloom_tris=${worldController.activePeakBloomTris} steady_draws=$draws peak_draws=${worldController.activePeakDrawCalls} since_enter_ms=${SystemClock.elapsedRealtime() - enterStartMs} $uploads")
                    }
                }
                lastNanos = now
            }
            isActive
        }
    }

    suspend fun runReturn(
        /** The seal was crushed: the world goes back by silk. */
        silk: Boolean,
        paused: () -> Boolean,
        onFrame: (TransitionFrame) -> Unit,
    ) {
        if (!timeline.isActiveWorld) return
        timeline.onReturn(silk)
        worldSound.onReturn()
        if (silk) worldSound.play(dev.inkweaver.app.sound.SoundEvent.PAPER_UNWIND)
        onFrame(snapshotFrame().copy(inkWaitProgress = 0f))
        var lastNanos = 0L
        while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
            val now = withFrameNanos { it }
            if (paused()) { lastNanos = 0L; continue }
            if (lastNanos != 0L) {
                val dt = (now - lastNanos) / 1_000_000_000f
                timeline.tick(dt)
                worldSound.tick(dt)
                onFrame(snapshotFrame().copy(inkWaitProgress = 0f))
            }
            lastNanos = now
        }
    }
}
