package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActAxis
import dev.inkweaver.app.form.ActHinge
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Curl
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Orb
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.Spike
import dev.inkweaver.app.touch.ActPlayer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Which vertices of the subject belong to which tagged part (IW-43). The sculpture is one fused surface, so the share of
 * a vertex is found from the design: how much nearer it is to the tagged solids than to all the others.
 */
class SubjectParts(design: FormDesign) {
    /** One solid or piece as capsules and triangles, enough to measure how far a point is from its surface. */
    private class Shape(val tag: String, val segments: FloatArray, val triangles: FloatArray) {
        fun distance(x: Float, y: Float, z: Float): Float {
            var best = Float.MAX_VALUE
            var i = 0
            while (i < segments.size) {
                best = minOf(best, segment(x, y, z, segments, i))
                i += 8
            }
            var t = 0
            while (t < triangles.size) {
                best = minOf(best, triangle(x, y, z, triangles, t))
                t += 9
            }
            return best
        }
    }

    private val shapes = ArrayList<Shape>()

    /** The tags that a part or detail carries. */
    val tags: List<String>

    init {
        for (p in design.parts) if (!(p is Ball && p.cut)) shapes += shapeOf(p)
        for (d in design.details) shapes += shapeOf(d)
        tags = shapes.map { it.tag }.filter { it.isNotEmpty() }.distinct()
    }

    /** The share, 0 to 1, of each vertex of [positions] in the part [tag]; all 1 for the whole thing (""). */
    fun weights(positions: FloatArray, tag: String): FloatArray {
        val n = positions.size / 3
        if (tag.isEmpty()) return FloatArray(n) { 1f }
        val own = shapes.filter { it.tag == tag }
        val rest = shapes.filter { it.tag != tag }
        return FloatArray(n) { v ->
            val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
            val mine = own.minOfOrNull { it.distance(x, y, z) } ?: Float.MAX_VALUE
            if (mine > SOFT) 0f
            else {
                val other = rest.minOfOrNull { it.distance(x, y, z) } ?: Float.MAX_VALUE
                ((other - mine) / SOFT + 0.5f).coerceIn(0f, 1f)
            }
        }
    }

    /** The tag nearest to a touched point, or "" where nothing is tagged. */
    fun nearest(x: Float, y: Float, z: Float): String =
        shapes.filter { it.tag.isNotEmpty() }.minByOrNull { it.distance(x, y, z) }?.tag.orEmpty()

    private fun shapeOf(p: Part): Shape {
        val out = ArrayList<Float>()
        for (side in sides(p.mirror)) when (p) {
            is Limb -> {
                val n = p.nodes.size / 4
                for (i in 0 until maxOf(1, n - 1)) {
                    val a = i * 4
                    val b = minOf(i + 1, n - 1) * 4
                    for (k in intArrayOf(a, b)) {
                        out += p.nodes[k]; out += p.nodes[k + 1]; out += p.nodes[k + 2] * side; out += p.nodes[k + 3]
                    }
                }
            }
            is Ball -> {
                val r = p.radii
                val axis = if (r.x >= r.y && r.x >= r.z) 0 else if (r.y >= r.z) 1 else 2
                val long = floatArrayOf(r.x, r.y, r.z)[axis]
                val thick = (r.x + r.y + r.z - long) * 0.5f
                val half = maxOf(0f, long - thick)
                for (end in intArrayOf(-1, 1)) {
                    out += p.center.x + if (axis == 0) end * half else 0f
                    out += p.center.y + if (axis == 1) end * half else 0f
                    out += (p.center.z + if (axis == 2) end * half else 0f) * side
                    out += thick
                }
            }
            is Box -> Unit
        }
        val triangles = ArrayList<Float>()
        if (p is Box) for (side in sides(p.mirror)) box(triangles, p, side)
        return Shape(p.tag, out.toFloatArray(), triangles.toFloatArray())
    }

    private fun shapeOf(d: Detail): Shape {
        val seg = ArrayList<Float>()
        val tri = ArrayList<Float>()
        for (side in sides(d.mirror)) {
            fun capsule(a: P3, b: P3, r: Float) {
                seg += a.x; seg += a.y; seg += a.z * side; seg += r
                seg += b.x; seg += b.y; seg += b.z * side; seg += r
            }
            when (d) {
                is Eye -> capsule(d.center, d.center, d.radius)
                is Orb -> capsule(d.center, d.center, d.radius)
                is Curl -> capsule(d.center, d.center, d.radius)
                is Spike -> capsule(d.base, d.tip, d.radius * 0.6f)
                is Line -> for (i in 0 until d.points.size - 1) capsule(d.points[i], d.points[i + 1], d.radius)
                is Fan -> {
                    for (tip in d.tips) capsule(d.root, tip, d.width * 0.4f)
                    for (i in 0 until d.tips.size - 1) for (p in arrayOf(d.root, d.tips[i], d.tips[i + 1])) {
                        tri += p.x; tri += p.y; tri += p.z * side
                    }
                }
            }
        }
        return Shape(d.tag, seg.toFloatArray(), tri.toFloatArray())
    }

    /** The faces of a box as triangles, so that a point on it is at no distance. */
    private fun box(out: ArrayList<Float>, b: Box, side: Int) {
        val c = cos(b.yaw * (Math.PI / 180.0)).toFloat()
        val s = sin(b.yaw * (Math.PI / 180.0)).toFloat()
        val corner = Array(8) { i ->
            val x = if (i and 1 == 0) -b.half.x else b.half.x
            val y = if (i and 2 == 0) -b.half.y else b.half.y
            val z = if (i and 4 == 0) -b.half.z else b.half.z
            floatArrayOf(b.center.x + x * c + z * s, b.center.y + y, (b.center.z - x * s + z * c) * side)
        }
        for (face in FACES) for (i in intArrayOf(face[0], face[1], face[2], face[0], face[2], face[3])) {
            for (v in corner[i]) out += v
        }
    }

    private fun sides(mirror: Boolean) = if (mirror) intArrayOf(1, -1) else intArrayOf(1)

    companion object {
        /** Width in metres of the seam in which a part hands over to its neighbours. */
        private const val SOFT = 0.12f

        private val FACES = arrayOf(
            intArrayOf(0, 1, 3, 2), intArrayOf(4, 6, 7, 5), intArrayOf(0, 2, 6, 4),
            intArrayOf(1, 5, 7, 3), intArrayOf(0, 4, 5, 1), intArrayOf(2, 3, 7, 6),
        )

        /** Distance from the surface of a capsule whose radius runs from one end to the other. */
        private fun segment(x: Float, y: Float, z: Float, s: FloatArray, o: Int): Float {
            val dx = s[o + 4] - s[o]; val dy = s[o + 5] - s[o + 1]; val dz = s[o + 6] - s[o + 2]
            val px = x - s[o]; val py = y - s[o + 1]; val pz = z - s[o + 2]
            val len = dx * dx + dy * dy + dz * dz
            val h = if (len < 1e-8f) 0f else ((px * dx + py * dy + pz * dz) / len).coerceIn(0f, 1f)
            val qx = px - dx * h; val qy = py - dy * h; val qz = pz - dz * h
            return sqrt(qx * qx + qy * qy + qz * qz) - (s[o + 3] + (s[o + 7] - s[o + 3]) * h)
        }

        private fun triangle(x: Float, y: Float, z: Float, t: FloatArray, o: Int): Float {
            val ux = t[o + 3] - t[o]; val uy = t[o + 4] - t[o + 1]; val uz = t[o + 5] - t[o + 2]
            val vx = t[o + 6] - t[o]; val vy = t[o + 7] - t[o + 1]; val vz = t[o + 8] - t[o + 2]
            val wx = x - t[o]; val wy = y - t[o + 1]; val wz = z - t[o + 2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val n = sqrt(nx * nx + ny * ny + nz * nz)
            if (n > 1e-6f) {
                nx /= n; ny /= n; nz /= n
                val uu = ux * ux + uy * uy + uz * uz; val uv = ux * vx + uy * vy + uz * vz
                val vv = vx * vx + vy * vy + vz * vz
                val wu = wx * ux + wy * uy + wz * uz; val wv = wx * vx + wy * vy + wz * vz
                val d = uv * uv - uu * vv
                val a = (uv * wv - vv * wu) / d
                val b = (uv * wu - uu * wv) / d
                if (a >= 0f && b >= 0f && a + b <= 1f) return abs(wx * nx + wy * ny + wz * nz)
            }
            // Outside the face the nearest point lies on an edge.
            val edge = FloatArray(8)
            fun side(i: Int, j: Int): Float {
                for (k in 0..2) { edge[k] = t[o + i * 3 + k]; edge[4 + k] = t[o + j * 3 + k] }
                return segment(x, y, z, edge, 0)
            }
            return minOf(side(0, 1), side(1, 2), side(2, 0))
        }
    }
}

/**
 * What the subject does when a drawing came with no rules of its own, read from the shape alone (IW-43): long and thin
 * parts bend and swing back, a small compact thing hops, a large one shakes.
 */
object ShapeActs {
    fun of(design: FormDesign, body: ActBox): List<ActRule> {
        val out = ArrayList<ActRule>()
        val long = design.parts.filter { it is Limb && slender(it) }.map { it.tag }.filter { it.isNotEmpty() }.distinct()
        for (tag in long.take(3)) out += ActRule(ActWhen.TOUCH, ActKind.BEND, target = tag, amount = 30f, secs = 0.1f)
        out += forBox(body, whole = out.isEmpty())
        return out
    }

    /** The answer of one box: what is slender bends, what is heavy shakes, what is small hops. */
    fun forBox(box: ActBox, whole: Boolean = true): List<ActRule> {
        val rule = when {
            box.size(1) > 1.8f * maxOf(box.size(0), box.size(2)) -> ActRule(ActWhen.TOUCH, ActKind.BEND, amount = 18f, secs = 0.1f)
            // A twist about its own upright cannot be seen on a round thing: it rocks sideways on its foot.
            box.radius > 0.9f -> ActRule(
                ActWhen.TOUCH, ActKind.SHAKE, amount = 7f, speed = 0.6f, secs = 0f, axis = ActAxis.Z, hinge = ActHinge.BOTTOM,
            )
            box.radius > 0.35f -> ActRule(ActWhen.TOUCH, ActKind.SWELL, amount = 0.12f, speed = 1.6f, secs = 0f)
            else -> ActRule(ActWhen.TOUCH, ActKind.SLIDE, amount = 0.2f, speed = 2f, secs = 0f)
        }
        return if (whole) listOf(rule) else emptyList()
    }

    private fun slender(l: Limb): Boolean {
        val n = l.nodes.size / 4
        if (n < 2) return false
        var length = 0f
        var thick = 0f
        for (i in 0 until n) {
            thick += l.nodes[i * 4 + 3]
            if (i > 0) {
                val dx = l.nodes[i * 4] - l.nodes[i * 4 - 4]
                val dy = l.nodes[i * 4 + 1] - l.nodes[i * 4 - 3]
                val dz = l.nodes[i * 4 + 2] - l.nodes[i * 4 - 2]
                length += sqrt(dx * dx + dy * dy + dz * dz)
            }
        }
        return length > 6f * thick / n
    }
}

/** Triangles of one tagged part, a hair above its surface, that light up or take a colour. */
class ActShell(
    val rule: Int,
    /** Which of the plan's meshes it was cut from. */
    val mesh: Int,
    val positions: FloatArray,
    val indices: IntArray,
    /** The vertex of that mesh each shell vertex came from. */
    val source: IntArray,
)

/**
 * Everything about the subject's rules that can be worked out before it stands (IW-43). [meshes] holds the vertex places of
 * every mesh of the sculpture; the outline meshes are marked in [outline] and get no shell.
 */
class SubjectActPlan private constructor(
    val rules: List<ActRule>,
    val parts: SubjectParts,
    val motions: List<ActMotion>,
    private val weights: List<Array<FloatArray>>,
    val shells: List<ActShell>,
) {
    /** Changes [points], the current places of mesh [mesh], by the value of every rule. [from] maps a shell's vertices. */
    fun deform(mesh: Int, points: FloatArray, value: (Int) -> Float, from: IntArray? = null) {
        for (i in rules.indices) {
            if (!ActMotion.moves(rules[i].kind)) continue
            val v = value(i)
            if (v == 0f) continue
            val w = weights[i][mesh]
            val motion = motions[i]
            // A part that goes round goes as one piece: a share of a full turn would wind the seam into a spiral.
            val whole = ActPlayer.isSpin(rules[i])
            for (p in 0 until points.size / 3) {
                val share = w[from?.get(p) ?: p]
                motion.apply(points, p * 3, v, if (!whole) share else if (share > 0.5f) 1f else 0f)
            }
        }
    }

    /** The centre of what rule [i] acts on. */
    fun centre(i: Int): FloatArray = motions[i].box.let { floatArrayOf(it.cx, it.cy, it.cz) }

    fun size(i: Int): Float = motions[i].box.radius

    companion object {
        /** At most this many parts can light or take a colour; each is one more draw call. */
        const val MAX_SHELLS = 4
        private const val SHELL_GAP = 0.015f
        private const val REPEATS = 5f

        /** The design's own rules, or those of its shape when it has neither rules nor steps for a touch. */
        fun of(design: FormDesign, meshes: List<FloatArray>, indices: List<IntArray>, outline: BooleanArray): SubjectActPlan? {
            val boxes = meshes.mapNotNull { ActBox.of(it) }
            if (boxes.isEmpty()) return null
            val body = ActBox(
                boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.minOf { it.minZ },
                boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY }, boxes.maxOf { it.maxZ },
            )
            val parts = SubjectParts(design)
            val own = design.life?.rules.orEmpty()
            val said = own.ifEmpty { if (design.life?.touch.isNullOrEmpty()) ShapeActs.of(design, body) else emptyList() }
            // What is not alive has nothing else: it does its near things again and again while they stay (IW-73).
            val asked = if (CreatureLife.isAlive(design)) said else said.map {
                if (it.on == ActWhen.NEAR && it.every == 0f && !it.stay) it.copy(every = REPEATS) else it
            }
            if (asked.isEmpty()) return null
            val byTag = HashMap<String, Array<FloatArray>>()
            val rules = ArrayList<ActRule>()
            val motions = ArrayList<ActMotion>()
            val weights = ArrayList<Array<FloatArray>>()
            val kept = HashMap<Int, Int>()
            for ((index, rule) in asked.withIndex()) {
                val w = byTag.getOrPut(rule.target) { Array(meshes.size) { parts.weights(meshes[it], rule.target) } }
                // The box of what moves; a part that the surface swallowed whole cannot act.
                val inside = meshes.indices.mapNotNull { ActBox.of(meshes[it], weight = w[it]) }
                if (inside.isEmpty()) continue
                val box = ActBox(
                    inside.minOf { it.minX }, inside.minOf { it.minY }, inside.minOf { it.minZ },
                    inside.maxOf { it.maxX }, inside.maxOf { it.maxY }, inside.maxOf { it.maxZ },
                )
                val after = if (rule.on == ActWhen.AFTER) kept[rule.after] ?: continue else rule.after
                kept[index] = rules.size
                rules += rule.copy(after = after)
                // The whole thing turns and swells about its own foot.
                motions += ActMotion(rule, box, body.cx, if (rule.target.isEmpty()) body.minY else body.cy, body.cz)
                // A part that spins cannot hand over softly: a vertex half in it would turn half as far and tear the surface.
                weights += if (ActPlayer.isSpin(rule)) Array(w.size) { m -> FloatArray(w[m].size) { if (w[m][it] >= 0.5f) 1f else 0f } } else w
            }
            if (rules.isEmpty()) return null
            joinSpins(rules, motions, weights)
            val shells = ArrayList<ActShell>()
            var made = 0
            for ((i, rule) in rules.withIndex()) {
                if ((rule.kind != ActKind.LIGHT && rule.kind != ActKind.COLOR) || made >= MAX_SHELLS) continue
                var any = false
                for (m in meshes.indices) {
                    if (outline[m]) continue
                    val shell = shell(i, m, meshes[m], indices[m], weights[i][m]) ?: continue
                    shells += shell
                    any = true
                }
                if (any) made++
            }
            return SubjectActPlan(rules, parts, motions, weights, shells)
        }

        /**
         * Parts that spin alike at the same moment and touch one another turn as one, about the first one's pivot:
         * about two pivots the surface between them would be pulled apart. The later rule then moves nothing itself.
         */
        private fun joinSpins(rules: List<ActRule>, motions: List<ActMotion>, weights: ArrayList<Array<FloatArray>>) {
            for (j in rules.indices) {
                val b = rules[j]
                if (!ActPlayer.isSpin(b)) continue
                val i = (0 until j).firstOrNull { i ->
                    val a = rules[i]
                    ActPlayer.isSpin(a) && a.on == b.on && a.part == b.part && a.after == b.after && a.delay == b.delay &&
                        a.amount == b.amount && a.speed == b.speed && motions[i].axis == motions[j].axis &&
                        motions[i].box.touches(motions[j].box)
                } ?: continue
                weights[i] = Array(weights[i].size) { m -> FloatArray(weights[i][m].size) { maxOf(weights[i][m][it], weights[j][m][it]) } }
                weights[j] = Array(weights[j].size) { m -> FloatArray(weights[j][m].size) }
            }
        }

        private fun ActBox.touches(o: ActBox) =
            minX <= o.maxX + SEAM && o.minX <= maxX + SEAM && minY <= o.maxY + SEAM && o.minY <= maxY + SEAM &&
                minZ <= o.maxZ + SEAM && o.minZ <= maxZ + SEAM

        private const val SEAM = 0.15f

        private fun shell(rule: Int, mesh: Int, positions: FloatArray, indices: IntArray, weight: FloatArray): ActShell? {
            val slot = HashMap<Int, Int>()
            val source = ArrayList<Int>()
            val out = ArrayList<Int>()
            var t = 0
            while (t + 2 < indices.size) {
                if (weight[indices[t]] >= 0.5f && weight[indices[t + 1]] >= 0.5f && weight[indices[t + 2]] >= 0.5f) {
                    for (c in 0..2) out += slot.getOrPut(indices[t + c]) { source += indices[t + c]; source.size - 1 }
                }
                t += 3
            }
            if (out.isEmpty()) return null
            val pos = FloatArray(source.size * 3) { positions[source[it / 3] * 3 + it % 3] }
            val normal = FloatArray(pos.size)
            for (f in 0 until out.size / 3) {
                val a = out[f * 3] * 3; val b = out[f * 3 + 1] * 3; val c = out[f * 3 + 2] * 3
                val ux = pos[b] - pos[a]; val uy = pos[b + 1] - pos[a + 1]; val uz = pos[b + 2] - pos[a + 2]
                val vx = pos[c] - pos[a]; val vy = pos[c + 1] - pos[a + 1]; val vz = pos[c + 2] - pos[a + 2]
                val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                for (p in intArrayOf(a, b, c)) { normal[p] += nx; normal[p + 1] += ny; normal[p + 2] += nz }
            }
            for (p in 0 until source.size) {
                val o = p * 3
                val len = sqrt(normal[o] * normal[o] + normal[o + 1] * normal[o + 1] + normal[o + 2] * normal[o + 2])
                if (len > 1e-9f) for (k in 0..2) pos[o + k] += normal[o + k] / len * SHELL_GAP
            }
            return ActShell(rule, mesh, pos, out.toIntArray(), source.toIntArray())
        }
    }
}
