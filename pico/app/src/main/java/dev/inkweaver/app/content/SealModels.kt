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

private enum class Finish { STONE, ROCK, PINE, CLOUD, EYE, SILK, TASSEL }

/** One closed or open sheet of the surface: [at] maps u (around) and v (upward) to a point. */
private class Part(val nu: Int, val nv: Int, val finish: Finish, val at: (Float, Float) -> V)

/** What one seal is made of. */
private class Spec(
    val red: Boolean, val half: Float, val bodyHigh: Float, val square: Float, val mineral: Mineral,
    val signY: Float, val signSize: Float,
)

/** A summit of the carved mountain: where it stands and how far it reaches, in half widths, how high as a share of the highest. */
private class Summit(val x: Float, val z: Float, val reach: Float, val high: Float, val folds: Int)

/** The pair on the desk: the red seal that enters carries a lion, the jade one that returns a mountain. */
internal object SealModels {
    const val TEXTURE_PX = 512
    const val MAX_TRIANGLES = 6000
    const val SHARDS = 16
    /** How high both seals stand. */
    const val HIGH_M = 0.109f
    /** The body's cell at the top of the texture, and the mountain's under it. */
    private const val BODY_ROWS_PX = 232
    private const val ROCK_ROWS_PX = 184
    private const val TAU = (2 * PI).toFloat()

    /** The surface alone, quickly made; [texture] is what takes time. */
    fun mesh(kind: SealKind): SealMesh {
        val parts = parts(spec(kind))
        return join(parts.indices.map { grid(parts[it], cell(it, parts)) })
    }

    /** The painting of the seal of [kind] with the light in it: slow, so never on the main thread. */
    fun texture(kind: SealKind): IntArray {
        val s = spec(kind)
        return bake(s, parts(s))
    }

    fun seal(kind: SealKind) = SealModel(mesh(kind), texture(kind))

    /** A colour of the stone, to stand in until its painting is there. */
    fun plain(kind: SealKind): Int = spec(kind).mineral.body.argb()

    private fun spec(kind: SealKind) = if (kind == SealKind.FIRST) {
        Spec(true, 0.029f, 0.057f, 9f, Mineral(C(0x5c0d0e), C(0x9c1c18), C(0xc8281c), C(0xdca27c), C(0x35070a), C(0xd98a5a), C(0xff9a70), false), 0.031f, 0.04f)
    } else {
        Spec(false, 0.025f, 0.062f, 3.2f, Mineral(C(0x2e6450), C(0x5f9878), C(0x8cb894), C(0xd5e8d4), C(0x1f4a3a), C(0xbdd8b8), C(0xd4ffd8), true), 0.031f, 0.037f)
    }

    // The shapes.

    private fun parts(s: Spec): List<Part> {
        val out = arrayListOf(body(s))
        if (s.red) {
            val y = s.bodyHigh
            out += slab(y, s.half * 0.82f, 0.0045f)
            lion(out, y + 0.004f)
            knobCord(out, s, y + 0.004f)
        } else {
            mountain(out, s)
            neckCord(out, s)
        }
        return out
    }

    /** Height rows of the body as shares of its height and of its half width. */
    private fun profile(s: Spec): List<Pair<Float, Float>> = if (s.red) {
        listOf(
            0f to 0f, 0f to 0.93f, 0.025f to 0.99f, 0.05f to 1f, 0.3f to 1f, 0.55f to 1f, 0.8f to 1f,
            0.95f to 1f, 0.975f to 0.985f, 0.995f to 0.94f, 1f to 0.86f, 1f to 0f,
        )
    } else {
        // The top closes inside the mountain's foot, which covers it.
        listOf(
            0f to 0f, 0f to 0.92f, 0.025f to 0.99f, 0.06f to 1f, 0.35f to 0.99f, 0.65f to 0.99f, 0.92f to 1f,
            0.98f to 0.95f, 1f to 0.86f, 1f to 0f,
        )
    }

    private fun body(s: Spec): Part {
        val rows = profile(s)
        return Part(56, rows.size - 1, Finish.STONE) { u, v ->
            val f = (v * (rows.size - 1)).coerceIn(0f, rows.size - 1f)
            val i = min(f.toInt(), rows.size - 2)
            val a = rows[i]
            val b = rows[i + 1]
            val y = (a.first + (b.first - a.first) * (f - i)) * s.bodyHigh
            val wide = a.second + (b.second - a.second) * (f - i)
            val angle = angleOf(u)
            val r = rim(s, angle) * wide
            V(cos(angle) * r, y, sin(angle) * r)
        }
    }

    /** How far the body's side is from its axis at [angle]. */
    private fun rim(s: Spec, angle: Float) = s.half / (abs(cos(angle)).pow(s.square) + abs(sin(angle)).pow(s.square)).pow(1f / s.square)

    /** More of the texture's width goes to the front face, where the sign is: u from 0.3 to 0.7 is a quarter turn. */
    private fun angleOf(u: Float): Float {
        val front = TAU / 4
        return when {
            u < 0.3f -> front - TAU / 8 - (0.3f - u) / 0.6f * (TAU * 0.75f)
            u > 0.7f -> front + TAU / 8 + (u - 0.7f) / 0.6f * (TAU * 0.75f)
            else -> front - TAU / 8 + (u - 0.3f) / 0.4f * (TAU / 4)
        }
    }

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
            // The eye is cut from the same stone: a low swelling under a heavy lid, with a small drilled pupil.
            out += ball(p(side * 0.0047f, 0.0347f, 0.0168f), 0.0026f, 0.0019f, 0.002f, nu = 8, nv = 5)
            out += tube(listOf(p(side * 0.0022f, 0.0352f, 0.0186f), p(side * 0.0048f, 0.0367f, 0.0189f), p(side * 0.0076f, 0.0354f, 0.0176f)), 0.00075f, Finish.STONE, 5, 6)
            out += ball(p(side * 0.0046f, 0.0346f, 0.01868f), 0.00065f, 0.00065f, 0.0004f, Finish.EYE, 6, 4)
            out += ball(p(side * 0.0098f, 0.0435f, 0.006f), 0.0034f, 0.0045f, 0.0024f, nu = 8, nv = 5)
            out += tube(listOf(p(side * 0.0075f, 0.02f, 0.009f), p(side * 0.0085f, 0.01f, 0.0125f), p(side * 0.0085f, 0.002f, 0.0145f)), 0.0041f, Finish.STONE, 8, 6)
            out += ball(p(side * 0.0088f, 0.003f, 0.017f), 0.0052f, 0.0034f, 0.0062f, nu = 8, nv = 6)
            out += ball(p(side * 0.0135f, 0.007f, -0.006f), 0.0058f, 0.0078f, 0.0098f)
        }
        out += tube(listOf(p(0f, 0.004f, -0.02f), p(0.004f, 0.018f, -0.024f), p(0.001f, 0.028f, -0.018f), p(-0.003f, 0.025f, -0.014f)), 0.0034f, Finish.STONE, 8, 10, taper = 0.3f)
        out += ball(p(-0.004f, 0.024f, -0.0135f), 0.0048f, 0.0048f, 0.0048f, nu = 8, nv = 6)
    }

    /** A silk cord through the knob, falling over one side to a tassel. */
    private fun knobCord(out: MutableList<Part>, s: Spec, y: Float) {
        val h = s.half
        val z = -0.001f
        val knot = V(h + 0.0032f, y - 0.018f, z + 0.012f)
        out += tube(
            listOf(knot, V(h + 0.003f, y - 0.002f, z + 0.006f), V(h * 0.82f, y + 0.0035f, z), V(0f, y + 0.0045f, z - 0.001f), V(-h * 0.8f, y + 0.0035f, z - 0.003f), V(-h * 0.55f, y + 0.0015f, z - 0.012f)),
            0.0013f, Finish.SILK, 6, 24,
        )
        out += tube(listOf(knot, V(h + 0.0045f, y - 0.009f, z + 0.002f), V(h * 0.9f, y + 0.0025f, z - 0.004f), V(h * 0.5f, y + 0.004f, z - 0.004f)), 0.0013f, Finish.SILK, 6, 14)
        knot(out, knot)
    }

    /** A thin cord lying round the neck under the mountain, knotted at the front corner. */
    private fun neckCord(out: MutableList<Part>, s: Spec) {
        val y = s.bodyHigh * 0.9f
        val at = TAU * 0.13f
        val thick = 0.0009f
        out += Part(5, 48, Finish.SILK) { u, v ->
            val angle = at + v * TAU
            val r = rim(s, angle) + thick * 0.6f + cos(u * TAU) * thick
            V(cos(angle) * r, y - sin(u * TAU) * thick, sin(angle) * r)
        }
        val r = rim(s, at) + 0.0022f
        knot(out, V(cos(at) * r, y, sin(at) * r))
    }

    /** The knot and the tassel hanging from it. */
    private fun knot(out: MutableList<Part>, at: V) {
        out += ball(at, 0.003f, 0.0034f, 0.003f, Finish.SILK, 10, 7)
        out += Part(20, 6, Finish.TASSEL) { u, v ->
            // From the frayed foot up to the bound neck.
            val rows = floatArrayOf(0f, 0.0038f, 0.0036f, 0.003f, 0.0022f, 0.0032f, 0f)
            val f = v * 6f
            val i = min(f.toInt(), 5)
            val a = u * TAU
            val r = (rows[i] + (rows[i + 1] - rows[i]) * (f - i)) * (1f + 0.22f * sin(a * 10f) * (1f - v))
            V(at.x + 0.0012f + cos(a) * r, at.y - 0.029f + v * 0.027f, at.z + sin(a) * r)
        }
    }

    // The mountain.

    private val SUMMITS = listOf(
        Summit(-0.08f, -0.2f, 0.74f, 1f, 7), Summit(-0.56f, 0.14f, 0.36f, 0.68f, 5),
        Summit(0.52f, 0.04f, 0.38f, 0.55f, 6), Summit(0.12f, 0.42f, 0.34f, 0.26f, 5),
    )

    /** How high the carved rock stands over the body at [x], [z]: summits with folds running down from them. */
    private fun rock(s: Spec, x: Float, z: Float): Float {
        val top = HIGH_M - s.bodyHigh
        var sum = 0f
        for (m in SUMMITS) {
            val dx = x / s.half - m.x
            val dz = z / s.half - m.z
            val d = hypot(dx, dz)
            val around = atan2(dz, dx)
            // The folds wander as they descend and die out at the very summit.
            val wander = (Noise.value(x * 160f, z * 160f, m.folds.toFloat()) - 0.5f) * 3f
            val ridge = abs(sin((around * m.folds + wander) * 0.5f))
            val far = d / m.reach * (1f + 0.42f * (ridge - 0.5f) * smoothstep(0f, 0.25f, d))
            if (far >= 1f) continue
            val h = m.high * (1f - far.pow(1.05f)).pow(1.05f)
            sum += h.pow(5)
        }
        return top * sum.pow(0.2f)
    }

    /** One skin of rock from the rim of the body to the highest summit, with pines and clouds cut from the same stone. */
    private fun mountain(out: MutableList<Part>, s: Spec) {
        val y = s.bodyHigh
        val h = s.half
        out += Part(60, 24, Finish.ROCK) { u, v ->
            val angle = u * TAU
            val r = rim(s, angle) * 0.88f
            // The rings close on the highest summit, so that it is a corner of the mesh and stands its full height.
            val x = cos(angle) * r * (1f - v) + SUMMITS[0].x * h * v
            val z = sin(angle) * r * (1f - v) + SUMMITS[0].z * h * v
            // A rounded foot rises out of the block, so that no edge shows.
            val foot = 0.004f * smoothstep(0f, 0.2f, v)
            V(x, y - 0.0004f + max(foot, rock(s, x, z)), z)
        }
        // A pine is one piece: three flat crowns, each swelling out of the one below.
        fun pine(x: Float, z: Float, size: Float) {
            val base = y + rock(s, x, z) - size * 0.12f
            out += Part(10, 9, Finish.PINE) { u, v ->
                val a = u * TAU
                val tier = v * 3f
                val k = tier - min(floor(tier), 2f)
                val w = size * (0.46f - 0.11f * min(floor(tier), 2f)) * (0.35f + 0.65f * sin(min(k * 1.25f, 1f) * PI.toFloat()))
                val r = if (v <= 0f || v >= 1f) 0f else w * (1f + 0.12f * sin(a * 5f + tier * 2f))
                V(x + cos(a) * r, base + v * size, z - v * size * 0.22f + sin(a) * r * 0.6f)
            }
        }
        pine(h * 0.5f, h * 0.42f, 0.017f)
        pine(-h * 0.56f, h * 0.48f, 0.013f)
        pine(h * 0.24f, -h * 0.04f, 0.011f)
        // A cloud is one flat band that curls into scrolls.
        fun cloud(x: Float, z: Float, up: Float, size: Float) {
            out += Part(24, 7, Finish.CLOUD) { u, v ->
                val a = u * TAU
                val b = (v - 0.5f) * PI.toFloat()
                // Three rounded heads, the middle one highest, over a narrow tail.
                val head = abs(sin(a * 1.5f + 0.8f))
                val curl = 0.7f + 0.45f * head
                val lift = if (b > 0f) 0.3f + 0.34f * head else 0.26f
                V(x + cos(b) * cos(a) * size * curl, y + up + sin(b) * size * lift, z + cos(b) * sin(a) * size * 0.42f * curl)
            }
        }
        cloud(-h * 0.05f, h * 0.56f, 0.0042f, h * 0.4f)
        cloud(h * 0.56f, h * 0.2f, 0.012f, h * 0.26f)
    }

    // The mesh.

    /**
     * The texture cell of part [i]: the body's across the top, the mountain's under it, the others in a grid below as
     * near square as they go, with one cell more, number [parts] many, for broken faces.
     */
    private fun cell(i: Int, parts: List<Part>): IntArray {
        if (i == 0) return intArrayOf(0, 0, TEXTURE_PX, BODY_ROWS_PX)
        val rock = parts.indexOfFirst { it.finish == Finish.ROCK }
        if (i == rock) return intArrayOf(0, BODY_ROWS_PX, TEXTURE_PX, ROCK_ROWS_PX)
        val top = BODY_ROWS_PX + if (rock < 0) 0 else ROCK_ROWS_PX
        val count = if (rock < 0) parts.size else parts.size - 1
        val at = if (rock in 0 until i) i - 2 else i - 1
        val free = TEXTURE_PX - top
        val across = (1..count).maxBy { min(TEXTURE_PX / it, free / ((count + it - 1) / it)) }
        val w = TEXTURE_PX / across
        val h = free / ((count + across - 1) / across)
        return intArrayOf(at % across * w, top + at / across * h, w, h)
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
            val cell = cell(index, parts)
            for (py in 0 until cell[3]) for (px in 0 until cell[2]) {
                val u = ((px - 1f) / (cell[2] - 3)).coerceIn(0f, 1f)
                val v = 1f - ((py - 1f) / (cell[3] - 3)).coerceIn(0f, 1f)
                out[(cell[1] + py) * TEXTURE_PX + cell[0] + px] = colour(s, part, u, v).argb()
            }
        }
        // The broken faces, fresh and lighter than the skin: from shaded at the cell's left to lit at its right.
        val inner = innerCell(parts)
        for (py in 0 until inner[3]) for (px in 0 until inner[2]) {
            val grain = Noise.value(px * 0.23f, py * 0.23f, 3f)
            val light = px / (inner[2] - 1f)
            out[(inner[1] + py) * TEXTURE_PX + inner[0] + px] =
                s.mineral.body.mix(s.mineral.cloud, 0.55f).lit(0.66f + 0.46f * light + 0.16f * (grain - 0.5f), 0f).argb()
        }
        return out
    }

    private fun innerCell(parts: List<Part>) = cell(parts.size, parts)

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
                // Less cloudy than the block below, so that the carving is what is seen.
                c = c.mix(m.body, 0.45f)
                shine = 0.45f
                // Lower than the stone around it is a valley and darker, higher is a ridge and catches the light.
                val here = p.y - s.bodyHigh
                val e2 = 0.0022f
                val around = (rock(s, p.x + e2, p.z) + rock(s, p.x - e2, p.z) + rock(s, p.x, p.z + e2) + rock(s, p.x, p.z - e2)) / 4f
                val hollow = ((around - rock(s, p.x, p.z)) / 0.0007f).coerceIn(-1f, 1f)
                c = if (hollow > 0f) c.mix(m.vein, hollow * 0.85f) else c.mix(m.cloud, -hollow * 0.25f)
                // Toward the summit the jade is thin and the light comes through.
                val thin = smoothstep(0.35f, 1f, here / (HIGH_M - s.bodyHigh))
                c = c.mix(m.through, thin * 0.42f)
                glow = thin * 0.16f
                // Fine veins cross the rock.
                val warp = Noise.value(p.x * 130f, p.y * 130f, p.z * 130f) * 3f
                val vein = abs(Noise.value(p.x * 190f + warp, p.y * 70f + warp, p.z * 190f) - 0.5f)
                c = c.mix(m.cloud, smoothstep(0.03f, 0f, vein) * 0.35f)
            }
            Finish.PINE -> c = c.mix(m.deep, 0.45f + 0.2f * Noise.value(p.x * 700f, p.y * 700f, p.z * 700f))
            Finish.CLOUD -> {
                // The scroll is cut into its top, a groove that winds in toward the middle of each head.
                val turn = fold(u * 9f + v * 5f, v * 4f)
                c = c.mix(m.cloud, 0.34f).mix(m.vein, smoothstep(0.85f, 0.98f, turn) * 0.35f)
            }
            Finish.EYE -> c = c.mix(m.vein, 0.7f)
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
            val corner = if (part.finish == Finish.STONE) {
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
        if (p.y > s.bodyHigh && part.finish == Finish.STONE) shade *= 0.8f + 0.2f * smoothstep(0f, 0.012f, p.y - s.bodyHigh)
        var add = (0.62f * max(0f, n.dot(KEY_HALF)).pow(48) + 0.22f * max(0f, n.dot(FILL_HALF)).pow(20)) * shine
        if (abs(n.z) > 0.7f && part.finish == Finish.STONE && p.y < s.bodyHigh) {
            // A window lies across the polished face.
            val stripe = (p.x + (p.y - s.bodyHigh * 0.6f) * 0.45f) / s.half
            add += 0.1f * smoothstep(0.3f, 0.05f, abs(stripe + 0.62f)) + 0.05f * smoothstep(0.12f, 0.02f, abs(stripe + 0.2f))
        }
        var shaded = c.lit(shade, add)
        if (part.finish == Finish.STONE) shaded = withSign(s, p, n, shaded)
        return shaded
    }

    /** The stone's own colour, the same wherever the surface is cut through it. */
    private fun stone(s: Spec, p: V): C {
        val m = s.mineral
        val k = if (s.red) 0f else 31f
        val x = p.x * 80f + k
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
        // On the jade, seen from the seat, the cut is wider than the strokes of the print.
        val wide = glyph.width * if (s.red) 1f else 1.3f
        val d = glyph.distance(x, y)
        var c = under
        if (d < wide + 0.018f) c = under.lit(0.62f, 0f)
        // The lower lip of the cut catches the light.
        if (d >= wide && glyph.distance(x, y - 0.022f) < wide) c = under.mix(C(1f, 0.95f, 0.82f), 0.6f)
        if (d < wide) {
            val grain = Noise.value(p.x * 1400f, p.y * 1400f, 0f)
            val gold = C(0xf2c45c).mix(C(0xfff0b4), smoothstep(0.45f, 0.95f, 1f - abs(x - y * 0.4f - 0.25f) * 2f))
            c = (if (s.red) gold else C(0x07231a)).lit(0.92f + 0.16f * grain, 0f)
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
    private fun breakable(s: Spec, parts: List<Part>): SealMesh {
        val body = parts[0]
        return grid(Part(96, 72, body.finish, body.at), cell(0, parts))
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
     * The second seal in [SHARDS] pieces that fit together: each is its part of the surface and the pale faces
     * running from its rim to the axis, which its neighbour shares. A small carved thing goes whole with the nearest.
     */
    fun shards(): List<SealShard> {
        val s = spec(SealKind.SECOND)
        val parts = parts(s)
        val whole = parts.indices.map { grid(parts[it], cell(it, parts)) }
        val body = breakable(s, parts)
        val br = broken(body)
        val inner = innerCell(parts)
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

    private class CrackEdge(val distance: Float, val corners: List<V>)

    private val crackEdges by lazy {
        val s = spec(SealKind.SECOND)
        val br = broken(breakable(s, listOf(body(s))))
        val body = br.body
        val near = across(body)
        val from = V(0f, s.bodyHigh * 0.55f, s.half)
        val edges = ArrayList<CrackEdge>()
        for (t in br.owner.indices) for (i in 0 until 3) {
            val other = near[t * 3 + i]
            if (other <= t || br.owner[other] == br.owner[t]) continue
            val a = corner(body, body.indices[t * 3 + i])
            val b = corner(body, body.indices[t * 3 + (i + 1) % 3])
            val normal = (corner(body, body.indices[t * 3 + 1]) - corner(body, body.indices[t * 3]))
                .cross(corner(body, body.indices[t * 3 + 2]) - corner(body, body.indices[t * 3])).unit()
            val side = normal.cross(b - a).unit() * 0.00045f
            val lift = normal * 0.00035f
            edges += CrackEdge(
                (a - from).length(),
                listOf(a - side, b - side, b + side, a + side).map { it + lift },
            )
        }
        edges
    }
    private val crackReach by lazy { crackEdges.maxOf { it.distance } }

    /**
     * The lines of light where the second seal will part, grown to [k] of the way, 0 to 1, from the middle of
     * its face. Narrow strips just above the surface; uvs are unused.
     */
    fun cracks(k: Float): SealMesh {
        if (k <= 0f) return SealMesh(FloatArray(0), FloatArray(0), IntArray(0))
        val reach = crackReach * k.coerceAtMost(1f) + 1e-5f
        val positions = ArrayList<Float>()
        val indices = ArrayList<Int>()
        for (edge in crackEdges) {
            if (edge.distance > reach) continue
            val base = positions.size / 3
            for (p in edge.corners) {
                positions += p.x; positions += p.y; positions += p.z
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
