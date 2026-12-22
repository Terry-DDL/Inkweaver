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

/**
 * IW-10A debug stage hosting:
 * - `mode == "probe"`: SDK vertex-color / culling / far-clip probe
 * - `mode == "full"`: full blue-green painted landscape immediately at colour = 1
 * - `mode == "ink"`: monochrome ink-on-paper starting state at colour = 0
 * - `mode == "bloom"`: holds ink for 1.5 s, blooms outward in rings over 3.0 s, holds full colour
 *
 * All CPU mesh & bitmap generation runs on [Dispatchers.Default] so the main UI thread never
 * approaches Android's 5 s ANR threshold.
 */
@Composable
fun BlueGreenLookStage() {
    val context = LocalContext.current
    val mode = BlueGreenLookLaunchConfig.mode
    val probeScene = remember { if (mode == "probe") BlueGreenProbeScene() else null }
    val lookScene = remember { if (mode != "probe") BlueGreenLookScene() else null }

    var preparedAssets by remember { mutableStateOf<PreparedLookAssets?>(null) }
    var mounted by remember { mutableStateOf(false) }
    var bloomProgress by remember(mode) {
        mutableFloatStateOf(if (mode == "full") 1f else 0f)
    }

    // Prepare CPU geometry & bitmaps off the main thread
    LaunchedEffect(mode) {
        if (mode != "probe" && preparedAssets == null) {
            preparedAssets = withContext(Dispatchers.Default) {
                BlueGreenLookScene.prepareAssets(context)
            }
        }
    }

    // Drive 3.0 s outward ring bloom once the scene is actually mounted and visible
    LaunchedEffect(mode, mounted) {
        if (mode != "bloom" || !mounted) return@LaunchedEffect
        var elapsedSec = 0f
        var lastNanos = 0L
        while (elapsedSec < 5.5f) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L) {
                val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
                elapsedSec += dt
                val p = ((elapsedSec - 1.5f) / 3.0f).coerceIn(0f, 1f)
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
            }
        },
        update = { content, _ ->
            val assets = preparedAssets
            if (lookScene != null && assets != null && !mounted) {
                val uploadStart = SystemClock.elapsedRealtime()
                lookScene.initializeFromPrepared(
                    prepared = assets,
                    initialProgress = if (mode == "full") 1f else 0f,
                    enableBloomOverlays = (mode == "bloom"),
                )
                lookScene.setOrbitAroundQilinDegrees(BlueGreenLookLaunchConfig.orbitDeg)
                content.addEntity(lookScene.rootEntity)
                val mainThreadMs = SystemClock.elapsedRealtime() - uploadStart
                val coldStartMs = if (BlueGreenLookLaunchConfig.launchRequestedUptimeMs > 0L) {
                    SystemClock.elapsedRealtime() - BlueGreenLookLaunchConfig.launchRequestedUptimeMs
                } else {
                    -1L
                }
                mounted = true
                Log.i(
                    TAG,
                    "stage_mounted mode=$mode main_thread_ms=$mainThreadMs " +
                        "cpu_mesh_ms=${assets.meshBuildMs} cpu_bitmap_ms=${assets.bitmaps.cpuBuildTimeMs} " +
                        "cold_start_ms=$coldStartMs",
                )
            }
            lookScene?.applyBloomProgress(bloomProgress)
        },
    )
}
