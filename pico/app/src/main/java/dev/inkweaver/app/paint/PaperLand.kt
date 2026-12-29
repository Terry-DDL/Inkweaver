package dev.inkweaver.app.paint

import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Ridge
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
import kotlin.random.Random

/** Triangles with a linear r, g, b, a for every corner. */
internal class InkMesh {
    var positions = FloatArray(3 * 1024); private set
    var colors = FloatArray(4 * 1024); private set
    var indices = IntArray(3 * 1024); private set
    var vertices = 0; private set
    private var used = 0
    val triangles get() = used / 3

    fun vertex(x: Float, y: Float, z: Float, c: FloatArray, alpha: Float): Int {
        if ((vertices + 1) * 4 > colors.size) {
            positions = positions.copyOf(positions.size * 2); colors = colors.copyOf(colors.size * 2)
        }
        positions[vertices * 3] = x; positions[vertices * 3 + 1] = y; positions[vertices * 3 + 2] = z
        colors[vertices * 4] = c[0]; colors[vertices * 4 + 1] = c[1]; colors[vertices * 4 + 2] = c[2]
        colors[vertices * 4 + 3] = alpha.coerceIn(0f, 1f)
        return vertices++
    }

    fun triangle(a: Int, b: Int, c: Int) {
        // Nothing of it can be seen, so it is not drawn.
        if (maxOf(colors[a * 4 + 3], colors[b * 4 + 3], colors[c * 4 + 3]) <= UNSEEN || flat(a, b, c)) return
        if (used + 3 > indices.size) indices = indices.copyOf(indices.size * 2)
        indices[used++] = a; indices[used++] = b; indices[used++] = c
    }

    /** The same triangles in the steps of direction of [PaperPlaceTones.band], empty steps left out. */
    fun byBand(): Map<Int, InkMesh> {
        val out = sortedMapOf<Int, InkMesh>()
        val moved = HashMap<Int, IntArray>()
        for (t in 0 until triangles) {
            val corner = IntArray(3) { indices[t * 3 + it] }
            val band = PaperPlaceTones.band(
                corner.fold(0f) { s, v -> s + positions[v * 3] }, corner.fold(0f) { s, v -> s + positions[v * 3 + 2] },
            )
            val mesh = out.getOrPut(band) { InkMesh() }
            val index = moved.getOrPut(band) { IntArray(vertices) { -1 } }
            for (i in 0 until 3) {
                val v = corner[i]
                if (index[v] < 0) index[v] = mesh.vertex(
                    positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], colors.copyOfRange(v * 4, v * 4 + 3), colors[v * 4 + 3],
                )
                corner[i] = index[v]
            }
            mesh.triangle(corner[0], corner[1], corner[2])
        }
        return out
    }

    /** Its corners lie on one line: it covers nothing. */
    private fun flat(a: Int, b: Int, c: Int): Boolean {
        val p = positions
        val ux = p[b * 3] - p[a * 3]; val uy = p[b * 3 + 1] - p[a * 3 + 1]; val uz = p[b * 3 + 2] - p[a * 3 + 2]
        val vx = p[c * 3] - p[a * 3]; val vy = p[c * 3 + 1] - p[a * 3 + 1]; val vz = p[c * 3 + 2] - p[a * 3 + 2]
        val x = uy * vz - uz * vy; val y = uz * vx - ux * vz; val z = ux * vy - uy * vx
        return x * x + y * y + z * z < 1e-12f
    }

    private companion object {
        /** An alpha under one step of the eight bits of the picture. */
        const val UNSEEN = 1f / 128f
    }

    fun quad(a: Int, b: Int, c: Int, d: Int) { triangle(a, b, c); triangle(b, d, c) }

    /** Rows of equally many corners, each row joined to the next. */
    fun sheet(rows: List<IntArray>) {
        for (r in 0 until rows.size - 1) for (i in 0 until rows[r].size - 1) {
            quad(rows[r][i], rows[r][i + 1], rows[r + 1][i], rows[r + 1][i + 1])
        }
    }
}

/** The parts of the land, in the order they are drawn. */
internal enum class InkPart { WATER, FAR, MIDDLE, MIST, CRANES, NEAR, BOAT }

/**
 * The painting one sits inside while the sheet waits (IW-407): mountains in three depths, cliffs with pines to the
 * left and right, still water with their reflections, mist, a sun, a boat behind and cranes. All of it is ink on
 * paper in vertex colours. The mountains have the skylines of the world's own ranges of the same seed, so that they
 * are the ones that become coloured.
 *
 * Positions are about [centre], the middle of the ranges. A bearing is 0 straight ahead and grows to the right.
 */
internal class PaperLand(seed: Long, private val centreZ: Float = -7f) {
    private val dice = Random(seed)
    private val noise = (seed % 997).toFloat()
    private val skylines: List<Skyline> = Ridges.build(Ridge.PEAKS, MoodPalette.DAWN, seed, detail = 1f).map { Skyline.of(it) }

    private val ink = PaperPlaceTones.linear(PaperPlaceTones.INK)
    private val deep = PaperPlaceTones.linear(PaperPlaceTones.DEEP)
    private val mistColor = PaperPlaceTones.linear(PaperPlaceTones.HORIZON)
    private val white = PaperPlaceTones.linear(PaperPlaceTones.WHITE)
    private val cinnabar = PaperPlaceTones.linear(PaperPlaceTones.CINNABAR)

    /** The highest point of a range in every direction. */
    class Skyline(val radius: Float, private val heights: FloatArray) {
        fun at(bearing: Float): Float {
            val t = wrap(bearing) / TAU * heights.size
            val i = kotlin.math.floor(t).toInt()
            val k = t - i
            return heights[Math.floorMod(i, heights.size)] * (1 - k) + heights[Math.floorMod(i + 1, heights.size)] * k
        }

        companion object {
            private const val BINS = 1440

            fun of(batch: PaintedBatch): Skyline {
                val raw = FloatArray(BINS)
                val p = batch.positions
                var radius = 0f
                for (v in 0 until p.size / 3) radius += hypot(p[v * 3], p[v * 3 + 2])
                radius /= p.size / 3
                fun bearing(v: Int) = wrap(atan2(p[v * 3], -p[v * 3 + 2]))
                for (t in 0 until batch.indices.size / 3) for (e in 0 until 3) {
                    val a = batch.indices[t * 3 + e]; val b = batch.indices[t * 3 + (e + 1) % 3]
                    val from = bearing(a)
                    var turn = bearing(b) - from
                    if (turn > PI) turn -= TAU else if (turn < -PI) turn += TAU
                    val steps = ceil(abs(turn) / TAU * BINS).toInt() + 1
                    for (s in 0..steps) {
                        val k = s.toFloat() / steps
                        val bin = Math.floorMod((wrap(from + turn * k) / TAU * BINS).toInt(), BINS)
                        raw[bin] = max(raw[bin], p[a * 3 + 1] + (p[b * 3 + 1] - p[a * 3 + 1]) * k)
                    }
                }
                // Summits are rounded as a wet brush turns, so that no straight edge ends in a point.
                var soft = raw
                repeat(2) {
                    soft = FloatArray(BINS) { i -> var s = 0f; for (d in -2..2) s += soft[Math.floorMod(i + d, BINS)]; s / 5f }
                }
                return Skyline(radius, soft)
            }
        }
    }

    /** Where paper stays bare: a third of the circle, behind, where only the far wash is left. */
    fun presence(bearing: Float): Float {
        val fromBehind = PI.toFloat() - abs(signed(bearing))
        return smoothstep(0.75f, 1.35f, fromBehind)
    }

    private fun x(bearing: Float, r: Float) = sin(bearing) * r
    private fun z(bearing: Float, r: Float) = -cos(bearing) * r

    private fun InkMesh.at(bearing: Float, r: Float, y: Float, c: FloatArray, alpha: Float) =
        vertex(x(bearing, r), y, z(bearing, r), c, alpha)

    /** Noise that closes round the circle without a seam, [grain] changes to a radian. */
    private fun around(bearing: Float, grain: Float, salt: Float) =
        Noise.cloud(cos(bearing) * grain, sin(bearing) * grain, noise + salt)

    /** A ragged, soft line: the same skyline with the tremble of a brush. */
    private fun crest(line: Skyline, bearing: Float, n: Int): Float {
        val h = line.at(bearing)
        val tremble = around(bearing, 38f, n * 7.3f) - 0.5f
        return max(0f, h * (1f + 0.22f * tremble) + 0.3f * tremble)
    }

    /**
     * One range as a wash along its skyline: a soft rim [soft] metres wide, [edge] of ink on the upper edge and
     * [body] below it, gone into the mist at the foot.
     */
    private fun InkMesh.wash(n: Int, columns: Int, soft: Float, edge: Float, body: Float, share: (Float) -> Float) {
        val line = skylines[n]
        val rows = List(5) { IntArray(columns + 1) }
        for (i in 0..columns) {
            val b = TAU * i / columns
            val h = crest(line, b, n)
            val k = share(b) * smoothstep(0.02f, 0.12f, h / line.radius * 10f)
            // The brush was fuller in one place than in another.
            val load = 0.6f + 0.9f * around(b, 9f, n * 3.1f + 4f)
            val down = min(soft * 2.5f, h * 0.3f)
            rows[0][i] = at(b, line.radius, h + soft * 0.5f, ink, 0f)
            rows[1][i] = at(b, line.radius, max(0f, h - soft * 0.4f), ink, edge * load * k)
            rows[2][i] = at(b, line.radius, max(0f, h - down - soft), ink, body * load * k)
            rows[3][i] = at(b, line.radius, h * 0.38f, ink, body * 0.45f * k)
            rows[4][i] = at(b, line.radius, h * 0.06f, ink, 0f)
        }
        sheet(rows)
    }

    /** A tapered stroke through [points] of x, y, z, full at the first and dry at the last. */
    private fun InkMesh.stroke(points: List<FloatArray>, width: Float, c: FloatArray, alpha: Float, tip: Float = 0.15f) {
        var before: IntArray? = null
        for ((i, p) in points.withIndex()) {
            val a = points[max(0, i - 1)]; val b = points[min(points.size - 1, i + 1)]
            // Across the stroke as it is seen from the middle of the circle.
            val dx = b[0] - a[0]; val dy = b[1] - a[1]; val dz = b[2] - a[2]
            var sx = dy * p[2] - dz * p[1]; var sy = dz * p[0] - dx * p[2]; var sz = dx * p[1] - dy * p[0]
            val length = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
            val k = i.toFloat() / (points.size - 1)
            val half = width * (1f - (1f - tip) * k) / 2f / length
            sx *= half; sy *= half; sz *= half
            val now = intArrayOf(
                vertex(p[0] - sx, p[1] - sy, p[2] - sz, c, alpha * (1f - 0.5f * k)),
                vertex(p[0] + sx, p[1] + sy, p[2] + sz, c, alpha * (1f - 0.5f * k)),
            )
            before?.let { quad(it[0], it[1], now[0], now[1]) }
            before = now
        }
    }

    private fun point(bearing: Float, r: Float, y: Float) = floatArrayOf(x(bearing, r), y, z(bearing, r))

    /** Dry brush strokes from the upper edge down the slope, falling to the lower side. */
    private fun InkMesh.strokes(n: Int, count: Int, alpha: Float) {
        val line = skylines[n]
        var made = 0
        var tried = 0
        while (made < count && tried++ < count * 6) {
            var b = dice.nextFloat() * TAU
            val h = crest(line, b, n)
            if (h < 4f || dice.nextFloat() > presence(b)) continue
            val slope = if (line.at(b + 0.01f) > line.at(b - 0.01f)) -1f else 1f
            val length = h * (0.12f + 0.3f * dice.nextFloat())
            var y = h * (0.97f - 0.22f * dice.nextFloat())
            val points = ArrayList<FloatArray>(4)
            repeat(4) {
                points += point(b, line.radius - 0.2f, y)
                y -= length / 3f
                b += slope * length / line.radius * (0.12f + 0.08f * dice.nextFloat())
            }
            stroke(points, line.radius * (0.0022f + 0.003f * dice.nextFloat()), ink, alpha * (0.5f + 0.5f * dice.nextFloat()))
            made++
        }
    }

    /** A small dab, pointed at both ends. */
    private fun InkMesh.dab(bearing: Float, r: Float, y: Float, wide: Float, high: Float, c: FloatArray, alpha: Float) {
        val half = wide / 2f / r
        val left = at(bearing - half, r, y, c, alpha)
        val top = at(bearing, r, y + high / 2f, c, alpha)
        val bottom = at(bearing, r, y - high / 2f, c, alpha)
        val right = at(bearing + half, r, y, c, alpha)
        triangle(left, bottom, top)
        triangle(top, bottom, right)
    }

    /** A pale sun, bare paper in a thin wash, high on one side. */
    private fun InkMesh.sun() {
        val bearing = -0.72f
        val r = 240f
        val up = 118f
        val size = 9f
        val rings = listOf(0f to 1f, 0.96f to 1f, 1.02f to 0f, 1.9f to 0f)
        val around = 48
        fun ring(k: Float, c: FloatArray, alpha: Float) = IntArray(around + 1) {
            val a = TAU * it / around
            at(bearing + cos(a) * size * k / r, r, up + sin(a) * size * k, c, alpha)
        }
        val wash = 0.2f
        sheet(listOf(ring(1.0f, ink, wash), ring(1.4f, ink, wash * 0.5f), ring(2.3f, ink, 0f)))
        sheet(listOf(ring(rings[0].first, white, 1f), ring(rings[1].first, white, 1f), ring(1.02f, white, 0f)))
    }

    private class Shore(val bearing: Float, val r: Float, val half: Float, val top: (Float) -> Float)
    private val shores = ArrayList<Shore>()

    /** A cliff upside down in the water: what stands this high is seen nearer, at r * eye / (eye + height). */
    private fun InkMesh.reflection(shore: Shore, eye: Float) {
        val columns = 36
        val rows = List(4) { IntArray(columns + 1) }
        for (i in 0..columns) {
            val u = -1f + 2f * i / columns
            val b = shore.bearing + u * shore.half
            // About the middle of the ranges, then about the one who sits, where the water lies.
            val px = x(b, shore.r); val pz = z(b, shore.r) + centreZ
            val h = shore.top(u)
            val k = smoothstep(1f, 0.75f, abs(u)) * (0.7f + 0.5f * Noise.value(u * 17f, shore.bearing, noise))
            for ((row, part) in floatArrayOf(0f, 0.12f, 0.45f, 1f).withIndex()) {
                val near = max(eye / (eye + h * part), 6f / hypot(px, pz))
                rows[row][i] = vertex(px * near, 0.002f, pz * near, deep, floatArrayOf(0.5f, 0.42f, 0.2f, 0f)[row] * k)
            }
        }
        sheet(rows)
    }

    /** A dark cliff with a ragged face at [bearing], [r] from the middle. */
    private fun InkMesh.cliff(bearing: Float, r: Float, height: Float, wide: Float, side: Float, salt: Float) {
        val columns = 72
        val half = wide / 2f / r
        fun top(u: Float): Float {
            // One steep face towards the middle of the painting and a long shoulder away from it.
            val v = u * side
            val shape = if (v < 0f) smoothstep(-1f, -0.62f, v) else 1f - 0.7f * smoothstep(0.05f, 1f, v)
            val rough = Noise.cloud(u * 4.5f + salt, salt, noise) - 0.5f
            val step = Noise.cloud(u * 13f, salt + 3f, noise) - 0.5f
            return height * max(0f, shape * (1f + 0.55f * rough + 0.2f * step))
        }
        // Paper first, so that no hill behind shows through the rock.
        val paper = List(3) { IntArray(columns / 2 + 1) }
        for (i in 0..columns / 2) {
            val u = -1f + 4f * i / columns
            val b = bearing + u * half
            val h = top(u)
            val k = smoothstep(1f, 0.8f, abs(u))
            paper[0][i] = at(b, r, max(0f, h - 0.1f), mistColor, 0.94f * k)
            paper[1][i] = at(b, r, h * 0.34f, mistColor, 0.85f * k)
            paper[2][i] = at(b, r, 0f, mistColor, 0f)
        }
        sheet(paper)
        shores += Shore(bearing, r, half, ::top)
        val rows = List(5) { IntArray(columns + 1) }
        for (i in 0..columns) {
            val u = -1f + 2f * i / columns
            val b = bearing + u * half
            val h = top(u)
            val load = 0.55f + 0.9f * Noise.cloud(u * 6f, salt, noise + 9f)
            val k = smoothstep(1f, 0.8f, abs(u))
            rows[0][i] = at(b, r, h + 0.12f, deep, 0f)
            rows[1][i] = at(b, r, max(0f, h - 0.15f), deep, 0.92f * k)
            rows[2][i] = at(b, r, h * 0.78f, deep, 0.62f * load * k)
            rows[3][i] = at(b, r, h * 0.42f, ink, 0.34f * load * k)
            rows[4][i] = at(b, r, 0f, ink, 0f)
        }
        sheet(rows)
        // Folds of the rock, drawn downwards with a split brush.
        repeat(46) {
            val u = -0.85f + 1.7f * dice.nextFloat()
            var y = top(u) * (0.45f + 0.52f * dice.nextFloat())
            var b = bearing + u * half
            val length = height * (0.1f + 0.28f * dice.nextFloat())
            val lean = side * (0.1f + 0.35f * dice.nextFloat())
            val points = ArrayList<FloatArray>(4)
            repeat(4) {
                points += point(b, r - 0.1f, max(0f, y))
                y -= length / 3f
                b += lean * length / 3f / r + (dice.nextFloat() - 0.5f) * 0.3f / r
            }
            stroke(points, 0.12f + 0.3f * dice.nextFloat(), deep, 0.25f + 0.4f * dice.nextFloat())
        }
        repeat(70) {
            val u = -0.85f + 1.7f * dice.nextFloat()
            val y = top(u) - dice.nextFloat() * dice.nextFloat() * height * 0.25f
            dab(bearing + u * half, r - 0.15f, y, 0.18f + 0.32f * dice.nextFloat(), 0.12f + 0.14f * dice.nextFloat(), deep, 0.75f)
        }
        // The pines stand on the top, unequal, and lean out over the face.
        val first = -side * 0.34f
        pine(bearing + first * half, r - 0.3f, top(first) - 0.3f, height * 0.52f, -side)
        val second = -side * 0.1f
        pine(bearing + second * half, r - 0.3f, top(second) - 0.3f, height * 0.33f, -side)
        if (height > 11f) pine(bearing + side * 0.3f * half, r - 0.3f, top(side * 0.3f) - 0.3f, height * 0.22f, side)
    }

    /**
     * A pine as a painter writes it: a bent trunk, a few level branches and flat fans of needles. [Trees] builds
     * round trees to walk among; at this distance and in ink only strokes read.
     */
    private fun InkMesh.pine(bearing: Float, r: Float, foot: Float, height: Float, lean: Float) {
        fun p(across: Float, up: Float) = point(bearing + across / r, r, foot + up)
        val bow = lean * height * (0.3f + 0.2f * dice.nextFloat())
        fun trunkX(k: Float) = bow * k * k + lean * 0.07f * height * sin(k * 9f)
        val trunk = List(8) { val k = it / 7f; p(trunkX(k), height * k) }
        stroke(trunk, height * 0.075f, deep, 0.95f, tip = 0.3f)
        val boughs = 6
        repeat(boughs) { i ->
            val k = 0.42f + 0.58f * i / (boughs - 1)
            val to = if (i % 2 == 0) lean else -lean
            val reach = height * (0.42f - 0.24f * k) * (0.8f + 0.5f * dice.nextFloat()) * if (to == lean) 1.25f else 0.8f
            val fromX = trunkX(k)
            val up = height * k
            val endX = fromX + to * reach
            val endY = up - reach * 0.12f
            stroke(listOf(p(fromX, up), p(fromX + to * reach * 0.5f, up + reach * 0.08f), p(endX, endY)), height * 0.025f, deep, 0.9f)
            repeat(3) { c ->
                val cx = fromX + (endX - fromX) * (0.45f + 0.3f * c)
                val cy = up + (endY - up) * (0.45f + 0.3f * c) + height * 0.02f
                fan(::p, cx, cy, height * (0.1f + 0.04f * dice.nextFloat()))
            }
        }
        fan(::p, trunkX(1f), height * 1.02f, height * 0.14f)
    }

    private fun InkMesh.fan(p: (Float, Float) -> FloatArray, x: Float, y: Float, size: Float) {
        // A thin wash behind the needles keeps the crown together.
        val wash = IntArray(8) {
            val a = PI.toFloat() * it / 7f
            val q = p(x + cos(a) * size * 1.15f, y + sin(a) * size * 0.55f)
            vertex(q[0], q[1], q[2], ink, 0.3f)
        }
        val q = p(x, y - size * 0.1f)
        val heart = vertex(q[0], q[1], q[2], ink, 0.45f)
        for (i in 0 until 7) triangle(heart, wash[i], wash[i + 1])
        repeat(11) {
            val a = PI.toFloat() * (-0.08f + 1.16f * it / 10f) + (dice.nextFloat() - 0.5f) * 0.2f
            val long = size * (0.85f + 0.4f * dice.nextFloat())
            stroke(listOf(p(x, y), p(x + cos(a) * long, y + sin(a) * long * 0.6f)), size * 0.11f, deep, 0.9f, tip = 0.05f)
        }
    }

    /** A soft long patch of mist. */
    private fun InkMesh.mist(bearing: Float, r: Float, y: Float, wide: Float, high: Float, alpha: Float) {
        val columns = 8
        val rows = List(3) { IntArray(columns + 1) }
        for (i in 0..columns) {
            val u = -1f + 2f * i / columns
            val b = bearing + u * wide / 2f / r
            val k = 1f - u * u
            val drift = high * 0.25f * sin(u * 3f + bearing * 5f)
            rows[0][i] = at(b, r, y + high * 0.5f * k + drift, mistColor, 0f)
            rows[1][i] = at(b, r, y + drift, mistColor, alpha * k)
            rows[2][i] = at(b, r, y - high * 0.5f * k + drift, mistColor, 0f)
        }
        sheet(rows)
    }

    /**
     * What still water shows from [eye] metres up, in the floor: the ranges upside down, fading towards the feet,
     * broken by level streaks of light.
     */
    private fun InkMesh.water(eye: Float) {
        val radii = floatArrayOf(6f, 7f, 8f, 9f, 10f, 11.5f, 13f, 15f, 17.5f, 20.5f, 24f, 29f, 35f, 43f, 54f, 68f, 90f, 130f, 200f)
        val columns = 100
        val rows = radii.map { r ->
            IntArray(columns + 1) { i ->
                val b = TAU * i / columns
                val px = x(b, r); val pz = z(b, r) // about the viewer
                var shade = 0f
                for ((n, line) in skylines.withIndex()) {
                    // The sight turns at the water and reaches the range this high.
                    val ux = px / r; val uz = pz / r
                    val dz = -centreZ
                    val along = -(uz * dz) + sqrt(max(0f, uz * dz * uz * dz - dz * dz + line.radius * line.radius))
                    if (along <= r) continue
                    val high = eye * (along - r) / r
                    val there = wrap(atan2(ux * along, -(uz * along + dz)))
                    val h = line.at(there)
                    val share = if (n < 2) 1f else presence(there)
                    shade = max(shade, WET[n] * smoothstep(-1.5f, 2.5f, h - high) * share)
                }
                val streak = 0.55f + 0.9f * Noise.value(cos(b) * r * 0.45f, sin(b) * r * 0.45f, noise)
                val near = smoothstep(6f, 17f, r)
                at(b, r, 0f, ink, shade * streak * near * 0.62f)
            }
        }
        sheet(rows)
        for (shore in shores) reflection(shore, eye)
        // Ripples: single level strokes, a few dark and more of bare paper, thinning out towards the feet.
        repeat(230) {
            val r = 6.5f + 55f * dice.nextFloat() * dice.nextFloat()
            val b = dice.nextFloat() * TAU
            val long = r * (0.04f + 0.14f * dice.nextFloat())
            val light = dice.nextFloat() < 0.55f
            val half = r * 0.0035f
            val columns = 2
            val strip = List(3) { IntArray(columns + 1) }
            for (i in 0..columns) {
                val u = -1f + 2f * i / columns
                val a = b + u * long / r
                val k = 1f - u * u
                val c = if (light) white else ink
                val alpha = (if (light) 0.7f else 0.24f) * k * smoothstep(6.5f, 11f, r)
                strip[0][i] = at(a, r - half * 2.5f, 0.004f, c, 0f)
                strip[1][i] = at(a, r, 0.004f, c, alpha)
                strip[2][i] = at(a, r + half * 2.5f, 0.004f, c, 0f)
            }
            sheet(strip)
        }
    }

    /** A small boat with a fisher, far behind, its reflection a single stroke. */
    private fun InkMesh.boat() {
        val b = BOAT_BEARING
        val r = BOAT_RADIUS
        fun p(across: Float, up: Float) = point(b + across * 1.3f / r, r, up * 1.3f)
        fun shape(corners: List<FloatArray>, c: FloatArray, alpha: Float) {
            val v = corners.map { vertex(it[0], it[1], it[2], c, alpha) }
            for (i in 1 until v.size - 1) triangle(v[0], v[i], v[i + 1])
        }
        shape(listOf(p(-2.6f, 0.75f), p(-1.7f, 0.2f), p(0f, 0.05f), p(1.7f, 0.2f), p(2.9f, 0.95f), p(1.4f, 0.52f), p(-1.2f, 0.5f)), deep, 0.85f)
        // The fisher sits, in a broad hat.
        shape(listOf(p(-0.35f, 0.5f), p(0.45f, 0.5f), p(0.3f, 1.2f), p(-0.1f, 1.45f)), ink, 0.85f)
        shape(listOf(p(-0.52f, 1.45f), p(0.62f, 1.45f), p(0.08f, 1.85f)), deep, 0.9f)
        shape(listOf(p(0.02f, 1.02f), p(0.24f, 1.0f), p(0.24f, 1.18f), p(0.02f, 1.2f)), cinnabar, 1f)
        stroke(listOf(p(0.2f, 1.1f), p(1.7f, 1.9f), p(3.3f, 2.25f)), 0.07f, deep, 0.8f, tip = 0.5f)
        stroke(listOf(p(3.3f, 2.25f), p(3.45f, 1.1f), p(3.5f, 0.05f)), 0.025f, ink, 0.5f, tip = 1f)
        stroke(listOf(p(-2.0f, -0.25f), p(0f, -0.32f), p(2.3f, -0.22f)), 0.3f, ink, 0.4f)
        stroke(listOf(p(-0.6f, -0.75f), p(0.7f, -0.8f)), 0.16f, ink, 0.25f)
    }

    /** Three cranes far off: white bodies, dark wing tips, necks stretched in flight. */
    private fun InkMesh.cranes() {
        val r = 100f
        val places = listOf(floatArrayOf(-0.55f, 27f, 2.5f), floatArrayOf(-0.68f, 33f, 2f), floatArrayOf(-0.77f, 24f, 1.6f))
        for ((n, place) in places.withIndex()) {
            val b = place[0]; val up = place[1]; val s = place[2]
            fun p(across: Float, high: Float) = point(b + across * s / r, r, up + high * s)
            val lift = if (n == 1) 0.55f else 1f
            fun wing(dir: Float, far: Float) {
                stroke(listOf(p(-0.1f, 0f), p(-0.55f * far, 0.85f * lift * dir), p(-1.35f * far, 1.35f * lift * dir)), 0.55f * s, white, 1f, tip = 0.6f)
                stroke(listOf(p(-0.1f, 0.18f * dir), p(-0.6f * far, 1.0f * lift * dir), p(-1.45f * far, 1.45f * lift * dir)), 0.14f * s, ink, 0.75f, tip = 0.5f)
                stroke(listOf(p(-1.3f * far, 1.32f * lift * dir), p(-1.85f * far, 1.45f * lift * dir), p(-2.3f * far, 1.4f * lift * dir)), 0.36f * s, deep, 0.85f, tip = 0.05f)
            }
            wing(1f, 1f)
            wing(0.62f, 0.55f)
            stroke(listOf(p(-0.8f, -0.06f), p(0f, 0.02f), p(0.6f, 0.06f)), 0.34f * s, white, 1f, tip = 0.5f)
            stroke(listOf(p(0.5f, 0.05f), p(1.2f, 0.22f), p(1.75f, 0.26f)), 0.14f * s, deep, 0.8f, tip = 0.6f)
            stroke(listOf(p(1.72f, 0.26f), p(2.15f, 0.2f)), 0.1f * s, deep, 0.85f)
            stroke(listOf(p(-0.75f, -0.08f), p(-1.6f, -0.2f), p(-2.3f, -0.3f)), 0.07f * s, ink, 0.8f)
        }
    }

    /** The whole painting; [eye] is how high above the floor it is looked at. */
    fun build(eye: Float = 1.4f): Map<InkPart, InkMesh> {
        val parts = InkPart.entries.associateWith { InkMesh() }
        fun part(p: InkPart) = parts.getValue(p)

        part(InkPart.FAR).apply {
            sun()
            // Far: only a wash, edges soft, lost in the mist at the foot.
            wash(0, 200, 3.2f, 0.19f, 0.20f) { 0.45f + 0.55f * presence(it) }
            wash(1, 200, 2.2f, 0.27f, 0.24f) { 0.3f + 0.7f * presence(it) }
        }
        part(InkPart.MIDDLE).apply {
            // Middle: a wet upper edge and dry strokes down the slope.
            wash(2, 320, 0.55f, 0.58f, 0.27f) { presence(it) }
            strokes(2, 110, 0.36f)
            wash(3, 320, 0.4f, 0.70f, 0.33f) { presence(it) }
            strokes(3, 110, 0.45f)
        }
        part(InkPart.NEAR).apply {
            wash(4, 240, 0.25f, 0.80f, 0.40f) { presence(it) * 0.95f }
            strokes(4, 60, 0.5f)
            // Left and right only, none where the sheet stands.
            cliff(-1.42f, 40f, 17f, 19f, -1f, 2f)
            cliff(1.62f, 46f, 11.5f, 17f, 1f, 8f)
        }
        part(InkPart.MIST).apply {
            repeat(26) {
                val b = TAU * (it + 0.7f * dice.nextFloat()) / 26f
                val r = if (it % 2 == 0) 112f else 78f
                mist(b, r, 1f + dice.nextFloat() * r * 0.045f, r * (0.3f + 0.35f * dice.nextFloat()), r * 0.06f, 0.85f)
            }
        }
        // After the cliffs, whose shores it gives back.
        part(InkPart.WATER).water(eye)
        part(InkPart.BOAT).boat()
        part(InkPart.CRANES).cranes()
        return parts
    }

    companion object {
        const val TAU = (2 * PI).toFloat()

        /** The boat, behind the one who sits, about the middle of the ranges. */
        const val BOAT_BEARING = 3.0f
        const val BOAT_RADIUS = 45f

        /** How much of each range the water gives back. */
        private val WET = floatArrayOf(0.22f, 0.3f, 0.5f, 0.65f, 0.8f)

        fun wrap(a: Float): Float = ((a % TAU) + TAU) % TAU

        fun signed(a: Float): Float = wrap(a).let { if (it > PI) it - TAU else it }
    }
}
