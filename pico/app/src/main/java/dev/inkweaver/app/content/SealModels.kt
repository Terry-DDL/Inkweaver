package dev.inkweaver.app.content

import dev.inkweaver.app.paint.Noise
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** The three pairs of seals to choose from: a landscape in thin relief, beasts for knobs, a carved mountain. */
internal enum class SealSet { LITERATI, BEASTS, MOUNTAIN }

/** The pair that stands on the desk. */
internal val SEAL_SET = SealSet.BEASTS

/** Triangles in metres, base at the origin, front toward +z, faces counterclockwise from outside; v = 0 is the texture's bottom row. */
internal class SealMesh(val positions: FloatArray, val uvs: FloatArray, val indices: IntArray)

/** A seal: its surface and its one texture, [SealModels.TEXTURE_PX] square, sRGB ARGB with rows from the top and the light baked in. */
internal class SealModel(val mesh: SealMesh, val texture: IntArray)

/** A piece of a broken seal, in the seal's own metres; [centre] is what it turns about. */
internal class SealShard(val mesh: SealMesh, val centre: FloatArray)

private class V(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V) = V(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V) = V(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = V(x * k, y * k, z * k)
    fun dot(o: V) = x * o.x + y * o.y + z * o.z
    fun cross(o: V) = V(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(dot(this))
    fun unit() = this * (1f / max(length(), 1e-9f))
}

/** An sRGB colour, each 0 to 1. */
private class C(val r: Float, val g: Float, val b: Float) {
    constructor(hex: Int) : this((hex shr 16 and 255) / 255f, (hex shr 8 and 255) / 255f, (hex and 255) / 255f)
    fun mix(o: C, k: Float): C {
        val t = k.coerceIn(0f, 1f)
        return C(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t)
    }
    fun lit(shade: Float, add: Float) = C(r * shade + add, g * shade + add, b * shade + add * 0.92f)
    fun argb() = (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    private fun byte(v: Float) = (v * 255f).roundToInt().coerceIn(0, 255)
}

/** The colours of one stone, from its depth to its palest cloud. */
private class Mineral(val deep: C, val body: C, val warm: C, val cloud: C, val vein: C, val skin: C, val through: C, val jade: Boolean)

private enum class Finish { STONE, ROCK, RELIEF, SHELL, PINE, CLOUD, EYE, SILK, TASSEL }

/** One closed or open sheet of the surface: [at] maps u (around) and v (upward) to a point. */
private class Part(val nu: Int, val nv: Int, val finish: Finish, val at: (Float, Float) -> V)

/** What a pair's one seal is made of. */
private class Spec(
    val set: SealSet, val red: Boolean, val half: Float, val bodyHigh: Float, val square: Float, val mineral: Mineral,
    val signY: Float, val signSize: Float,
)

internal object SealModels {
    const val TEXTURE_PX = 512
    const val MAX_TRIANGLES = 6000
    const val SHARDS = 16
    private const val BODY_ROWS_PX = 300
    private const val TAU = (2 * PI).toFloat()

    fun seal(set: SealSet, kind: SealKind): SealModel {
        val spec = spec(set, kind)
        val parts = parts(spec)
        return SealModel(join(parts.indices.map { grid(parts[it], cell(it, parts.size)) }), bake(spec, parts))
    }

    private fun spec(set: SealSet, kind: SealKind): Spec {
        val red = kind == SealKind.FIRST
        val mineral = if (red) when (set) {
            SealSet.LITERATI -> Mineral(C(0x6e1a10), C(0xa8361c), C(0xd07428), C(0xeeb366), C(0x4f100c), C(0xe9a24c), C(0xffc070), false)
            SealSet.BEASTS -> Mineral(C(0x5c0d0e), C(0x9c1c18), C(0xc8281c), C(0xdca27c), C(0x35070a), C(0xd98a5a), C(0xff9a70), false)
            SealSet.MOUNTAIN -> Mineral(C(0x611c12), C(0x9a3a22), C(0xbd6230), C(0xe2ab72), C(0x45140e), C(0xdc9254), C(0xffb878), false)
        } else when (set) {
            SealSet.LITERATI -> Mineral(C(0x5f8c7c), C(0x93b9a6), C(0xb4cfb8), C(0xe4eee2), C(0x4a7565), C(0xd9e6d2), C(0xeafff0), true)
            SealSet.BEASTS -> Mineral(C(0x7ea58a), C(0xbdd3bd), C(0xd5e0c6), C(0xf4f5e8), C(0x5f8a68), C(0xeef0dc), C(0xfbfff0), true)
            SealSet.MOUNTAIN -> Mineral(C(0x2e6450), C(0x5f9878), C(0x8cb894), C(0xd5e8d4), C(0x1f4a3a), C(0xbdd8b8), C(0xd4ffd8), true)
        }
        return when (set) {
            SealSet.LITERATI -> Spec(set, red, if (red) 0.0284f else 0.025f, if (red) 0.094f else 0.109f, if (red) 7f else 3.4f, mineral, 0.028f, 0.037f)
            SealSet.BEASTS -> Spec(set, red, if (red) 0.029f else 0.0255f, if (red) 0.057f else 0.077f, if (red) 9f else 5f, mineral, if (red) 0.031f else 0.038f, 0.04f)
            SealSet.MOUNTAIN -> Spec(set, red, if (red) 0.03f else 0.025f, if (red) 0.052f else 0.062f, if (red) 6f else 3.2f, mineral, if (red) 0.026f else 0.031f, if (red) 0.038f else 0.036f)
        }
    }

    // The shapes.

    private fun parts(s: Spec): List<Part> {
        val out = arrayListOf(body(s))
        when (s.set) {
            SealSet.LITERATI -> Unit
            SealSet.BEASTS -> {
                val y = s.bodyHigh
                out += slab(y, s.half * 0.82f, 0.0045f)
                if (s.red) lion(out, y + 0.004f) else tortoise(out, y + 0.004f)
                cord(out, s, y + 0.004f)
            }
            SealSet.MOUNTAIN -> mountain(out, s)
        }
        return out
    }

    /** Height rows of the body as shares of its height and of its half width. */
    private fun profile(s: Spec): List<Pair<Float, Float>> = when (s.set) {
        // A natural head: the stone closes in unevenly.
        SealSet.LITERATI -> listOf(0f to 0f, 0f to 0.9f, 0.015f to 0.97f, 0.04f to 1f) +
            (1..24).map { 0.04f + it * 0.033f to 1f } +
            listOf(0.87f to 0.985f, 0.91f to 0.93f, 0.945f to 0.82f, 0.97f to 0.65f, 0.99f to 0.4f, 1f to 0f)
        SealSet.BEASTS -> listOf(
            0f to 0f, 0f to 0.93f, 0.025f to 0.99f, 0.05f to 1f, 0.3f to 1f, 0.55f to 1f, 0.8f to 1f,
            0.95f to 1f, 0.975f to 0.985f, 0.995f to 0.94f, 1f to 0.86f, 1f to 0f,
        )
        SealSet.MOUNTAIN -> listOf(
            0f to 0f, 0f to 0.92f, 0.025f to 0.99f, 0.06f to 1f, 0.35f to 0.99f, 0.65f to 0.99f, 0.92f to 1f,
            0.98f to 0.95f, 1f to 0.84f, 1.02f to 0.5f, 1.03f to 0f,
        )
    }

    private fun body(s: Spec): Part {
        val rows = profile(s)
        val relief = s.set == SealSet.LITERATI
        return Part(if (relief) 80 else 56, rows.size - 1, if (relief) Finish.RELIEF else Finish.STONE) { u, v ->
            val f = (v * (rows.size - 1)).coerceIn(0f, rows.size - 1f)
            val i = min(f.toInt(), rows.size - 2)
            val a = rows[i]
            val b = rows[i + 1]
            var y = (a.first + (b.first - a.first) * (f - i)) * s.bodyHigh
            val wide = a.second + (b.second - a.second) * (f - i)
            val angle = angleOf(u)
            val r = s.half * wide / (abs(cos(angle)).pow(s.square) + abs(sin(angle)).pow(s.square)).pow(1f / s.square)
            var out = r
            if (relief) {
                // The head is higher on one side, like a pebble from the river.
                val high = smoothstep(0.75f, 1f, y / s.bodyHigh)
                y += high * (Noise.value(cos(angle) * 1.7f + 3f, sin(angle) * 1.7f, if (s.red) 0f else 5f) - 0.6f) * 0.012f * wide
                out += scenery(s, angle, y).raise * min(1f, wide * 1.2f)
            }
            V(cos(angle) * out, y, sin(angle) * out)
        }
    }

    /** More of the texture's width goes to the front face, where the sign is: u from 0.3 to 0.7 is a quarter turn. */
    private fun angleOf(u: Float): Float {
        val front = TAU / 4
        return when {
            u < 0.3f -> front - TAU / 8 - (0.3f - u) / 0.6f * (TAU * 0.75f)
            u > 0.7f -> front + TAU / 8 + (u - 0.7f) / 0.6f * (TAU * 0.75f)
            else -> front - TAU / 8 + (u - 0.3f) / 0.4f * (TAU / 4)
        }
    }

    private class Scene(val raise: Float, val layer: Int, val edge: Float)

    /** The landscape going round a literati stone: far peaks, a near ridge with mist at its foot, pines, a moon. */
    private fun scenery(s: Spec, angle: Float, y: Float): Scene {
        // It climbs toward the front so the sign has a plain face below it.
        val front = smoothstep(0.35f, 0.95f, sin(angle))
        val base = 0.031f + front * 0.019f
        val turn = if (s.red) 0f else 1.3f
        val rock = (Noise.value(cos(angle) * 7f, sin(angle) * 7f, turn) - 0.5f) * 0.006f
        val far = base + 0.006f + peaks(angle + turn, FAR_PEAKS) + rock
        val near = base + 0.001f + peaks(angle - turn, NEAR_PEAKS) + rock * 0.6f
        val foot = base - 0.007f
        var layer = 0
        var raise = 0f
        var edge = 1f
        if (y < far && y > foot) { layer = 1; raise = 0.0006f; edge = far - y }
        if (y < near && y > foot) { layer = 2; raise = 0.0012f; edge = near - y }
        // Pines stand on the near ridge, the two that are seen best in front.
        for (at in floatArrayOf(0.72f, 2.5f, 4.1f, 5.6f)) {
            val across = atan2(sin(angle - at), cos(angle - at)) * s.half
            val up = y - (0.031f + smoothstep(0.35f, 0.95f, sin(at)) * 0.019f + peaks(at - turn, NEAR_PEAKS) * 0.5f)
            if (up < -0.004f || up > 0.031f) continue
            var inside = if (abs(across - up * 0.12f) < 0.001f && up < 0.025f) 0.001f else 0f
            for (tier in 0 until 3) {
                val h = up - (0.012f + tier * 0.0072f)
                val w = 0.0095f - tier * 0.0022f
                val d = 1f - ((across - up * 0.12f) / w).pow(2) - (h / 0.0027f).pow(2)
                if (d > 0f) inside = max(inside, d * 0.0027f)
            }
            if (inside > 0f) { layer = 3; raise = 0.0016f; edge = inside }
        }
        val moonAt = if (s.red) 1.15f else 1.95f
        val moon = hypot(atan2(sin(angle - moonAt), cos(angle - moonAt)) * s.half, y - s.bodyHigh * 0.8f)
        if (layer == 0 && moon < 0.0044f) { layer = 5; raise = 0.0007f; edge = 0.0044f - moon }
        return Scene(raise * smoothstep(0f, 0.0015f, edge), layer, edge)
    }

    /** Height of a range at [angle]: each peak of [range] is (where, how high, how wide in radians). */
    private fun peaks(angle: Float, range: FloatArray): Float {
        var high = 0f
        for (i in range.indices step 3) {
            val d = abs(atan2(sin(angle - range[i]), cos(angle - range[i]))) / range[i + 2]
            high = max(high, range[i + 1] / (1f + d * d * d.coerceAtLeast(0.35f) * 1.6f))
        }
        return high
    }

    private val FAR_PEAKS = floatArrayOf(0.35f, 0.022f, 0.36f, 2.15f, 0.028f, 0.3f, 3.35f, 0.019f, 0.45f, 4.75f, 0.031f, 0.34f, 5.7f, 0.015f, 0.3f)
    private val NEAR_PEAKS = floatArrayOf(1.05f, 0.009f, 0.34f, 1.75f, 0.013f, 0.26f, 2.9f, 0.012f, 0.4f, 4.2f, 0.01f, 0.5f, 5.95f, 0.017f, 0.35f)

    /** 1 on a ridge of a noise field, falling to 0 on both sides. */
    private fun fold(x: Float, y: Float): Float = 1f - abs(Noise.value(x, y, 0.5f) * 2f - 1f)

    private fun slab(y: Float, half: Float, high: Float) = Part(40, 4, Finish.STONE) { u, v ->
        val rows = floatArrayOf(1.04f, 0f, 1f, 0.7f, 0.93f, 1f, 0.6f, 1f, 0f, 1f)
        val f = v * 4f
        val i = min(f.toInt(), 3)
        val wide = rows[i * 2] + (rows[i * 2 + 2] - rows[i * 2]) * (f - i)
        val up = rows[i * 2 + 1] + (rows[i * 2 + 3] - rows[i * 2 + 1]) * (f - i)
        val a = u * TAU
        val r = half * wide / (abs(cos(a)).pow(6f) + abs(sin(a)).pow(6f)).pow(1f / 6f)
        V(cos(a) * r, y + up * high, sin(a) * r)
    }

    private fun ball(c: V, rx: Float, ry: Float, rz: Float, finish: Finish = Finish.STONE, nu: Int = 10, nv: Int = 7, pitch: Float = 0f) =
        Part(nu, nv, finish) { u, v ->
            val a = u * TAU
            val b = (v - 0.5f) * PI.toFloat()
            val y = sin(b) * ry
            val z = cos(b) * sin(a) * rz
            V(c.x + cos(b) * cos(a) * rx, c.y + y * cos(pitch) + z * sin(pitch), c.z + z * cos(pitch) - y * sin(pitch))
        }

    /** A round rod along a smooth path through [points]; its ends are closed. */
    private fun tube(points: List<V>, radius: Float, finish: Finish, nu: Int, nv: Int, taper: Float = 0f): Part {
        fun along(t: Float): V {
            val f = t.coerceIn(0f, 1f) * (points.size - 1)
            val i = min(f.toInt(), points.size - 2)
            val k = f - i
            val a = points[max(0, i - 1)]
            val b = points[i]
            val c = points[i + 1]
            val d = points[min(points.size - 1, i + 2)]
            return (b * 2f + (c - a) * k + (a * 2f - b * 5f + c * 4f - d) * (k * k) + (b * 3f - a - c * 3f + d) * (k * k * k)) * 0.5f
        }
        return Part(nu, nv, finish) { u, v ->
            val t = (along(v + 0.02f) - along(v - 0.02f)).unit()
            val side = t.cross(if (abs(t.z) < 0.9f) V(0f, 0f, 1f) else V(1f, 0f, 0f)).unit()
            val other = side.cross(t)
            val end = min(1f, min(v, 1f - v) * nv * 1.2f)
            val r = radius * (1f - taper * v) * sqrt(max(0f, end))
            val a = u * TAU
            along(v) + side * (cos(a) * r) + other * (sin(a) * r)
        }
    }

    /** A seated guardian lion on [y], its head toward the person. */
    private fun lion(out: MutableList<Part>, y: Float) {
        fun p(x: Float, up: Float, z: Float) = V(x, y + up, z)
        out += ball(p(0f, 0.011f, -0.008f), 0.0155f, 0.012f, 0.0145f, nu = 14, nv = 9)
        out += ball(p(0f, 0.017f, 0.005f), 0.0115f, 0.0155f, 0.0095f, nu = 14, nv = 9, pitch = 0.3f)
        out += ball(p(0f, 0.033f, 0.008f), 0.0125f, 0.0115f, 0.011f, nu = 14, nv = 10)
        // The mane in curls round the head.
        for (k in 0 until 11) {
            val a = -0.55f + k * (PI.toFloat() + 1.1f) / 10f
            out += ball(p(cos(a) * 0.0122f, 0.032f + sin(a) * 0.0112f, 0.0045f), 0.0045f, 0.0045f, 0.0045f, nu = 8, nv = 6)
        }
        out += ball(p(0f, 0.029f, 0.018f), 0.0075f, 0.0048f, 0.0052f)
        out += ball(p(0f, 0.0318f, 0.0228f), 0.0026f, 0.0019f, 0.002f, nu = 8, nv = 5)
        out += ball(p(0f, 0.0248f, 0.0165f), 0.0055f, 0.0022f, 0.0045f, nu = 8, nv = 5)
        for (side in floatArrayOf(-1f, 1f)) {
            out += ball(p(side * 0.0052f, 0.0372f, 0.0164f), 0.0042f, 0.0022f, 0.0028f, nu = 8, nv = 5)
            out += ball(p(side * 0.0047f, 0.0347f, 0.0182f), 0.0017f, 0.0017f, 0.0015f, Finish.EYE, 6, 4)
            out += ball(p(side * 0.0098f, 0.0435f, 0.006f), 0.0034f, 0.0045f, 0.0024f, nu = 8, nv = 5)
            out += tube(listOf(p(side * 0.0075f, 0.02f, 0.009f), p(side * 0.0085f, 0.01f, 0.0125f), p(side * 0.0085f, 0.002f, 0.0145f)), 0.0041f, Finish.STONE, 8, 6)
            out += ball(p(side * 0.0088f, 0.003f, 0.017f), 0.0052f, 0.0034f, 0.0062f, nu = 8, nv = 6)
            out += ball(p(side * 0.0135f, 0.007f, -0.006f), 0.0058f, 0.0078f, 0.0098f)
        }
        out += tube(listOf(p(0f, 0.004f, -0.02f), p(0.004f, 0.018f, -0.024f), p(0.001f, 0.028f, -0.018f), p(-0.003f, 0.025f, -0.014f)), 0.0034f, Finish.STONE, 8, 10, taper = 0.3f)
        out += ball(p(-0.004f, 0.024f, -0.0135f), 0.0048f, 0.0048f, 0.0048f, nu = 8, nv = 6)
    }

    /** A tortoise at rest on [y], its head raised toward the person. */
    private fun tortoise(out: MutableList<Part>, y: Float) {
        fun p(x: Float, up: Float, z: Float) = V(x, y + up, z)
        out += Part(32, 12, Finish.SHELL) { u, v ->
            val a = u * TAU
            // The lower rows are the rim, the rest the dome.
            val b = v * PI.toFloat() / 2
            val rim = if (v < 0.09f) 0.86f + v * 2.2f else 1.06f - 0.06f * smoothstep(0.09f, 0.25f, v)
            val r = cos(b) * rim
            V(cos(a) * r * 0.0188f, y + 0.0055f + sin(b) * 0.0185f, -0.003f + sin(a) * r * 0.022f)
        }
        out += ball(p(0f, 0.0062f, -0.003f), 0.018f, 0.0045f, 0.021f, nu = 16, nv = 6)
        out += tube(listOf(p(0f, 0.007f, 0.014f), p(0f, 0.012f, 0.022f), p(0f, 0.02f, 0.0245f)), 0.0055f, Finish.STONE, 10, 7)
        out += ball(p(0f, 0.022f, 0.0265f), 0.0068f, 0.006f, 0.0086f, nu = 12, nv = 9, pitch = -0.2f)
        for (side in floatArrayOf(-1f, 1f)) {
            out += ball(p(side * 0.0053f, 0.0245f, 0.0298f), 0.0016f, 0.0016f, 0.0016f, Finish.EYE, 6, 4)
            out += ball(p(side * 0.0165f, 0.0042f, 0.0125f), 0.0062f, 0.0042f, 0.0078f)
            out += ball(p(side * 0.0165f, 0.0042f, -0.0185f), 0.0062f, 0.0042f, 0.0072f)
        }
        out += tube(listOf(p(0f, 0.006f, -0.022f), p(0.004f, 0.004f, -0.027f), p(0.009f, 0.004f, -0.028f)), 0.0028f, Finish.STONE, 8, 5, taper = 0.7f)
    }

    /** A silk cord through the knob, falling over one side to a tassel. */
    private fun cord(out: MutableList<Part>, s: Spec, y: Float) {
        val h = s.half
        val z = if (s.red) -0.001f else 0.004f
        val knot = V(h + 0.0032f, y - 0.018f, z + 0.012f)
        out += tube(
            listOf(knot, V(h + 0.003f, y - 0.002f, z + 0.006f), V(h * 0.82f, y + 0.0035f, z), V(0f, y + 0.0045f, z - 0.001f), V(-h * 0.8f, y + 0.0035f, z - 0.003f), V(-h * 0.55f, y + 0.0015f, z - 0.012f)),
            0.0013f, Finish.SILK, 6, 24,
        )
        out += tube(listOf(knot, V(h + 0.0045f, y - 0.009f, z + 0.002f), V(h * 0.9f, y + 0.0025f, z - 0.004f), V(h * 0.5f, y + 0.004f, z - 0.004f)), 0.0013f, Finish.SILK, 6, 14)
        out += ball(knot, 0.0034f, 0.0038f, 0.0034f, Finish.SILK, 10, 7)
        out += Part(20, 6, Finish.TASSEL) { u, v ->
            // From the frayed foot up to the bound neck.
            val rows = floatArrayOf(0f, 0.0038f, 0.0036f, 0.003f, 0.0022f, 0.0032f, 0f)
            val f = v * 6f
            val i = min(f.toInt(), 5)
            val a = u * TAU
            val r = (rows[i] + (rows[i + 1] - rows[i]) * (f - i)) * (1f + 0.22f * sin(a * 10f) * (1f - v))
            V(knot.x + 0.0012f + cos(a) * r, knot.y - 0.029f + v * 0.027f, knot.z + sin(a) * r)
        }
    }

    /** The upper half: peaks of the same stone with pines on their shoulders and clouds at their feet. */
    private fun mountain(out: MutableList<Part>, s: Spec) {
        val y = s.bodyHigh
        val h = s.half
        val top = if (s.red) 0.044f else 0.048f
        fun peak(x: Float, z: Float, wide: Float, high: Float, seed: Float, nu: Int, nv: Int, leanX: Float) = Part(nu, nv, Finish.ROCK) { u, v ->
            val a = u * TAU
            // Buttresses run down from the top; ledges step across them.
            val ridge = Noise.value(cos(a) * 1.7f + seed, sin(a) * 1.7f, v * 2f)
            val ledge = Noise.value(cos(a) * 1.3f, v * 6f + seed, sin(a) * 1.3f)
            val r = wide * (1f - v).pow(0.58f) * (0.6f + 0.5f * ridge + 0.55f * ledge)
            V(x + leanX * v * v + cos(a) * r, y - 0.001f + v * high, z + sin(a) * r * 0.82f)
        }
        out += peak(-h * 0.08f, -h * 0.22f, h * 0.7f, top, if (s.red) 2f else 7f, 30, 16, h * 0.16f)
        out += peak(-h * 0.5f, h * 0.12f, h * 0.42f, top * 0.62f, 4f, 20, 10, -h * 0.05f)
        out += peak(h * 0.5f, h * 0.02f, h * 0.41f, top * 0.46f, 11f, 20, 9, h * 0.07f)
        out += peak(h * 0.16f, h * 0.5f, h * 0.36f, top * 0.2f, 13f, 14, 5, 0f)
        fun pine(x: Float, up: Float, z: Float, size: Float, lean: Float) {
            out += tube(listOf(V(x, y + up, z), V(x + lean * 0.35f, y + up + size * 0.5f, z), V(x + lean, y + up + size, z)), size * 0.07f, Finish.PINE, 5, 5, taper = 0.4f)
            for (tier in 0 until 3) {
                val k = 0.5f + tier * 0.25f
                val w = size * (0.55f - tier * 0.13f)
                out += ball(V(x + lean * k, y + up + size * k, z), w, size * 0.1f, w * 0.65f, Finish.PINE, 9, 5)
            }
        }
        pine(h * 0.55f, 0.008f, h * 0.45f, 0.019f, 0.004f)
        pine(-h * 0.62f, 0.003f, h * 0.55f, 0.014f, -0.003f)
        pine(h * 0.28f, top * 0.34f, h * 0.02f, 0.012f, 0.004f)
        fun cloud(x: Float, up: Float, z: Float, size: Float) {
            out += ball(V(x, y + up, z), size, size * 0.34f, size * 0.55f, Finish.CLOUD, 10, 6)
            out += ball(V(x - size * 0.7f, y + up - size * 0.08f, z), size * 0.55f, size * 0.25f, size * 0.4f, Finish.CLOUD, 8, 5)
            out += ball(V(x + size * 0.55f, y + up + size * 0.18f, z + size * 0.1f), size * 0.5f, size * 0.3f, size * 0.4f, Finish.CLOUD, 8, 5)
        }
        cloud(-h * 0.08f, 0.0055f, h * 0.62f, h * 0.46f)
        cloud(h * 0.5f, top * 0.34f, h * 0.12f, h * 0.3f)
        cloud(-h * 0.45f, top * 0.42f, -h * 0.25f, h * 0.24f)
    }

    // The mesh.

    /**
     * The texture cell of part [i] of [count]: the body's across the top, the others in a grid below as near square as
     * they go, with one cell more, number [count], for broken faces.
     */
    private fun cell(i: Int, count: Int): IntArray {
        if (i == 0) return intArrayOf(0, 0, TEXTURE_PX, BODY_ROWS_PX)
        val free = TEXTURE_PX - BODY_ROWS_PX
        val across = (1..count).maxBy { min(TEXTURE_PX / it, free / ((count + it - 1) / it)) }
        val w = TEXTURE_PX / across
        val h = free / ((count + across - 1) / across)
        return intArrayOf((i - 1) % across * w, BODY_ROWS_PX + (i - 1) / across * h, w, h)
    }

    private fun uvOf(cell: IntArray, u: Float, v: Float, into: MutableList<Float>) {
        into += (cell[0] + 1.5f + u * (cell[2] - 3)) / TEXTURE_PX
        into += 1f - (cell[1] + 1.5f + (1f - v) * (cell[3] - 3)) / TEXTURE_PX
    }

    private fun grid(part: Part, cell: IntArray): SealMesh {
        val positions = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val indices = ArrayList<Int>()
        val points = ArrayList<V>()
        for (j in 0..part.nv) for (i in 0..part.nu) {
            val u = i.toFloat() / part.nu
            val v = j.toFloat() / part.nv
            val p = part.at(u, v)
            points += p
            positions += p.x; positions += p.y; positions += p.z
            uvOf(cell, u, v, uvs)
        }
        fun add(a: Int, b: Int, c: Int) {
            if ((points[b] - points[a]).cross(points[c] - points[a]).length() > 1e-10f) { indices += a; indices += b; indices += c }
        }
        val row = part.nu + 1
        for (j in 0 until part.nv) for (i in 0 until part.nu) {
            val a = j * row + i
            add(a, a + row, a + row + 1)
            add(a, a + row + 1, a + 1)
        }
        return SealMesh(positions.toFloatArray(), uvs.toFloatArray(), indices.toIntArray())
    }

    private fun join(meshes: List<SealMesh>): SealMesh {
        val indices = ArrayList<Int>()
        var base = 0
        for (m in meshes) {
            m.indices.forEach { indices += it + base }
            base += m.positions.size / 3
        }
        fun all(of: (SealMesh) -> FloatArray): FloatArray {
            val out = FloatArray(meshes.sumOf { of(it).size })
            var at = 0
            for (m in meshes) { of(m).copyInto(out, at); at += of(m).size }
            return out
        }
        return SealMesh(all { it.positions }, all { it.uvs }, indices.toIntArray())
    }

    // The painting of the stone, with the light in it.

    private val KEY = V(-0.5f, 0.68f, 0.54f).unit()
    private val VIEW = V(0f, 0.42f, 0.91f).unit()
    private val KEY_HALF = (KEY + VIEW).unit()
    private val FILL_HALF = (V(0.85f, 0.25f, 0.35f).unit() + VIEW).unit()

    private fun bake(s: Spec, parts: List<Part>): IntArray {
        val out = IntArray(TEXTURE_PX * TEXTURE_PX)
        for ((index, part) in parts.withIndex()) {
            val cell = cell(index, parts.size)
            for (py in 0 until cell[3]) for (px in 0 until cell[2]) {
                val u = ((px - 1f) / (cell[2] - 3)).coerceIn(0f, 1f)
                val v = 1f - ((py - 1f) / (cell[3] - 3)).coerceIn(0f, 1f)
                out[(cell[1] + py) * TEXTURE_PX + cell[0] + px] = colour(s, part, u, v).argb()
            }
        }
        // The broken faces, fresh and lighter than the skin: from shaded at the cell's left to lit at its right.
        val inner = innerCell(parts.size)
        for (py in 0 until inner[3]) for (px in 0 until inner[2]) {
            val grain = Noise.value(px * 0.23f, py * 0.23f, 3f)
            val light = px / (inner[2] - 1f)
            out[(inner[1] + py) * TEXTURE_PX + inner[0] + px] =
                s.mineral.body.mix(s.mineral.cloud, 0.55f).lit(0.66f + 0.46f * light + 0.16f * (grain - 0.5f), 0f).argb()
        }
        return out
    }

    private fun innerCell(count: Int) = cell(count, count)

    private fun colour(s: Spec, part: Part, u: Float, v: Float): C {
        val e = 0.004f
        // At a pole the surface has no width, so the normal is taken a little inside.
        val vn = v.coerceIn(0.012f, 0.988f)
        val p = part.at(u, v)
        var n = (part.at(u, min(1f, vn + e)) - part.at(u, max(0f, vn - e))).cross(part.at(u + e, vn) - part.at(u - e, vn))
        if (n.length() < 1e-12f) n = V(p.x, 0f, p.z)
        n = n.unit()
        var shine = 1f
        val m = s.mineral
        var c = stone(s, p)
        var glow = 0f
        when (part.finish) {
            Finish.STONE -> Unit
            Finish.ROCK -> {
                // Cut strokes as on a painted cliff: dark gullies, pale ledges, mist round the foot.
                val gully = fold(atan2(p.z, p.x) * 5f, p.y * 90f)
                val ledge = fold(p.y * 420f + Noise.value(p.x * 200f, p.z * 200f, 0f) * 2f, p.x * 60f)
                c = c.mix(m.vein, smoothstep(0.82f, 0.98f, gully) * 0.55f)
                c = c.mix(m.skin, smoothstep(0.8f, 0.97f, ledge) * 0.5f + max(0f, n.y - 0.45f))
                c = c.mix(m.cloud, smoothstep(0.012f, 0f, p.y - s.bodyHigh) * 0.55f)
            }
            Finish.RELIEF -> {
                val angle = atan2(p.z, p.x)
                val here = scenery(s, angle, p.y)
                if (here.layer != 0) {
                    // The stone's pale skin is left standing for the far peaks and the moon, dark stone for what is near.
                    val mist = smoothstep(0.006f, 0f, p.y - (0.024f + smoothstep(0.35f, 0.95f, sin(angle)) * 0.019f))
                    val tone = when (here.layer) {
                        1 -> c.mix(m.skin, 0.6f).mix(m.cloud, mist)
                        2 -> c.mix(m.deep, 0.62f).mix(m.cloud, mist)
                        3 -> c.mix(m.vein, 0.8f)
                        else -> m.cloud.mix(C(1f, 0.97f, 0.88f), 0.65f)
                    }
                    // The carved rim catches the light above and throws a shadow below.
                    val above = scenery(s, angle, p.y + 0.0007f)
                    val below = scenery(s, angle, p.y - 0.0007f)
                    c = tone
                    if (above.layer < here.layer) c = c.mix(C(1f, 0.93f, 0.8f), 0.55f)
                    if (below.layer < here.layer) c = c.mix(m.vein, 0.45f)
                }
            }
            Finish.SHELL -> {
                // Six-sided plates cut into the shell.
                val gx = p.x / 0.0105f
                val gz = (p.z + 0.003f) / 0.0095f
                val line = plates(gx, gz)
                c = c.mix(m.deep, 0.35f).mix(m.cloud, smoothstep(0.1f, 0.7f, line) * 0.4f)
                if (line < 0.09f && p.y > s.bodyHigh + 0.0115f) c = c.mix(m.vein, 0.8f)
                if (abs(p.y - s.bodyHigh - 0.0115f) < 0.0006f) c = c.mix(m.vein, 0.7f)
            }
            Finish.PINE -> c = c.mix(if (m.jade) C(0x173f30) else C(0x4a1a10), 0.68f + 0.2f * Noise.value(p.x * 900f, p.y * 900f, p.z * 900f))
            Finish.CLOUD -> { c = c.mix(m.cloud.mix(C(1f, 0.98f, 0.92f), 0.35f), 0.78f); glow = 0.12f }
            Finish.EYE -> c = if (m.jade) C(0x123526) else C(0x200604)
            Finish.SILK, Finish.TASSEL -> {
                val silk = if (s.red) C(0x1f5a63) else C(0xb3281c)
                val thread = 0.82f + 0.3f * Noise.value(u * 40f, v * (if (part.finish == Finish.SILK) 70f else 3f), 0f)
                c = silk.lit(thread, if (part.finish == Finish.TASSEL && v > 0.7f && v < 0.8f) 0.3f else 0f)
                shine = 0.35f
            }
        }
        val carvedStone = part.finish != Finish.SILK && part.finish != Finish.TASSEL
        val facing = max(0f, n.dot(VIEW))
        val rim = (1f - facing).pow(2)
        if (carvedStone) {
            // Light comes through the thin edges and thin parts, strongly in jade.
            val corner = if (part.finish == Finish.STONE || part.finish == Finish.RELIEF) {
                abs(sin(2f * atan2(p.z, p.x))).pow(8) * smoothstep(0.9f, 1f, hypot(p.x, p.z) / s.half)
            } else {
                0f
            }
            val thin = max(rim, corner * 0.8f)
            c = c.mix(m.through, thin * if (m.jade) 0.55f else 0.22f)
        }
        var shade = 0.6f + 0.5f * max(0f, n.dot(KEY)) + 0.08f * n.y + (if (m.jade && carvedStone) 0.08f else 0f) + glow
        // Where it stands on the desk, and under the knob, less light arrives.
        shade *= 0.72f + 0.28f * smoothstep(0f, 0.012f, p.y)
        if (p.y > s.bodyHigh && part.finish == Finish.STONE && s.set != SealSet.LITERATI) shade *= 0.8f + 0.2f * smoothstep(0f, 0.012f, p.y - s.bodyHigh)
        var add = (0.62f * max(0f, n.dot(KEY_HALF)).pow(48) + 0.22f * max(0f, n.dot(FILL_HALF)).pow(20)) * shine
        if (abs(n.z) > 0.7f && part.finish == Finish.STONE && p.y < s.bodyHigh) {
            // A window lies across the polished face.
            val stripe = (p.x + (p.y - s.bodyHigh * 0.6f) * 0.45f) / s.half
            add += 0.1f * smoothstep(0.3f, 0.05f, abs(stripe + 0.62f)) + 0.05f * smoothstep(0.12f, 0.02f, abs(stripe + 0.2f))
        }
        var shaded = c.lit(shade, add)
        if (part.finish == Finish.STONE || part.finish == Finish.RELIEF) shaded = withSign(s, p, n, shaded)
        return shaded
    }

    /** The distance to the nearest join of a honeycomb, in cells. */
    private fun plates(x: Float, z: Float): Float {
        var first = 9f
        var second = 9f
        val row = floor(z).toInt()
        for (j in row - 1..row + 2) {
            val off = if (j and 1 == 0) 0f else 0.5f
            val col = floor(x - off).toInt()
            for (i in col - 1..col + 2) {
                val d = hypot(x - i - off, z - j)
                if (d < first) { second = first; first = d } else if (d < second) second = d
            }
        }
        return (second - first) / 2f
    }

    /** The stone's own colour, the same wherever the surface is cut through it. */
    private fun stone(s: Spec, p: V): C {
        val m = s.mineral
        val k = if (s.red) 0f else 31f
        val x = p.x * 80f + k + s.set.ordinal * 7f
        val y = p.y * 80f
        val z = p.z * 80f
        fun cloudy(f: Float, o: Float) = (Noise.value(x * f + o, y * f, z * f) * 0.62f + Noise.value(x * f * 2.3f + o, y * f * 2.3f, z * f * 2.3f) * 0.26f + Noise.value(x * f * 6f + o, y * f * 6f, z * f * 6f) * 0.12f)
        var c = m.deep.mix(m.body, smoothstep(0.25f, 0.55f, cloudy(0.55f, 0f)))
        c = c.mix(m.warm, smoothstep(0.45f, 0.7f, cloudy(0.42f, 11f)))
        c = c.mix(m.cloud, smoothstep(0.56f, 0.78f, cloudy(0.7f, 23f)) * 0.8f)
        // Veins wander where a warped field crosses its middle.
        val warp = cloudy(1.4f, 5f) * 2.4f
        val vein = abs(Noise.value(x * 0.5f + warp, y * 0.9f + warp * 2f, z * 0.5f) - 0.5f)
        c = c.mix(m.vein, smoothstep(0.028f, 0f, vein) * 0.55f)
        val pale = abs(Noise.value(x * 0.7f - warp, y * 0.5f, z * 0.7f + 40f) - 0.5f)
        c = c.mix(m.cloud, smoothstep(0.018f, 0f, pale) * 0.6f)
        c = c.lit(0.95f + 0.1f * Noise.value(x * 14f, y * 14f, z * 14f), 0f)
        // A little cinnabar stays on the foot of the sealing stone.
        if (s.red) c = c.mix(C(0xd8341c), smoothstep(0.009f, 0.003f, p.y + (Noise.value(x * 4f, y * 4f, z * 4f) - 0.5f) * 0.011f))
        return c
    }

    /** The sign cut into the front face and filled with gold or dark green. */
    private fun withSign(s: Spec, p: V, n: V, under: C): C {
        if (n.z < 0.6f || p.z < s.half * 0.6f) return under
        val x = p.x / s.signSize + 0.5f
        val y = (s.signY - p.y) / s.signSize + 0.5f
        if (x < -0.05f || x > 1.05f || y < -0.05f || y > 1.05f) return under
        val glyph = SealScript.of(if (s.red) SealKind.FIRST else SealKind.SECOND)
        val wide = glyph.width
        val d = glyph.distance(x, y)
        var c = under
        if (d < wide + 0.018f) c = under.lit(0.62f, 0f)
        // The lower lip of the cut catches the light.
        if (d >= wide && glyph.distance(x, y - 0.022f) < wide) c = under.mix(C(1f, 0.95f, 0.82f), 0.6f)
        if (d < wide) {
            val grain = Noise.value(p.x * 1400f, p.y * 1400f, 0f)
            val gold = C(0xf2c45c).mix(C(0xfff0b4), smoothstep(0.45f, 0.95f, 1f - abs(x - y * 0.4f - 0.25f) * 2f))
            c = (if (s.red) gold else C(0x14432e)).lit(0.92f + 0.16f * grain, 0f)
            // The upper wall of the cut shades the filling.
            if (glyph.distance(x, y - 0.022f) >= wide) c = c.lit(0.62f, 0f)
        }
        return c
    }

    // The mark on paper.

    /** The print of a seal, [px] square, ARGB on nothing: cinnabar with uneven ink; 入 cut out of the red, 歸 standing in it. */
    fun mark(kind: SealKind, px: Int): IntArray {
        val glyph = SealScript.of(kind)
        val cut = kind == SealKind.FIRST
        return IntArray(px * px) { i ->
            val x = (i % px + 0.5f) / px
            val y = (i / px + 0.5f) / px
            val rough = (Noise.value(x * 38f, y * 38f, if (cut) 1f else 2f) - 0.5f) * 0.022f
            val edge = 0.5f - max(abs(x - 0.5f), abs(y - 0.5f)) - 0.02f + rough
            val d = glyph.distance((x - 0.5f) / 0.78f + 0.5f, (y - 0.5f) / 0.78f + 0.5f) * 0.78f - glyph.width * 0.78f + rough * 0.5f
            var inked = edge > 0f
            // Both have a thin border of the same width.
            if (cut) inked = inked && d > 0f && !(edge > 0.04f && edge < 0.062f)
            else inked = inked && (edge < 0.045f || d < 0f)
            // Where the stone's edge did not touch, the border breaks.
            if (inked && edge < 0.05f && Noise.value(x * 11f + 4f, y * 11f, if (cut) 7f else 9f) > 0.76f) inked = false
            if (!inked) return@IntArray 0
            val body = Noise.value(x * 9f, y * 9f, 5f)
            val speck = Noise.value(x * 61f + y * 34f, y * 61f - x * 34f, 8f)
            val alpha = (0.8f + 0.35f * body - smoothstep(0.66f, 0.9f, speck) * 0.6f).coerceIn(0.2f, 1f)
            val tone = C(0xb02415).mix(C(0xd9442a), Noise.value(x * 5f, y * 5f, 2f))
            (tone.argb() and 0xFFFFFF) or ((alpha * 255).toInt() shl 24)
        }
    }

    // The breaking of the second seal.

    /** Which shard each triangle of the body goes to, and the shards' seed points. */
    private class Break(val body: SealMesh, val owner: IntArray, val seeds: List<V>)

    private fun corner(m: SealMesh, i: Int) = V(m.positions[i * 3], m.positions[i * 3 + 1], m.positions[i * 3 + 2])

    private fun centre(m: SealMesh, t: Int) = (corner(m, m.indices[t * 3]) + corner(m, m.indices[t * 3 + 1]) + corner(m, m.indices[t * 3 + 2])) * (1f / 3f)

    /** A point pushed about, so that the breaks run ragged. */
    private fun ragged(p: V) = V(
        p.x + (Noise.value(p.x * 110f, p.y * 110f, p.z * 110f) - 0.5f) * 0.009f,
        p.y + (Noise.value(p.x * 110f + 9f, p.y * 110f, p.z * 110f) - 0.5f) * 0.012f,
        p.z + (Noise.value(p.x * 110f, p.y * 110f + 9f, p.z * 110f) - 0.5f) * 0.009f,
    )

    /** The body cut finely enough for a break to run through it. */
    private fun breakable(s: Spec, count: Int): SealMesh {
        val body = body(s)
        return grid(Part(96, 72, body.finish, body.at), cell(0, count))
    }

    private fun broken(body: SealMesh): Break {
        val at = (0 until body.indices.size / 3).map { ragged(centre(body, it)) }
        // Each new seed is the place farthest from those before it.
        val seeds = arrayListOf(at.maxBy { it.z * 3f + it.y })
        val nearest = FloatArray(at.size) { (at[it] - seeds[0]).length() }
        while (seeds.size < SHARDS) {
            val next = at[nearest.indices.maxBy { nearest[it] }]
            seeds += next
            for (i in at.indices) nearest[i] = min(nearest[i], (at[i] - next).length())
        }
        return Break(body, IntArray(at.size) { t -> seeds.indices.minBy { (at[t] - seeds[it]).length() } }, seeds)
    }

    /**
     * The second seal of [set] in [SHARDS] pieces that fit together: each is its part of the surface and the pale faces
     * running from its rim to the axis, which its neighbour shares. A small carved thing goes whole with the nearest.
     */
    fun shards(set: SealSet): List<SealShard> {
        val parts = parts(spec(set, SealKind.SECOND))
        val whole = parts.indices.map { grid(parts[it], cell(it, parts.size)) }
        val body = breakable(spec(set, SealKind.SECOND), parts.size)
        val br = broken(body)
        val inner = innerCell(parts.size)
        val near = across(body)
        val pieces = List(SHARDS) { shard ->
            val positions = ArrayList<Float>()
            val uvs = ArrayList<Float>()
            val indices = ArrayList<Int>()
            fun put(p: V, u: Float, v: Float): Int {
                positions += p.x; positions += p.y; positions += p.z
                uvs += u; uvs += v
                return positions.size / 3 - 1
            }
            fun fresh(a: V, b: V, c: V) {
                val across = (b - a).cross(c - a)
                if (across.length() <= 1e-10f) return
                val light = (0.15f + 0.85f * abs(across.unit().dot(KEY))).coerceIn(0f, 1f)
                for (p in listOf(a, b, c)) {
                    val uv = ArrayList<Float>(2).also { uvOf(inner, light, (p.y / 0.12f).coerceIn(0f, 1f), it) }
                    indices += put(p, uv[0], uv[1])
                }
            }
            for (t in br.owner.indices) {
                if (br.owner[t] != shard) continue
                for (k in 0 until 3) {
                    val i = body.indices[t * 3 + k]
                    indices += put(corner(body, i), body.uvs[i * 2], body.uvs[i * 2 + 1])
                }
                for (k in 0 until 3) {
                    val other = near[t * 3 + k]
                    if (other >= 0 && br.owner[other] == shard) continue
                    val a = corner(body, body.indices[t * 3 + k])
                    val b = corner(body, body.indices[t * 3 + (k + 1) % 3])
                    val a0 = V(0f, a.y, 0f)
                    val b0 = V(0f, b.y, 0f)
                    // Both neighbours must fold this face, which is seldom flat, along the same diagonal.
                    if (a.y < b.y || (a.y == b.y && (a.x < b.x || (a.x == b.x && a.z < b.z)))) {
                        fresh(b, a, b0)
                        fresh(a, a0, b0)
                    } else {
                        fresh(b, a, a0)
                        fresh(b, a0, b0)
                    }
                }
            }
            SealMesh(positions.toFloatArray(), uvs.toFloatArray(), indices.toIntArray())
        }
        val extras = whole.drop(1).groupBy { m ->
            var sum = V(0f, 0f, 0f)
            val n = m.positions.size / 3
            for (i in 0 until n) sum += corner(m, i)
            val mid = sum * (1f / n)
            br.seeds.indices.minBy { (mid - br.seeds[it]).length() }
        }
        return pieces.mapIndexed { i, piece ->
            val mesh = join(listOf(piece) + extras[i].orEmpty())
            var sum = V(0f, 0f, 0f)
            val n = mesh.positions.size / 3
            for (k in 0 until n) sum += corner(mesh, k)
            val mid = sum * (1f / max(1, n))
            SealShard(mesh, floatArrayOf(mid.x, mid.y, mid.z))
        }
    }

    private fun key(p: V) = Triple((p.x * 1e6f).roundToInt(), (p.y * 1e6f).roundToInt(), (p.z * 1e6f).roundToInt())

    /** For every side of every triangle the triangle on its other side, joined by place; -1 where there is none. */
    private fun across(m: SealMesh): IntArray {
        val sides = HashMap<Any, Int>()
        fun end(t: Int, k: Int) = key(corner(m, m.indices[t * 3 + k % 3]))
        val count = m.indices.size / 3
        for (t in 0 until count) for (k in 0 until 3) sides[end(t, k) to end(t, k + 1)] = t
        return IntArray(count * 3) { sides[end(it / 3, it % 3 + 1) to end(it / 3, it % 3)] ?: -1 }
    }

    /**
     * The lines of light where the second seal of [set] will part, grown to [k] of the way, 0 to 1, from the middle of
     * its face. Narrow strips just above the surface; uvs are unused.
     */
    fun cracks(set: SealSet, k: Float): SealMesh {
        val s = spec(set, SealKind.SECOND)
        val br = broken(breakable(s, 1))
        val body = br.body
        val near = across(body)
        val from = V(0f, s.bodyHigh * 0.55f, s.half)
        val lines = ArrayList<Pair<V, Pair<V, V>>>()
        for (t in br.owner.indices) for (i in 0 until 3) {
            val other = near[t * 3 + i]
            if (other <= t || br.owner[other] == br.owner[t]) continue
            val a = corner(body, body.indices[t * 3 + i])
            val b = corner(body, body.indices[t * 3 + (i + 1) % 3])
            val normal = (corner(body, body.indices[t * 3 + 1]) - corner(body, body.indices[t * 3]))
                .cross(corner(body, body.indices[t * 3 + 2]) - corner(body, body.indices[t * 3])).unit()
            lines += normal to (a to b)
        }
        val reach = lines.maxOf { (it.second.first - from).length() }
        val positions = ArrayList<Float>()
        val indices = ArrayList<Int>()
        for ((normal, ends) in lines) {
            val (a, b) = ends
            if (k <= 0f || (a - from).length() > reach * k.coerceAtMost(1f) + 1e-5f) continue
            val side = normal.cross(b - a).unit() * 0.00045f
            val lift = normal * 0.00035f
            val base = positions.size / 3
            for (p in listOf(a - side, b - side, b + side, a + side)) {
                val q = p + lift
                positions += q.x; positions += q.y; positions += q.z
            }
            for (i in intArrayOf(0, 1, 2, 0, 2, 3)) indices += base + i
        }
        return SealMesh(positions.toFloatArray(), FloatArray(positions.size / 3 * 2), indices.toIntArray())
    }
}

/** The two signs in seal script, drawn here as strokes of even width in a unit square with y down. */
internal class SealScript private constructor(val width: Float, strokes: List<FloatArray>) {
    private val field = FloatArray(N * N)

    init {
        val segments = ArrayList<FloatArray>()
        for (s in strokes) {
            val n = s.size / 2
            fun x(i: Int) = s[i.coerceIn(0, n - 1) * 2]
            fun y(i: Int) = s[i.coerceIn(0, n - 1) * 2 + 1]
            fun spline(a: Float, b: Float, c: Float, d: Float, t: Float) =
                0.5f * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t * t * t)
            for (i in 0 until n - 1) {
                var px = x(i)
                var py = y(i)
                for (step in 1..6) {
                    val t = step / 6f
                    val qx = spline(x(i - 1), x(i), x(i + 1), x(i + 2), t)
                    val qy = spline(y(i - 1), y(i), y(i + 1), y(i + 2), t)
                    segments += floatArrayOf(px, py, qx, qy)
                    px = qx; py = qy
                }
            }
        }
        for (j in 0 until N) for (i in 0 until N) {
            val x = i / (N - 1f) * SPAN - MARGIN
            val y = j / (N - 1f) * SPAN - MARGIN
            var best = 9f
            for (g in segments) {
                val dx = g[2] - g[0]
                val dy = g[3] - g[1]
                val t = (((x - g[0]) * dx + (y - g[1]) * dy) / max(dx * dx + dy * dy, 1e-9f)).coerceIn(0f, 1f)
                best = min(best, hypot(x - g[0] - t * dx, y - g[1] - t * dy))
            }
            field[j * N + i] = best
        }
    }

    /** How far [x], [y] is from the middle of the nearest stroke. */
    fun distance(x: Float, y: Float): Float {
        val fx = ((x + MARGIN) / SPAN * (N - 1)).coerceIn(0f, N - 1.001f)
        val fy = ((y + MARGIN) / SPAN * (N - 1)).coerceIn(0f, N - 1.001f)
        val i = fx.toInt()
        val j = fy.toInt()
        val a = field[j * N + i] + (field[j * N + i + 1] - field[j * N + i]) * (fx - i)
        val b = field[(j + 1) * N + i] + (field[(j + 1) * N + i + 1] - field[(j + 1) * N + i]) * (fx - i)
        return a + (b - a) * (fy - j)
    }

    companion object {
        private const val N = 160
        private const val MARGIN = 0.1f
        private const val SPAN = 1.2f

        private fun f(vararg v: Float) = v

        /** 入: a stem that parts into two bowed legs. */
        private val ENTER by lazy {
            SealScript(
                0.05f,
                listOf(
                    f(0.5f, 0.08f, 0.5f, 0.3f),
                    f(0.5f, 0.3f, 0.42f, 0.47f, 0.28f, 0.6f, 0.2f, 0.74f, 0.18f, 0.92f),
                    f(0.5f, 0.3f, 0.58f, 0.47f, 0.72f, 0.6f, 0.8f, 0.74f, 0.82f, 0.92f),
                ),
            )
        }

        /** 歸: at the left the mound over the foot, at the right the hand, the cover and the cloth of the broom. */
        private val RETURN by lazy {
            SealScript(
                0.027f,
                listOf(
                    f(0.27f, 0.03f, 0.22f, 0.1f),
                    f(0.12f, 0.11f, 0.12f, 0.48f),
                    f(0.12f, 0.12f, 0.28f, 0.12f, 0.37f, 0.17f, 0.36f, 0.26f, 0.26f, 0.29f, 0.12f, 0.29f),
                    f(0.12f, 0.31f, 0.28f, 0.31f, 0.37f, 0.36f, 0.36f, 0.45f, 0.26f, 0.48f, 0.12f, 0.48f),
                    f(0.25f, 0.56f, 0.25f, 0.93f),
                    f(0.25f, 0.73f, 0.39f, 0.73f),
                    f(0.1f, 0.63f, 0.1f, 0.78f, 0.13f, 0.93f),
                    f(0.05f, 0.94f, 0.45f, 0.94f),
                    f(0.57f, 0.07f, 0.84f, 0.07f),
                    f(0.57f, 0.18f, 0.94f, 0.18f),
                    f(0.57f, 0.29f, 0.84f, 0.29f),
                    f(0.84f, 0.07f, 0.84f, 0.29f),
                    f(0.53f, 0.52f, 0.55f, 0.42f, 0.73f, 0.38f, 0.91f, 0.42f, 0.93f, 0.52f),
                    f(0.59f, 0.93f, 0.6f, 0.66f, 0.73f, 0.57f, 0.86f, 0.66f, 0.87f, 0.93f),
                    f(0.73f, 0.39f, 0.73f, 0.97f),
                ),
            )
        }

        fun of(kind: SealKind) = if (kind == SealKind.FIRST) ENTER else RETURN
    }
}
