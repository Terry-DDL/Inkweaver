package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Gait
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A round place on the ground that a line goes round, in stage metres. */
internal class InkBlock(val x: Float, val z: Float, val radius: Float)

/** A finished or growing line: [points] holds x and z, [STEP] apart; [speeds] is how fast the hand went at each, in m/s. */
internal class InkLine(val points: FloatArray, val speeds: FloatArray) {
    val size get() = points.size / 2
    val length get() = (size - 1) * InkWay.STEP
    fun x(i: Int) = points[i * 2]
    fun z(i: Int) = points[i * 2 + 1]
}

/**
 * The line a hand draws on the ground (IW-251). [begin], [move] and [end] take the place where the pointer or hand ray
 * meets the ground, in stage metres. One line at a time: a new one hands the old one to [fading].
 */
internal class InkWay(
    /** True where the water is too deep for a line. */
    private val deep: (Float, Float) -> Boolean = { _, _ -> false },
) {
    /** The line in hand or last drawn; null before the first and after a tap. */
    var line: InkLine? = null; private set
    var fading: InkLine? = null; private set
    var drawing = false; private set
    /** Counts the lines, so that whoever watches knows a new one from a grown one. */
    var stroke = 0; private set
    /** Counts every change of [line]. */
    var version = 0; private set

    private var blocks: List<InkBlock> = emptyList()
    private val raw = ArrayList<FloatArray>()
    private var rawLength = 0f
    /** Nothing of the stroke in hand is a line yet. */
    private var fresh = false

    /** Starts to draw. [things] stand on the ground; ([personX], [personZ]) are the person's feet. */
    fun begin(x: Float, z: Float, seconds: Float, things: List<InkBlock>, personX: Float, personZ: Float) {
        if (!x.isFinite() || !z.isFinite()) return
        blocks = things + InkBlock(personX, personZ, FEET)
        raw.clear(); rawLength = 0f
        raw.add(floatArrayOf(x, z, seconds))
        drawing = true
        fresh = true
    }

    fun move(x: Float, z: Float, seconds: Float) {
        if (!drawing || !x.isFinite() || !z.isFinite() || rawLength > RAW_MOST) return
        val last = raw.last()
        val d = hypot(x - last[0], z - last[1])
        if (d < JITTER) return
        rawLength += d
        raw.add(floatArrayOf(x, z, seconds))
        val made = made() ?: return
        if (!fresh && line?.points.contentEquals(made.points)) return
        if (fresh) {
            fading = line
            stroke++
            fresh = false
        }
        line = made
        version++
    }

    /** Lets go. Returns the line, or null for a tap. */
    fun end(): InkLine? {
        if (!drawing) return null
        drawing = false
        return if (fresh) null else line
    }

    private fun made(): InkLine? {
        if (rawLength < SHORTEST) return null
        var pts = ArrayList<FloatArray>()
        // The speed of the hand, taken over the last stretch so that one hasty sample does not show.
        var speed = -1f
        pts.add(floatArrayOf(raw[0][0], raw[0][1], 0f))
        for (i in 1 until raw.size) {
            val a = raw[i - 1]; val b = raw[i]
            val d = hypot(b[0] - a[0], b[1] - a[1])
            val v = (d / max(b[2] - a[2], 0.008f)).coerceAtMost(FASTEST)
            speed = if (speed < 0f) v else speed + (v - speed) * min(1f, d / 0.4f)
            val n = max(1, ceil(d / FINE).toInt())
            for (k in 1..n) pts.add(floatArrayOf(a[0] + (b[0] - a[0]) * k / n, a[1] + (b[1] - a[1]) * k / n, speed))
        }
        pts[0][2] = pts[1][2]
        pts = even(pts, keepEnd = true)
        smooth(pts, SMOOTHING)
        repeat(ROUNDS) {
            for (b in blocks) pts = goRound(pts, b)
            // The corners where it left its own way are rounded too.
            pts = even(pts, keepEnd = true).also { smooth(it, SMOOTHING) }
        }
        for (b in blocks) pts = goRound(pts, b)
        val free = even(longestFree(pts)).take(MOST + 1)
        // Re-stepping cuts corners by a hair; whatever still touches a thing or deep water is left out.
        val clean = longestFree(free)
        if ((clean.size - 1) * STEP < SHORTEST - 1e-3f) return null
        return InkLine(
            FloatArray(clean.size * 2) { clean[it / 2][it % 2] },
            FloatArray(clean.size) { clean[it][2] },
        )
    }

    private fun smooth(pts: ArrayList<FloatArray>, passes: Int) = repeat(passes) {
        var before = pts[0]
        for (i in 1 until pts.size - 1) {
            val here = pts[i]; val after = pts[i + 1]
            pts[i] = FloatArray(3) { k -> (before[k] + 2f * here[k] + after[k]) / 4f }
            before = here
        }
    }

    /** Points exactly [STEP] apart along [pts]. */
    private fun even(pts: List<FloatArray>, keepEnd: Boolean = false): ArrayList<FloatArray> {
        val out = ArrayList<FloatArray>()
        if (pts.isEmpty()) return out
        out.add(pts[0])
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            var last = out.last()
            while (hypot(b[0] - last[0], b[1] - last[1]) >= STEP) {
                // Where the segment leaves the circle of one step round the last point.
                val dx = b[0] - a[0]; val dz = b[1] - a[1]
                val fx = a[0] - last[0]; val fz = a[1] - last[1]
                val q = dx * dx + dz * dz
                val p = fx * dx + fz * dz
                val t = ((-p + sqrt(max(0f, p * p - q * (fx * fx + fz * fz - STEP * STEP)))) / q).coerceIn(0f, 1f)
                last = floatArrayOf(a[0] + dx * t, a[1] + dz * t, a[2] + (b[2] - a[2]) * t)
                out.add(last)
            }
        }
        // Between two passes the end stays; only the finished line drops what is short of a step.
        if (keepEnd && out.last() !== pts.last()) out.add(pts.last())
        return out
    }

    /** Leads every stretch that enters [b] round its edge, the shorter way. */
    private fun goRound(pts: ArrayList<FloatArray>, b: InkBlock): ArrayList<FloatArray> {
        val r = b.radius + MARGIN
        fun inside(p: FloatArray) = hypot(p[0] - b.x, p[1] - b.z) < r - 1e-3f
        if (pts.none(::inside)) return pts
        val out = ArrayList<FloatArray>()
        var i = 0
        while (i < pts.size) {
            if (!inside(pts[i])) { out.add(pts[i++]); continue }
            var j = i
            while (j < pts.size && inside(pts[j])) j++
            // A line that begins or ends in the thing is cut there.
            if (i > 0 && j < pts.size) {
                val from = atan2(pts[i - 1][1] - b.z, pts[i - 1][0] - b.x)
                val turn = wrapAngle(atan2(pts[j][1] - b.z, pts[j][0] - b.x) - from)
                val n = max(1, ceil(abs(turn) * r / FINE).toInt())
                for (k in 0..n) {
                    val a = from + turn * k / n
                    out.add(floatArrayOf(b.x + cos(a) * r, b.z + sin(a) * r, pts[i][2]))
                }
            } else for (k in i until j) out.add(pts[k])
            i = j
        }
        return out
    }

    private fun free(x: Float, z: Float) = !deep(x, z) && blocks.none { hypot(x - it.x, z - it.z) < it.radius + MARGIN - SLACK }

    private fun longestFree(pts: List<FloatArray>): List<FloatArray> {
        var from = 0; var best = 0; var bestFrom = 0
        for (i in 0..pts.size) {
            if (i < pts.size && free(pts[i][0], pts[i][1])) continue
            if (i - from > best) { best = i - from; bestFrom = from }
            from = i + 1
        }
        return pts.subList(bestFrom, bestFrom + best)
    }

    companion object {
        const val STEP = 0.2f
        const val SHORTEST = 1f
        const val LONGEST = 12f
        /** Steps in the longest line. */
        const val MOST = 60
        /** Kept clear round the person's feet. */
        const val FEET = 0.6f
        /** Air between the middle of the line and a thing. */
        const val MARGIN = 0.2f
        private const val SLACK = 0.05f
        private const val FINE = 0.05f
        private const val JITTER = 0.02f
        private const val SMOOTHING = 6
        private const val ROUNDS = 3
        private const val FASTEST = 8f
        private const val RAW_MOST = 20f

        /** What stands on the ground, from the laid-out world. */
        fun blocks(items: List<WorldItem>): List<InkBlock> = items.filter { !it.kind.airborne && !it.kind.schooling }
            .map { InkBlock(it.x, it.z, if (it.kind == WorldKind.OLD_TREE) 0.5f else it.core) }

        /** Where a pointer or hand ray meets the ground, within [far] metres; null where it does not. */
        fun onGround(ray: HandRay, land: Land, far: Float = 30f): P3? {
            val d = ray.direction.unit() ?: return null
            var last = 0f
            var t = 0f
            while (t <= far) {
                val p = ray.origin + d * t
                if (p.y <= land.height(p.x, p.z)) {
                    var lo = last; var hi = t
                    repeat(12) {
                        val m = (lo + hi) / 2f
                        val q = ray.origin + d * m
                        if (q.y <= land.height(q.x, q.z)) hi = m else lo = m
                    }
                    val q = ray.origin + d * hi
                    return P3(q.x, land.height(q.x, q.z), q.z)
                }
                last = t
                t += 0.25f
            }
            return null
        }
    }
}

private fun wrapAngle(a: Float): Float {
    var out = a % (2f * PI.toFloat())
    if (out > PI) out -= 2f * PI.toFloat()
    if (out < -PI) out += 2f * PI.toFloat()
    return out
}

/**
 * How a being takes a line (IW-251): to the end nearer to it, along it, and to rest at the end near the person, looking
 * at them. It moves nothing itself: [step] takes where the body really is and answers where it would be a moment later.
 */
internal class InkRun private constructor(
    private val path: FloatArray,
    private val personX: Float, private val personZ: Float,
    private val pace: Float,
    private val turn: Float,
    private val lift: Float,
    private val land: Land,
) {
    /** The next pose: place, heading in radians of atan2(z, x), and speed in m/s. */
    var x = 0f; private set
    var y = 0f; private set
    var z = 0f; private set
    var heading = 0f; private set
    var speed = 0f; private set
    /** The place on the line it makes for, for a motor that steers by itself. */
    var aimX = 0f; private set
    var aimZ = 0f; private set
    var resting = false; private set

    private var at = 0
    private var stuck = 0f
    private var nearest = Float.MAX_VALUE
    private val last = path.size / 2 - 1

    fun step(dtRaw: Float, bodyX: Float, bodyZ: Float, bodyHeading: Float) {
        val dt = dtRaw.coerceIn(0f, 0.05f)
        val before = at
        // It makes for the first point it has not yet come to, one after another: nothing of the line is left out,
        // also where the line crosses itself or comes back. First it goes to the very end.
        while (at < last && dist(at, bodyX, bodyZ) < if (at == 0) ARRIVED else REACH) at++
        // Coming nearer counts as well as passing a point: the way to the line may be long.
        val gap = dist(at, bodyX, bodyZ)
        if (at != before || gap < nearest - 0.1f) { nearest = gap; stuck = 0f } else stuck += dt
        val end = dist(last, bodyX, bodyZ)
        if (!resting && (at == last && end < ARRIVED || stuck > GIVES_UP)) resting = true
        aimX = if (resting) bodyX else path[at * 2]
        aimZ = if (resting) bodyZ else path[at * 2 + 1]
        val want = if (resting) atan2(personZ - bodyZ, personX - bodyX) else atan2(aimZ - bodyZ, aimX - bodyX)
        val off = wrapAngle(want - bodyHeading)
        heading = wrapAngle(bodyHeading + off.coerceIn(-turn * dt, turn * dt))
        // It slows where it has to turn hard, so that it never circles round a point.
        val facing = max(0f, cos(off))
        speed = if (resting) 0f else min(pace * facing * facing, if (at == last) 0.15f + end * 1.5f else pace)
        x = bodyX + cos(heading) * speed * dt
        z = bodyZ + sin(heading) * speed * dt
        y = land.height(x, z) + lift
    }

    private fun dist(i: Int, bx: Float, bz: Float) = hypot(path[i * 2] - bx, path[i * 2 + 1] - bz)

    companion object {
        /**
         * Null for what never leaves its place ([Gait.NONE]). [pace] in m/s and [turn] in rad/s are the body's own;
         * [keepOff] is how near its middle may come to the person, [lift] how high a fish or bird goes above the ground.
         */
        fun of(
            gait: Gait, line: InkLine, bodyX: Float, bodyZ: Float, personX: Float, personZ: Float,
            pace: Float, turn: Float, keepOff: Float = 0f, lift: Float = 0f, land: Land = Land.FLAT,
        ): InkRun? {
            if (gait == Gait.NONE || line.size < 2) return null
            val n = line.size
            val backwards = hypot(line.x(n - 1) - bodyX, line.z(n - 1) - bodyZ) < hypot(line.x(0) - bodyX, line.z(0) - bodyZ)
            val order = ArrayList<Int>(if (backwards) (n - 1 downTo 0).toList() else (0 until n).toList())
            fun fromPerson(i: Int) = hypot(line.x(i) - personX, line.z(i) - personZ)
            // Where it would finish at the far end, it comes back along the line.
            if (fromPerson(order.last()) > fromPerson(order.first()) + 1e-3f) for (i in order.size - 2 downTo 0) order.add(order[i])
            while (order.size > 1 && fromPerson(order.last()) < keepOff) order.removeAt(order.lastIndex)
            val path = FloatArray(order.size * 2) { if (it % 2 == 0) line.x(order[it / 2]) else line.z(order[it / 2]) }
            return InkRun(path, personX, personZ, pace, turn, lift, land)
        }

        private const val REACH = 0.45f
        private const val ARRIVED = 0.3f
        private const val GIVES_UP = 6f
    }
}

/**
 * The shapes of the line as plain arrays: a fixed count of vertices and triangles, so that the mesh is only ever
 * rewritten. The wet ribbon and its dry end come first, then one copy of an open meadow flower at each place.
 */
internal class InkStroke3d(
    /** The flower: x, y, z per vertex, linear r, g, b per vertex, and its triangles. */
    private val bloomAt: FloatArray, private val bloomColor: FloatArray, bloomIndices: IntArray,
    private val land: Land,
) {
    private val bloomVertices = bloomAt.size / 3
    val blooms = min(MOST_BLOOMS, (MOST_TRIANGLES - RIBBON_TRIANGLES) / (bloomIndices.size / 3))
    private val vertices = RIBBON_VERTICES + blooms * bloomVertices
    val positions = FloatArray(vertices * 3)
    /** Linear r, g, b, a per vertex. */
    val colors = FloatArray(vertices * 4)
    val indices: IntArray

    init {
        val out = ArrayList<Int>()
        fun strip(base: Int, rows: Int, wide: Int) {
            for (r in 0 until rows - 1) for (c in 0 until wide - 1) {
                val a = base + r * wide + c
                out.add(a); out.add(a + wide); out.add(a + 1)
                out.add(a + 1); out.add(a + wide); out.add(a + wide + 1)
            }
        }
        strip(0, ROWS, ACROSS)
        for (h in 0 until HAIRS) strip(ROWS * ACROSS + h * HAIR_ROWS * 2, HAIR_ROWS, 2)
        for (b in 0 until blooms) for (i in bloomIndices) out.add(RIBBON_VERTICES + b * bloomVertices + i)
        indices = out.toIntArray()
    }

    /** Writes [line] with [open] flowers along it; a fraction of a flower is one that is still opening. */
    fun write(line: InkLine, open: Float) {
        positions.fill(0f); colors.fill(0f)
        ribbon(line)
        val count = min(blooms, max(1, (line.length / BLOOM_APART).toInt()))
        for (b in 0 until count) {
            val grown = (open - b).coerceIn(0f, 1f)
            if (grown <= 0f) break
            val at = (b + 0.5f) / count * (line.size - 1)
            val i = min(at.toInt(), line.size - 2)
            val t = at - i
            val dx = line.x(i + 1) - line.x(i); val dz = line.z(i + 1) - line.z(i)
            val l = hypot(dx, dz).coerceAtLeast(1e-4f)
            val side = (if (b % 2 == 0) 1f else -1f) * (width(line, i) / 2f + 0.07f + 0.05f * ((b * 7) % 5) / 5f)
            val cx = line.x(i) + dx * t - dz / l * side
            val cz = line.z(i) + dz * t + dx / l * side
            val yaw = b * 2.4f
            val s = BLOOM_SIZE * (0.75f + 0.25f * ((b * 3) % 4) / 3f) * grown * (2f - grown)
            for (v in 0 until bloomVertices) {
                val o = (RIBBON_VERTICES + b * bloomVertices + v) * 3
                val px = bloomAt[v * 3]; val pz = bloomAt[v * 3 + 2]
                val wx = cx + (px * cos(yaw) - pz * sin(yaw)) * s
                val wz = cz + (px * sin(yaw) + pz * cos(yaw)) * s
                positions[o] = wx
                positions[o + 1] = land.height(wx, wz) + bloomAt[v * 3 + 1] * s
                positions[o + 2] = wz
                val c = (RIBBON_VERTICES + b * bloomVertices + v) * 4
                for (k in 0..2) colors[c + k] = bloomColor[v * 3 + k]
                colors[c + 3] = 1f
            }
        }
    }

    /** A slow hand leaves a broad wet line, a quick one a thin one. */
    private fun width(line: InkLine, i: Int): Float {
        val quick = (line.speeds[i] / 3f).coerceIn(0f, 1f)
        val wide = WIDE + (THIN - WIDE) * quick
        // The brush is set down and lifted.
        val ends = min(1f, 0.45f + min(i, line.size - 1 - i) * 0.2f)
        return wide * ends * (1f + 0.12f * sin(i * 1.9f) * sin(i * 0.7f))
    }

    private fun put(v: Int, x: Float, z: Float, alpha: Float, tone: Float) {
        positions[v * 3] = x; positions[v * 3 + 1] = land.height(x, z) + LIE; positions[v * 3 + 2] = z
        colors[v * 4] = INK_R * tone; colors[v * 4 + 1] = INK_G * tone; colors[v * 4 + 2] = INK_B * tone
        colors[v * 4 + 3] = alpha
    }

    private fun ribbon(line: InkLine) {
        val n = line.size
        // The last stretch runs dry: the body of the stroke thins out and single hairs go on.
        val dryFrom = max(1, n - 1 - DRY)
        for (row in 0 until ROWS) {
            val i = min(row, n - 1)
            val a = max(0, i - 1); val b = min(n - 1, i + 1)
            val dx = line.x(b) - line.x(a); val dz = line.z(b) - line.z(a)
            val l = hypot(dx, dz).coerceAtLeast(1e-4f)
            val half = width(line, i) / 2f
            val wet = if (i <= dryFrom) 1f else 1f - (i - dryFrom).toFloat() / (n - 1 - dryFrom)
            for (c in 0 until ACROSS) {
                val side = c / (ACROSS - 1f) * 2f - 1f
                val alpha = if (c == 0 || c == ACROSS - 1) 0f else if (c == ACROSS / 2) 0.78f else 0.9f
                put(row * ACROSS + c, line.x(i) - dz / l * half * side, line.z(i) + dx / l * half * side, alpha * wet,
                    if (c == ACROSS / 2) 1.25f else 1f)
            }
        }
        val from = max(0, dryFrom - 1)
        for (h in 0 until HAIRS) {
            val side = (h / (HAIRS - 1f) * 2f - 1f) * 0.85f
            val stops = n - 1 - (h * 3) % 4
            for (row in 0 until HAIR_ROWS) {
                val t = row / (HAIR_ROWS - 1f)
                val i = (from + (stops - from) * t).toInt().coerceIn(0, n - 1)
                val a = max(0, i - 1); val b = min(n - 1, i + 1)
                val dx = line.x(b) - line.x(a); val dz = line.z(b) - line.z(a)
                val l = hypot(dx, dz).coerceAtLeast(1e-4f)
                val half = width(line, from) / 2f
                val alpha = if (row == HAIR_ROWS - 1) 0f else 0.75f
                for (c in 0..1) {
                    val off = half * side + (if (c == 0) -1f else 1f) * 0.006f
                    put(ROWS * ACROSS + h * HAIR_ROWS * 2 + row * 2 + c, line.x(i) - dz / l * off, line.z(i) + dx / l * off, alpha, 1f)
                }
            }
        }
    }

    companion object {
        const val MOST_TRIANGLES = 3000
        const val WIDE = 0.3f
        const val THIN = 0.13f
        const val MOST_BLOOMS = 20
        const val BLOOM_APART = 0.55f
        private const val LIE = 0.02f
        /** Larger than in the meadow, so that they are seen opening among its grass. */
        private const val BLOOM_SIZE = 1.5f
        private const val ACROSS = 5
        private const val ROWS = InkWay.MOST + 1
        private const val HAIRS = 6
        private const val HAIR_ROWS = 5
        private const val DRY = 5
        private const val RIBBON_VERTICES = ROWS * ACROSS + HAIRS * HAIR_ROWS * 2
        const val RIBBON_TRIANGLES = (ROWS - 1) * (ACROSS - 1) * 2 + HAIRS * (HAIR_ROWS - 1) * 2
        private const val INK_R = 0.012f
        private const val INK_G = 0.016f
        private const val INK_B = 0.022f
    }
}
