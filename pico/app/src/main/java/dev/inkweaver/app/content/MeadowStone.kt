package dev.inkweaver.app.content

import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.MoodPalette
import dev.inkweaver.app.paint.Noise
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.WorldLight
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/*
 * The floating stone (IW-252, IW-317): what it looks like, where it is, and what is done with the brush on it. Metres;
 * the stone's own frame has the middle of its top at the origin, x to the person's right and z towards them.
 */

/** A small painted mesh: x, y, z and linear r, g, b, a per vertex. */
internal class StoneMesh(val positions: FloatArray, val colors: FloatArray, val indices: IntArray) {
    val triangles get() = indices.size / 3
}

/** What lies round the stone, and so what grows on it. */
internal enum class StoneLand { MEADOW, SAND, SEABED }

/** The light of the world the stone floats in. */
internal enum class StoneHour {
    DAY, DUSK, NIGHT, STORM;

    companion object {
        fun of(palette: MoodPalette) = when {
            WorldLight.isNight(palette) -> NIGHT
            WorldLight.isDusk(palette) || palette.mood == Mood.DAWN -> DUSK
            WorldLight.isStorm(palette) -> STORM
            else -> DAY
        }
    }
}

internal object StoneShapes {
    /** The flat top's half width and half depth, and how deep the rock goes under it, in the stone's own metres. */
    const val HALF_WIDE_M = 0.27f
    const val HALF_DEEP_M = 0.2f
    const val DEPTH_M = 0.34f
    /** The whole stone with what is on it is shown this much of its own size. */
    const val SIZE = 0.62f
    /** The pot, the seal and the scroll on it are this much larger than their meshes. */
    const val THINGS = 1.35f
    const val POT_HIGH_M = 0.11f
    private const val TAU = (2 * PI).toFloat()
    /** The rock from its top down: height, and width as a share of the top's. A wide shoulder, two soft steps, a foot. */
    private val PROFILE = listOf(
        0f to 0.34f, 0f to 0.66f, -0.002f to 0.88f, -0.012f to 0.98f, -0.032f to 1.045f, -0.062f to 1.06f, -0.092f to 1.02f,
        -0.11f to 0.89f, -0.147f to 0.87f, -0.187f to 0.82f, -0.206f to 0.67f, -0.238f to 0.62f, -0.274f to 0.53f,
        -0.306f to 0.39f, -0.328f to 0.21f,
    )
    private const val AROUND = 32
    /** The moss follows the rock's rings, this many at most, so that no ridge comes through it. */
    private const val MOSS_RINGS = 12
    /** How much of the sky each ring of the rock sees: the edges of the two steps are pale, under them it is dim. */
    private val OPEN = floatArrayOf(1f, 1f, 1f, 1f, 1.08f, 1.12f, 1f, 0.66f, 0.82f, 1f, 0.62f, 0.76f, 0.8f, 0.66f, 0.55f, 0.5f)
    private val MIST = listOf(floatArrayOf(-0.1f, -0.29f, 0.12f, 0.33f), floatArrayOf(0.12f, -0.36f, 0.06f, 0.26f))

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

    private operator fun FloatArray.component4() = this[3]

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

    /** The colours of one land: rock in shade and in light, what grows on the rock in patches, moss from deep to pale. */
    private class Pigments(rockShade: Int, rockLit: Int, lichen: Int, mossDeep: Int, moss: Int, mossPale: Int) {
        val rockShade = Painter.rgb(rockShade); val rockLit = Painter.rgb(rockLit); val lichen = Painter.rgb(lichen)
        val mossDeep = Painter.rgb(mossDeep); val moss = Painter.rgb(moss); val mossPale = Painter.rgb(mossPale)
    }

    private fun pigments(land: StoneLand) = when (land) {
        StoneLand.MEADOW -> Pigments(0x41525f, 0x9fabaa, 0xaeb392, 0x2c4328, 0x4a6633, 0x6f8a4a)
        StoneLand.SAND -> Pigments(0x5a4a40, 0xc2ab8a, 0xd8c08a, 0x55522c, 0x77703c, 0x968c50)
        StoneLand.SEABED -> Pigments(0x27444f, 0x7f9d9c, 0xa9b9a0, 0x1c4440, 0x2f6456, 0x508670)
    }

    private const val STORM_GREY = 0.42f
    /** From upper left, a little towards the person. */
    private val KEY = P3(-0.5f, 0.74f, 0.45f).unit()!!
    /** Behind and to the right: where the cold rim of the night comes from. */
    private val MOON = P3(0.75f, 0.55f, -0.35f).unit()!!

    /** The colour [c] of a place that looks along [n], as it is seen in the light of [hour]. */
    private fun atHour(c: FloatArray, n: P3, hour: StoneHour): FloatArray = when (hour) {
        StoneHour.DAY -> c
        // Under a shut sky: the colours go grey and cool, and what the sun made pale loses the most.
        StoneHour.STORM -> {
            val grey = c[0] * 0.3f + c[1] * 0.59f + c[2] * 0.11f
            val dim = 0.72f - 0.14f * grey
            floatArrayOf(
                Painter.mix(c[0], grey, STORM_GREY) * dim * 0.93f,
                Painter.mix(c[1], grey, STORM_GREY) * dim,
                Painter.mix(c[2], grey, STORM_GREY) * dim * 1.1f,
            )
        }
        StoneHour.DUSK -> {
            val side = (-n.x).coerceAtLeast(0f) + 0.4f * n.y.coerceAtLeast(0f)
            floatArrayOf(c[0] * (0.92f + 0.3f * side), c[1] * (0.82f + 0.14f * side), c[2] * (0.8f + 0.02f * side))
        }
        StoneHour.NIGHT -> {
            val edge = (1f - n.z.coerceIn(0f, 1f))
            val rim = edge * edge * Painter.step(0.35f, 0.95f, n.dot(MOON))
            floatArrayOf(c[0] * 0.24f + 0.34f * rim, c[1] * 0.33f + 0.45f * rim, c[2] * 0.52f + 0.62f * rim)
        }
    }

    /** The rock's points, ring by ring from the top, and which way each looks. The last two are the top's and the foot's middle. */
    private class Rock(val points: List<P3>, val normals: List<P3>, val faces: List<IntArray>) {
        /** The place [row] rings down from the middle of the top (0) along the side [i], and which way it looks there. */
        fun down(i: Int, row: Float): Pair<P3, P3> {
            fun index(r: Int) = if (r == 0) points.size - 2 else (r - 1) * AROUND + i
            val r = row.toInt().coerceIn(0, PROFILE.size - 1); val k = row - r
            val a = index(r); val b = index(r + 1)
            return points[a] + (points[b] - points[a]) * k to (normals[a] + (normals[b] - normals[a]) * k).unit()!!
        }
    }

    /** Whether a crack runs through this place: a few lines that come down from the shoulder and wander. */
    private fun crack(i: Int, row: Int) = row >= 5 && CRACKS.any { (at, from, to) -> row in from..to && i == at + (row - from) / 3 }
    private val CRACKS = listOf(Triple(19, 5, 12), Triple(25, 7, 14), Triple(29, 5, 9), Triple(3, 6, 12), Triple(12, 5, 11))

    /** One closed weathered block: rounded square in section, pushed in and out by noise, flat on top. */
    private val ROCK: Rock by lazy {
        fun superRound(v: Float) = sign(v) * abs(v).pow(2f / 2.7f)
        val points = ArrayList<P3>()
        for ((row, ring) in PROFILE.withIndex()) {
            val (y, r) = ring
            val deep = -y / DEPTH_M
            for (i in 0 until AROUND) {
                val a = TAU * i / AROUND
                val cx = superRound(cos(a)); val cz = -superRound(sin(a))
                val big = Noise.value(cx * 1.6f + 11f, y * 11f, cz * 1.6f + 5f) - 0.5f
                val small = Noise.value(cx * 4.1f + 3f, y * 27f, cz * 4.1f + 9f) - 0.5f
                val wide = r * (1f + (if (row < 2) 0.08f else 0.26f) * big + (if (row < 3) 0f else 0.11f) * small) * (if (crack(i, row)) 0.91f else 1f)
                val sag = if (row < 4) 0f else 0.07f * (Noise.value(cx * 2.2f + 8f, row * 0.21f, cz * 2.2f) - 0.5f) * (0.4f + deep)
                points.add(P3(cx * wide * HALF_WIDE_M + 0.035f * deep * deep, y + sag, cz * wide * HALF_DEEP_M))
            }
        }
        val top = points.size; points.add(P3(0f, 0f, 0f))
        val foot = points.size; points.add(P3(0.04f, -DEPTH_M, 0.005f))
        val faces = ArrayList<IntArray>()
        for (i in 0 until AROUND) {
            val j = (i + 1) % AROUND
            faces.add(intArrayOf(top, i, j))
            for (row in 0 until PROFILE.lastIndex) {
                val a = row * AROUND; val b = a + AROUND
                faces.add(intArrayOf(a + i, b + i, b + j)); faces.add(intArrayOf(a + i, b + j, a + j))
            }
            val last = PROFILE.lastIndex * AROUND
            faces.add(intArrayOf(last + i, foot, last + j))
        }
        val sums = MutableList(points.size) { P3(0f, 0f, 0f) }
        for (f in faces) {
            val n = (points[f[1]] - points[f[0]]).cross(points[f[2]] - points[f[0]])
            for (v in f) sums[v] = sums[v] + n
        }
        Rock(points, sums.map { it.unit() ?: P3(0f, 1f, 0f) }, faces)
    }

    /** How many rings down the moss hangs on the side [i]: a cloth with a few long tongues. */
    private fun drape(i: Int): Float {
        val a = TAU * i / AROUND
        val tongue = Noise.value(cos(a) * 3.4f + 4f, 0.7f, sin(a) * 3.4f + 9f)
        return (4f + 6.4f * Painter.step(0.42f, 0.8f, tongue) + 1.6f * (Noise.value(i * 0.9f, 3f, 0f) - 0.5f)).coerceAtMost(MOSS_RINGS - 0.2f)
    }

    /** Where the things stand on the top, as x and z, and how far their soft shade reaches. */
    private val SHADES = listOf(Triple(-0.09f, -0.045f, 0.1f), Triple(0.09f, -0.045f, 0.085f))

    /** The bare rock: light from above, cool shade, veins, lichen, and the shade of the moss's edge on it. */
    private fun Build.rock(land: StoneLand, hour: StoneHour) {
        val g = pigments(land)
        val rock = ROCK
        val base = count
        for ((v, p) in rock.points.withIndex()) {
            val n = rock.normals[v]
            var c = mix(g.rockShade, g.rockLit, Painter.step(-0.35f, 0.95f, n.dot(KEY)))
            val open = OPEN[if (v < rock.points.size - 2) v / AROUND + 1 else if (v == rock.points.size - 2) 0 else OPEN.lastIndex]
            val wash = open * (0.86f + 0.3f * Noise.value(p.x * 17f, p.y * 24f, p.z * 17f) - 0.2f * (-p.y / DEPTH_M))
            val warp = 2.5f * Noise.value(p.x * 9f, p.y * 9f, p.z * 9f)
            val vein = 1f - Painter.step(0.03f, 0.16f, abs(Noise.value(p.x * 8f + warp, p.y * 30f + warp, p.z * 8f) - 0.5f))
            // Uneven as a wash that dried on paper.
            val dab = 0.93f + 0.14f * Noise.value(p.x * 61f + 9f, p.y * 61f, p.z * 61f + 4f)
            val cracked = if (v < rock.points.size - 2 && crack(v % AROUND, v / AROUND)) 0.62f else 1f
            c = FloatArray(3) { c[it] * wash * dab * cracked * (1f - 0.36f * vein) }
            val patch = Painter.step(0.62f, 0.8f, Noise.value(p.x * 23f + 2f, p.y * 23f, p.z * 23f + 7f))
            c = mix(c, g.lichen, 0.75f * patch * Painter.step(-0.2f, 0.45f, n.y + n.dot(KEY) * 0.5f))
            if (v < rock.points.size - 2) {
                val below = v / AROUND + 1 - drape(v % AROUND)
                if (below > -0.6f && below < 1.6f) c = FloatArray(3) { c[it] * 0.74f }
            }
            val seen = atHour(c, n, hour)
            point(p.x, p.y, p.z, seen)
        }
        for (f in rock.faces) face(base + f[0], base + f[1], base + f[2])
    }

    /** A soft raised layer on the top that thins out over the edge until it is the rock. */
    private fun Build.moss(land: StoneLand, hour: StoneHour) {
        val g = pigments(land)
        val base = count
        fun add(p: P3, n: P3, edge: Float) {
            val tuft = Noise.value(p.x * 31f + 1f, p.y * 31f, p.z * 31f)
            val patch = Noise.value(p.x * 11f, p.y * 11f + 5f, p.z * 11f)
            val t = Painter.step(-0.2f, 0.95f, n.dot(KEY)) + 0.9f * (tuft - 0.5f)
            var c = if (t < 0.5f) mix(g.mossDeep, g.moss, t * 2f) else mix(g.moss, g.mossPale, t * 2f - 1f)
            c = mix(c, g.mossDeep, 0.45f * Painter.step(0.5f, 0.8f, patch))
            c = mix(c, mix(g.mossDeep, g.rockShade, 0.4f), edge)
            val dab = 0.82f + 0.36f * Noise.value(p.x * 57f, p.y * 57f + 2f, p.z * 57f)
            // The shoulder catches the light; soft dark where something stands.
            val crown = 1f + 0.16f * Painter.step(0.75f, 0.95f, hypot(p.x / HALF_WIDE_M, p.z / HALF_DEEP_M)) * Painter.step(-0.05f, -0.01f, p.y)
            val under = SHADES.minOf { (x, z, far) -> 0.62f + 0.38f * Painter.step(0.4f * far, far, hypot(p.x - x, p.z - z)) }
            c = FloatArray(3) { c[it] * dab * crown * under }
            val seen = atHour(c, n, hour)
            point(p.x, p.y, p.z, seen)
        }
        fun at(i: Int, ring: Int) = minOf(ring.toFloat(), drape(i))
        for (ring in 1..MOSS_RINGS) for (i in 0 until AROUND) {
            val row = at(i, ring)
            val share = row / drape(i)
            val (p, n) = ROCK.down(i, row)
            val lump = Noise.value(p.x * 27f + 6f, p.y * 27f, p.z * 27f)
            // Low where the things stand, a cushion on the shoulder, nothing at its edge.
            val thick = if (share >= 1f) 0.0005f else (0.004f + 0.015f * lump * Painter.step(2f, 4f, row)) * (1f - 0.55f * share * share)
            add(p + n * thick, n, if (share >= 1f) 0.45f else 0.2f * Painter.step(0.75f, 1f, share))
        }
        val (middle, up) = ROCK.down(0, 0f)
        add(middle + up * 0.004f, up, 0f)
        val top = count - 1
        for (i in 0 until AROUND) {
            val j = (i + 1) % AROUND
            face(top, base + i, base + j)
            for (ring in 1 until MOSS_RINGS) {
                if (ring >= drape(i) && ring >= drape(j)) break
                val a = base + (ring - 1) * AROUND; val b = a + AROUND
                face(a + i, b + i, b + j); face(a + i, b + j, a + j)
            }
        }
    }

    /** One long leaf that rises from [foot], goes [out] and bends over, seen from both sides. */
    private fun Build.leaf(foot: P3, out: P3, rise: Float, wide: Float, low: FloatArray, high: FloatArray, hour: StoneHour) {
        val side = (P3(-out.z, 0f, out.x).unit() ?: P3(1f, 0f, 0f)) * wide
        val steps = 4
        var last = IntArray(0)
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            val mid = foot + out * t + P3(0f, rise * 4f * t * (1f - 0.62f * t), 0f)
            val w = side * (1f - t * t * 0.92f)
            val c = atHour(mix(low, high, t), P3(0f, 0.7f, 0.7f), hour)
            val now = intArrayOf((mid - w).let { point(it.x, it.y, it.z, c) }, (mid + w).let { point(it.x, it.y, it.z, c) })
            if (s > 0) {
                face(last[0], last[1], now[1]); face(last[0], now[1], now[0])
                face(last[0], now[1], last[1]); face(last[0], now[0], now[1])
            }
            last = now
        }
    }

    /** Three small plants and no more: an orchid behind the pot, a short one at the right, a few tiny flowers. */
    private fun Build.plants(land: StoneLand, hour: StoneHour) {
        val g = pigments(land)
        fun tuft(at: P3, leaves: Int, long: Float, turn: Float, seed: Int) {
            for (k in 0 until leaves) {
                val dice = Noise.value(seed + k * 3.7f, k * 1.3f, 0.5f)
                val a = turn + (k - (leaves - 1) / 2f) * 0.62f + (dice - 0.5f) * 0.5f
                val far = long * (0.55f + 0.8f * dice)
                leaf(at, P3(cos(a) * far, -far * (0.15f + 0.5f * (1f - dice)), -sin(a) * far), long * (0.22f + 0.3f * dice), 0.0062f, g.moss, mix(g.mossPale, g.lichen, 0.5f), hour)
            }
        }
        tuft(P3(-0.19f, 0f, -0.095f), 7, 0.13f, 2.6f, 3)
        tuft(P3(0.215f, -0.006f, 0.03f), 4, 0.075f, 0.1f, 11)
        val petal = Painter.rgb(if (land == StoneLand.SAND) 0xe8a56a else 0xe9e4d4)
        for ((n, at) in listOf(0.55f to 26, 0.66f to 27, 0.5f to 23).withIndex()) {
            val (share, i) = at
            val (p, normal) = ROCK.down(i, drape(i) * share)
            val middle = p + normal * 0.022f
            val across = (P3(0f, 1f, 0f).cross(normal).unit() ?: P3(1f, 0f, 0f))
            val up = normal.cross(across)
            val c = atHour(petal, normal, hour)
            val wide = 0.012f - 0.0016f * n
            val centre = point(middle.x, middle.y, middle.z, atHour(Painter.rgb(0xd9a441), normal, hour))
            val ring = List(10) {
                val a = TAU * it / 10
                val r = if (it % 2 == 0) wide else wide * 0.45f
                val q = middle + across * (cos(a) * r) + up * (sin(a) * r)
                point(q.x, q.y, q.z, c)
            }
            for (k in 0 until 10) face(centre, ring[k], ring[(k + 1) % 10])
        }
    }

    /** The rock alone: one closed body. */
    fun body(land: StoneLand, hour: StoneHour = StoneHour.DAY): StoneMesh = Build().also { it.rock(land, hour) }.mesh()

    /**
     * The small floating rock: one weathered block whose flat top lies at height 0, moss that lies on it like a cloth,
     * and a few small plants.
     */
    fun stone(land: StoneLand, hour: StoneHour = StoneHour.DAY): StoneMesh {
        val b = Build()
        b.rock(land, hour)
        b.moss(land, hour)
        b.plants(land, hour)
        return b.mesh()
    }

    /** A little mist under the rock: soft flat clouds that are nothing at their rims. */
    fun mist(hour: StoneHour = StoneHour.DAY): StoneMesh {
        val b = Build()
        val white = Painter.rgb(if (hour == StoneHour.NIGHT) 0x56688c else if (hour == StoneHour.STORM) 0x8d969e else if (hour == StoneHour.DUSK) 0xf2ddd0 else 0xf4f7fa)
        val sides = 20
        for (cloud in MIST) {
            val (x, y, z, wide) = cloud
            val middle = b.point(x, y, z, white, alpha = 0.3f)
            val rim = List(sides) { val a = TAU * it / sides; b.point(x + cos(a) * wide, y + sin(a) * wide * 0.14f, z - sin(a) * wide * 0.2f, white, alpha = 0f) }
            for (i in 0 until sides) b.face(middle, rim[i], rim[(i + 1) % sides])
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
}

/**
 * The stone floats in the lower right of the view. It goes where the head turns, late and damped, and is never stiff:
 * [step] once a frame with the head, then [x], [y], [z] is the middle of its top and [yawDeg] turns its front to the
 * person.
 */
internal class StoneFloat {
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set
    var yawDeg = 0f
        private set
    private var yaw = 0f
    private var pitch = 0f
    private var yawSpeed = 0f
    private var pitchSpeed = 0f
    private var eye: P3? = null
    private var time = 0f

    fun step(head: HeadView, dtSec: Float) {
        val dt = dtSec.coerceIn(0f, 0.1f)
        time += dt
        // Looking straight up or down the head has no way it looks to: the yaw stays.
        val level = hypot(head.fx, head.fz)
        val wantYaw = if (level > 0.2f) atan2(head.fx, head.fz) else yaw
        val wantPitch = atan2(head.fy, level).coerceIn(-MOST_PITCH, MOST_PITCH)
        val at = P3(head.x, head.y, head.z)
        val was = eye
        if (was == null) {
            yaw = wantYaw
            pitch = wantPitch
            eye = at
        } else {
            val turn = atan2(sin(wantYaw - yaw), cos(wantYaw - yaw))
            // A spring that is damped just enough not to swing.
            val k = 2f / LATE_S
            yawSpeed += (k * k * turn - 2f * k * yawSpeed) * dt
            pitchSpeed += (k * k * (wantPitch - pitch) - 2f * k * pitchSpeed) * dt
            yaw += yawSpeed * dt
            pitch += pitchSpeed * dt
            eye = was + (at - was) * (1f - exp(-dt / WALK_S))
        }
        val from = eye!!
        val ahead = P3(sin(yaw) * cos(pitch), sin(pitch), cos(yaw) * cos(pitch))
        val right = P3(-cos(yaw), 0f, sin(yaw))
        val up = right.cross(ahead)
        val place = from + ahead * AHEAD_M + right * ASIDE_M - up * BELOW_M
        x = place.x
        y = place.y + BOB_M * sin(time * BOB_RATE)
        z = place.z
        yawDeg = atan2(from.x - x, from.z - z) / RAD
    }

    /** [p] of the stone's own frame, in stage metres. */
    fun at(p: P3): P3 {
        val a = yawDeg * RAD
        val s = StoneShapes.SIZE
        return P3(x + (p.x * cos(a) + p.z * sin(a)) * s, y + p.y * s, z + (p.z * cos(a) - p.x * sin(a)) * s)
    }

    companion object {
        private const val RAD = (PI / 180.0).toFloat()
        /** About 1.1 m from the eyes. */
        const val AHEAD_M = 0.95f
        const val ASIDE_M = 0.46f
        const val BELOW_M = 0.38f
        private const val MOST_PITCH = 1.0f
        private const val LATE_S = 0.45f
        private const val WALK_S = 0.15f
        private const val BOB_M = 0.008f
        private const val BOB_RATE = 1.6f
    }
}

/** What the person should do next; only it glows. */
internal enum class Next { SHEET, BOWL, RED_SEAL, HAND, BRUSH, PATH, FOLLOW, BLOOM, PUT_BACK, STORY, JADE_SEAL, PAPER }

/** What [nextThing] goes by. */
internal data class Doing(
    val inWorld: Boolean,
    /** The desk's sheet lies open, or the world has arrived. */
    val ready: Boolean,
    val strokes: Int = 0,
    val marked: Boolean = false,
    /** The sheet bears the seal of a visit: it is finished. */
    val finished: Boolean = false,
    /** Since the last stroke ended. */
    val restSec: Float = 0f,
    val brushHeld: Boolean = false,
    val brushUsed: Boolean = false,
    val worldSec: Float = 0f,
    /** There is a being to rest a hand on, and in this visit no signs have come out yet. */
    val handDue: Boolean = false,
    /** Signs have come out or the being was stroked, at some time in this visit. */
    val handUsed: Boolean = false,
    val signTaken: Boolean = false,
    /** Since a hand was last on anything, or what a sign set going was still running. */
    val freeSec: Float = 0f,
    /** Since the last sign was taken, whatever the hand has done since. */
    val signSec: Float = 0f,
    /** The brush, or the story, has glowed for as long as it may. */
    val brushOver: Boolean = false,
    val storyOver: Boolean = false,
    /** The turn that was on a moment ago, and how long it is since anything was said or glowed. */
    val turn: Next? = null,
    val quietSec: Float = CALM_GAP_SEC,
    /** Those that are only for who has not done them yet: the bowl, the first line, the way back and the story. */
    val undoNew: Boolean = false,
    val pathNew: Boolean = false,
    val putBackNew: Boolean = false,
    /** The story lies rolled on the stone, and nobody has opened one yet. */
    val storyNew: Boolean = false,
    /** Since a line was drawn whose words are still to be said; null when there is none. */
    val followSec: Float? = null,
    /** The being set out along that line; else only the line is there. */
    val follows: Boolean = false,
    /** The brush has been in the hand so long without drawing. */
    val idleSec: Float = 0f,
    val busy: Boolean = false,
)

internal fun nextThing(d: Doing): Next? = when {
    !d.ready || d.busy -> null
    d.inWorld -> when {
        // A line just drawn keeps its few seconds. An overdue way home shows the moment that ends.
        d.followSec != null && d.followSec < FOLLOW_SEC -> if (d.follows) Next.FOLLOW else Next.BLOOM
        // The way home is due on the clock, ahead of a brush, a story, or a line still in the hand.
        d.worldSec >= HOME_BY_SEC -> Next.JADE_SEAL
        d.brushHeld && !d.brushUsed && d.pathNew -> Next.PATH
        d.brushHeld && d.brushUsed && d.putBackNew && d.idleSec >= PUT_BACK_SEC -> Next.PUT_BACK
        // Due on the clock: a hand, a story, or a quiet moment does not keep it back.
        brushByNow(d) -> Next.BRUSH
        // Nothing else begins just before the way home.
        d.worldSec > HOME_BY_SEC - CALM_GAP_SEC -> d.turn.takeIf { it == Next.JADE_SEAL }
        d.brushHeld && !d.brushUsed -> null
        // A new turn waits for a calm moment; the one that is on goes on.
        else -> calmTurn(d)?.takeIf { it == d.turn || d.quietSec >= CALM_GAP_SEC }
    }
    d.finished -> Next.PAPER
    d.strokes == 0 && !d.marked -> Next.SHEET
    d.strokes > 0 && !d.marked && d.undoNew -> Next.BOWL
    d.strokes > 0 && !d.marked && d.restSec >= REST_SEC -> Next.RED_SEAL
    else -> null
}

/** It is said of the brush in the hand, or of what it has just drawn. */
internal val Next?.ofBrush: Boolean get() = this == Next.PATH || this == Next.FOLLOW || this == Next.BLOOM || this == Next.PUT_BACK

/**
 * Whether the light of [next] is kept back: signs or the seal are before the eyes ([covered]), or the brush is in the
 * hand and this is not said of it. The way back at its latest time, [sec] into the visit, is not kept back by the brush.
 */
internal fun keptBack(next: Next?, covered: Boolean, brushHeld: Boolean, sec: Float): Boolean =
    covered || brushHeld && !next.ofBrush && !(next == Next.JADE_SEAL && sec >= HOME_BY_SEC)

/** The brush is due, and it is not already taken or in the hand. */
private fun brushByNow(d: Doing): Boolean =
    d.worldSec >= BRUSH_ALONE_SEC && !d.brushUsed && !d.brushHeld && !d.brushOver

/** Whose turn it is in the world by what has been done: the resting hand, the brush, the story, the way back. */
private fun calmTurn(d: Doing): Next? {
    if (d.handDue) return Next.HAND
    if (!d.brushUsed && !d.brushHeld && !d.brushOver) {
        if (d.turn == Next.BRUSH) return Next.BRUSH.takeIf { d.worldSec >= BRUSH_ALONE_SEC }
        // A sign may bring the brush once it is due, not before, and not while its act is still going.
        if (d.signTaken) {
            if (d.worldSec < BRUSH_ALONE_SEC) return null
            return Next.BRUSH.takeIf { d.freeSec >= BRUSH_FREE_SEC || d.signSec >= BRUSH_BY_SEC }
        }
        if (d.worldSec < BRUSH_ALONE_SEC) return null
        // Who never used a hand is shown the brush; who did and took no sign goes on to what follows.
        if (!d.handUsed) return Next.BRUSH
    }
    if (d.storyNew && !d.storyOver) return Next.STORY
    // The way home waits for its own time. A finished story does not bring it early.
    if (d.worldSec < HOME_BY_SEC) return null
    return Next.JADE_SEAL
}

/**
 * What has been done in one visit of the world, for [nextThing]. [hear] before it is asked, [showed] with its answer,
 * both once a frame after the way in.
 */
internal class Visit {
    var sec = 0f
        private set
    var handOver = false
        private set
    var handUsed = false
        private set
    var signTaken = false
        set(value) {
            field = value
            signSec = 0f
        }
    var signSec = 0f
        private set
    var freeSec = 0f
        private set
    var quietSec = 0f
        private set
    var turn: Next? = null
        private set
    private var handIdle = 0f
    private var brushShown = 0f
    private var storyShown = 0f
    private var signs = false
    private var brushTaken = false
    private val past = HashSet<Step>()
    private val presented = HashSet<Step>()
    private var said: Step? = null

    val brushOver: Boolean get() = brushTaken || brushShown >= GLOW_MOST_SEC
    val storyOver: Boolean get() = storyShown >= GLOW_MOST_SEC

    /**
     * [signsOut]: signs are out, [ofBeing] those of the being: a tree's signs are not a hand on what he drew.
     * [petted]: the being was just stroked, which is no sign. [onThing]: a hand is on something, or holds
     * something. [acting]: something still does what a sign asked. [brushHeld]: the brush is in the hand; once it was,
     * its turn is over.
     */
    fun hear(dt: Float, signsOut: Boolean, ofBeing: Boolean, petted: Boolean, onThing: Boolean, acting: Boolean, brushHeld: Boolean) {
        sec += dt
        signs = signsOut
        if (signsOut) handUsed = true
        if (ofBeing) handOver = true
        if (brushHeld) brushTaken = true
        signSec += dt
        freeSec = if (signsOut || petted || onThing || acting) 0f else freeSec + dt
    }

    /**
     * [line] as it is asked in this visit. [there] is true once that line is the one on screen.
     * A line another has followed does not come again. One that was only asked, and replaced before it was [there],
     * was never presented, so it is not spent. Its light may return either way.
     */
    fun once(line: Step?, there: Boolean = true): Step? {
        if (line != null && there) presented.add(line)
        if (line == null || line in past) return null
        if (line != said) {
            said?.let { if (it in presented) past.add(it) }
            said = line
        }
        return line
    }

    /** [next] is what [nextThing] said; [seen] says that its light or its words could be seen. */
    fun showed(next: Next?, seen: Boolean, dt: Float) {
        turn = next.takeIf { seen }
        quietSec = if (seen && next != null || signs) 0f else quietSec + dt
        when (turn) {
            // It goes when nobody has done anything for so long while it was there.
            Next.HAND -> {
                handIdle = if (freeSec > 0f) handIdle + dt else 0f
                if (handIdle >= HAND_MOST_SEC) handOver = true
            }
            Next.BRUSH -> brushShown += dt
            Next.STORY -> storyShown += dt
            else -> Unit
        }
    }
}

internal const val REST_SEC = 2f
internal const val FOLLOW_SEC = 3f
internal const val PUT_BACK_SEC = 10f
/** Nothing is said and nothing glows for so long after the world has opened, or after the last light or line. */
internal const val CALM_GAP_SEC = 8f
internal const val HAND_MOST_SEC = 40f
internal const val BRUSH_FREE_SEC = 15f
/** The brush waits no longer than this after the last sign, also when the hand keeps pointing at things. */
internal const val BRUSH_BY_SEC = 20f
/** With no sign taken, the brush is due this long after the world has fully opened. */
internal const val BRUSH_ALONE_SEC = 25f
internal const val GLOW_MOST_SEC = 30f
/** The way home is due this long after the world has fully opened, ahead of whatever is still waiting. */
internal const val HOME_BY_SEC = 35f

/** What a drag says to the line on the ground. */
internal enum class LineStep { BEGIN, MOVE, END }

/**
 * The brush stands in its pot until it is taken, and stays in the hand until it is given back; only in the hand does a
 * drag draw. Once the brush has left the hand that drag is over for good.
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
    /** Where the line last was. */
    var tip: P3? = null
        private set

    /** A tap on the pot: the brush comes out, or goes back. */
    fun tapPot() {
        if (dragged) return
        if (held) drop() else held = true
    }

    /** Out of the hand without a word to the line: what is unfinished is nobody's way. */
    fun drop() {
        dragged = false
        drawing = false
        held = false
        tip = null
    }

    /** A drag goes down, over the ground [at] or over none. */
    fun press(at: P3?) {
        if (!held || dragged) return
        dragged = true
        drag(at)
    }

    /** The line begins at the first place that answers. A move of a drag that does not have the brush says nothing. */
    fun drag(at: P3?) {
        if (!dragged || at == null) return
        tip = at
        val step = if (drawing) LineStep.MOVE else LineStep.BEGIN
        drawing = true
        line(step, at)
    }

    fun release() {
        if (!dragged) return
        dragged = false
        if (!drawing) return
        drawing = false
        line(LineStep.END, tip)
    }
}

/**
 * A touch on the jade seal. Where it is on a sign that lies behind the seal's pad, the sign takes it. True when the
 * seal was taken by it.
 */
internal fun tapSeal(crush: SealCrush, onSign: () -> Boolean): Boolean = !onSign() && crush.take()

/**
 * The jade seal is taken while the brush is out: the brush goes back first, then the seal cracks. True when it was sent
 * back now.
 */
internal fun brushBackFirst(sealTaken: Boolean, brush: BrushHold): Boolean {
    if (!sealTaken || !brush.held) return false
    brush.tapPot()
    return !brush.held
}

/**
 * Lets go of everything that is held, without acting on any of it: the line, the brush, the jade seal and the press. A
 * broken seal stays broken.
 */
internal fun letGoOfHolds(brush: BrushHold, crush: SealCrush, press: Press, seals: List<SealPress>) {
    brush.drop()
    if (crush.burst < 0f) crush.mend()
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
