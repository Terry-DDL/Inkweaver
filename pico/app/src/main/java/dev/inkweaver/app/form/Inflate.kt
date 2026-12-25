package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Maps the drawing sheet (y down, any unit) to world metres (x centred, y up from the ground).
 * The AI prompt must describe the strokes in these same world coordinates.
 */
class SheetTransform internal constructor(private val scale: Float, private val midX: Float, private val maxY: Float) {
    fun x(sheetX: Float) = (sheetX - midX) * scale
    fun y(sheetY: Float) = (maxY - sheetY) * scale + 0.06f
}

/** The person's own drawing as a solid. [marks] are the ink lines resting on its front surface, and [strokes] are the world-space polylines. */
class InflatedDrawing(
    val body: FormMesh?,
    val marks: FormMesh?,
    val transform: SheetTransform,
    val strokes: List<FloatArray> = emptyList(),
)

/** Turns pen strokes into a rounded solid without any AI. */
object Inflater {
    private const val PAPER = 0xe9e2d2
    private const val INK = 0x1b1714
    private const val MAX_STROKES = 200
    private const val MAX_POINTS = 4000
    private const val MARK_RADIUS = 0.03f
    private const val MARK_SIDES = 7

    /** A single stroke whose ends are this near, or nearer than a share of its length, is closed. */
    private const val CLOSE = 0.22f

    /** Fewest numbers in a closed stroke: a triangle drawn back to its start. */
    private const val TRIANGLE = 8
    private const val WIRE = 0.11f
    private const val RIM = 0.05f

    /**
     * @param strokes one array per pen stroke holding x, y pairs in sheet units, y down.
     * @return null when the sheet has no usable point.
     */
    fun build(
        strokes: List<FloatArray>,
        limits: FormLimits = FormLimits(),
        cancel: CancelCheck = CancelCheck.NEVER,
    ): InflatedDrawing? {
        val sheet = clean(strokes)
        if (sheet.isEmpty()) return null
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE
        var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (s in sheet) for (i in s.indices step 2) {
            x0 = min(x0, s[i]); x1 = max(x1, s[i])
            y0 = min(y0, s[i + 1]); y1 = max(y1, s[i + 1])
        }
        val scale = min(4.4f / max(x1 - x0, 40f), 3.6f / max(y1 - y0, 40f))
        val transform = SheetTransform(scale, (x0 + x1) / 2, y1)
        val lines = sheet.map { s ->
            FloatArray(s.size) { if (it % 2 == 0) transform.x(s[it]) else transform.y(s[it]) }
        }
        val outlines = Outlines.find(lines, BooleanArray(lines.size) { isClosed(lines[it], 0f) }, cancel)
        val halfWidth = (x1 - x0) * scale / 2
        val height = (y1 - y0) * scale

        // Marks may use a third of the budget. The body gets the rest by choosing its grid step.
        val bodyBudget = limits.inflatedTriangles * 2 / 3
        var step = limits.inflateStep
        while (true) {
            cancel.check()
            val sheetGrid = Grid(step, halfWidth, height)
            for ((i, line) in lines.withIndex()) {
                cancel.check()
                if (outlines.none { i in it.members } || isClosed(line, CLOSE)) sheetGrid.draw(line)
            }
            for (m in outlines.flatMap { it.members.asList() }.distinct()) sheetGrid.draw(lines[m], RIM)
            for (o in outlines) {
                cancel.check()
                sheetGrid.draw(o)
            }
            sheetGrid.clean()
            val count = sheetGrid.squares() * 4
            if (count <= bodyBudget) {
                sheetGrid.solve(cancel)
                val body = sheetGrid.mesh(PAPER)
                val marks = marks(lines, outlines, sheetGrid, limits.inflatedTriangles - (body?.triangleCount ?: 0), cancel)
                return InflatedDrawing(body, marks, transform, lines)
            }
            step *= sqrt(count.toFloat() / bodyBudget) * 1.02f
        }
    }

    /** Drops unusable points, then thins very long input evenly. */
    private fun clean(strokes: List<FloatArray>): List<FloatArray> {
        val good = strokes.asSequence().take(MAX_STROKES).map { s ->
            val out = FloatList(max(2, s.size))
            for (i in 0 until s.size / 2) {
                val x = s[i * 2]; val y = s[i * 2 + 1]
                if (x.isFinite() && y.isFinite()) {
                    out.add(x.coerceIn(-1e4f, 1e4f)); out.add(y.coerceIn(-1e4f, 1e4f))
                }
            }
            out.data.copyOf(out.size)
        }.filter { it.isNotEmpty() }.toList()
        val stride = ceil(good.sumOf { it.size / 2 } / MAX_POINTS.toDouble()).toInt()
        if (stride <= 1) return good
        return good.map { s ->
            val last = s.size / 2 - 1
            val n = last / stride + 1 + if (last % stride != 0) 1 else 0
            FloatArray(n * 2) { s[min(it / 2 * stride, last) * 2 + it % 2] }
        }
    }

    private fun isClosed(line: FloatArray, floor: Float): Boolean {
        val gap = hypot(line[0] - line[line.size - 2], line[1] - line[line.size - 1])
        if (line.size < TRIANGLE || gap >= max(floor, length(line) * 0.14f)) return false
        // A stroke longer than a circle of its size winds or waves. Its length then says less about its size.
        val around = Outlines.extent(line) * PI.toFloat()
        return gap < max(floor, 0.14f * around * min(1f, around / length(line)))
    }

    private fun length(line: FloatArray): Float {
        var sum = 0f
        for (i in 2 until line.size step 2) sum += hypot(line[i] - line[i - 2], line[i + 1] - line[i - 1])
        return sum
    }

    /** Paper grid. A square is active when the drawing covers it; nodes touching four active squares can rise. */
    private class Grid(private val step: Float, halfWidth: Float, height: Float) {
        private val nx = ceil((halfWidth * 2 + 0.6f) / step).toInt() + 3
        private val ny = ceil((height + 0.6f) / step).toInt() + 3
        private val ox = -halfWidth - 0.3f - step
        private val oy = -0.24f - step
        private val node = BooleanArray(nx * ny)
        private val square = BooleanArray(nx * ny)
        private val inner = BooleanArray(nx * ny)
        private val rise = FloatArray(nx * ny)

        fun draw(line: FloatArray) {
            val closed = isClosed(line, CLOSE)
            if (closed) fillOutline(line)
            draw(line, if (closed) RIM else WIRE)
        }

        /** Fills a shape made of several strokes. Ends that stick out stay visible, and grow from rim to wire. */
        fun draw(o: Outline) {
            fillOutline(o.ring)
            val n = o.ring.size / 2
            for (b in o.starts) {
                val a = (b + n - 1) % n
                draw(floatArrayOf(o.ring[a * 2], o.ring[a * 2 + 1], o.ring[b * 2], o.ring[b * 2 + 1]), RIM)
            }
            for (tail in o.tails) draw(tail, min(WIRE, RIM + length(tail) * 0.3f))
        }

        fun draw(line: FloatArray, radius: Float) {
            // Half a step wider, because the outer ring of nodes ends up flat.
            val r = radius + step / 2
            for (i in 0 until max(1, line.size / 2 - 1)) {
                val j = min(i + 1, line.size / 2 - 1)
                capsule(line[i * 2], line[i * 2 + 1], line[j * 2], line[j * 2 + 1], r)
            }
        }

        /** Nonzero winding, so self-crossing outlines still fill. */
        private fun fillOutline(line: FloatArray) {
            val turn = IntArray(nx * ny)
            val n = line.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ay = (line[i * 2 + 1] - oy) / step; val by = (line[j * 2 + 1] - oy) / step
                if (ay == by) continue
                val ax = (line[i * 2] - ox) / step; val bx = (line[j * 2] - ox) / step
                for (row in max(0, ceil(min(ay, by)).toInt()) until min(ny, ceil(max(ay, by)).toInt())) {
                    val x = ceil(ax + (bx - ax) * (row - ay) / (by - ay)).toInt().coerceIn(0, nx - 1)
                    turn[x + nx * row] += if (by > ay) 1 else -1
                }
            }
            for (y in 0 until ny) {
                var w = 0
                for (x in 0 until nx) {
                    w += turn[x + nx * y]
                    if (w != 0) node[x + nx * y] = true
                }
            }
        }

        private fun capsule(ax: Float, ay: Float, bx: Float, by: Float, r: Float) {
            val dx = bx - ax; val dy = by - ay
            val inv = 1f / max(dx * dx + dy * dy, 1e-9f)
            val i0 = max(0, floor((min(ax, bx) - r - ox) / step).toInt())
            val i1 = min(nx - 1, ceil((max(ax, bx) + r - ox) / step).toInt())
            val j0 = max(0, floor((min(ay, by) - r - oy) / step).toInt())
            val j1 = min(ny - 1, ceil((max(ay, by) + r - oy) / step).toInt())
            for (j in j0..j1) for (i in i0..i1) {
                val px = ox + i * step - ax; val py = oy + j * step - ay
                val h = ((px * dx + py * dy) * inv).coerceIn(0f, 1f)
                val qx = px - dx * h; val qy = py - dy * h
                if (qx * qx + qy * qy <= r * r) node[i + nx * j] = true
            }
        }

        /**
         * Leaves only squares that touch a rising node, then fills the squares around any shared edge whose
         * two ends would both be flat. The front and back can then meet only along the outline.
         */
        fun clean() {
            for (y in 1 until ny - 2) for (x in 1 until nx - 2) {
                val i = x + nx * y
                square[i] = node[i] && node[i + 1] && node[i + nx] && node[i + nx + 1]
            }
            markInner()
            for (y in 1 until ny - 2) for (x in 1 until nx - 2) {
                val i = x + nx * y
                square[i] = square[i] && (inner[i] || inner[i + 1] || inner[i + nx] || inner[i + nx + 1])
            }
            do {
                var changed = false
                for (y in 2 until ny - 2) for (x in 2 until nx - 2) {
                    val i = x + nx * y
                    if (!square[i]) continue
                    // Edge to the left square, then edge to the square below.
                    if (square[i - 1] && !inner[i] && !inner[i + nx]) { surround(i); changed = true }
                    if (square[i - nx] && !inner[i] && !inner[i + 1]) { surround(i); changed = true }
                }
            } while (changed)
        }

        private fun surround(i: Int) {
            for (s in intArrayOf(i, i - 1, i - nx, i - nx - 1)) square[s] = true
            markInner()
        }

        private fun markInner() {
            for (y in 1 until ny - 1) for (x in 1 until nx - 1) {
                val i = x + nx * y
                inner[i] = square[i] && square[i - 1] && square[i - nx] && square[i - nx - 1]
            }
        }

        fun squares() = square.count { it }

        /** Inflates like a soap film: solves a Poisson equation with the outline held at zero. */
        fun solve(cancel: CancelCheck) {
            val load = step * step * 4
            for (pass in 0 until 420) {
                if (pass % 16 == 0) cancel.check()
                var change = 0f
                for (color in 0..1) for (y in 1 until ny - 1) {
                    var i = 1 + (y + color and 1) + nx * y
                    val end = nx * y + nx - 1
                    while (i < end) {
                        if (inner[i]) {
                            val d = 1.7f * ((rise[i - 1] + rise[i + 1] + rise[i - nx] + rise[i + nx] + load) / 4 - rise[i])
                            rise[i] += d
                            change = max(change, if (d < 0) -d else d)
                        }
                        i += 2
                    }
                }
                if (change < 1e-6f) break
            }
            for (i in rise.indices) rise[i] = sqrt(max(0f, rise[i])) * 1.25f
        }

        fun height(x: Float, y: Float): Float {
            val fx = (x - ox) / step; val fy = (y - oy) / step
            val i = fx.toInt(); val j = fy.toInt()
            if (fx < 0 || fy < 0 || i >= nx - 1 || j >= ny - 1) return 0f
            val u = fx - i; val v = fy - j
            val n = i + nx * j
            val a = rise[n] + (rise[n + 1] - rise[n]) * u
            val b = rise[n + nx] + (rise[n + nx + 1] - rise[n + nx]) * u
            return a + (b - a) * v
        }

        fun mesh(color: Int): FormMesh? {
            val px = FloatArray(nx * ny) { ox + it % nx * step }
            val py = FloatArray(nx * ny) { oy + it / nx * step }
            smoothOutline(px, py)
            val out = MeshBuffer()
            out.color(color)
            val front = IntArray(nx * ny) { -1 }
            val back = IntArray(nx * ny) { -1 }
            val slope = slope()
            val normals = FloatList()
            fun vertex(i: Int, z: Float): Int {
                normals.add(-slope[i * 2]); normals.add(-slope[i * 2 + 1]); normals.add(2 * z)
                return out.vertex(px[i], py[i], z)
            }
            fun vertex(i: Int) {
                if (front[i] >= 0) return
                front[i] = vertex(i, rise[i])
                back[i] = if (inner[i]) vertex(i, -rise[i]) else front[i]
            }
            for (i in square.indices) {
                if (!square[i]) continue
                var a = i; var b = i + 1; var c = i + nx + 1; var d = i + nx
                vertex(a); vertex(b); vertex(c); vertex(d)
                // Split through a rising node, so the diagonal never lies flat on the outline.
                if (!inner[a] && !inner[c]) { val t = a; a = b; b = c; c = d; d = t }
                out.triangle(front[a], front[b], front[c]); out.triangle(front[a], front[c], front[d])
                out.triangle(back[a], back[c], back[b]); out.triangle(back[a], back[d], back[c])
            }
            return out.build(dropDegenerate = false, normals = normals.data)
        }

        /**
         * Gradient of height squared, lightly blurred. The surface is z * z = film(x, y), so its normal is
         * (-gradient, 2 z). That stays smooth at the steep rim, where triangle normals ripple.
         */
        private fun slope(): FloatArray {
            var g = FloatArray(nx * ny * 2)
            fun film(i: Int) = rise[i] * rise[i]
            for (y in 1 until ny - 1) for (x in 1 until nx - 1) {
                val i = x + nx * y
                g[i * 2] = (film(i + 1) - film(i - 1)) / (2 * step)
                g[i * 2 + 1] = (film(i + nx) - film(i - nx)) / (2 * step)
            }
            repeat(2) {
                val b = FloatArray(g.size)
                for (y in 1 until ny - 1) for (x in 1 until nx - 1) for (k in 0..1) {
                    val i = (x + nx * y) * 2 + k
                    val row = nx * 2
                    b[i] = g[i] / 4 + (g[i - 2] + g[i + 2] + g[i - row] + g[i + row]) / 8 +
                        (g[i - row - 2] + g[i - row + 2] + g[i + row - 2] + g[i + row + 2]) / 16
                }
                g = b
            }
            return g
        }

        /** Relaxes the stair-stepped outline along itself. */
        private fun smoothOutline(px: FloatArray, py: FloatArray) {
            val sumX = FloatArray(nx * ny); val sumY = FloatArray(nx * ny); val n = IntArray(nx * ny)
            fun join(a: Int, b: Int) {
                sumX[a] += px[b]; sumY[a] += py[b]; n[a]++
                sumX[b] += px[a]; sumY[b] += py[a]; n[b]++
            }
            repeat(7) {
                sumX.fill(0f); sumY.fill(0f); n.fill(0)
                for (y in 1 until ny - 1) for (x in 1 until nx - 1) {
                    val i = x + nx * y
                    if (square[i] != square[i - 1]) join(i, i + nx)
                    if (square[i] != square[i - nx]) join(i, i + 1)
                }
                for (i in n.indices) if (n[i] > 0) {
                    px[i] = px[i] * 0.4f + sumX[i] / n[i] * 0.6f
                    py[i] = py[i] * 0.4f + sumY[i] / n[i] * 0.6f
                }
            }
        }
    }

    /** Evenly spaced points on the drawn segments themselves, so a mark never leaves the body they outline. */
    private fun trace(m: Mark): FloatArray {
        // A single dot still needs a direction.
        val line = if (m.length > 1e-3f) m.line else floatArrayOf(m.line[0], m.line[1], m.line[0] + 0.03f, m.line[1])
        val total = length(line)
        val out = FloatArray((m.segments + 1) * 3)
        var at = 0
        var before = 0f
        var span = hypot(line[2] - line[0], line[3] - line[1])
        for (i in 0..m.segments) {
            val want = total * i / m.segments
            while (before + span < want && at + 4 < line.size - 1) {
                before += span
                at += 2
                span = hypot(line[at + 2] - line[at], line[at + 3] - line[at + 1])
            }
            val t = if (span > 0f) ((want - before) / span).coerceIn(0f, 1f) else 0f
            for (k in 0..1) out[i * 3 + k] = line[at + k] + (line[at + 2 + k] - line[at + k]) * t
        }
        return out
    }

    /** Evens out height steps where a mark runs along the steep rim, staying on or above the surface nearby. */
    private fun settle(heights: FloatArray) {
        val last = heights.lastIndex
        val source = heights.copyOf()
        for (i in heights.indices) heights[i] = max(source[i], max(source[max(0, i - 1)], source[min(last, i + 1)]))
        repeat(4) {
            var before = heights[0]
            for (i in 1 until last) {
                val here = heights[i]
                heights[i] = (before + 2 * here + heights[i + 1]) / 4
                before = here
            }
        }
    }

    private class Mark(val line: FloatArray, val length: Float, var segments: Int)

    /** Lays short strokes, and strokes that begin on the body, on its front surface. */
    private fun marks(lines: List<FloatArray>, outlines: List<Outline>, grid: Grid, budget: Int, cancel: CancelCheck): FormMesh? {
        val members = outlines.flatMap { it.members.asList() }.toSet()
        val kept = lines.mapIndexedNotNull { i, line ->
            val length = length(line)
            // The height at the start depends on the grid step. Outlines of several strokes do not rely on it,
            // and closed strokes beside them match, so that a head and its body look alike.
            val edge = i in members || isClosed(line, CLOSE) && (members.isNotEmpty() || line.size == TRIANGLE)
            val onBody = edge || length < 1.1f || grid.height(line[0], line[1]) > 0.16f
            if (!onBody) return@mapIndexedNotNull null
            Mark(line, length, min(160, max(line.size * 2 + 6, (length / 0.08f).toInt())))
        }.sortedByDescending { it.length }.toMutableList()
        fun total() = kept.sumOf { Curve.tubeTriangles(it.segments, MARK_SIDES) }
        if (total() > budget) {
            val shrink = budget.toFloat() / total()
            for (m in kept) m.segments = max(3, (m.segments * shrink).toInt() - 1)
        }
        while (kept.isNotEmpty() && total() > budget) kept.removeAt(kept.lastIndex)

        val out = MeshBuffer()
        out.color(INK)
        for ((mi, m) in kept.withIndex()) {
            cancel.check()
            val path = trace(m)
            val heights = FloatArray(m.segments + 1) { grid.height(path[it * 3], path[it * 3 + 1]) }
            settle(heights)
            for (i in heights.indices) path[i * 3 + 2] = heights[i] + 0.014f
            // Calligraphic brush thickness: gentle tapered entry/exit and organic press swell (no blunt stumps, IW-77).
            val phase = mi * 1.73f
            Curve.tube(out, path, MARK_SIDES) { u ->
                val entry = min(1f, u / 0.10f)
                val exit = min(1f, (1f - u) / 0.14f)
                val taper = 0.42f + 0.58f * (entry * exit)
                val press = 0.86f + 0.24f * kotlin.math.sin((u * 5.2f + phase).toDouble()).toFloat()
                (MARK_RADIUS * taper * press).coerceIn(MARK_RADIUS * 0.34f, MARK_RADIUS * 1.08f)
            }
        }
        return out.build(dropDegenerate = true)
    }
}
