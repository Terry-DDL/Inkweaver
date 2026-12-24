package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LegGuard
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.PartMove
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Background-prepared [PartRig] plus precomputed [PartRig.SkinBinding] per `SCULPTURE` batch index (IW-35). */
class PreparedPartRig internal constructor(
    internal val rig: PartRig,
    internal val bindingsByBatchIndex: Map<Int, PartRig.SkinBinding>,
)

/**
 * Runtime procedural skeleton + dual-quaternion skinning (DQS) for any design with movable limbs or fans (IW-35).
 *
 * Driven strictly by `PartMove` (`STEP`, `FLAP`, `WAG`, `SWAY`, `WAVE`) on `Limb`/`Fan` — never by animal kind.
 * When no limb carries an explicit `move`, falls back to identifying legs with [LegGuard.isLeg].
 * Zero heap allocations in the per-frame [poseAt] / [SkinBinding.deform] hot path.
 */
internal class PartRig private constructor(
    val bones: List<Bone>,
    private val bodyBoneIndices: IntArray,
    private val legChains: List<LegChain>,
    private val motionChains: List<MotionChain>,
    private val bodyCenterX: Float,
    private val bodyCenterY: Float,
    val groundY: Float,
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
        val joints: IntArray,    // 4 bone indices per vertex
        val weights: FloatArray, // 4 normalized floats per vertex
        val vertexCount: Int,
    ) {
        val outPos = FloatArray(basePos.size)

        /** Restores exact rest vertex positions without skinning math. */
        fun copyRestToOut() {
            System.arraycopy(basePos, 0, outPos, 0, basePos.size)
        }

        /** Dual-quaternion skins all vertices using [boneDq] (8 floats per bone: qr.w,x,y,z, qd.w,x,y,z). */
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
                    // Translation t = 2 * (qd * conj(qr))
                    val tx = 2f * (-dw * rx + dx * rw - dy * rz + dz * ry)
                    val ty = 2f * (-dw * ry + dx * rz + dy * rw - dz * rx)
                    val tz = 2f * (-dw * rz - dx * ry + dy * rx + dz * rw)
                    // Rotate v by unit quaternion qr: v + 2 * qv x (qv x v + w * v)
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
        val boneIndices: IntArray, // 1..N segments (2-bone IK when >= 2, pendulum swing when 1)
        val hipX: Float, val hipY: Float, val hipZ: Float,
        val midX: Float, val midY: Float, val midZ: Float,
        val ankleX: Float, val ankleY: Float, val ankleZ: Float,
        val sideSign: Int,
        val phaseOffset: Float,
        val bendDirX: Float,
        val strideLen: Float,
        val stepLift: Float,
    ) {
        val hasIK = boneIndices.size >= 2
        val len1 = dist3(hipX, hipY, hipZ, midX, midY, midZ).coerceAtLeast(1e-3f)
        val len2 = dist3(midX, midY, midZ, ankleX, ankleY, ankleZ).coerceAtLeast(1e-3f)
    }

    private class MotionChain(
        val role: Role, // FLAP, WAG, SWAY, WAVE
        val boneIndices: IntArray,
        val sideSign: Int,
        val phaseOffset: Float,
    )

    val hasLegs: Boolean get() = legChains.isNotEmpty()
    val legCount: Int get() = legChains.size
    val hasMotionParts: Boolean get() = motionChains.isNotEmpty()

    /** Reusable affine matrices (12 floats/bone) and dual quaternions (8 floats/bone). */
    private val boneMats = FloatArray(bones.size * 12)
    val boneDq = FloatArray(bones.size * 8)
    private val trunkMat = FloatArray(12)
    private val localMat = FloatArray(12)
    private val prevMat = FloatArray(12)
    private val outMat = FloatArray(12)
    private val scoreScratch = FloatArray(bones.size)
    private val topIdxScratch = IntArray(4)
    private val topWScratch = FloatArray(4)

    init {
        resetPose()
    }

    /** Sets every bone to exact identity transform (rest pose). */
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

    /** Smoothly binds every vertex with a wider hip/shoulder blend radius ([blendRadius] = 0.30 m default). */
    fun bindSmooth(positions: FloatArray, blendRadius: Float = DEFAULT_BLEND_RADIUS): SkinBinding {
        val vc = positions.size / 3
        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        for (v in 0 until vc) {
            val px = positions[v * 3]; val py = positions[v * 3 + 1]; val pz = positions[v * 3 + 2]
            computeWeightsInto(px, py, pz, blendRadius, joints, weights, v * 4)
        }
        return SkinBinding(positions.copyOf(), joints, weights, vc)
    }

    /**
     * Binds detail geometry (curls, swirls, eyes, whiskers, spikes, feathers) per connected component at its centroid,
     * using the same smooth bone weights as the underlying skin so details follow hip/shoulder motion cleanly without clipping.
     */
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
        // Accumulate centroid and bounding box per root component.
        val sumX = HashMap<Int, Float>()
        val sumY = HashMap<Int, Float>()
        val sumZ = HashMap<Int, Float>()
        val minX = HashMap<Int, Float>(); val minY = HashMap<Int, Float>(); val minZ = HashMap<Int, Float>()
        val maxX = HashMap<Int, Float>(); val maxY = HashMap<Int, Float>(); val maxZ = HashMap<Int, Float>()
        val count = HashMap<Int, Int>()
        for (v in 0 until vc) {
            val r = find(v)
            val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
            sumX[r] = (sumX[r] ?: 0f) + x
            sumY[r] = (sumY[r] ?: 0f) + y
            sumZ[r] = (sumZ[r] ?: 0f) + z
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
            val diag = sqrt(dx * dx + dy * dy + dz * dz)
            if (diag > 0.90f || c > 600) {
                // Large detail (wing fan, long ribbon, body-spanning piece): smooth-bind per vertex so it bends naturally.
                isLarge += r
            } else {
                // Small detail (curl, swirl, eye, tooth, whisker, tuft): rigid-bind at centroid so it follows skin cleanly.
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
        return SkinBinding(positions.copyOf(), joints, weights, vc)
    }

    private fun computeWeightsInto(px: Float, py: Float, pz: Float, blendRadius: Float, outJ: IntArray, outW: FloatArray, outOff: Int) {
        val inv2Sig2 = 1f / (2f * blendRadius * blendRadius)
        val defaultBone = bodyBoneIndices.firstOrNull() ?: 0
        for (bi in bones.indices) {
            val b = bones[bi]
            // Isolate opposite-side mirrored limbs/wings so left and right never tug across the belly/body.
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
                    // Wide soft blend around hip (seg 0), tapering smoothly upward so torso stays calm.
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

    /** Updates all bone affine matrices & dual quaternions for cycle [phase] in `[0, 1)`, smoothly weighted by [blend] (`0..1`). */
    fun poseAt(phase: Float, active: Boolean = true, allowFlap: Boolean = true, blend: Float = 1f) {
        val w = if (!active) 0f else blend.coerceIn(0f, 1f)
        if (w <= 1e-4f) { resetPose(); return }
        val p = ((phase % 1f) + 1f) % 1f
        val tau = 2f * PI.toFloat()

        // Gentle body bob & sway while moving; calm when only wing/tail moves.
        val amp = (if (hasLegs) 1f else 0.35f) * w
        val bobY = 0.028f * amp * sin(tau * 2f * p)
        val swayZ = 0.018f * amp * sin(tau * p)
        val pitch = 0.022f * amp * cos(tau * 2f * p)
        val roll = 0.022f * amp * sin(tau * p)
        setPivotEuler(trunkMat, bodyCenterX, bodyCenterY, 0f, pitch, 0f, roll, 0f, bobY, swayZ)
        for (bi in bodyBoneIndices) System.arraycopy(trunkMat, 0, boneMats, bi * 12, 12)

        // Leg chains (any count 0..N): analytical 2-bone IK for 3+ node legs, pendulum swing for 2-node legs.
        for (leg in legChains) {
            val lp = (p + leg.phaseOffset) % 1f
            val duty = 0.65f
            val footOffsetX: Float
            val footLiftY: Float
            val footTilt: Float
            if (lp < duty) {
                val u = lp / duty
                footOffsetX = (-0.5f + u) * leg.strideLen
                footLiftY = 0f
                footTilt = 0f
            } else {
                val u = (lp - duty) / (1f - duty)
                val s = u * u * (3f - 2f * u)
                footOffsetX = (0.5f - s) * leg.strideLen
                footLiftY = leg.stepLift * sin(PI.toFloat() * u)
                footTilt = 0.22f * sin(PI.toFloat() * u)
            }
            val hx = transformX(trunkMat, leg.hipX, leg.hipY, leg.hipZ)
            val hy = transformY(trunkMat, leg.hipX, leg.hipY, leg.hipZ)
            val hz = transformZ(trunkMat, leg.hipX, leg.hipY, leg.hipZ)
            if (leg.hasIK) {
                val ax = leg.ankleX + footOffsetX
                val ay = leg.ankleY + footLiftY
                val az = leg.ankleZ
                val dx = ax - hx; val dy = ay - hy
                val maxR = (leg.len1 + leg.len2) * 0.992f
                val minR = abs(leg.len1 - leg.len2) + 0.01f
                val d = sqrt(dx * dx + dy * dy).coerceIn(minR, maxR)
                val cosA = ((leg.len1 * leg.len1 + d * d - leg.len2 * leg.len2) / (2f * leg.len1 * d)).coerceIn(-1f, 1f)
                val sinA = sqrt((1f - cosA * cosA).coerceAtLeast(0f))
                val baseAng = atan2(dy, dx)
                val cand1X = hx + leg.len1 * cos(baseAng + kotlin.math.acos(cosA))
                val cand2X = hx + leg.len1 * cos(baseAng - kotlin.math.acos(cosA))
                val pickPlus = (cand1X - cand2X) * leg.bendDirX >= 0f
                val dir = if (pickPlus) 1f else -1f
                val kx = hx + (leg.len1 * (cosA * (dx / d) - dir * sinA * (dy / d)))
                val ky = hy + (leg.len1 * (cosA * (dy / d) + dir * sinA * (dx / d)))
                val kz = (hz + az) * 0.5f

                writeSegmentMat(leg.boneIndices[0], leg.hipX, leg.hipY, leg.hipZ, leg.midX, leg.midY, leg.midZ, hx, hy, hz, kx, ky, kz)
                writeSegmentMat(leg.boneIndices[1], leg.midX, leg.midY, leg.midZ, leg.ankleX, leg.ankleY, leg.ankleZ, kx, ky, kz, ax, ay, az)
                for (s in 2 until leg.boneIndices.size) {
                    val bi = leg.boneIndices[s]
                    val b = bones[bi]
                    setPivotEuler(localMat, b.ax, b.ay, b.az, 0f, 0f, footTilt, ax - leg.ankleX, ay - leg.ankleY, az - leg.ankleZ)
                    System.arraycopy(localMat, 0, boneMats, bi * 12, 12)
                }
            } else {
                // Single-segment leg: clean swing around hip pivot.
                val bi = leg.boneIndices[0]
                val b = bones[bi]
                val swing = atan2(footOffsetX, (b.len).coerceAtLeast(0.15f)) * 0.72f
                setPivotEuler(localMat, b.ax, b.ay, b.az, 0f, 0f, swing, hx - b.ax, hy - b.ay, hz - b.az)
                System.arraycopy(localMat, 0, boneMats, bi * 12, 12)
            }
        }

        // Non-leg PartMove chains: FLAP, WAG, SWAY, WAVE.
        for (mc in motionChains) {
            System.arraycopy(trunkMat, 0, prevMat, 0, 12)
            for ((seg, bi) in mc.boneIndices.withIndex()) {
                val b = bones[bi]
                val rx: Float; val ry: Float; val rz: Float
                when (mc.role) {
                    Role.FLAP -> {
                        if (!allowFlap) {
                            rx = 0f; ry = 0f; rz = 0f
                        } else {
                            // Symmetrical wing flap along X-axis (left +z and right -z mirror cleanly!).
                            val side = if (mc.sideSign != 0) mc.sideSign.toFloat() else 1f
                            rx = side * (0.48f - seg * 0.06f) * sin(tau * p + mc.phaseOffset - seg * 0.35f)
                            ry = 0f
                            rz = 0.06f * cos(tau * p + mc.phaseOffset)
                        }
                    }
                    Role.WAG -> {
                        // Lively side-to-side yaw wag traveling root -> tip.
                        rx = 0f
                        ry = (0.28f + seg * 0.08f) * sin(tau * p + mc.phaseOffset - seg * 0.55f)
                        rz = 0.05f * cos(tau * p * 2f - seg * 0.4f)
                    }
                    Role.SWAY -> {
                        // Slow, soft sway arc (ears, crests, stems, plumes).
                        rx = 0.14f * sin(tau * p + mc.phaseOffset - seg * 0.45f)
                        ry = 0.06f * cos(tau * p + mc.phaseOffset)
                        rz = 0.12f * sin(tau * p * 0.5f + mc.phaseOffset - seg * 0.35f)
                    }
                    Role.WAVE -> {
                        // Traveling sinusoidal ripple (tentacles, ribbons, fins).
                        rx = 0.16f * sin(tau * p + mc.phaseOffset - seg * 0.72f)
                        ry = (0.22f + seg * 0.06f) * cos(tau * p + mc.phaseOffset - seg * 0.72f)
                        rz = 0f
                    }
                    else -> { rx = 0f; ry = 0f; rz = 0f }
                }
                setPivotEuler(localMat, b.ax, b.ay, b.az, rx, ry, rz, 0f, 0f, 0f)
                mulAffine(prevMat, localMat, outMat)
                System.arraycopy(outMat, 0, boneMats, bi * 12, 12)
                System.arraycopy(outMat, 0, prevMat, 0, 12)
            }
        }

        // Convert every bone affine 3x4 matrix to a unit dual quaternion and blend softly with identity by [w] (0.3 s ease in/out).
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

    private fun writeSegmentMat(
        boneIdx: Int,
        rax: Float, ray: Float, raz: Float, rbx: Float, rby: Float, rbz: Float,
        pax: Float, pay: Float, paz: Float, pbx: Float, pby: Float, pbz: Float,
    ) {
        val restAng = atan2(rby - ray, rbx - rax)
        val poseAng = atan2(pby - pay, pbx - pax)
        val dAng = poseAng - restAng
        val c = cos(dAng); val s = sin(dAng)
        val o = boneIdx * 12
        boneMats[o] = c; boneMats[o + 1] = -s; boneMats[o + 2] = 0f; boneMats[o + 3] = pax - (c * rax - s * ray)
        boneMats[o + 4] = s; boneMats[o + 5] = c; boneMats[o + 6] = 0f; boneMats[o + 7] = pay - (s * rax + c * ray)
        boneMats[o + 8] = 0f; boneMats[o + 9] = 0f; boneMats[o + 10] = 1f; boneMats[o + 11] = paz - raz
    }

    companion object {
        const val DEFAULT_BLEND_RADIUS = 0.30f

        /**
         * Builds a [PartRig] from [design] using `PartMove` on `Limb`/`Fan` (with `LegGuard.isLeg` fallback when no limb
         * carries an explicit `move`). Returns `null` when the design has no movable parts.
         */
        fun create(design: FormDesign, groundY: Float): PartRig? {
            val bones = ArrayList<Bone>()
            val bodyIdx = ArrayList<Int>()
            val legLimbs = ArrayList<Pair<Limb, Int>>() // limb + sideSign
            val motionChains = ArrayList<MotionChain>()

            var bodySumX = 0f; var bodySumY = 0f; var bodyCnt = 0
            val anyExplicitLimbMove = design.parts.any { it is Limb && it.move != null }

            fun addBone(role: Role, seg: Int, parent: Int, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, side: Int, r: Float): Int {
                val idx = bones.size
                bones += Bone(idx, role, seg, parent, ax, ay, az, bx, by, bz, side, r)
                return idx
            }

            // Pass 1: classify structural body bones so movable chains can attach to a valid root bone.
            for (p in design.parts) {
                if (p !is Limb) continue
                val n = p.nodes.size / 4
                if (n < 2) continue
                val role = resolveRole(p, anyExplicitLimbMove)
                if (role == Role.BODY) {
                    val sides = if (p.mirror) intArrayOf(1, -1) else intArrayOf(0)
                    for (side in sides) {
                        var parent = if (bodyIdx.isEmpty()) -1 else bodyIdx.first()
                        val sz = if (side == 0) 1f else side.toFloat()
                        for (i in 0 until n - 1) {
                            val b = i * 4
                            val idx = addBone(
                                Role.BODY, i, parent,
                                p.nodes[b], p.nodes[b + 1], p.nodes[b + 2] * sz,
                                p.nodes[b + 4], p.nodes[b + 5], p.nodes[b + 6] * sz,
                                side = 0, r = maxOf(p.nodes[b + 3], p.nodes[b + 7]),
                            )
                            bodyIdx += idx
                            parent = idx
                            bodySumX += (p.nodes[b] + p.nodes[b + 4]) * 0.5f
                            bodySumY += (p.nodes[b + 1] + p.nodes[b + 5]) * 0.5f
                            bodyCnt++
                        }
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

            if (bodyIdx.isEmpty()) {
                val root = addBone(Role.BODY, 0, -1, -0.2f, 0.9f, 0f, 0.2f, 0.9f, 0f, side = 0, r = 0.3f)
                bodyIdx += root
                bodySumY = 0.9f; bodyCnt = 1
            }
            val rootIdx = bodyIdx.first()
            val bodyCx = bodySumX / bodyCnt.coerceAtLeast(1)
            val bodyCy = bodySumY / bodyCnt.coerceAtLeast(1)

            // Pass 2: leg chains (0, 1, 2, 4, 6, 8, ... — arbitrary count!).
            val sortedLegs = legLimbs.sortedWith(compareBy<Pair<Limb, Int>> { it.first.nodes[0] }.thenByDescending { it.second })
            val legChains = ArrayList<LegChain>(sortedLegs.size)
            val totalLegs = sortedLegs.size
            for ((idxInList, pair) in sortedLegs.withIndex()) {
                val ll = pair.first
                val side = pair.second
                val sz = if (side == 0) 1f else side.toFloat()
                val nn = ll.nodes
                val segCount = nn.size / 4 - 1
                val bIds = IntArray(segCount)
                var parent = rootIdx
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
                val hipX = nn[0]; val hipY = nn[1]; val hipZ = nn[2] * sz
                val midIdx = if (segCount >= 2) 4 else 4
                val ankleIdx = if (segCount >= 2) 8 else 4
                val midX = nn[midIdx]; val midY = nn[midIdx + 1]; val midZ = nn[midIdx + 2] * sz
                val ankleX = nn[ankleIdx]; val ankleY = nn[ankleIdx + 1]; val ankleZ = nn[ankleIdx + 2] * sz
                val legHeight = (hipY - nn[(nn.size / 4 - 1) * 4 + 1]).coerceAtLeast(0.25f)
                val bendSign = if (segCount >= 2) {
                    val off = midX - (hipX + ankleX) * 0.5f
                    if (abs(off) > 0.01f) if (off >= 0f) 1f else -1f else 1f
                } else 1f
                val phase = legPhaseFor(idxInList, totalLegs, side)
                legChains += LegChain(
                    boneIndices = bIds,
                    hipX = hipX, hipY = hipY, hipZ = hipZ,
                    midX = midX, midY = midY, midZ = midZ,
                    ankleX = ankleX, ankleY = ankleY, ankleZ = ankleZ,
                    sideSign = side,
                    phaseOffset = phase,
                    bendDirX = bendSign,
                    strideLen = (legHeight * 0.62f).coerceIn(0.22f, 0.72f),
                    stepLift = (legHeight * 0.22f).coerceIn(0.06f, 0.22f),
                )
            }

            // Pass 3: non-leg PartMove chains on Limbs (`FLAP`, `WAG`, `SWAY`, `WAVE`).
            var mCounter = 0
            for (p in design.parts) {
                if (p !is Limb) continue
                val n = p.nodes.size / 4
                if (n < 2) continue
                val role = resolveRole(p, anyExplicitLimbMove)
                if (role == Role.BODY || role == Role.STEP) continue
                val sides = if (p.mirror) intArrayOf(1, -1) else intArrayOf(0)
                for (side in sides) {
                    val sz = if (side == 0) 1f else side.toFloat()
                    val bIds = IntArray(n - 1)
                    var parent = rootIdx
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
                    motionChains += MotionChain(role, bIds, side, phaseOffset = if (role == Role.FLAP) 0f else mCounter * 0.35f)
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
                    val bi = addBone(
                        role, 0, rootIdx,
                        d.root.x, d.root.y, d.root.z * sz,
                        tx, ty, tz * sz,
                        side = side, r = d.width.coerceAtLeast(0.08f),
                    )
                    motionChains += MotionChain(role, intArrayOf(bi), side, phaseOffset = if (role == Role.FLAP) 0f else mCounter * 0.25f)
                }
                mCounter++
            }

            if (legChains.isEmpty() && motionChains.isEmpty()) return null
            return PartRig(bones, bodyIdx.toIntArray(), legChains, motionChains, bodyCx, bodyCy, groundY)
        }

        private fun resolveRole(limb: Limb, anyExplicitLimbMove: Boolean): Role = when (limb.move) {
            PartMove.STEP -> Role.STEP
            PartMove.FLAP -> Role.FLAP
            PartMove.WAG -> Role.WAG
            PartMove.SWAY -> Role.SWAY
            PartMove.WAVE -> Role.WAVE
            null -> if (!anyExplicitLimbMove && LegGuard.isLeg(limb)) Role.STEP else Role.BODY
        }

        /** Spreads gait phases cleanly for 1, 2, 4, 6, 8, or any number of legs. */
        internal fun legPhaseFor(index: Int, total: Int, sideSign: Int): Float = when (total) {
            1 -> 0f
            2 -> if (index == 0) 0f else 0.5f
            4 -> when {
                index == 0 -> 0.00f // front left
                index == 1 -> 0.50f // front right
                index == 2 -> 0.75f // hind left
                else -> 0.25f       // hind right
            }
            else -> {
                val base = index.toFloat() / total.coerceAtLeast(1)
                if (sideSign < 0) (base + 0.5f) % 1f else base
            }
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

        /** Converts a rigid 3x4 affine matrix at [m] into a unit dual quaternion `(qr, qd)` at [q]. */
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
    }
}
