package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LegShells
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.touch.BodySpec
import dev.inkweaver.app.touch.Walker
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The joints of one leg in the body's own space, and which way it bends; see [dev.inkweaver.app.form.StandingLeg]. */
internal class LegJoints(val nodes: FloatArray, val bend: Float, val shaped: Boolean)

/**
 * The bones of a design that stands on legs and how its skin hangs on them (IW-106), read from its parts alone. Skin
 * follows one bone; only where two joined bones meet does it follow both.
 */
internal class Skeleton private constructor(
    private val shapes: List<Shape>,
    private val trunk: FloatArray,
    private val head: FloatArray?,
    private val legs: List<BodySpec.Leg>,
    private val chains: List<BodySpec.Chain>,
    private val trunkPieces: Int,
) {
    /** Up to [SLOTS] bones a vertex. */
    class Weights(val bone: IntArray, val share: FloatArray)

    /**
     * A part of the design as it claims skin: a segment with a radius at each end, stretched by [sx], [sy], [sz] for
     * balls. [owner] is a bone, or [TRUNK] for what lies along the trunk and finds its piece by its place.
     */
    private class Shape(
        val ax: Float, val ay: Float, val az: Float, val bx: Float, val by: Float, val bz: Float,
        val ra: Float, val rb: Float, val sy: Float, val sz: Float, var owner: Int,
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

    private val pivotFree = BodySpec(trunk, head, legs, chains, 0f, 0f)

    /** The bones for a body that turns about ([pivotX], [pivotZ]) in its own space. */
    fun spec(pivotX: Float, pivotZ: Float, rearSlope: Float = Float.MAX_VALUE) = BodySpec(trunk, head, legs, chains, pivotX, pivotZ, rearSlope)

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

    /** The radius of the skin that was claimed at the knee of a leg. */
    fun kneeRadius(leg: Int): Float {
        val knee = legs[leg].knee
        val upper = trunkPieces + 2 + 3 * leg
        return shapes.filter { it.owner == upper || it.owner == upper + 1 }.maxOf { -it.distance(knee[0], knee[1], knee[2]) }.coerceAtLeast(0.02f)
    }

    /** How long its legs are, in drawn units. */
    val legLength get() = pivotFree.legLength

    private fun joined(a: Int, b: Int): Boolean {
        val spec = pivotFree
        fun parent(bone: Int): Int = when {
            bone < spec.neckBone -> TRUNK
            bone == spec.neckBone -> TRUNK
            bone == spec.headBone -> spec.neckBone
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

    /** The leg whose hip is nearest (x, y, z) in the body's own space. */
    fun legAt(x: Float, y: Float, z: Float): Int = legs.indices.minBy { i ->
        val h = legs[i].hip
        (h[0] - x) * (h[0] - x) + (h[1] - y) * (h[1] - y) + (h[2] - z) * (h[2] - z)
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
            for (s in shapes) {
                val o = if (s.owner == TRUNK) bones else s.owner
                val d = s.distance(x, y, z)
                if (d < near[o]) near[o] = d
            }
            val of = shell?.get(v) ?: LegShells.ANY
            val firstLeg = trunkPieces + 2
            if (of != LegShells.ANY) for (o in 0 until bones) {
                val leg = if (o >= firstLeg && o < firstLeg + 3 * legs.size) (o - firstLeg) / 3 else LegShells.TRUNK
                if (leg != of) near[o] = Float.MAX_VALUE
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
            // The haunch goes with the piece of trunk that carries the hip, or it would slide off the head of the leg
            // when the neck or the next piece turns.
            if (of == LegShells.TRUNK && heads != null) {
                var hold = 0f
                var piece = 0
                for ((i, leg) in legs.withIndex()) {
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
        fun of(design: FormDesign, frame: BodyFrame, limbs: List<LegJoints>, hanging: List<FloatArray>, isBody: (Limb) -> Boolean): Skeleton? {
            val joints = limbs.filter { it.nodes.size >= 8 }
            if (joints.isEmpty()) return null
            val legs = joints.map { it.nodes }
            class Solid(val c: FloatArray, val r: FloatArray)
            val solids = ArrayList<Solid>()
            val spines = ArrayList<FloatArray>()
            for (p in design.parts) {
                val sides = if (p.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)
                for (m in sides) when (p) {
                    is Ball -> if (!p.cut) solids += Solid(
                        floatArrayOf(frame.toCanonX(p.center.x, p.center.z * m), p.center.y, frame.toCanonZ(p.center.x, p.center.z * m)),
                        turnedSize(frame, p.radii.x, p.radii.y, p.radii.z),
                    )
                    is Box -> solids += Solid(
                        floatArrayOf(frame.toCanonX(p.center.x, p.center.z * m), p.center.y, frame.toCanonZ(p.center.x, p.center.z * m)),
                        turnedSize(frame, p.half.x, p.half.y, p.half.z),
                    )
                    is Limb -> if (isBody(p) && p.nodes.size >= 8) spines += FloatArray(p.nodes.size) { i ->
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

            // The head is what the eyes sit on; without eyes there is none of its own.
            var head: FloatArray? = null
            var headSize = 0f
            val eyes = design.details.filterIsInstance<Eye>()
            if (eyes.isNotEmpty()) {
                var ex = 0f; var ey = 0f; var ez = 0f; var n = 0
                for (e in eyes) for (m in if (e.mirror) floatArrayOf(1f, -1f) else floatArrayOf(1f)) {
                    ex += frame.toCanonX(e.center.x, e.center.z * m); ey += e.center.y; ez += frame.toCanonZ(e.center.x, e.center.z * m); n++
                }
                ex /= n; ey /= n; ez /= n
                var best = Float.MAX_VALUE
                for (s in solids) {
                    val size = (s.r[0] + s.r[1] + s.r[2]) / 3f
                    val d = sqrt((ex - s.c[0]) * (ex - s.c[0]) + (ey - s.c[1]) * (ey - s.c[1]) + (ez - s.c[2]) * (ez - s.c[2])) - size
                    // Of the balls about the eyes, the largest.
                    val score = max(d, 0f) - 0.5f * size
                    if (score < best) { best = score; head = s.c.copyOf(); headSize = size }
                }
                if (head == null) { head = floatArrayOf(ex, ey, ez); headSize = 0.2f }
                head[2] = 0f
            }

            // Hips and shoulders are where the legs begin.
            val hips = legs.map { floatArrayOf(it[0], it[1], it[2]) }
            val rearX = hips.minOf { it[0] }
            val frontX = hips.maxOf { it[0] }
            val legLength = legs.map { l -> (0 until l.size / 4 - 1).sumOf { i -> gap(l, i, i + 1).toDouble() }.toFloat() }.average().toFloat()
            val hipY = hips.map { it[1] }.average().toFloat()
            var sum = 0f; var weight = 0f
            for (s in solids) {
                val w = s.r[0] * s.r[1] * s.r[2]
                if (head != null && hypot(s.c[0] - head[0], s.c[1] - head[1]) < headSize) continue
                sum += s.c[1] * w; weight += w
            }
            for (l in spines) for (i in 0 until l.size / 4 - 1) {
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
                val h = head ?: floatArrayOf(x, spineY + max(0.3f * legLength, spineY - hipY), 0f)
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
                for (i in 1 until n - 1) {
                    val p = floatArrayOf(l[i * 4], l[i * 4 + 1], l[i * 4 + 2])
                    val t = (p[0] - hip[0]) * u[0] + (p[1] - hip[1]) * u[1] + (p[2] - hip[2]) * u[2]
                    val off = FloatArray(3) { p[it] - hip[it] - t * u[it] }
                    val far = sqrt(off[0] * off[0] + off[1] * off[1] + off[2] * off[2])
                    val middle = t > 0.2f * line && t < 0.8f * line
                    val rank = if (joint.shaped) off[0] * joint.bend else far
                    if (middle && (rank > most || bend == 0f)) { most = rank; bend = far; knee = p; off.copyInto(pole) }
                }
                if (bend < 0.05f * line || (joint.shaped && pole[0] * joint.bend <= 0f)) {
                    // Straight: an upright trunk bends the knee forward, a level one bends the joint back.
                    val ahead = if (joint.bend != 0f) joint.bend else if (upright) 1f else -1f
                    val flat = abs(u[1]) < 0.7f
                    pole[0] = if (flat) 0f else ahead; pole[1] = if (flat) 1f else 0f; pole[2] = 0f
                }
                val piece = (((hip[0] - rear[0]) / (front[0] - rear[0]).let { if (abs(it) < 0.05f) 1e6f else it }) * pieces).toInt().coerceIn(0, pieces - 1)
                BodySpec.Leg(if (upright) 0 else piece, hip, knee, ankle, pole)
            }

            val shapes = ArrayList<Shape>()
            val chains = ArrayList<BodySpec.Chain>()
            val neckBone = pieces
            val headBone = pieces + 1
            var bone = pieces + 2 + 3 * legs.size
            // The legs: each drawn segment goes to the bone on its side of the knee.
            for ((i, l) in legs.withIndex()) {
                val leg = specLegs[i]
                val first = pieces + 2 + 3 * i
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
            for (c in hanging) {
                val n = c.size / 4
                if (n < 2) continue
                val at = floatArrayOf(c[0], c[1], c[2])
                val onHead = head != null && BodySpec.distance(at, head) < headSize * 1.6f
                val parent = if (onHead) headBone else (((c[0] - rear[0]) / (front[0] - rear[0]).let { if (abs(it) < 0.05f) 1e6f else it }) * pieces).toInt().coerceIn(0, pieces - 1)
                chains += BodySpec.Chain(parent, FloatArray(n * 3) { c[it / 3 * 4 + it % 3] })
                for (j in 0 until n - 1) shapes += shape(c, j, j + 1, bone++)
            }
            // What touches the end of a leg or of a hanging piece belongs to it; then the head and neck; the rest the trunk.
            val ends = shapes.filter { it.owner >= pieces + 2 }
            val thickest = legs.maxOf { it[it.size - 1] }
            val neckFrom = floatArrayOf(front[0], front[1], front[2])
            fun owner(c: FloatArray, size: Float): Int {
                var best = TRUNK
                var bestD = Float.MAX_VALUE
                for (e in ends) {
                    val d = e.distance(c[0], c[1], c[2])
                    val isFoot = e.owner < pieces + 2 + 3 * legs.size && (e.owner - pieces - 2) % 3 == 2
                    // Small things hug the whole limb, larger ones only its end.
                    val reach = if (size <= 2.2f * thickest) size else if (isFoot) 0.5f * size else 0f
                    if (d < reach && d < bestD) { bestD = d; best = e.owner }
                }
                if (best != TRUNK) return best
                if (head != null) {
                    val d = BodySpec.distance(c, head)
                    // What is larger than the head is no part of it, however near: a small-headed body would turn with its head.
                    if (d < headSize + 0.7f * size && size <= 1.1f * headSize) return headBone
                    val dx = head[0] - neckFrom[0]; val dy = head[1] - neckFrom[1]; val dz = head[2] - neckFrom[2]
                    val t = ((c[0] - neckFrom[0]) * dx + (c[1] - neckFrom[1]) * dy + (c[2] - neckFrom[2]) * dz) / (dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6f)
                    if (t > 0.3f && size < headSize * 1.5f) return if (t > 0.75f) headBone else neckBone
                }
                return TRUNK
            }
            for (s in solids) {
                val o = owner(s.c, (s.r[0] + s.r[1] + s.r[2]) / 3f)
                shapes += Shape(s.c[0], s.c[1], s.c[2], s.c[0], s.c[1], s.c[2], s.r[0], s.r[0], s.r[1] / s.r[0].coerceAtLeast(1e-3f), s.r[2] / s.r[0].coerceAtLeast(1e-3f), o)
            }
            for (l in spines) for (j in 0 until l.size / 4 - 1) {
                val c = FloatArray(3) { (l[j * 4 + it] + l[j * 4 + 4 + it]) * 0.5f }
                shapes += shape(l, j, j + 1, owner(c, max(l[j * 4 + 3], l[j * 4 + 7])))
            }
            // The neck itself claims skin even when no part was drawn for it.
            if (head != null) shapes += Shape(head[0], head[1], head[2], head[0], head[1], head[2], headSize * 0.8f, headSize * 0.8f, 1f, 1f, headBone)
            if (shapes.none { it.owner == TRUNK }) shapes += Shape(rear[0], rear[1], rear[2], front[0], front[1], front[2], 0.2f, 0.2f, 1f, 1f, TRUNK)
            return Skeleton(shapes, trunk, head, specLegs, chains, pieces)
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
