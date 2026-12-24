package dev.inkweaver.app.debug.legs

import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Limb
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin bone rig + LBS skinning for the IW-30B cat leg-walk spike (`spike/legs`).
 *
 * Bones are derived directly from the design's `limb` parts (trunk, neck, front/hind mirrored legs, tail).
 * Mirrors flip `z` (matching `SculptField`), so each mirrored leg is its own independent bone chain.
 */
internal class LegRig(design: FormDesign, val groundY: Float) {
    enum class Role { TRUNK, NECK, LEG_FL, LEG_FR, LEG_HL, LEG_HR, TAIL }

    class Bone(
        val index: Int,
        val role: Role,
        val segIndex: Int,
        val parent: Int,
        val ax: Float, val ay: Float, val az: Float,
        val bx: Float, val by: Float, val bz: Float,
        val sideSign: Int, // +1 for +z, -1 for -z, 0 for center
        val radius: Float,
    ) {
        val len: Float = dist3(ax, ay, az, bx, by, bz).coerceAtLeast(1e-4f)
    }

    /** Precomputed top-4 LBS weights for one mesh. */
    class SkinBinding(
        val basePos: FloatArray,
        val joints: IntArray,    // 4 ints per vertex
        val weights: FloatArray, // 4 floats per vertex
        val vertexCount: Int,
    ) {
        val outPos = FloatArray(basePos.size)

        /** Linear-blend skins all vertices using column/row-major 3x4 affine bone matrices (12 floats per bone). */
        fun deform(mats: FloatArray) {
            val n = vertexCount
            var p = 0
            var wOff = 0
            while (p < n * 3) {
                val x = basePos[p]; val y = basePos[p + 1]; val z = basePos[p + 2]
                var ox = 0f; var oy = 0f; var oz = 0f
                for (k in 0 until 4) {
                    val w = weights[wOff + k]
                    if (w <= 0f) continue
                    val m = joints[wOff + k] * 12
                    ox += w * (mats[m] * x + mats[m + 1] * y + mats[m + 2] * z + mats[m + 3])
                    oy += w * (mats[m + 4] * x + mats[m + 5] * y + mats[m + 6] * z + mats[m + 7])
                    oz += w * (mats[m + 8] * x + mats[m + 9] * y + mats[m + 10] * z + mats[m + 11])
                }
                outPos[p] = ox; outPos[p + 1] = oy; outPos[p + 2] = oz
                p += 3; wOff += 4
            }
        }
    }

    /** One 3-node IK leg chain: hip -> knee -> ankle, plus paw segment below ankle. */
    private class LegChain(
        val role: Role,
        val hipIdx: Int,
        val kneeIdx: Int,
        val footIdx: Int,
        val hipX: Float, val hipY: Float, val hipZ: Float,
        val restKneeX: Float, val restKneeY: Float, val restKneeZ: Float,
        val restAnkleX: Float, val restAnkleY: Float, val restAnkleZ: Float,
        val restPawX: Float, val restPawY: Float, val restPawZ: Float,
        val phaseOffset: Float,
        val bendDirX: Float, // +1 bends knee toward +x (backward), -1 toward -x (forward)
    ) {
        val len1 = dist3(hipX, hipY, hipZ, restKneeX, restKneeY, restKneeZ)
        val len2 = dist3(restKneeX, restKneeY, restKneeZ, restAnkleX, restAnkleY, restAnkleZ)
        val pawDx = restPawX - restAnkleX
        val pawDy = restPawY - restAnkleY
        val pawDz = restPawZ - restAnkleZ
    }

    val bones: List<Bone>
    private val trunkBoneIndices: IntArray
    private val neckBoneIndices: IntArray
    private val tailBoneIndices: IntArray
    private val legChains: List<LegChain>
    private val trunkCenterX: Float
    private val trunkCenterY: Float

    /** Reusable 3x4 affine matrices (12 floats per bone). */
    val boneMats: FloatArray

    /** Rest stride parameters: calm walk on the spot, ~1 step/s (4 beats = 1.0 s cycle). */
    val stride = 0.56f
    val stepLift = 0.16f
    val duty = 0.68f // stance fraction (feet move back smoothly at constant speed v = stride / duty)

    init {
        val list = ArrayList<Bone>()
        val trunkList = ArrayList<Int>()
        val neckList = ArrayList<Int>()
        val tailList = ArrayList<Int>()
        val chains = ArrayList<LegChain>()

        fun addBone(role: Role, seg: Int, parent: Int, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, side: Int, r: Float): Int {
            val idx = list.size
            list += Bone(idx, role, seg, parent, ax, ay, az, bx, by, bz, side, r)
            return idx
        }

        // Classify limb parts from cat-medium.json directly by geometry & mirroring (no hard-coded indices).
        var trunkLimb: Limb? = null
        var neckLimb: Limb? = null
        var tailLimb: Limb? = null
        val legLimbs = ArrayList<Limb>()
        for (p in design.parts) {
            if (p !is Limb) continue
            val n = p.nodes.size / 4
            if (p.mirror && n >= 3) {
                legLimbs += p
            } else if (!p.mirror && n >= 5) {
                tailLimb = p
            } else if (!p.mirror && n == 4) {
                trunkLimb = p
            } else if (!p.mirror && n == 3) {
                neckLimb = p
            }
        }
        legLimbs.sortBy { it.nodes[0] } // frontmost (smaller x) first

        // 0..: Trunk spine bone(s) — single rigid root for trunk segments so belly moves cohesively.
        val tNodes = trunkLimb!!.nodes
        var tcx = 0f; var tcy = 0f
        for (i in 0 until tNodes.size / 4) {
            tcx += tNodes[i * 4]; tcy += tNodes[i * 4 + 1]
        }
        trunkCenterX = tcx / (tNodes.size / 4)
        trunkCenterY = tcy / (tNodes.size / 4)
        for (i in 0 until tNodes.size / 4 - 1) {
            val b = i * 4
            val idx = addBone(
                Role.TRUNK, i, if (i == 0) -1 else trunkList.last(),
                tNodes[b], tNodes[b + 1], tNodes[b + 2],
                tNodes[b + 4], tNodes[b + 5], tNodes[b + 6],
                side = 0, r = max(tNodes[b + 3], tNodes[b + 7]),
            )
            trunkList += idx
        }
        val rootIdx = trunkList.first()

        // Neck chain (2 segments from base of neck toward head).
        neckLimb?.let { nl ->
            val nn = nl.nodes
            var parent = rootIdx
            for (i in 0 until nn.size / 4 - 1) {
                val b = i * 4
                val idx = addBone(
                    Role.NECK, i, parent,
                    nn[b], nn[b + 1], nn[b + 2],
                    nn[b + 4], nn[b + 5], nn[b + 6],
                    side = 0, r = max(nn[b + 3], nn[b + 7]),
                )
                neckList += idx
                parent = idx
            }
        }

        // Mirrored legs: 2 limbs * 2 sides (z > 0 = Left, z < 0 = Right) = 4 legs, 3 bones each!
        // Four-beat feline lateral walk sequence: FL (0.00) -> HR (0.25) -> FR (0.50) -> HL (0.75).
        for ((legPairIdx, ll) in legLimbs.withIndex()) {
            val ln = ll.nodes
            val isFront = legPairIdx == 0
            for (side in intArrayOf(1, -1)) {
                val role = when {
                    isFront && side > 0 -> Role.LEG_FL
                    isFront && side < 0 -> Role.LEG_FR
                    side > 0 -> Role.LEG_HL
                    else -> Role.LEG_HR
                }
                val phase = when (role) {
                    Role.LEG_FL -> 0.00f
                    Role.LEG_HR -> 0.25f
                    Role.LEG_FR -> 0.50f
                    Role.LEG_HL -> 0.75f
                    else -> 0f
                }
                val b0 = addBone(role, 0, rootIdx, ln[0], ln[1], ln[2] * side, ln[4], ln[5], ln[6] * side, side, max(ln[3], ln[7]))
                val b1 = addBone(role, 1, b0, ln[4], ln[5], ln[6] * side, ln[8], ln[9], ln[10] * side, side, max(ln[7], ln[11]))
                val b2 = addBone(role, 2, b1, ln[8], ln[9], ln[10] * side, ln[12], ln[13], ln[14] * side, side, max(ln[11], ln[15]))
                // Front cat elbow bends backward (+x); hind hock/knee bends backward (+x) in cat-medium.json.
                val bendDirX = if (isFront) 1f else 1f
                chains += LegChain(
                    role, b0, b1, b2,
                    ln[0], ln[1], ln[2] * side,
                    ln[4], ln[5], ln[6] * side,
                    ln[8], ln[9], ln[10] * side,
                    ln[12], ln[13], ln[14] * side,
                    phase, bendDirX,
                )
            }
        }

        // Tail chain (5 segments from rump to curled tip).
        tailLimb?.let { tl ->
            val tn = tl.nodes
            var parent = rootIdx
            for (i in 0 until tn.size / 4 - 1) {
                val b = i * 4
                val idx = addBone(
                    Role.TAIL, i, parent,
                    tn[b], tn[b + 1], tn[b + 2],
                    tn[b + 4], tn[b + 5], tn[b + 6],
                    side = 0, r = max(tn[b + 3], tn[b + 7]),
                )
                tailList += idx
                parent = idx
            }
        }

        bones = list
        trunkBoneIndices = trunkList.toIntArray()
        neckBoneIndices = neckList.toIntArray()
        tailBoneIndices = tailList.toIntArray()
        legChains = chains
        boneMats = FloatArray(bones.size * 12)
        poseAt(0f)
    }

    /**
     * Binds every vertex of the finished body mesh (or its ink shell) smoothly across nearby bones.
     *opposite-side leg bones are masked out so left/right legs never pull across the belly gap.
     */
    fun bindSmooth(positions: FloatArray, blendRadius: Float = 0.24f): SkinBinding {
        val vc = positions.size / 3
        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        val inv2Sig2 = 1f / (2f * blendRadius * blendRadius)
        val nBones = bones.size
        val scores = FloatArray(nBones)
        val topIdx = IntArray(4)
        val topW = FloatArray(4)

        for (v in 0 until vc) {
            val px = positions[v * 3]; val py = positions[v * 3 + 1]; val pz = positions[v * 3 + 2]
            for (bi in 0 until nBones) {
                val b = bones[bi]
                // Never cross-influence opposite mirrored legs.
                if (b.sideSign != 0 && (pz * b.sideSign) < -0.04f) {
                    scores[bi] = 0f
                    continue
                }
                val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz)
                val surfD = (d - b.radius * 0.55f).coerceAtLeast(0f)
                var w = exp(-surfD * surfD * inv2Sig2)
                // Gently keep the torso/belly firmly on the trunk above hip height unless genuinely close to a leg.
                if (b.role == Role.TRUNK) {
                    w *= 1.15f
                } else if (b.role == Role.LEG_FL || b.role == Role.LEG_FR || b.role == Role.LEG_HL || b.role == Role.LEG_HR) {
                    if (b.segIndex == 0 && py > b.ay + 0.14f) {
                        val fade = (1f - (py - (b.ay + 0.14f)) / 0.25f).coerceIn(0f, 1f)
                        w *= fade * fade
                    }
                    if (b.segIndex >= 1 && py > b.ay + 0.16f) w *= 0.05f
                } else if (b.role == Role.TAIL) {
                    // Protect hind legs from tail pulling and keep rump blend soft.
                    if (px < bones[tailBoneIndices.first()].ax - 0.18f) w *= 0.05f
                } else if (b.role == Role.NECK) {
                    // Keep neck from pulling shoulders backward.
                    if (py < bones[neckBoneIndices.first()].ay - 0.1f) w *= 0.1f
                }
                scores[bi] = w
            }
            // Pick top-4 bones.
            for (k in 0 until 4) { topIdx[k] = 0; topW[k] = -1f }
            for (bi in 0 until nBones) {
                val s = scores[bi]
                if (s > topW[3]) {
                    var pos = 3
                    while (pos > 0 && s > topW[pos - 1]) {
                        topW[pos] = topW[pos - 1]; topIdx[pos] = topIdx[pos - 1]
                        pos--
                    }
                    topW[pos] = s; topIdx[pos] = bi
                }
            }
            var sum = 0f
            for (k in 0 until 4) { if (topW[k] < 1e-5f) topW[k] = 0f; sum += topW[k] }
            val jOff = v * 4
            if (sum <= 1e-6f) {
                joints[jOff] = trunkBoneIndices.first(); weights[jOff] = 1f
            } else {
                for (k in 0 until 4) {
                    joints[jOff + k] = topIdx[k]
                    weights[jOff + k] = topW[k] / sum
                }
            }
        }
        return SkinBinding(positions.copyOf(), joints, weights, vc)
    }

    /** Binds detail vertices (eyes, whiskers, collar, tail fan, curls) rigidly to the nearest bone. */
    fun bindRigidNearest(positions: FloatArray): SkinBinding {
        val vc = positions.size / 3
        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        val neckTip = neckBoneIndices.lastOrNull() ?: trunkBoneIndices.first()
        for (v in 0 until vc) {
            val px = positions[v * 3]; val py = positions[v * 3 + 1]; val pz = positions[v * 3 + 2]
            var best = neckTip
            var bestD = Float.MAX_VALUE
            for (b in bones) {
                if (b.sideSign != 0 && (pz * b.sideSign) < -0.02f) continue
                val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz) - b.radius * 0.45f
                if (d < bestD) { bestD = d; best = b.index }
            }
            joints[v * 4] = best
            weights[v * 4] = 1f
        }
        return SkinBinding(positions.copyOf(), joints, weights, vc)
    }

    /** Computes all posed bone 3x4 affine matrices for walk phase [phase] in [0, 1). */
    fun poseAt(phase: Float) {
        val p = ((phase % 1f) + 1f) % 1f
        val tau = 2f * PI.toFloat()

        // Gentle trunk motion: double-frequency vertical bob + subtle roll & pitch.
        val bobY = 0.032f * sin(tau * 2f * p)
        val swayZ = 0.022f * sin(tau * p)
        val pitch = 0.025f * cos(tau * 2f * p)
        val roll = 0.025f * sin(tau * p)

        // Trunk affine transform around (trunkCenterX, trunkCenterY, 0).
        val trunkMat = FloatArray(12)
        setPivotEuler(trunkMat, trunkCenterX, trunkCenterY, 0f, pitch, 0f, roll, 0f, bobY, swayZ)
        for (bi in trunkBoneIndices) System.arraycopy(trunkMat, 0, boneMats, bi * 12, 12)

        // Neck + head: mild counter-pitch so the cat holds its gaze steady while walking.
        if (neckBoneIndices.isNotEmpty()) {
            val n0 = bones[neckBoneIndices[0]]
            val neckMat = FloatArray(12)
            setPivotEuler(neckMat, n0.ax, n0.ay, n0.az, 0f, 0f, -roll * 0.5f + 0.04f * sin(tau * 2f * p - 0.5f), 0f, 0f, 0f)
            val combined = FloatArray(12)
            mulAffine(trunkMat, neckMat, combined)
            System.arraycopy(combined, 0, boneMats, neckBoneIndices[0] * 12, 12)
            for (k in 1 until neckBoneIndices.size) {
                val nk = bones[neckBoneIndices[k]]
                val local = FloatArray(12)
                setPivotEuler(local, nk.ax, nk.ay, nk.az, 0f, 0.06f * sin(tau * p), -0.035f * sin(tau * 2f * p - 0.6f), 0f, 0f, 0f)
                val out = FloatArray(12)
                mulAffine(combined, local, out)
                System.arraycopy(out, 0, boneMats, neckBoneIndices[k] * 12, 12)
                System.arraycopy(out, 0, combined, 0, 12)
            }
        }

        // Four legs: analytical 2-bone IK from transformed hip to exact ground/swing ankle target.
        for (leg in legChains) {
            val lp = (p + leg.phaseOffset) % 1f
            val footOffsetX: Float
            val footLiftY: Float
            val footTilt: Float
            if (lp < duty) {
                // Stance: linear constant velocity backward (+x) with foot flat on groundY (zero slide!).
                val u = lp / duty
                footOffsetX = (-0.5f + u) * stride
                footLiftY = 0f
                footTilt = 0f
            } else {
                // Swing: smooth cycloid forward (-x) lifting off ground.
                val u = (lp - duty) / (1f - duty)
                val s = u * u * (3f - 2f * u)
                footOffsetX = (0.5f - s) * stride
                footLiftY = stepLift * sin(PI.toFloat() * u)
                footTilt = 0.25f * sin(PI.toFloat() * u)
            }

            // World-space hip position (follows trunk bob/sway/pitch/roll).
            val hx = transformX(trunkMat, leg.hipX, leg.hipY, leg.hipZ)
            val hy = transformY(trunkMat, leg.hipX, leg.hipY, leg.hipZ)
            val hz = transformZ(trunkMat, leg.hipX, leg.hipY, leg.hipZ)

            // Target ankle position (grounded during stance!).
            val tx = leg.restAnkleX + footOffsetX
            val ty = leg.restAnkleY + footLiftY
            val tz = leg.restAnkleZ

            // Solve 2-bone IK in the XY plane (preserving Z).
            val dx = tx - hx
            val dy = ty - hy
            val dRaw = hypot(dx, dy).coerceAtLeast(1e-4f)
            val maxReach = (leg.len1 + leg.len2) * 0.992f
            val minReach = kotlin.math.abs(leg.len1 - leg.len2) + 0.02f
            val d = dRaw.coerceIn(minReach, maxReach)

            val cosA = ((leg.len1 * leg.len1 + d * d - leg.len2 * leg.len2) / (2f * leg.len1 * d)).coerceIn(-1f, 1f)
            val angA = acos(cosA)
            val baseAng = kotlin.math.atan2(dy, dx)
            // Bend knee toward +x (backward) for natural feline silhouette.
            val cand1x = hx + leg.len1 * cos(baseAng + angA)
            val cand2x = hx + leg.len1 * cos(baseAng - angA)
            val kneeAng = if (leg.bendDirX * cand1x >= leg.bendDirX * cand2x) baseAng + angA else baseAng - angA
            val kx = hx + leg.len1 * cos(kneeAng)
            val ky = hy + leg.len1 * sin(kneeAng)
            val kz = (hz + tz) * 0.5f

            val ax = hx + dx * (d / dRaw)
            val ay = hy + dy * (d / dRaw)
            val az = tz

            // Upper leg bone matrix mapping rest segment (hip -> restKnee) to posed (h -> k).
            writeSegmentMat(leg.hipIdx, leg.hipX, leg.hipY, leg.hipZ, leg.restKneeX, leg.restKneeY, leg.restKneeZ, hx, hy, hz, kx, ky, kz)
            // Lower leg bone matrix mapping rest segment (restKnee -> restAnkle) to posed (k -> a).
            writeSegmentMat(leg.kneeIdx, leg.restKneeX, leg.restKneeY, leg.restKneeZ, leg.restAnkleX, leg.restAnkleY, leg.restAnkleZ, kx, ky, kz, ax, ay, az)
            // Paw bone matrix: anchor at posed ankle, gently tilt during swing.
            val pawMat = FloatArray(12)
            setPivotEuler(pawMat, leg.restAnkleX, leg.restAnkleY, leg.restAnkleZ, 0f, 0f, footTilt, ax - leg.restAnkleX, ay - leg.restAnkleY, az - leg.restAnkleZ)
            System.arraycopy(pawMat, 0, boneMats, leg.footIdx * 12, 12)
        }

        // Tail: slow gentle traveling wave from rump to tip.
        if (tailBoneIndices.isNotEmpty()) {
            val prev = trunkMat.copyOf()
            for ((seg, bi) in tailBoneIndices.withIndex()) {
                val b = bones[bi]
                val yaw = (0.09f + seg * 0.03f) * sin(tau * p * 0.5f - seg * 0.55f)
                val waveZ = (0.045f + seg * 0.015f) * cos(tau * p - seg * 0.6f)
                val local = FloatArray(12)
                setPivotEuler(local, b.ax, b.ay, b.az, 0f, yaw, waveZ, 0f, 0f, 0f)
                val out = FloatArray(12)
                mulAffine(prev, local, out)
                System.arraycopy(out, 0, boneMats, bi * 12, 12)
                System.arraycopy(out, 0, prev, 0, 12)
            }
        }
    }

    private fun writeSegmentMat(
        boneIdx: Int,
        rax: Float, ray: Float, raz: Float, rbx: Float, rby: Float, rbz: Float,
        pax: Float, pay: Float, paz: Float, pbx: Float, pby: Float, pbz: Float,
    ) {
        val restAng = kotlin.math.atan2(rby - ray, rbx - rax)
        val poseAng = kotlin.math.atan2(pby - pay, pbx - pax)
        val dAng = poseAng - restAng
        val c = cos(dAng); val s = sin(dAng)
        val o = boneIdx * 12
        // Rotate around Z around (rax, ray), then translate (rax, ray, raz) -> (pax, pay, paz).
        boneMats[o] = c; boneMats[o + 1] = -s; boneMats[o + 2] = 0f; boneMats[o + 3] = pax - (c * rax - s * ray)
        boneMats[o + 4] = s; boneMats[o + 5] = c; boneMats[o + 6] = 0f; boneMats[o + 7] = pay - (s * rax + c * ray)
        boneMats[o + 8] = 0f; boneMats[o + 9] = 0f; boneMats[o + 10] = 1f; boneMats[o + 11] = paz - raz
    }

    companion object {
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
            // R = Rz * Ry * Rx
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

        private fun transformX(m: FloatArray, x: Float, y: Float, z: Float) = m[0] * x + m[1] * y + m[2] * z + m[3]
        private fun transformY(m: FloatArray, x: Float, y: Float, z: Float) = m[4] * x + m[5] * y + m[6] * z + m[7]
        private fun transformZ(m: FloatArray, x: Float, y: Float, z: Float) = m[8] * x + m[9] * y + m[10] * z + m[11]
    }
}
