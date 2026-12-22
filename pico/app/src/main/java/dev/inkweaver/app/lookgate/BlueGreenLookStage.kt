package dev.inkweaver.app.lookgate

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
import androidx.compose.ui.platform.LocalContext
import com.pico.spatial.ui.foundation.content.SpatialView
import dev.inkweaver.app.platform.BlueGreenLookLaunchConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "BlueGreenLookGate"
private const val UPLOAD_FRAME_BUDGET_MS = 40L

/**
 * IW-10A R1 debug stage hosting:
 * - CPU mesh & bitmap generation off the main thread (`Dispatchers.Default`).
 * - Frame-sliced GPU texture & mesh uploads capped at ~40 ms/frame so no single block stalls the UI thread.
 * - Clean bloom sequence: holds 100% pure ink on paper for 2.0 s after mount, then spreads colour
 *   outward over 3.0 s.
 */
@Composable
fun BlueGreenLookStage() {
    val context = LocalContext.current
    val mode = BlueGreenLookLaunchConfig.mode
    val probeScene = remember { if (mode == "probe") BlueGreenProbeScene() else null }
    val lookScene = remember { if (mode != "probe") BlueGreenLookScene() else null }

    var preparedAssets by remember { mutableStateOf<PreparedLookAssets?>(null) }
    var spatialAttached by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(false) }
    var bloomProgress by remember(mode) {
        mutableFloatStateOf(if (mode == "full") 1f else 0f)
    }

    // Step 1: Prepare CPU geometry & bitmaps off the main thread
    LaunchedEffect(mode) {
        if (mode != "probe" && preparedAssets == null) {
            preparedAssets = withContext(Dispatchers.Default) {
                BlueGreenLookScene.prepareAssets(context)
            }
        }
    }

    // Step 2: Drain GPU texture uploads & mesh builds across frames (<= ~40 ms/frame budget)
    LaunchedEffect(mode, preparedAssets, spatialAttached) {
        val scene = lookScene ?: return@LaunchedEffect
        val assets = preparedAssets ?: return@LaunchedEffect
        if (!spatialAttached || mounted) return@LaunchedEffect

        val queue = scene.buildUploadQueue(
            prepared = assets,
            initialProgress = if (mode == "full") 1f else 0f,
            enableBloomOverlays = (mode == "bloom"),
        )
        var frames = 0
        var totalMainMs = 0L
        var maxFrameBlockMs = 0L
        var slowestTaskMs = 0L
        var slowestTaskName = "none"

        while (queue.isNotEmpty()) {
            withFrameNanos { }
            val frameStart = SystemClock.elapsedRealtime()
            var ranAny = false
            while (queue.isNotEmpty()) {
                val task = queue.removeFirst()
                val t0 = SystemClock.elapsedRealtime()
                task.run()
                val dt = SystemClock.elapsedRealtime() - t0
                if (dt > slowestTaskMs) {
                    slowestTaskMs = dt
                    slowestTaskName = task.name
                }
                ranAny = true
                if (SystemClock.elapsedRealtime() - frameStart >= UPLOAD_FRAME_BUDGET_MS) break
            }
            if (ranAny) {
                val frameElapsed = SystemClock.elapsedRealtime() - frameStart
                totalMainMs += frameElapsed
                if (frameElapsed > maxFrameBlockMs) maxFrameBlockMs = frameElapsed
                frames++
            }
        }

        scene.reveal(
            orbitDeg = BlueGreenLookLaunchConfig.orbitDeg,
            closeUp = BlueGreenLookLaunchConfig.closeUp,
        )
        val coldStartMs = if (BlueGreenLookLaunchConfig.launchRequestedUptimeMs > 0L) {
            SystemClock.elapsedRealtime() - BlueGreenLookLaunchConfig.launchRequestedUptimeMs
        } else {
            -1L
        }
        mounted = true
        Log.i(
            TAG,
            "stage_mounted mode=$mode upload_frames=$frames total_main_ms=$totalMainMs " +
                "max_frame_block_ms=$maxFrameBlockMs slowest_task=$slowestTaskName:$slowestTaskMs " +
                "cpu_mesh_ms=${assets.meshBuildMs} cpu_bitmap_ms=${assets.bitmaps.cpuBuildTimeMs} " +
                "cold_start_ms=$coldStartMs",
        )
    }

    // Step 3: Clean bloom timeline — hold pure ink on paper for 2.0 s, then spread colour over 3.0 s
    LaunchedEffect(mode, mounted) {
        if (mode != "bloom" || !mounted) return@LaunchedEffect
        // Ensure at least 2 composited pure-ink frames before starting the hold timer
        repeat(2) { withFrameNanos { } }
        Log.i(TAG, "bloom_hold_start progress=0.0")
        var elapsedSec = 0f
        var spreadLogged = false
        var lastNanos = 0L
        while (elapsedSec < 6.0f) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L) {
                val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                elapsedSec += dt
                val p = ((elapsedSec - 2.0f) / 3.0f).coerceIn(0f, 1f)
                if (p > 0f && !spreadLogged) {
                    spreadLogged = true
                    Log.i(TAG, "bloom_spread_start elapsed_s=$elapsedSec")
                }
                bloomProgress = p
            }
            lastNanos = now
        }
        bloomProgress = 1f
        Log.i(TAG, "bloom_complete elapsed_s=$elapsedSec")
    }

    DisposableEffect(Unit) {
        onDispose {
            probeScene?.release()
            lookScene?.release()
        }
    }

    SpatialView(
        modifier = Modifier.fillMaxSize(),
        initial = { content, _ ->
            if (probeScene != null) {
                val startMs = SystemClock.elapsedRealtime()
                probeScene.initialize(context)
                content.addEntity(probeScene.rootEntity)
                val buildMs = SystemClock.elapsedRealtime() - startMs
                mounted = true
                Log.i(TAG, "stage_mounted mode=probe scene_build_ms=$buildMs")
            } else if (lookScene != null) {
                content.addEntity(lookScene.rootEntity)
                spatialAttached = true
            }
        },
        update = { _, _ ->
            lookScene?.applyBloomProgress(bloomProgress)
        },
    )
}
