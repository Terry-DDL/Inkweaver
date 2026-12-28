package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.STONE_AHEAD_M
import dev.inkweaver.app.form.STONE_ASIDE_M
import dev.inkweaver.app.paint.Noise
import dev.inkweaver.app.paint.Painter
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
    /** The flat top over the ground. */
    const val TOP_M = 0.55f
    const val HALF_WIDE_M = 0.175f
    const val POT_HIGH_M = 0.11f
    private const val TAU = (2 * PI).toFloat()
    /** Where the boulder is cut: the way the face looks, and how far out it is. */
    private val CUTS = listOf(0.35f to 0.92f, 1.75f to 0.86f, 2.9f to 0.95f, 4.25f to 0.88f, 5.4f to 0.9f)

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

    /** The boulder with its moss and the grass at its foot, one mesh. */
    fun stone(land: StoneLand, light: FloatArray = Painter.LIGHT): StoneMesh {
        val b = Build()
        val grey = Painter.rgb(if (land == StoneLand.SAND) 0xc0ac8c else if (land == StoneLand.SEABED) 0x7d969a else 0xaeb4ab)
        val dark = Painter.rgb(if (land == StoneLand.SAND) 0x6a5540 else 0x3d4a48)
        val moss = Painter.rgb(if (land == StoneLand.SEABED) 0x3f7462 else 0x4f7d28)
        val young = Painter.rgb(if (land == StoneLand.SEABED) 0x6aa488 else 0x93b842)
        // Height and half width from below the ground to the middle of the flat top: a broad foot, a waist, a shoulder.
        val rows = listOf(
            -0.16f to 0.23f, -0.03f to 0.235f, 0.06f to 0.228f, 0.13f to 0.212f, 0.2f to 0.197f, 0.26f to 0.188f,
            0.32f to 0.183f, 0.39f to 0.185f, 0.46f to 0.186f, 0.51f to 0.178f, 0.538f to 0.166f, TOP_M to 0.15f,
            TOP_M to 0.1f, TOP_M to 0.05f, TOP_M to 0.001f,
        )
        b.turned(36, rows, at = { a, y, r ->
            val x = cos(a); val z = -sin(a)
            // Squarish, and cut by a few upright faces, so that it has edges and clefts instead of being a post.
            var k = (abs(x).pow(3f) + abs(z).pow(3f)).pow(-1f / 3f)
            for (cut in CUTS) {
                val facing = x * cos(cut.first) + z * sin(cut.first)
                if (facing > 0.5f) k = minOf(k, cut.second / facing)
            }
            val rough = 0.8f + 0.3f * Noise.value(x * 1.9f + 5f, y * 6f, z * 1.9f) + 0.14f * Noise.value(x * 5f, y * 15f, z * 5f)
            // The top stays flat and wide enough for what lies on it.
            val wide = k * if (y >= TOP_M) 0.7f + 0.3f * rough else rough
            P3(x * r * wide, y, z * r * wide * 0.92f)
        }) { p, n, _ ->
            // Moss lies thick on the shoulder and runs down in tongues.
            val patch = Noise.value(p.x * 9f + 3f, p.y * 9f, p.z * 9f) + 0.4f * Noise.value(p.x * 37f, p.y * 37f, p.z * 37f)
            val grows = if (land == StoneLand.SAND) 0f else ((patch - 0.72f + 0.55f * (p.y / TOP_M - 0.55f) + 0.1f * n.y) * 6f)
            val grain = Noise.value(p.x * 29f, p.y * 29f, p.z * 29f)
            val stone = mix(dark, grey, 0.15f + 1.2f * p.y / TOP_M + 0.6f * (grain - 0.5f))
            val green = mix(moss, young, Noise.value(p.x * 55f, p.y * 55f, p.z * 55f) * 1.6f - 0.4f)
            mix(stone, green, grows) to lit(n, light)
        }
        // Grass round the foot; in the sea it is weed, on sand dry tufts.
        val low = Painter.rgb(if (land == StoneLand.SAND) 0x8f7a46 else if (land == StoneLand.SEABED) 0x1f5a52 else 0x3f6f26)
        val tip = Painter.rgb(if (land == StoneLand.SAND) 0xd8c27c else if (land == StoneLand.SEABED) 0x74b08a else 0xb6d55a)
        val blades = if (land == StoneLand.SAND) 40 else 76
        for (i in 0 until blades) {
            fun dice(k: Int) = Noise.value(i * 7.31f + k * 3.17f, k * 1.93f, i * 0.57f)
            val a = TAU * (i + dice(1)) / blades
            val r = 0.21f + 0.09f * dice(2)
            val x = cos(a) * r; val z = sin(a) * r
            val high = 0.09f + 0.15f * dice(3)
            val wide = 0.006f + 0.005f * dice(4)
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
        val reach = (0.2f * flat / light[1].coerceAtLeast(0.2f)).coerceAtMost(0.3f)
        val cx = -light[0] / flat * reach; val cz = -light[2] / flat * reach
        val middle = b.point(cx * 0.6f, 0.012f, cz * 0.6f, ink, alpha = 0.55f)
        val sides = 24
        val inner = List(sides) { val a = TAU * it / sides; b.point(cx * 0.6f + cos(a) * 0.24f, 0.012f, cz * 0.6f - sin(a) * 0.24f, ink, alpha = 0.4f) }
        val outer = List(sides) { val a = TAU * it / sides; b.point(cx + cos(a) * 0.42f, 0.012f, cz - sin(a) * 0.42f, ink, alpha = 0f) }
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
        private val PLACES = listOf(STONE_AHEAD_M to STONE_ASIDE_M, 1.7f to 0.65f, 1.5f to 1.0f, 1.3f to 0.85f, 1.9f to 0.9f, 2.1f to 0.6f, 1.0f to 0.95f)
        const val LEFT_BEHIND_M = 6f
        private const val SEEN_COS = 0.5f

        /** Beside the person at [head], on the first of the places that [clear] allows. */
        fun beside(head: HeadView, clear: (Float, Float) -> Boolean): StoneSpot {
            // By the head's right side, which stays level however deeply the person looks down.
            val long = hypot(head.rx, head.rz)
            val rx = if (long > 0.1f) head.rx / long else 1f
            val rz = if (long > 0.1f) head.rz / long else 0f
            fun spot(place: Pair<Float, Float>): StoneSpot {
                val x = head.x + rz * place.first + rx * place.second
                val z = head.z - rx * place.first + rz * place.second
                return StoneSpot(x, z, kotlin.math.atan2(head.x - x, head.z - z) / RAD)
            }
            return PLACES.asSequence().map(::spot).firstOrNull { clear(it.x, it.z) } ?: spot(PLACES[0])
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

/** The brush stands in its pot until it is taken; only in the hand does a drag draw. */
internal class BrushHold(private val line: (LineStep, P3?) -> Unit) {
    var held = false
        private set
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
        if (held) putBack() else {
            held = true
            takenMs = nowMs
            usedMs = nowMs
        }
    }

    fun press(nowMs: Long, at: P3) {
        if (!held || drawing) return
        drawing = true
        usedMs = nowMs
        tip = at
        line(LineStep.BEGIN, at)
    }

    fun drag(nowMs: Long, at: P3) {
        if (!drawing) return
        usedMs = nowMs
        tip = at
        line(LineStep.MOVE, at)
    }

    fun release(nowMs: Long) {
        if (!drawing) return
        drawing = false
        usedMs = nowMs
        line(LineStep.END, tip)
    }

    fun tick(nowMs: Long) {
        if (held && !drawing && nowMs - usedMs >= BACK_AFTER_MS) putBack()
    }

    fun putBack() {
        if (drawing) line(LineStep.END, tip)
        drawing = false
        held = false
        tip = null
    }

    companion object {
        const val BACK_AFTER_MS = 6_000L
    }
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
