package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Box
import dev.inkweaver.app.form.FormDesign
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A small mesh of its own, with a colour (sRGB with alpha) at each vertex. */
class FlatMesh(val positions: FloatArray, val colors: FloatArray, val indices: IntArray)

/** What stands in and before an opened leaf: the dark inside, the leaf itself and the light on the ground. */
class Doorway(val rule: Int, val inside: FlatMesh, val leaf: FlatMesh, val spill: FlatMesh?)

/** A pane that lights as a whole. */
class Pane(val rule: Int, val mesh: FlatMesh)

/** The dark mouth under a lifted cap: one unit high, its foot at ([x], [bottom], [z]); it grows with the lift. */
class LidGap(val rule: Int, val x: Float, val bottom: Float, val z: Float, val mesh: FlatMesh)

/** A thin box set into a carved hole: a door, a window, a hatch. [thin] is the axis it looks along, [side] outward. */
class Panel(val index: Int, val box: Box, val cut: Ball, val thin: Int, val side: Int)

/**
 * The fused surface cannot be opened: a leaf that turns would only stretch it. So what opens or glows gets meshes of
 * its own, laid just before the painted panel; the wall around the hole hides whatever reaches past it.
 */
object Openings {
    fun recessed(design: FormDesign, body: ActBox): List<Panel> {
        val cuts = design.parts.filterIsInstance<Ball>().filter { it.cut }
        return design.parts.withIndex().mapNotNull { (index, part) ->
            val b = part as? Box ?: return@mapNotNull null
            val h = floatArrayOf(b.half.x, b.half.y, b.half.z)
            val sorted = h.copyOf().apply { sort() }
            if (sorted[1] < 0.04f || sorted[0] >= 0.40f * sorted[1]) return@mapNotNull null
            val thin = if (b.half.z <= b.half.x && b.half.z <= b.half.y) 2 else if (b.half.x <= b.half.y) 0 else 1
            // A slab that lies on the ground is a step or a foundation, never an opening.
            if (thin == 1 && (b.center.y - b.half.y) <= body.minY + 0.15f) return@mapNotNull null
            val cut = cuts.firstOrNull { c ->
                b.half.x <= c.radii.x + 0.08f && b.half.y <= c.radii.y + 0.08f && b.half.z <= c.radii.z + 0.08f &&
                    abs(b.center.x - c.center.x) <= c.radii.x * 0.65f + 0.08f &&
                    abs(b.center.y - c.center.y) <= c.radii.y * 0.65f + 0.08f &&
                    abs(b.center.z - c.center.z) <= c.radii.z + b.half.z + 0.14f
            } ?: return@mapNotNull null
            val out = floatArrayOf(b.center.x - body.cx, b.center.y - body.cy, b.center.z - body.cz)[thin]
            Panel(index, b, cut, thin, if (out >= 0f) 1 else -1)
        }
    }

    /**
     * The box a leaf turns in, so that its hinge is on its own edge. Height plays no part in a swing about the upright,
     * but a tall door must not read as a pole, whose end would be at its top: the box is cut to a flat, squarish one.
     */
    fun leafBox(p: Panel): ActBox {
        val c = floatArrayOf(p.box.center.x, p.box.center.y, p.box.center.z)
        val h = floatArrayOf(p.box.half.x, p.box.half.y, p.box.half.z)
        if (p.thin != 1) {
            val wide = h[2 - p.thin]
            h[1] = minOf(h[1], wide * 2f)
            h[p.thin] = minOf(h[p.thin], wide * 0.3f)
        }
        return ActBox(c[0] - h[0], c[1] - h[1], c[2] - h[2], c[0] + h[0], c[1] + h[1], c[2] + h[2])
    }

    fun doorway(rule: Int, p: Panel, design: FormDesign, ground: Float): Doorway {
        val f = Frame(p)
        val front = f.front + GAP
        val hole = f.columns(1.25f)
        val inside = Mesh()
        // Dark at the rim, a soft warm light low in the middle: three rows of each column.
        val lampV = f.v0 - f.hv * 0.25f
        for (i in 0 until hole.size - 1) {
            val a = hole[i]; val b = hole[i + 1]
            val rows = arrayOf(floatArrayOf(a.low, b.low), floatArrayOf(a.clamp(lampV), b.clamp(lampV)), floatArrayOf(a.high, b.high))
            for (r in 0 until 2) {
                inside.quad(
                    f.at(a.u, rows[r][0], front), glow(f, a.u, rows[r][0], lampV),
                    f.at(b.u, rows[r][1], front), glow(f, b.u, rows[r][1], lampV),
                    f.at(b.u, rows[r + 1][1], front), glow(f, b.u, rows[r + 1][1], lampV),
                    f.at(a.u, rows[r + 1][0], front), glow(f, a.u, rows[r + 1][0], lampV),
                )
            }
        }
        val wood = leafColor(design, p)
        val thick = (f.hn * 1.4f).coerceIn(0.05f, 0.1f)
        val back = front + GAP * 0.5f
        val face = back + thick
        val leaf = Mesh()
        val shape = f.columns(1f)
        val edge = shade(wood, 0.55f)
        for (i in 0 until shape.size - 1) {
            val a = shape[i]; val b = shape[i + 1]
            // Upright boards in two near tones.
            val tone = shade(wood, if ((i * BOARDS / (shape.size - 1)) % 2 == 0) 1f else 0.9f)
            val inner = mix(wood, floatArrayOf(1f, 0.72f, 0.4f, 1f), 0.35f)
            leaf.flat(f.at(a.u, a.low, face), f.at(b.u, b.low, face), f.at(b.u, b.high, face), f.at(a.u, a.high, face), tone)
            leaf.flat(f.at(a.u, a.low, back), f.at(b.u, b.low, back), f.at(b.u, b.high, back), f.at(a.u, a.high, back), inner)
            leaf.flat(f.at(a.u, a.high, back), f.at(b.u, b.high, back), f.at(b.u, b.high, face), f.at(a.u, a.high, face), edge)
            leaf.flat(f.at(a.u, a.low, back), f.at(b.u, b.low, back), f.at(b.u, b.low, face), f.at(a.u, a.low, face), edge)
        }
        for (c in listOf(shape.first(), shape.last())) {
            leaf.flat(f.at(c.u, c.low, back), f.at(c.u, c.high, back), f.at(c.u, c.high, face), f.at(c.u, c.low, face), edge)
        }
        val knob = minOf(f.hu, f.hv) * 0.1f
        val ku = f.u0 + f.hu * 0.6f
        leaf.flat(
            f.at(ku - knob, f.v0, face + GAP), f.at(ku, f.v0 - knob, face + GAP),
            f.at(ku + knob, f.v0, face + GAP), f.at(ku, f.v0 + knob, face + GAP),
            floatArrayOf(0.86f, 0.66f, 0.26f, 1f),
        )
        return Doorway(rule, inside.build(), leaf.build(), if (p.thin == 1) null else spill(f, design, ground))
    }

    fun pane(rule: Int, panels: List<Panel>): Pane {
        val mesh = Mesh()
        for (p in panels) {
            val f = Frame(p)
            val d = f.front + GAP
            val shape = f.columns(1.25f)
            val edge = floatArrayOf(1f, 0.77f, 0.37f, 1f)
            val heart = floatArrayOf(1f, 0.92f, 0.66f, 1f)
            for (i in 0 until shape.size - 1) {
                val a = shape[i]; val b = shape[i + 1]
                val am = a.clamp(f.v0); val bm = b.clamp(f.v0)
                val ah = mix(heart, edge, abs(a.u - f.u0) / f.hu); val bh = mix(heart, edge, abs(b.u - f.u0) / f.hu)
                mesh.quad(f.at(a.u, a.low, d), edge, f.at(b.u, b.low, d), edge, f.at(b.u, bm, d), bh, f.at(a.u, am, d), ah)
                mesh.quad(f.at(a.u, am, d), ah, f.at(b.u, bm, d), bh, f.at(b.u, b.high, d), edge, f.at(a.u, a.high, d), edge)
            }
        }
        return Pane(rule, mesh.build())
    }

    fun lidGap(rule: Int, x: Float, bottom: Float, z: Float, radius: Float): LidGap {
        val mesh = Mesh()
        val dark = floatArrayOf(0.11f, 0.06f, 0.03f, 1f)
        val rim = floatArrayOf(0.34f, 0.17f, 0.08f, 1f)
        for (i in 0 until ROUND) {
            val a = i * TAU / ROUND; val b = (i + 1) * TAU / ROUND
            val ax = cos(a) * radius; val az = sin(a) * radius
            val bx = cos(b) * radius; val bz = sin(b) * radius
            mesh.quad(floatArrayOf(ax, 0f, az), rim, floatArrayOf(bx, 0f, bz), rim, floatArrayOf(bx, 1f, bz), dark, floatArrayOf(ax, 1f, az), dark)
        }
        return LidGap(rule, x, bottom, z, mesh.build())
    }

    /** Light from the opening on whatever lies before it: the ground, and any step or slab below the sill. */
    private fun spill(f: Frame, design: FormDesign, ground: Float): FlatMesh {
        val sill = f.v0 - f.hv
        val reach = maxOf(f.hv * 3.5f, 1f) + maxOf(sill - ground, 0f)
        val slabs = design.parts.filterIsInstance<Box>().filter { it !== f.box && it.center.y + it.half.y <= sill + 0.2f }
        fun height(x: Float, z: Float): Float = slabs.fold(ground) { top, s ->
            if (abs(x - s.center.x) <= s.half.x && abs(z - s.center.z) <= s.half.z) maxOf(top, s.center.y + s.half.y) else top
        } + 0.02f
        val mesh = Mesh()
        val across = floatArrayOf(-1f, -0.6f, 0f, 0.6f, 1f)
        fun point(i: Int, j: Int): Pair<FloatArray, FloatArray> {
            val t = i / STEPS.toFloat()
            val p = f.at(f.u0 + across[j] * f.hu * (1.15f + 1.3f * t), f.v0, f.front + GAP + reach * t)
            p[1] = height(p[0], p[2])
            val alpha = 0.8f * (1f - t) * (1f - t * 0.4f) * (if (abs(across[j]) >= 1f) 0f else 1f)
            return p to floatArrayOf(1f, 0.74f, 0.36f, alpha)
        }
        for (i in 0 until STEPS) for (j in 0 until across.size - 1) {
            val a = point(i, j); val b = point(i, j + 1); val c = point(i + 1, j + 1); val d = point(i + 1, j)
            mesh.quad(a.first, a.second, b.first, b.second, c.first, c.second, d.first, d.second)
        }
        return mesh.build()
    }

    private fun glow(f: Frame, u: Float, v: Float, lampV: Float): FloatArray {
        val du = (u - f.u0) / f.hu; val dv = (v - lampV) / (f.hv * 1.1f)
        val t = sqrt(du * du + dv * dv).coerceIn(0f, 1f)
        return mix(floatArrayOf(0.86f, 0.5f, 0.2f, 1f), floatArrayOf(0.13f, 0.06f, 0.03f, 1f), sqrt(t))
    }

    /** The leaf's own colour, else the accent; always darker than the wall around it. */
    private fun leafColor(design: FormDesign, p: Panel): FloatArray {
        fun rgba(c: Int) = floatArrayOf(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f, 1f)
        fun light(c: FloatArray) = c[0] * 0.3f + c[1] * 0.6f + c[2] * 0.1f
        val own = rgba(p.box.color ?: design.skin.accent)
        val limit = light(rgba(design.skin.tint)) * 0.62f
        return if (light(own) <= limit || light(own) <= 0.001f) own else shade(own, limit / light(own))
    }

    private fun shade(c: FloatArray, k: Float) = floatArrayOf(c[0] * k, c[1] * k, c[2] * k, c[3])
    private fun mix(a: FloatArray, b: FloatArray, t: Float) = FloatArray(4) { a[it] + (b[it] - a[it]) * t.coerceIn(0f, 1f) }

    private class Column(val u: Float, val low: Float, val high: Float) {
        fun clamp(v: Float) = v.coerceIn(low, high)
    }

    /** The panel's own axes: [u] across, [v] up, depth outward from the panel's middle. */
    private class Frame(p: Panel) {
        val box = p.box
        private val thin = p.thin
        private val side = p.side
        private val au = if (thin == 0) 2 else 0
        private val av = if (thin == 1) 2 else 1
        private val c = floatArrayOf(box.center.x, box.center.y, box.center.z)
        private val half = floatArrayOf(box.half.x, box.half.y, box.half.z)
        private val cutC = floatArrayOf(p.cut.center.x, p.cut.center.y, p.cut.center.z)
        private val cutR = floatArrayOf(p.cut.radii.x, p.cut.radii.y, p.cut.radii.z)
        val u0 = c[au]
        val v0 = c[av]
        val hu = half[au]
        val hv = half[av]
        val hn = half[thin]
        /** Depth of the panel's front face, measured outward from the panel's middle. */
        val front = hn

        /** The hole's outline, no more than [grow] times the panel: columns from one side to the other. */
        fun columns(grow: Float): List<Column> {
            val ru = cutR[au]; val rv = cutR[av]
            val left = maxOf(u0 - hu * grow, cutC[au] - ru)
            val right = minOf(u0 + hu * grow, cutC[au] + ru)
            return (0..ACROSS).map { i ->
                // Closer together at the sides, where the outline bends.
                val u = left + (right - left) * (0.5f - 0.5f * cos(PI_F * i / ACROSS))
                val k = ((u - cutC[au]) / ru).coerceIn(-1f, 1f)
                val s = rv * sqrt(1f - k * k)
                val low = maxOf(v0 - hv * grow, cutC[av] - s)
                val high = minOf(v0 + hv * grow, cutC[av] + s)
                Column(u, minOf(low, high), high)
            }
        }

        fun at(u: Float, v: Float, depth: Float): FloatArray {
            val p = FloatArray(3)
            p[au] = u; p[av] = v; p[thin] = c[thin] + side * depth
            if (box.yaw != 0f) {
                val a = box.yaw * (PI_F / 180f)
                val x = p[0] - c[0]; val z = p[2] - c[2]
                p[0] = c[0] + x * cos(a) + z * sin(a)
                p[2] = c[2] - x * sin(a) + z * cos(a)
            }
            return p
        }
    }

    private class Mesh {
        private val positions = ArrayList<Float>()
        private val colors = ArrayList<Float>()
        private val indices = ArrayList<Int>()
        fun quad(a: FloatArray, ca: FloatArray, b: FloatArray, cb: FloatArray, c: FloatArray, cc: FloatArray, d: FloatArray, cd: FloatArray) {
            val n = positions.size / 3
            for (p in arrayOf(a, b, c, d)) for (v in p) positions += v
            for (k in arrayOf(ca, cb, cc, cd)) for (v in k) colors += v
            for (i in intArrayOf(0, 1, 2, 0, 2, 3)) indices += n + i
        }
        fun flat(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, color: FloatArray) = quad(a, color, b, color, c, color, d, color)
        fun build() = FlatMesh(positions.toFloatArray(), colors.toFloatArray(), indices.toIntArray())
    }

    private const val GAP = 0.012f
    private const val ACROSS = 16
    private const val BOARDS = 4
    private const val ROUND = 20
    private const val STEPS = 10
    private const val PI_F = 3.1415927f
    private const val TAU = 6.2831855f
}
