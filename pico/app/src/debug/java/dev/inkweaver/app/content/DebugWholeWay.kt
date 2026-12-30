package dev.inkweaver.app.content

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import dev.inkweaver.app.paint.WorldSceneController
import dev.inkweaver.app.sound.WorldSound
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableSharedFlow

private const val WW_TAG = "InkweaverFreeInk"
private const val HEAD_TAG = "InkweaverHead"
private const val VIS_TAG = "InkweaverVisitor"

/** Debug-only command bus and state for whole-way emulator verification (IW-41 R1, IW-47, IW-51, IW-111). */
object DebugWholeWay {
    val commands = MutableSharedFlow<String>(extraBufferCapacity = 16)
    @Volatile var headOverride: FloatArray? = null
    @Volatile var walkX = 0f
    @Volatile var walkY = 1.65f
    @Volatile var walkZ = 7f
    @Volatile var targetX = 0f
    @Volatile var targetY = 1.65f
    @Volatile var targetZ = 7f
    @Volatile var walkSpeed = 1.2f
    @Volatile var walkYawDeg = 0f
    @Volatile var targetYawDeg = 0f
    @Volatile var gliding = false
    @Volatile var downDeg = 0f
    @Volatile var visitStep = "wait"
    @Volatile var injectedFault = "none" // none | feet | scale | stuck
}

/** Logs the live Enter seal placement in panel dp, world metres, and normalized screen coords (debug only). */
internal fun logDebugSealPlacement(cxDp: Float, cyDp: Float, panelW: Float, panelH: Float) {
    val c = ContractToWorldTransform.PAPER_PANEL_CENTER_WORLD
    val eye = ContractToWorldTransform.REFERENCE_EYE_WORLD
    val wx = c.x + (cxDp / panelW - 0.5f) * ContractToWorldTransform.PAPER_PANEL_WIDTH_M
    val wy = c.y - (cyDp / panelH - 0.5f) * ContractToWorldTransform.PAPER_PANEL_HEIGHT_M
    val wz = c.z
    val dz = (eye.z - wz).coerceAtLeast(0.05f)
    val tanHalfFov = 0.673f // PICO emulator symmetric projection ratio
    val u = (0.5f + ((wx - eye.x) / dz) * 0.5f / tanHalfFov).coerceIn(0f, 1f)
    val v = (0.5f - ((wy - eye.y) / dz) * 0.5f / tanHalfFov).coerceIn(0f, 1f)
    Log.i(
        VIS_TAG,
        "seal_panel=%.1f,%.1f seal_world=%.3f,%.3f,%.3f seal_screen=%.4f,%.4f".format(
            java.util.Locale.US, cxDp, cyDp, wx, wy, wz, u, v,
        ),
    )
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
    rawHmdHead: () -> FloatArray?,
    hmdStatus: () -> String,
    onEnter: () -> Unit,
    onReturn: () -> Unit,
    onDesk: (String) -> Unit,
): () -> FloatArray? {
    val context = LocalContext.current
    val latestEntered by rememberUpdatedState(isEntered)
    val latestSharedReady by rememberUpdatedState(sharedReady)
    val latestOnEnter by rememberUpdatedState(onEnter)
    val latestOnReturn by rememberUpdatedState(onReturn)
    val latestOnDesk by rememberUpdatedState(onDesk)
    LaunchedEffect(isEntered) {
        if (!isEntered) return@LaunchedEffect
        var prevN = 0L
        var maxFrameMs = 0L
        var peakPlayers = 0
        var lastLogSec = 0L
        var lastVisSec = 0L
        var lastHeadLogNs = 0L
        var lastHx = Float.NaN; var lastHy = Float.NaN; var lastHz = Float.NaN
        var lastHeadNs = 0L
        var prevFeet: FloatArray? = null
        var maxFootSlide = 0f
        var maxGapWindowMs = 0L
        var stuckAnchorX = Float.NaN
        var stuckAnchorZ = Float.NaN
        var aiReadyLogged = false
        val startNs = System.nanoTime()
        val frames = ArrayList<Long>(512)
        while (isEntered) {
            val n = withFrameNanos { it }
            if (prevN != 0L) {
                val fms = (n - prevN) / 1_000_000L
                if (fms in 1..10_000) {
                    maxFrameMs = maxOf(maxFrameMs, fms)
                    maxGapWindowMs = maxOf(maxGapWindowMs, fms)
                    frames.add(fms)
                }
            }
            val frameDt = if (prevN != 0L) ((n - prevN) / 1e9f).coerceIn(0f, 0.05f) else 0.016f
            prevN = n
            if (DebugWholeWay.gliding) {
                val d = frameDt
                val dx = DebugWholeWay.targetX - DebugWholeWay.walkX
                val dy = DebugWholeWay.targetY - DebugWholeWay.walkY
                val dz = DebugWholeWay.targetZ - DebugWholeWay.walkZ
                val dist = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                val maxMove = DebugWholeWay.walkSpeed * d
                val movedPos = dist > 1e-3f
                if (movedPos) {
                    val k = if (dist <= maxMove) 1f else maxMove / dist
                    DebugWholeWay.walkX += dx * k
                    DebugWholeWay.walkY += dy * k
                    DebugWholeWay.walkZ += dz * k
                }
                val dyaw = DebugWholeWay.targetYawDeg - DebugWholeWay.walkYawDeg
                val maxTurn = 90f * d
                val movedYaw = abs(dyaw) > 0.05f
                if (movedYaw) {
                    DebugWholeWay.walkYawDeg += dyaw.coerceIn(-maxTurn, maxTurn)
                }
                val wx = DebugWholeWay.walkX; val wy = DebugWholeWay.walkY; val wz = DebugWholeWay.walkZ
                // The visitor looks the way the view is turned.
                val turned = DebugWholeWay.walkYawDeg * (Math.PI.toFloat() / 180f)
                DebugWholeWay.headOverride = floatArrayOf(wx, wy, wz, -kotlin.math.sin(turned), -kotlin.math.cos(turned))
                worldController.setWalkView(-wx, 1.65f - wy, 7f - wz, DebugWholeWay.walkYawDeg, DebugWholeWay.downDeg)
                if (!movedPos && !movedYaw) DebugWholeWay.gliding = false
            }
            peakPlayers = maxOf(peakPlayers, worldSound.activePlayerCount)
            if (!aiReadyLogged && isAiReady()) {
                aiReadyLogged = true
                Log.i(WW_TAG, "ww_ai_ready moving=${worldController.creatureMoves} players=${worldSound.activePlayerCount}")
            }
            if (n - lastHeadLogNs >= 500_000_000L) {
                lastHeadLogNs = n
                val active = DebugWholeWay.headOverride ?: rawHmdHead()
                val raw = rawHmdHead()
                val sp = worldController.subjectPlace()
                if (active != null) {
                    val dist = kotlin.math.sqrt(
                        (active[0] - sp.x) * (active[0] - sp.x) +
                            (active[1] - sp.y) * (active[1] - sp.y) +
                            (active[2] - sp.z) * (active[2] - sp.z),
                    )
                    val speed = if (!lastHx.isNaN() && lastHeadNs > 0L) {
                        val dt = ((n - lastHeadNs) / 1e9f).coerceAtLeast(1e-3f)
                        kotlin.math.sqrt(
                            (active[0] - lastHx) * (active[0] - lastHx) +
                                (active[1] - lastHy) * (active[1] - lastHy) +
                                (active[2] - lastHz) * (active[2] - lastHz),
                        ) / dt
                    } else 0f
                    lastHx = active[0]; lastHy = active[1]; lastHz = active[2]; lastHeadNs = n
                    val src = if (DebugWholeWay.headOverride != null) "walk" else "hmd"
                    val rawStr = if (raw != null) "%.2f,%.2f,%.2f".format(raw[0], raw[1], raw[2]) else "null"
                    Log.i(
                        HEAD_TAG,
                        "src=$src head=%.2f,%.2f,%.2f dist=%.2f speed=%.2f raw=%s %s".format(
                            active[0], active[1], active[2], dist, speed, rawStr, hmdStatus(),
                        ),
                    )
                } else {
                    Log.i(HEAD_TAG, "src=none head=null dist=-1 speed=0 ${hmdStatus()}")
                }
            }
            val nowSec = n / 1_000_000_000L
            // Once-per-second debug-only visitor telemetry (IW-111).
            if (nowSec - lastVisSec >= 1L) {
                lastVisSec = nowSec
                val snap = worldController.debugBodySnapshot()
                if (snap != null) {
                    // Measure max planted-foot horizontal slide across consecutive seconds.
                    val pf = prevFeet
                    val cf = snap.feetWorld
                    if (pf != null && pf.size == cf.size) {
                        for (i in cf.indices step 3) {
                            val wy = cf[i + 1]; val pwy = pf[i + 1]
                            if (wy <= 0.045f && pwy <= 0.045f) {
                                val slide = kotlin.math.hypot(cf[i] - pf[i], cf[i + 2] - pf[i + 2])
                                if (slide > maxFootSlide) maxFootSlide = slide
                            }
                        }
                    }
                    prevFeet = cf.copyOf()

                    val fault = DebugWholeWay.injectedFault
                    val repScale = if (fault == "scale" && (n - startNs) > 3_000_000_000L) snap.scale * 1.18f else snap.scale
                    val repSlide = if (fault == "feet" && (n - startNs) > 2_000_000_000L) maxFootSlide + 0.035f else maxFootSlide
                    val repGap = maxGapWindowMs
                    maxGapWindowMs = 0L
                    // Dedicated `stuck` fault: freeze reported body position so it stays still even when the person approaches 0.5 m.
                    if (fault == "stuck" && stuckAnchorX.isNaN()) {
                        stuckAnchorX = snap.x; stuckAnchorZ = snap.z
                    }
                    val bx = if (fault == "stuck") stuckAnchorX else snap.x
                    val bz = if (fault == "stuck") stuckAnchorZ else snap.z

                    val activeHead = DebugWholeWay.headOverride ?: rawHmdHead()
                    val hx = activeHead?.get(0) ?: DebugWholeWay.walkX
                    val hy = activeHead?.get(1) ?: DebugWholeWay.walkY
                    val hz = activeHead?.get(2) ?: DebugWholeWay.walkZ
                    val dist = kotlin.math.hypot(hx - bx, hz - bz)
                    val hasNan = !bx.isFinite() || !snap.y.isFinite() || !bz.isFinite() ||
                        !repScale.isFinite() || !snap.minFootY.isFinite() || !repSlide.isFinite() || !dist.isFinite()
                    val hasLimbs = snap.feetWorld.isNotEmpty()
                    val tSec = (n - startNs) / 1e9f
                    Log.i(
                        VIS_TAG,
                        "vis t=%.2f step=%s body=%.3f,%.3f,%.3f scale=%.4f foot_y=%.4f foot_slide=%.4f dist=%.3f head=%.2f,%.2f,%.2f down=%.1f radius=%.3f gap_ms=%d nan=%s moving=%s limbs=%s".format(
                            java.util.Locale.US,
                            tSec, DebugWholeWay.visitStep, bx, snap.y, bz,
                            repScale, snap.minFootY, repSlide, dist, hx, hy, hz,
                            DebugWholeWay.downDeg, snap.radius, repGap, hasNan, snap.moving, hasLimbs,
                        ),
                    )
                }
            }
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
                // Enter with the sheet as it is, so that the world built ahead is used (IW-223 films).
                cmd == "go" -> latestOnEnter()
                cmd.startsWith("desk:") -> latestOnDesk(cmd.substringAfter("desk:"))
                cmd.startsWith("enter") || cmd.startsWith("draw") -> {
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
                    if (cmd.startsWith("draw")) Log.i(WW_TAG, "ww_draw strokes=${inkState.strokes.size}")
                    else if (!latestEntered && latestSharedReady) {
                        latestOnEnter()
                        Log.i(WW_TAG, "ww_enter idx=$idx strokes=${inkState.strokes.size}")
                    } else {
                        Log.i(WW_TAG, "ww_enter_skipped idx=$idx entered=$latestEntered shared=$latestSharedReady")
                    }
                }
                cmd.startsWith("ink:") -> {
                    val name = cmd.substringAfter("ink:").substringAfterLast('/').ifBlank { "ink.txt" }
                    val file = File(context.getExternalFilesDir(null), name)
                    inkState.reset()
                    if (file.isFile) loadMeasuredInk(inkState, file)
                    if (!latestEntered && latestSharedReady) {
                        latestOnEnter()
                        Log.i(WW_TAG, "ww_enter ink=$name strokes=${inkState.strokes.size}")
                    } else {
                        Log.i(WW_TAG, "ww_enter_skipped ink=$name entered=$latestEntered shared=$latestSharedReady file=${file.isFile}")
                    }
                }
                cmd == "clock" -> Log.i(WW_TAG, "ww_clock t=${"%.2f".format(java.util.Locale.US, moverTimeSec())}")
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
                    DebugWholeWay.downDeg = 0f
                    DebugWholeWay.headOverride = null
                    DebugWholeWay.gliding = false
                    DebugWholeWay.walkX = 0f; DebugWholeWay.walkY = 1.65f; DebugWholeWay.walkZ = 7f
                    DebugWholeWay.targetX = 0f; DebugWholeWay.targetY = 1.65f; DebugWholeWay.targetZ = 7f
                    DebugWholeWay.walkYawDeg = 0f; DebugWholeWay.targetYawDeg = 0f
                    worldController.setWalkView(0f, 0f, 0f, 0f)
                    Log.i(WW_TAG, "ww_far")
                }
                cmd.startsWith("walk:") || cmd.startsWith("run:") -> {
                    val isRun = cmd.startsWith("run:")
                    val arg = cmd.substringAfter(":")
                    val step = if (isRun) 2.5f else 1.0f
                    val yawRad = DebugWholeWay.targetYawDeg * (Math.PI.toFloat() / 180f)
                    val fx = -kotlin.math.sin(yawRad); val fz = -kotlin.math.cos(yawRad)
                    val rx = kotlin.math.cos(yawRad); val rz = -kotlin.math.sin(yawRad)
                    DebugWholeWay.walkSpeed = if (isRun) 3.0f else 1.2f
                    when {
                        arg == "reset" -> {
                            DebugWholeWay.gliding = false
                            DebugWholeWay.headOverride = null
                            DebugWholeWay.walkX = 0f; DebugWholeWay.walkY = 1.65f; DebugWholeWay.walkZ = 7f
                            DebugWholeWay.targetX = 0f; DebugWholeWay.targetY = 1.65f; DebugWholeWay.targetZ = 7f
                            DebugWholeWay.walkYawDeg = 0f; DebugWholeWay.targetYawDeg = 0f
                            worldController.setWalkView(0f, 0f, 0f, 0f)
                        }
                        arg == "w" || arg == "f" -> { DebugWholeWay.targetX += fx * step; DebugWholeWay.targetZ += fz * step }
                        arg == "s" || arg == "b" -> { DebugWholeWay.targetX -= fx * step; DebugWholeWay.targetZ -= fz * step }
                        arg == "a" || arg == "l" -> { DebugWholeWay.targetX -= rx * step; DebugWholeWay.targetZ -= rz * step }
                        arg == "d" || arg == "r" -> { DebugWholeWay.targetX += rx * step; DebugWholeWay.targetZ += rz * step }
                        arg == "round" -> {
                            val r = kotlin.math.hypot(DebugWholeWay.targetX, DebugWholeWay.targetZ).coerceAtLeast(2.2f)
                            val a = kotlin.math.atan2(DebugWholeWay.targetX, DebugWholeWay.targetZ) + (Math.PI.toFloat() / 6f)
                            DebugWholeWay.targetX = r * kotlin.math.sin(a)
                            DebugWholeWay.targetZ = r * kotlin.math.cos(a)
                        }
                        arg.startsWith("goto:") -> {
                            val parts = arg.substringAfter("goto:").split(",")
                            if (parts.size >= 3) {
                                DebugWholeWay.targetX = parts[0].toFloat()
                                DebugWholeWay.targetY = parts[1].toFloat()
                                DebugWholeWay.targetZ = parts[2].toFloat()
                            }
                        }
                    }
                    if (arg != "reset") {
                        DebugWholeWay.gliding = true
                        DebugWholeWay.headOverride = floatArrayOf(DebugWholeWay.walkX, DebugWholeWay.walkY, DebugWholeWay.walkZ)
                    }
                    Log.i(HEAD_TAG, "walk cmd=$cmd speed=${DebugWholeWay.walkSpeed} target=%.2f,%.2f,%.2f yaw=%.0f".format(DebugWholeWay.targetX, DebugWholeWay.targetY, DebugWholeWay.targetZ, DebugWholeWay.targetYawDeg))
                }
                cmd == "look:l" || cmd == "look:r" -> {
                    DebugWholeWay.targetYawDeg += if (cmd == "look:l") 25f else -25f
                    DebugWholeWay.gliding = true
                    DebugWholeWay.headOverride = floatArrayOf(DebugWholeWay.walkX, DebugWholeWay.walkY, DebugWholeWay.walkZ)
                    Log.i(HEAD_TAG, "look cmd=$cmd yaw=%.0f".format(DebugWholeWay.targetYawDeg))
                }
                // Turns the view to the body, wherever it went; "aim:down" looks at the ground under it.
                cmd == "aim" || cmd == "aim:down" -> {
                    val sp = worldController.subjectPlace()
                    val dx = sp.x - DebugWholeWay.walkX; val dz = sp.z - DebugWholeWay.walkZ
                    val at = if (cmd == "aim") 0.3f else 0f
                    val down = kotlin.math.atan2(DebugWholeWay.walkY - at, kotlin.math.hypot(dx, dz)) * (180f / Math.PI.toFloat())
                    DebugWholeWay.downDeg = if (cmd == "aim") (down - 4f).coerceAtLeast(0f) else down + 10f
                    DebugWholeWay.targetYawDeg = kotlin.math.atan2(-dx, -dz) * (180f / Math.PI.toFloat())
                    DebugWholeWay.walkYawDeg = DebugWholeWay.targetYawDeg
                    DebugWholeWay.gliding = true
                    Log.i(HEAD_TAG, "aim yaw=%.0f down=%.0f body=%.2f,%.2f,%.2f".format(DebugWholeWay.targetYawDeg, DebugWholeWay.downDeg, sp.x, sp.y, sp.z))
                }
                cmd.startsWith("step:") -> {
                    DebugWholeWay.visitStep = cmd.substringAfter("step:").ifBlank { "wait" }
                    Log.i(VIS_TAG, "vis_step=${DebugWholeWay.visitStep}")
                }
                cmd.startsWith("fault:") -> {
                    DebugWholeWay.injectedFault = cmd.substringAfter("fault:").ifBlank { "none" }
                    Log.i(VIS_TAG, "vis_fault=${DebugWholeWay.injectedFault}")
                }
                cmd == "return" -> {
                    DebugWholeWay.downDeg = 0f
                    DebugWholeWay.headOverride = null
                    DebugWholeWay.gliding = false
                    DebugWholeWay.walkX = 0f; DebugWholeWay.walkY = 1.65f; DebugWholeWay.walkZ = 7f
                    DebugWholeWay.targetX = 0f; DebugWholeWay.targetY = 1.65f; DebugWholeWay.targetZ = 7f
                    DebugWholeWay.walkYawDeg = 0f; DebugWholeWay.targetYawDeg = 0f
                    worldController.setWalkView(0f, 0f, 0f, 0f)
                    latestOnReturn()
                    Log.i(WW_TAG, "ww_return players=${worldSound.activePlayerCount} open_ctrl=${worldSound.openControllerCount}")
                }
            }
        }
    }
    return { DebugWholeWay.headOverride }
}

/**
 * One stroke per block of `x y r` lines, in metres on the sheet, r the drawn half-width.
 * A blank line ends a stroke. A single point keeps the half he drew.
 */
private fun loadMeasuredInk(ink: FreeInkState, file: File) {
    val blocks = ArrayList<ArrayList<FloatArray>>()
    var current = ArrayList<FloatArray>()
    file.bufferedReader().useLines { lines ->
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) {
                if (current.isNotEmpty()) {
                    blocks.add(current)
                    current = ArrayList()
                }
                continue
            }
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2) continue
            val x = parts[0].toFloatOrNull() ?: continue
            val y = parts[1].toFloatOrNull() ?: continue
            val half = parts.getOrNull(2)?.toFloatOrNull() ?: 0.004f
            current.add(floatArrayOf(x, y, half))
        }
    }
    if (current.isNotEmpty()) blocks.add(current)
    for (block in blocks) {
        if (block.isEmpty()) continue
        ink.commitMeasured(block.map { PaperPoint(it[0], it[1]) }, block.map { it[2] })
    }
}
