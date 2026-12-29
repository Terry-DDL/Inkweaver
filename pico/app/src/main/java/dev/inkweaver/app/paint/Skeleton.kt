package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Anatomy
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LegIdentity
import dev.inkweaver.app.form.LegShells
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.touch.BodySpec
import dev.inkweaver.app.touch.Walker
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** The joints of one leg in the body's own space, and which way it bends; see [dev.inkweaver.app.form.StandingLeg]. */
internal class LegJoints(val identity: LegIdentity, val nodes: FloatArray, val bend: Float, val shaped: Boolean)

/**
 * The bones of a design that stands on legs and how its skin hangs on them (IW-106), read from its parts alone. Skin
 * follows one bone; only where two joined bones meet does it follow both.
 */
internal class Skeleton private constructor(
    private val shapes: List<Shape>,
    private val trunk: FloatArray,
    private val heads: List<BodySpec.Head>,
    private val legs: List<BodySpec.Leg>,
    private val identities: List<LegIdentity>,
    private val chains: List<BodySpec.Chain>,
    private val trunkPieces: Int,
    /** A lower leg or foot drawn as a part of its own, by the leg it belongs to. */
    private val feetOf: Map<LegIdentity, Int> = emptyMap(),
    private val ground: Float = 0f,
) {
    class Appendage(val nodes: FloatArray, val detail: Boolean)

    val firstChainBone get() = pivotFree.firstChainBone

    /** Up to [SLOTS] bones a vertex. */
    class Weights(val bone: IntArray, val share: FloatArray)

    /**
     * A part of the design as it claims skin: a segment with a radius at each end, stretched by [sx], [sy], [sz] for
     * balls. [owner] is a bone, or [TRUNK] for what lies along the trunk and finds its piece by its place.
     */
    private class Shape(
        val ax: Float, val ay: Float, val az: Float, val bx: Float, val by: Float, val bz: Float,
        val ra: Float, val rb: Float, val sy: Float, val sz: Float, var owner: Int,
        /** A hoof or paw of its own: it goes with its foot even where its skin is a piece apart from the leg's. */
        val paw: Boolean = false,
    ) {
        fun distance(px: Float, py: Float, pz: Float): Float {
            val dx = bx - ax; val dy = by - ay; val dz = bz - az
            val l2 = dx * dx + dy * dy + dz * dz
            val t = if (l2 < 1e-9f) 0f else (((px - ax) * dx + (py - ay) * dy + (pz - az) * dz) / l2).coerceIn(0f, 1f)
            val qx = px - ax - t * dx
            val qy = (py - ay - t * dy) / sy
            val qz = (pz - az - t * dz) / sz
            return (sqrt(qx * qx + qy * qy + qz * qz) - (ra + (rb - ra) * t)) * min(1f, min(sy, sz))
        }
    }

    private val pivotFree = spec(0f, 0f)

    /** The bones for a body that turns about ([pivotX], [pivotZ]) in its own space. */
    fun spec(pivotX: Float, pivotZ: Float, rearSlope: Float = Float.MAX_VALUE, belly: Float = Float.NaN) =
        BodySpec(trunk, heads.firstOrNull()?.center, legs, chains, pivotX, pivotZ, rearSlope, heads, ground, belly)

    /** [BodySpec.rearSlope] of a body whose meshes, in its own space, are [meshes]. */
    fun rearSlope(meshes: List<FloatArray>): Float {
        var floor = 0f
        for (m in meshes) for (i in 1 until m.size step 3) floor = min(floor, m[i])
        var slope = Float.MAX_VALUE
        for (m in meshes) for (i in m.indices step 3) {
            val behind = trunk[0] - m[i]
            if (behind > TRAILS * legLength) slope = min(slope, (m[i + 1] - floor + GIVES * legLength) / behind)
        }
        return slope
    }

    /** [BodySpec.belly] of a body whose meshes hang on its bones as [hung]: the lowest trunk skin between its legs. */
    fun belly(hung: List<Pair<FloatArray, Weights>>): Float {
        val from = legs.minOf { it.hip[0] }
        val to = legs.maxOf { it.hip[0] }
        val half = max(0.3f * (to - from), 0.25f * legLength)
        var low = Float.MAX_VALUE
        for ((mesh, weights) in hung) for (v in 0 until mesh.size / 3) {
            if (abs(mesh[v * 3] - 0.5f * (from + to)) > half || mesh[v * 3 + 1] >= low) continue
            var trunkShare = 0f
            for (k in 0 until SLOTS) if (weights.bone[v * SLOTS + k] < pivotFree.neckBone) trunkShare += weights.share[v * SLOTS + k]
            if (trunkShare > 0.5f) low = mesh[v * 3 + 1]
        }
        return if (low == Float.MAX_VALUE) Float.NaN else low
    }

    /** The radius of the skin that was claimed at the knee of a leg. */
    fun kneeRadius(leg: Int): Float {
        val knee = legs[leg].knee
        val upper = pivotFree.firstLegBone + 3 * leg
        return shapes.filter { it.owner == upper || it.owner == upper + 1 }.maxOf { -it.distance(knee[0], knee[1], knee[2]) }.coerceAtLeast(0.02f)
    }

    /** The bones that are thighs, shins and paws. */
    val legBones get() = pivotFree.firstLegBone until pivotFree.firstChainBone

    /** How long its legs are, in drawn units. */
    val legLength get() = pivotFree.legLength

    private fun joined(a: Int, b: Int): Boolean {
        val spec = pivotFree
        fun parent(bone: Int): Int = when {
            bone < spec.neckBone -> TRUNK
            bone < spec.firstLegBone -> if ((bone - spec.neckBone) % 2 == 0) TRUNK else bone - 1
            bone < spec.firstChainBone -> {
                val k = (bone - spec.firstLegBone) % 3
                if (k == 0) TRUNK else bone - 1
            }
            else -> {
                var first = spec.firstChainBone
                var found = TRUNK
                for (c in chains) {
                    if (bone < first + c.pieces) {
                        found = if (bone == first) (if (c.parent < spec.neckBone) TRUNK else c.parent) else bone - 1
                        break
                    }
                    first += c.pieces
                }
                found
            }
        }
        val x = if (a in 0 until spec.neckBone) TRUNK else a
        val y = if (b in 0 until spec.neckBone) TRUNK else b
        return x != y && ((x != TRUNK && parent(x) == y) || (y != TRUNK && parent(y) == x))
    }

    val legCount: Int get() = legs.size

    fun legIndex(identity: LegIdentity): Int = identities.indexOf(identity).let { if (it >= 0) it else feetOf[identity] ?: -1 }

    /** Whether [identity] is the piece of a leg that carries its hip. */
    fun hasHip(identity: LegIdentity): Boolean = identity in identities

    internal val boneCount get() = pivotFree.boneCount

    /** Keep the head, leg caps and the trunk over the hips on their original bones during smoothing. */
    internal fun fixedSkin(weights: Weights, points: FloatArray, shell: IntArray?, radii: FloatArray): BooleanArray {
        fun near(v: Int, i: Int, radius: Float): Boolean {
            val hip = legs[i].hip
            val x = points[v * 3] - hip[0]
            val y = points[v * 3 + 1] - hip[1]
            val z = points[v * 3 + 2] - hip[2]
            return radius > 0f && x * x + y * y + z * z <= radius * radius
        }
        return BooleanArray(points.size / 3) { v ->
            val offset = v * SLOTS
            val dominant = (offset until offset + SLOTS).maxBy { weights.share[it] }
            val bone = weights.bone[dominant]
            if (bone in pivotFree.neckBone until pivotFree.firstLegBone && (bone - pivotFree.neckBone) % 2 == 1) {
                return@BooleanArray true
            }
            val owner = shell?.get(v) ?: LegShells.ANY
            when {
                owner >= 0 -> near(v, owner, radii[owner])
                owner == LegShells.TRUNK -> radii.indices.any { near(v, it, radii[it] * HELD) }
                else -> false
            }
        }
    }

    /** Makes leg [i] turn about (x, y, z), in the body's own space: the centre of its shell's head. */
    fun turnAbout(i: Int, x: Float, y: Float, z: Float) = legs[i].turnAbout(x, y, z)

    /**
     * The bones of every vertex of a skin, given in the body's own space. [shell] says of each vertex which closed piece
     * of a [LegShells] it is of: a leg's piece hangs on that leg's bones only, the trunk's on no
     * leg's, so neither pulls at the other where they overlap.
     */
    fun bind(canon: FloatArray, shell: IntArray? = null, heads: FloatArray? = null): Weights {
        val count = canon.size / 3
        val bone = IntArray(count * SLOTS)
        val share = FloatArray(count * SLOTS)
        val bones = pivotFree.boneCount
        val owners = bones + 1 // the last one is the trunk
        val near = FloatArray(owners)
        val paw = FloatArray(owners)
        val width = FloatArray(owners)
        val joins = Array(bones) { a -> BooleanArray(bones) { b -> joined(a, b) } }
        fun linked(a: Int, b: Int) = when {
            a == bones -> b < bones && (0 until trunkPieces).any { joins[b][it] }
            b == bones -> (0 until trunkPieces).any { joins[a][it] }
            else -> joins[a][b]
        }
        val partners = Array(owners) { a -> (0 until owners).filter { it != a && linked(a, it) }.toIntArray() }
        for (s in shapes) {
            val o = if (s.owner == TRUNK) bones else s.owner
            width[o] = max(width[o], max(s.ra, s.rb))
        }
        for (v in 0 until count) {
            val x = canon[v * 3]; val y = canon[v * 3 + 1]; val z = canon[v * 3 + 2]
            near.fill(Float.MAX_VALUE)
            paw.fill(Float.MAX_VALUE)
            for (s in shapes) {
                val o = if (s.owner == TRUNK) bones else s.owner
                val d = s.distance(x, y, z)
                if (d < near[o]) near[o] = d
                // Only skin on the paw itself: what is merely nearer to it than to the trunk, as a resting arm, is not taken along.
                if (s.paw && d < ON_PAW * max(s.ra, s.rb) && d < paw[o]) paw[o] = d
            }
            val of = shell?.get(v) ?: LegShells.ANY
            val firstLeg = pivotFree.firstLegBone
            if (of != LegShells.ANY) for (o in 0 until bones) {
                val leg = if (o >= firstLeg && o < firstLeg + 3 * legs.size) (o - firstLeg) / 3 else LegShells.TRUNK
                if (leg != (if (of == NO_LEG) LegShells.TRUNK else of)) near[o] = if (of == LegShells.TRUNK) paw[o] else Float.MAX_VALUE
            }
            if (of >= 0) near[bones] = Float.MAX_VALUE
            var best = bones
            for (o in 0 until owners) if (near[o] < near[best]) best = o
            var other = -1
            var mix = 0f
            for (o in partners[best]) {
                if (near[o] == Float.MAX_VALUE) continue
                val band = BAND * max(0.04f, min(if (width[o] > 0f) width[o] else width[best], if (width[best] > 0f) width[best] else width[o]))
                val m = 0.5f * (1f - (near[o] - near[best]) / band)
                if (m > mix) { mix = m; other = o }
            }
            var slot = 0
            fun add(owner: Int, w: Float) {
                if (owner < bones) {
                    if (slot < SLOTS) { bone[v * SLOTS + slot] = owner; share[v * SLOTS + slot] = w; slot++ }
                    return
                }
                val (piece, next, t) = along(x, y, z)
                if (slot < SLOTS) { bone[v * SLOTS + slot] = piece; share[v * SLOTS + slot] = w * (1f - t); slot++ }
                if (t > 0f && slot < SLOTS) { bone[v * SLOTS + slot] = next; share[v * SLOTS + slot] = w * t; slot++ }
            }
            // Head, neck and trunk hand a vertex on by how near each is, never from one straight to another: the skin
            // bends over the whole neck when the head turns (IW-114).
            val core = intArrayOf(trunkPieces + 1, trunkPieces, bones)
            val wide = NECK * BAND * max(0.04f, width[trunkPieces + 1])
            val least = minOf(near[core[0]], near[core[1]], near[core[2]])
            val neck = FloatArray(3) { i -> if (near[core[i]] == Float.MAX_VALUE) 0f else (1f - (near[core[i]] - least) / wide).coerceAtLeast(0f).let { it * it } }
            val all = neck.sum()
            // One skin stays as it was: only a walker in shells has its neck to itself.
            if (of != LegShells.ANY && best in core && all > 0f) {
                val apart = if (other in core) 0f else mix
                for (i in 0 until 3) if (neck[i] > 0f) add(core[i], neck[i] / all * (1f - apart))
                if (other >= 0 && apart > 0f) add(other, apart)
            } else {
                add(best, 1f - mix)
                if (other >= 0 && mix > 0f) add(other, mix)
            }
            // Keep the round cap of a leg rigid where it turns inside the haunch.
            if (of >= 0 && heads != null && heads[of] > 0f) {
                val hip = legs[of].hip
                val d = hypot(hypot(x - hip[0], y - hip[1]), z - hip[2])
                val hold = (2f - d / heads[of]).coerceIn(0f, 1f)
                if (hold > 0f) {
                    val upper = firstLeg + 3 * of
                    val offset = v * SLOTS
                    val slot = (0 until SLOTS).firstOrNull { bone[offset + it] == upper }
                        ?: (0 until SLOTS).minBy { share[offset + it] }
                    for (k in 0 until SLOTS) share[offset + k] *= 1f - hold
                    bone[offset + slot] = upper
                    share[offset + slot] += hold
                }
            }
            // The haunch goes with the piece of trunk that carries the hip, or it would slide off the head of the leg
            // when the neck or the next piece turns.
            if (of == LegShells.TRUNK && heads != null) {
                var hold = 0f
                var piece = 0
                for ((i, leg) in legs.withIndex()) {
                    if (heads[i] <= 0f) continue
                    val h = leg.hip
                    val d = sqrt((x - h[0]) * (x - h[0]) + (y - h[1]) * (y - h[1]) + (z - h[2]) * (z - h[2]))
                    val w = (1f - (d - HELD * heads[i]) / (EASED * heads[i])).coerceIn(0f, 1f)
                    if (w > hold) { hold = w; piece = leg.trunkPiece }
                }
                if (hold > 0f) {
                    var at = -1
                    for (k in 0 until SLOTS) {
                        if (share[v * SLOTS + k] > 0f && bone[v * SLOTS + k] == piece) at = k
                        share[v * SLOTS + k] *= 1f - hold
                    }
                    if (at < 0) at = (0 until SLOTS).minBy { share[v * SLOTS + it] }
                    bone[v * SLOTS + at] = piece
                    share[v * SLOTS + at] += hold
                }
            }
            var sum = 0f
            for (k in 0 until SLOTS) sum += share[v * SLOTS + k]
            for (k in 0 until SLOTS) share[v * SLOTS + k] /= sum
        }
        return Weights(bone, share)
    }

    /** The trunk piece at a place, the one it blends with near their joint, and how much of that one. */
    private fun along(x: Float, y: Float, z: Float): Triple<Int, Int, Float> {
        var best = 0
        var bestD = Float.MAX_VALUE
        var bestT = 0f
        for (j in 0 until trunkPieces) {
            val o = j * 3
            val dx = trunk[o + 3] - trunk[o]; val dy = trunk[o + 4] - trunk[o + 1]; val dz = trunk[o + 5] - trunk[o + 2]
            val raw = ((x - trunk[o]) * dx + (y - trunk[o + 1]) * dy + (z - trunk[o + 2]) * dz) / (dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
            val t = raw.coerceIn(0f, 1f)
            val d = (x - trunk[o] - t * dx).let { it * it } + (y - trunk[o + 1] - t * dy).let { it * it } + (z - trunk[o + 2] - t * dz).let { it * it }
            if (d < bestD) { bestD = d; best = j; bestT = raw }
        }
        // A piece has its middle to itself; over the last part of each end it is shared with the next.
        return when {
            bestT > 1f - JOINT && best + 1 < trunkPieces -> Triple(best, best + 1, (0.5f * (bestT - 1f + JOINT) / JOINT).coerceIn(0f, 0.5f))
            bestT < JOINT && best > 0 -> Triple(best, best - 1, (0.5f * (JOINT - bestT) / JOINT).coerceIn(0f, 0.5f))
            else -> Triple(best, best, 0f)
        }
    }

    /** Poses [from] by the walker's bones into [out]; nothing goes below [floor]. */
    fun skin(walker: Walker, weights: Weights, from: FloatArray, out: FloatArray, floor: Float) {
        val m = walker.bones
        val count = from.size / 3
        for (v in 0 until count) {
            val x = from[v * 3]; val y = from[v * 3 + 1]; val z = from[v * 3 + 2]
            var rx = 0f; var ry = 0f; var rz = 0f
            for (k in 0 until SLOTS) {
                val w = weights.share[v * SLOTS + k]
                if (w <= 0f) continue
                val o = weights.bone[v * SLOTS + k] * 12
                rx += w * (m[o] * x + m[o + 1] * y + m[o + 2] * z + m[o + 9])
                ry += w * (m[o + 3] * x + m[o + 4] * y + m[o + 5] * z + m[o + 10])
                rz += w * (m[o + 6] * x + m[o + 7] * y + m[o + 8] * z + m[o + 11])
            }
            out[v * 3] = rx; out[v * 3 + 1] = max(ry, min(floor, y)); out[v * 3 + 2] = rz
        }
    }

    companion object {
        const val SLOTS = 4
        /** The shell of a limb that the walker does not walk on: it hangs on no leg. */
        const val NO_LEG = -3
        /** How far off a paw, in its radii, skin of the trunk's shell still belongs to it. */
        private const val ON_PAW = 0.5f
        /** A part of a two-part leg that stands out this share of the leg has the knee in it. */
        private const val ELSEWHERE = 0.2f
        private const val TRUNK = -1
        private const val BAND = 0.9f
        private const val NECK = 2f
        /** In radii of a leg's head: how far about the hip the haunch is rigid, and over how much more it eases off. */
        private const val HELD = 1.6f
        private const val EASED = 2f
        private const val JOINT = 0.15f
        /** Shares of a leg's length: how far behind the trunk something trails, and how far it may press down. */
        private const val TRAILS = 0.25f
        private const val GIVES = 0.1f

        /**
         * [limbs] are the design's legs, [hanging] its other moving chains, both as joints x, y, z, radius in the
         * body's own space. Null when no leg has a length.
         */
        fun of(design: FormDesign, frame: BodyFrame, limbs: List<LegJoints>, hanging: List<Appendage>, isBody: (Limb) -> Boolean): Skeleton? {
            val drawnLegs = limbs.filter { it.nodes.size >= 8 && it.nodes.all(Float::isFinite) }
            if (drawnLegs.isEmpty()) return null
            val ground = design.parts.filterIsInstance<Limb>().filter { it.nodes.size >= 4 && it.nodes.size % 4 == 0 }
                .minOfOrNull { l -> (0 until l.nodes.size / 4).minOf { l.nodes[it * 4 + 1] - l.nodes[it * 4 + 3] } } ?: 0f
            val whole = wholeLegs(design, drawnLegs, ground)
            val joints = whole.map { it.first }
            val legs = joints.map { it.nodes }
            class Solid(val part: Anatomy.FacePart, val c: FloatArray, val r: FloatArray)
            val solids = ArrayList<Solid>()
            val spines = ArrayList<Pair<Anatomy.FacePart, FloatArray>>()
            for (p in design.parts) {
                val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                for (m in sides) when (p) {
                    is Ball -> if (!p.cut) solids += Solid(
                        Anatomy.FacePart(p, m), floatArrayOf(frame.toCanonX(p.center.x, p.center.z * m), p.center.y, frame.toCanonZ(p.center.x, p.center.z * m)),
                        turnedSize(frame, p.radii.x, p.radii.y, p.radii.z),
                    )
                    is Box -> solids += Solid(
                        Anatomy.FacePart(p, m), floatArrayOf(frame.toCanonX(p.center.x, p.center.z * m), p.center.y, frame.toCanonZ(p.center.x, p.center.z * m)),
                        turnedSize(frame, p.half.x, p.half.y, p.half.z),
                    )
                    is Limb -> if (isBody(p) && p.nodes.size >= 8) spines += Anatomy.FacePart(p, m) to FloatArray(p.nodes.size) { i ->
                        val n = i - i % 4
                        when (i % 4) {
                            0 -> frame.toCanonX(p.nodes[n], p.nodes[n + 2] * m)
                            1 -> p.nodes[i]
                            2 -> frame.toCanonZ(p.nodes[n], p.nodes[n + 2] * m)
                            else -> p.nodes[i]
                        }
                    }
                }
            }

            val faces = Anatomy.faceAttachments(design)
            val centers = faces.map {
                val c = it.center
                floatArrayOf(frame.toCanonX(c.x, c.z), c.y, frame.toCanonZ(c.x, c.z))
            }
            val primaryHead = centers.firstOrNull()

            // Hips and shoulders are where the legs begin.
            val hips = legs.map { floatArrayOf(it[0], it[1], it[2]) }
            val rearX = hips.minOf { it[0] }
            val frontX = hips.maxOf { it[0] }
            val legLength = legs.map { l -> (0 until l.size / 4 - 1).sumOf { i -> gap(l, i, i + 1).toDouble() }.toFloat() }.average().toFloat()
            val hipY = hips.map { it[1] }.average().toFloat()
            var sum = 0f; var weight = 0f
            for (s in solids) {
                val w = s.r[0] * s.r[1] * s.r[2]
                if (faces.any { s.part in it.parts }) continue
                sum += s.c[1] * w; weight += w
            }
            for ((_, l) in spines) for (i in 0 until l.size / 4 - 1) {
                val w = gap(l, i, i + 1) * l[i * 4 + 3] * l[i * 4 + 3]
                sum += (l[i * 4 + 1] + l[i * 4 + 5]) * 0.5f * w; weight += w
            }
            val spineY = max(if (weight > 0f) sum / weight else hipY, hipY)
            val upright = frontX - rearX < 0.35f * legLength
            val rear: FloatArray
            val front: FloatArray
            if (upright) {
                // Legs in one row: the trunk rises from the hips toward the head.
                val x = (rearX + frontX) * 0.5f
                rear = floatArrayOf(x, hipY, 0f)
                val h = primaryHead ?: floatArrayOf(x, spineY + max(0.3f * legLength, spineY - hipY), 0f)
                front = floatArrayOf(x + 0.65f * (h[0] - x), hipY + max(0.65f * (h[1] - hipY), 0.2f * legLength), 0f)
            } else {
                rear = floatArrayOf(rearX, spineY, 0f)
                front = floatArrayOf(frontX, spineY, 0f)
            }
            val length = BodySpec.distance(rear, front)
            // A long trunk, and one with many legs, is in more pieces.
            var rows = 0
            var last = -Float.MAX_VALUE
            for (x in hips.map { it[0] }.sorted()) if (x - last > 0.35f * legLength) { rows++; last = x }
            val pieces = max(rows - 1, if (length > 1.6f * legLength) 3 else 2).coerceIn(2, 8)
            val trunk = FloatArray((pieces + 1) * 3) { i -> rear[i % 3] + (front[i % 3] - rear[i % 3]) * (i / 3) / pieces }

            val dx = front[0] - rear[0]
            val dy = front[1] - rear[1]
            val dz = front[2] - rear[2]
            fun position(at: FloatArray) = (((at[0] - rear[0]) * dx + (at[1] - rear[1]) * dy + (at[2] - rear[2]) * dz) /
                (dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)

            val heads = centers.map { center ->
                val t = position(center)
                BodySpec.Head(center, FloatArray(3) { rear[it] + t * (front[it] - rear[it]) }, (t * pieces).toInt().coerceAtMost(pieces - 1))
            }

            val specLegs = joints.map { joint ->
                val l = joint.nodes
                val n = l.size / 4
                val hip = floatArrayOf(l[0], l[1], l[2])
                val ankle = floatArrayOf(l[(n - 1) * 4], l[(n - 1) * 4 + 1], l[(n - 1) * 4 + 2])
                val line = BodySpec.distance(hip, ankle).coerceAtLeast(1e-3f)
                val u = floatArrayOf((ankle[0] - hip[0]) / line, (ankle[1] - hip[1]) / line, (ankle[2] - hip[2]) / line)
                var knee = floatArrayOf((hip[0] + ankle[0]) * 0.5f, (hip[1] + ankle[1]) * 0.5f, (hip[2] + ankle[2]) * 0.5f)
                var bend = 0f
                val pole = floatArrayOf(0f, 0f, 0f)
                // The knee is the joint that stands out most; of a sculpted leg, most to the side its trunk bends it.
                var most = 0f
                // A leg drawn in two parts bends where they meet.
                val meet = whole[joints.indexOf(joint)].second
                // Unless one of the parts bends far more in itself: a thigh and shank drawn as one, the foot as another.
                fun offLine(i: Int): Float {
                    val t = (l[i * 4] - hip[0]) * u[0] + (l[i * 4 + 1] - hip[1]) * u[1] + (l[i * 4 + 2] - hip[2]) * u[2]
                    return sqrt((0..2).sumOf { a -> (l[i * 4 + a] - hip[a] - t * u[a]).toDouble().pow(2) }.toFloat())
                }
                val sharpest = (1 until n - 1).maxByOrNull(::offLine) ?: 0
                val atMeet = meet > 0 && !(offLine(sharpest) > ELSEWHERE * line && offLine(sharpest) > 2f * offLine(meet))
                for (i in if (atMeet) meet..meet else 1 until n - 1) {
                    val p = floatArrayOf(l[i * 4], l[i * 4 + 1], l[i * 4 + 2])
                    val t = (p[0] - hip[0]) * u[0] + (p[1] - hip[1]) * u[1] + (p[2] - hip[2]) * u[2]
                    val off = FloatArray(3) { p[it] - hip[it] - t * u[it] }
                    val far = sqrt(off[0] * off[0] + off[1] * off[1] + off[2] * off[2])
                    val middle = atMeet || meet > 0 && i == sharpest || t > 0.2f * line && t < 0.8f * line
                    val rank = if (joint.shaped) off[0] * joint.bend else far
                    if (middle && (rank > most || bend == 0f)) { most = rank; bend = far; knee = p; off.copyInto(pole) }
                }
                if (bend < 0.05f * line || (joint.shaped && pole[0] * joint.bend <= 0f)) {
                    // Straight: an upright trunk bends the knee forward, a level one bends the joint back.
                    val ahead = if (joint.bend != 0f) joint.bend else if (upright) 1f else -1f
                    val flat = abs(u[1]) < 0.7f
                    pole[0] = if (flat) 0f else ahead; pole[1] = if (flat) 1f else 0f; pole[2] = 0f
                }
                if (BodySpec.distance(hip, knee) < BodySpec.MIN_SEGMENT || BodySpec.distance(knee, ankle) < BodySpec.MIN_SEGMENT) {
                    for (axis in 0..2) knee[axis] = (hip[axis] + ankle[axis]) * 0.5f
                }
                val piece = (((hip[0] - rear[0]) / (front[0] - rear[0]).let { if (abs(it) < 0.05f) 1e6f else it }) * pieces).toInt().coerceIn(0, pieces - 1)
                BodySpec.Leg(if (upright) 0 else piece, hip, knee, ankle, pole)
            }

            val shapes = ArrayList<Shape>()
            val chains = ArrayList<BodySpec.Chain>()
            fun neckBone(i: Int) = pieces + 2 * i
            fun headBone(i: Int) = neckBone(i) + 1
            val firstLeg = pieces + 2 * heads.size
            var bone = firstLeg + 3 * legs.size
            // The legs: each drawn segment goes to the bone on its side of the knee.
            for ((i, l) in legs.withIndex()) {
                val leg = specLegs[i]
                val first = firstLeg + 3 * i
                var kneeAt = 0
                for (j in 1 until l.size / 4) if (hypot(hypot(l[j * 4] - leg.knee[0], l[j * 4 + 1] - leg.knee[1]), l[j * 4 + 2] - leg.knee[2]) < 1e-4f) kneeAt = j
                for (j in 0 until l.size / 4 - 1) {
                    if (kneeAt > 0) shapes += shape(l, j, j + 1, if (j < kneeAt) first else first + 1)
                }
                if (kneeAt == 0) {
                    val n = l.size / 4 - 1
                    val mid = leg.knee
                    shapes += Shape(l[0], l[1], l[2], mid[0], mid[1], mid[2], l[3], (l[3] + l[n * 4 + 3]) / 2f, 1f, 1f, first)
                    shapes += Shape(mid[0], mid[1], mid[2], l[n * 4], l[n * 4 + 1], l[n * 4 + 2], (l[3] + l[n * 4 + 3]) / 2f, l[n * 4 + 3], 1f, 1f, first + 1)
                }
                val r = l[l.size - 1]
                val a = leg.ankle
                shapes += Shape(a[0], a[1], a[2], a[0], a[1], a[2], r, r, 1f, 1f, first + 2)
            }
            for (appendage in hanging) {
                val c = appendage.nodes
                val n = c.size / 4
                if (n < 2) continue
                val at = floatArrayOf(c[0], c[1], c[2])
                val face = centers.indices.minByOrNull { BodySpec.distance(at, centers[it]) / faces[it].radius }
                val parent = if (face != null && BodySpec.distance(at, centers[face]) < faces[face].radius * 1.6f) {
                    headBone(face)
                } else (position(at) * pieces).toInt().coerceAtMost(pieces - 1)
                chains += BodySpec.Chain(parent, FloatArray(n * 3) { c[it / 3 * 4 + it % 3] })
                for (j in 0 until n - 1) {
                    if (!appendage.detail) shapes += shape(c, j, j + 1, bone)
                    bone++
                }
            }
            // What touches the end of a leg or of a hanging piece belongs to it; then the head and neck; the rest the trunk.
            val ends = shapes.filter { it.owner >= firstLeg }
            // Where each leg was drawn to end: a leg that is stood up may end elsewhere, its hoof or paw does not move.
            val drawn = joints.mapIndexed { i, joint ->
                // Of a leg in two parts, the end of the second: the first one ends at its joint.
                val id = whole[i].third ?: joint.identity
                val limb = design.parts.getOrNull(id.partIndex) as? Limb ?: return@mapIndexed null
                val n = limb.nodes
                val z = n[n.size - 2] * id.side
                floatArrayOf(frame.toCanonX(n[n.size - 4], z), n[n.size - 3], frame.toCanonZ(n[n.size - 4], z), n[n.size - 1])
            }
            val thickestEnd = legs.maxOf { it[it.size - 1] }
            fun pawOf(c: FloatArray, r: FloatArray): Int {
                if ((r[0] + r[1] + r[2]) / 3f > 2.2f * thickestEnd) return TRUNK
                val reach = maxOf(r[0], r[1], r[2])
                var best = TRUNK
                var bestD = reach
                for ((i, end) in drawn.withIndex()) {
                    // It lies no higher than the leg's end and no farther from it than the two are thick.
                    if (end == null || c[1] - r[1] > end[1] + end[3]) continue
                    val d = BodySpec.distance(c, end) - end[3]
                    if (d < bestD) { bestD = d; best = firstLeg + 3 * i + 2 }
                }
                return best
            }
            val thickest = legs.maxOf { it[it.size - 1] }
            fun owner(part: Anatomy.FacePart, c: FloatArray, size: Float): Int {
                val owned = faces.indexOfFirst { part in it.parts }
                if (owned >= 0) return headBone(owned)
                var best = TRUNK
                var bestD = Float.MAX_VALUE
                for (e in ends) {
                    val d = e.distance(c[0], c[1], c[2])
                    val isFoot = e.owner < firstLeg + 3 * legs.size && (e.owner - firstLeg) % 3 == 2
                    // Small things hug the whole limb, larger ones only its end.
                    val reach = if (size <= 2.2f * thickest) size else if (isFoot) 0.5f * size else 0f
                    if (d < reach && d < bestD) { bestD = d; best = e.owner }
                }
                if (best != TRUNK) return best
                val face = faces.indices.minByOrNull { BodySpec.distance(c, centers[it]) / faces[it].radius }
                if (face != null) {
                    val sizeOfHead = faces[face].radius
                    val head = centers[face]
                    val root = heads[face].root
                    if (size <= 1.1f * sizeOfHead && BodySpec.distance(c, head) < sizeOfHead + 0.7f * size) return headBone(face)
                    val x = head[0] - root[0]; val y = head[1] - root[1]; val z = head[2] - root[2]
                    val t = ((c[0] - root[0]) * x + (c[1] - root[1]) * y + (c[2] - root[2]) * z) /
                        (x * x + y * y + z * z).coerceAtLeast(1e-6f)
                    if (t in 0.3f..0.75f && size < sizeOfHead * 1.5f &&
                        hypot(hypot(c[0] - root[0] - t * x, c[1] - root[1] - t * y), c[2] - root[2] - t * z) < sizeOfHead
                    ) return neckBone(face)
                    // Past the head, as seen from where the neck begins: a muzzle, a jaw or a tongue, however far out.
                    if (t > 0.75f && size <= sizeOfHead * 1.5f && BodySpec.distance(c, head) < 3f * sizeOfHead) return headBone(face)
                }
                return TRUNK
            }
            for (s in solids) {
                val size = (s.r[0] + s.r[1] + s.r[2]) / 3f
                val foot = if (faces.any { s.part in it.parts }) TRUNK else pawOf(s.c, s.r)
                val o = if (foot != TRUNK) foot else owner(s.part, s.c, size)
                val paw = o >= firstLeg && o < firstLeg + 3 * legs.size && (o - firstLeg) % 3 == 2
                shapes += Shape(s.c[0], s.c[1], s.c[2], s.c[0], s.c[1], s.c[2], s.r[0], s.r[0], s.r[1] / s.r[0].coerceAtLeast(1e-3f), s.r[2] / s.r[0].coerceAtLeast(1e-3f), o, paw)
            }
            for ((part, l) in spines) for (j in 0 until l.size / 4 - 1) {
                val c = FloatArray(3) { (l[j * 4 + it] + l[j * 4 + 4 + it]) * 0.5f }
                shapes += shape(l, j, j + 1, owner(part, c, max(l[j * 4 + 3], l[j * 4 + 7])))
            }
            for ((i, head) in heads.withIndex()) {
                val c = head.center
                val r = head.root
                val radius = faces[i].radius * 0.8f
                shapes += Shape(c[0], c[1], c[2], c[0], c[1], c[2], radius, radius, 1f, 1f, headBone(i))
                val neckRadius = radius * 0.55f
                shapes += Shape(r[0], r[1], r[2], c[0], c[1], c[2], neckRadius, neckRadius, 1f, 1f, neckBone(i))
            }
            if (shapes.none { it.owner == TRUNK }) shapes += Shape(rear[0], rear[1], rear[2], front[0], front[1], front[2], 0.2f, 0.2f, 1f, 1f, TRUNK)
            val feetOf = HashMap<LegIdentity, Int>()
            for ((i, leg) in whole.withIndex()) leg.third?.let { feetOf[it] = i }
            val groundedHeads = heads.mapIndexed { i, head ->
                val lowest = shapes.filter { it.owner == headBone(i) }.minOf {
                    min(it.ay - it.ra * it.sy, it.by - it.rb * it.sy)
                }
                BodySpec.Head(head.center, head.root, head.trunkPiece, lowest)
            }
            return Skeleton(shapes, trunk, groundedHeads, specLegs, joints.map { it.identity }, chains, pieces, feetOf, ground)
        }

        /**
         * The legs as they are walked on. A part that begins where a leg ends in the air is the rest of that leg: the two
         * are one, bending where they meet (its joint, else 0, and whose the second part was). What is drawn so high that
         * no straightening would bring it to the ground, an arm held up, carries nothing.
         */
        private fun wholeLegs(design: FormDesign, limbs: List<LegJoints>, ground: Float): List<Triple<LegJoints, Int, LegIdentity?>> {
            // Where the parts were drawn to meet, not where a leg that was shaped to stand has its joints.
            val drawn = limbs.map { (design.parts.getOrNull(it.identity.partIndex) as? Limb)?.nodes ?: it.nodes }
            fun end(l: FloatArray) = l.size - 4
            fun apart(a: FloatArray, ao: Int, b: FloatArray) = hypot(hypot(a[ao] - b[0], a[ao + 1] - b[1]), a[ao + 2] - b[2])
            val taken = HashSet<Int>()
            val rest = HashMap<Int, Int>()
            for ((i, upper) in limbs.withIndex()) {
                if (i in taken) continue
                val a = drawn[i]
                val j = limbs.indices.firstOrNull { j ->
                    val b = drawn[j]
                    j != i && j !in taken && j !in rest && limbs[j].identity.side == upper.identity.side &&
                        apart(a, end(a), b) < max(a[end(a) + 3], b[3]) && b[end(b) + 1] < a[end(a) + 1]
                } ?: continue
                rest[i] = j; taken += j
            }
            val all = limbs.indices.filter { it !in taken }.map { i ->
                val upper = limbs[i]
                val j = rest[i] ?: return@map Triple(upper, 0, null as LegIdentity?)
                val lower = limbs[j].nodes
                val joined = upper.nodes + lower.copyOfRange(4, lower.size)
                Triple(LegJoints(upper.identity, joined, upper.bend, false), upper.nodes.size / 4 - 1, limbs[j].identity)
            }
            val carrying = all.filter { (leg, _, _) ->
                val l = leg.nodes
                val length = (0 until l.size / 4 - 1).sumOf { gap(l, it, it + 1).toDouble() }.toFloat()
                l[end(l) + 1] - l[end(l) + 3] - ground < 0.25f * length || l[1] - ground <= length
            }
            return carrying.ifEmpty { all }
        }

        private fun gap(l: FloatArray, i: Int, j: Int): Float {
            val x = l[j * 4] - l[i * 4]; val y = l[j * 4 + 1] - l[i * 4 + 1]; val z = l[j * 4 + 2] - l[i * 4 + 2]
            return sqrt(x * x + y * y + z * z)
        }

        private fun shape(l: FloatArray, i: Int, j: Int, owner: Int) = Shape(
            l[i * 4], l[i * 4 + 1], l[i * 4 + 2], l[j * 4], l[j * 4 + 1], l[j * 4 + 2], l[i * 4 + 3], l[j * 4 + 3], 1f, 1f, owner,
        )

        private fun turnedSize(frame: BodyFrame, x: Float, y: Float, z: Float) = floatArrayOf(
            max(0.02f, abs(frame.toCanonX(x, 0f)) + abs(frame.toCanonX(0f, z))), max(0.02f, y),
            max(0.02f, abs(frame.toCanonZ(x, 0f)) + abs(frame.toCanonZ(0f, z))),
        )
    }
}
