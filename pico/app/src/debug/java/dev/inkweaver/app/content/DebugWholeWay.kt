package dev.inkweaver.app.content

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.sound.WorldSound
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableSharedFlow

private const val WW_TAG = "InkweaverFreeInk"

/** Debug-only command bus and state for whole-way emulator verification (IW-41 R1). */
object DebugWholeWay {
    val commands = MutableSharedFlow<String>(extraBufferCapacity = 8)
    @Volatile var headOverride: FloatArray? = null
}

@Composable
internal fun rememberDebugWholeWay(
    inkState: FreeInkState,
    isEntered: Boolean,
    sharedReady: Boolean,
    moverTimeSec: () -> Float,
    worldSound: WorldSound,
    worldController: WorldSceneController,
    isAiReady: () -> Boolean,
    onEnter: () -> Unit,
    onReturn: () -> Unit,
): () -> FloatArray? {
    val latestEntered by rememberUpdatedState(isEntered)
    val latestSharedReady by rememberUpdatedState(sharedReady)
    val latestOnEnter by rememberUpdatedState(onEnter)
    val latestOnReturn by rememberUpdatedState(onReturn)
    LaunchedEffect(isEntered) {
        if (!isEntered) return@LaunchedEffect
        var prevN = 0L
        var maxFrameMs = 0L
        var peakPlayers = 0
        var lastLogSec = 0L
        var aiReadyLogged = false
        val frames = ArrayList<Long>(512)
        while (isEntered) {
            val n = withFrameNanos { it }
            if (prevN != 0L) {
                val fms = (n - prevN) / 1_000_000L
                if (fms in 1..2000) {
                    maxFrameMs = maxOf(maxFrameMs, fms)
                    frames.add(fms)
                }
            }
            prevN = n
            peakPlayers = maxOf(peakPlayers, worldSound.activePlayerCount)
            if (!aiReadyLogged && isAiReady()) {
                aiReadyLogged = true
                Log.i(WW_TAG, "ww_ai_ready moving=${worldController.creatureMoves} players=${worldSound.activePlayerCount}")
            }
            val nowSec = n / 1_000_000_000L
            if (nowSec - lastLogSec >= 2L) {
                lastLogSec = nowSec
                frames.sort()
                if (frames.isNotEmpty()) {
                    Log.i(
                        WW_TAG,
                        "ww_frames n=${frames.size} mid=${frames[frames.size / 2]} p95=${frames[frames.size * 95 / 100]} " +
                            "max=${frames.last()} over25=${frames.count { it > 25 }} " +
                            "draws=${worldController.activeDrawCalls} tris=${worldController.activeSteadyTris} " +
                            "peak_draws=${worldController.activePeakDrawCalls} peak_tris=${worldController.activePeakBloomTris}",
                    )
                }
                frames.clear()
                Log.i(WW_TAG, "ww_stats max_frame_ms=$maxFrameMs peak_players=$peakPlayers open_ctrl=${worldSound.openControllerCount} moving=${worldController.creatureMoves}")
            }
        }
        Log.i(WW_TAG, "ww_round_end max_frame_ms=$maxFrameMs peak_players=$peakPlayers open_ctrl=${worldSound.openControllerCount}")
    }

    LaunchedEffect(Unit) {
        DebugWholeWay.commands.collect { cmd ->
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
                    if (!latestEntered && latestSharedReady) {
                        latestOnEnter()
                        Log.i(WW_TAG, "ww_enter idx=$idx strokes=${inkState.strokes.size}")
                    } else {
                        Log.i(WW_TAG, "ww_enter_skipped idx=$idx entered=$latestEntered shared=$latestSharedReady")
                    }
                }
                cmd == "touch" || cmd == "touch_own" -> {
                    val t0 = SystemClock.elapsedRealtime()
                    val beforePlayers = worldSound.activePlayerCount
                    val beforePose = worldController.subjectPoseKey()
                    val hit = worldController.reportTouchOfKind("CREATURE", moverTimeSec())
                        ?: worldController.reportTouchOfKind("SUBJECT", moverTimeSec())
                    Log.i(WW_TAG, "ww_touch tag=$cmd kind=${hit ?: "none"} players=${worldSound.activePlayerCount} t=${"%.2f".format(moverTimeSec())}")
                    if (hit != null) {
                        var reported = false
                        val deadlineMs = t0 + 1500L
                        while (!reported && SystemClock.elapsedRealtime() < deadlineMs) {
                            withFrameNanos { }
                            val soundNow = worldSound.activePlayerCount > beforePlayers
                            val moveNow = abs(worldController.subjectPoseKey() - beforePose) > 0.002f
                            if (soundNow || moveNow) {
                                val by = when {
                                    soundNow && moveNow -> "both"
                                    soundNow -> "sound"
                                    else -> "motion"
                                }
                                Log.i(WW_TAG, "ww_touch_first tag=$cmd kind=$hit dt_ms=${SystemClock.elapsedRealtime() - t0} by=$by")
                                reported = true
                            }
                        }
                        if (!reported) Log.i(WW_TAG, "ww_touch_first tag=$cmd kind=$hit dt_ms=-1 by=none")
                    }
                }
                cmd.startsWith("fx:") -> {
                    val fxName = cmd.substringAfter("fx:")
                    val ok = worldController.triggerLifeFx(fxName, moverTimeSec())
                    Log.i(WW_TAG, "ww_fx name=$fxName ok=$ok t=${"%.2f".format(moverTimeSec())}")
                }
                cmd.startsWith("tap:") -> {
                    val name = cmd.substringAfter("tap:")
                    Log.i(WW_TAG, "ww_tap name=$name hit=${worldController.debugTouchNamed(name, moverTimeSec())}")
                }
                cmd.startsWith("at:") -> {
                    val (x, y, z) = cmd.substringAfter("at:").split(",").map { it.toFloat() }
                    val hit = worldController.reportTouchOfKind("CREATURE", moverTimeSec(), x, y, z)
                        ?: worldController.reportTouchOfKind("SUBJECT", moverTimeSec(), x, y, z)
                    Log.i(WW_TAG, "ww_at p=$x,$y,$z kind=${hit ?: "none"}")
                }
                cmd == "names" -> Log.i(WW_TAG, "ww_names ${worldController.debugNames()}")
                cmd == "near" -> {
                    DebugWholeWay.headOverride = floatArrayOf(0f, 1.6f, 2.1f)
                    Log.i(WW_TAG, "ww_near players=${worldSound.activePlayerCount}")
                }
                cmd == "far" -> {
                    DebugWholeWay.headOverride = null
                    Log.i(WW_TAG, "ww_far")
                }
                cmd == "return" -> {
                    DebugWholeWay.headOverride = null
                    latestOnReturn()
                    Log.i(WW_TAG, "ww_return players=${worldSound.activePlayerCount} open_ctrl=${worldSound.openControllerCount}")
                }
            }
        }
    }
    return { DebugWholeWay.headOverride }
}
