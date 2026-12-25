package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** The land of the painted desert: dunes, the crescent spring, a beacon tower of rammed earth and a painted grotto. */
internal object Desert {
    private const val TURN = 2 * PI.toFloat()
    private fun rgb(c: Int) = Painter.rgb(c)

    /** Sand in the sun and in the shade, from the razor crest to the foot, where a dune takes the colour of the ground. */
    val LIT = rgb(0xfdf4db)
    val DIM = rgb(0x9f6d56)
    private val LIT_MID = rgb(0xf4e3bb)
    private val DIM_DEEP = rgb(0x885745)
    private val FOOT = rgb(0xead9b2)
    private val FOOT_DIM = rgb(0xd4b68e)
    private val RIPPLE_LIT = rgb(0xfff7e2)
    private val WIND = rgb(0xc39968)
    private val INK = rgb(0x4b2f24)

    // --- dunes ---

    /** Where the razor S-crest runs and how high it is, from one horn (0) to the other (1). */
    private class Crest(
        val sway: Float,
        val phase: Float,
        val summit: Float,
        val height: Float,
        val lit: Float,
        val dim: Float,
        val yaw: Float,
    ) {
        private val cy = cos(yaw)
        private val sy = sin(yaw)

        fun height(u: Float): Float {
            val t = if (u < summit) u / summit else (1f - u) / (1f - summit)
            return height * Painter.step(0f, 1f, t) * (0.94f + 0.06f * cos(u * 8.2f + phase))
        }

        /** The sharp S-crest at [u], or a point [s] of the way down its sunlit windward (-1) or steep shaded lee (1) side. */
        fun at(u: Float, side: Float, s: Float, lift: Float = 0f): FloatArray {
            val h = height(u)
            val along = 1.98f * (1f - 2f * u)
            // Pronounced barchan / S-curve sweep along the razor crest line.
            val sCurve = sway * sin((u - 0.5f) * 6.2f + phase) * (1f - 0.22f * abs(u - 0.5f))
            val spread = if (side < 0f) lit * s.pow(0.90f) else dim * s.pow(1.08f)
            val off = sCurve + side * spread * h
            // Windward side (-1) swells smoothly convex; lee slip-face (+1) drops sharply concave below the razor crest.
            val y = if (side < 0f) {
                (h * (1f - s.pow(1.22f)) + lift).coerceAtLeast(0f)
            } else {
                (h * (1f - s).pow(1.58f) + lift).coerceAtLeast(0f)
            }
            var rx = off * cy + along * sy
            var rz = -off * sy + along * cy
            val r2 = rx * rx + rz * rz
            val maxR = 2.12f
            if (r2 > maxR * maxR) {
                val k = maxR / kotlin.math.sqrt(r2)
                rx *= k; rz *= k
            }
            return floatArrayOf(rx, y, rz)
        }
    }

    fun dune(b: ItemBuilder, variant: Int, seed: Long = 8101L + variant * 17L) = with(b) {
        val d = Dice(abs((seed * 48271L + variant * 131L + 8101L) % 2_000_000_000L) + 17L)
        val sign = if (variant % 2 == 0) 1f else -1f
        // Oblique 3/4 orientation so every dune displays its sweeping S-crest, sunlit windward ripples, and shaded lee face.
        val baseYaw = when (variant % 3) {
            0 -> d.range(0.42f, 0.68f)
            1 -> d.range(-0.78f, -0.48f)
            else -> d.range(0.75f, 1.02f)
        }
        val crest = Crest(
            sway = sign * d.range(0.54f, 0.76f),
            phase = d.range(-0.45f, 0.65f) + variant * 0.6f,
            summit = d.range(0.42f, 0.60f),
            height = d.range(0.86f, 1.08f),
            lit = d.range(1.50f, 1.84f),
            dim = d.range(0.96f, 1.24f),
            yaw = baseYaw,
        )
        val rows = pick(24, 18, 12, 7)
        val down = pick(
            floatArrayOf(0f, 0.14f, 0.34f, 0.58f, 0.80f, 1f),
            floatArrayOf(0f, 0.22f, 0.50f, 0.78f, 1f),
            floatArrayOf(0f, 0.35f, 0.70f, 1f),
            floatArrayOf(0f, 0.45f, 1f),
        )
        // Painted like the ground it rises from: sharp lit/shade split along the S-crest + rhythmic wind ripples.
        foliage(FoliageBuilder().apply {
            for (side in floatArrayOf(-1f, 1f)) {
                var last = IntArray(0)
                for (n in 0..rows) {
                    val u = n.toFloat() / rows
                    val now = IntArray(down.size) { k ->
                        val s = down[k]
                        val p = crest.at(u, side, s)
                        val low = s.pow(1.45f)
                        val col = if (side < 0f) {
                            val mid = blend(LIT, LIT_MID, Painter.step(0f, 0.55f, s))
                            blend(mid, FOOT, low)
                        } else {
                            // Deepest shadow right beneath the razor slip-face lip, softening toward the sandy foot.
                            val lipShade = blend(DIM_DEEP, DIM, Painter.step(0f, 0.45f, s))
                            blend(lipShade, FOOT_DIM, low)
                        }
                        val ink = if (side < 0f) 0.02f + 0.05f * low else 0.56f - 0.38f * low
                        vertex(p[0], p[1], p[2], col, ink, 0.97f + 0.04f * Noise.value(p[0] * 2f, p[1] * 3f, p[2] * 2f))
                    }
                    if (n > 0) for (k in 1 until down.size) { triangle(last[k - 1], now[k - 1], now[k]); triangle(last[k - 1], now[k], last[k]) }
                    last = now
                }
            }
            // Crisp calligraphic umber ink line along the sharp S-shaped knife-edge crest.
            line(pick(30, 22, 14, 8), 0.026f, INK, 0.94f) { t -> crest.at(0.03f + 0.94f * t, 1f, 0f, 0.006f) }

            // Rhythmic parallel wind ripples sweeping across the sunlit windward slope (bright crest + warm shadow trough).
            val rippleBands = pick(16, 11, 6, 0)
            for (i in 0 until rippleBands) {
                val sBase = 0.12f + 0.78f * (i + d.range(0f, 0.35f)) / max(1, rippleBands)
                val from = d.range(0.10f, 0.34f)
                val to = (from + d.range(0.32f, 0.56f)).coerceAtMost(0.92f)
                val wavePh = i * 1.1f + d.range(0f, 2f)
                // Shadow trough of the wind ripple.
                line(pick(10, 7, 5), 0.017f, WIND, 0.46f) { t ->
                    crest.at(Painter.mix(from, to, t), -1f, (sBase + 0.045f * sin(t * 5.2f + wavePh)).coerceIn(0.04f, 0.94f), 0.013f)
                }
                // Highlighted sunlit crest of the wind ripple right beside it.
                if (level < 2 && i % 2 == 0) {
                    line(pick(8, 6, 4), 0.011f, RIPPLE_LIT, 0.05f) { t ->
                        crest.at(Painter.mix(from, to, t), -1f, (sBase - 0.025f + 0.045f * sin(t * 5.2f + wavePh)).coerceIn(0.03f, 0.92f), 0.015f)
                    }
                }
            }
        })
    }

    /** A thin stroke that lies on the ground along [at]. */
    private inline fun FoliageBuilder.line(steps: Int, wide: Float, c: FloatArray, ink: Float, at: (Float) -> FloatArray) {
        var a = -1; var b = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps; val p = at(t); val w = wide * (0.12f + sin(t * PI.toFloat()).coerceAtLeast(0f))
            val l = vertex(p[0], p[1] + w * 0.4f, p[2] - w, c, ink); val r = vertex(p[0], p[1] - w * 0.2f, p[2] + w, c, ink)
            if (i > 0) { triangle(a, l, r); triangle(a, r, b) }
            a = l; b = r
        }
    }

    // --- the crescent spring ---

    private const val BEND = 3.4f
    private const val HALF = 0.92f

    /** A point of the crescent: [t] from tip to tip (-1 to 1), [k] from its inner to its outer shore (-1 to 1). The outer shore faces the viewer. */
    private fun shore(t: Float, k: Float, y: Float): FloatArray {
        val a = t * HALF; val wide = 1.24f * (1 - t * t).coerceAtLeast(0f).pow(0.6f)
        val r = BEND + k * wide + 0.06f * sin(t * 9)
        return floatArrayOf(sin(a) * r, y, cos(a) * r - BEND + 0.5f)
    }

    private val WATER = listOf(rgb(0x15508a), rgb(0x1f7d92), rgb(0x3fa98f), rgb(0xa8dcbc), rgb(0xf4ecd0))
    private val SHORE = floatArrayOf(0f, 0.42f, 0.72f, 0.92f, 1.03f)
    private val WET = rgb(0xc3a279)

    /** Azurite in the middle and malachite toward a pale rim, with ripples that follow the shore. */
    fun spring(b: ItemBuilder) = with(b) {
        foliage(FoliageBuilder().apply {
            val steps = pick(34, 24, 16, 9)
            // Damp sand around the water.
            band(steps, floatArrayOf(-1.42f, -1f, 1f, 1.42f), 0.018f) { n -> if (n == 0 || n == 3) FOOT to 0.04f else WET to 0.3f }
            val columns = SHORE.drop(1).reversed().map { -it } + SHORE.toList()
            band(steps, columns.toFloatArray(), 0.032f) { n -> val q = abs(n - 4); WATER[q] to floatArrayOf(0.72f, 0.55f, 0.36f, 0.14f, 0.05f)[q] }
            val foam = rgb(0xdcf2e2); val deep = rgb(0x0f3f74)
            for (i in 0 until pick(13, 10, 7, 3)) {
                val k = -0.74f + 1.5f * ((i * 0.618f) % 1f); val from = -0.75f + 1.1f * ((i * 0.37f) % 1f); val pale = i % 3 != 0
                line(pick(9, 7, 5, 3), 0.013f, if (pale) foam else deep, if (pale) 0.05f else 0.85f) { t -> shore(from + t * 0.42f, k, 0.042f) }
            }
        })
        val d = Dice(8209); val stones = intArrayOf(0xe9dcc0, 0xc7ab84, 0xf3ecdc, 0xb4aca0)
        solid(line = if (level < 2) 0.6f else 0f) {
            for (i in 0 until pick(20, 16, 11, 7)) {
                val t = d.range(-0.9f, 0.9f); val out = if (i % 3 == 0) -1.12f else 1.1f; val r = d.range(0.05f, 0.13f)
                val p = shore(t, out + d.range(-0.05f, 0.12f) * out, 0f); val tint = stones[i % stones.size]
                ball(p[0], r * 0.2f, p[2], r * 1.25f, r * 0.7f, r, pick(4, 3, 3, 2), pick(7, 6, 5, 4)) { up -> color(tint, 0.76f + 0.26f * up.coerceAtLeast(0f)) }
            }
        }
    }

    /** Strips side by side along the crescent, one vertex per entry of [across]. */
    private fun FoliageBuilder.band(steps: Int, across: FloatArray, y: Float, tint: (Int) -> Pair<FloatArray, Float>) {
        var last = IntArray(0)
        for (n in 0..steps) {
            val t = -1 + 2f * n / steps
            val now = IntArray(across.size) { k -> val p = shore(t, across[k], y); val (c, ink) = tint(k); vertex(p[0], p[1], p[2], c, ink, 0.97f + 0.06f * Noise.value(p[0] * 1.7f, 2f, p[2] * 1.7f)) }
            if (n > 0) for (k in 1 until across.size) { triangle(last[k - 1], last[k], now[k]); triangle(last[k - 1], now[k], now[k - 1]) }
            last = now
        }
    }

    // --- earth ---

    private const val CLAY = 0xd9b98a
    private const val POLE = 0x7d5a3e

    /** A watch tower in courses of rammed earth, with thin layers of reed between them and one worn corner. */
    fun beacon(b: ItemBuilder) = with(b) {
        val courses = pick(11, 9, 7, 5); val high = 2.75f; val d = Dice(8311)
        fun half(y: Float) = 1.12f - 0.4f * y / high
        solid(line = 0.8f) {
            for (i in 0 until courses) {
                val y0 = high * i / courses; val y1 = high * (i + 1) / courses; val m = (y0 + y1) / 2; val h = half(m) + d.range(-0.02f, 0.025f)
                color(if (i % 3 == 1) 0xcda777 else CLAY, d.range(0.93f, 1.05f))
                box(d.range(-0.015f, 0.015f), m, d.range(-0.015f, 0.015f), h, (y1 - y0) / 2 * 0.97f, h, d.range(-0.012f, 0.012f))
            }
            // The parapet, broken on one side.
            val top = half(high)
            for (side in 0 until 4) for (k in -1..1) {
                if (side == 1 && k >= 0 || side == 0 && k == 1) continue
                val a = side * TURN / 4; val low = if (k == 0) 0.1f else 0.2f + 0.05f * ((side + k) and 1)
                color(CLAY, 0.98f)
                box(cos(a) * (top - 0.09f) - sin(a) * k * top * 0.68f, high + low, sin(a) * (top - 0.09f) + cos(a) * k * top * 0.68f, 0.09f, low, top * 0.31f, -a)
            }
        }
        if (level < 3) solid(line = 0f) {
            for (i in 1 until courses step 2) { val y = high * i / courses; val h = half(y) + 0.03f; color(0x9a7a50); box(0f, y, 0f, h, 0.022f, h) }
        }
        solid(line = if (level < 2) 0.6f else 0f) {
            color(POLE)
            // Ends of the beams that hold the floors.
            for (y in floatArrayOf(1.3f, 2.2f)) for (k in -1..1) for (z in floatArrayOf(-1f, 1f)) if (level < 3) box(k * 0.42f, y, z * (half(y) + 0.08f), 0.035f, 0.035f, 0.13f)
            // The door, up a ladder.
            color(0x5a3c2a); box(0.12f, 1.02f, half(1f) + 0.012f, 0.2f, 0.34f, 0.03f)
            color(0xb4472c); box(0.12f, 1.4f, half(1.4f) + 0.03f, 0.27f, 0.045f, 0.05f)
            if (level < 3) {
                color(0x8f6a48)
                for (x in floatArrayOf(-0.04f, 0.28f)) tube(floatArrayOf(x, -0.05f, 1.55f, x, 0.72f, half(0.7f) + 0.07f), 2, pick(5, 4, 4)) { 0.024f }
                for (k in 1..pick(5, 5, 3)) { val t = k / (pick(5, 5, 3) + 1f); box(0.12f, -0.05f + 0.77f * t, Painter.mix(1.55f, half(0.7f) + 0.07f, t), 0.17f, 0.015f, 0.018f) }
            }
        }
        // Sand has drifted against the walls.
        solid(line = 0f) {
            for ((x, z, r) in listOf(Triple(-0.95f, 0.75f, 0.72f), Triple(0.95f, -0.6f, 0.7f))) ball(x, -0.02f, z, r, r * 0.42f, r * 0.8f, pick(6, 5, 4, 3), pick(14, 11, 8, 6)) { up -> blend(FOOT, LIT, up.coerceIn(0f, 1f)).let { color(it[0], it[1], it[2]) } }
        }
    }

    // --- the painted grotto ---

    private const val FACE = 1.02f
    private val AZURE = rgb(0x24609c); private val JADE = rgb(0x3c9a80); private val RED = rgb(0xc4472c); private val WHITE = rgb(0xf8efdc); private val BLACK = rgb(0x33262a); private val GILT = rgb(0xdcae48)

    /** A cliff of layered sand with three arched niches. Their walls are painted with flowers, clouds and bands. */
    fun grotto(b: ItemBuilder) = with(b) {
        val rows = floatArrayOf(2.75f, 2.72f, 2.5f, 2.1f, 1.62f, 1.1f, 0.55f, 0.08f, -0.12f, -0.12f)
        val wide = floatArrayOf(0f, 0.62f, 0.84f, 0.93f, 0.96f, 0.98f, 1.01f, 1.05f, 1.07f, 0f)
        solid(shade = 0.8f) {
            val first = vertexCount
            lathe(rows.size, pick(40, 30, 20, 12), { n, s -> color(if (n % 3 == 1) 0xcfa877 else if (n % 3 == 2) 0xdfc194 else 0xe6cda2, 0.95f + 0.08f * Noise.value(n * 1.3f, s * 0.7f, 2f)) }) { n, a ->
                // Nearly a box, so that the front is flat enough to paint on. The top waves like a worn cliff.
                val c = cos(a); val s = sin(a); val q = (abs(c).pow(5f) + abs(s).pow(5f)).pow(-0.2f) * wide[n]
                val crest = if (n < 3) 0.2f * sin(c * q * 3.1f + 0.7f) - 0.12f * abs(c * q) else 0f
                floatArrayOf(c * q * 2.22f, rows[n] + crest, -s * q * 0.94f)
            }
            if (level < 3) roughen(first, 2.6f, 0.13f)
        }
        val panel = FoliageBuilder()
        niche(panel, 0f, 0.14f, 0.56f, 1.72f, 0)
        niche(panel, -1.38f, 0.62f, 0.36f, 1.12f, 1)
        niche(panel, 1.38f, 0.62f, 0.36f, 1.12f, 2)
        foliage(panel)
        solid(line = 0.8f) {
            // Timber that frames the middle, and its small roof.
            color(TIMBER)
            for (x in floatArrayOf(-0.74f, 0.74f)) column(x, -0.08f, 2.02f, FACE + 0.2f, 0.06f, 0.055f, pick(8, 6, 5, 4))
            box(0f, 2.02f, FACE + 0.18f, 0.94f, 0.065f, 0.07f)
            color(0x8a4a30); box(0f, 0.04f, FACE + 0.12f, 0.95f, 0.07f, 0.27f)
        }
        solid(dark = 0.05f, line = 0.8f) {
            // A hair apart, so that the outlines of two tiles do not become one.
            val tiles = pick(14, 10, 7, 4)
            for (i in 0 until tiles) {
                val x = -1.12f + 2.24f * (i + 0.5f) / tiles; val lift = 0.1f * (x / 1.12f).pow(2)
                color(if (i % 2 == 0) TILE else TILE_LIGHT)
                sloped(x, 2.42f + lift, FACE - 0.18f, 2.1f + lift * 1.5f, FACE + 0.46f, 1.1f / tiles, 0.045f)
            }
        }
        // Ledges and posts in front of the side niches.
        if (level < 3) solid(line = if (level < 2) 0.6f else 0f) {
            for (x in floatArrayOf(-1.38f, 1.38f)) {
                color(0x9a6a44); box(x, 0.56f, FACE + 0.12f, 0.46f, 0.03f, 0.18f)
                color(TIMBER); for (k in -1..1) box(x + k * 0.42f, 0.74f, FACE + 0.27f, 0.018f, 0.17f, 0.018f)
                box(x, 0.9f, FACE + 0.27f, 0.45f, 0.02f, 0.022f)
            }
        }
    }

    /** A slab from (y0, z0) down to (y1, z1), [half] wide to each side of [x]. */
    private fun MeshBuffer.sloped(x: Float, y0: Float, z0: Float, y1: Float, z1: Float, half: Float, thick: Float) {
        fun p(side: Int, end: Int, up: Int) = vertex(x + side * half, (if (end == 0) y0 else y1) + up * thick, if (end == 0) z0 else z1)
        fun face(a: Int, b: Int, c: Int, d: Int) { triangle(a, b, c); triangle(a, c, d) }
        face(p(-1, 0, 1), p(-1, 1, 1), p(1, 1, 1), p(1, 0, 1)); face(p(-1, 1, 1), p(-1, 1, 0), p(1, 1, 0), p(1, 1, 1))
        face(p(-1, 0, 0), p(1, 0, 0), p(1, 1, 0), p(-1, 1, 0)); face(p(-1, 0, 1), p(1, 0, 1), p(1, 0, 0), p(-1, 0, 0))
        face(p(-1, 0, 1), p(-1, 0, 0), p(-1, 1, 0), p(-1, 1, 1)); face(p(1, 0, 1), p(1, 1, 1), p(1, 1, 0), p(1, 0, 0))
    }

    /** The painted wall of a niche: an arch in bands around a dark blue field with a round flower and clouds. */
    private fun ItemBuilder.niche(out: FoliageBuilder, x: Float, y: Float, half: Float, high: Float, kind: Int) {
        val steps = pick(16, 12, 8, 5)
        var z = FACE + 0.035f
        /** An arch of half width [w], closed at the foot, one step in front of the last one. */
        fun arch(w: Float, foot: Float, c: FloatArray, low: FloatArray, ink: Float) = with(out) {
            val spring = y + high - half; z += 0.007f
            val middle = vertex(x, spring, z, blend(c, low, 0.4f), ink)
            val edge = ArrayList<Int>()
            edge.add(vertex(x + w, y + foot, z, low, ink))
            for (i in 0..steps) { val a = PI.toFloat() * i / steps; edge.add(vertex(x + cos(a) * w, spring + sin(a).coerceAtLeast(0f).pow(0.85f) * w * 1.12f, z, c, ink)) }
            edge.add(vertex(x - w, y + foot, z, low, ink))
            for (i in 0 until edge.size) triangle(middle, edge[i], edge[(i + 1) % edge.size])
        }
        arch(half * 1.2f, 0f, RED, RED, 0.6f)
        arch(half * 1.09f, 0f, WHITE, WHITE, 0.05f)
        arch(half * 1.01f, 0f, JADE, JADE, 0.45f)
        // Deep blue above and earth red below, like an old wall in lamplight.
        arch(half * 0.88f, 0f, blend(AZURE, BLACK, 0.35f), if (kind == 0) blend(RED, BLACK, 0.3f) else blend(JADE, BLACK, 0.35f), 0.85f)
        if (level == 3) return
        val cy = y + high - half * 0.95f
        fun flower(fy: Float, r: Float) = with(out) {
            z += 0.007f
            for ((n, ring) in listOf(WHITE to JADE, RED to GILT, WHITE to AZURE, GILT to RED).withIndex()) {
                val q = r * (1 - n * 0.24f)
                bloom(x, fy, z + n * 0.006f, 0f, 0f, 1f, q, n * 0.4f, pick(12, 9, 7) - n, ring.second, ring.first, 0.75f - n * 0.1f, 0.08f + n * 0.12f, 0.95f, 0f, full = level < 2)
            }
            z += 0.02f
        }
        flower(cy, half * 0.62f)
        // Ribbons of cloud, and a row of petals at the foot.
        for (i in 0 until pick(5, 4, 2)) {
            val side = if (i % 2 == 0) 1f else -1f; val by = y + high * (0.17f + 0.085f * i); val c = listOf(GILT, JADE, WHITE)[i % 3]
            var a = -1; var b = -1
            for (n in 0..pick(8, 6, 4)) {
                val t = n / pick(8f, 6f, 4f); val w = high * 0.014f * (0.3f + sin(t * PI.toFloat()).coerceAtLeast(0f)); val px = x + side * half * (0.76f - 1.35f * t); val py = by + sin(t * 7f + i) * high * 0.026f
                val l = out.vertex(px, py + w, z, c, 0.15f); val r = out.vertex(px, py - w, z, blend(c, BLACK, 0.2f), 0.35f)
                if (n > 0) { out.triangle(a, b, r); out.triangle(a, r, l) }
                a = l; b = r
            }
        }
        for (i in 0 until pick(9, 7, 5)) {
            val px = x + half * 0.8f * (-1 + 2f * (i + 0.5f) / pick(9, 7, 5)); val w = half * 0.8f / pick(9, 7, 5)
            val l = out.vertex(px - w, y, z, if (i % 2 == 0) JADE else GILT, 0.4f); val r = out.vertex(px + w, y, z, if (i % 2 == 0) JADE else GILT, 0.4f)
            out.triangle(l, r, out.vertex(px, y + high * 0.085f, z, WHITE, 0.05f))
        }
    }
}
