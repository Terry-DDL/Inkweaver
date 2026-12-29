package dev.inkweaver.app.content

import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.paint.MoodPalette
import dev.inkweaver.app.paint.Noise
import dev.inkweaver.app.paint.Painter
import dev.inkweaver.app.paint.SkyCelestial
import dev.inkweaver.app.paint.WorldLight
import dev.inkweaver.app.touch.Press
import dev.inkweaver.app.touch.cross
import dev.inkweaver.app.touch.dot
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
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

/**
 * The light of the world the stone is standing in, baked into its colours. A change of mood is a new [key], so noon and
 * night are not the same rock.
 */
internal class StoneSky(
    internal val gain: FloatArray,
    private val rim: FloatArray,
    val dir: FloatArray,
    val night: Boolean,
    val dusk: Boolean,
    val sea: Boolean,
    private val stamp: Int,
) {
    fun key() = stamp

    /** Per-channel sRGB multiplier for a face that looks along [n]. Night stays blue; dusk warms only the lit side. */
    fun shade(n: P3): FloatArray {
        val light = if (sea) Painter.refractSeaLight(dir) else dir
        val lit = (n.x * light[0] + n.y * light[1] + n.z * light[2]).coerceAtLeast(0f)
        val fill = if (night) 0.22f else if (dusk) 0.38f else 0.48f
        val body = fill + (1f - fill) * lit
        val out = FloatArray(3) { body * gain[it] }
        if (night) {
            val graze = lit * (1f - lit) * 4f
            for (i in 0..2) out[i] += 0.2f * graze * rim[i]
        } else if (dusk) {
            val warm = lit * 0.28f
            for (i in 0..2) out[i] = out[i] * (1f - warm) + rim[i] * warm
        }
        for (i in 0..2) out[i] = out[i].coerceIn(0f, 1f)
        return out
    }

    companion object {
        val NOON: StoneSky = of(MoodPalette.of(Mood.NOON), SkyCelestial.sunDirFor(Mood.NOON))
        val DUSK: StoneSky = of(MoodPalette.of(Mood.DUSK), SkyCelestial.sunDirFor(Mood.DUSK))
        val NIGHT: StoneSky = of(MoodPalette.of(Mood.NIGHT), SkyCelestial.sunDirFor(Mood.NIGHT))

        fun of(palette: MoodPalette, sunDir: FloatArray): StoneSky {
            val len = hypot(sunDir[0], hypot(sunDir[1], sunDir[2])).coerceAtLeast(1e-6f)
            val dir = floatArrayOf(sunDir[0] / len, sunDir[1] / len, sunDir[2] / len)
            val kind = if (palette.water != null) 2 else if (palette.sand) 1 else 0
            fun q(c: Float) = ((c + 1f) * 3.5f).toInt().coerceIn(0, 6)
            val stamp = (palette.mood.ordinal * 3 + kind) * 512 + q(dir[0]) * 64 + q(dir[1]) * 8 + q(dir[2])
            return StoneSky(
                WorldLight.moodScale(palette).copyOf(), WorldLight.rimTint(palette).copyOf(), dir,
                WorldLight.isNight(palette), WorldLight.isDusk(palette), palette.water != null, stamp,
            )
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
    /** Eight corners, gathered so a few faces are wide and the rest are the chips between them. */
    private const val SHELVES = 8
    private val JAG = floatArrayOf(1.05f, 0.78f, 1.12f, 0.70f, 0.98f, 0.82f, 1.16f, 0.74f)
    private val ONE = floatArrayOf(1f, 1f, 1f)

    private class Build {
        val points = ArrayList<Float>()
        val colors = ArrayList<Float>()
        val faces = ArrayList<Int>()
        val count get() = points.size / 3
        fun point(x: Float, y: Float, z: Float, c: FloatArray, shade: FloatArray = ONE, alpha: Float = 1f): Int {
            points.add(x); points.add(y); points.add(z)
            for (i in 0..2) colors.add(Painter.linear((c[i] * shade[i]).coerceIn(0f, 1f)))
            colors.add(alpha)
            return count - 1
        }
        fun face(a: Int, b: Int, c: Int) { faces.add(a); faces.add(b); faces.add(c) }
        fun mesh() = StoneMesh(points.toFloatArray(), colors.toFloatArray(), faces.toIntArray())
    }

    private fun mix(a: FloatArray, b: FloatArray, k: Float) = FloatArray(3) { Painter.mix(a[it], b[it], k.coerceIn(0f, 1f)) }

    /** A ring of [sides] points, [rows] of them from the foot up; the last row closes at the middle. */
    private fun Build.turned(sides: Int, rows: List<Pair<Float, Float>>, at: (Float, Float, Float) -> P3, colour: (P3, P3, Int) -> Pair<FloatArray, FloatArray>) {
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

    /**
     * A small piece of cliff: a few shelves, three broken points under them, and a low moss cushion. [sky] is the world
     * it floats in. Nothing on it stands higher than the pot.
     */
    fun stone(land: StoneLand, sky: StoneSky = StoneSky.NOON): StoneMesh {
        val b = Build()
        val meadow = land == StoneLand.MEADOW
        val sand = land == StoneLand.SAND
        val rock = Painter.rgb(if (sand) 0xd2c2a2 else if (meadow) 0xc5d3de else 0x8eacb4)
        val deep = Painter.rgb(if (sand) 0x8a7056 else if (meadow) 0x6e7e8c else 0x3a5058)
        val edge = Painter.rgb(if (sand) 0xf0e4cc else if (meadow) 0xe6eef3 else 0xc5d4d8)
        val lichen = Painter.rgb(if (sand) 0xb09a58 else if (meadow) 0xb5a15a else 0x6d7c48)
        val mossDeep = Painter.rgb(if (sand) 0x6a5c38 else if (meadow) 0x3f5a35 else 0x2a4038)
        val mossMid = Painter.rgb(if (sand) 0x7a6840 else if (meadow) 0x527040 else 0x3a5040)
        val leaf = Painter.rgb(if (sand) 0x6e5c38 else if (meadow) 0x3e5c34 else 0x345448)
        val hair = Painter.rgb(if (sand) 0x5a4a30 else if (meadow) 0x2a3a28 else 0x243830)
        val wood = Painter.rgb(0x3c2e24)
        val needle = Painter.rgb(0x314832)
        val petal = Painter.rgb(0xd4c4ae)
        val heart = Painter.rgb(0xc4a090)

        fun contact(p: P3, shade: FloatArray): FloatArray {
            val near = listOf(StoneThings.POT, StoneThings.SEAL, StoneThings.SCROLL).any {
                hypot(p.x - it.x, p.z - it.z) < 0.07f && p.y > -0.04f
            }
            val under = p.y > -0.02f && hypot(p.x / HALF_WIDE_M, p.z / HALF_DEEP_M) < 0.55f
            if (!near && !under) return shade
            return FloatArray(3) {
                val cool = if (it == 0) 0.90f else if (it == 2) 1.06f else 0.96f
                (shade[it] * 0.68f * cool).coerceIn(0f, 1f)
            }
        }

        fun corner(p: P3, colour: FloatArray, shade: FloatArray) = b.point(p.x, p.y, p.z, colour, shade)

        fun tri(p: P3, q: P3, r: P3, colour: FloatArray, shade: FloatArray) {
            b.face(corner(p, colour, shade), corner(q, colour, shade), corner(r, colour, shade))
        }

        fun both(p: P3, q: P3, r: P3, colour: FloatArray, shade: FloatArray) {
            tri(p, q, r, colour, shade); tri(p, r, q, colour, shade)
        }

        // A rounded boulder: a broad belly, one overhanging course, a crack on the front, three short feet.
        val sides = 12
        val yAt = floatArrayOf(-0.18f, -0.09f, -0.012f, 0.02f)
        val girth = floatArrayOf(0.84f, 0.98f, 1.06f, 0.96f)
        val wobble = floatArrayOf(1.06f, 0.94f, 1.02f, 0.90f, 1.08f, 0.95f, 1.10f, 0.92f, 1.0f, 1.12f, 0.97f, 0.93f)
        val rings = listOf(
            listOf(
                P3(0.24f, 0.01f, 0.02f), P3(0.16f, 0.008f, -0.10f), P3(0.02f, 0.006f, -0.14f),
                P3(-0.15f, 0.008f, -0.12f), P3(-0.26f, 0.01f, 0.00f), P3(-0.18f, 0.012f, 0.11f),
                P3(0.02f, 0.014f, 0.15f), P3(0.18f, 0.01f, 0.12f),
            ),
        )
        fun place(i: Int, row: Int): P3 {
            val k = (i % sides + sides) % sides
            val a = TAU * k / sides
            var x = cos(a) * 0.26f * girth[row] * wobble[k]
            var z = -sin(a) * 0.155f * girth[row] * wobble[k]
            var y = yAt[row] + (Noise.value(k * 2.2f, row * 1.4f, 0.5f) - 0.5f) * 0.012f
            if (row == 1 || row == 2) {
                if (k == 0 || k == 1) x += 0.03f
                if (k == 8 || k == 9) z += 0.028f
                if (k == 4 || k == 5) x -= 0.022f
            }
            if (k == 10 || k == 11) {
                x *= 0.90f
                z *= 0.86f
            }
            if (row == 1 && z > 0.04f) y -= 0.012f
            if (row == 0 && k == 8) y = -0.285f
            if (row == 0 && k == 9) y = -0.33f
            if (row == 0 && k == 11) y = -0.305f
            return P3(x, y, z)
        }
        fun edgeNormal(i: Int): P3 {
            val a = place(i, 2)
            val c = place(i + 1, 2)
            val dx = c.x - a.x
            val dz = c.z - a.z
            val len = hypot(dx, dz).coerceAtLeast(1e-4f)
            return P3(-dz / len, 0.18f, dx / len).unit() ?: P3(0f, 0.2f, 0.8f)
        }
        fun pigment(p: P3, crack: Boolean, front: Boolean): FloatArray {
            if (crack) return mix(deep, rock, 0.18f)
            val g = Noise.value(p.x * 9f, p.y * 7f, p.z * 9f)
            var colour = mix(rock, deep, (-p.y / DEPTH_M).coerceIn(0f, 1f) * 0.4f + (0.5f - g) * 0.08f)
            if (p.y > -0.02f) colour = mix(colour, edge, 0.55f)
            if (front && p.y > -0.12f && g > 0.62f) colour = mix(colour, lichen, 0.55f)
            return colour
        }
        fun lit(n: P3, row: Int): P3 = when {
            row >= 3 -> P3(n.x * 0.4f, 0.88f, n.z * 0.35f).unit() ?: n
            row == 2 -> P3(n.x * 0.7f, 0.55f, n.z * 0.65f).unit() ?: n
            else -> n
        }
        val lip = ArrayList<P3>()
        val core = P3(0f, -0.08f, 0f)
        for (edge in 0 until sides) {
            val cols = if (edge == 0 || edge == 4 || edge == 8) 1 else 2
            val n = edgeNormal(edge)
            val front = n.z > 0.35f
            val pts = Array(yAt.size) { arrayOfNulls<P3>(cols + 1) }
            val ids = Array(yAt.size) { IntArray(cols + 1) }
            for (row in yAt.indices) for (col in 0..cols) {
                val a = place(edge, row)
                val c = place(edge + 1, row)
                val t = col.toFloat() / cols
                var p = P3(a.x + (c.x - a.x) * t, a.y + (c.y - a.y) * t, a.z + (c.z - a.z) * t)
                if (col != 0 && col != cols) p = p + n * (if (edge == 10) -0.02f else 0.01f)
                pts[row][col] = p
                val crack = edge == 10 || (edge == 9 && col == cols) || (edge == 11 && col == 0)
                val dark = if (crack) 0.52f else if (row == 1 && p.z > 0.04f) 0.8f else 1f
                val shade = sky.shade(lit(n, row)).let { s -> FloatArray(3) { (s[it] * dark).coerceIn(0f, 1f) } }
                ids[row][col] = b.point(p.x, p.y, p.z, pigment(p, crack, front), contact(p, shade))
            }
            val p0 = pts[0][0]!!
            val q0 = pts[0][1]!!
            val r0 = pts[1][1]!!
            val outward = (q0 - p0).cross(r0 - p0).dot((p0 + q0 + r0) * (1f / 3f) - core) >= 0f
            for (row in 0 until yAt.lastIndex) for (col in 0 until cols) {
                val a = ids[row][col]; val c1 = ids[row][col + 1]; val c2 = ids[row + 1][col + 1]; val d = ids[row + 1][col]
                if (outward) { b.face(a, c1, c2); b.face(a, c2, d) } else { b.face(a, c2, c1); b.face(a, d, c2) }
            }
            for (col in 0 until cols) lip.add(pts[yAt.lastIndex][col]!!)
        }
        val crown = P3(0.004f, 0.01f, -0.006f)
        val up = P3(0f, 1f, 0f)
        val inner = lip.map { p ->
            val g = Noise.value(p.x * 4f, 2.2f, p.z * 4f)
            P3(p.x * 0.42f, 0.004f + 0.01f * g, p.z * 0.42f)
        }
        for (i in lip.indices) {
            val j = (i + 1) % lip.size
            fun topColour(p: P3): FloatArray {
                val g = Noise.value(p.x * 6f, p.y * 5f, p.z * 6f)
                return if (g > 0.66f) mix(rock, lichen, 0.35f) else mix(rock, edge, 0.4f)
            }
            fun vert(p: P3) = b.point(p.x, p.y, p.z, topColour(p), contact(p, sky.shade(up)))
            val a = vert(lip[i]); val c1 = vert(lip[j]); val c2 = vert(inner[j]); val d = vert(inner[i])
            val mid = (lip[i] + lip[j] + inner[j]) * (1f / 3f)
            if ((lip[j] - lip[i]).cross(inner[j] - lip[i]).dot(mid - core) >= 0f) {
                b.face(a, c1, c2); b.face(a, c2, d)
            } else {
                b.face(a, c2, c1); b.face(a, d, c2)
            }
            val ia = vert(inner[i]); val ib = vert(inner[j]); val ic = vert(crown)
            val mid2 = (inner[i] + inner[j] + crown) * (1f / 3f)
            if ((inner[j] - inner[i]).cross(crown - inner[i]).dot(mid2 - core) >= 0f) b.face(ia, ib, ic) else b.face(ia, ic, ib)
        }
        fun flake(p: P3, w: Float, h: Float) {
            val n = P3(0.05f, 0.22f, 0.94f).unit() ?: P3(0f, 0f, 1f)
            val q = p + n * 0.006f
            val colour = mix(lichen, rock, 0.15f)
            val s = sky.shade(n)
            val a = b.point(q.x - w, q.y, q.z, colour, s)
            val c1 = b.point(q.x + w * 0.65f, q.y - h * 0.2f, q.z, colour, s)
            val c2 = b.point(q.x + w * 0.15f, q.y + h, q.z, mix(lichen, edge, 0.2f), s)
            val d = b.point(q.x - w * 0.35f, q.y + h * 0.55f, q.z, colour, s)
            val mid = (P3(q.x - w, q.y, q.z) + P3(q.x + w * 0.65f, q.y - h * 0.2f, q.z) + P3(q.x + w * 0.15f, q.y + h, q.z)) * (1f / 3f)
            if ((P3(w, 0f, 0f)).cross(P3(0f, h, 0f)).dot(mid - core) >= 0f) {
                b.face(a, c1, c2); b.face(a, c2, d)
            } else {
                b.face(a, c2, c1); b.face(a, d, c2)
            }
        }
        flake(P3(-0.05f, -0.03f, 0.19f), 0.042f, 0.03f)
        flake(P3(0.07f, -0.07f, 0.17f), 0.026f, 0.022f)
        flake(P3(-0.13f, -0.1f, 0.13f), 0.02f, 0.026f)

        class Pad(val p: P3, val pigment: FloatArray)
        val centre = Pad(
            P3(0.01f * Noise.value(1f, 2f, 3f), 0.016f + 0.008f * Noise.value(2f, 3f, 4f), -0.008f),
            mossMid,
        )
        val pads = List(2) { row ->
            List(SHELVES) { i ->
                val a = TAU * i / SHELVES + 0.17f * row
                val nse = Noise.value(cos(a) * 4f + row, 1.7f, sin(a) * 4f)
                val rad = if (row == 0) 0.42f + 0.16f * nse else 0.78f + 0.2f * nse
                val bare = nse < 0.38f && row == 1
                val high = if (bare) 0f else (0.004f + 0.018f * nse) * (if (row == 0) 1f else 0.55f)
                val p = P3(cos(a) * rad * JAG[i] * 0.86f * HALF_WIDE_M, high.coerceIn(0f, 0.026f), -sin(a) * rad * JAG[i] * 0.86f * HALF_DEEP_M)
                Pad(p, if (bare) mix(rock, edge, 0.3f) else mix(mossDeep, mossMid, nse))
            }
        }
        fun cap(u: Pad, v: Pad, w: Pad) {
            val n = (v.p - u.p).cross(w.p - u.p).unit() ?: P3(0f, 1f, 0f)
            val shade = contact((u.p + v.p + w.p) * (1f / 3f), sky.shade(n))
            b.face(corner(u.p, u.pigment, shade), corner(v.p, v.pigment, shade), corner(w.p, w.pigment, shade))
        }
        for (i in 0 until SHELVES) cap(centre, pads[0][i], pads[0][(i + 1) % SHELVES])
        for (i in 0 until SHELVES) {
            val j = (i + 1) % SHELVES
            cap(pads[0][i], pads[1][i], pads[1][j]); cap(pads[0][i], pads[1][j], pads[0][j])
        }

        fun frond(foot: P3, mid: P3, tip: P3, wide: Float) {
            val shade = sky.shade(P3(0.15f, 0.85f, 0.25f))
            fun side(from: P3, to: P3, w: Float): P3 {
                val d = to - from
                val s = P3(-d.z, 0f, d.x)
                val l = hypot(s.x, s.z).coerceAtLeast(1e-4f)
                return P3(s.x / l * w, 0f, s.z / l * w)
            }
            val s0 = side(foot, mid, wide)
            both(foot - s0, foot + s0, mid, leaf, shade)
            both(mid - side(mid, tip, wide * 0.35f), mid + side(mid, tip, wide * 0.35f), tip, mix(leaf, mossDeep, 0.35f), shade)
        }
        if (meadow) {
            frond(P3(0.07f, 0.01f, 0.03f), P3(0.11f, 0.04f, 0.06f), P3(0.14f, 0.072f, 0.08f), 0.012f)
            frond(P3(0.09f, 0.008f, -0.02f), P3(0.13f, 0.028f, 0.0f), P3(0.15f, 0.046f, 0.02f), 0.008f)
            frond(P3(0.05f, 0.01f, 0.07f), P3(0.08f, 0.05f, 0.10f), P3(0.10f, 0.088f, 0.12f), 0.014f)
            val up = sky.shade(P3(0f, 1f, 0.1f))
            for (i in 0 until 5) {
                val ang = TAU * Noise.value(i * 1.9f + 2f, 0.4f, 6f)
                val rad = 0.2f + 0.48f * Noise.value(4f, i * 2.3f, 1f)
                val at = P3(cos(ang) * rad * HALF_WIDE_M * 0.62f, 0.02f + 0.008f * Noise.value(i.toFloat(), 5f, 2f), -sin(ang) * rad * HALF_DEEP_M * 0.62f)
                val stem = at + P3(0f, 0.01f, 0f)
                for (k in 0 until 3) {
                    val a = ang + TAU * k / 3f
                    val tip = at + P3(cos(a) * 0.011f, 0.006f, -sin(a) * 0.011f)
                    both(at, stem, tip, if (k == 1) heart else petal, up)
                }
            }
            val trunk = sky.shade(P3(-0.3f, 0.4f, -0.4f))
            val root = P3(-0.07f, 0.01f, -0.04f)
            val bend = P3(-0.10f, 0.046f, -0.065f)
            val top = P3(-0.125f, 0.08f, -0.09f)
            both(root, root + P3(0.006f, 0f, 0.004f), bend, wood, trunk)
            both(bend, bend + P3(0.005f, 0f, -0.004f), top, wood, trunk)
            both(top, top + P3(-0.02f, 0.008f, -0.01f), top + P3(-0.01f, 0.012f, 0.012f), needle, sky.shade(P3(-0.2f, 0.7f, -0.4f)))
            both(top, top + P3(0.012f, 0.006f, -0.016f), top + P3(-0.008f, 0.01f, -0.008f), needle, sky.shade(P3(-0.4f, 0.6f, -0.2f)))
        } else {
            val foot = if (sand) P3(0.06f, 0.008f, 0.02f) else P3(-0.04f, 0.008f, 0.03f)
            frond(foot, foot + P3(0.03f, 0.025f, 0.02f), foot + P3(0.045f, 0.05f, 0.03f), 0.008f)
            frond(foot + P3(0.02f, 0f, -0.03f), foot + P3(0.04f, 0.02f, -0.02f), foot + P3(0.05f, 0.036f, -0.01f), 0.006f)
        }

        fun hang(index: Int, shift: Float, drop: Float) {
            val foot = rings[0][index]
            val a = TAU * index / SHELVES
            val out = P3(cos(a), 0f, -sin(a))
            val along = P3(-out.z, 0f, out.x) * shift
            val from = foot + along + P3(0f, -0.012f, 0f)
            val side = P3(-out.z, 0f, out.x) * 0.0035f
            val tip = from + out * 0.018f + P3(0f, -drop, 0f)
            both(from - side, from + side, tip, hair, sky.shade(P3(out.x, -0.35f, out.z)))
        }
        if (meadow) {
            hang(1, -0.012f, 0.055f); hang(1, 0.014f, 0.04f)
            hang(3, -0.016f, 0.07f); hang(3, 0f, 0.05f); hang(3, 0.015f, 0.078f)
            hang(7, -0.01f, 0.048f); hang(7, 0.013f, 0.062f)
        } else {
            hang(1, -0.01f, 0.035f); hang(3, 0.012f, 0.028f)
        }
        return b.mesh()
    }

    /** Two thin veils behind the pot, the seal and the scroll. They take the colour of the hour and die at the ends. */
    fun mist(sky: StoneSky = StoneSky.NOON): StoneMesh {
        val b = Build()
        val tint = Painter.rgb(if (sky.night) 0xc5d0dc else if (sky.dusk) 0xf0e4d8 else 0xf4f7fa)
        val white = FloatArray(3) { (tint[it] * sky.gain[it]).coerceIn(0f, 1f) }
        fun veil(y: Float, z: Float, x0: Float, x1: Float, bow: Float) {
            val steps = 6
            for (i in 0 until steps) {
                val t0 = i / steps.toFloat(); val t1 = (i + 1) / steps.toFloat()
                fun at(t: Float, high: Float): P3 {
                    val x = x0 + (x1 - x0) * t
                    val fade = 4f * t * (1f - t)
                    return P3(x, y + high + bow * 0.15f * fade, z + bow * fade)
                }
                val fade = 4f * ((t0 + t1) * 0.5f) * (1f - (t0 + t1) * 0.5f)
                val alpha = 0.34f * fade
                val a = b.point(at(t0, 0f).x, at(t0, 0f).y, at(t0, 0f).z, white, alpha = alpha * 0.25f)
                val c = b.point(at(t1, 0f).x, at(t1, 0f).y, at(t1, 0f).z, white, alpha = alpha * 0.25f)
                val d = b.point(at(t1, 0.016f).x, at(t1, 0.016f).y, at(t1, 0.016f).z, white, alpha = alpha)
                val e = b.point(at(t0, 0.016f).x, at(t0, 0.016f).y, at(t0, 0.016f).z, white, alpha = alpha)
                b.face(a, c, d); b.face(a, d, e)
            }
        }
        veil(-0.16f, -0.15f, -0.22f, 0.20f, 0.03f)
        veil(-0.26f, -0.09f, -0.10f, 0.18f, 0.018f)
        return b.mesh()
    }

    /** The celadon pot: a thin lip, lighter where the wall is thin, foot at the origin. */
    fun pot(sky: StoneSky = StoneSky.NOON): StoneMesh {
        val b = Build()
        val glaze = Painter.rgb(0x8fc4ab)
        val body = Painter.rgb(0x7eae98)
        val thin = Painter.rgb(0xa9cfc0)
        val inside = Painter.rgb(0x2a4a40)
        val light = if (sky.sea) Painter.refractSeaLight(sky.dir) else sky.dir
        val rows = listOf(
            0f to 0.001f, 0f to 0.028f, 0.010f to 0.039f, 0.048f to 0.043f, 0.080f to 0.034f, 0.100f to 0.030f,
            POT_HIGH_M to 0.037f, POT_HIGH_M to 0.034f, 0.050f to 0.031f, 0.014f to 0.026f, 0.014f to 0.001f,
        )
        b.turned(16, rows, at = { a, y, r -> P3(cos(a) * r, y, -sin(a) * r) }) { p, n, row ->
            val shade = sky.shade(n)
            if (row >= 8) return@turned inside to shade
            val nd = (n.x * light[0] + n.y * light[1] + n.z * light[2]).coerceIn(0f, 1f)
            var pigment = mix(body, glaze, (p.y / POT_HIGH_M).coerceIn(0f, 1f))
            if (row == 6 || row == 7) pigment = mix(pigment, thin, 0.72f)
            if (nd > 0.62f) pigment = mix(pigment, thin, ((nd - 0.62f) / 0.38f) * 0.32f)
            pigment to shade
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
internal enum class Next { RED_SEAL, BRUSH, JADE_SEAL, PAPER }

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
    val busy: Boolean = false,
)

internal fun nextThing(d: Doing): Next? = when {
    !d.ready || d.busy -> null
    d.inWorld -> when {
        d.brushUsed -> Next.JADE_SEAL
        d.brushHeld -> null
        d.worldSec < BRUSH_GLOWS_SEC -> Next.BRUSH
        else -> Next.JADE_SEAL
    }
    d.finished -> Next.PAPER
    d.strokes > 0 && !d.marked && d.restSec >= REST_SEC -> Next.RED_SEAL
    else -> null
}

internal const val REST_SEC = 2f
internal const val BRUSH_GLOWS_SEC = 40f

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
 * The jade seal is taken while the brush is out: the brush goes back first, then the seal can be crushed. True when it
 * was sent back now.
 */
internal fun brushBackFirst(sealTaken: Boolean, brush: BrushHold): Boolean {
    if (!sealTaken || !brush.held) return false
    brush.tapPot()
    return !brush.held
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
