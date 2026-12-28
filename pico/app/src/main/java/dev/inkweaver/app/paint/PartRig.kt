package dev.inkweaver.app.paint

import dev.inkweaver.app.form.StandingLeg
import dev.inkweaver.app.form.OrganicContext
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LegGuard
import dev.inkweaver.app.form.LegIdentity
import dev.inkweaver.app.form.LegShells
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.WalkingLeg
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.WaveAxis
import dev.inkweaver.app.touch.LifePlayer
import java.util.stream.IntStream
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
    internal val eyeRig: EyeRig? = null,
    shells: LegShells? = null,
    fans: List<dev.inkweaver.app.form.FanGeometry> = emptyList(),
    internal val mouthRig: MouthRig? = null,
) {
    init {
        outlinesFollow(bindingsByBatchIndex.values)
    }

    /**
     * An outline shell is cut into other pieces and smoothed another way than what lies under it. Hung on its own it
     * parts from a thin wing or fin as that bends and shows through as black, so each vertex of it hangs just as the
     * vertex it outlines.
     */
    private fun outlinesFollow(binds: Collection<PartRig.SkinBinding>) {
        data class Point(val x: Float, val y: Float, val z: Float)
        fun point(p: FloatArray, v: Int) = Point(p[v * 3], p[v * 3 + 1], p[v * 3 + 2])
        val places = HashMap<Point, Pair<PartRig.SkinBinding, Int>>()
        for (under in binds) if (under.onSkin == null) {
            for (v in 0 until under.vertexCount) places.putIfAbsent(point(under.restDesignPos, v), under to v)
        }
        for (line in binds) {
            val on = line.onSkin ?: continue
            val anchors = line.detailAnchors.toMutableList()
            val taken = HashMap<PartRig.DetailAnchor, Int>()
            for (dv in 0 until line.vertexCount) {
                val (under, v) = places[point(on, dv)] ?: continue
                for (k in 0 until 4) { line.joints[dv * 4 + k] = under.joints[v * 4 + k]; line.weights[dv * 4 + k] = under.weights[v * 4 + k] }
                val bent = under.bend
                val own = line.bend
                if (own != null && bent != null) {
                    own.head[dv] = bent.head[v]
                    for (k in bent.level.indices) own.level[k][dv] = bent.level[k][v]
                    val pieces = bent.share.size / under.vertexCount
                    if (pieces > 0) System.arraycopy(bent.share, v * pieces, own.share, dv * pieces, pieces)
                }
                val formed = under.form
                val form = line.form
                if (form != null && formed != null) {
                    form.segment[dv] = formed.segment[v]
                    form.along[dv] = formed.along[v]
                }
                val mine = line.pieceOf
                val theirs = under.pieceOf
                if (mine != null && theirs != null) {
                    val anchor = under.detailAnchors[theirs[v]]
                    mine[dv] = taken.getOrPut(anchor) { anchors += anchor; anchors.size - 1 }
                }
            }
            line.detailAnchors = anchors
        }
    }

    /** For a walker: how each mesh hangs on the bones. Made here, while the scene is prepared, not at its first step. */
    internal val hung: Map<PartRig.SkinBinding, Skeleton.Weights> = HashMap<PartRig.SkinBinding, Skeleton.Weights>().also { made ->
        val skeleton = rig.skeleton ?: return@also
        data class Point(val x: Float, val y: Float, val z: Float)
        fun point(points: FloatArray, i: Int) = Point(points[i] + 0f, points[i + 1] + 0f, points[i + 2] + 0f)
        val fanBones = HashMap<Point, Int>()
        for (geometry in fans) {
            val bone = rig.fanBone(skeleton, geometry.fan, geometry.side) ?: continue
            for (i in geometry.points.indices step 3) fanBones.putIfAbsent(point(geometry.points, i), bone)
        }
        // Skin and bones turn a leg about the same point: the centre of its head, which lies inside the trunk.
        val shellRadii = FloatArray(skeleton.legCount)
        val legOf = shells?.legs?.map { shell ->
            val leg = skeleton.legIndex(shell.identity)
            if (leg >= 0 && skeleton.hasHip(shell.identity)) {
                skeleton.turnAbout(leg, rig.frame.toCanonX(shell.hipX, shell.hipZ), shell.hipY, rig.frame.toCanonZ(shell.hipX, shell.hipZ))
                shellRadii[leg] = shell.headRadius
            }
            leg
        }
        // An outline hangs on the bones just as what it outlines, or it shows as black where a leg bends.
        val under = HashMap<Point, Pair<PartRig.SkinBinding, Int>>()
        for (b in bindingsByBatchIndex.values) if (b.onSkin == null) {
            for (v in 0 until b.vertexCount) under.putIfAbsent(point(b.restDesignPos, v * 3), b to v)
        }
        fun of(bind: PartRig.SkinBinding): Skeleton.Weights = made[bind] ?: run {
            val skin = bind.skin
            val piece = bind.pieceOf
            if (skin == null || piece == null) {
                val ownership = shells?.of(bind.onSkin ?: bind.restDesignPos)
                if (ownership != null && legOf != null) for (i in ownership.indices) {
                    val shell = ownership[i]
                    // The shell of a limb that does not walk, as an arm, is no trunk skin: no foot it rests on takes it
                    // along.
                    if (shell >= 0) ownership[i] = legOf[shell].takeIf { it >= 0 } ?: Skeleton.NO_LEG
                }
                skeleton.bind(bind.basePos, ownership, shellRadii.takeIf { ownership != null }).also { weights ->
                    if (bind.onSkin == null) bind.edgeIndices?.let { indices ->
                        val fixed = ownership?.let { skeleton.hipSkin(bind.basePos, it, shellRadii) }
                        rig.smoothWeights(weights.bone, weights.share, indices, skeleton.boneCount, fixed)
                    }
                }
            } else {
                // A detail goes in one piece with the patch of skin it sits on.
                val from = of(skin)
                val bone = IntArray(piece.size * Skeleton.SLOTS)
                val share = FloatArray(piece.size * Skeleton.SLOTS)
                // Pieces that share a place ride together where one of them is on a leg, or the leg would pull the one
                // outline that goes round them apart.
                val legBones = rig.skeleton!!.legBones
                fun onLeg(n: Int) = from.bone[bind.detailAnchors[n].skinVertex * Skeleton.SLOTS] in legBones
                val group = IntArray(bind.detailAnchors.size) { it }
                fun root(n: Int): Int = if (group[n] == n) n else root(group[n]).also { group[n] = it }
                val first = HashMap<Point, Int>()
                for (v in piece.indices) {
                    val other = first.putIfAbsent(point(bind.restDesignPos, v * 3), piece[v]) ?: continue
                    if (onLeg(piece[v]) || onLeg(other)) group[root(piece[v])] = root(other)
                }
                for (v in piece.indices) {
                    val at = bind.detailAnchors[root(piece[v])].skinVertex * Skeleton.SLOTS
                    from.bone.copyInto(bone, v * Skeleton.SLOTS, at, at + Skeleton.SLOTS)
                    from.share.copyInto(share, v * Skeleton.SLOTS, at, at + Skeleton.SLOTS)
                }
                Skeleton.Weights(bone, share)
            }
        }.also { weights ->
            bind.onSkin?.let { on ->
                for (v in 0 until on.size / 3) {
                    val (skinBind, u) = under[point(on, v * 3)] ?: continue
                    val from = of(skinBind)
                    from.bone.copyInto(weights.bone, v * Skeleton.SLOTS, u * Skeleton.SLOTS, (u + 1) * Skeleton.SLOTS)
                    from.share.copyInto(weights.share, v * Skeleton.SLOTS, u * Skeleton.SLOTS, (u + 1) * Skeleton.SLOTS)
                }
            }
            if (fanBones.isNotEmpty()) {
                val points = bind.onSkin ?: bind.restDesignPos
                for (i in points.indices step 3) {
                    val bone = fanBones[point(points, i)] ?: continue
                    val at = i / 3 * Skeleton.SLOTS
                    weights.bone[at] = bone
                    weights.share.fill(0f, at, at + Skeleton.SLOTS)
                    weights.share[at] = 1f
                }
            }
            made[bind] = weights
        }
        bindingsByBatchIndex.values.forEach { of(it) }
    }

    /** See [dev.inkweaver.app.touch.BodySpec.belly]. */
    internal val belly = rig.skeleton?.belly(hung.map { it.key.basePos to it.value }) ?: Float.NaN

    /** See [dev.inkweaver.app.touch.BodySpec.rearSlope]. */
    internal val rearSlope = rig.skeleton?.rearSlope(bindingsByBatchIndex.values.map { it.basePos }) ?: Float.MAX_VALUE
}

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
    val defaultMotion: MotionParams,
    /** The turn of the head and the track of a long body, or null when the drawing has neither. */
    val bend: BodyBend?,
    /** The other forms the living body can take, or null for a thing. */
    val form: BodyForm?,
    /** Maps design-space coordinates into canonical `+x`-front space and back (IW-56). */
    val frame: dev.inkweaver.app.form.BodyFrame = dev.inkweaver.app.form.BodyFrame.IDENTITY,
    /** The rigid bones of a living body that walks on legs (IW-106); it then takes the place of the layers above. */
    val skeleton: Skeleton? = null,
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
        val hipY: Float = ay,
        val legId: Int = -1,
        val chainId: Int = -1,
    ) {
        val len: Float = dist3(ax, ay, az, bx, by, bz).coerceAtLeast(1e-4f)
    }

    /** Anchor pair tying one connected detail component's root vertex [detailVertex] to body skin vertex [skinVertex]. */
    class DetailAnchor(val detailVertex: Int, val skinVertex: Int, val restDist: Float)

    /** Precomputed top-4 skin weights for one mesh, deformed via dual-quaternion skinning (DQS). */
    class SkinBinding(
        val basePos: FloatArray,
        val joints: IntArray,
        val weights: FloatArray,
        val vertexCount: Int,
        val restDesignPos: FloatArray = basePos.copyOf(),
        internal val edgeIndices: IntArray? = null,
    ) {
        val outPos = restDesignPos.copyOf()
        var bend: BodyBend.Binding? = null
        var form: BodyForm.Binding? = null
        var detailAnchors: List<DetailAnchor> = emptyList()
        /** For details: the skin they sit on, and which of [detailAnchors] each vertex belongs to. */
        var skin: SkinBinding? = null
        var pieceOf: IntArray? = null
        /** For a contour: where its vertices lie on the skin it is drawn round. */
        var onSkin: FloatArray? = null
        private val edgeA: IntArray
        private val edgeB: IntArray
        private val edgeRest: FloatArray

        init {
            if (edgeIndices != null && edgeIndices.size >= 3) {
                val totalTris = edgeIndices.size / 3
                val totalEdges = totalTris * 3
                val stride = maxOf(1, totalEdges / MAX_SAMPLED_EDGES)
                val ea = ArrayList<Int>(minOf(totalEdges, MAX_SAMPLED_EDGES))
                val eb = ArrayList<Int>(minOf(totalEdges, MAX_SAMPLED_EDGES))
                val er = ArrayList<Float>(minOf(totalEdges, MAX_SAMPLED_EDGES))
                var e = 0
                while (e < totalEdges) {
                    val t = (e / 3) * 3
                    val k = e % 3
                    val u = edgeIndices[t + k]
                    val v = edgeIndices[t + if (k == 2) 0 else k + 1]
                    if (u < vertexCount && v < vertexCount) {
                        val uo = u * 3; val vo = v * 3
                        val dx = restDesignPos[uo] - restDesignPos[vo]
                        val dy = restDesignPos[uo + 1] - restDesignPos[vo + 1]
                        val dz = restDesignPos[uo + 2] - restDesignPos[vo + 2]
                        val len = sqrt(dx * dx + dy * dy + dz * dz)
                        if (len >= 0.01f) {
                            ea += uo; eb += vo; er += len
                        }
                    }
                    e += stride
                }
                edgeA = ea.toIntArray(); edgeB = eb.toIntArray(); edgeRest = er.toFloatArray()
            } else {
                edgeA = IntArray(0); edgeB = IntArray(0); edgeRest = FloatArray(0)
            }
        }

        fun copyRestToOut() {
            System.arraycopy(restDesignPos, 0, outPos, 0, restDesignPos.size)
        }

        fun copyCanonRestToOut() {
            System.arraycopy(basePos, 0, outPos, 0, basePos.size)
        }

        /** Share of sampled edges currently stretched beyond `1.6x` or compressed below `0.5x` rest length. */
        fun badEdgeShare(): Float {
            if (edgeRest.isEmpty()) return 0f
            var bad = 0
            for (i in edgeRest.indices) {
                val uo = edgeA[i]; val vo = edgeB[i]
                val dx = outPos[uo] - outPos[vo]; val dy = outPos[uo + 1] - outPos[vo + 1]; val dz = outPos[uo + 2] - outPos[vo + 2]
                val ratio = sqrt(dx * dx + dy * dy + dz * dz) / edgeRest[i]
                if (ratio > 1.6f || ratio < 0.5f) bad++
            }
            return bad.toFloat() / edgeRest.size
        }

        /**
         * Emergency scale in `[EMERGENCY_FLOOR, 1f]` needed so this batch's sampled edges stay inside `[0.5x, 1.6x]`.
         * Used only by [RigDrive] to compute ONE shared factor across the whole subject (IW-58).
         */
        fun neededEmergencyScale(): Float {
            if (edgeRest.isEmpty() || badEdgeShare() <= 0.005f) return 1f
            var need = 1f
            for (i in edgeRest.indices) {
                val uo = edgeA[i]; val vo = edgeB[i]
                val r = edgeRest[i]
                val dx = outPos[uo] - outPos[vo]; val dy = outPos[uo + 1] - outPos[vo + 1]; val dz = outPos[uo + 2] - outPos[vo + 2]
                val ratio = sqrt(dx * dx + dy * dy + dz * dz) / r
                if (ratio > 1.6f) {
                    val s = 0.6f / (ratio - 1f).coerceAtLeast(1e-4f)
                    if (s < need) need = s
                } else if (ratio < 0.5f) {
                    val s = 0.5f / (1f - ratio).coerceAtLeast(1e-4f)
                    if (s < need) need = s
                }
            }
            return need.coerceIn(EMERGENCY_FLOOR, 1f)
        }

        /** Applies the single whole-subject emergency scale equally to every vertex of this batch. */
        fun applyEmergencyScale(scale: Float) {
            if (scale >= 0.999f) return
            var i = 0
            while (i < outPos.size) {
                outPos[i] = restDesignPos[i] + (outPos[i] - restDesignPos[i]) * scale
                i++
            }
        }

        fun deform(boneDq: FloatArray) {
            val n = vertexCount
            if (n >= SkinWorkers.PARALLEL_MIN_VERTS) {
                SkinWorkers.run(n) { start, end -> deformRange(boneDq, start, end) }
            } else {
                deformRange(boneDq, 0, n)
            }
        }

        private fun deformRange(boneDq: FloatArray, start: Int, end: Int) {
            var p = start * 3
            var wOff = start * 4
            val endP = end * 3
            while (p < endP) {
                val x = basePos[p]; val y = basePos[p + 1]; val z = basePos[p + 2]
                val w0 = weights[wOff]
                val w1 = weights[wOff + 1]
                // Single-bone rigid fast path (no loop, antipodality check, or sqrt normalization) — bit-identical (IW-76 4).
                if (w1 <= 0f && weights[wOff + 2] <= 0f && weights[wOff + 3] <= 0f) {
                    if (w0 <= 0f) {
                        outPos[p] = x; outPos[p + 1] = y; outPos[p + 2] = z
                    } else {
                        val o = joints[wOff] * 8
                        val rw = boneDq[o]; val rx = boneDq[o + 1]; val ry = boneDq[o + 2]; val rz = boneDq[o + 3]
                        val dw = boneDq[o + 4]; val dx = boneDq[o + 5]; val dy = boneDq[o + 6]; val dz = boneDq[o + 7]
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
                    continue
                }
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

    /** Lightweight daemon pool splitting large DQS skinning passes across disjoint vertex ranges (IW-76 4). */
    private object SkinWorkers {
        const val PARALLEL_MIN_VERTS = 4096
        private val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
        private val pool = java.util.concurrent.Executors.newFixedThreadPool(workers) { r ->
            Thread(r, "inkweaver-skin").apply { isDaemon = true }
        }

        fun run(vertexCount: Int, task: (start: Int, end: Int) -> Unit) {
            val slices = workers + 1
            val step = (vertexCount + slices - 1) / slices
            val latch = java.util.concurrent.CountDownLatch(workers)
            for (s in 1 until slices) {
                val from = s * step
                val to = minOf(vertexCount, from + step)
                if (from >= to) { latch.countDown(); continue }
                pool.execute {
                    try { task(from, to) } finally { latch.countDown() }
                }
            }
            // Also when this thread's share fails, nobody may go on writing the vertices after this returns.
            try { task(0, minOf(vertexCount, step)) } finally { latch.await() }
        }
    }

    private class LegChain(
        val boneIndices: IntArray,
        val midBoneSplit: Int,
        val parentSpineIdx: Int,
        val hipX: Float, val hipY: Float, val hipZ: Float,
        val midX: Float, val midY: Float, val midZ: Float,
        val ankleX: Float, val ankleY: Float, val ankleZ: Float,
        val sideSign: Int,
        val row: Int,
        val rowCount: Int,
        /** Unit rest knee pole vector perpendicular to hip->ankle in canonical `+x`-front space (IW-56). */
        val poleX: Float, val poleY: Float, val poleZ: Float,
        val strideLen: Float,
        val stepLift: Float,
        val maxClearStride: Float = Float.MAX_VALUE,
    ) {
        val hasIK = boneIndices.size >= 2
        val len1 = dist3(hipX, hipY, hipZ, midX, midY, midZ).coerceAtLeast(1e-3f)
        val len2 = dist3(midX, midY, midZ, ankleX, ankleY, ankleZ).coerceAtLeast(1e-3f)
        var lastBendX = poleX
        var lastBendY = poleY
        var lastBendZ = poleZ
    }

    private class MotionChain(
        val role: Role,
        val parentSpineIdx: Int,
        val boneIndices: IntArray,
        val sideSign: Int,
        val phaseOffset: Float,
        val nodes: FloatArray,
        val fan: Fan? = null,
        val fanSide: Float = 1f,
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
    private val legMinDScratch = FloatArray(maxOf(1, legChains.size))
    private val chainMinDScratch = FloatArray(maxOf(1, motionChains.size))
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

    fun bindSmooth(positions: FloatArray, blendRadius: Float = DEFAULT_BLEND_RADIUS, indices: IntArray? = null): SkinBinding {
        val vc = positions.size / 3
        val canon = positions.copyOf()
        frame.toCanonInPlace(canon)
        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        for (v in 0 until vc) {
            computeWeightsInto(canon[v * 3], canon[v * 3 + 1], canon[v * 3 + 2], blendRadius, joints, weights, v * 4)
        }
        if (indices != null) smoothWeights(joints, weights, indices)
        return SkinBinding(canon, joints, weights, vc, restDesignPos = positions.copyOf(), edgeIndices = indices).also {
            it.bend = bend?.bind(canon)
            it.form = form?.bind(canon)
        }
    }

    /**
     * [SMOOTHINGS] passes of the usual skin weight smoothing: in each, every vertex takes half of its own weights and
     * half of the mean of its neighbours on the mesh, so two vertices of one triangle never follow very different bones.
     * A pass reads only the one before it, so its vertices are shared out among the processor's cores.
     */
    internal fun smoothWeights(
        joints: IntArray, weights: FloatArray, indices: IntArray, boneCount: Int = bones.size, fixed: BooleanArray? = null,
    ) {
        val vc = joints.size / 4
        val degree = IntArray(vc)
        for (i in indices) degree[i] += 2
        // The neighbours of vertex v are `near[first[v]]` up to `near[first[v + 1]]`, in the order of the triangles.
        val first = IntArray(vc + 1)
        for (v in 0 until vc) first[v + 1] = first[v] + degree[v]
        val at = first.copyOf()
        val near = IntArray(first[vc])
        for (t in indices.indices step 3) for (e in 0 until 3) {
            val u = indices[t + e]; val v = indices[t + (e + 1) % 3]
            near[at[v]++] = u
            near[at[u]++] = v
        }
        var fromJ = joints.copyOf()
        var fromW = weights.copyOf()
        var toJ = joints.copyOf()
        var toW = weights.copyOf()
        val shares = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        repeat(SMOOTHINGS) {
            val readJ = fromJ; val readW = fromW; val writeJ = toJ; val writeW = toW
            IntStream.range(0, shares).parallel().forEach { n ->
                smoothShare(vc * n / shares, vc * (n + 1) / shares, first, near, readJ, readW, writeJ, writeW, boneCount, fixed)
            }
            fromJ = writeJ; toJ = readJ
            fromW = writeW; toW = readW
        }
        fromJ.copyInto(joints)
        fromW.copyInto(weights)
    }

    /** One pass of [smoothWeights] over the vertices from [start] up to [end]. */
    private fun smoothShare(
        start: Int, end: Int, first: IntArray, near: IntArray,
        fromJ: IntArray, fromW: FloatArray, toJ: IntArray, toW: FloatArray, boneCount: Int, fixed: BooleanArray?,
    ) {
        val acc = FloatArray(boneCount)
        // The bones with a weight at this vertex, so that the others are not looked through.
        val met = IntArray(boneCount)
        for (v in start until end) {
            val o = v * 4
            val from = first[v]; val to = first[v + 1]
            if (from == to || fixed?.get(v) == true) {
                for (k in 0 until 4) { toJ[o + k] = fromJ[o + k]; toW[o + k] = fromW[o + k] }
                continue
            }
            // Half of the own weights, then a share of each neighbour's; `degree` counts every neighbour once here.
            val share = 0.5f / (to - from)
            var count = 0
            for (m in from - 1 until to) {
                val u = if (m < from) o else near[m] * 4
                val part = if (m < from) 0.5f else share
                for (k in 0 until 4) {
                    val w = part * fromW[u + k]
                    if (w <= 0f) continue
                    val b = fromJ[u + k]
                    if (acc[b] == 0f) met[count++] = b
                    acc[b] += w
                }
            }
            for (k in 0 until 4) {
                var best = 0
                for (m in 0 until count) {
                    val b = met[m]
                    if (acc[b] > acc[best] || (acc[b] == acc[best] && b < best)) best = b
                }
                toJ[o + k] = best; toW[o + k] = acc[best]
                acc[best] = 0f
            }
            // As in [computeWeightsInto]: only what a bone has over the fifth, so that neighbours never jump apart.
            var fifth = 0f
            for (m in 0 until count) { fifth = maxOf(fifth, acc[met[m]]); acc[met[m]] = 0f }
            if (toW[o] - fifth < 1e-5f) fifth = 0f
            var sum = 0f
            for (k in 0 until 4) {
                toW[o + k] = maxOf(toW[o + k] - fifth, 0f)
                sum += toW[o + k]
            }
            for (k in 0 until 4) toW[o + k] /= sum
        }
    }

    /**
     * Binds every connected detail component rigidly to the nearest point on the body skin ([skinBind]),
     * copying that skin vertex's exact `(joints, weights)` plus `BodyBend` and `BodyForm` bindings so teeth,
     * eyes, whiskers, curls, and feathers never float off or deform separately from their root (IW-58).
     */
    fun bindDetailsByComponent(
        positions: FloatArray,
        indices: IntArray,
        blendRadius: Float = DEFAULT_BLEND_RADIUS,
        skinBind: SkinBinding? = null,
    ): SkinBinding {
        val vc = positions.size / 3
        val canon = positions.copyOf()
        frame.toCanonInPlace(canon)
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
        val members = HashMap<Int, ArrayList<Int>>()
        for (v in 0 until vc) members.getOrPut(find(v)) { ArrayList() }.add(v)

        val joints = IntArray(vc * 4)
        val weights = FloatArray(vc * 4)
        val binding = SkinBinding(canon, joints, weights, vc, restDesignPos = positions.copyOf(), edgeIndices = indices)
        val ownBend = bend?.bind(canon)
        val ownForm = form?.bind(canon)
        val anchors = ArrayList<DetailAnchor>(members.size)

        val hasSkin = skinBind != null && skinBind.vertexCount > 0
        val skinStride = if (hasSkin) maxOf(1, skinBind!!.vertexCount / 4000) else 1
        val pieceOf = IntArray(vc)
        val span = if (hasSkin) diagonal(skinBind!!.basePos, IntArray(skinBind.vertexCount) { it }) else 0f
        for (verts in members.values) {
            // A long stripe, ridge or ribbon lying on the body bends with it, point by point; carried as one piece from
            // one place it would stand off in the air as soon as the body moves (IW-70).
            val along = if (hasSkin && diagonal(canon, verts.toIntArray()) > LONG_PIECE * span) {
                nearestOnSkin(canon, verts, skinBind!!, skinStride, maxOf(LYING_NEAR, LYING_SHARE * span))
            } else null
            if (along != null) {
                val sb = skinBind!!
                for ((n, dv) in verts.withIndex()) {
                    val sv = along[n]
                    for (k in 0 until 4) { joints[dv * 4 + k] = sb.joints[sv * 4 + k]; weights[dv * 4 + k] = sb.weights[sv * 4 + k] }
                    val sBend = sb.bend
                    if (ownBend != null && sBend != null) {
                        ownBend.head[dv] = sBend.head[sv]
                        for (k in sBend.level.indices) ownBend.level[k][dv] = sBend.level[k][sv]
                        val pieces = sBend.share.size / sb.vertexCount
                        if (pieces > 0) System.arraycopy(sBend.share, sv * pieces, ownBend.share, dv * pieces, pieces)
                    }
                    val sForm = sb.form
                    if (ownForm != null && sForm != null) {
                        ownForm.segment[dv] = sForm.segment[sv]
                        ownForm.along[dv] = sForm.along[sv]
                    }
                    val dx = canon[dv * 3] - sb.basePos[sv * 3]
                    val dy = canon[dv * 3 + 1] - sb.basePos[sv * 3 + 1]
                    val dz = canon[dv * 3 + 2] - sb.basePos[sv * 3 + 2]
                    pieceOf[dv] = anchors.size
                    anchors += DetailAnchor(dv, sv, sqrt(dx * dx + dy * dy + dz * dz))
                }
            } else if (hasSkin) {
                val sb = skinBind!!
                // For every connected piece (including large fans/feathers), anchor at the vertex closest to the skin.
                val vStep = maxOf(1, verts.size / 120)
                var bestDv = verts[0]
                var bestSv = 0
                var bestD2 = Float.MAX_VALUE
                var vi = 0
                while (vi < verts.size) {
                    val dv = verts[vi]
                    val dx0 = canon[dv * 3]; val dy0 = canon[dv * 3 + 1]; val dz0 = canon[dv * 3 + 2]
                    var sv = 0
                    while (sv < sb.vertexCount) {
                        val dx = dx0 - sb.basePos[sv * 3]
                        val dy = dy0 - sb.basePos[sv * 3 + 1]
                        val dz = dz0 - sb.basePos[sv * 3 + 2]
                        val d2 = dx * dx + dy * dy + dz * dz
                        if (d2 < bestD2) { bestD2 = d2; bestDv = dv; bestSv = sv }
                        sv += skinStride
                    }
                    vi += vStep
                }
                val so = bestSv * 4
                // What reaches far along a body that bends as a whole goes with the place each of its points is at.
                val far = hasSkin && (bend?.winding ?: 0f) > 0f && diagonal(canon, verts.toIntArray()) > FAR_PIECE * span
                for (dv in verts) {
                    val o = dv * 4
                    for (k in 0 until 4) {
                        joints[o + k] = sb.joints[so + k]
                        weights[o + k] = sb.weights[so + k]
                    }
                    val sBend = sb.bend
                    if (ownBend != null && sBend != null) {
                        ownBend.head[dv] = sBend.head[bestSv]
                        for (k in sBend.level.indices) ownBend.level[k][dv] = sBend.level[k][bestSv]
                        val pieces = if (sb.vertexCount > 0) sBend.share.size / sb.vertexCount else 0
                        if (pieces > 0 && !far) {
                            System.arraycopy(sBend.share, bestSv * pieces, ownBend.share, dv * pieces, pieces)
                        }
                    }
                    val sForm = sb.form
                    if (ownForm != null && sForm != null) {
                        ownForm.segment[dv] = sForm.segment[bestSv]
                        ownForm.along[dv] = sForm.along[bestSv]
                    }
                }
                for (dv in verts) pieceOf[dv] = anchors.size
                anchors += DetailAnchor(bestDv, bestSv, sqrt(bestD2))
            } else {
                var sx = 0f; var sy = 0f; var sz = 0f
                for (dv in verts) { sx += canon[dv * 3]; sy += canon[dv * 3 + 1]; sz += canon[dv * 3 + 2] }
                val j = IntArray(4); val w = FloatArray(4)
                computeWeightsInto(sx / verts.size, sy / verts.size, sz / verts.size, blendRadius, j, w, 0)
                for (dv in verts) {
                    val o = dv * 4
                    for (k in 0 until 4) { joints[o + k] = j[k]; weights[o + k] = w[k] }
                }
            }
        }
        binding.bend = ownBend
        binding.form = ownForm
        binding.detailAnchors = anchors
        if (hasSkin) { binding.skin = skinBind; binding.pieceOf = pieceOf }
        return binding
    }

    private fun diagonal(points: FloatArray, verts: IntArray): Float {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var z0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE; var z1 = -Float.MAX_VALUE
        for (v in verts) {
            x0 = minOf(x0, points[v * 3]); x1 = maxOf(x1, points[v * 3])
            y0 = minOf(y0, points[v * 3 + 1]); y1 = maxOf(y1, points[v * 3 + 1])
            z0 = minOf(z0, points[v * 3 + 2]); z1 = maxOf(z1, points[v * 3 + 2])
        }
        if (x1 < x0) return 0f
        return sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0))
    }

    /** The nearest skin vertex of each of [verts], or null when any of them stands farther off than [most]. */
    private fun nearestOnSkin(canon: FloatArray, verts: List<Int>, skin: SkinBinding, stride: Int, most: Float): IntArray? {
        val out = IntArray(verts.size)
        for ((n, v) in verts.withIndex()) {
            var best = most * most
            var found = -1
            var s = 0
            while (s < skin.vertexCount) {
                val dx = canon[v * 3] - skin.basePos[s * 3]
                val dy = canon[v * 3 + 1] - skin.basePos[s * 3 + 1]
                val dz = canon[v * 3 + 2] - skin.basePos[s * 3 + 2]
                val d = dx * dx + dy * dy + dz * dz
                if (d <= best) { best = d; found = s }
                s += stride
            }
            if (found < 0) return null
            out[n] = found
        }
        return out
    }

    private fun computeWeightsInto(px: Float, py: Float, pz: Float, blendRadius: Float, outJ: IntArray, outW: FloatArray, outOff: Int) {
        val defaultBone = bodyBoneIndices.firstOrNull() ?: 0
        // Track closest distance per leg chain so neighboring legs on multi-legged bodies don't tug each other's shins (IW-58).
        var bestLegD = Float.MAX_VALUE
        if (legChains.isNotEmpty()) {
            legMinDScratch.fill(Float.MAX_VALUE)
            for (b in bones) {
                if (b.role != Role.STEP || b.legId < 0) continue
                val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz)
                if (d < legMinDScratch[b.legId]) legMinDScratch[b.legId] = d
                if (d < bestLegD) bestLegD = d
            }
        }
        // Track closest distance per WAVE/SWAY strand chain so neighboring hanging tentacles move as whole independent chains (IW-81).
        var bestChainD = Float.MAX_VALUE
        if (motionChains.size >= 2) {
            chainMinDScratch.fill(Float.MAX_VALUE)
            for (b in bones) {
                if ((b.role != Role.WAVE && b.role != Role.SWAY) || b.chainId < 0) continue
                val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz)
                if (d < chainMinDScratch[b.chainId]) chainMinDScratch[b.chainId] = d
                if (d < bestChainD) bestChainD = d
            }
        }
        for (bi in bones.indices) {
            val b = bones[bi]
            var sideW = 1f
            if (b.sideSign != 0) {
                // Wide C1 midline fade keeps weight gradients gentle across the belly (IW-58).
                val t = ((pz * b.sideSign + 0.08f) / 0.28f).coerceIn(0f, 1f)
                sideW = t * t * (3f - 2f * t)
                if (sideW <= 1e-5f) {
                    scoreScratch[bi] = 0f
                    continue
                }
            }
            val d = pointToSegmentDist(px, py, pz, b.ax, b.ay, b.az, b.bx, b.by, b.bz)
            val surfD = if (b.role == Role.BODY) (d - b.radius * 0.65f).coerceAtLeast(0f) else (d - b.radius * 0.50f).coerceAtLeast(0f)
            val sig = if (b.role == Role.BODY) maxOf(blendRadius, b.radius * 0.55f) else blendRadius
            // Smooth Gaussian falloff across all bones (zero hard weight cliffs at joints).
            var w = exp(-surfD * surfD / (2f * sig * sig)) * sideW
            when (b.role) {
                Role.BODY -> w *= 1.35f
                Role.STEP -> {
                    if (b.legId >= 0 && bestLegD < Float.MAX_VALUE) {
                        val dd = (legMinDScratch[b.legId] - bestLegD).coerceAtLeast(0f)
                        w *= exp(-dd * dd / (2f * 0.22f * 0.22f))
                    }
                    // Axial coordinate along this bone; fade child segments smoothly behind their start joint
                    // so lower legs never pull chest/belly skin with a long lever arm (works upright or sprawling, IW-58).
                    val abx = b.bx - b.ax; val aby = b.by - b.ay; val abz = b.bz - b.az
                    val abLen = b.len
                    val along = ((px - b.ax) * abx + (py - b.ay) * aby + (pz - b.az) * abz) / abLen
                    if (b.segIndex >= 1 && along < 0.04f) {
                        val t = ((along + 0.12f) / 0.16f).coerceIn(0f, 1f)
                        w *= t * t * (3f - 2f * t)
                    } else if (b.segIndex == 0 && along < -0.02f) {
                        val t = ((along + 0.22f) / 0.20f).coerceIn(0f, 1f)
                        w *= t * t * (3f - 2f * t)
                    }
                }
                Role.WAG, Role.WAVE -> {
                    if (b.role == Role.WAVE && b.chainId >= 0 && bestChainD < Float.MAX_VALUE) {
                        val dd = (chainMinDScratch[b.chainId] - bestChainD).coerceAtLeast(0f)
                        w *= exp(-dd * dd / (2f * 0.16f * 0.16f))
                    }
                    val root = bones[b.parent.coerceAtLeast(0)]
                    if (b.segIndex == 0 && dist3(px, py, pz, b.ax, b.ay, b.az) > b.len * 1.4f && root.role == Role.BODY) w *= 0.2f
                }
                Role.SWAY -> {
                    if (b.chainId >= 0 && bestChainD < Float.MAX_VALUE) {
                        val dd = (chainMinDScratch[b.chainId] - bestChainD).coerceAtLeast(0f)
                        w *= exp(-dd * dd / (2f * 0.16f * 0.16f))
                    }
                }
                Role.FLAP -> Unit
            }
            scoreScratch[bi] = w
        }
        var fifthW = 0f
        for (k in 0 until 4) { topIdxScratch[k] = 0; topWScratch[k] = -1f }
        for (bi in bones.indices) {
            val s = scoreScratch[bi]
            if (s > topWScratch[3]) {
                if (topWScratch[3] > fifthW) fifthW = topWScratch[3]
                var pos = 3
                while (pos > 0 && s > topWScratch[pos - 1]) {
                    topWScratch[pos] = topWScratch[pos - 1]; topIdxScratch[pos] = topIdxScratch[pos - 1]
                    pos--
                }
                topWScratch[pos] = s; topIdxScratch[pos] = bi
            } else if (s > fifthW) {
                fifthW = s
            }
        }
            // Five alike: there is nothing to take away from them.
            if (topWScratch[0] - fifthW < 1e-5f) fifthW = 0f
            var sum = 0f
            for (k in 0 until 4) {
                // Less what the fifth bone has: a bone comes into the four, or leaves them, with no weight at all.
                topWScratch[k] = if (topWScratch[k] - fifthW < 1e-5f) 0f else topWScratch[k] - fifthW
                sum += topWScratch[k]
            }
        if (sum <= 1e-6f) {
            outJ[outOff] = defaultBone; outW[outOff] = 1f
            for (k in 1 until 4) { outJ[outOff + k] = defaultBone; outW[outOff + k] = 0f }
        } else {
            for (k in 0 until 4) { outJ[outOff + k] = topIdxScratch[k]; outW[outOff + k] = topWScratch[k] / sum }
        }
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
        travel: Float = 0f,
    ): FloatArray {
        val leg = legChains[legIndex]
        val p = ((phase % 1f) + 1f) % 1f
        val lp = (p + LifePlayer.legPhaseForOrder(motion.order, leg.row, leg.rowCount, leg.sideSign)) % 1f
        val safeDuty = duty.coerceIn(0.25f, 0.85f)
        val isStance = lp < safeDuty
        val dFoot: Float
        val footLiftY: Float
        val groundYOff = if (motion.carry == MotionCarry.GROUND) -bodyLiftY else 0f
        if (isStance) {
            val u = lp / safeDuty
            dFoot = (0.5f - u) * stride
            // Carrying foot stays pinned on the ground in world space while the body rises by bodyLiftY.
            footLiftY = groundYOff
        } else {
            val u = (lp - safeDuty) / (1f - safeDuty)
            val s = u * u * (3f - 2f * u)
            dFoot = (-0.5f + s) * stride
            // Start and end swing from groundYOff so stance<->swing transitions never teleport (IW-58).
            footLiftY = groundYOff + lift * sin(PI.toFloat() * u)
        }
        val travelRad = motion.headingDeg * (PI.toFloat() / 180f) + travel
        val tx = cos(travelRad)
        val tz = sin(travelRad)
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
        /** Smooth 0..1 envelope for wing flapping so takeoff/landing never jumps (IW-56). */
        flapWeight: Float = if (allowFlap) 1f else 0f,
        /** The way the body goes against its nose, so that the feet step that way (IW-66). */
        travel: Float = 0f,
        /** How far the loose parts still trail behind a turn and behind a rise, in radians (IW-68). */
        swingSide: Float = 0f,
        swingUp: Float = 0f,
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
            val legHeight = (leg.hipY - leg.ankleY).coerceAtLeast(0.18f)
            val maxLegStride = minOf(stride, legHeight * 0.24f, leg.maxClearStride) * gait
            val maxLegLift = minOf(effLift, legHeight * 0.11f)
            footTargetAt(legIdx, p, motion, duty, maxLegStride, maxLegLift, footScratch, bodyLiftY = bodyLiftY, travel = travel)
            if (tuck > 0f || splay > 0f) {
                val reach = leg.len1 + leg.len2
                footScratch[0] -= tuck * reach * 0.08f
                footScratch[1] += tuck * reach * 0.14f
                footScratch[2] += leg.sideSign * splay * reach * 0.18f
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
                val dx = fx - hx; val dy = fy - hy; val dz = fz - hz
                val sumR = leg.len1 + leg.len2
                val maxR = sumR * 0.975f
                val softR = sumR * 0.86f
                val minR = maxOf(abs(leg.len1 - leg.len2) + 0.02f, sumR * 0.25f)
                val far = sqrt(dx * dx + dy * dy + dz * dz)
                val vhx = if (far > 1e-5f) dx / far else 0f
                val vhy = if (far > 1e-5f) dy / far else -1f
                val vhz = if (far > 1e-5f) dz / far else 0f
                // C1 soft extension limit prevents infinite knee velocity as cosA -> 1.0 (IW-58).
                val d = when {
                    far <= minR -> minR
                    far > softR -> softR + (maxR - softR) * (1f - exp(-(far - softR) / (maxR - softR).coerceAtLeast(1e-3f)))
                    else -> far
                }
                val cosA = ((leg.len1 * leg.len1 + d * d - leg.len2 * leg.len2) / (2f * leg.len1 * d)).coerceIn(-1f, 1f)
                val sinA = sqrt((1f - cosA * cosA).coerceAtLeast(0f))
                // Continuous 3D rest pole-vector bend plane: zero knee flips when foot passes under hip (IW-56).
                val dot = leg.poleX * vhx + leg.poleY * vhy + leg.poleZ * vhz
                var bx = leg.poleX - dot * vhx
                var by = leg.poleY - dot * vhy
                var bz = leg.poleZ - dot * vhz
                var bl = sqrt(bx * bx + by * by + bz * bz)
                if (bl < 1e-3f) {
                    val ldot = leg.lastBendX * vhx + leg.lastBendY * vhy + leg.lastBendZ * vhz
                    bx = leg.lastBendX - ldot * vhx
                    by = leg.lastBendY - ldot * vhy
                    bz = leg.lastBendZ - ldot * vhz
                    bl = sqrt(bx * bx + by * by + bz * bz)
                }
                if (bl > 1e-5f) {
                    bx /= bl; by /= bl; bz /= bl
                    leg.lastBendX = bx; leg.lastBendY = by; leg.lastBendZ = bz
                } else {
                    bx = leg.lastBendX; by = leg.lastBendY; bz = leg.lastBendZ
                }
                val along = leg.len1 * cosA
                val out = leg.len1 * sinA
                val kx = hx + vhx * along + bx * out
                val ky = hy + vhy * along + by * out
                val kz = hz + vhz * along + bz * out

                // Map entire upper chain rigidly by (hip->mid)->(H->K) and lower chain by (mid->ankle)->(K->F),
                // so 2-, 3-, and 4-segment legs keep exact rest lengths and joint angles without tearing (IW-56).
                val split = leg.midBoneSplit
                for (s in 0 until split) {
                    writeSegmentMat3D(leg.boneIndices[s], leg.hipX, leg.hipY, leg.hipZ, leg.midX, leg.midY, leg.midZ, hx, hy, hz, kx, ky, kz)
                }
                for (s in split until leg.boneIndices.size) {
                    writeSegmentMat3D(leg.boneIndices[s], leg.midX, leg.midY, leg.midZ, leg.ankleX, leg.ankleY, leg.ankleZ, kx, ky, kz, fx, fy, fz)
                }
            } else {
                val bi = leg.boneIndices[0]
                val b = bones[bi]
                writeSegmentMat3D(bi, b.ax, b.ay, b.az, b.bx, b.by, b.bz, hx, hy, hz, fx, fy, fz)
            }
        }

        poseAppendages(p, motion, allowFlap, flapWeight, gait, open, swingSide, swingUp)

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

    /** Poses the same moving parts on either the ordinary spine or the walker's posed body. */
    internal fun poseAppendages(
        p: Float, motion: MotionParams, allowFlap: Boolean, flapWeight: Float,
        gait: Float, open: Float, swingSide: Float, swingUp: Float,
        walker: dev.inkweaver.app.touch.Walker? = null,
        /** A gesture's wide opening of the wings, 0 to 1. */
        wide: Float = 0f,
    ) {
        // Non-leg chains (wings, fins, tentacles, tails, plumes, ribbons): follow parent spine bone cleanly.
        val tau = 2f * PI.toFloat()
        val waveGain = 0.7f + 0.6f * motion.wave
        val waveFreq = motion.waveLen.coerceIn(0.4f, 3.0f)
        var walkBone = walker?.spec?.firstChainBone ?: 0
        for ((chainIndex, mc) in motionChains.withIndex()) {
            if (walker == null) {
                System.arraycopy(boneMats, mc.parentSpineIdx * 12, prevMat, 0, 12)
            } else {
                val parent = walker.spec.chains[chainIndex].parent * 12
                for (r in 0 until 3) {
                    walker.bones.copyInto(prevMat, r * 4, parent + r * 3, parent + r * 3 + 3)
                    prevMat[r * 4 + 3] = walker.bones[parent + 9 + r]
                }
            }
            val wagLength = if (mc.role == Role.WAG) mc.boneIndices.sumOf { bones[it].len.toDouble() }.toFloat() else 1f
            for ((seg, bi) in mc.boneIndices.withIndex()) {
                val b = bones[bi]
                val rx: Float; val ry: Float; val rz: Float
                when (mc.role) {
                    Role.FLAP -> {
                        val fw = if (allowFlap) flapWeight.coerceIn(0f, 1f) else 0f
                        if (fw <= 1e-4f) {
                            rx = 0f; ry = 0f; rz = 0f
                        } else {
                            val side = if (mc.sideSign != 0) mc.sideSign.toFloat() else 1f
                            rx = fw * side * (0.21f - seg * 0.03f) * sin(tau * p + mc.phaseOffset - seg * 0.35f)
                            ry = 0f
                            rz = fw * 0.03f * cos(tau * p + mc.phaseOffset)
                        }
                    }
                    Role.WAG -> {
                        rx = 0f
                        // Share one wag across the modeled joints. Extra segments refine the curve instead of amplifying it.
                        val share = b.len / wagLength
                        ry = 0.16f * share * waveGain * sin(tau * p + mc.phaseOffset - seg * 0.55f)
                        rz = 0.03f * share * cos(tau * p * 2f - seg * 0.4f)
                    }
                    Role.SWAY -> {
                        // With its weight off the ground the appendage trades its braced sway for a freer one.
                        val sway = 1f + flapWeight
                        rx = sway * 0.09f * sin(tau * p + mc.phaseOffset - seg * 0.45f)
                        ry = 0.04f * cos(tau * p + mc.phaseOffset)
                        rz = sway * 0.07f * sin(tau * p * 0.5f + mc.phaseOffset - seg * 0.35f)
                    }
                    Role.WAVE -> {
                        rx = 0.10f * waveGain * sin(tau * p + mc.phaseOffset - seg * 0.72f * waveFreq)
                        ry = (0.15f + seg * 0.03f) * waveGain * cos(tau * p + mc.phaseOffset - seg * 0.72f * waveFreq)
                        rz = 0f
                    }
                    else -> { rx = 0f; ry = 0f; rz = 0f }
                }
                // Spread opens/unfurls FLAP wings wide and fans distal segments apart; folded tucks them back in (IW-99c).
                val raise = when {
                    mc.role == Role.FLAP && seg == 0 -> open * 0.06f
                    mc.role == Role.FLAP && seg > 0 -> -open * 0.17f
                    seg == 0 -> open * 0.18f
                    else -> 0f
                }
                val lifted = if (mc.role == Role.FLAP && seg == 0) 0.9f * wide else 0f
                val px = if (mc.sideSign != 0) -mc.sideSign * (raise + lifted) else 0f
                val py = if (mc.role == Role.FLAP && mc.sideSign != 0) mc.sideSign * open * (0.14f + 0.17f * seg) else 0f
                val pz = if (mc.sideSign == 0) sign(b.bx - b.ax) * raise * 0.6f else 0f
                // Each piece trails a little more than the one before it; a side part hangs about x, a middle one about z.
                val trail = 0.6f / mc.boneIndices.size + 0.1f * seg
                val tx = if (mc.sideSign != 0) -mc.sideSign * swingUp * trail else 0f
                val tz = if (mc.sideSign == 0) sign(b.bx - b.ax) * swingUp * trail else 0f
                setPivotEuler(localMat, b.ax, b.ay, b.az, rx * gait + px + tx, ry * gait + py + swingSide * trail, rz * gait + pz + tz, 0f, 0f, 0f)
                mulAffine(prevMat, localMat, outMat)
                if (walker == null) {
                    System.arraycopy(outMat, 0, boneMats, bi * 12, 12)
                } else {
                    val at = walkBone++ * 12
                    for (r in 0 until 3) {
                        outMat.copyInto(walker.bones, at + r * 3, r * 4, r * 4 + 3)
                        walker.bones[at + 9 + r] = outMat[r * 4 + 3]
                    }
                }
                System.arraycopy(outMat, 0, prevMat, 0, 12)
            }
        }

    }

    internal fun fanBone(walker: Skeleton, fan: Fan, side: Float): Int? {
        var first = walker.firstChainBone
        for (chain in motionChains) {
            if (chain.fan === fan && chain.fanSide == side) return first
            first += chain.boneIndices.size
        }
        return null
    }

    /** Returns posed 3D positions `(x, y, z, ...)` of all spine bone joints (length = `(spineCount + 1) * 3`). */
    fun posedSpinePoints(): FloatArray {
        val out = FloatArray((bodyBoneIndices.size + 1) * 3)
        for ((i, bi) in bodyBoneIndices.withIndex()) {
            val b = bones[bi]
            val m = bi * 12
            val cx = transformX(boneMats, m, b.ax, b.ay, b.az)
            val cz = transformZ(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3] = frame.toDesignX(cx, cz)
            out[i * 3 + 1] = transformY(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 2] = frame.toDesignZ(cx, cz)
            if (i == bodyBoneIndices.lastIndex) {
                val o = (i + 1) * 3
                val ex = transformX(boneMats, m, b.bx, b.by, b.bz)
                val ez = transformZ(boneMats, m, b.bx, b.by, b.bz)
                out[o] = frame.toDesignX(ex, ez)
                out[o + 1] = transformY(boneMats, m, b.bx, b.by, b.bz)
                out[o + 2] = frame.toDesignZ(ex, ez)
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
            val cx = transformX(boneMats, m, b.ax, b.ay, b.az)
            val cz = transformZ(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3] = frame.toDesignX(cx, cz)
            out[i * 3 + 1] = transformY(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 2] = frame.toDesignZ(cx, cz)
            if (i == leg.boneIndices.lastIndex) {
                val o = (i + 1) * 3
                val ex = transformX(boneMats, m, b.bx, b.by, b.bz)
                val ez = transformZ(boneMats, m, b.bx, b.by, b.bz)
                out[o] = frame.toDesignX(ex, ez)
                out[o + 1] = transformY(boneMats, m, b.bx, b.by, b.bz)
                out[o + 2] = frame.toDesignZ(ex, ez)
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
            val cx = transformX(boneMats, m, b.ax, b.ay, b.az)
            val cz = transformZ(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3] = frame.toDesignX(cx, cz)
            out[i * 3 + 1] = transformY(boneMats, m, b.ax, b.ay, b.az)
            out[i * 3 + 2] = frame.toDesignZ(cx, cz)
            if (i == mc.boneIndices.lastIndex) {
                val o = (i + 1) * 3
                val ex = transformX(boneMats, m, b.bx, b.by, b.bz)
                val ez = transformZ(boneMats, m, b.bx, b.by, b.bz)
                out[o] = frame.toDesignX(ex, ez)
                out[o + 1] = transformY(boneMats, m, b.bx, b.by, b.bz)
                out[o + 2] = frame.toDesignZ(ex, ez)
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
        /**
         * Passes of [smoothWeights]. One leaves a step where two limbs' weights meet, and a folding limb tears the
         * edges across it; these spread the step over a few rings of vertices.
         */
        /** A waving limb this long beside the body is its spine. */
        private const val OWN_SPINE = 0.6f
        private const val SMOOTHINGS = 32
        /** A piece longer than this share of the body lies on it, if it stays this near all the way. */
        private const val LONG_PIECE = 0.3f
        /** A detail that reaches this share of the body is too long to turn with one place of it when the whole body bends. */
        private const val FAR_PIECE = 0.2f
        private const val LYING_NEAR = 0.14f
        private const val LYING_SHARE = 0.035f
        const val MIN_SPINE_COUNT = 5
        const val MAX_SPINE_COUNT = 7
        const val MAX_LEGS = LegGuard.MAX_LEGS
        private const val MAX_SAMPLED_EDGES = 4096
        const val EMERGENCY_FLOOR = 0.80f

        /**
         * Builds a [PartRig] from [design] using pure geometry, `PartMove`, and [MotionParams].
         * Returns `null` only when the design has no movable parts, zero body wave, and ground-static motion.
         */
        fun create(design: FormDesign, groundY: Float, frontX: Float = 1f, frontAngle: Float = atan2(0f, if (frontX >= 0f) 1f else -1f)): PartRig? {
            // Brows and mane get no bones of their own: their skin goes with the head (IW-200).
            @Suppress("NAME_SHADOWING") val design = dev.inkweaver.app.form.Face.unadorned(design)
            val frame = dev.inkweaver.app.form.BodyFrame(frontAngle)
            val motion = design.effectiveLife().effectiveMotion(design)
            val bones = ArrayList<Bone>()
            val bodyIdx = ArrayList<Int>()
            val designGround = limbGround(design)
            val walking = walkingLegs(design, designGround)
            val roleGround = if (walking.isNotEmpty()) designGround ?: groundY else groundY
            val legLimbs = ArrayList<Pair<Limb, Float>>()
            val motionChains = ArrayList<MotionChain>()

            val anyExplicitLimbMove = design.parts.any { it is Limb && it.move != null }

            fun addBone(role: Role, seg: Int, parent: Int, ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, side: Int, r: Float, hipY: Float = ay, legId: Int = -1, chainId: Int = -1): Int {
                val idx = bones.size
                bones += Bone(idx, role, seg, parent, ax, ay, az, bx, by, bz, side, r, hipY, legId, chainId)
                return idx
            }

            // Pass 1: measure solid body parts in canonical `+x`-front space so width never steals the spine.
            val partInfos = ArrayList<FloatArray>() // (minX,maxX,minY,maxY,minZ,maxZ,cx,cy,cz,vol)
            for (p in design.parts) {
                val mSides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                when (p) {
                    is Limb -> {
                        val n = p.nodes.size / 4
                        if (n < 2) continue
                        val role = resolveRole(p, anyExplicitLimbMove, roleGround)
                        if (role == Role.BODY) {
                            for (ms in mSides) {
                                var lMinX = Float.MAX_VALUE; var lMaxX = -Float.MAX_VALUE
                                var lMinY = Float.MAX_VALUE; var lMaxY = -Float.MAX_VALUE
                                var lMinZ = Float.MAX_VALUE; var lMaxZ = -Float.MAX_VALUE
                                var lVol = 0f; var lcx = 0f; var lcy = 0f; var lcz = 0f
                                for (i in 0 until n - 1) {
                                    val a = i * 4; val b = (i + 1) * 4
                                    val ax = frame.toCanonX(p.nodes[a], p.nodes[a + 2] * ms)
                                    val az = frame.toCanonZ(p.nodes[a], p.nodes[a + 2] * ms)
                                    val bx = frame.toCanonX(p.nodes[b], p.nodes[b + 2] * ms)
                                    val bz = frame.toCanonZ(p.nodes[b], p.nodes[b + 2] * ms)
                                    val mx = (ax + bx) * 0.5f
                                    val my = (p.nodes[a + 1] + p.nodes[b + 1]) * 0.5f
                                    val mz = (az + bz) * 0.5f
                                    val mr = (p.nodes[a + 3] + p.nodes[b + 3]) * 0.5f
                                    val segLen = dist3(ax, p.nodes[a + 1], az, bx, p.nodes[b + 1], bz)
                                    val sv = (PI.toFloat() * mr * mr * segLen.coerceAtLeast(0.05f))
                                    lVol += sv; lcx += mx * sv; lcy += my * sv; lcz += mz * sv
                                    lMinX = minOf(lMinX, minOf(ax, bx) - mr)
                                    lMaxX = maxOf(lMaxX, maxOf(ax, bx) + mr)
                                    lMinY = minOf(lMinY, minOf(p.nodes[a + 1], p.nodes[b + 1]) - mr)
                                    lMaxY = maxOf(lMaxY, maxOf(p.nodes[a + 1], p.nodes[b + 1]) + mr)
                                    lMinZ = minOf(lMinZ, minOf(az, bz) - mr)
                                    lMaxZ = maxOf(lMaxZ, maxOf(az, bz) + mr)
                                }
                                if (lVol > 0f) {
                                    partInfos += floatArrayOf(lMinX, lMaxX, lMinY, lMaxY, lMinZ, lMaxZ, lcx / lVol, lcy / lVol, lcz / lVol, lVol)
                                }
                            }
                        } else if (role == Role.STEP && usableLeg(p.nodes)) {
                            for (ms in mSides) legLimbs += p to ms
                        }
                    }
                    is Ball -> if (!p.cut) for (ms in mSides) {
                        val cx = frame.toCanonX(p.center.x, p.center.z * ms)
                        val cz = frame.toCanonZ(p.center.x, p.center.z * ms)
                        val rx = maxOf(p.radii.x, p.radii.z)
                        val vol = (4f / 3f * PI.toFloat()) * p.radii.x * p.radii.y * p.radii.z
                        partInfos += floatArrayOf(
                            cx - rx, cx + rx,
                            p.center.y - p.radii.y, p.center.y + p.radii.y,
                            cz - rx, cz + rx,
                            cx, p.center.y, cz, vol.coerceAtLeast(1e-4f),
                        )
                    }
                    is Box -> for (ms in mSides) {
                        val cx = frame.toCanonX(p.center.x, p.center.z * ms)
                        val cz = frame.toCanonZ(p.center.x, p.center.z * ms)
                        val hx = maxOf(p.half.x, p.half.z)
                        val vol = 8f * p.half.x * p.half.y * p.half.z
                        partInfos += floatArrayOf(
                            cx - hx, cx + hx,
                            p.center.y - p.half.y, p.center.y + p.half.y,
                            cz - hx, cz + hx,
                            cx, p.center.y, cz, vol.coerceAtLeast(1e-4f),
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
                val idx = addBone(Role.BODY, s, if (s == 0) -1 else bodyIdx.last(), ax, ay, az, bx, by, bz, side = 0, r = maxOf(0.28f, minOf(spanY, spanZ) * 0.45f))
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

            // Pass 2: leg chains (0..40) in canonical `+x`-front space, sorted front-to-back and grouped into rows.
            val cappedLegs = if (walking.isEmpty()) legLimbs.take(MAX_LEGS) else walking.map { it.limb to it.identity.side }
            fun canonHipX(pair: Pair<Limb, Float>) = frame.toCanonX(pair.first.nodes[0], pair.first.nodes[2] * pair.second)
            fun canonHipZ(pair: Pair<Limb, Float>) = frame.toCanonZ(pair.first.nodes[0], pair.first.nodes[2] * pair.second)
            val sortedLegs = cappedLegs.sortedWith(
                compareBy<Pair<Limb, Float>> { canonHipX(it) }.thenByDescending { canonHipZ(it) },
            )
            // Assign row index by grouping legs within 0.16 m along canonical front-back X.
            val rows = IntArray(sortedLegs.size)
            var rowCount = 0
            var lastRowPos = Float.NaN
            for ((i, pair) in sortedLegs.withIndex()) {
                val pos = canonHipX(pair)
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
                val sz = pair.second
                val nn = ll.nodes
                val segCount = nn.size / 4 - 1
                val bIds = IntArray(segCount)
                val hipX = frame.toCanonX(nn[0], nn[2] * sz)
                val hipY = nn[1]
                val hipZ = frame.toCanonZ(nn[0], nn[2] * sz)
                val side = if (hipZ > 0.04f) 1 else if (hipZ < -0.04f) -1 else 0
                val parentSpine = nearestSpineIndex(hipX, hipY, hipZ)
                var parent = parentSpine
                for (i in 0 until segCount) {
                    val b = i * 4
                    val ax = frame.toCanonX(nn[b], nn[b + 2] * sz); val az = frame.toCanonZ(nn[b], nn[b + 2] * sz)
                    val bx = frame.toCanonX(nn[b + 4], nn[b + 6] * sz); val bz = frame.toCanonZ(nn[b + 4], nn[b + 6] * sz)
                    val bi = addBone(Role.STEP, i, parent, ax, nn[b + 1], az, bx, nn[b + 5], bz, side = side, r = maxOf(nn[b + 3], nn[b + 7]), hipY = hipY, legId = idxInList)
                    bIds[i] = bi
                    parent = bi
                }
                val midNode = if (segCount >= 2) (segCount / 2).coerceIn(1, segCount - 1) else 1
                val midIdx = midNode * 4
                val ankleIdx = segCount * 4
                val midX = frame.toCanonX(nn[midIdx], nn[midIdx + 2] * sz)
                val midY = nn[midIdx + 1]
                val midZ = frame.toCanonZ(nn[midIdx], nn[midIdx + 2] * sz)
                val ankleX = frame.toCanonX(nn[ankleIdx], nn[ankleIdx + 2] * sz)
                val ankleY = nn[ankleIdx + 1]
                val ankleZ = frame.toCanonZ(nn[ankleIdx], nn[ankleIdx + 2] * sz)
                val legHeight = (hipY - ankleY).coerceAtLeast(0.18f)
                // Rest knee pole vector perpendicular to hip->ankle in canonical space (zero flips, IW-56).
                val hvx = ankleX - hipX; val hvy = ankleY - hipY; val hvz = ankleZ - hipZ
                val hl2 = (hvx * hvx + hvy * hvy + hvz * hvz).coerceAtLeast(1e-6f)
                val tProj = ((midX - hipX) * hvx + (midY - hipY) * hvy + (midZ - hipZ) * hvz) / hl2
                var px = (midX - hipX) - tProj * hvx
                var py = (midY - hipY) - tProj * hvy
                var pz = (midZ - hipZ) - tProj * hvz
                var pl = sqrt(px * px + py * py + pz * pz)
                if (pl < 1e-3f) {
                    // Default bend plane: forward (+x) for upright legs, up (+y) for horizontal sprawling legs.
                    val upLeg = abs(hvy) >= maxOf(abs(hvx), abs(hvz))
                    val dx0 = if (upLeg) 1f else 0f; val dy0 = if (upLeg) 0f else 1f; val dz0 = 0f
                    val hl = sqrt(hl2)
                    val vhx = hvx / hl; val vhy = hvy / hl; val vhz = hvz / hl
                    val d0 = dx0 * vhx + dy0 * vhy + dz0 * vhz
                    px = dx0 - d0 * vhx; py = dy0 - d0 * vhy; pz = dz0 - d0 * vhz
                    pl = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1e-5f)
                }
                px /= pl; py /= pl; pz /= pl
                // Cap stride by nearest neighboring leg distance (any side) so close legs never tear fused skin (IW-58).
                var minGap = Float.MAX_VALUE
                for ((otherIdx, otherPair) in sortedLegs.withIndex()) {
                    if (otherIdx == idxInList) continue
                    val ohx = canonHipX(otherPair)
                    val ohz = canonHipZ(otherPair)
                    val gap = hypot(ohx - hipX, ohz - hipZ)
                    if (gap < minGap) minGap = gap
                }
                val clearStride = if (minGap < Float.MAX_VALUE) (minGap * 0.34f).coerceAtLeast(0.05f) else Float.MAX_VALUE
                legChains += LegChain(
                    boneIndices = bIds,
                    midBoneSplit = midNode.coerceIn(1, maxOf(1, segCount)),
                    parentSpineIdx = parentSpine,
                    hipX = hipX, hipY = hipY, hipZ = hipZ,
                    midX = midX, midY = midY, midZ = midZ,
                    ankleX = ankleX, ankleY = ankleY, ankleZ = ankleZ,
                    sideSign = side,
                    row = rows[idxInList],
                    rowCount = rowCount,
                    poleX = px, poleY = py, poleZ = pz,
                    strideLen = motion.stride.coerceIn(0.05f, 2.5f),
                    stepLift = (legHeight * 0.28f).coerceIn(0.04f, 0.35f),
                    maxClearStride = clearStride,
                )
            }

            val limbFlapSides = HashSet<Int>()
            // Pass 3: non-leg PartMove chains on Limbs (`FLAP`, `WAG`, `SWAY`, `WAVE`) in canonical space.
            var mCounter = 0
            for (p in design.parts) {
                if (p !is Limb) continue
                val n = p.nodes.size / 4
                if (n < 2) continue
                val role = resolveRole(p, anyExplicitLimbMove, roleGround)
                if (role == Role.BODY || role == Role.STEP) continue
                // What runs most of the body's length is the body: the spine already waves it, and a second chain
                // on it bends it twice until it folds into itself and the outline shows its inside (IW-175).
                val along = (0 until n).map { i ->
                    val x = frame.toCanonX(p.nodes[i * 4], p.nodes[i * 4 + 2]); val z = frame.toCanonZ(p.nodes[i * 4], p.nodes[i * 4 + 2])
                    when (spineAxis) { 0 -> x; 1 -> p.nodes[i * 4 + 1]; else -> z }
                }
                if (role == Role.WAVE && !p.mirror && along.max() - along.min() > OWN_SPINE * major) continue
                val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                for (sz in sides) {
                    val bIds = IntArray(n - 1)
                    val rx0 = frame.toCanonX(p.nodes[0], p.nodes[2] * sz)
                    val rz0 = frame.toCanonZ(p.nodes[0], p.nodes[2] * sz)
                    val tip = p.nodes.size - 4
                    val side = appendageSide(rz0, frame.toCanonZ(p.nodes[tip], p.nodes[tip + 2] * sz))
                    if (role == Role.FLAP) limbFlapSides += side
                    val parentSpine = nearestSpineIndex(rx0, p.nodes[1], rz0)
                    var parent = parentSpine
                    val cId = motionChains.size
                    for (i in 0 until n - 1) {
                        val b = i * 4
                        val ax = frame.toCanonX(p.nodes[b], p.nodes[b + 2] * sz); val az = frame.toCanonZ(p.nodes[b], p.nodes[b + 2] * sz)
                        val bx = frame.toCanonX(p.nodes[b + 4], p.nodes[b + 6] * sz); val bz = frame.toCanonZ(p.nodes[b + 4], p.nodes[b + 6] * sz)
                        val bi = addBone(role, i, parent, ax, p.nodes[b + 1], az, bx, p.nodes[b + 5], bz, side = side, r = maxOf(p.nodes[b + 3], p.nodes[b + 7]), chainId = cId)
                        bIds[i] = bi
                        parent = bi
                    }
                    motionChains += MotionChain(role, parentSpine, bIds, side, phaseOffset = if (role == Role.FLAP) 0f else mCounter * 0.35f, nodes = canonNodes(p.nodes, sz, frame))
                }
                mCounter++
            }

            // Pass 4: movable `Fan` details (`FLAP`, `WAG`, `SWAY`, `WAVE`) in canonical space.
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
                val sides = if (d.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                for (sz in sides) {
                    val ax = frame.toCanonX(d.root.x, d.root.z * sz); val az = frame.toCanonZ(d.root.x, d.root.z * sz)
                    val bx = frame.toCanonX(tx, tz * sz); val bz = frame.toCanonZ(tx, tz * sz)
                    val side = appendageSide(az, bz)
                    if (walking.isEmpty() && role == Role.FLAP && side in limbFlapSides) continue
                    val parentSpine = nearestSpineIndex(ax, d.root.y, az)
                    val bi = addBone(role, 0, parentSpine, ax, d.root.y, az, bx, ty, bz, side = side, r = d.width.coerceAtLeast(0.08f))
                    motionChains += MotionChain(role, parentSpine, intArrayOf(bi), side, phaseOffset = if (role == Role.FLAP) 0f else mCounter * 0.25f, nodes = floatArrayOf(ax, d.root.y, az, d.width, bx, ty, bz, d.width), fan = d, fanSide = sz)
                }
                mCounter++
            }

            // Ink with no face moves as one whole. A made thing keeps the movements of its own parts, and no more.
            val rigid = CreatureLife.rigid(design)
            if (rigid && design.kind == dev.inkweaver.app.form.DesignKind.ABSTRACT) return null
            val needsSpineOnly = motion.wave > 0.05f || motion.carry == MotionCarry.FLOAT
            val alive = CreatureLife.isAlive(design)
            val bend = if (alive && !rigid) BodyBend.createCanonical(design, frame) else null
            val form = if (alive && !rigid) BodyForm.createCanonical(design, frame, groundY, long = (bend?.joints ?: 0) > 0) else null
            if (legChains.isEmpty() && motionChains.isEmpty() && !needsSpineOnly && bend == null && form == null) return null
            val skeleton = if (walking.isEmpty()) null else {
                val hanging = motionChains.map { Skeleton.Appendage(it.nodes, detail = it.fan != null) }
                val context = sculptContext(design, frontAngle)
                Skeleton.of(design, frame, walking.map { legJoints(it, frame, context) }, hanging) {
                    resolveRole(it, anyExplicitLimbMove, roleGround) == Role.BODY
                }
            }
            return PartRig(bones, bodyIdx.toIntArray(), legChains, motionChains, bodyCx, bodyCy, bodyCz, spineAxis, groundY, motion, bend, form, frame, skeleton)
        }

        /** The limbs a walker stands on, known before it is sculpted so that each gets a skin of its own (IW-114). */
        fun walkingLegs(design: FormDesign): List<WalkingLeg> = walkingLegs(design, limbGround(design))

        private fun limbGround(design: FormDesign): Float? = design.parts.filterIsInstance<Limb>()
            .filter { it.nodes.size >= 4 && it.nodes.size % 4 == 0 && it.nodes.all(Float::isFinite) }
            .minOfOrNull { l -> (0 until l.nodes.size / 4).minOf { l.nodes[it * 4 + 1] - l.nodes[it * 4 + 3] } }

        private fun walkingLegs(design: FormDesign, groundY: Float?): List<WalkingLeg> {
            if (groundY == null || design.kind != dev.inkweaver.app.form.DesignKind.CREATURE || !CreatureLife.isAlive(design)) return emptyList()
            if (design.effectiveLife().effectiveMotion(design).carry != MotionCarry.GROUND) return emptyList()
            val explicit = design.parts.any { it is Limb && it.move != null }
            return buildList {
                for ((i, part) in design.parts.withIndex()) {
                    if (part !is Limb || !usableLeg(part.nodes) || resolveRole(part, explicit, groundY) != Role.STEP) continue
                    add(WalkingLeg(LegIdentity(i, 1f), part))
                    if (size == MAX_LEGS) break
                    if (part.mirror) add(WalkingLeg(LegIdentity(i, -1f), part))
                    if (size == MAX_LEGS) break
                }
            }
        }

        /** The joints of one standing leg, shaped by the same rule as its skin. */
        internal fun legJoints(selected: WalkingLeg, frame: dev.inkweaver.app.form.BodyFrame, context: OrganicContext): LegJoints {
            val limb = selected.limb
            val leg = StandingLeg.of(limb, limb.nodes, context, 0f)
            val chain = leg.chain?.takeIf(::usableLeg)
            // One of many legs has no side its knee must bend to: the rig takes the joint where the skin has it.
            return LegJoints(selected.identity, canonNodes(chain ?: limb.nodes, selected.identity.side, frame), leg.bend, chain != null && leg.bend != 0f)
        }

        private fun appendageSide(root: Float, tip: Float): Int =
            when {
                abs(root) > 0.04f -> sign(root).toInt()
                abs(tip) > 0.04f -> sign(tip).toInt()
                else -> 0
            }

        private fun usableLeg(nodes: FloatArray): Boolean {
            if (nodes.size < 8 || nodes.size % 4 != 0 || !nodes.all(Float::isFinite)) return false
            val last = nodes.size - 4
            val span = dist3(nodes[0], nodes[1], nodes[2], nodes[last], nodes[last + 1], nodes[last + 2])
            return span.isFinite() && span >= 2f * dev.inkweaver.app.touch.BodySpec.MIN_SEGMENT
        }

        /** What the sculptor reads from the whole design to shape a leg. */
        internal fun sculptContext(design: FormDesign, frontAngle: Float) = OrganicContext.of(
            design.parts, cos(frontAngle), sin(frontAngle), design.details.filterIsInstance<Eye>(),
            details = design.details, material = design.effectiveLife().effectiveMaterial(design), declaredLegs = design.declaredLegs,
        )

        private fun canonNodes(nodes: FloatArray, side: Float, frame: dev.inkweaver.app.form.BodyFrame) = FloatArray(nodes.size) { i ->
            val n = i - i % 4
            when (i % 4) {
                0 -> frame.toCanonX(nodes[n], nodes[n + 2] * side)
                2 -> frame.toCanonZ(nodes[n], nodes[n + 2] * side)
                else -> nodes[i]
            }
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
