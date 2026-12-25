package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LegGuard
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.WaveAxis
import dev.inkweaver.app.touch.LifePlayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Background-prepared [PartRig] plus precomputed [PartRig.SkinBinding] per `SCULPTURE` batch index (IW-35). */
class PreparedPartRig internal constructor(
    internal val rig: PartRig,
    internal val bindingsByBatchIndex: Map<Int, PartRig.SkinBinding>,
)

/**
 * Single parametric procedural skeleton + dual-quaternion skinning (DQS) for any design (IW-35/IW-39).
 *
 * Driven strictly by geometry, `PartMove` (`STEP`, `FLAP`, `WAG`, `SWAY`, `WAVE`), and [MotionParams] — never by
 * subject kind or name. Builds a 5..7 bone body chain along the longest axis, 0..40 ground-reaching leg chains sorted
 * by place and side, and unified motion chains for all other movable limbs/fans.
 * Zero heap allocations in the per-frame [poseAt] / [SkinBinding.deform] hot path.
 */
internal class PartRig private constructor(
    val bones: List<Bone>,
    private val bodyBoneIndices: IntArray,
    private val legChains: List<LegChain>,
    private val motionChains: List<MotionChain>,
    private val bodyCenterX: Float,
    private val bodyCenterY: Float,
    private val bodyCenterZ: Float,
    val spineAxis: Int, // 0=X, 1=Y, 2=Z
    val groundY: Float,
    val frontSign: Float,
    val defaultMotion: MotionParams,
    /** The turn of the head and the track of a long body, or null when the drawing has neither. */
    val bend: BodyBend?,
    /** The other forms the living body can take, or null for a thing. */
    val form: BodyForm?,
) {
    enum class Role { BODY, STEP, FLAP, WAG, SWAY, WAVE }

    class Bone(
        val index: Int,
        val role: Role,
        val segIndex: Int,
        val parent: Int,
        val ax: Float, val ay: Float, val az: Float,
        val bx: Float, val by: Float, val bz: Float,
        val sideSign: Int, // +1 for +z, -1 for -z, 0 for centre
        val radius: Float,
    ) {
        val len: Float = dist3(ax, ay, az, bx, by, bz).coerceAtLeast(1e-4f)
    }

    /** Precomputed top-4 skin weights for one mesh, deformed via dual-quaternion skinning (DQS). */
    class SkinBinding(
        val basePos: FloatArray,
        val joints: IntArray,
        val weights: FloatArray,
        val vertexCount: Int,
    ) {
        val outPos = FloatArray(basePos.size)
        var bend: BodyBend.Binding? = null
        var form: BodyForm.Binding? = null

        fun copyRestToOut() {
            System.arraycopy(basePos, 0, outPos, 0, basePos.size)
        }

        fun deform(boneDq: FloatArray) {
            val n = vertexCount
            var p = 0
            var wOff = 0
            while (p < n * 3) {
                var brW = 0f; var brX = 0f; var brY = 0f; var brZ = 0f
                var bdW = 0f; var bdX = 0f; var bdY = 0f; var bdZ = 0f
                var refW = 0f; var refX = 0f; var refY = 0f; var refZ = 0f
                var hasRef = false
                for (k in 0 until 4) {
                    val w = weights[wOff + k]
                    if (w <= 0f) continue
                    val o = joints[wOff + k] * 8
                    var rw = boneDq[o]; var rx = boneDq[o + 1]; var ry = boneDq[o + 2]; var rz = boneDq[o + 3]
                    var dw = boneDq[o + 4]; var dx = boneDq[o + 5]; var dy = boneDq[o + 6]; var dz = boneDq[o + 7]
                    if (!hasRef) {
                        refW = rw; refX = rx; refY = ry; refZ = rz; hasRef = true
                    } else if (refW * rw + refX * rx + refY * ry + refZ * rz < 0f) {
                        rw = -rw; rx = -rx; ry = -ry; rz = -rz
                        dw = -dw; dx = -dx; dy = -dy; dz = -dz
                    }
                    brW += w * rw; brX += w * rx; brY += w * ry; brZ += w * rz
                    bdW += w * dw; bdX += w * dx; bdY += w * dy; bdZ += w * dz
                }
                val x = basePos[p]; val y = basePos[p + 1]; val z = basePos[p + 2]
                val len2 = brW * brW + brX * brX + brY * brY + brZ * brZ
                if (len2 <= 1e-10f) {
                    outPos[p] = x; outPos[p + 1] = y; outPos[p + 2] = z
                } else {
                    val inv = 1f / sqrt(len2)
                    val rw = brW * inv; val rx = brX * inv; val ry = brY * inv; val rz = brZ * inv
                    val dw = bdW * inv; val dx = bdX * inv; val dy = bdY * inv; val dz = bdZ * inv
                    val tx = 2f * (-dw * rx + dx * rw - dy * rz + dz * ry)
                    val ty = 2f * (-dw * ry + dx * rz + dy * rw - dz * rx)
                    val tz = 2f * (-dw * rz - dx * ry + dy * rx + dz * rw)
                    val cx = ry * z - rz * y + rw * x
                    val cy = rz * x - rx * z + rw * y
                    val cz = rx * y - ry * x + rw * z
                    outPos[p]     = x + 2f * (ry * cz - rz * cy) + tx
                    outPos[p + 1] = y + 2f * (rz * cx - rx * cz) + ty
                    outPos[p + 2] = z + 2f * (rx * cy - ry * cx) + tz
                }
                p += 3; wOff += 4
            }
        }
    }

    private class LegChain(
        val boneIndices: IntArray,
        val parentSpineIdx: Int,
        val hipX: Float, val hipY: Float, val hipZ: Float,
        val midX: Float, val midY: Float, val midZ: Float,
        val ankleX: Float, val ankleY: Float, val ankleZ: Float,
        val sideSign: Int,
        val row: Int,
        val rowCount: Int,
        val bendDirX: Float,
        val strideLen: Float,
        val stepLift: Float,
    ) {
        val hasIK = boneIndices.size >= 2
        val len1 = dist3(hipX, hipY, hipZ, midX, midY, midZ).coerceAtLeast(1e-3f)
        val len2 = dist3(midX, midY, midZ, ankleX, ankleY, ankleZ).coerceAtLeast(1e-3f)
    }

    private class MotionChain(
        val role: Role,
        val parentSpineIdx: Int,
        val boneIndices: IntArray,
        val sideSign: Int,
        val phaseOffset: Float,
    )

    val hasLegs: Boolean get() = legChains.isNotEmpty()
    val legCount: Int get() = legChains.size
    val spineBoneCount: Int get() = bodyBoneIndices.size
    val hasMotionParts: Boolean get() = motionChains.isNotEmpty()
    val motionChainCount: Int get() = motionChains.size

    private val boneMats = FloatArray(bones.size * 12)
    val boneDq = FloatArray(bones.size * 8)
    private val trunkMat = FloatArray(12)
    private val localMat = FloatArray(12)
    private val prevMat = FloatArray(12)
    private val outMat = FloatArray(12)
    private val footScratch = FloatArray(4)
    private val scoreScratch = FloatArray(bones.size)
    private val topIdxScratch = IntArray(4)
    private val topWScratch = FloatArray(4)

    init {
        resetPose()
    }

    fun resetPose() {
        for (i in bones.indices) {
            val m = i * 12
            boneMats[m] = 1f; boneMats[m + 1] = 0f; boneMats[m + 2] = 0f; boneMats[m + 3] = 0f
            boneMats[m + 4] = 0f; boneMats[m + 5] = 1f; boneMats[m + 6] = 0f; boneMats[m + 7] = 0f
            boneMats[m + 8] = 0f; boneMats[m + 9] = 0f; boneMats[m + 10] = 1f; boneMats[m + 11] = 0f
            val q = i * 8
            boneDq[q] = 1f; boneDq[q + 1] = 0f; boneDq[q + 2] = 0f; boneDq[q + 3] = 0f
            boneDq[q + 4] = 0f; boneDq[q + 5] = 0f; boneDq[q + 6] = 0f; boneDq[q + 7] = 0f
        }
    }

    fun bindSmooth(positions: FloatArray, blendRadius: Float = DEFAULT_BLEND_RADIUS): SkinBinding {
        val vc = positions.size / 3
        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        for (v in 0 until vc) {
            computeWeightsInto(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], blendRadius, joints, weights, v * 4)
        }
        return SkinBinding(positions.copyOf(), joints, weights, vc).also { it.bend = bend?.bind(positions); it.form = form?.bind(positions) }
    }

    fun bindDetailsByComponent(positions: FloatArray, indices: IntArray, blendRadius: Float = DEFAULT_BLEND_RADIUS): SkinBinding {
        val vc = positions.size / 3
        val parent = IntArray(vc) { it }
        fun find(x0: Int): Int {
            var x = x0
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a); val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        var t = 0
        while (t + 2 < indices.size) {
            val a = indices[t]; val b = indices[t + 1]; val c = indices[t + 2]
            if (a < vc && b < vc && c < vc) { union(a, b); union(a, c) }
            t += 3
        }
        val sumX = HashMap<Int, Float>(); val sumY = HashMap<Int, Float>(); val sumZ = HashMap<Int, Float>()
        val minX = HashMap<Int, Float>(); val minY = HashMap<Int, Float>(); val minZ = HashMap<Int, Float>()
        val maxX = HashMap<Int, Float>(); val maxY = HashMap<Int, Float>(); val maxZ = HashMap<Int, Float>()
        val count = HashMap<Int, Int>()
        for (v in 0 until vc) {
            val r = find(v)
            val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
            sumX[r] = (sumX[r] ?: 0f) + x; sumY[r] = (sumY[r] ?: 0f) + y; sumZ[r] = (sumZ[r] ?: 0f) + z
            minX[r] = minOf(minX[r] ?: x, x); maxX[r] = maxOf(maxX[r] ?: x, x)
            minY[r] = minOf(minY[r] ?: y, y); maxY[r] = maxOf(maxY[r] ?: y, y)
            minZ[r] = minOf(minZ[r] ?: z, z); maxZ[r] = maxOf(maxZ[r] ?: z, z)
            count[r] = (count[r] ?: 0) + 1
        }
        val compJ = HashMap<Int, IntArray>(count.size)
        val compW = HashMap<Int, FloatArray>(count.size)
        val isLarge = HashSet<Int>()
        for ((r, c) in count) {
            val dx = maxX[r]!! - minX[r]!!; val dy = maxY[r]!! - minY[r]!!; val dz = maxZ[r]!! - minZ[r]!!
            if (sqrt(dx * dx + dy * dy + dz * dz) > 0.90f || c > 600) {
                isLarge += r
            } else {
                val j = IntArray(4); val w = FloatArray(4)
                computeWeightsInto(sumX[r]!! / c, sumY[r]!! / c, sumZ[r]!! / c, blendRadius, j, w, 0)
                compJ[r] = j; compW[r] = w
            }
        }
        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        for (v in 0 until vc) {
            val r = find(v)
            val o = v * 4
            if (r in isLarge) {
                computeWeightsInto(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], blendRadius, joints, weights, o)
            } else {
                val j = compJ[r]!!; val w = compW[r]!!
                for (k in 0 until 4) { joints[o + k] = j[k]; weights[o + k] = w[k] }
            }
        }
        return SkinBinding(positions.copyOf(), joints, weights, vc).also { it.bend = bend?.bind(positions); it.form = form?.bind(positions) }
    }

    private fun computeWeightsInto(px: Float, py: Float, pz: Float, blendRadius: Float, outJ: IntArray, outW: FloatArray, outOff: Int) {
        val inv2Sig2 = 1f / (2f * blendRadius * blendRadius)
        val defaultBone = bodyBoneIndices.firstOrNull() ?: 0
        for (bi in bones.indices) {
            val b = bones[bi]
            if (b.sideSign != 0 && (pz * b.sideSign) < -0.04f) {
                scoreScratch[bi] = 0f
                continue
            }
            val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz)
            val surfD = (d - b.radius * 0.50f).coerceAtLeast(0f)
            var w = exp(-surfD * surfD * inv2Sig2)
            when (b.role) {
                Role.BODY -> w *= 1.15f
                Role.STEP -> {
                    if (b.segIndex == 0 && py > b.ay + 0.16f) {
                        val fade = (1f - (py - (b.ay + 0.16f)) / 0.34f).coerceIn(0f, 1f)
                        w *= fade * fade
                    }
                    if (b.segIndex >= 1 && py > b.ay + 0.20f) w *= 0.08f
                }
                Role.WAG, Role.WAVE -> {
                    val root = bones[b.parent.coerceAtLeast(0)]
                    if (b.segIndex == 0 && dist3(px, py, pz, b.ax, b.ay, b.az) > b.len * 1.4f && root.role == Role.BODY) w *= 0.2f
                }
                Role.FLAP, Role.SWAY -> Unit
            }
            scoreScratch[bi] = w
        }
        for (k in 0 until 4) { topIdxScratch[k] = 0; topWScratch[k] = -1f }
        for (bi in bones.indices) {
            val s = scoreScratch[bi]
            if (s > topWScratch[3]) {
                var pos = 3
                while (pos > 0 && s > topWScratch[pos - 1]) {
                    topWScratch[pos] = topWScratch[pos - 1]; topIdxScratch[pos] = topIdxScratch[pos - 1]
                    pos--
                }
                topWScratch[pos] = s; topIdxScratch[pos] = bi
            }
        }
        var sum = 0f
        for (k in 0 until 4) { if (topWScratch[k] < 1e-5f) topWScratch[k] = 0f; sum += topWScratch[k] }
        if (sum <= 1e-6f) {
            outJ[outOff] = defaultBone; outW[outOff] = 1f
            for (k in 1 until 4) { outJ[outOff + k] = defaultBone; outW[outOff + k] = 0f }
        } else {
            for (k in 0 until 4) { outJ[outOff + k] = topIdxScratch[k]; outW[outOff + k] = topWScratch[k] / sum }
        }
    }

    /** Phase offset of leg [legIndex] under [motion]. */
    fun legPhase(legIndex: Int, motion: MotionParams = defaultMotion): Float {
        val leg = legChains[legIndex]
        return LifePlayer.legPhaseForOrder(motion.order, leg.row, leg.rowCount, leg.sideSign)
    }

    /**
     * Computes body-local foot target `(fx, fy, fz, isStance)` for [legIndex] at cycle [phase].
     * While `isStance == 1f`, the foot sweeps opposite the travel direction at exact ground speed so it never slides.
     */
    fun footTargetAt(
        legIndex: Int,
        phase: Float,
        motion: MotionParams = defaultMotion,
        duty: Float = LifePlayer.computeDuty(motion.spring),
        stride: Float = motion.stride,
        lift: Float = motion.lift,
        out: FloatArray = FloatArray(4),
        bodyLiftY: Float = 0f,
    ): FloatArray {
        val leg = legChains[legIndex]
        val p = ((phase % 1f) + 1f) % 1f
        val lp = (p + LifePlayer.legPhaseForOrder(motion.order, leg.row, leg.rowCount, leg.sideSign)) % 1f
        val safeDuty = duty.coerceIn(0.25f, 0.85f)
        val isStance = lp < safeDuty
        val dFoot: Float
        val footLiftY: Float
        if (isStance) {
            val u = lp / safeDuty
            dFoot = (0.5f - u) * stride
            // Carrying foot stays pinned on the ground in world space while the body rises by bodyLiftY.
            footLiftY = if (motion.carry == MotionCarry.GROUND) -bodyLiftY else 0f
        } else {
            val u = (lp - safeDuty) / (1f - safeDuty)
            val s = u * u * (3f - 2f * u)
            dFoot = (-0.5f + s) * stride
            footLiftY = lift * sin(PI.toFloat() * u)
        }
        val travelRad = motion.headingDeg * (PI.toFloat() / 180f)
        val tx = frontSign * cos(travelRad)
        val tz = frontSign * sin(travelRad)
        out[0] = leg.ankleX + dFoot * tx
        out[1] = leg.ankleY + footLiftY
        out[2] = leg.ankleZ + dFoot * tz
        out[3] = if (isStance) 1f else 0f
        return out
    }

    /**
     * Updates all bone matrices & dual quaternions for cycle [phase] using ONE parametric motor driven by [motion].
     * When [bodyLiftY] is non-zero (from spring lift on the root), carrying feet compensate downward so they stay on the ground.
     */
    fun poseAt(
        phase: Float,
        active: Boolean = true,
        allowFlap: Boolean = true,
        blend: Float = 1f,
        motion: MotionParams = defaultMotion,
        effSpring: Float = motion.spring,
        duty: Float = LifePlayer.computeDuty(effSpring),
        stride: Float = motion.stride,
        bodyLiftY: Float = 0f,
        /** How much of the walking movement itself shows. */
        gait: Float = 1f,
        /** Wings, fins and tails: -1 folded to the body, +1 spread out. */
        open: Float = 0f,
        /** Legs drawn up under the body, 0 to 1. */
        tuck: Float = 0f,
        /** Feet set wide, 0 to 1. */
        splay: Float = 0f,
    ) {
        val w = if (!active) 0f else blend.coerceIn(0f, 1f)
        if (w <= 1e-4f) { resetPose(); return }
        val p = ((phase % 1f) + 1f) % 1f
        val tau = 2f * PI.toFloat()
        val effLift = (motion.lift * (0.85f + 0.5f * effSpring)).coerceAtLeast(0f) * gait

        // Subtle local hip sway/bob; vertical leaps and roll spin are applied cleanly on the root transform.
        val amp = (if (hasLegs) 1f else 0.35f) * w
        val bobY = 0.024f * (0.5f + effSpring) * amp * sin(tau * p)
        val swayZ = 0.014f * amp * sin(tau * p)
        val bodyPitch = 0.02f * motion.lean * amp * cos(tau * p)
        val bodyRoll = 0.018f * motion.lean * amp * sin(tau * p)
        setPivotEuler(trunkMat, bodyCenterX, bodyCenterY, bodyCenterZ, bodyPitch, 0f, bodyRoll, 0f, bobY, swayZ)

        // Spine chain (5..7 bones along the longest axis): chained parent-to-child for a smooth continuous S-curve.
        val spineCount = bodyBoneIndices.size
        System.arraycopy(trunkMat, 0, prevMat, 0, 12)
        var prevAng = 0f
        for ((si, bi) in bodyBoneIndices.withIndex()) {
            val b = bones[bi]
            val u = if (spineCount <= 1) 0.5f else si.toFloat() / (spineCount - 1f)
            val ang = spineWaveAngle(u, p, motion, effSpring) * w * gait
            val dAng = ang - prevAng
            prevAng = ang
            if (abs(dAng) > 1e-5f) {
                val rx: Float; val ry: Float; val rz: Float
                if (motion.waveAxis == WaveAxis.SIDE) {
                    rx = 0f; ry = dAng; rz = 0f
                } else {
                    when (spineAxis) {
                        2 -> { rx = dAng; ry = 0f; rz = 0f }
                        else -> { rx = 0f; ry = 0f; rz = dAng }
                    }
                }
                setPivotEuler(localMat, b.ax, b.ay, b.az, rx, ry, rz, 0f, 0f, 0f)
                mulAffine(prevMat, localMat, outMat)
                System.arraycopy(outMat, 0, boneMats, bi * 12, 12)
                System.arraycopy(outMat, 0, prevMat, 0, 12)
            } else {
                System.arraycopy(prevMat, 0, boneMats, bi * 12, 12)
            }
        }

        // Leg chains (0..40): hips ride their parent spine bone so legs never detach during body waves;
        // carrying feet compensate downward by bodyLiftY so only the body rises during spring steps.
        for (legIdx in legChains.indices) {
            val leg = legChains[legIdx]
            footTargetAt(legIdx, p, motion, duty, stride * gait, effLift, footScratch, bodyLiftY = bodyLiftY)
            if (tuck > 0f || splay > 0f) {
                val reach = leg.len1 + leg.len2
                footScratch[0] -= frontSign * tuck * reach * 0.25f
                footScratch[1] += tuck * reach * 0.45f
                footScratch[2] += leg.sideSign * splay * reach * 0.3f
            }
            val isStance = footScratch[3] > 0.5f
            val pm = leg.parentSpineIdx * 12
            val hx = transformX(boneMats, pm, leg.hipX, leg.hipY, leg.hipZ)
            val hy = transformY(boneMats, pm, leg.hipX, leg.hipY, leg.hipZ)
            val hz = transformZ(boneMats, pm, leg.hipX, leg.hipY, leg.hipZ)
            // Keep stance foot pinned to ground-aligned body-local XZ plus parent-spine lateral bend so it stays attached.
            val fx = footScratch[0] + (hx - leg.hipX) * if (motion.wave > 0.2f && !isStance) 0.5f else 0f
            val fy = footScratch[1]
            val fz = footScratch[2] + (hz - leg.hipZ) * if (motion.wave > 0.2f && !isStance) 0.5f else 0f
            if (leg.hasIK) {
                val dx = fx - hx; val dz = fz - hz
                val horiz = hypot(dx, dz)
                val dy = fy - hy
                val maxR = (leg.len1 + leg.len2) * 0.992f
                val minR = abs(leg.len1 - leg.len2) + 0.01f
                val far = hypot(horiz, dy)
                val d = far.coerceIn(minR, maxR)
                // The way to the foot, also when it is out of reach.
                val wayH = if (far > 1e-5f) horiz / far else 0f
                val wayY = if (far > 1e-5f) dy / far else -1f
                val cosA = ((leg.len1 * leg.len1 + d * d - leg.len2 * leg.len2) / (2f * leg.len1 * d)).coerceIn(-1f, 1f)
                val sinA = sqrt((1f - cosA * cosA).coerceAtLeast(0f))
                val ux: Float; val uz: Float
                if (horiz > 1e-4f) {
                    ux = dx / horiz; uz = dz / horiz
                } else {
                    val tr = motion.headingDeg * (PI.toFloat() / 180f)
                    ux = frontSign * cos(tr); uz = frontSign * sin(tr)
                }
                val baseAng = atan2(wayY, wayH)
                val kAng = acos(cosA)
                val c1 = cos(baseAng + kAng)
                val c2 = cos(baseAng - kAng)
                val pickPlus = ((c1 - c2) * leg.bendDirX) >= 0f
                val dir = if (pickPlus) 1f else -1f
                val kh = leg.len1 * (cosA * wayH - dir * sinA * wayY)
                val ky = hy + leg.len1 * (cosA * wayY + dir * sinA * wayH)
                val kx = hx + ux * kh
                val kz = hz + uz * kh

                writeSegmentMat3D(leg.boneIndices[0], leg.hipX, leg.hipY, leg.hipZ, leg.midX, leg.midY, leg.midZ, hx, hy, hz, kx, ky, kz)
                writeSegmentMat3D(leg.boneIndices[1], leg.midX, leg.midY, leg.midZ, leg.ankleX, leg.ankleY, leg.ankleZ, kx, ky, kz, fx, fy, fz)
                for (s in 2 until leg.boneIndices.size) {
                    val bi = leg.boneIndices[s]
                    val b = bones[bi]
                    setPivotEuler(localMat, b.ax, b.ay, b.az, 0f, 0f, 0f, fx - leg.ankleX, fy - leg.ankleY, fz - leg.ankleZ)
                    System.arraycopy(localMat, 0, boneMats, bi * 12, 12)
                }
            } else {
                val bi = leg.boneIndices[0]
                val b = bones[bi]
                writeSegmentMat3D(bi, b.ax, b.ay, b.az, b.bx, b.by, b.bz, hx, hy, hz, fx, fy, fz)
            }
        }

        // Non-leg chains (wings, fins, tentacles, tails, plumes, ribbons): follow parent spine bone cleanly.
        val waveGain = 0.7f + 0.6f * motion.wave
        val waveFreq = motion.waveLen.coerceIn(0.4f, 3.0f)
        for (mc in motionChains) {
            System.arraycopy(boneMats, mc.parentSpineIdx * 12, prevMat, 0, 12)
            for ((seg, bi) in mc.boneIndices.withIndex()) {
                val b = bones[bi]
                val rx: Float; val ry: Float; val rz: Float
                when (mc.role) {
                    Role.FLAP -> {
                        if (!allowFlap) {
                            rx = 0f; ry = 0f; rz = 0f
                        } else {
                            val side = if (mc.sideSign != 0) mc.sideSign.toFloat() else 1f
                            rx = side * (0.48f - seg * 0.06f) * sin(tau * p + mc.phaseOffset - seg * 0.35f)
                            ry = 0f
                            rz = 0.06f * cos(tau * p + mc.phaseOffset)
                        }
                    }
                    Role.WAG -> {
                        rx = 0f
                        ry = (0.28f + seg * 0.08f) * waveGain * sin(tau * p + mc.phaseOffset - seg * 0.55f)
                        rz = 0.05f * cos(tau * p * 2f - seg * 0.4f)
                    }
                    Role.SWAY -> {
                        rx = 0.14f * sin(tau * p + mc.phaseOffset - seg * 0.45f)
                        ry = 0.06f * cos(tau * p + mc.phaseOffset)
                        rz = 0.12f * sin(tau * p * 0.5f + mc.phaseOffset - seg * 0.35f)
                    }
                    Role.WAVE -> {
                        rx = 0.16f * waveGain * sin(tau * p + mc.phaseOffset - seg * 0.72f * waveFreq)
                        ry = (0.24f + seg * 0.06f) * waveGain * cos(tau * p + mc.phaseOffset - seg * 0.72f * waveFreq)
                        rz = 0f
                    }
                    else -> { rx = 0f; ry = 0f; rz = 0f }
                }
                // Spread lifts a side part outward and a middle part up at its free end; folded does the reverse.
                val raise = if (seg == 0) open * 0.6f else 0f
                val px = if (mc.sideSign != 0) -mc.sideSign * raise else 0f
                val pz = if (mc.sideSign == 0) sign(b.bx - b.ax) * raise * 0.6f else 0f
                setPivotEuler(localMat, b.ax, b.ay, b.az, rx * gait + px, ry * gait, rz * gait + pz, 0f, 0f, 0f)
                mulAffine(prevMat, localMat, outMat)
                System.arraycopy(outMat, 0, boneMats, bi * 12, 12)
                System.arraycopy(outMat, 0, prevMat, 0, 12)
            }
        }

        // Convert every bone affine 3x4 matrix to a unit dual quaternion and blend with identity by [w].
        for (i in bones.indices) {
            val q = i * 8
            matrixToDualQuat(boneMats, i * 12, boneDq, q)
            if (w < 0.999f) {
                var qw = boneDq[q]; var qx = boneDq[q + 1]; var qy = boneDq[q + 2]; var qz = boneDq[q + 3]
                var dw = boneDq[q + 4]; var dx = boneDq[q + 5]; var dy = boneDq[q + 6]; var dz = boneDq[q + 7]
                if (qw < 0f) { qw = -qw; qx = -qx; qy = -qy; qz = -qz; dw = -dw; dx = -dx; dy = -dy; dz = -dz }
                val rw = (1f - w) + w * qw; val rx = w * qx; val ry = w * qy; val rz = w * qz
                val inv = 1f / sqrt(rw * rw + rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-8f)
                boneDq[q] = rw * inv; boneDq[q + 1] = rx * inv; boneDq[q + 2] = ry * inv; boneDq[q + 3] = rz * inv
                boneDq[q + 4] = w * dw * inv; boneDq[q + 5] = w * dx * inv; boneDq[q + 6] = w * dy * inv; boneDq[q + 7] = w * dz * inv
            }
        }
    }

    /** Returns posed 3D positions `(x, y, z, ...)` of all spine bone joints (length = `(spineCount + 1) * 3`). */
    fun posedSpinePoints(): FloatArray {
        val out = FloatArray((bodyBoneIndices.size + 1) * 3)
        for ((i, bi) in bodyBoneIndices.withIndex()) {
            val b = bones[bi]
            val m = bi * 12
            out[i * 3] = transformX(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 1] = transformY(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 2] = transformZ(boneMats, m, b.ax, b.ay, b.az)
            if (i == bodyBoneIndices.lastIndex) {
                val o = (i + 1) * 3
                out[o] = transformX(boneMats, m, b.bx, b.by, b.bz)
                out[o + 1] = transformY(boneMats, m, b.bx, b.by, b.bz)
                out[o + 2] = transformZ(boneMats, m, b.bx, b.by, b.bz)
            }
        }
        return out
    }

    /** Returns posed 3D joint positions for leg [legIndex]. */
    fun posedLegPoints(legIndex: Int): FloatArray {
        val leg = legChains[legIndex]
        val out = FloatArray((leg.boneIndices.size + 1) * 3)
        for ((i, bi) in leg.boneIndices.withIndex()) {
            val b = bones[bi]
            val m = bi * 12
            out[i * 3] = transformX(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 1] = transformY(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 2] = transformZ(boneMats, m, b.ax, b.ay, b.az)
            if (i == leg.boneIndices.lastIndex) {
                val o = (i + 1) * 3
                out[o] = transformX(boneMats, m, b.bx, b.by, b.bz)
                out[o + 1] = transformY(boneMats, m, b.bx, b.by, b.bz)
                out[o + 2] = transformZ(boneMats, m, b.bx, b.by, b.bz)
            }
        }
        return out
    }

    /** Returns posed 3D joint positions for non-leg motion chain [chainIndex]. */
    fun posedMotionChainPoints(chainIndex: Int): FloatArray {
        val mc = motionChains[chainIndex]
        val out = FloatArray((mc.boneIndices.size + 1) * 3)
        for ((i, bi) in mc.boneIndices.withIndex()) {
            val b = bones[bi]
            val m = bi * 12
            out[i * 3] = transformX(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 1] = transformY(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 2] = transformZ(boneMats, m, b.ax, b.ay, b.az)
            if (i == mc.boneIndices.lastIndex) {
                val o = (i + 1) * 3
                out[o] = transformX(boneMats, m, b.bx, b.by, b.bz)
                out[o + 1] = transformY(boneMats, m, b.bx, b.by, b.bz)
                out[o + 2] = transformZ(boneMats, m, b.bx, b.by, b.bz)
            }
        }
        return out
    }

    /** Rotates rest segment `(ra -> rb)` onto posed segment `(pa -> pb)` in 3D via shortest-arc rotation. */
    private fun writeSegmentMat3D(
        boneIdx: Int,
        rax: Float, ray: Float, raz: Float, rbx: Float, rby: Float, rbz: Float,
        pax: Float, pay: Float, paz: Float, pbx: Float, pby: Float, pbz: Float,
    ) {
        val rdx = rbx - rax; val rdy = rby - ray; val rdz = rbz - raz
        val pdx = pbx - pax; val pdy = pby - pay; val pdz = pbz - paz
        val rLen = sqrt(rdx * rdx + rdy * rdy + rdz * rdz).coerceAtLeast(1e-5f)
        val pLen = sqrt(pdx * pdx + pdy * pdy + pdz * pdz).coerceAtLeast(1e-5f)
        val rx = rdx / rLen; val ry = rdy / rLen; val rz = rdz / rLen
        val px = pdx / pLen; val py = pdy / pLen; val pz = pdz / pLen

        val dot = (rx * px + ry * py + rz * pz).coerceIn(-1f, 1f)
        val r00: Float; val r01: Float; val r02: Float
        val r10: Float; val r11: Float; val r12: Float
        val r20: Float; val r21: Float; val r22: Float
        if (dot > 0.9999f) {
            r00 = 1f; r01 = 0f; r02 = 0f
            r10 = 0f; r11 = 1f; r12 = 0f
            r20 = 0f; r21 = 0f; r22 = 1f
        } else if (dot < -0.9999f) {
            // 180-degree rotation around any axis perpendicular to r.
            var ax = if (abs(rx) < 0.8f) 1f else 0f
            var ay = if (abs(rx) < 0.8f) 0f else 1f
            var az = 0f
            val proj = ax * rx + ay * ry + az * rz
            ax -= proj * rx; ay -= proj * ry; az -= proj * rz
            val al = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-5f)
            ax /= al; ay /= al; az /= al
            r00 = 2f * ax * ax - 1f; r01 = 2f * ax * ay;      r02 = 2f * ax * az
            r10 = 2f * ay * ax;      r11 = 2f * ay * ay - 1f; r12 = 2f * ay * az
            r20 = 2f * az * ax;      r21 = 2f * az * ay;      r22 = 2f * az * az - 1f
        } else {
            val vx = ry * pz - rz * py
            val vy = rz * px - rx * pz
            val vz = rx * py - ry * px
            val k = 1f / (1f + dot)
            r00 = 1f + (-vz * vz - vy * vy) * k; r01 = -vz + vx * vy * k;                r02 = vy + vx * vz * k
            r10 = vz + vx * vy * k;              r11 = 1f + (-vz * vz - vx * vx) * k;    r12 = -vx + vy * vz * k
            r20 = -vy + vx * vz * k;             r21 = vx + vy * vz * k;                 r22 = 1f + (-vy * vy - vx * vx) * k
        }
        val o = boneIdx * 12
        boneMats[o] = r00; boneMats[o + 1] = r01; boneMats[o + 2] = r02
        boneMats[o + 3] = pax - (r00 * rax + r01 * ray + r02 * raz)
        boneMats[o + 4] = r10; boneMats[o + 5] = r11; boneMats[o + 6] = r12
        boneMats[o + 7] = pay - (r10 * rax + r11 * ray + r12 * raz)
        boneMats[o + 8] = r20; boneMats[o + 9] = r21; boneMats[o + 10] = r22
        boneMats[o + 11] = paz - (r20 * rax + r21 * ray + r22 * raz)
    }

    companion object {
        const val DEFAULT_BLEND_RADIUS = 0.30f
        const val MIN_SPINE_COUNT = 5
        const val MAX_SPINE_COUNT = 7
        const val MAX_LEGS = LegGuard.MAX_LEGS

        /**
         * Builds a [PartRig] from [design] using pure geometry, `PartMove`, and [MotionParams].
         * Returns `null` only when the design has no movable parts, zero body wave, and ground-static motion.
         */
        fun create(design: FormDesign, groundY: Float, frontX: Float = 1f): PartRig? {
            val motion = design.effectiveLife().effectiveMotion(design)
            val bones = ArrayList<Bone>()
            val bodyIdx = ArrayList<Int>()
            val legLimbs = ArrayList<Pair<Limb, Int>>()
            val motionChains = ArrayList<MotionChain>()

            val anyExplicitLimbMove = design.parts.any { it is Limb && it.move != null }

            fun addBone(role: Role, seg: Int, parent: Int, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, side: Int, r: Float): Int {
                val idx = bones.size
                bones += Bone(idx, role, seg, parent, ax, ay, az, bx, by, bz, side, r)
                return idx
            }

            // Pass 1: measure solid body parts using volume so thin appendages never steal the spine from the trunk.
            val partInfos = ArrayList<FloatArray>() // (minX,maxX,minY,maxY,minZ,maxZ,cx,cy,cz,vol)
            for (p in design.parts) {
                when (p) {
                    is Limb -> {
                        val n = p.nodes.size / 4
                        if (n < 2) continue
                        val role = resolveRole(p, anyExplicitLimbMove, groundY)
                        if (role == Role.BODY) {
                            var lMinX = Float.MAX_VALUE; var lMaxX = -Float.MAX_VALUE
                            var lMinY = Float.MAX_VALUE; var lMaxY = -Float.MAX_VALUE
                            var lMinZ = Float.MAX_VALUE; var lMaxZ = -Float.MAX_VALUE
                            var lVol = 0f; var lcx = 0f; var lcy = 0f; var lcz = 0f
                            for (i in 0 until n - 1) {
                                val a = i * 4; val b = (i + 1) * 4
                                val mx = (p.nodes[a] + p.nodes[b]) * 0.5f
                                val my = (p.nodes[a + 1] + p.nodes[b + 1]) * 0.5f
                                val mz = (p.nodes[a + 2] + p.nodes[b + 2]) * 0.5f
                                val mr = (p.nodes[a + 3] + p.nodes[b + 3]) * 0.5f
                                val segLen = dist3(p.nodes[a], p.nodes[a + 1], p.nodes[a + 2], p.nodes[b], p.nodes[b + 1], p.nodes[b + 2])
                                val sv = (PI.toFloat() * mr * mr * segLen.coerceAtLeast(0.05f))
                                lVol += sv; lcx += mx * sv; lcy += my * sv; lcz += mz * sv
                                lMinX = minOf(lMinX, minOf(p.nodes[a], p.nodes[b]) - mr)
                                lMaxX = maxOf(lMaxX, maxOf(p.nodes[a], p.nodes[b]) + mr)
                                lMinY = minOf(lMinY, minOf(p.nodes[a + 1], p.nodes[b + 1]) - mr)
                                lMaxY = maxOf(lMaxY, maxOf(p.nodes[a + 1], p.nodes[b + 1]) + mr)
                                lMinZ = minOf(lMinZ, minOf(p.nodes[a + 2], p.nodes[b + 2]) - mr)
                                lMaxZ = maxOf(lMaxZ, maxOf(p.nodes[a + 2], p.nodes[b + 2]) + mr)
                            }
                            if (lVol > 0f) {
                                partInfos += floatArrayOf(lMinX, lMaxX, lMinY, lMaxY, lMinZ, lMaxZ, lcx / lVol, lcy / lVol, lcz / lVol, lVol)
                            }
                        } else if (role == Role.STEP) {
                            if (p.mirror) {
                                legLimbs += p to 1
                                legLimbs += p to -1
                            } else {
                                val s = if (p.nodes[2] > 0.04f) 1 else if (p.nodes[2] < -0.04f) -1 else 0
                                legLimbs += p to s
                            }
                        }
                    }
                    is Ball -> if (!p.cut) {
                        val vol = (4f / 3f * PI.toFloat()) * p.radii.x * p.radii.y * p.radii.z
                        partInfos += floatArrayOf(
                            p.center.x - p.radii.x, p.center.x + p.radii.x,
                            p.center.y - p.radii.y, p.center.y + p.radii.y,
                            p.center.z - p.radii.z, p.center.z + p.radii.z,
                            p.center.x, p.center.y, p.center.z, vol.coerceAtLeast(1e-4f),
                        )
                    }
                    is Box -> {
                        val vol = 8f * p.half.x * p.half.y * p.half.z
                        partInfos += floatArrayOf(
                            p.center.x - p.half.x, p.center.x + p.half.x,
                            p.center.y - p.half.y, p.center.y + p.half.y,
                            p.center.z - p.half.z, p.center.z + p.half.z,
                            p.center.x, p.center.y, p.center.z, vol.coerceAtLeast(1e-4f),
                        )
                    }
                }
            }
            val maxVol = partInfos.maxOfOrNull { it[9] } ?: 0f
            val trunkParts = partInfos.filter { it[9] >= maxVol * 0.25f }.ifEmpty { partInfos }
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            var volSum = 0f; var vxSum = 0f; var vySum = 0f; var vzSum = 0f
            for (tp in trunkParts) {
                minX = minOf(minX, tp[0]); maxX = maxOf(maxX, tp[1])
                minY = minOf(minY, tp[2]); maxY = maxOf(maxY, tp[3])
                minZ = minOf(minZ, tp[4]); maxZ = maxOf(maxZ, tp[5])
                volSum += tp[9]; vxSum += tp[6] * tp[9]; vySum += tp[7] * tp[9]; vzSum += tp[8] * tp[9]
            }
            if (volSum <= 1e-5f) {
                minX = -0.5f; maxX = 0.5f; minY = 0.5f; maxY = 1.1f; minZ = -0.3f; maxZ = 0.3f
                vxSum = 0f; vySum = 0.8f; vzSum = 0f; volSum = 1f
            }
            val bodyCx = vxSum / volSum; val bodyCy = vySum / volSum; val bodyCz = vzSum / volSum
            val spanX = (maxX - minX).coerceAtLeast(0.2f)
            val spanY = (maxY - minY).coerceAtLeast(0.2f)
            val spanZ = (maxZ - minZ).coerceAtLeast(0.2f)
            val spineAxis = when {
                spanX >= spanY && spanX >= spanZ -> 0
                spanY >= spanX && spanY >= spanZ -> 1
                else -> 2
            }
            val major = maxOf(spanX, maxOf(spanY, spanZ)).coerceAtLeast(0.4f)
            val minor = minOf(spanX, minOf(spanY, spanZ)).coerceAtLeast(0.15f)
            val aspect = major / minor
            val spineCount = when {
                aspect > 2.4f -> MAX_SPINE_COUNT
                aspect < 1.3f -> MIN_SPINE_COUNT
                else -> 6
            }
            val segLen = major / spineCount
            for (s in 0 until spineCount) {
                val t0 = s * segLen
                val t1 = t0 + segLen
                val ax: Float; val ay: Float; val az: Float; val bx: Float; val by: Float; val bz: Float
                when (spineAxis) {
                    1 -> { ax = bodyCx; ay = minY + t0; az = bodyCz; bx = bodyCx; by = minY + t1; bz = bodyCz }
                    2 -> { ax = bodyCx; ay = bodyCy; az = minZ + t0; bx = bodyCx; by = bodyCy; bz = minZ + t1 }
                    else -> { ax = minX + t0; ay = bodyCy; az = bodyCz; bx = minX + t1; by = bodyCy; bz = bodyCz }
                }
                val idx = addBone(Role.BODY, s, if (s == 0) -1 else bodyIdx.last(), ax, ay, az, bx, by, bz, side = 0, r = 0.28f)
                bodyIdx += idx
            }
            val rootIdx = bodyIdx.first()

            fun nearestSpineIndex(px: Float, py: Float, pz: Float): Int {
                var best = rootIdx
                var bestD = Float.MAX_VALUE
                for (bi in bodyIdx) {
                    val b = bones[bi]
                    val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz)
                    if (d < bestD) { bestD = d; best = bi }
                }
                return best
            }

            // Pass 2: leg chains (0..40), sorted along the major horizontal axis and grouped into rows.
            val cappedLegs = legLimbs.take(MAX_LEGS)
            val sortByZ = spanZ > spanX * 1.25f
            val sortedLegs = cappedLegs.sortedWith(
                compareBy<Pair<Limb, Int>> { if (sortByZ) it.first.nodes[2] * (if (it.second == 0) 1f else it.second.toFloat()) else it.first.nodes[0] }
                    .thenByDescending { it.second },
            )
            // Assign row index by grouping legs within 0.16 m along the sorting coordinate.
            val rows = IntArray(sortedLegs.size)
            var rowCount = 0
            var lastRowPos = Float.NaN
            for ((i, pair) in sortedLegs.withIndex()) {
                val pos = if (sortByZ) pair.first.nodes[2] * (if (pair.second == 0) 1f else pair.second.toFloat()) else pair.first.nodes[0]
                if (lastRowPos.isNaN() || abs(pos - lastRowPos) > 0.16f) {
                    rows[i] = rowCount
                    rowCount++
                    lastRowPos = pos
                } else {
                    rows[i] = (rowCount - 1).coerceAtLeast(0)
                }
            }
            if (rowCount == 0) rowCount = 1

            val legChains = ArrayList<LegChain>(sortedLegs.size)
            for ((idxInList, pair) in sortedLegs.withIndex()) {
                val ll = pair.first
                val side = pair.second
                val sz = if (side == 0) 1f else side.toFloat()
                val nn = ll.nodes
                val segCount = nn.size / 4 - 1
                val bIds = IntArray(segCount)
                val hipX = nn[0]; val hipY = nn[1]; val hipZ = nn[2] * sz
                val parentSpine = nearestSpineIndex(hipX, hipY, hipZ)
                var parent = parentSpine
                for (i in 0 until segCount) {
                    val b = i * 4
                    val bi = addBone(
                        Role.STEP, i, parent,
                        nn[b], nn[b + 1], nn[b + 2] * sz,
                        nn[b + 4], nn[b + 5], nn[b + 6] * sz,
                        side = side, r = maxOf(nn[b + 3], nn[b + 7]),
                    )
                    bIds[i] = bi
                    parent = bi
                }
                val midIdx = 4
                val ankleIdx = if (segCount >= 2) (segCount * 4) else 4
                val midX = nn[midIdx]; val midY = nn[midIdx + 1]; val midZ = nn[midIdx + 2] * sz
                val ankleX = nn[ankleIdx]; val ankleY = nn[ankleIdx + 1]; val ankleZ = nn[ankleIdx + 2] * sz
                val legHeight = (hipY - ankleY).coerceAtLeast(0.18f)
                val bendSign = if (segCount >= 2) {
                    val off = midX - (hipX + ankleX) * 0.5f
                    if (abs(off) > 0.01f) if (off >= 0f) 1f else -1f else 1f
                } else 1f
                legChains += LegChain(
                    boneIndices = bIds,
                    parentSpineIdx = parentSpine,
                    hipX = hipX, hipY = hipY, hipZ = hipZ,
                    midX = midX, midY = midY, midZ = midZ,
                    ankleX = ankleX, ankleY = ankleY, ankleZ = ankleZ,
                    sideSign = side,
                    row = rows[idxInList],
                    rowCount = rowCount,
                    bendDirX = bendSign,
                    strideLen = motion.stride.coerceIn(0.05f, 2.5f),
                    stepLift = (legHeight * 0.28f).coerceIn(0.04f, 0.35f),
                )
            }

            // Pass 3: non-leg PartMove chains on Limbs (`FLAP`, `WAG`, `SWAY`, `WAVE`).
            var mCounter = 0
            for (p in design.parts) {
                if (p !is Limb) continue
                val n = p.nodes.size / 4
                if (n < 2) continue
                val role = resolveRole(p, anyExplicitLimbMove, groundY)
                if (role == Role.BODY || role == Role.STEP) continue
                val sides = if (p.mirror) intArrayOf(1, -1) else intArrayOf(0)
                for (side in sides) {
                    val sz = if (side == 0) 1f else side.toFloat()
                    val bIds = IntArray(n - 1)
                    val parentSpine = nearestSpineIndex(p.nodes[0], p.nodes[1], p.nodes[2] * sz)
                    var parent = parentSpine
                    for (i in 0 until n - 1) {
                        val b = i * 4
                        val bi = addBone(
                            role, i, parent,
                            p.nodes[b], p.nodes[b + 1], p.nodes[b + 2] * sz,
                            p.nodes[b + 4], p.nodes[b + 5], p.nodes[b + 6] * sz,
                            side = side, r = maxOf(p.nodes[b + 3], p.nodes[b + 7]),
                        )
                        bIds[i] = bi
                        parent = bi
                    }
                    motionChains += MotionChain(role, parentSpine, bIds, side, phaseOffset = if (role == Role.FLAP) 0f else mCounter * 0.35f)
                }
                mCounter++
            }

            // Pass 4: movable `Fan` details (`FLAP`, `WAG`, `SWAY`, `WAVE`).
            for (d in design.details) {
                if (d !is Fan || d.move == null || d.tips.isEmpty()) continue
                val role = when (d.move) {
                    PartMove.FLAP -> Role.FLAP
                    PartMove.WAG -> Role.WAG
                    PartMove.SWAY -> Role.SWAY
                    PartMove.WAVE -> Role.WAVE
                    PartMove.STEP -> continue
                }
                var tx = 0f; var ty = 0f; var tz = 0f
                for (tip in d.tips) { tx += tip.x; ty += tip.y; tz += tip.z }
                tx /= d.tips.size; ty /= d.tips.size; tz /= d.tips.size
                val sides = if (d.mirror) intArrayOf(1, -1) else intArrayOf(0)
                for (side in sides) {
                    val sz = if (side == 0) 1f else side.toFloat()
                    val parentSpine = nearestSpineIndex(d.root.x, d.root.y, d.root.z * sz)
                    val bi = addBone(
                        role, 0, parentSpine,
                        d.root.x, d.root.y, d.root.z * sz,
                        tx, ty, tz * sz,
                        side = side, r = d.width.coerceAtLeast(0.08f),
                    )
                    motionChains += MotionChain(role, parentSpine, intArrayOf(bi), side, phaseOffset = if (role == Role.FLAP) 0f else mCounter * 0.25f)
                }
                mCounter++
            }

            val needsSpineOnly = motion.wave > 0.05f || motion.carry == MotionCarry.FLOAT
            val fSign = if (frontX >= 0f) 1f else -1f
            val alive = CreatureLife.isAlive(design)
            val bend = if (alive) BodyBend.create(design, fSign) else null
            val form = if (alive) BodyForm.create(design, fSign, groundY, long = (bend?.joints ?: 0) > 0) else null
            if (legChains.isEmpty() && motionChains.isEmpty() && !needsSpineOnly && bend == null && form == null) return null
            return PartRig(bones, bodyIdx.toIntArray(), legChains, motionChains, bodyCx, bodyCy, bodyCz, spineAxis, groundY, fSign, motion, bend, form)
        }

        /**
         * Head-to-tail spine wave angle in radians at normalized coordinate [u] (`0`=front, `1`=back).
         * Always small at front and large at back; speed raises UP-axis bend smoothly via [effSpring].
         */
        internal fun spineWaveAngle(u: Float, phase: Float, motion: MotionParams, effSpring: Float = motion.spring): Float {
            val t = u.coerceIn(0f, 1f)
            val env = 0.08f + 0.92f * t * t
            val speedBoost = (effSpring - motion.spring).coerceAtLeast(0f)
            val effWave = (motion.wave + if (motion.waveAxis == WaveAxis.UP) speedBoost * 0.65f else 0f).coerceIn(0f, 1f)
            if (effWave <= 1e-4f) return 0f
            val tau = 2f * PI.toFloat()
            return effWave * 0.44f * env * sin(tau * phase - t * tau * motion.waveLen)
        }

        private fun resolveRole(limb: Limb, anyExplicitLimbMove: Boolean, groundY: Float): Role = when (limb.move) {
            PartMove.STEP -> {
                val n = limb.nodes.size / 4
                val endY = limb.nodes[(n - 1) * 4 + 1]
                val startY = limb.nodes[1]
                if (endY <= groundY + 0.65f || startY - endY > 0.12f) Role.STEP else Role.SWAY
            }
            PartMove.FLAP -> Role.FLAP
            PartMove.WAG -> Role.WAG
            PartMove.SWAY -> Role.SWAY
            PartMove.WAVE -> Role.WAVE
            null -> if (!anyExplicitLimbMove && LegGuard.isLeg(limb)) Role.STEP else Role.BODY
        }

        private fun dist3(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Float {
            val dx = bx - ax; val dy = by - ay; val dz = bz - az
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        private fun pointToSegmentDist(px: Float, py: Float, pz: Float, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Float {
            val abx = bx - ax; val aby = by - ay; val abz = bz - az
            val len2 = abx * abx + aby * aby + abz * abz
            val t = if (len2 <= 1e-8f) 0f else (((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / len2).coerceIn(0f, 1f)
            return dist3(px, py, pz, ax + t * abx, ay + t * aby, az + t * abz)
        }

        private fun setPivotEuler(out: FloatArray, px: Float, py: Float, pz: Float, rx: Float, ry: Float, rz: Float, tx: Float, ty: Float, tz: Float) {
            val cx = cos(rx); val sx = sin(rx)
            val cy = cos(ry); val sy = sin(ry)
            val cz = cos(rz); val sz = sin(rz)
            val r00 = cz * cy; val r01 = cz * sy * sx - sz * cx; val r02 = cz * sy * cx + sz * sx
            val r10 = sz * cy; val r11 = sz * sy * sx + cz * cx; val r12 = sz * sy * cx - cz * sx
            val r20 = -sy;     val r21 = cy * sx;                val r22 = cy * cx
            out[0] = r00; out[1] = r01; out[2] = r02; out[3] = (px + tx) - (r00 * px + r01 * py + r02 * pz)
            out[4] = r10; out[5] = r11; out[6] = r12; out[7] = (py + ty) - (r10 * px + r11 * py + r12 * pz)
            out[8] = r20; out[9] = r21; out[10] = r22; out[11] = (pz + tz) - (r20 * px + r21 * py + r22 * pz)
        }

        private fun mulAffine(a: FloatArray, b: FloatArray, out: FloatArray) {
            for (r in 0 until 3) {
                val ar = r * 4
                out[ar]     = a[ar] * b[0] + a[ar + 1] * b[4] + a[ar + 2] * b[8]
                out[ar + 1] = a[ar] * b[1] + a[ar + 1] * b[5] + a[ar + 2] * b[9]
                out[ar + 2] = a[ar] * b[2] + a[ar + 1] * b[6] + a[ar + 2] * b[10]
                out[ar + 3] = a[ar] * b[3] + a[ar + 1] * b[7] + a[ar + 2] * b[11] + a[ar + 3]
            }
        }

        private fun matrixToDualQuat(mat: FloatArray, m: Int, dq: FloatArray, q: Int) {
            val m00 = mat[m]; val m01 = mat[m + 1]; val m02 = mat[m + 2]; val tx = mat[m + 3]
            val m10 = mat[m + 4]; val m11 = mat[m + 5]; val m12 = mat[m + 6]; val ty = mat[m + 7]
            val m20 = mat[m + 8]; val m21 = mat[m + 9]; val m22 = mat[m + 10]; val tz = mat[m + 11]
            val trace = m00 + m11 + m22
            var qw: Float; var qx: Float; var qy: Float; var qz: Float
            if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                qw = 0.25f * s; qx = (m21 - m12) / s; qy = (m02 - m20) / s; qz = (m10 - m01) / s
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                qw = (m21 - m12) / s; qx = 0.25f * s; qy = (m01 + m10) / s; qz = (m02 + m20) / s
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                qw = (m02 - m20) / s; qx = (m01 + m10) / s; qy = 0.25f * s; qz = (m12 + m21) / s
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                qw = (m10 - m01) / s; qx = (m02 + m20) / s; qy = (m12 + m21) / s; qz = 0.25f * s
            }
            val inv = 1f / sqrt(qw * qw + qx * qx + qy * qy + qz * qz).coerceAtLeast(1e-8f)
            qw *= inv; qx *= inv; qy *= inv; qz *= inv
            dq[q] = qw; dq[q + 1] = qx; dq[q + 2] = qy; dq[q + 3] = qz
            dq[q + 4] = -0.5f * (tx * qx + ty * qy + tz * qz)
            dq[q + 5] =  0.5f * (tx * qw + ty * qz - tz * qy)
            dq[q + 6] =  0.5f * (ty * qw + tz * qx - tx * qz)
            dq[q + 7] =  0.5f * (tz * qw + tx * qy - ty * qx)
        }

        private fun transformX(m: FloatArray, x: Float, y: Float, z: Float) = m[0] * x + m[1] * y + m[2] * z + m[3]
        private fun transformY(m: FloatArray, x: Float, y: Float, z: Float) = m[4] * x + m[5] * y + m[6] * z + m[7]
        private fun transformZ(m: FloatArray, x: Float, y: Float, z: Float) = m[8] * x + m[9] * y + m[10] * z + m[11]
        private fun transformX(m: FloatArray, o: Int, x: Float, y: Float, z: Float) = m[o] * x + m[o + 1] * y + m[o + 2] * z + m[o + 3]
        private fun transformY(m: FloatArray, o: Int, x: Float, y: Float, z: Float) = m[o + 4] * x + m[o + 5] * y + m[o + 6] * z + m[o + 7]
        private fun transformZ(m: FloatArray, o: Int, x: Float, y: Float, z: Float) = m[o + 8] * x + m[o + 9] * y + m[o + 10] * z + m[o + 11]
    }
}
