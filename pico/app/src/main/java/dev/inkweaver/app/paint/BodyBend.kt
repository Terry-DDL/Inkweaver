package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.PartMove
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two movements laid over the posed skin of any drawing (IW-45):
 * the head (where the eyes are, else the front end) turns by itself, and a long chain of joined limbs follows its own
 * head like a train on its track, keeping the length of every piece. It reads only geometry.
 */
internal class BodyBend private constructor(
    val headX: Float, val headY: Float, val headZ: Float,
    private val neckX: Float, private val neckZ: Float,
    private val headRadius: Float,
    private val front: Float,
    /** The chain at rest, head first, (x, y, z) per joint; empty for a body that is not long. */
    val restChain: FloatArray,
) {
    class Binding(val head: FloatArray, val segment: IntArray, val along: FloatArray)

    val joints: Int = restChain.size / 3
    /** The chain as it is now, in the body's own space. */
    val chain: FloatArray = restChain.copyOf()
    var headYaw = 0f; private set
    private var follow = 0f
    private val lengths = FloatArray(maxOf(0, joints - 1)) { dist(restChain, it, restChain, it + 1) }
    private val turns = FloatArray(joints * 4)
    private val track = FloatArray(TRACK * 3)
    private var newest = 0
    private var held = 0
    private val at = FloatArray(3)
    private val neck = FloatArray(3)

    /** True while the result differs from the pose it is laid over. */
    var active = false; private set

    fun reset() {
        headYaw = 0f; follow = 0f; held = 0; active = false
        restChain.copyInto(chain)
    }

    /** The body stands at ([x], [z]), turned by [yaw] about the up axis, and moves at [speed]. */
    fun update(dt: Float, x: Float, z: Float, yaw: Float, speed: Float, turnHead: Float) {
        headYaw = turnHead
        var bent = false
        if (joints >= 2) {
            val c = cos(yaw); val s = sin(yaw)
            // Old places first, so that the track starts as the body was drawn.
            if (held == 0) for (i in joints - 1 downTo 0) record(wx(i, c, s, x), restChain[i * 3 + 1], wz(i, c, s, z))
            val hx = wx(0, c, s, x); val hy = restChain[1]; val hz = wz(0, c, s, z)
            val last = newest * 3
            if (hypot(hx - track[last], hz - track[last + 2]) >= TRACK_STEP) record(hx, hy, hz)
            val want = if (speed > 0.08f) 1f else RELAXED
            val rate = if (want > follow) 2.5f else 0.5f
            // Never moved yet: stay exactly as drawn.
            if (speed > 0.08f || follow > 0f) follow += (want - follow) * (1f - exp(-rate * dt))
            bent = follow > 0.01f
            if (bent) lay(c, s, x, z, hx, hy, hz) else restChain.copyInto(chain)
        }
        active = bent || abs(headYaw) > 0.01f
    }

    private fun wx(i: Int, c: Float, s: Float, x: Float) = restChain[i * 3] * c + restChain[i * 3 + 2] * s + x
    private fun wz(i: Int, c: Float, s: Float, z: Float) = -restChain[i * 3] * s + restChain[i * 3 + 2] * c + z

    private fun record(x: Float, y: Float, z: Float) {
        newest = (newest + 1) % TRACK
        track[newest * 3] = x; track[newest * 3 + 1] = y; track[newest * 3 + 2] = z
        if (held < TRACK) held++
    }

    /** Puts each joint on the track at its own distance behind the head, then mixes that with the drawn form. */
    private fun lay(c: Float, s: Float, x: Float, z: Float, hx: Float, hy: Float, hz: Float) {
        var ax = hx; var ay = hy; var az = hz
        var walked = 0f
        var want = 0f
        var index = newest
        var left = held
        var dx = 0f; var dy = 0f; var dz = 0f
        restChain.copyInto(chain, 0, 0, 3)
        for (i in 1 until joints) {
            want += lengths[i - 1]
            while (true) {
                if (left == 0) {
                    // Past the oldest place: go on straight.
                    val over = want - walked
                    at[0] = ax + dx * over; at[1] = ay + dy * over; at[2] = az + dz * over
                    break
                }
                val bx = track[index * 3]; val by = track[index * 3 + 1]; val bz = track[index * 3 + 2]
                val l = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay) + (bz - az) * (bz - az))
                if (walked + l >= want && l > 1e-5f) {
                    val t = (want - walked) / l
                    at[0] = ax + (bx - ax) * t; at[1] = ay + (by - ay) * t; at[2] = az + (bz - az) * t
                    break
                }
                if (l > 1e-5f) { dx = (bx - ax) / l; dy = (by - ay) / l; dz = (bz - az) / l }
                walked += l
                ax = bx; ay = by; az = bz
                index = (index + TRACK - 1) % TRACK
                left--
            }
            // Back into the body's own space.
            val rx = at[0] - x; val rz = at[2] - z
            val lx = rx * c - rz * s; val ly = at[1]; val lz = rx * s + rz * c
            val o = i * 3
            val mx = restChain[o] + (lx - restChain[o]) * follow
            val my = restChain[o + 1] + (ly - restChain[o + 1]) * follow
            val mz = restChain[o + 2] + (lz - restChain[o + 2]) * follow
            val px = chain[o - 3]; val py = chain[o - 2]; val pz = chain[o - 1]
            var ux = mx - px; var uy = my - py; var uz = mz - pz
            var u = sqrt(ux * ux + uy * uy + uz * uz)
            if (u < 1e-5f) {
                ux = restChain[o] - restChain[o - 3]; uy = restChain[o + 1] - restChain[o - 2]; uz = restChain[o + 2] - restChain[o - 1]
                u = lengths[i - 1].coerceAtLeast(1e-5f)
            }
            val k = lengths[i - 1] / u
            chain[o] = px + ux * k; chain[o + 1] = py + uy * k; chain[o + 2] = pz + uz * k
        }
        for (i in 0 until joints) turnAt(i)
    }

    /** The shortest turn from the drawn direction at joint [i] to the present one, as a quaternion. */
    private fun turnAt(i: Int) {
        val a = maxOf(0, i - 1) * 3; val b = minOf(joints - 1, i + 1) * 3
        var rx = restChain[b] - restChain[a]; var ry = restChain[b + 1] - restChain[a + 1]; var rz = restChain[b + 2] - restChain[a + 2]
        var px = chain[b] - chain[a]; var py = chain[b + 1] - chain[a + 1]; var pz = chain[b + 2] - chain[a + 2]
        val r = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-5f)
        val p = sqrt(px * px + py * py + pz * pz).coerceAtLeast(1e-5f)
        rx /= r; ry /= r; rz /= r; px /= p; py /= p; pz /= p
        var w = 1f + rx * px + ry * py + rz * pz
        var x = ry * pz - rz * py
        var y = rz * px - rx * pz
        var z = rx * py - ry * px
        // Exactly backwards: turn about the up axis.
        if (w < 1e-4f) { w = 0f; x = 0f; y = 1f; z = 0f }
        val n = sqrt(w * w + x * x + y * y + z * z)
        val o = i * 4
        turns[o] = w / n; turns[o + 1] = x / n; turns[o + 2] = y / n; turns[o + 3] = z / n
    }

    fun bind(positions: FloatArray): Binding {
        val n = positions.size / 3
        val head = FloatArray(n)
        val segment = IntArray(n)
        val along = FloatArray(n)
        for (v in 0 until n) {
            val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
            val d = sqrt((x - headX) * (x - headX) + (y - headY) * (y - headY) + (z - headZ) * (z - headZ))
            val near = smooth((1.7f * headRadius - d) / (0.8f * headRadius))
            val ahead = smooth(((x - neckX) * front) / headRadius + 0.5f)
            head[v] = near * ahead
            var best = Float.MAX_VALUE
            for (i in 0 until joints - 1) {
                val a = i * 3
                val ux = restChain[a + 3] - restChain[a]; val uy = restChain[a + 4] - restChain[a + 1]; val uz = restChain[a + 5] - restChain[a + 2]
                val px = x - restChain[a]; val py = y - restChain[a + 1]; val pz = z - restChain[a + 2]
                val len = ux * ux + uy * uy + uz * uz
                val t = if (len < 1e-8f) 0f else ((px * ux + py * uy + pz * uz) / len).coerceIn(0f, 1f)
                val qx = px - ux * t; val qy = py - uy * t; val qz = pz - uz * t
                val q = qx * qx + qy * qy + qz * qz
                if (q < best) { best = q; segment[v] = i; along[v] = t }
            }
        }
        return Binding(head, segment, along)
    }

    /** Moves the places in [positions], which already carry the walking pose. */
    fun apply(binding: Binding, positions: FloatArray) {
        val bent = joints >= 2 && follow > 0.01f
        if (bent) carry(neckX, headY, neckZ, segmentOfNeck, alongNeck, neck) else { neck[0] = neckX; neck[2] = neckZ }
        for (v in binding.head.indices) {
            val o = v * 3
            var x = positions[o]; var y = positions[o + 1]; var z = positions[o + 2]
            if (bent) {
                carry(x, y, z, binding.segment[v], binding.along[v], at)
                x = at[0]; y = at[1]; z = at[2]
            }
            val w = binding.head[v]
            if (w > 0f && headYaw != 0f) {
                val c = cos(headYaw * w); val s = sin(headYaw * w)
                val dx = x - neck[0]; val dz = z - neck[2]
                x = neck[0] + dx * c + dz * s
                z = neck[2] - dx * s + dz * c
            }
            positions[o] = x; positions[o + 1] = y; positions[o + 2] = z
        }
    }

    private val segmentOfNeck: Int
    private val alongNeck: Float

    init {
        val b = if (joints >= 2) {
            var seg = 0; var t = 0f; var best = Float.MAX_VALUE
            for (i in 0 until joints - 1) for (k in 0..4) {
                val a = i * 3; val u = k / 4f
                val d = hypot(restChain[a] + (restChain[a + 3] - restChain[a]) * u - neckX, restChain[a + 2] + (restChain[a + 5] - restChain[a + 2]) * u - neckZ) +
                    abs(restChain[a + 1] + (restChain[a + 4] - restChain[a + 1]) * u - headY)
                if (d < best) { best = d; seg = i; t = u }
            }
            seg to t
        } else 0 to 0f
        segmentOfNeck = b.first
        alongNeck = b.second
    }

    /** Where a point that lay beside segment [seg] of the drawn chain lies now. */
    private fun carry(x: Float, y: Float, z: Float, seg: Int, t: Float, out: FloatArray) {
        var sx = 0f; var sy = 0f; var sz = 0f
        for (end in 0..1) {
            val i = seg + end
            val share = if (end == 0) 1f - t else t
            val a = i * 3
            val vx = x - restChain[a]; val vy = y - restChain[a + 1]; val vz = z - restChain[a + 2]
            val q = i * 4
            val w = turns[q]; val qx = turns[q + 1]; val qy = turns[q + 2]; val qz = turns[q + 3]
            val cx = qy * vz - qz * vy + w * vx
            val cy = qz * vx - qx * vz + w * vy
            val cz = qx * vy - qy * vx + w * vz
            sx += share * (chain[a] + vx + 2f * (qy * cz - qz * cy))
            sy += share * (chain[a + 1] + vy + 2f * (qz * cx - qx * cz))
            sz += share * (chain[a + 2] + vz + 2f * (qx * cy - qy * cx))
        }
        out[0] = sx; out[1] = sy; out[2] = sz
    }

    companion object {
        private const val TRACK = 512
        private const val TRACK_STEP = 0.05f
        /** How much of its track a resting body keeps. */
        private const val RELAXED = 0.2f
        private const val JOINTS = 16
        private const val JOIN_GAP = 0.08f

        private fun smooth(v: Float): Float {
            val t = v.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun dist(a: FloatArray, i: Int, b: FloatArray, j: Int): Float {
            val x = a[i * 3] - b[j * 3]; val y = a[i * 3 + 1] - b[j * 3 + 1]; val z = a[i * 3 + 2] - b[j * 3 + 2]
            return sqrt(x * x + y * y + z * z)
        }

        /** Null when the drawing has neither eyes nor anything long. [front] is +1 or -1 along x. */
        fun create(design: FormDesign, front: Float): BodyBend? {
            var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
            for (p in design.parts) if (p is Limb) for (i in p.nodes.indices step 4) {
                minX = minOf(minX, p.nodes[i] - p.nodes[i + 3]); maxX = maxOf(maxX, p.nodes[i] + p.nodes[i + 3])
                minY = minOf(minY, p.nodes[i + 1] - p.nodes[i + 3]); maxY = maxOf(maxY, p.nodes[i + 1] + p.nodes[i + 3])
            } else if (p is dev.inkweaver.app.form.Ball && !p.cut) {
                minX = minOf(minX, p.center.x - p.radii.x); maxX = maxOf(maxX, p.center.x + p.radii.x)
                minY = minOf(minY, p.center.y - p.radii.y); maxY = maxOf(maxY, p.center.y + p.radii.y)
            } else if (p is dev.inkweaver.app.form.Box) {
                minX = minOf(minX, p.center.x - p.half.x); maxX = maxOf(maxX, p.center.x + p.half.x)
                minY = minOf(minY, p.center.y - p.half.y); maxY = maxOf(maxY, p.center.y + p.half.y)
            }
            if (minX > maxX) return null
            val span = maxOf(maxX - minX, maxY - minY)
            val eyes = design.details.filterIsInstance<Eye>()
            var chain = longestChain(design, span)
            if (eyes.isEmpty() && chain.isEmpty()) return null
            val hx: Float; val hy: Float; val hz: Float
            if (eyes.isNotEmpty()) {
                hx = eyes.map { it.center.x }.average().toFloat()
                hy = eyes.map { it.center.y }.average().toFloat()
                hz = eyes.map { if (it.mirror) 0f else it.center.z }.average().toFloat()
            } else {
                // The end of the chain that lies toward the front.
                val last = chain.size - 3
                val first = if (chain[0] * front >= chain[last] * front) 0 else last
                hx = chain[first]; hy = chain[first + 1]; hz = chain[first + 2]
            }
            if (chain.isNotEmpty()) {
                val n = chain.size / 3
                fun gap(i: Int) = hypot(hypot(chain[i * 3] - hx, chain[i * 3 + 1] - hy), chain[i * 3 + 2] - hz)
                if (gap(n - 1) < gap(0)) {
                    val turned = FloatArray(chain.size) { chain[(n - 1 - it / 3) * 3 + it % 3] }
                    chain = turned
                }
            }
            val radius = (span * 0.22f).coerceIn(0.15f, 0.8f)
            return BodyBend(hx, hy, hz, hx - front * radius, hz, radius, front, chain)
        }

        /**
         * The longest way through the joined limbs, resampled to equal pieces, when it is long for its thickness and
         * makes up most of the drawing; else empty. Legs, wings and mirrored limbs do not belong to a spine.
         */
        private fun longestChain(design: FormDesign, span: Float): FloatArray {
            val nodes = ArrayList<FloatArray>()
            val links = ArrayList<ArrayList<Int>>()
            val ends = ArrayList<Pair<Int, IntRange>>()
            fun link(a: Int, b: Int) { links[a] += b; links[b] += a }
            for (p in design.parts) {
                if (p !is Limb || p.mirror || p.move == PartMove.STEP || p.move == PartMove.FLAP) continue
                val start = nodes.size
                for (i in p.nodes.indices step 4) {
                    nodes += floatArrayOf(p.nodes[i], p.nodes[i + 1], p.nodes[i + 2], p.nodes[i + 3])
                    links += ArrayList<Int>()
                    if (i > 0) link(nodes.size - 2, nodes.size - 1)
                }
                if (nodes.size - start >= 2) {
                    ends += start to (start until nodes.size)
                    ends += (nodes.size - 1) to (start until nodes.size)
                }
            }
            if (nodes.size < 2) return FloatArray(0)
            fun gap(a: Int, b: Int) = hypot(hypot(nodes[a][0] - nodes[b][0], nodes[a][1] - nodes[b][1]), nodes[a][2] - nodes[b][2])
            for ((end, own) in ends) {
                val other = nodes.indices.filter { it !in own }.minByOrNull { gap(end, it) } ?: continue
                if (gap(end, other) <= nodes[end][3] + nodes[other][3] + JOIN_GAP && other !in links[end]) link(end, other)
            }
            val from = IntArray(nodes.size)
            val far = FloatArray(nodes.size)
            fun farthest(start: Int): Int {
                far.fill(Float.MAX_VALUE); from.fill(-1)
                far[start] = 0f
                val open = ArrayDeque(listOf(start))
                while (open.isNotEmpty()) {
                    val a = open.removeFirst()
                    for (b in links[a]) if (far[a] + gap(a, b) < far[b] - 1e-4f) {
                        far[b] = far[a] + gap(a, b); from[b] = a; open.addLast(b)
                    }
                }
                return nodes.indices.filter { far[it] < Float.MAX_VALUE }.maxByOrNull { far[it] } ?: start
            }
            var best: List<Int> = emptyList()
            var length = 0f
            val seen = HashSet<Int>()
            for (start in nodes.indices) {
                if (start in seen) continue
                val a = farthest(start)
                for (i in nodes.indices) if (far[i] < Float.MAX_VALUE) seen += i
                val b = farthest(a)
                if (far[b] <= length) continue
                length = far[b]
                best = generateSequence(b) { from[it].takeIf { p -> p >= 0 } }.toList()
            }
            val thick = if (best.isEmpty()) 0f else best.map { nodes[it][3] }.average().toFloat()
            if (length < 1.4f || length < 7f * thick || length < 0.8f * span) return FloatArray(0)
            val out = FloatArray(JOINTS * 3)
            var seg = 0
            var before = 0f
            for (j in 0 until JOINTS) {
                val want = length * j / (JOINTS - 1)
                while (seg < best.size - 2 && before + gap(best[seg], best[seg + 1]) < want) {
                    before += gap(best[seg], best[seg + 1]); seg++
                }
                val l = gap(best[seg], best[seg + 1])
                val t = if (l < 1e-5f) 0f else ((want - before) / l).coerceIn(0f, 1f)
                for (k in 0..2) out[j * 3 + k] = nodes[best[seg]][k] + (nodes[best[seg + 1]][k] - nodes[best[seg]][k]) * t
            }
            return out
        }
    }
}
