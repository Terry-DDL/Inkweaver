package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.EyePart
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Associates one eye's [EyePart] vertex ranges with its owning [PaintedBatch] and vertex offset (IW-65). */
class EyeBatchBinding(
    val batch: PaintedBatch,
    val vertexOffset: Int,
    val part: EyePart,
)

/**
 * Pure-Kotlin per-frame eye gaze tracker and natural blinker (IW-65).
 *
 * Rotates eyeball + catchlight vertices around each eye's settled center toward the viewer (`localHead`),
 * and hinges upper and lower eyelid shells around the eye's horizontal axis during periodic blinks.
 * Operates in canonical rig space before `PartRig` skinning, so animated eyes stay rigidly attached to head
 * turns, walking, and posture changes with zero allocations per frame.
 */
internal class EyeRig private constructor(
    private val eyes: List<EyeEntry>,
    seed: Long,
) {
    private class EyeEntry(
        val batchIndex: Int,
        val cx: Float, val cy: Float, val cz: Float,
        val lx: Float, val ly: Float, val lz: Float,
        val rx: Float, val ry: Float, val rz: Float,
        val ux: Float, val uy: Float, val uz: Float,
        val ballVerts: IntArray,
        val restBall: FloatArray,
        val upperVerts: IntArray,
        val restUpper: FloatArray,
        val lowerVerts: IntArray,
        val restLower: FloatArray,
    )

    private var blinkClock = 0f
    private val firstBlinkAt = 2.6f + ((seed xor (seed ushr 17)) and 0xFFL).toFloat() / 255f * 2.2f
    private var nextBlinkAt = firstBlinkAt
    private var rngState = (seed * 6364136223846793005L + 1442695040888963407L) or 1L
    private var curYaw = FloatArray(eyes.size)
    private var curPitch = FloatArray(eyes.size)
    private var curBlink = 0f

    /** Current blink closure in `0..1` (0 open, 1 closed), exposed for JVM testing. */
    val blinkAmount: Float get() = curBlink

    /** Current gaze yaw of eye [i] in radians, exposed for JVM testing. */
    fun gazeYaw(i: Int): Float = curYaw[i]

    /** Current gaze pitch of eye [i] in radians, exposed for JVM testing. */
    fun gazePitch(i: Int): Float = curPitch[i]

    fun reset(bindings: Map<Int, PartRig.SkinBinding>) {
        blinkClock = 0f
        nextBlinkAt = firstBlinkAt
        curBlink = 0f
        for (i in eyes.indices) {
            curYaw[i] = 0f
            curPitch[i] = 0f
            val e = eyes[i]
            val bind = bindings[e.batchIndex] ?: continue
            restoreVerts(bind.basePos, e.ballVerts, e.restBall)
            restoreVerts(bind.basePos, e.upperVerts, e.restUpper)
            restoreVerts(bind.basePos, e.lowerVerts, e.restLower)
        }
    }

    /**
     * Advances gaze and blink by [dt] seconds and rewrites eye vertices in each batch's `basePos`.
     * [localHeadCanon] is the viewer's head position in canonical rig space, or null when unknown.
     * Returns true when any eye vertex moved.
     */
    fun update(
        dt: Float,
        localHeadCanon: FloatArray?,
        headTurnRad: Float,
        bindings: Map<Int, PartRig.SkinBinding>,
    ): Boolean {
        if (eyes.isEmpty() || dt <= 0f) return false
        val step = dt.coerceIn(0f, 0.05f)
        blinkClock += step
        val prevBlink = curBlink
        curBlink = evaluateBlink()

        val alpha = 1f - exp(-GAZE_RATE * step)
        var changed = abs(curBlink - prevBlink) > 1e-4f

        // Counter-rotate head yaw slightly so eyes lead naturally without over-turning past the viewer.
        val cHead = cos(-headTurnRad * 0.65f)
        val sHead = sin(-headTurnRad * 0.65f)

        for (i in eyes.indices) {
            val e = eyes[i]
            val bind = bindings[e.batchIndex] ?: continue
            var targetYaw = 0f
            var targetPitch = 0f
            if (localHeadCanon != null) {
                var dx = localHeadCanon[0] - e.cx
                val dy = localHeadCanon[1] - e.cy
                var dz = localHeadCanon[2] - e.cz
                // Rotate target back into rest-head frame around Y.
                val rdx = dx * cHead + dz * sHead
                val rdz = -dx * sHead + dz * cHead
                dx = rdx; dz = rdz
                val dFwd = dx * e.lx + dy * e.ly + dz * e.lz
                if (dFwd > -0.15f) {
                    val dRight = dx * e.rx + dy * e.ry + dz * e.rz
                    val dUp = dx * e.ux + dy * e.uy + dz * e.uz
                    val denom = max(dFwd, 0.25f)
                    targetYaw = atan2(dRight, denom).coerceIn(-MAX_YAW_RAD, MAX_YAW_RAD)
                    targetPitch = atan2(dUp, denom).coerceIn(-MAX_PITCH_RAD, MAX_PITCH_RAD)
                }
            }
            val ny = curYaw[i] + (targetYaw - curYaw[i]) * alpha
            val np = curPitch[i] + (targetPitch - curPitch[i]) * alpha
            if (abs(ny - curYaw[i]) > 1e-4f || abs(np - curPitch[i]) > 1e-4f) changed = true
            curYaw[i] = ny
            curPitch[i] = np

            // Write eyeball vertices rotated around (cx, cy, cz) by yaw around `up` and -pitch around `right`.
            rotateVertsYawPitch(bind.basePos, e.ballVerts, e.restBall, e.cx, e.cy, e.cz, e.ux, e.uy, e.uz, e.rx, e.ry, e.rz, ny, -np)
            // Hinge upper eyelid downward and lower eyelid slightly upward during a blink.
            val upperAngle = curBlink * UPPER_BLINK_RAD
            val lowerAngle = -curBlink * LOWER_BLINK_RAD
            rotateVertsAxis(bind.basePos, e.upperVerts, e.restUpper, e.cx, e.cy, e.cz, e.rx, e.ry, e.rz, upperAngle)
            rotateVertsAxis(bind.basePos, e.lowerVerts, e.restLower, e.cx, e.cy, e.cz, e.rx, e.ry, e.rz, lowerAngle)
        }
        return changed || curBlink > 1e-4f
    }

    private fun evaluateBlink(): Float {
        if (blinkClock < nextBlinkAt) return 0f
        val elapsed = blinkClock - nextBlinkAt
        val total = BLINK_CLOSE_SEC + BLINK_HOLD_SEC + BLINK_OPEN_SEC
        if (elapsed >= total) {
            rngState = rngState * 6364136223846793005L + 1442695040888963407L
            val u = ((rngState ushr 33) and 0xFFFFL).toFloat() / 65535f
            nextBlinkAt = blinkClock + MIN_BLINK_GAP_SEC + u * (MAX_BLINK_GAP_SEC - MIN_BLINK_GAP_SEC)
            return 0f
        }
        return when {
            elapsed < BLINK_CLOSE_SEC -> smoothstep(0f, BLINK_CLOSE_SEC, elapsed)
            elapsed < BLINK_CLOSE_SEC + BLINK_HOLD_SEC -> 1f
            else -> 1f - smoothstep(BLINK_CLOSE_SEC + BLINK_HOLD_SEC, total, elapsed)
        }
    }

    private fun restoreVerts(dst: FloatArray, verts: IntArray, rest: FloatArray) {
        for (k in verts.indices) {
            val o = verts[k] * 3; val r = k * 3
            dst[o] = rest[r]; dst[o + 1] = rest[r + 1]; dst[o + 2] = rest[r + 2]
        }
    }

    private fun rotateVertsAxis(
        dst: FloatArray, verts: IntArray, rest: FloatArray,
        cx: Float, cy: Float, cz: Float,
        ax: Float, ay: Float, az: Float,
        angle: Float,
    ) {
        if (abs(angle) < 1e-5f) { restoreVerts(dst, verts, rest); return }
        val c = cos(angle); val s = sin(angle); val oneMinusC = 1f - c
        for (k in verts.indices) {
            val r = k * 3
            val vx = rest[r] - cx; val vy = rest[r + 1] - cy; val vz = rest[r + 2] - cz
            val dot = vx * ax + vy * ay + vz * az
            val crx = ay * vz - az * vy; val cry = az * vx - ax * vz; val crz = ax * vy - ay * vx
            val o = verts[k] * 3
            dst[o] = cx + vx * c + crx * s + ax * dot * oneMinusC
            dst[o + 1] = cy + vy * c + cry * s + ay * dot * oneMinusC
            dst[o + 2] = cz + vz * c + crz * s + az * dot * oneMinusC
        }
    }

    private fun rotateVertsYawPitch(
        dst: FloatArray, verts: IntArray, rest: FloatArray,
        cx: Float, cy: Float, cz: Float,
        ux: Float, uy: Float, uz: Float,
        rx: Float, ry: Float, rz: Float,
        yaw: Float, pitch: Float,
    ) {
        if (abs(yaw) < 1e-5f && abs(pitch) < 1e-5f) { restoreVerts(dst, verts, rest); return }
        val cp = cos(pitch); val sp = sin(pitch); val omcp = 1f - cp
        val cyw = cos(yaw); val syw = sin(yaw); val omcy = 1f - cyw
        for (k in verts.indices) {
            val r = k * 3
            var vx = rest[r] - cx; var vy = rest[r + 1] - cy; var vz = rest[r + 2] - cz
            // Pitch around eye `right` axis first, then yaw around eye `up` axis.
            if (abs(pitch) >= 1e-5f) {
                val dp = vx * rx + vy * ry + vz * rz
                val px = ry * vz - rz * vy; val py = rz * vx - rx * vz; val pz = rx * vy - ry * vx
                val nx = vx * cp + px * sp + rx * dp * omcp
                val ny = vy * cp + py * sp + ry * dp * omcp
                val nz = vz * cp + pz * sp + rz * dp * omcp
                vx = nx; vy = ny; vz = nz
            }
            if (abs(yaw) >= 1e-5f) {
                val dy = vx * ux + vy * uy + vz * uz
                val yx = uy * vz - uz * vy; val yy = uz * vx - ux * vz; val yz = ux * vy - uy * vx
                val nx = vx * cyw + yx * syw + ux * dy * omcy
                val ny = vy * cyw + yy * syw + uy * dy * omcy
                val nz = vz * cyw + yz * syw + uz * dy * omcy
                vx = nx; vy = ny; vz = nz
            }
            val o = verts[k] * 3
            dst[o] = cx + vx; dst[o + 1] = cy + vy; dst[o + 2] = cz + vz
        }
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    companion object {
        private const val MAX_YAW_RAD = (24.0 * PI / 180.0).toFloat()
        private const val MAX_PITCH_RAD = (16.0 * PI / 180.0).toFloat()
        private const val UPPER_BLINK_RAD = (44.0 * PI / 180.0).toFloat()
        private const val LOWER_BLINK_RAD = (14.0 * PI / 180.0).toFloat()
        private const val GAZE_RATE = 10f
        private const val BLINK_CLOSE_SEC = 0.065f
        private const val BLINK_HOLD_SEC = 0.035f
        private const val BLINK_OPEN_SEC = 0.115f
        private const val MIN_BLINK_GAP_SEC = 2.8f
        private const val MAX_BLINK_GAP_SEC = 5.4f

        fun create(
            eyeBindings: List<EyeBatchBinding>,
            batchIndexByBatch: Map<PaintedBatch, Int>,
            rigBindings: Map<Int, PartRig.SkinBinding>,
            frame: BodyFrame,
            seed: Long,
        ): EyeRig? {
            if (eyeBindings.isEmpty()) return null
            val entries = ArrayList<EyeEntry>(eyeBindings.size)
            for (eb in eyeBindings) {
                val bIdx = batchIndexByBatch[eb.batch] ?: continue
                val sb = rigBindings[bIdx] ?: continue
                val p = eb.part
                val off = eb.vertexOffset
                val vc = sb.vertexCount

                fun collect(vararg ranges: IntRange, extra: IntArray = IntArray(0)): IntArray {
                    val list = ArrayList<Int>()
                    for (ex in extra) { val vi = off + ex; if (vi in 0 until vc) list += vi }
                    for (rg in ranges) for (v in rg) { val vi = off + v; if (vi in 0 until vc) list += vi }
                    return list.toIntArray()
                }
                fun copyCanon(verts: IntArray): FloatArray {
                    val out = FloatArray(verts.size * 3)
                    for (k in verts.indices) {
                        val o = verts[k] * 3
                        out[k * 3] = sb.basePos[o]; out[k * 3 + 1] = sb.basePos[o + 1]; out[k * 3 + 2] = sb.basePos[o + 2]
                    }
                    return out
                }

                val ballVerts = collect(p.ballRange, extra = intArrayOf(p.frontPoleVertex, p.backPoleVertex))
                val upperVerts = collect(p.upperLidRange)
                val lowerVerts = collect(p.lowerLidRange)
                if (ballVerts.isEmpty()) continue

                val cArr = floatArrayOf(p.center.x, p.center.y, p.center.z).also { frame.toCanonInPlace(it) }
                val lArr = floatArrayOf(p.center.x + p.look.x, p.center.y + p.look.y, p.center.z + p.look.z).also { frame.toCanonInPlace(it) }
                val rArr = floatArrayOf(p.center.x + p.right.x, p.center.y + p.right.y, p.center.z + p.right.z).also { frame.toCanonInPlace(it) }
                val uArr = floatArrayOf(p.center.x + p.up.x, p.center.y + p.up.y, p.center.z + p.up.z).also { frame.toCanonInPlace(it) }

                fun normDelta(a: FloatArray): FloatArray {
                    val dx = a[0] - cArr[0]; val dy = a[1] - cArr[1]; val dz = a[2] - cArr[2]
                    val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-5f)
                    return floatArrayOf(dx / len, dy / len, dz / len)
                }
                val l = normDelta(lArr); val r = normDelta(rArr); val u = normDelta(uArr)
                entries += EyeEntry(
                    batchIndex = bIdx,
                    cx = cArr[0], cy = cArr[1], cz = cArr[2],
                    lx = l[0], ly = l[1], lz = l[2],
                    rx = r[0], ry = r[1], rz = r[2],
                    ux = u[0], uy = u[1], uz = u[2],
                    ballVerts = ballVerts, restBall = copyCanon(ballVerts),
                    upperVerts = upperVerts, restUpper = copyCanon(upperVerts),
                    lowerVerts = lowerVerts, restLower = copyCanon(lowerVerts),
                )
            }
            return if (entries.isEmpty()) null else EyeRig(entries, seed)
        }
    }
}
