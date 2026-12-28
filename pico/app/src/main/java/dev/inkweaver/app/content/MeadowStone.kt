package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.STONE_AHEAD_M
import dev.inkweaver.app.form.STONE_ASIDE_M
import dev.inkweaver.app.paint.Noise
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The stone in the meadow (IW-252): what it looks like, where it stands, and what is done with the brush on it. Metres;
 * the stone's own frame has its foot at the origin, x to the person's right and z towards them.
 */

/** A small painted mesh: x, y, z and linear r, g, b, a per vertex. */
internal class StoneMesh(val positions: FloatArray, val colors: FloatArray, val indices: IntArray) {
    val triangles get() = indices.size / 3
}

/** What lies round the stone, and so what grows on it. */
internal enum class StoneLand { MEADOW, SAND, SEABED }

internal object StoneShapes {
    /** The flat top over the ground, and the boulder's half width and half depth. */
    const val TOP_M = 0.5f
    const val HALF_WIDE_M = 0.275f
    private const val HALF_DEEP_M = 0.22f
    /** The pot, the seal and the scroll on it are this much larger than their meshes. */
    const val THINGS = 1.35f
    const val POT_HIGH_M = 0.11f
    private const val TAU = (2 * PI).toFloat()
    /** Where the boulder is cut: the way the face looks, and how far out it is. */
    private val CUTS = listOf(0.35f to 0.92f, 1.75f to 0.86f, 2.9f to 0.95f, 4.25f to 0.88f, 5.4f to 0.9f)
    /** Height as a share of the top and width as a share of the half width, from in the ground to the top's middle. */
    private val ROWS = listOf(
        -0.24f to 0.98f, -0.06f to 1.03f, 0.1f to 1.05f, 0.22f to 1.03f, 0.34f to 0.99f, 0.46f to 0.97f,
        0.58f to 0.96f, 0.7f to 0.93f, 0.8f to 0.89f, 0.89f to 0.83f, 0.96f to 0.76f, 1f to 0.68f,
        1f to 0.45f, 1f to 0.22f, 1f to 0.005f,
    )
    private const val SIDES = 56
    /** The rock's own triangles stand first in its mesh. */
    val ROCK_TRIANGLES = SIDES * 2 * (ROWS.size - 1)
    private const val INK_M = 0.006f

    private class Build {
        val points = ArrayList<Float>()
        val colors = ArrayList<Float>()
        val faces = ArrayList<Int>()
        val count get() = points.size / 3
        fun point(x: Float, y: Float, z: Float, c: FloatArray, shade: Float = 1f, alpha: Float = 1f): Int {
            points.add(x); points.add(y); points.add(z)
            for (i in 0..2) colors.add(Painter.linear((c[i] * shade).coerceIn(0f, 1f)))
            colors.add(alpha)
            return count - 1
        }
        fun face(a: Int, b: Int, c: Int) { faces.add(a); faces.add(b); faces.add(c) }
        fun mesh() = StoneMesh(points.toFloatArray(), colors.toFloatArray(), faces.toIntArray())
    }

    private fun mix(a: FloatArray, b: FloatArray, k: Float) = FloatArray(3) { Painter.mix(a[it], b[it], k.coerceIn(0f, 1f)) }

    /** How bright a face that looks along [n] is under [light]. */
    private fun lit(n: P3, light: FloatArray) = 0.7f + 0.42f * (n.x * light[0] + n.y * light[1] + n.z * light[2]).coerceAtLeast(0f) + 0.1f * n.y

    /** A ring of [sides] points, [rows] of them from the foot up; the last row closes at the middle. */
    private fun Build.turned(sides: Int, rows: List<Pair<Float, Float>>, at: (Float, Float, Float) -> P3, colour: (P3, P3, Int) -> Pair<FloatArray, Float>) {
        val places = rows.map { (y, r) -> List(sides) { at(TAU * it / sides, y, r) } }
        val base = count
        for ((row, ring) in places.withIndex()) for ((i, p) in ring.withIndex()) {
            val along = ring[(i + 1) % sides] - ring[(i + sides - 1) % sides]
            val up = places[minOf(row + 1, rows.lastIndex)][i] - places[maxOf(row - 1, 0)][i]
            val n = up.cross(along).unit() ?: P3(0f, 1f, 0f)
            val (c, shade) = colour(p, n, row)
            point(p.x, p.y, p.z, c, shade)
        }
        for (row in 0 until rows.lastIndex) for (i in 0 until sides) {
            val a = base + row * sides + i; val b = base + row * sides + (i + 1) % sides
            face(a, b + sides, a + sides); face(a, b, b + sides)
        }
    }

    /** The rock at angle [a] round it and row height [y], [r] of the half width out. Squarish and cut by upright faces. */
    private fun rock(a: Float, y: Float, r: Float): P3 {
        val x = cos(a); val z = -sin(a)
        var k = (abs(x).pow(3f) + abs(z).pow(3f)).pow(-1f / 3f)
        for (cut in CUTS) {
            val facing = x * cos(cut.first) + z * sin(cut.first)
            if (facing > 0.5f) k = minOf(k, cut.second / facing)
        }
        val rough = 0.78f + 0.3f * Noise.value(x * 1.9f + 5f, y * 3.2f, z * 1.9f) + 0.18f * Noise.value(x * 4.5f, y * 7f, z * 4.5f)
        // The top stays flat and wide enough for what lies on it.
        val flat = y >= 1f
        val wide = k * r * if (flat) 0.8f + 0.2f * rough else rough
        val high = if (flat) y else y + 0.09f * (Noise.value(x * 3f, y * 5f + 9f, z * 3f) - 0.5f)
        return P3(x * wide * HALF_WIDE_M, high * TOP_M, z * wide * HALF_DEEP_M)
    }

    /** The boulder with its moss, its cracks, its ink line and the grass at its foot, one mesh. */
    fun stone(land: StoneLand, light: FloatArray = Painter.LIGHT): StoneMesh {
        val b = Build()
        val grey = Painter.rgb(if (land == StoneLand.SAND) 0xc4b092 else if (land == StoneLand.SEABED) 0x8ba2a8 else 0xb3b7ae)
        val dark = Painter.rgb(if (land == StoneLand.SAND) 0x6e5a44 else 0x45524f)
        val moss = Painter.rgb(if (land == StoneLand.SEABED) 0x2f6252 else 0x3f6a1e)
        val young = Painter.rgb(if (land == StoneLand.SEABED) 0x6aa488 else 0x8fb637)
        val ink = Painter.rgb(0x17201c)

        val rings = ROWS.map { (y, r) -> List(SIDES) { rock(TAU * it / SIDES, y, r) } }
        // Every face has its own colour, so that the edges of the rock, of the moss and of the light are sharp.
        fun facet(p: P3, q: P3, r: P3) {
            val cross = (q - p).cross(r - p)
            val n = cross.unit() ?: P3(0f, 1f, 0f)
            val m = (p + q + r) * (1f / 3f)
            val high = m.y / TOP_M
            val patch = Noise.value(m.x * 8f + 3f, m.y * 8f, m.z * 8f) + 0.35f * Noise.value(m.x * 27f, m.y * 27f, m.z * 27f)
            val grows = if (land == StoneLand.SAND) 0f else (patch - 0.7f + 0.3f * (high - 0.6f) + 0.08f * n.y) * 14f
            val grain = Noise.value(m.x * 33f, m.y * 33f, m.z * 33f)
            val stone = mix(dark, grey, 0.25f + 0.6f * high + 0.9f * (Noise.value(m.x * 6f, m.y * 11f, m.z * 6f) - 0.5f) + 0.35f * (grain - 0.5f))
            val green = mix(moss, young, Noise.value(m.x * 41f, m.y * 41f, m.z * 41f) * 2f - 0.6f)
            val colour = mix(stone, green, grows)
            val shade = lit(n, light)
            b.face(b.point(p.x, p.y, p.z, colour, shade), b.point(q.x, q.y, q.z, colour, shade), b.point(r.x, r.y, r.z, colour, shade))
        }
        for (row in 0 until ROWS.lastIndex) for (i in 0 until SIDES) {
            val j = (i + 1) % SIDES
            facet(rings[row][i], rings[row + 1][j], rings[row + 1][i])
            facet(rings[row][i], rings[row][j], rings[row + 1][j])
        }

        // Cracks: dark lines that wander down from the shoulder, thinning to nothing.
        fun width(y: Float): Float {
            val row = ROWS.indexOfLast { it.first <= y && it.second > 0.6f }.coerceIn(0, 10)
            val (y0, r0) = ROWS[row]; val (y1, r1) = ROWS[row + 1]
            return r0 + (r1 - r0) * ((y - y0) / (y1 - y0).coerceAtLeast(1e-3f)).coerceIn(0f, 1f)
        }
        for (crack in 0 until 9) {
            fun dice(k: Int) = Noise.value(crack * 5.77f + k * 2.31f, k * 1.37f, crack * 0.91f)
            var a = TAU * (crack + 0.6f * dice(1)) / 9
            var y = 0.94f - 0.3f * dice(2)
            val steps = 7 + (6 * dice(3)).toInt()
            var last: Pair<Int, Int>? = null
            for (step in 0..steps) {
                val at = rock(a, y, width(y))
                val out = P3(at.x, 0f, at.z).unit() ?: P3(0f, 0f, 1f)
                val side = P3(out.z, 0f, -out.x) * (0.0045f * (1f - step / (steps + 1f)))
                val on = at + out * 0.007f
                val l = on - side; val r = on + side
                val now = b.point(l.x, l.y, l.z, ink) to b.point(r.x, r.y, r.z, ink)
                last?.let { (p, q) ->
                    b.face(p, q, now.second); b.face(p, now.second, now.first)
                    b.face(p, now.second, q); b.face(p, now.first, now.second)
                }
                last = now
                a += 0.17f * (dice(10 + step) - 0.5f) * 2f
                y = (y - 0.045f - 0.03f * dice(30 + step)).coerceAtLeast(0f)
            }
        }

        // The ink line of the other rocks: the rock once more, a little larger and seen only from within.
        val base = b.count
        for ((row, ring) in rings.withIndex()) for ((i, p) in ring.withIndex()) {
            val along = ring[(i + 1) % SIDES] - ring[(i + SIDES - 1) % SIDES]
            val up = rings[minOf(row + 1, ROWS.lastIndex)][i] - rings[maxOf(row - 1, 0)][i]
            val n = up.cross(along).unit() ?: P3(0f, 1f, 0f)
            // Under the flat top it must not rise through it.
            val q = p + n * INK_M
            b.point(q.x, if (ROWS[row].first >= 1f) p.y - INK_M else q.y, q.z, ink)
        }
        for (row in 0 until ROWS.lastIndex) for (i in 0 until SIDES) {
            val a = base + row * SIDES + i; val c = base + row * SIDES + (i + 1) % SIDES
            b.face(a, a + SIDES, c + SIDES); b.face(a, c + SIDES, c)
        }

        // Grass round the foot, thickest before it; in the sea it is weed, on sand dry tufts.
        val low = Painter.rgb(if (land == StoneLand.SAND) 0x8f7a46 else if (land == StoneLand.SEABED) 0x1f5a52 else 0x3f6f26)
        val tip = Painter.rgb(if (land == StoneLand.SAND) 0xd8c27c else if (land == StoneLand.SEABED) 0x74b08a else 0xb6d55a)
        val blades = if (land == StoneLand.SAND) 60 else 150
        for (i in 0 until blades) {
            fun dice(k: Int) = Noise.value(i * 7.31f + k * 3.17f, k * 1.93f, i * 0.57f)
            // The front is towards +z: a third of the blades stand only there.
            val a = if (i % 3 == 0) TAU * (0.07f + 0.36f * dice(1)) else TAU * (i + dice(1)) / blades
            val x = cos(a) * (HALF_WIDE_M + 0.015f + 0.1f * dice(2)); val z = sin(a) * (HALF_DEEP_M + 0.02f + 0.1f * dice(6))
            val high = 0.08f + 0.15f * dice(3)
            val wide = 0.006f + 0.006f * dice(4)
            val bend = 0.02f + 0.07f * dice(5)
            val side = P3(-sin(a) * wide, 0f, cos(a) * wide)
            val out = P3(cos(a) * bend, 0f, sin(a) * bend)
            val foot = P3(x, -0.01f, z)
            val middle = foot + out * 0.35f + P3(0f, high * 0.65f, 0f)
            val end = foot + out + P3(0f, high, 0f)
            val v = listOf(foot - side, foot + side, middle - side * 0.7f, middle + side * 0.7f, end)
            val at = v.mapIndexed { n, p -> b.point(p.x, p.y, p.z, if (n < 2) low else if (n < 4) mix(low, tip, 0.55f) else tip) }
            for ((p, q, s) in listOf(Triple(0, 1, 3), Triple(0, 3, 2), Triple(2, 3, 4))) {
                b.face(at[p], at[q], at[s]); b.face(at[p], at[s], at[q])
            }
        }
        return b.mesh()
    }

    /** The celadon pot: open, with a dark inside; its foot at the origin. */
    fun pot(light: FloatArray = Painter.LIGHT): StoneMesh {
        val b = Build()
        val glaze = Painter.rgb(0x8fc4ab)
        val inside = Painter.rgb(0x2f5246)
        val rows = listOf(
            0f to 0.001f, 0f to 0.03f, 0.012f to 0.04f, 0.05f to 0.043f, 0.085f to 0.035f, 0.1f to 0.034f,
            POT_HIGH_M to 0.04f, POT_HIGH_M to 0.033f, 0.05f to 0.033f, 0.012f to 0.028f, 0.012f to 0.001f,
        )
        b.turned(16, rows, at = { a, y, r -> P3(cos(a) * r, y, -sin(a) * r) }) { p, n, row ->
            if (row >= 8) inside to 1f else mix(glaze, inside, (0.05f - p.y) * 6f) to lit(n, light) + 0.06f
        }
        return b.mesh()
    }

    /** The soft shadow the stone lays on the ground, away from the light. */
    fun shadow(light: FloatArray = Painter.LIGHT): StoneMesh {
        val b = Build()
        val ink = Painter.rgb(0x10281c)
        val flat = hypot(light[0], light[2]).coerceAtLeast(1e-3f)
        val reach = (0.32f * flat / light[1].coerceAtLeast(0.2f)).coerceAtMost(0.46f)
        val cx = -light[0] / flat * reach; val cz = -light[2] / flat * reach
        val middle = b.point(cx * 0.6f, 0.012f, cz * 0.6f, ink, alpha = 0.55f)
        val sides = 24
        val inner = List(sides) { val a = TAU * it / sides; b.point(cx * 0.6f + cos(a) * 0.37f, 0.012f, cz * 0.6f - sin(a) * 0.31f, ink, alpha = 0.4f) }
        val outer = List(sides) { val a = TAU * it / sides; b.point(cx + cos(a) * 0.62f, 0.012f, cz - sin(a) * 0.54f, ink, alpha = 0f) }
        for (i in 0 until sides) {
            val j = (i + 1) % sides
            b.face(middle, inner[i], inner[j]); b.face(inner[i], outer[i], outer[j]); b.face(inner[i], outer[j], inner[j])
        }
        return b.mesh()
    }
}

/** Where the stone stands over the floor, in the head's metres, its front turned by [yawDeg] to where the person was. */
internal class StoneSpot(val x: Float, val z: Float, val yawDeg: Float) {
    /** [p] of the stone's own frame, over the floor height [ground]. */
    fun at(p: P3, ground: Float): P3 {
        val a = yawDeg * RAD
        return P3(x + p.x * cos(a) + p.z * sin(a), ground + p.y, z - p.x * sin(a) + p.z * cos(a))
    }

    companion object {
        private const val RAD = (PI / 180.0).toFloat()
        /** Ahead and to the right of the person; the first is the wanted one, the others where something stands there. */
        private val PLACES = listOf(STONE_AHEAD_M to STONE_ASIDE_M, 2.6f to 0.95f, 2.3f to 1.3f, 2.7f to 1.25f, 2.2f to 1.0f, 2.8f to 0.9f, 2.0f to 1.2f)
        const val LEFT_BEHIND_M = 6f
        private const val SEEN_COS = 0.5f

        /** A place farther from the person than this is not in reach. */
        const val REACH_M = 3.5f

        /**
         * Beside the person at [head], on the first of the places to their right that [clear] allows. Where there is none,
         * it stands on [home], the place the world keeps free for it, if that is in reach, then on a clear place to their
         * left, and last on one that is [free] of things however steep.
         */
        fun beside(
            head: HeadView, home: Pair<Float, Float>? = null, free: (Float, Float) -> Boolean = { _, _ -> false },
            clear: (Float, Float) -> Boolean,
        ): StoneSpot {
            // By the head's right side, which stays level however deeply the person looks down.
            val long = hypot(head.rx, head.rz)
            val rx = if (long > 0.1f) head.rx / long else 1f
            val rz = if (long > 0.1f) head.rz / long else 0f
            fun facing(x: Float, z: Float) = StoneSpot(x, z, kotlin.math.atan2(head.x - x, head.z - z) / RAD)
            fun spot(place: Pair<Float, Float>) =
                facing(head.x + rz * place.first + rx * place.second, head.z - rx * place.first + rz * place.second)
            // Then ever wider round the person's right: from straight before them to their side, near and far.
            val wider = sequence {
                for (far in intArrayOf(20, 18, 22, 16, 24, 14, 26, 12, 28)) for (turn in intArrayOf(28, 40, 20, 52, 12, 64, 76)) {
                    val a = turn * RAD
                    yield(far * 0.1f * cos(a) to far * 0.1f * sin(a))
                }
            }
            val right = PLACES.asSequence() + wider
            val left = right.map { it.first to -it.second }
            right.map(::spot).firstOrNull { clear(it.x, it.z) }?.let { return it }
            home?.takeIf { hypot(it.first - head.x, it.second - head.z) <= REACH_M && free(it.first, it.second) }
                ?.let { return facing(it.first, it.second) }
            left.map(::spot).firstOrNull { clear(it.x, it.z) }?.let { return it }
            return (right + left).map(::spot).firstOrNull { free(it.x, it.z) } ?: spot(PLACES[0])
        }
    }

    /** True once the person has gone far from it and does not see it: only then may it stand anew. */
    fun leftBehind(head: HeadView): Boolean {
        val dx = x - head.x; val dz = z - head.z
        if (hypot(dx, dz) <= LEFT_BEHIND_M) return false
        val dy = StoneShapes.TOP_M - head.y
        val long = sqrt(dx * dx + dy * dy + dz * dz)
        return (dx * head.fx + dy * head.fy + dz * head.fz) / long < SEEN_COS
    }
}

/** What a drag says to the line on the ground. */
internal enum class LineStep { BEGIN, MOVE, END }

/**
 * The brush stands in its pot until it is taken; only in the hand does a drag draw. A drag has the brush from its down
 * to its up: no timer and no tap on the pot takes it away meanwhile, and once the brush has left the hand that drag is
 * over for good.
 */
internal class BrushHold(private val line: (LineStep, P3?) -> Unit) {
    var held = false
        private set
    /** A drag has the brush, whether or not it has found ground yet. */
    var dragged = false
        private set
    /** That drag has begun a line. */
    var drawing = false
        private set
    var takenMs = 0L
        private set
    private var usedMs = 0L
    /** Where the line last was. */
    var tip: P3? = null
        private set

    /** A tap on the pot: the brush comes out, or goes back. */
    fun tapPot(nowMs: Long) {
        if (dragged) return
        if (held) drop() else {
            held = true
            takenMs = nowMs
            usedMs = nowMs
        }
    }

    /** Out of the hand without a word to the line: what is unfinished is nobody's way. */
    fun drop() {
        dragged = false
        drawing = false
        held = false
        tip = null
    }

    /** A drag goes down, over the ground [at] or over none. */
    fun press(nowMs: Long, at: P3?) {
        if (!held || dragged) return
        dragged = true
        drag(nowMs, at)
    }

    /** The line begins at the first place that answers. A move of a drag that does not have the brush says nothing. */
    fun drag(nowMs: Long, at: P3?) {
        if (!dragged || at == null) return
        usedMs = nowMs
        tip = at
        val step = if (drawing) LineStep.MOVE else LineStep.BEGIN
        drawing = true
        line(step, at)
    }

    /** A line was drawn by a tap: the brush stays in the hand. */
    fun used(nowMs: Long) { usedMs = nowMs }

    fun release(nowMs: Long) {
        if (!dragged) return
        dragged = false
        usedMs = nowMs
        if (!drawing) return
        drawing = false
        line(LineStep.END, tip)
    }

    fun tick(nowMs: Long) {
        if (held && !dragged && nowMs - usedMs >= BACK_AFTER_MS) drop()
    }

    companion object {
        const val BACK_AFTER_MS = 6_000L
    }
}

/**
 * Lets go of everything that is held, without acting on any of it: the line, the brush, the jade seal, the pads and the
 * press. A broken seal stays broken.
 */
internal fun letGoOfHolds(brush: BrushHold, crush: SealCrush, padHeld: BooleanArray, press: Press, seals: List<SealPress>) {
    brush.drop()
    if (crush.burst < 0f) crush.mend()
    padHeld.fill(false)
    press.up()
    seals.forEach { it.pointed = false }
}

/**
 * Where [p] is seen on a flat pad at [middle] that faces [eyes]: metres to the right of its middle and up, along the line
 * of sight. Null when the pad is seen edge on.
 */
internal fun onPad(p: P3, middle: P3, eyes: P3): Pair<Float, Float>? {
    val n = (eyes - middle).unit() ?: return null
    val right = P3(n.z, 0f, -n.x).unit() ?: return null
    val up = n.cross(right)
    val ray = p - eyes
    val towards = ray.dot(n)
    if (towards >= -1e-3f) return null
    val d = eyes + ray * ((middle - eyes).dot(n) / towards) - middle
    return d.dot(right) to d.dot(up)
}
