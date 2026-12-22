package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Plants, corals and swimmers in the colours of a "fish and waterweeds" scroll: malachite and olive weeds, cinnabar,
 * rose and ochre corals. Weeds lean toward +x, and the layout keeps their yaw small, so one current bends them all.
 */
internal object Underwater {
    // --- weeds ---

    fun kelp(b: ItemBuilder, variant: Int) = when (variant) {
        0 -> ribbons(b)
        1 -> tape(b)
        else -> leafy(b)
    }

    /** Broad ribbons that rise in long S curves, with a wavy edge. */
    private fun ribbons(b: ItemBuilder) = with(b) {
        val d = Dice(2029)
        val low = intArrayOf(0x1d5a55, 0x2a6a4e, 0x3c6b3a, 0x1f6268, 0x55692f, 0x2f7050)
        val high = intArrayOf(0x5cc09a, 0x9ccb70, 0xcfc862, 0x6cc4b0, 0xd9a850, 0xa8d08a)
        solid(line = pick(0.6f, 0.5f, 0f, 0f)) {
            for (i in 0 until pick(6, 5, 4, 3)) {
                val a = i * 2.4f + 0.5f
                val x = cos(a) * 0.24f; val z = sin(a) * 0.24f
                val h = 4.8f * (1 - i * 0.11f) + d.range(-0.2f, 0.2f)
                val sway = d.range(0.28f, 0.44f)
                val phase = d.range(-0.5f, 0.5f)
                val path = curve(pick(15, 9, 5, 2)) { t ->
                    val bend = sin(t * 5.2f + phase) * sway * t.pow(0.7f) + t * t * 0.75f
                    floatArrayOf(x * (1 + t) + bend, h * t - 0.1f, z * (1 + 1.4f * t) + cos(t * 4.1f + phase) * 0.16f * t)
                }
                blade(path, a * 0.5f + 0.3f, 1.3f, low[i], high[i]) { t -> 0.2f * (0.35f + 0.65f * Painter.step(0f, 0.25f, t)) * (1 - t.pow(3.2f)) * (1 + 0.16f * sin(t * 26 + i)) }
            }
        }
    }

    /** Many narrow blades that part like a fountain and trail over at the top. */
    private fun tape(b: ItemBuilder) = with(b) {
        val d = Dice(2203)
        solid(line = pick(0.45f, 0.4f, 0f, 0f)) {
            for (i in 0 until pick(8, 7, 5, 3)) {
                val a = i * 2.4f
                val h = d.range(1.9f, 3.3f)
                val out = d.range(0.25f, 0.7f)
                val phase = d.range(0f, 2f)
                val path = curve(pick(9, 6, 4, 2)) { t ->
                    val open = out * t.pow(1.6f)
                    floatArrayOf(
                        cos(a) * (0.12f + open) + 0.55f * t.pow(2.4f) + sin(t * 4 + phase) * 0.1f * t,
                        h * sin(t * 1.75f) / 0.99f - 0.08f,
                        sin(a) * (0.12f + open) + cos(t * 3.4f + phase) * 0.08f * t,
                    )
                }
                blade(path, a + 1.2f, 0.5f, if (i % 3 == 0) 0x2b5f3c else 0x1f5f56, if (i % 3 == 1) 0xaebf62 else 0x72b87e) { t -> 0.062f * (1 - t.pow(2.6f)) }
            }
        }
    }

    /** Stems with leaves on both sides, all combed by the current. */
    private fun leafy(b: ItemBuilder) = with(b) {
        val d = Dice(2411)
        solid(line = pick(0.5f, 0.4f, 0f, 0f)) {
            for (i in 0..1) {
                val h = if (i == 0) 4.1f else 2.9f
                val z = if (i == 0) -0.12f else 0.22f
                val x = if (i == 0) 0f else -0.22f
                fun stem(t: Float) = floatArrayOf(x + sin(t * 4.2f + i * 1.3f) * 0.26f * t + 0.45f * t * t, h * t - 0.1f, z + sin(t * 3f + i) * 0.14f * t)
                color(0x4a5a2c)
                tube(floats(4) { stem(it / 4f) }, pick(8, 5, 3, 2), 3) { 0.028f * (1 - 0.7f * it) }
                val leaves = pick(8, 7, 6, 4)
                for (n in 0 until leaves) {
                    val t = 0.2f + 0.78f * n / (leaves - 1)
                    val from = stem(t)
                    val side = if (n % 2 == 0) 1f else -1f
                    val long = d.range(0.62f, 0.86f) * (1.15f - 0.55f * t)
                    val path = curve(pick(3, 3, 2, 2)) { u ->
                        floatArrayOf(from[0] + long * u * (0.35f + 0.5f * u) + 0.06f * u, from[1] + long * 0.75f * u - 0.22f * u * u, from[2] + side * long * 0.72f * u.pow(0.8f))
                    }
                    blade(path, 0.2f, 0.4f, 0x3f6f3a, if (n % 3 == 0) 0xc9ab52 else 0x8fb35c) { u -> 0.115f * sin((0.12f + 0.88f * u) * PI.toFloat()).coerceAtLeast(0f).pow(0.7f) }
                }
            }
        }
    }

    fun seaGrass(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(2609L + variant * 37)
        val tall = floatArrayOf(0.85f, 0.5f, 1.15f)[variant]
        val low = intArrayOf(0x27614a, 0x3a6a3a, 0x215c5a)[variant]
        val high = intArrayOf(0x86c07c, 0xc2bf66, 0x6cbfa4)[variant]
        solid(line = 0f) {
            for (i in 0 until pick(11, 8, 6, 4)) {
                val a = i * 2.4f
                val r = 0.05f + 0.022f * i
                val h = tall * d.range(0.6f, 1.1f)
                val out = d.range(0.06f, 0.26f)
                val path = curve(pick(3, 3, 2, 1)) { t ->
                    floatArrayOf(cos(a) * (r + out * t * t) + 0.16f * t * t, h * t * (1 - 0.12f * t) - 0.04f, sin(a) * (r + out * t * t))
                }
                blade(path, a + 1.4f, 0.3f, low, high) { t -> 0.022f * (1 - t.pow(1.8f)) }
            }
        }
    }

    // --- corals ---

    /** A bush of round branches, like the red coral of a scholar's desk. */
    fun coral(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(3001L + variant * 53)
        val root = intArrayOf(0xc23a26, 0xd87a88, 0xc98a3a)[variant]
        val tip = intArrayOf(0xff9a68, 0xffe0d4, 0xffe6a0)[variant]
        val depth = pick(3, 3, 2, 2)
        fun MeshBuffer.grow(x: Float, y: Float, z: Float, turn: Float, up: Float, long: Float, thick: Float, level: Int) {
            val out = cos(up) * long
            val ex = x + cos(turn) * out; val ey = y + sin(up) * long; val ez = z + sin(turn) * out
            val path = floatArrayOf(x, y, z, (x + ex) / 2 + cos(turn) * out * 0.16f, (y + ey) / 2 - long * 0.05f, (z + ez) / 2 + sin(turn) * out * 0.16f, ex, ey, ez)
            val share = 1f - level / 3f
            tubeTinted(path, pick(2, 2, 1, 1), pick(5, 4, 3, 3), { thick * (1 - 0.38f * it) }) { t -> mixed(root, tip, ((3 - level) + t) / 4f + 0.02f * share) }
            if (level == 3 - depth) return
            val twigs = if (level == 3) 4 else 2
            val first = d.range(0f, 6.28f)
            for (n in 0 until twigs) {
                val aim = if (level == 3) first + n * 1.57f + d.range(-0.3f, 0.3f) else turn + (n - 0.5f) * d.range(1.1f, 1.9f)
                val rise = (up + d.range(-0.32f, 0.2f) - if (level == 3) 0.45f else 0f).coerceIn(0.45f, 1.45f)
                grow(ex, ey - thick * 0.3f, ez, aim, rise, long * d.range(0.72f, 0.92f), thick * 0.68f, level - 1)
            }
        }
        solid(dark = -0.2f, shade = 0.72f, line = pick(0.65f, 0.6f, 0f, 0f)) {
            val height = floatArrayOf(0.42f, 0.35f, 0.47f)[variant]
            grow(0f, -0.2f, 0f, 0.4f, 1.45f, height, 0.1f, 3)
        }
    }

    /** A flat lace of fine branches that stands across the current. */
    fun seaFan(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(3301L + variant * 47)
        val root = intArrayOf(0xa0486c, 0xc08a34, 0xc64a34)[variant]
        val tip = intArrayOf(0xf0a8c0, 0xffe39a, 0xffb088)[variant]
        val wide = floatArrayOf(1f, 1.15f, 0.8f)[variant]
        val levels = pick(4, 3, 3, 2)
        val stems = 4
        fun MeshBuffer.split(x: Float, y: Float, lean: Float, long: Float, thick: Float, level: Int) {
            val ex = x + sin(lean) * long * wide; val ey = y + cos(lean) * long
            // Shallow dish instead of a plane, so that it also reads from the side.
            fun z(px: Float) = px * px * 0.22f
            val mx = (x + ex) / 2 + cos(lean) * long * 0.05f; val my = (y + ey) / 2
            val at = 1f - level.toFloat() / levels
            tubeTinted(
                floatArrayOf(x, y, z(x), mx, my, z(mx), ex, ey, z(ex)), if (level > levels - 2) pick(2, 1, 1, 1) else 1, 3,
                { thick * (1 - 0.3f * it) },
            ) { t -> mixed(root, tip, at + t / levels) }
            if (level == 1) return
            val open = 0.2f + 0.03f * (levels - level)
            for (side in floatArrayOf(-1f, 1f)) {
                split(ex, ey, lean + side * open * d.range(0.75f, 1.25f), long * d.range(0.78f, 0.95f), max(thick * 0.7f, 0.011f), level - 1)
            }
        }
        solid(dark = -0.1f, shade = 0.75f, line = pick(0.4f, 0f, 0f, 0f)) {
            // Several stems from one foot fill a half disc.
            for (i in 0 until stems) {
                val lean = ((i + 0.5f) / stems - 0.5f) * 2.1f
                split(0f, -0.05f, lean, floatArrayOf(0f, 0f, 0.62f, 0.5f, 0.41f)[levels] * (1 - 0.12f * abs(lean)), 0.034f, levels)
            }
        }
    }

    /** Shelves with a pale wavy rim, stacked like the lingzhi of a longevity picture. */
    fun plateCoral(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(3607L + variant * 59)
        val deep = intArrayOf(0x1f6a78, 0x2f7a5c, 0x8c4a5a)[variant]
        val fresh = intArrayOf(0x5fb3b0, 0x9cc78a, 0xdf9c96)[variant]
        val rim = intArrayOf(0xe6efd8, 0xf0ecc4, 0xf7e4d4)[variant]
        val sides = pick(18, 12, 9, 6)
        val plates = pick(4, 4, 3, 3)
        solid(dark = -0.12f, line = pick(0.7f, 0.6f, 0f, 0f)) {
            color(deep, 0.7f)
            tube(floatArrayOf(0f, -0.1f, 0f, 0.05f, 0.3f, 0.03f, 0f, 0.62f, 0f), pick(3, 2, 1, 1), pick(6, 5, 4, 3)) { 0.17f - 0.08f * it }
            for (i in 0 until plates) {
                val turn = i * 2.2f + d.range(-0.3f, 0.3f)
                val size = (0.66f - i * 0.1f) * d.range(0.9f, 1.1f)
                val off = 0.3f - i * 0.05f
                val y = 0.16f + i * 0.2f
                val wave = d.range(0f, 6f)
                // Top centre, inner ring, rim, and back along the underside.
                val ring = floatArrayOf(0f, 0.55f, 1f, 0.92f, 0.4f, 0f)
                val rise = floatArrayOf(0.02f, 0.05f, 0.17f, 0.10f, -0.03f, -0.07f)
                val shades = arrayOf(deep to 0.25f, fresh to 0f, rim to 0f, deep to 0f, deep to 0f, deep to 0f)
                lathe(ring.size, sides, { n, s ->
                    val (c, m) = shades[n]
                    // Rays on the top, as fine as the mesh allows.
                    if (n == 1 && s % 2 == 0) mixed(fresh, deep, 0.35f) else if (n > 2) color(c, 0.72f) else mixed(c, fresh, m)
                }) { n, a ->
                    val lobes = 1 + (0.11f * sin(a * 5 + wave) + 0.07f * sin(a * 3 + wave * 2)) * ring[n]
                    val r = size * ring[n] * lobes
                    floatArrayOf(cos(turn) * off + cos(a) * r, y + rise[n] * size * 1.5f + 0.05f * sin(a * 5 + wave) * ring[n] * size, sin(turn) * off - sin(a) * r)
                }
            }
        }
    }

    fun starfish(b: ItemBuilder) = with(b) {
        solid(line = pick(0.7f, 0.6f, 0f, 0f)) {
            val per = pick(4, 2, 2, 2)
            val sides = 5 * per
            lathe(4, sides, { n, s -> if (n == 0) color(0xf3b25e) else if (n == 1) mixed(0xe2783c, 0xf6cf86, if (s % per == 0) 0.7f else 0f) else color(0xb8402a) }) { n, a ->
                val arm = abs(cos(a * 2.5f)).pow(1.7f)
                val full = 0.1f + 0.2f * arm
                val r = floatArrayOf(0f, 0.55f, 1f, 0f)[n] * full
                floatArrayOf(cos(a) * r, floatArrayOf(0.085f, 0.055f, 0.012f, -0.03f)[n], -sin(a) * r)
            }
        }
    }

    // --- swimmers ---

    /** Swims toward +z. Cinnabar back, ivory belly and long soft fins. */
    fun smallFish(b: ItemBuilder) = with(b) {
        val sides = pick(8, 6, 5, 4)
        //            nose  gill  middle  rear  tail root
        val z = floatArrayOf(0.25f, 0.21f, 0.11f, -0.02f, -0.13f, -0.19f)
        val high = floatArrayOf(0f, 0.036f, 0.068f, 0.062f, 0.028f, 0f)
        solid(dark = 0.05f, shade = 0.8f, line = 0f) {
            lathe(z.size, sides, { n, s ->
                val top = sin(2 * PI.toFloat() * s / sides)
                when { n == 0 -> color(0xe8a27a); n == 5 -> color(0xc23a22); top > 0.3f -> color(0xc8391f); top > -0.3f -> color(0xef8a4e); else -> color(0xf8ead0) }
            }) { n, a -> floatArrayOf(cos(a) * high[n] * 0.55f, sin(a) * high[n], z[n]) }
            // Forked tail, back fin and a pair of side fins, seen from both sides.
            fun fin(vararg p: Float) {
                color(0xb5301e); val root = vertex(p[0], p[1], p[2])
                for (i in 1 until p.size / 3) { if (i % 2 == 1) color(0xf0a060) else color(0xd9583a); vertex(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]) }
                for (i in 1 until p.size / 3 - 1) triangle(root, root + i, root + i + 1)
            }
            fin(0f, 0f, -0.15f, 0.012f, 0.1f, -0.29f, 0.016f, 0.045f, -0.25f, 0.018f, 0.0f, -0.225f, 0.012f, -0.05f, -0.25f, 0.004f, -0.095f, -0.28f)
            fin(0f, 0.05f, 0.09f, 0f, 0.115f, 0.03f, 0f, 0.1f, -0.03f, 0f, 0.05f, -0.06f)
            if (level < 3) for (s in floatArrayOf(-1f, 1f)) fin(s * 0.03f, -0.03f, 0.12f, s * 0.1f, -0.07f, 0.07f, s * 0.075f, -0.075f, 0.03f)
        }
    }

    /** Ivory bell with a rose heart and trailing arms. */
    fun jellyfish(b: ItemBuilder) = with(b) {
        val sides = pick(14, 10, 8, 6)
        val ring = floatArrayOf(0f, 0.55f, 0.92f, 1f, 0.8f, 0f)
        val y = floatArrayOf(0.26f, 0.2f, 0.06f, -0.06f, -0.03f, 0.08f)
        val tints = intArrayOf(0xf0b6ae, 0xf6ddd0, 0xf4efe2, 0xe07f86, 0xe9b0a8, 0xc9606e)
        solid(dark = -0.42f, shade = 0.45f, line = 0f) {
            lathe(ring.size, sides, { n, s -> if (n == 2 && s % 2 == 0) color(0xe9c6c0) else color(tints[n]) }) { n, a ->
                val r = 0.32f * ring[n] * (1 + if (n == 3) 0.05f * cos(a * sides / 2) else 0f)
                floatArrayOf(cos(a) * r, y[n], -sin(a) * r)
            }
            for (i in 0 until pick(4, 3, 3, 2)) {
                val a = i * 1.57f + 0.4f
                val path = curve(pick(5, 4, 3, 2)) { t -> floatArrayOf(cos(a) * 0.09f + sin(t * 7 + i) * 0.05f * t, 0.02f - t * (0.72f + 0.1f * (i % 2)), sin(a) * 0.09f + cos(t * 6 + i) * 0.05f * t) }
                blade(path, a, 1.6f, 0xf3d3c6, 0xe08a90) { t -> 0.045f * (1 - t.pow(1.5f)) * (1 + 0.25f * sin(t * 24)) }
            }
            for (i in 0 until pick(8, 6, 4, 0)) {
                val a = i * 2 * PI.toFloat() / pick(8, 6, 4, 1)
                color(0xf1dcd2)
                tube(floats(3) { val t = it / 3f; floatArrayOf(cos(a) * (0.27f - 0.05f * t) + sin(t * 5 + i) * 0.035f, -0.05f - t * (0.85f + 0.2f * (i % 3)), sin(a) * (0.27f - 0.05f * t)) }, pick(4, 3, 2, 1), 3) { 0.007f * (1.1f - it) }
            }
        }
    }

    /** Clear pearls that widen as they rise. */
    fun bubbles(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(4001L + variant * 61)
        clear {
            color(0xeaf7f0)
            for (i in 0 until pick(9, 7, 6, 5)) {
                val t = (i + d.range(0f, 0.7f)) / 9f
                val r = 0.022f + 0.07f * t * d.range(0.5f, 1.2f)
                ball(sin(i * 1.9f + variant) * 0.2f * (0.4f + t), 0.15f + 3.1f * t, cos(i * 2.7f) * 0.2f * (0.4f + t), r, r * 0.94f, r, pick(4, 4, 3, 3), pick(8, 6, 5, 4))
            }
        }
    }

    // --- shapes ---

    private inline fun curve(steps: Int, at: (Float) -> FloatArray) = floats(steps) { at(it.toFloat() / steps) }

    private inline fun floats(steps: Int, at: (Int) -> FloatArray): FloatArray {
        val out = FloatArray((steps + 1) * 3)
        for (i in 0..steps) at(i).copyInto(out, i * 3)
        return out
    }

    private fun MeshBuffer.mixed(a: Int, b: Int, t: Float) {
        val k = t.coerceIn(0f, 1f)
        fun c(shift: Int) = Painter.mix((a shr shift and 255) / 255f, (b shr shift and 255) / 255f, k)
        color(c(16), c(8), c(0))
    }

    /** A tube whose colour changes along its length. */
    private fun MeshBuffer.tubeTinted(control: FloatArray, steps: Int, sides: Int, radius: (Float) -> Float, tint: (Float) -> Unit) =
        tube(control, steps, sides) { t -> tint(t); radius(t) }

    /**
     * Leaf with a raised rib on both faces, closed, so that it has light, shade and a contour like other solids.
     * It faces [turn] at the root and twists by [twist] radians on the way to the tip.
     */
    private fun MeshBuffer.blade(path: FloatArray, turn: Float, twist: Float, low: Int, high: Int, half: (Float) -> Float) {
        val last = path.size / 3 - 1
        var previous = -1
        for (i in 0..last) {
            val t = i.toFloat() / last
            val a = max(i - 1, 0) * 3
            val b = (if (i < last) i + 1 else i) * 3
            var tx = path[b] - path[a]; var ty = path[b + 1] - path[a + 1]; var tz = path[b + 2] - path[a + 2]
            val l = max(length(tx, ty, tz), 1e-6f)
            tx /= l; ty /= l; tz /= l
            val face = turn + twist * t
            var sx = cos(face); var sy = 0f; var sz = sin(face)
            val along = sx * tx + sz * tz
            sx -= tx * along; sy -= ty * along; sz -= tz * along
            val sl = max(length(sx, sy, sz), 1e-4f)
            sx /= sl; sy /= sl; sz /= sl
            val nx = ty * sz - tz * sy; val ny = tz * sx - tx * sz; val nz = tx * sy - ty * sx
            val x = path[i * 3]; val y = path[i * 3 + 1]; val z = path[i * 3 + 2]
            if (i == last) {
                mixed(low, high, 1f)
                val tip = vertex(x, y, z)
                for (k in 0..3) triangle(previous + k, previous + (k + 1) % 4, tip)
                return
            }
            val w = max(half(t), 0.004f)
            val rib = w * 0.22f + 0.002f
            mixed(low, high, t * 0.9f + 0.18f)
            val ring = vertex(x + sx * w, y + sy * w, z + sz * w)
            mixed(low, high, t * 0.75f)
            vertex(x + nx * rib, y + ny * rib, z + nz * rib)
            mixed(low, high, t * 0.9f + 0.18f)
            vertex(x - sx * w, y - sy * w, z - sz * w)
            mixed(low, high, t * 0.75f)
            vertex(x - nx * rib, y - ny * rib, z - nz * rib)
            if (i > 0) for (k in 0..3) {
                val m = (k + 1) % 4
                triangle(previous + k, previous + m, ring + m); triangle(previous + k, ring + m, ring + k)
            }
            previous = ring
        }
    }

    /** Closed skin over [count] rings. The first and the last ring are single points. Angles run as in [ball]. */
    private fun MeshBuffer.lathe(count: Int, sides: Int, tint: (Int, Int) -> Unit, at: (Int, Float) -> FloatArray) {
        fun put(n: Int, s: Int) = at(n, 2 * PI.toFloat() * s / sides).let { tint(n, s); vertex(it[0], it[1], it[2]) }
        val top = put(0, 0)
        for (n in 1 until count - 1) for (s in 0 until sides) put(n, s)
        val bottom = put(count - 1, 0)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            triangle(top, top + 1 + s, top + 1 + t)
            for (n in 1 until count - 2) {
                val up = top + 1 + (n - 1) * sides
                triangle(up + s, up + sides + s, up + sides + t); triangle(up + s, up + sides + t, up + t)
            }
            triangle(bottom, bottom - sides + t, bottom - sides + s)
        }
    }
}
