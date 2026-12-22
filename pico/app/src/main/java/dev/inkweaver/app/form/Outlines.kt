package dev.inkweaver.app.form

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One closed shape that a person drew with several strokes. */
internal class Outline(
    /** The closed line, x and y pairs. The last point joins the first. */
    val ring: FloatArray,
    /** Where the pieces of the ring begin. The step to such a point from the one before bridges a gap. */
    val starts: IntArray,
    /** Strokes that run along the ring from end to end. A stroke that the shape only rests on is not listed. */
    val members: IntArray,
    /** Ends of the members that stick out past a join. */
    val tails: List<FloatArray>,
)

/**
 * Finds outlines made of two to six strokes.
 *
 * A ring of strokes counts as an outline when every stroke is used nearly from end to end. One more stroke may
 * serve as a base that both ends of the ring rest on, like the body under an ear. All gaps must be small next to
 * the size and the width of the ring itself. Everything is measured on the lines, so neither the grid nor the
 * number of points matters, and a stroke elsewhere has no influence.
 */
internal object Outlines {
    /**
     * Longest gap, as a share of the ring's longest extent and of its mean width. A hand slips by much the same
     * distance whatever it draws, so the share of the extent halves at [LARGE] metres.
     */
    private const val GAP_OF_EXTENT = 0.22f
    private const val LARGE = 5f
    private const val GAP_OF_WIDTH = 0.8f

    /** A gap is never longer than this share of the shorter stroke beside it. */
    private const val REACH = 0.6f

    /** All gaps of a ring together, compared with the longest single gap allowed. */
    private const val ALL_GAPS = 2.4f

    /** How much of a stroke may stick out past a join. */
    private const val TAIL = 0.3f

    /** The same for long chains on a solid base. Keeps the space between legs and a ground line open. */
    private const val SHORT_TAIL = 0.1f
    private const val MAX_STROKES = 6
    private const val SIDE = 2

    /** These bound the search in a dense scribble. All limits are local to one stroke: joins, tries and results. */
    private const val JOINS = 4
    private const val TRIES = 40
    private const val RESULTS = 2
    private const val ROWS = 64

    private class Line(val points: FloatArray, val closed: Boolean) {
        val count = points.size / 2
        val at = FloatArray(count)
        val length: Float
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE
        var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE

        init {
            for (i in 0 until count) {
                val x = points[i * 2]; val y = points[i * 2 + 1]
                if (i > 0) at[i] = at[i - 1] + hypot(x - points[i * 2 - 2], y - points[i * 2 - 1])
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
            }
            length = at[count - 1]
        }

        fun near(o: Line, d: Float) = x0 - d < o.x1 && o.x0 - d < x1 && y0 - d < o.y1 && o.y0 - d < y1

        /** Adds the points from [a] to [b], both lengths along the line, in that direction. */
        fun copy(a: Float, b: Float, out: FloatList) {
            point(a, out)
            if (a < b) { for (i in 0 until count) if (at[i] > a && at[i] < b) { out.add(points[i * 2]); out.add(points[i * 2 + 1]) } }
            else for (i in count - 1 downTo 0) if (at[i] < a && at[i] > b) { out.add(points[i * 2]); out.add(points[i * 2 + 1]) }
            point(b, out)
        }

        private fun point(s: Float, out: FloatList) {
            var i = 0
            while (i < count - 2 && at[i + 1] < s) i++
            val span = at[i + 1] - at[i]
            val t = if (span > 0f) ((s - at[i]) / span).coerceIn(0f, 1f) else 0f
            out.add(points[i * 2] + (points[i * 2 + 2] - points[i * 2]) * t)
            out.add(points[i * 2 + 1] + (points[i * 2 + 3] - points[i * 2 + 1]) * t)
        }
    }

    /** Joins one end of a stroke, at [from], to another stroke at [to]. [end] is the end met there, or [SIDE]. */
    private class Join(val line: Int, val end: Int, val from: Float, val to: Float, val gap: Float, val cost: Float)

    /**
     * @param lines one array of x, y pairs per stroke, in metres.
     * @param closed strokes that already close on themselves. They can only be a base.
     */
    fun find(lines: List<FloatArray>, closed: BooleanArray, cancel: CancelCheck): List<Outline> {
        if (lines.size < 2) return emptyList()
        return Search(
            lines.mapIndexed { i, p ->
                when {
                    closed[i] -> Line(p + floatArrayOf(p[0], p[1]), true)
                    p.size == 2 -> Line(p + p, false)
                    else -> Line(p, false)
                }
            },
            cancel,
        ).run()
    }

    /** Longest extent in any direction. */
    fun extent(points: FloatArray): Float = (0 until 12).maxOf { k ->
        val c = cos(k * PI / 12).toFloat(); val s = sin(k * PI / 12).toFloat()
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (i in points.indices step 2) {
            val d = points[i] * c + points[i + 1] * s
            lo = min(lo, d); hi = max(hi, d)
        }
        hi - lo
    }

    private class Search(val lines: List<Line>, val cancel: CancelCheck) {
        /** Indexed by stroke * 2 + end. */
        val joins = Array(lines.size * 2) { ArrayList<Join>() }
        val rests = Array(lines.size * 2) { ArrayList<Join>() }
        val solid = BooleanArray(lines.size) { lines[it].closed }
        val found = LinkedHashMap<List<Int>, Outline>()
        var tries = 0
        var results = 0

        fun run(): List<Outline> {
            for (a in lines.indices) {
                cancel.check()
                if (!usable(a)) continue
                for (b in lines.indices) if (a != b && lines[b].length > 1e-3f) {
                    val reach = REACH * min(lines[a].length, lines[b].length)
                    if (lines[a].near(lines[b], reach)) for (end in 0..1) connect(a, end, b, reach)
                }
            }
            for (list in joins + rests) {
                list.sortBy { it.cost }
                while (list.size > JOINS) list.removeAt(list.lastIndex)
            }
            // Complete rings first, because a base that is part of one counts as solid.
            for (onBase in listOf(false, true)) {
                val before = found.size
                for (s in lines.indices) if (usable(s)) {
                    cancel.check()
                    tries = TRIES
                    results = RESULTS
                    // Both ends can start a chain. Each chain is found from either side and kept once.
                    if (onBase) for (end in 0..1) for (rest in rests[s * 2 + end]) chain(Chain(s, end, rest))
                    else chain(Chain(s, 0, null))
                }
                if (!onBase) found.values.drop(before).forEach { o -> o.members.forEach { solid[it] = true } }
            }
            return found.values.toList()
        }

        fun usable(i: Int) = !lines[i].closed && lines[i].length > 1e-3f

        /** The best way to join [end] of stroke [a] to each end of [b], and to any part of [b]. */
        fun connect(a: Int, end: Int, b: Int, reach: Float) {
            val s = lines[a]; val t = lines[b]
            val tip = if (end == 0) 0f else s.length
            val best = arrayOfNulls<Join>(3)
            fun offer(from: Float, to: Float, space: Float) {
                val out = abs(from - tip)
                if (out > TAIL * s.length) return
                fun keep(slot: Int, tails: Float) {
                    // Lines that miss each other join less well the more they stick out. Lines that cross do join.
                    val gap = if (space > 0f) space + tails / 2 else 0f
                    val cost = space + tails / 4
                    if (gap <= reach && best[slot].let { it == null || cost < it.cost }) best[slot] = Join(b, slot, from, to, gap, cost)
                }
                keep(SIDE, out)
                if (t.closed) return
                for (e in 0..1) {
                    val past = if (e == 0) to else t.length - to
                    if (past <= TAIL * t.length) keep(e, out + past)
                }
            }
            // The tip against all of the other line. The best point is kept for every part of it.
            val k = if (end == 0) 0 else (s.count - 1) * 2
            for (j in 0 until t.count - 1) nearest(s.points[k], s.points[k + 1], t, j) { to, gap -> offer(tip, to, gap) }
            // The other line's tips against this tail.
            if (!t.closed) for (e in 0..1) {
                val m = if (e == 0) 0 else (t.count - 1) * 2
                val to = if (e == 0) 0f else t.length
                for (i in 0 until s.count - 1) if (inTail(s, i, end)) nearest(t.points[m], t.points[m + 1], s, i) { from, gap -> offer(from, to, gap) }
            }
            if (s.near(t, 0f)) for (i in 0 until s.count - 1) if (inTail(s, i, end)) for (j in 0 until t.count - 1) {
                cross(s, i, t, j) { from, to -> offer(from, to, 0f) }
            }
            for (e in 0..1) best[e]?.let { joins[a * 2 + end].add(it) }
            best[SIDE]?.let { rests[a * 2 + end].add(it) }
        }

        fun inTail(s: Line, i: Int, end: Int) =
            if (end == 0) s.at[i] <= TAIL * s.length else s.at[i + 1] >= (1 - TAIL) * s.length

        inline fun nearest(x: Float, y: Float, t: Line, j: Int, found: (Float, Float) -> Unit) {
            val p = t.points
            val ax = p[j * 2]; val ay = p[j * 2 + 1]
            val dx = p[j * 2 + 2] - ax; val dy = p[j * 2 + 3] - ay
            val u = (((x - ax) * dx + (y - ay) * dy) / max(dx * dx + dy * dy, 1e-12f)).coerceIn(0f, 1f)
            found(t.at[j] + (t.at[j + 1] - t.at[j]) * u, hypot(ax + dx * u - x, ay + dy * u - y))
        }

        inline fun cross(s: Line, i: Int, t: Line, j: Int, found: (Float, Float) -> Unit) {
            val p = s.points; val q = t.points
            val ax = p[i * 2]; val ay = p[i * 2 + 1]; val bx = p[i * 2 + 2]; val by = p[i * 2 + 3]
            val cx = q[j * 2]; val cy = q[j * 2 + 1]; val dx = q[j * 2 + 2]; val dy = q[j * 2 + 3]
            if (max(ax, bx) < min(cx, dx) || max(cx, dx) < min(ax, bx) || max(ay, by) < min(cy, dy) || max(cy, dy) < min(ay, by)) return
            val d = (bx - ax) * (dy - cy) - (by - ay) * (dx - cx)
            if (abs(d) < 1e-12f) return
            val u = ((cx - ax) * (dy - cy) - (cy - ay) * (dx - cx)) / d
            val v = ((cx - ax) * (by - ay) - (cy - ay) * (bx - ax)) / d
            if (u in 0f..1f && v in 0f..1f) found(s.at[i] + (s.at[i + 1] - s.at[i]) * u, t.at[j] + (t.at[j + 1] - t.at[j]) * v)
        }

        /** Strokes joined one after another. [rest] is where the first one touches the base, if there is one. */
        inner class Chain(first: Int, val firstEnd: Int, val rest: Join?) {
            val strokes = intArrayOf(first, 0, 0, 0, 0, 0)
            val enter = FloatArray(MAX_STROKES)
            val leave = FloatArray(MAX_STROKES)
            /** Gap in front of each stroke. */
            val gap = FloatArray(MAX_STROKES)
            var size = 1

            init {
                enter[0] = rest?.from ?: 0f
                gap[0] = rest?.gap ?: 0f
            }
        }

        fun chain(c: Chain, exit: Int = c.strokes[0] * 2 + 1 - c.firstEnd) {
            val last = c.size - 1
            if (c.rest != null) {
                for (r in rests[exit]) if (r.line == c.rest.line && tries > 0) {
                    c.leave[last] = r.from
                    close(c, r.gap, r.to)
                }
            } else if (c.size > 1) {
                for (j in joins[exit]) if (j.line == c.strokes[0] && j.end == c.firstEnd && tries > 0) {
                    c.leave[last] = j.from
                    val start = c.enter[0]
                    c.enter[0] = j.to
                    close(c, j.gap, 0f)
                    c.enter[0] = start
                }
            }
            if (c.size == MAX_STROKES - if (c.rest != null) 1 else 0) return
            for (j in joins[exit]) {
                if (tries <= 0 || results <= 0) return
                if (j.line == c.rest?.line || (0 until c.size).any { c.strokes[it] == j.line }) continue
                c.leave[last] = j.from
                c.strokes[c.size] = j.line
                c.enter[c.size] = j.to
                c.gap[c.size] = j.gap
                c.size++
                chain(c, j.line * 2 + 1 - j.end)
                c.size--
            }
        }

        fun close(c: Chain, lastGap: Float, baseTo: Float) {
            tries--
            // The sorted strokes and the base name a shape, whatever stroke the search began with.
            val base = c.rest?.line ?: -1
            val members = c.strokes.take(c.size).sorted()
            val key = members + base
            // A complete ring needs no base, and does not grow toward a neighbour.
            if (key in found || base >= 0 && (members + -1 in found || (members + base).sorted() + -1 in found)) return
            if (base >= 0 && solid[base] && c.size > 2) for (i in 0 until c.size) {
                val out = lines[c.strokes[i]].length - abs(c.leave[i] - c.enter[i])
                if (out > SHORT_TAIL * lines[c.strokes[i]].length) return
            }
            var all = lastGap
            var longest = lastGap
            for (i in 0 until c.size) { all += c.gap[i]; longest = max(longest, c.gap[i]) }
            // No ring is longer across than half of the way around. This rejects most tries early.
            var around = all + if (base >= 0) lines[base].length else 0f
            for (i in 0 until c.size) around += lines[c.strokes[i]].length
            if (longest > GAP_OF_EXTENT * around / 2) return
            val path = FloatList()
            val starts = IntArray(c.size + if (base >= 0) 1 else 0)
            for (i in 0 until c.size) {
                starts[i] = path.size / 2
                lines[c.strokes[i]].copy(c.enter[i], c.leave[i], path)
            }
            if (base >= 0) starts[c.size] = path.size / 2
            val ring = if (base < 0) path.data.copyOf(path.size) else rest(path, lines[base], baseTo, c.rest!!.to)
            val limit = limit(ring)
            if (longest > limit || all > limit * ALL_GAPS) return
            results--
            found[key] = Outline(
                ring, starts, c.strokes.copyOf(c.size),
                (0 until c.size).flatMap { i ->
                    val s = lines[c.strokes[i]]
                    val a = min(c.enter[i], c.leave[i]); val b = max(c.enter[i], c.leave[i])
                    listOf(0f to a, b to s.length).filter { it.second > it.first }.map { (from, to) ->
                        FloatList(16).also { s.copy(from, to, it) }.let { it.data.copyOf(it.size) }
                    }
                },
            )
        }

        /** Closes a chain along its base. A closed base offers two ways round; the smaller shape is the one added. */
        fun rest(path: FloatList, base: Line, from: Float, to: Float): FloatArray {
            fun ring(vararg way: Float): FloatArray {
                val out = FloatList(path.size + 16)
                for (i in 0 until path.size) out.add(path.data[i])
                for (i in way.indices step 2) base.copy(way[i], way[i + 1], out)
                return out.data.copyOf(out.size)
            }
            val direct = ring(from, to)
            if (!base.closed) return direct
            val around = if (from < to) ring(from, 0f, base.length, to) else ring(from, base.length, 0f, to)
            return if (area(around) < area(direct)) around else direct
        }

        /** The longest gap that still looks closed in this ring. */
        fun limit(ring: FloatArray): Float {
            val extent = extent(ring)
            return min(GAP_OF_EXTENT * extent / (1 + extent / LARGE), GAP_OF_WIDTH * area(ring) / max(extent, 1e-6f))
        }

        /** Area with nonzero winding, so the lobes of a crossed ring add up. */
        fun area(ring: FloatArray): Float {
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
            for (i in 1 until ring.size step 2) { lo = min(lo, ring[i]); hi = max(hi, ring[i]) }
            val step = (hi - lo) / ROWS
            if (step <= 0f) return 0f
            var left = Float.MAX_VALUE
            for (i in ring.indices step 2) left = min(left, ring[i])
            // Every crossing of a row, packed so that sorting orders them by row, then by x. The last bit is the direction.
            var crossings = LongArray(ROWS * 4)
            var count = 0
            val n = ring.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ay = (ring[i * 2 + 1] - lo) / step - 0.5f; val by = (ring[j * 2 + 1] - lo) / step - 0.5f
                if (ay == by) continue
                for (r in max(0, ceil(min(ay, by)).toInt()) until min(ROWS, ceil(max(ay, by)).toInt())) {
                    val x = max(0f, ring[i * 2] + (ring[j * 2] - ring[i * 2]) * (r - ay) / (by - ay) - left)
                    if (count == crossings.size) crossings = crossings.copyOf(count * 2)
                    crossings[count++] = (r.toLong() shl 40) or (x.toRawBits().toLong() shl 1) or (if (by > ay) 1L else 0L)
                }
            }
            crossings.sort(0, count)
            fun x(i: Int) = Float.fromBits((crossings[i] shr 1).toInt() and Int.MAX_VALUE)
            var sum = 0f
            var turn = 0
            for (i in 0 until count - 1) {
                // Each row adds up to zero turns, so nothing carries over to the next.
                turn += if (crossings[i] and 1L == 1L) 1 else -1
                if (turn != 0) sum += x(i + 1) - x(i)
            }
            return sum * step
        }
    }
}
