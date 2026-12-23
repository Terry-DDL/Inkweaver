package dev.inkweaver.app.content

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.withFrameNanos
import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.paint.PaintedBatchRenderer
import dev.inkweaver.app.paint.PreparedKitScene
import dev.inkweaver.app.paint.UploadTask
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.paint.runEnterWithGuard
import dev.inkweaver.app.paint.runWorldBuildSafely
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TRANSITION_TAG = "InkweaverFreeInk"

/** UI-facing transition values emitted by [TransitionDriver] each frame. */
internal data class TransitionFrame(
    val worldOpacity: Float,
    val paperOpacity: Float,
    val inkWaitProgress: Float,
    val bloomProgress: Float,
    val swellScaleZ: Float,
    val moverDeltaSec: Float = 0f,
)

/**
 * Runs the Enter upload/fade/swell/hold/bloom loop and the Return drain loop outside Compose UI
 * so [HomeStage] stays a thin state binder.
 */
internal class TransitionDriver(
    private val timeline: EnterWorldTimeline,
    private val worldController: WorldSceneController,
    private val sceneCache: PreparedSceneCache<PreparedKitScene>,
    private val paperProxy: PaperProxyOverlay,
) {
    private fun snapshotFrame(dt: Float = 0f) = TransitionFrame(
        worldOpacity = timeline.worldOpacity,
        paperOpacity = timeline.paperOpacity,
        inkWaitProgress = timeline.inkWaitProgress,
        bloomProgress = timeline.bloomProgress,
        swellScaleZ = timeline.swellScaleZ,
        moverDeltaSec = dt,
    )

    suspend fun CoroutineScope.runEnter(
        snap: FreeInkEntrySnapshot,
        brushes: InkPaperBrushes,
        bounds: CanvasPanelBounds,
        onBuildFailed: () -> Unit,
        onFrame: (TransitionFrame) -> Unit,
    ) {
        val enterStartMs = SystemClock.elapsedRealtime()
        timeline.onEnter()
        val gen = timeline.generation
        onFrame(snapshotFrame())

        var prepared: PreparedKitScene? = null
        var uploadQueue = ArrayDeque<UploadTask>()
        var cacheHit = false
        val freeUnshown: () -> Unit = {
            prepared?.recycleUnusedBitmaps()
            prepared = null
            uploadQueue.clear()
        }
        val handleFailure: () -> Unit = {
            freeUnshown()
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
            onCancel = freeUnshown,
        ) {
            paperProxy.uploadSnapshot(brushes, snap.strokes, bounds)
            while (!worldController.isSharedReady) withFrameNanos { }
            val (cachedHit, stale) = sceneCache.takeIfMatches(snap.sourceRevision)
            stale?.recycleUnusedBitmaps()
            prepared = cachedHit?.also { cacheHit = true }
                ?: worldController.prepareDrawingScene(snap.strokes, CancelCheck { !isActive })
            val ready = prepared ?: run {
                handleFailure()
                return@runEnterWithGuard false
            }
            if (!isActive) return@runEnterWithGuard false
            uploadQueue = worldController.beginMountScene(ready)
            // Painted ahead, the near ground is in the queue already. Otherwise the world shows first and the ground fades in.
            val near = ready.nearGround
            val nearPainting = launch { runWorldBuildSafely("near_ground", { Log.w(TRANSITION_TAG, it) }) { worldController.prepareNearGround(ready) } }
            var nearPending = true

            val uploadStartMs = SystemClock.elapsedRealtime()
            var maxMs = 0L; var slowest = "none"; var lastNanos = 0L
            var uploadedLogged = false; var spreadLogged = false; var completeLogged = false
            while (isActive) {
                val now = withFrameNanos { it }
                if (nearPending && nearPainting.isCompleted) {
                    nearPending = false
                    // A failed painting is logged and leaves nothing to upload: the large ground is enough.
                    worldController.enqueueNearGround(uploadQueue, near)
                }
                if (uploadQueue.isNotEmpty()) {
                    val (nm, ns) = PaintedBatchRenderer.drainQueueStep(uploadQueue, budgetMs = 18L, maxMs, slowest)
                    maxMs = nm; slowest = ns
                }
                if (uploadQueue.isEmpty() && !timeline.isUploaded && timeline.onWorldUploaded(gen) && !uploadedLogged) {
                    uploadedLogged = true
                    val nowMs = SystemClock.elapsedRealtime()
                    Log.i(
                        TRANSITION_TAG,
                        "enter_to_solid_ms=${nowMs - enterStartMs} build_ms=${ready.buildMs} " +
                            "upload_ms=${nowMs - uploadStartMs} cache_hit=$cacheHit sculp_tris=${ready.totalTris} " +
                            "max_main_block_ms=$maxMs slowest_sdk_call=$slowest",
                    )
                }
                if (lastNanos != 0L) {
                    val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val prevPhase = timeline.phase
                    timeline.tick(dt)
                    onFrame(snapshotFrame(dt))
                    if (prevPhase == EnterWorldTimeline.Phase.SWELL_AND_HOLD && timeline.phase == EnterWorldTimeline.Phase.BLOOMING && !spreadLogged) {
                        spreadLogged = true; Log.i(TRANSITION_TAG, "bloom_spread_start mounted_s=${timeline.mountedElapsedSec}")
                    }
                    if (timeline.phase == EnterWorldTimeline.Phase.STEADY && !completeLogged) {
                        completeLogged = true
                        val (tris, draws) = worldController.computeDrawnStats()
                        Log.i(TRANSITION_TAG, "bloom_complete mounted_s=${timeline.mountedElapsedSec} steady_tris=$tris peak_bloom_tris=${worldController.activePeakBloomTris} steady_draws=$draws peak_draws=${worldController.activePeakDrawCalls}")
                    }
                }
                lastNanos = now
            }
            isActive
        }
    }

    suspend fun runReturn(onFrame: (TransitionFrame) -> Unit) {
        if (!timeline.isActiveWorld) return
        timeline.onReturn()
        onFrame(snapshotFrame().copy(inkWaitProgress = 0f))
        var lastNanos = 0L
        while (timeline.phase == EnterWorldTimeline.Phase.RETURNING) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L) {
                timeline.tick((now - lastNanos) / 1_000_000_000f)
                onFrame(snapshotFrame().copy(inkWaitProgress = 0f))
            }
            lastNanos = now
        }
    }
}
