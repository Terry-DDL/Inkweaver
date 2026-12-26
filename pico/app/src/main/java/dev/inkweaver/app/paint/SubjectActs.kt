package dev.inkweaver.app.paint

import dev.inkweaver.app.form.ActAxis
import dev.inkweaver.app.form.ActHinge
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.Curl
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Line
import dev.inkweaver.app.form.Orb
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.Spike
import dev.inkweaver.app.touch.ActPlayer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Which vertices of the subject belong to which tagged part (IW-43). The sculpture is one fused surface, so the share of
 * a vertex is found from the design: how much nearer it is to the tagged solids than to all the others.
 */
class SubjectParts(design: FormDesign) {
    /** One solid or piece as capsules and triangles, enough to measure how far a point is from its surface. */
    private class Shape(val tag: String, val ref: String, val segments: FloatArray, val triangles: FloatArray) {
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
        for ((idx, p) in design.parts.withIndex()) if (!(p is Ball && p.cut)) shapes += shapeOf(p, "p$idx")
        for ((idx, d) in design.details.withIndex()) shapes += shapeOf(d, "d$idx")
        tags = shapes.map { it.tag }.filter { it.isNotEmpty() }.distinct()
    }

    /** The share, 0 to 1, of each vertex of [positions] in the part [tag]; all 1 for the whole thing (""). */
    fun weights(positions: FloatArray, tag: String): FloatArray {
        val n = positions.size / 3
        if (tag.isEmpty()) return FloatArray(n) { 1f }
        val byRef = tag.startsWith("@")
        val own: List<Shape>
        val rest: List<Shape>
        if (byRef) {
            val refs = tag.substring(1).split(',').toHashSet()
            own = shapes.filter { it.ref in refs }
            rest = shapes.filter { it.ref !in refs }
        } else {
            own = shapes.filter { it.tag == tag }
            rest = shapes.filter { it.tag != tag }
        }
        return FloatArray(n) { v ->
            val x = positions[v * 3]; val y = positions[v * 3 + 1]; val z = positions[v * 3 + 2]
            val mine = own.minOfOrNull { val d = it.distance(x, y, z); if (byRef) abs(d) else d } ?: Float.MAX_VALUE
            if (mine > SOFT) 0f
            else {
                val other = rest.minOfOrNull { val d = it.distance(x, y, z); if (byRef) abs(d) else d } ?: Float.MAX_VALUE
                ((other - mine) / SOFT + 0.5f).coerceIn(0f, 1f)
            }
        }
    }

    /** The tag nearest to a touched point, or "" where nothing is tagged. */
    fun nearest(x: Float, y: Float, z: Float): String =
        shapes.filter { it.tag.isNotEmpty() }.minByOrNull { it.distance(x, y, z) }?.tag.orEmpty()

    private fun shapeOf(p: Part, ref: String): Shape {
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
        return Shape(p.tag, ref, out.toFloatArray(), triangles.toFloatArray())
    }

    private fun shapeOf(d: Detail, ref: String): Shape {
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
        return Shape(d.tag, ref, seg.toFloatArray(), tri.toFloatArray())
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
        if (design.kind == DesignKind.OBJECT) out += objectParts(design, body, includeWholeSpin = !design.effectiveLife().moves)
        out += forBox(body, whole = out.isEmpty())
        return out
    }

    /**
     * Derives general `NEAR` answers for an un-ruled object purely from its 3D geometry and pigment (IW-133):
     * recessed panels open or light up, perched top caps lift, protruding upward spouts or tall flues emit mist,
     * warm bright orbs glow, and flat radial discs turn.
     */
    fun objectParts(design: FormDesign, body: ActBox, includeWholeSpin: Boolean = true): List<ActRule> {
        val out = ArrayList<ActRule>()
        val bodyW = maxOf(body.size(0), body.size(2)).coerceAtLeast(0.1f)
        val bodyH = body.size(1).coerceAtLeast(0.1f)
        val cuts = design.parts.filterIsInstance<Ball>().filter { it.cut }
        val nonCutParts = design.parts.withIndex().filter { (_, p) -> !(p is Ball && p.cut) }
        val usedParts = HashSet<Int>()
        val usedDetails = HashSet<Int>()
        var lightCount = 0

        fun boxAttachedDetails(b: Box): List<Int> {
            val maxH = maxOf(b.half.x, b.half.y, b.half.z)
            return design.details.withIndex().filter { (di, d) ->
                di !in usedDetails && when (d) {
                    is Orb -> d.radius <= maxH * 0.45f &&
                        abs(d.center.x - b.center.x) <= b.half.x + 0.12f &&
                        abs(d.center.y - b.center.y) <= b.half.y + 0.12f &&
                        abs(d.center.z - b.center.z) <= b.half.z + 0.12f
                    else -> false
                }
            }.map { it.index }
        }

        // 1. Flat panels recessed inside carved cavities: ground-reaching leaves swing open, upper apertures light up.
        val recessed = Openings.recessed(design, body).map { Triple(it.index, it.box, it.thin) }
        // Mark all recessed panels used so none can ever fall through into the spinning-wheel rule.
        for ((idx, _, _) in recessed) usedParts += idx
        val floorBand = body.minY + minOf(0.32f, 0.12f * bodyH)
        val openingLeaves = recessed.filter { (_, b, thin) ->
            thin == 1 || (b.center.y - b.half.y) <= floorBand
        }
        val apertures = recessed.filter { it !in openingLeaves }
        for ((idx, b, thin) in openingLeaves.take(2)) {
            val attached = boxAttachedDetails(b)
            usedDetails += attached
            val ref = "@" + (listOf("p$idx") + attached.map { "d$it" }).joinToString(",")
            val (axis, hinge, amount) = when (thin) {
                2 -> Triple(ActAxis.Y, ActHinge.LEFT, if (b.center.z >= body.cz) -98f else 98f)
                0 -> Triple(ActAxis.Y, ActHinge.START, if ((b.center.x >= body.cx) == (b.center.z > body.cz)) 98f else -98f)
                else -> Triple(ActAxis.X, ActHinge.START, -68f)
            }
            out += ActRule(ActWhen.NEAR, ActKind.TURN, target = ref, amount = amount, speed = 0.85f, stay = true, axis = axis, hinge = hinge)
        }
        if (apertures.isNotEmpty()) {
            if (apertures.size <= 2) {
                for ((idx, _, _) in apertures) {
                    out += ActRule(ActWhen.NEAR, ActKind.LIGHT, target = "@p$idx", amount = 1f, speed = 0.9f, stay = true, color = 0xffd27a)
                    lightCount++
                }
            } else {
                val refs = apertures.joinToString(",") { (idx, _, _) -> "p$idx" }
                out += ActRule(ActWhen.NEAR, ActKind.LIGHT, target = "@$refs", amount = 1f, speed = 0.9f, stay = true, color = 0xffd27a)
                lightCount++
            }
        }

        // 2. Perched top cap on a rounded vessel lifts; protruding upward spout or tall upper flue emits mist.
        val mainBall = nonCutParts
            .filter { (idx, p) -> idx !in usedParts && p is Ball }
            .maxByOrNull { (_, p) -> (p as Ball).let { it.radii.x * it.radii.y * it.radii.z } }
        if (mainBall != null) {
            val b = mainBall.value as Ball
            val topOrb = design.details.withIndex().firstOrNull { (di, d) ->
                di !in usedDetails && d is Orb && !d.mirror &&
                    hypot(d.center.x - b.center.x, d.center.z - b.center.z) <= 0.35f * maxOf(b.radii.x, b.radii.z) &&
                    d.center.y >= b.center.y + b.radii.y * 0.85f &&
                    d.center.y - d.radius <= b.center.y + b.radii.y + 0.16f
            }
            if (topOrb != null) {
                usedDetails += topOrb.index
                val lift = (b.radii.y * 0.55f).coerceIn(0.16f, 0.36f)
                out += ActRule(ActWhen.NEAR, ActKind.SLIDE, target = "@d${topOrb.index}", amount = lift, speed = 1.1f, stay = true, axis = ActAxis.Y)
            } else {
                val topPart = nonCutParts.firstOrNull { (idx, p) ->
                    idx != mainBall.index && idx !in usedParts && when (p) {
                        is Ball -> maxOf(p.radii.x, p.radii.z) < 0.65f * maxOf(b.radii.x, b.radii.z) &&
                            p.radii.y < 0.45f * b.radii.y &&
                            hypot(p.center.x - b.center.x, p.center.z - b.center.z) <= 0.35f * maxOf(b.radii.x, b.radii.z) &&
                            p.center.y >= b.center.y + b.radii.y * 0.80f
                        is Box -> maxOf(p.half.x, p.half.z) < 0.65f * maxOf(b.radii.x, b.radii.z) &&
                            p.half.y < 0.45f * b.radii.y &&
                            hypot(p.center.x - b.center.x, p.center.z - b.center.z) <= 0.35f * maxOf(b.radii.x, b.radii.z) &&
                            p.center.y >= b.center.y + b.radii.y * 0.80f
                        else -> false
                    }
                }
                if (topPart != null) {
                    usedParts += topPart.index
                    val lift = (b.radii.y * 0.55f).coerceIn(0.16f, 0.36f)
                    out += ActRule(ActWhen.NEAR, ActKind.SLIDE, target = "@p${topPart.index}", amount = lift, speed = 1.1f, stay = true, axis = ActAxis.Y)
                }
            }
        }
        val spout = nonCutParts.firstOrNull { (idx, p) ->
            idx !in usedParts && p is Limb && !p.mirror && p.move == null && p.nodes.size >= 8 && run {
                val last = p.nodes.size - 4
                val sx = p.nodes[0]; val sy = p.nodes[1]; val sz = p.nodes[2]
                val ex = p.nodes[last]; val ey = p.nodes[last + 1]; val ez = p.nodes[last + 2]
                ey > sy + 0.08f &&
                    hypot(ex - body.cx, ez - body.cz) > hypot(sx - body.cx, sz - body.cz) + 0.12f
            }
        }
        if (spout != null) {
            usedParts += spout.index
            out += ActRule(ActWhen.NEAR, ActKind.STEP, target = "@p${spout.index}", step = LifeAction.MIST, amount = 0.9f, secs = 2.2f, every = 2.5f)
        } else {
            val flue = nonCutParts.firstOrNull { (idx, p) ->
                idx !in usedParts && p is Box &&
                    p.half.y >= 1.4f * maxOf(p.half.x, p.half.z) &&
                    p.center.y + p.half.y >= body.minY + 0.70f * bodyH &&
                    maxOf(p.half.x, p.half.z) <= 0.25f * bodyW
            }
            if (flue != null) {
                val fb = flue.value as Box
                val cap = nonCutParts.firstOrNull { (idx, p) ->
                    idx != flue.index && idx !in usedParts && p is Box &&
                        abs(p.center.x - fb.center.x) <= fb.half.x + 0.15f &&
                        abs(p.center.z - fb.center.z) <= fb.half.z + 0.15f &&
                        p.center.y >= fb.center.y + fb.half.y - 0.12f
                }
                val emitIdx = cap?.index ?: flue.index
                usedParts += flue.index
                cap?.let { usedParts += it.index }
                out += ActRule(ActWhen.NEAR, ActKind.STEP, target = "@p$emitIdx", step = LifeAction.MIST, amount = 0.85f, secs = 2.2f, every = 2.6f)
            }
        }

        // 3. Warm bright exterior orbs (lamps, lanterns, glowing globes) light up on approach.
        val warmOrbs = design.details.withIndex().filter { (di, d) ->
            di !in usedDetails && d is Orb && d.radius >= 0.06f && isWarmLight(d.color)
        }
        val lightOrbs = warmOrbs.filter { (_, d) ->
            val o = d as Orb
            warmOrbs.size >= 2 || o.mirror || o.radius >= 0.16f * bodyW || o.center.y < body.maxY - 0.15f * bodyH
        }
        val lightSlots = (SubjectActPlan.MAX_SHELLS - lightCount).coerceAtLeast(0)
        if (lightOrbs.isNotEmpty() && lightSlots > 0) {
            if (lightOrbs.size <= lightSlots) {
                for ((di, d) in lightOrbs) {
                    usedDetails += di
                    out += ActRule(ActWhen.NEAR, ActKind.LIGHT, target = "@d$di", amount = 1f, speed = 0.9f, stay = true, color = (d as Orb).color)
                    lightCount++
                }
            } else {
                val refs = lightOrbs.map { (di, _) -> usedDetails += di; "d$di" }.joinToString(",")
                val c = (lightOrbs.first().value as Orb).color
                out += ActRule(ActWhen.NEAR, ActKind.LIGHT, target = "@$refs", amount = 1f, speed = 0.9f, stay = true, color = c)
                lightCount++
            }
        } else if (lightCount == 0 && lightSlots > 0 && cuts.isEmpty() && isWarmLight(design.skin.tint) && (body.minY > 0.15f || bodyW < 1.5f)) {
            out += ActRule(ActWhen.NEAR, ActKind.LIGHT, target = "", amount = 0.9f, speed = 0.9f, stay = true, color = design.skin.tint)
            lightCount++
        }

        // 4. Flat radial discs (wheels, rotors, gears) spin around their thin axis on approach.
        for ((idx, p) in nonCutParts) {
            if (idx in usedParts) continue
            val b = p as? Ball ?: continue
            val half = b.radii
            val center = b.center
            val sorted = floatArrayOf(half.x, half.y, half.z).apply { sort() }
            if (sorted[2] < 0.15f || sorted[1] < 0.72f * sorted[2] || sorted[0] > 0.40f * sorted[2]) continue
            val thin = if (half.x <= half.y && half.x <= half.z) 0 else if (half.y <= half.z) 1 else 2
            // Skip flat horizontal ground slabs/bases.
            if (thin == 1 && (center.y - half.y) <= body.minY + 0.15f && nonCutParts.size > 1) continue
            val thinAxis = when (thin) { 0 -> ActAxis.X; 1 -> ActAxis.Y; else -> ActAxis.Z }
            if (nonCutParts.size == 1) {
                if (includeWholeSpin) {
                    usedParts += idx
                    out += ActRule(ActWhen.NEAR, ActKind.TURN, target = "", amount = 360f, speed = 0.85f, stay = false, axis = thinAxis, hinge = ActHinge.CENTER, every = 3.0f)
                }
            } else {
                val spokes = design.details.withIndex().filter { (di, d) ->
                    di !in usedDetails && detailInside(d, center, half, 0.12f)
                }.map { it.index }
                usedParts += idx
                usedDetails += spokes
                val ref = "@" + (listOf("p$idx") + spokes.map { "d$it" }).joinToString(",")
                out += ActRule(ActWhen.NEAR, ActKind.TURN, target = ref, amount = 360f, speed = 0.85f, stay = false, axis = thinAxis, hinge = ActHinge.CENTER, every = 3.0f)
            }
        }
        return out
    }

    private fun isWarmLight(rgb: Int): Boolean {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        return r >= 0.72f && g >= 0.42f && r >= b * 1.25f
    }

    private fun detailInside(d: Detail, c: P3, h: P3, pad: Float): Boolean = when (d) {
        is Orb -> abs(d.center.x - c.x) <= h.x + pad && abs(d.center.y - c.y) <= h.y + pad && abs(d.center.z - c.z) <= h.z + pad
        is Line -> d.points.all { p -> abs(p.x - c.x) <= h.x + pad && abs(p.y - c.y) <= h.y + pad && abs(p.z - c.z) <= h.z + pad }
        else -> false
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
    private val bodyBox: ActBox,
    val doorways: List<Doorway>,
    val panes: List<Pane>,
    val lidGaps: List<LidGap>,
    /** Where rule [n] lets out its steam, when that is not the top of what it acts on: the mouth of a spout. */
    private val mouths: Map<Int, FloatArray>,
) {
    /**
     * Movements a rigid design does not make: what turns on an axle stays on it and does not slide off, and ink with
     * no face moves only as one whole. Their lights, sounds and drops stay.
     */
    var held: Set<Int> = emptySet()
        private set

    private fun hold(design: FormDesign): SubjectActPlan {
        if (!CreatureLife.rigid(design)) return this
        val turning = rules.filter { it.kind == ActKind.TURN }.map { it.target }.toSet()
        held = rules.indices.filter {
            design.kind != DesignKind.OBJECT || rules[it].kind == ActKind.SLIDE && rules[it].target in turning
        }.toSet()
        return this
    }

    /** Changes [points], the current places of mesh [mesh], by the value of every rule. [from] maps a shell's vertices. */
    fun deform(mesh: Int, points: FloatArray, value: (Int) -> Float, from: IntArray? = null) {
        for (i in rules.indices) {
            if (!ActMotion.moves(rules[i].kind) || i in held) continue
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

    /** The top centre of what rule [i] acts on, for rising steam/smoke plumes. */
    fun top(i: Int): FloatArray = mouths[i] ?: motions[i].box.let { floatArrayOf(it.cx, it.maxY, it.cz) }

    /** The way the spout points, seen from the middle (radians about the upright, 0 is +z); null without a spout. */
    val spoutAngle: Float? get() = mouths.values.firstOrNull()?.let { atan2(it[0] - bodyBox.cx, it[2] - bodyBox.cz) }

    fun size(i: Int): Float = motions[i].box.radius

    /** The centre of the whole subject body. */
    val bodyCentre: FloatArray get() = floatArrayOf(bodyBox.cx, bodyBox.cy, bodyBox.cz)

    companion object {
        /** At most this many parts can light or take a colour; each is one more draw call. */
        const val MAX_SHELLS = 4
        private const val SHELL_GAP = 0.015f
        private const val REPEATS = 5f

        /**
         * What goes right round turns about the axle it was made round: the middle of its own solids. The skin's box
         * lies off it where something cuts into the part.
         */
        private fun axled(design: FormDesign, rule: ActRule): ActBox? {
            if (rule.kind != ActKind.TURN || abs(rule.amount) < 360f) return null
            val boxes = design.parts.filter { it.tag == rule.target }.flatMap { part ->
                val (c, r) = when (part) {
                    is Ball -> if (part.cut) return@flatMap emptyList<ActBox>() else part.center to part.radii
                    is Box -> part.center to part.half
                    is Limb -> return null
                }
                (if (part.mirror) listOf(c.z, -c.z) else listOf(c.z)).map { z ->
                    ActBox(c.x - r.x, c.y - r.y, z - r.z, c.x + r.x, c.y + r.y, z + r.z)
                }
            }
            if (boxes.isEmpty()) return null
            return ActBox(
                boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.minOf { it.minZ },
                boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY }, boxes.maxOf { it.maxZ },
            )
        }

        /** The design's own rules, or those of its shape when it has neither rules nor steps for a touch. */
        fun of(
            design: FormDesign, meshes: List<FloatArray>, indices: List<IntArray>, outline: BooleanArray,
            contourBases: List<FloatArray?> = emptyList(),
        ): SubjectActPlan? {
            val boxes = meshes.mapNotNull { ActBox.of(it) }
            if (boxes.isEmpty()) return null
            val body = ActBox(
                boxes.minOf { it.minX }, boxes.minOf { it.minY }, boxes.minOf { it.minZ },
                boxes.maxOf { it.maxX }, boxes.maxOf { it.maxY }, boxes.maxOf { it.maxZ },
            )
            val parts = SubjectParts(design)
            val own = design.life?.rules.orEmpty()
            val hasTouch = !design.life?.touch.isNullOrEmpty()
            val said = own.ifEmpty {
                when {
                    !hasTouch -> ShapeActs.of(design, body)
                    design.kind == DesignKind.OBJECT -> ShapeActs.objectParts(design, body, includeWholeSpin = !design.effectiveLife().moves)
                    else -> emptyList()
                }
            }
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
            val panels = Openings.recessed(design, body).associateBy { it.index }
            val doorways = ArrayList<Doorway>()
            val panes = ArrayList<Pane>()
            val lidGaps = ArrayList<LidGap>()
            val mouths = HashMap<Int, FloatArray>()
            for ((index, rule) in asked.withIndex()) {
                val w = byTag.getOrPut(rule.target) {
                    Array(meshes.size) { parts.weights(contourBases.getOrNull(it) ?: meshes[it], rule.target) }
                }
                // The box of what moves; a part that the surface swallowed whole cannot act.
                val inside = meshes.indices.mapNotNull { ActBox.of(meshes[it], weight = w[it]) }
                if (inside.isEmpty()) continue
                val box = axled(design, rule) ?: ActBox(
                    inside.minOf { it.minX }, inside.minOf { it.minY }, inside.minOf { it.minZ },
                    inside.maxOf { it.maxX }, inside.maxOf { it.maxY }, inside.maxOf { it.maxZ },
                )
                val refs = if (rule.target.startsWith("@")) rule.target.substring(1).split(',') else emptyList()
                // What turns out of a hole is drawn as a leaf of its own; the fused surface stays closed behind it.
                val leaf = if (rule.kind != ActKind.TURN || ActPlayer.isSpin(rule)) null else {
                    val named = if (refs.isNotEmpty()) refs.filter { it.startsWith("p") }.map { it.drop(1).toInt() }
                    else design.parts.indices.filter { rule.target.isNotEmpty() && design.parts[it].tag == rule.target }
                    named.firstNotNullOfOrNull { panels[it] }
                }
                val after = if (rule.on == ActWhen.AFTER) kept[rule.after] ?: continue else rule.after
                kept[index] = rules.size
                rules += rule.copy(after = after)
                // The whole thing turns and swells about its own foot.
                val at = rules.size - 1
                motions += ActMotion(rule, leaf?.let { Openings.leafBox(it) } ?: box, body.cx, if (rule.target.isEmpty()) body.minY else body.cy, body.cz)
                if (leaf != null) doorways += Openings.doorway(at, leaf, design, body.minY)
                if (design.kind == DesignKind.OBJECT && rule.kind == ActKind.SLIDE && rule.axis == ActAxis.Y && rule.amount > 0f && refs.size == 1) {
                    lidGap(at, refs[0], design, meshes, w)?.let { lidGaps += it }
                }
                if (rule.kind == ActKind.STEP && rule.step == LifeAction.MIST && refs.size == 1) {
                    val limb = if (refs[0].startsWith("p")) design.parts.getOrNull(refs[0].drop(1).toInt()) as? Limb else null
                    if (limb != null) limb.nodes.let { n -> mouths[at] = floatArrayOf(n[n.size - 4], n[n.size - 3], n[n.size - 2]) }
                }
                // A spinning part or rigid object leaf/lid cannot hand over softly without tearing or stretching.
                val rigid = ActPlayer.isSpin(rule) ||
                    (rule.target.startsWith("@") && (rule.kind == ActKind.TURN || rule.kind == ActKind.SLIDE))
                if (leaf != null) {
                    // Only what hangs on the leaf (a knob, a wreath) still moves in the fused surface.
                    val hung = refs.filter { it.startsWith("d") }
                    weights += Array(w.size) { m ->
                        if (hung.isEmpty()) FloatArray(w[m].size) else parts.weights(meshes[m], "@" + hung.joinToString(","))
                            .also { h -> for (i in h.indices) h[i] = if (h[i] >= 0.5f) 1f else 0f }
                    }
                } else weights += if (rigid) ownPieces(rule, design, meshes, indices, Array(w.size) { m -> FloatArray(w[m].size) { if (w[m][it] >= 0.5f) 1f else 0f } }) else w
            }
            if (rules.isEmpty()) return null
            joinSpins(rules, motions, weights)
            val shells = ArrayList<ActShell>()
            var made = 0
            for ((i, rule) in rules.withIndex()) {
                if ((rule.kind != ActKind.LIGHT && rule.kind != ActKind.COLOR) || made >= MAX_SHELLS) continue
                // A pane lights up to its frame: its own shape, not a patch cut from the surface.
                val refs = if (rule.target.startsWith("@")) rule.target.substring(1).split(',') else emptyList()
                val glazed = refs.mapNotNull { r -> if (r.startsWith("p")) panels[r.drop(1).toInt()] else null }
                if (glazed.isNotEmpty() && glazed.size == refs.size) {
                    panes += Openings.pane(i, glazed)
                    made++
                    continue
                }
                var any = false
                for (m in meshes.indices) {
                    if (outline[m]) continue
                    val shell = shell(i, m, meshes[m], indices[m], weights[i][m]) ?: continue
                    shells += shell
                    any = true
                }
                if (any) made++
            }
            return SubjectActPlan(rules, parts, motions, weights, shells, body, doorways, panes, lidGaps, mouths).hold(design)
        }

        /** The dark under a cap that lifts: its mouth lies on top of what stays, under where the cap sat. */
        private fun lidGap(rule: Int, ref: String, design: FormDesign, meshes: List<FloatArray>, weight: Array<FloatArray>): LidGap? {
            val n = ref.drop(1).toIntOrNull() ?: return null
            val cap: Any? = if (ref.startsWith("d")) design.details.getOrNull(n) else design.parts.getOrNull(n)
            val (c, low, radius) = when (cap) {
                is Orb -> Triple(cap.center, cap.radius, cap.radius)
                is Ball -> Triple(cap.center, cap.radii.y, minOf(cap.radii.x, cap.radii.z))
                is Box -> Triple(cap.center, cap.half.y, minOf(cap.half.x, cap.half.z))
                else -> return null
            }
            val bottom = c.y - low
            var seat = bottom
            for ((m, pts) in meshes.withIndex()) for (v in 0 until pts.size / 3) {
                if (weight[m][v] >= 0.5f || hypot(pts[v * 3] - c.x, pts[v * 3 + 2] - c.z) > radius) continue
                if (pts[v * 3 + 1] <= c.y) seat = maxOf(seat, pts[v * 3 + 1])
            }
            return Openings.lidGap(rule, c.x, bottom, seat + 0.008f, c.z, radius)
        }

        /**
         * A knob is a closed piece of mesh of its own, set on the pot. Only such pieces rise: whatever of the pot lies
         * near it would otherwise be drawn up into a tube.
         */
        private fun ownPieces(rule: ActRule, design: FormDesign, meshes: List<FloatArray>, indices: List<IntArray>, weight: Array<FloatArray>): Array<FloatArray> {
            val orb = rule.target.takeIf { rule.kind == ActKind.SLIDE && it.startsWith("@d") }
                ?.drop(2)?.toIntOrNull()?.let { design.details.getOrNull(it) as? Orb } ?: return weight
            val own = Array(meshes.size) { m -> piecesWithin(meshes[m], indices[m], orb.center, orb.radius * 1.3f) }
            return if (own.any { mesh -> mesh.any { it > 0f } }) own else weight
        }

        /** 1 for every vertex of a connected piece (seams welded by place) that stays within [reach] of [centre]. */
        private fun piecesWithin(points: FloatArray, indices: IntArray, centre: P3, reach: Float): FloatArray {
            val n = points.size / 3
            val parent = IntArray(n) { it }
            fun root(i: Int): Int {
                var r = i
                while (parent[r] != r) { parent[r] = parent[parent[r]]; r = parent[r] }
                return r
            }
            fun join(a: Int, b: Int) { parent[root(a)] = root(b) }
            val places = HashMap<Triple<Int, Int, Int>, Int>()
            for (v in 0 until n) {
                val key = Triple((points[v * 3] * 2000f).roundToInt(), (points[v * 3 + 1] * 2000f).roundToInt(), (points[v * 3 + 2] * 2000f).roundToInt())
                join(v, places.getOrPut(key) { v })
            }
            for (t in 0 until indices.size / 3) { join(indices[t * 3], indices[t * 3 + 1]); join(indices[t * 3], indices[t * 3 + 2]) }
            val outside = BooleanArray(n)
            for (v in 0 until n) {
                val dx = points[v * 3] - centre.x; val dy = points[v * 3 + 1] - centre.y; val dz = points[v * 3 + 2] - centre.z
                if (dx * dx + dy * dy + dz * dz > reach * reach) outside[root(v)] = true
            }
            return FloatArray(n) { if (outside[root(it)]) 0f else 1f }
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
