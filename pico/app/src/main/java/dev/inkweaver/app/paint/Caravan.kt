package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.FoliageBuilder.Companion.blend
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What travels through the painted desert or was left behind there: camels, bundles, a fire, an old cart and banners. */
internal object Caravan {
    private const val TURN = 2 * PI.toFloat()
    private fun rgb(c: Int) = Painter.rgb(c)

    private const val FUR = 0xc69660
    private const val MANE = 0x86583a

    /** A camel with two humps that looks toward local +x. It lies down (0), or stands with a load (1). */
    fun camel(b: ItemBuilder, variant: Int) = with(b) {
        val lies = variant == 0; val y = if (lies) 0.46f else 1.28f
        val rings = pick(9, 7, 5, 4); val sides = pick(14, 11, 8, 6); val round = pick(9, 7, 5, 4)
        solid {
            color(FUR); ball(0f, y, 0f, 0.86f, 0.42f, 0.4f, rings, sides)
            for (x in floatArrayOf(-0.34f, 0.34f)) ball(x, y + 0.42f, 0f, 0.24f, 0.4f, 0.21f, rings, sides) { up -> color(if (up > 0.45f) MANE else FUR) }
            // The neck swings down from the chest and up to the head.
            color(FUR)
            tube(floatArrayOf(0.58f, y + 0.02f, 0f, 0.95f, y - 0.1f, 0.02f, 1.2f, y + 0.22f, 0.04f, 1.18f, y + 0.72f, 0.05f), pick(12, 8, 5, 3), round) { 0.25f - 0.14f * it }
            ball(1.24f, y + 0.8f, 0.05f, 0.17f, 0.14f, 0.12f, pick(6, 5, 4, 3), round)
            color(0xd8b080); ball(1.4f, y + 0.74f, 0.055f, 0.13f, 0.09f, 0.085f, pick(6, 5, 4, 3), round)
        }
        solid(line = if (level < 2) 0.7f else 0f) {
            color(MANE)
            if (level < 3) {
                // Beard and forelock.
                tube(floatArrayOf(0.86f, y - 0.24f, 0f, 1.14f, y - 0.1f, 0.03f, 1.32f, y + 0.24f, 0.04f, 1.27f, y + 0.6f, 0.05f), pick(9, 6, 4), pick(6, 5, 4)) { 0.075f }
                ball(1.18f, y + 0.94f, 0.05f, 0.12f, 0.07f, 0.09f, 3, round)
                for (z in floatArrayOf(-0.06f, 0.16f)) ball(1.12f, y + 0.92f, z, 0.03f, 0.07f, 0.03f, 3, 4)
                tube(floatArrayOf(-0.8f, y + 0.08f, 0f, -0.98f, y - 0.14f, 0.05f, -0.97f, y - 0.46f, 0.08f), pick(6, 4, 3), 4) { 0.03f + 0.022f * it }
            }
            color(FUR, 0.93f)
            if (lies) {
                // Folded legs.
                for (z in floatArrayOf(-0.3f, 0.3f)) {
                    tube(floatArrayOf(0.42f, 0.32f, z, 0.66f, 0.12f, z * 1.2f, 0.22f, 0.07f, z * 1.25f), pick(8, 6, 4, 2), pick(7, 6, 5, 3)) { 0.12f - 0.05f * it }
                    tube(floatArrayOf(-0.4f, 0.34f, z, -0.24f, 0.13f, z * 1.35f, -0.72f, 0.07f, z * 1.3f), pick(8, 6, 4, 2), pick(7, 6, 5, 3)) { 0.15f - 0.08f * it }
                }
            } else for ((n, x) in floatArrayOf(0.5f, -0.52f).withIndex()) for (z in floatArrayOf(-0.2f, 0.2f)) {
                val step = (if (z > 0) 0.09f else -0.07f) * if (n == 0) 1 else -1
                tube(floatArrayOf(x, y - 0.12f, z, x + step * 0.3f + 0.05f, 0.66f, z, x + step, 0.34f, z, x + step, 0.03f, z), pick(9, 7, 5, 2), pick(7, 6, 5, 3)) { 0.15f - 0.09f * it + if (it > 0.93f) 0.045f else 0f }
            }
        }
        // A woven cloth over the back, with a border and tassels.
        solid(dark = 0.05f, line = if (level < 2) 0.7f else 0f) {
            for (s in floatArrayOf(-1f, 1f)) {
                val n = pick(4, 3, 2, 1)
                /** A strip from x0 to x1 that hangs from the back, [low] of the way down and [out] metres off the fur. */
                fun drape(x0: Float, x1: Float, from: Float, low: Float, tint: Int, out: Float) {
                    color(tint)
                    fun at(x: Float, i: Int): Int { val a = (from + (low - from) * i / n) * 1.32f; return vertex(x, y - 0.02f + cos(a) * (0.42f + out), s * sin(a) * (0.41f + out)) }
                    for (i in 0 until n) {
                        val p = at(x0, i); val q = at(x1, i); val r = at(x1, i + 1); val t = at(x0, i + 1)
                        if (s > 0) { triangle(p, r, q); triangle(p, t, r) } else { triangle(p, q, r); triangle(p, r, t) }
                    }
                }
                drape(-0.62f, 0.6f, 0f, 1.05f, 0xf0dfb8, 0.03f)
                drape(-0.58f, 0.56f, 0f, 1f, 0xc23f2a, 0.04f)
                if (level < 3) { drape(-0.16f, 0.14f, 0f, 0.9f, 0x23609a, 0.05f); drape(-0.09f, 0.07f, 0.25f, 0.8f, 0xe0b048, 0.056f) }
            }
        }
        if (!lies) solid(line = 0.7f) {
            for (s in floatArrayOf(-1f, 1f)) { roll(round, 0f, y - 0.02f, s * 0.53f, 0.42f, 0.17f, 0x2f7f86, 0xe7cf98); if (level < 3) roll(round, 0f, y + 0.28f, s * 0.42f, 0.36f, 0.12f, 0xd98a3a, 0x9c3524) }
        }
        if (level < 2) solid(line = 0f) {
            color(0x241a18); for (z in floatArrayOf(-0.075f, 0.175f)) dot(1.3f, y + 0.84f, z, 0.022f)
            color(0xc23f2a); tube(floatArrayOf(1.3f, y + 0.66f, -0.05f, 1.33f, y + 0.84f, -0.045f), 1, 4) { 0.012f }; tube(floatArrayOf(1.3f, y + 0.66f, 0.15f, 1.33f, y + 0.84f, 0.145f), 1, 4) { 0.012f }
        }
    }

    /** A rolled carpet along x with bands of a second colour and pale ends. */
    private fun MeshBuffer.roll(sides: Int, x: Float, y: Float, z: Float, half: Float, r: Float, body: Int, band: Int, yaw: Float = 0f) {
        val last = ROLL.size - 1
        lathe(ROLL.size, sides, { n, _ -> color(if (n == 0 || n == last) 0xf0dfb8 else if (n in 2..3 || n in 8..9) band else body) }) { n, a ->
            val q = if (n == 0 || n == last) 0f else r * if (n == 4 || n == 7) 1.03f else 1f; val along = ROLL[n] * half
            floatArrayOf(x + cos(yaw) * along + sin(yaw) * cos(a) * q, y + sin(a) * q, z - sin(yaw) * along + cos(yaw) * cos(a) * q)
        }
    }

    private val ROLL = floatArrayOf(-1f, -1f, -0.82f, -0.82f, -0.62f, -0.62f, 0.62f, 0.62f, 0.82f, 0.82f, 1f, 1f)

    /** Carpets, a chest and a sack that were taken off a camel. */
    fun bundle(b: ItemBuilder) = with(b) {
        val sides = pick(12, 9, 7, 5)
        solid(line = 0.8f) {
            roll(sides, 0f, 0.13f, 0.16f, 0.46f, 0.14f, 0xc23f2a, 0xe7c069)
            roll(sides, 0.03f, 0.13f, -0.13f, 0.44f, 0.14f, 0x23609a, 0xf0dfb8, 0.06f)
            roll(sides, -0.02f, 0.36f, 0.02f, 0.42f, 0.13f, 0x2f8a78, 0xd9822f, -0.05f)
        }
        solid(line = if (level < 2) 0.7f else 0f) {
            for ((n, h) in floatArrayOf(0.16f, 0.1f).withIndex()) ball(0.2f - n * 0.02f, 0.16f + n * 0.17f, 0.4f, 0.17f - n * 0.09f, h, 0.14f - n * 0.07f, pick(6, 5, 4, 2), pick(10, 8, 6, 4)) { up -> color(0xd9c094, 0.86f + 0.16f * up) }
            if (level < 3) { color(0x8f3a28); ball(0.18f, 0.29f, 0.4f, 0.075f, 0.02f, 0.065f, 3, pick(8, 7, 5)) }
        }
    }

    /** Sticks that burn inside a ring of stones. */
    fun campfire(b: ItemBuilder) = with(b) {
        val d = Dice(8419); val stones = pick(9, 9, 7, 5)
        solid(line = if (level < 2) 0.6f else 0f) {
            for (i in 0 until stones) { val a = i * TURN / stones; val r = d.range(0.05f, 0.075f); ball(cos(a) * 0.32f, r * 0.4f, sin(a) * 0.32f, r * 1.2f, r, r, pick(4, 3, 3, 2), pick(7, 6, 5, 4)) { up -> color(if (i % 2 == 0) 0xb9aa94 else 0x8f7f70, 0.8f + 0.2f * up) } }
            color(0x5a3a28)
            for (i in 0 until pick(5, 4, 3, 2)) { val a = i * 1.26f + 0.3f; tube(floatArrayOf(cos(a) * 0.25f, 0.03f, sin(a) * 0.25f, -cos(a) * 0.04f, 0.2f, -sin(a) * 0.04f), 1, pick(5, 4, 3, 3)) { 0.026f } }
        }
        foliage(FoliageBuilder().apply {
            for (i in 0 until pick(11, 8, 6, 4)) {
                val a = i * 2.4f; val r = 0.1f * (i % 3) / 2; val inner = i % 2 == 0; val h = d.range(0.26f, 0.5f) * (1.1f - r * 3)
                blade(cos(a) * r, 0.05f, sin(a) * r, a + 1f, h, d.range(0.02f, 0.09f), d.range(0.09f, 0.14f), rgb(if (inner) 0xffd76a else 0xe8622c), rgb(if (inner) 0xfff2b8 else 0xd03a24), if (inner) 0.1f else 0.55f, level < 2, a + 1.3f)
            }
        })
    }

    /** Turns everything from vertex [first] on around x and z, as if one wheel had sunk into the sand. */
    private fun MeshBuffer.sink(first: Int, roll: Float, pitch: Float, down: Float) {
        val p = positions.data; val cr = cos(roll); val sr = sin(roll); val cp = cos(pitch); val sp = sin(pitch)
        for (i in first * 3 until vertexCount * 3 step 3) {
            val y = p[i + 1] * cr - p[i + 2] * sr; val z = p[i + 1] * sr + p[i + 2] * cr; val x = p[i]
            p[i] = x * cp - y * sp; p[i + 1] = x * sp + y * cp - down; p[i + 2] = z
        }
    }

    /** An old cart with two high wheels, one of them deep in the sand. Its shafts point along +x. */
    fun cart(b: ItemBuilder) = with(b) {
        fun MeshBuffer.sunk(fill: MeshBuffer.() -> Unit) { val first = vertexCount; fill(); sink(first, 0.17f, -0.12f, 0.16f) }
        val r = 0.66f
        solid(line = 0.8f) {
            sunk {
                val planks = pick(7, 5, 4, 3)
                for (i in 0 until planks) { color(if (i % 2 == 0) 0xa87b50 else 0x8f6642); box(-0.12f, r + 0.1f, -0.42f + 0.84f * (i + 0.5f) / planks, 0.78f, 0.028f, 0.42f / planks * 0.94f) }
                color(0x7a5236)
                for (z in floatArrayOf(-0.44f, 0.44f)) {
                    tube(floatArrayOf(-0.9f, r + 0.06f, z, 0.5f, r + 0.05f, z, 1.15f, r - 0.02f, z * 0.8f, 1.62f, r + 0.02f, z * 0.72f), pick(9, 6, 4, 2), pick(7, 5, 4, 3)) { 0.042f }
                    box(-0.12f, r + 0.42f, z, 0.76f, 0.025f, 0.025f)
                }
                color(0x5e3e2a); box(-0.05f, r, 0f, 0.045f, 0.045f, 0.68f)
            }
        }
        solid(line = if (level < 2) 0.7f else 0f) {
            sunk {
                color(0x8a5f3e)
                if (level < 3) for (z in floatArrayOf(-0.44f, 0.44f)) for (k in 0 until pick(6, 5, 3)) box(-0.8f + 1.36f * k / (pick(6, 5, 3) - 1), r + 0.27f, z, 0.02f, 0.16f, 0.02f)
                for (z in floatArrayOf(-0.62f, 0.62f)) {
                    val spokes = pick(12, 9, 6, 4); val rim = pick(24, 18, 12, 8); val cx = -0.05f
                    for (i in 0 until spokes / 2) { val a = i * TURN / spokes; color(0x9a6c46); box(cx, r, z, r * 0.95f, 0.02f, 0.02f, 0f, a) }
                    // The rim: four strips that close into a ring.
                    val at = Array(4) { k -> IntArray(rim) { i -> val a = i * TURN / rim; val q = if (k == 0 || k == 3) r - 0.045f else r + 0.045f; color(if (k == 1 || k == 2) 0x6b4630 else 0x8a5f3e); vertex(cx + cos(a) * q, r + sin(a) * q, z + if (k < 2) 0.04f else -0.04f) } }
                    for (k in 0..3) for (i in 0 until rim) { val j = (i + 1) % rim; val m = (k + 1) % 4; triangle(at[k][i], at[m][j], at[m][i]); triangle(at[k][i], at[k][j], at[m][j]) }
                    color(0xb4472c); ball(cx, r, z, 0.09f, 0.09f, 0.085f, pick(5, 4, 3, 2), pick(8, 7, 5, 4))
                }
            }
        }
        // The sand that holds it.
        solid(line = 0f) {
            for ((x, z, s) in listOf(Triple(-0.15f, 0.62f, 0.72f), Triple(-0.5f, -0.55f, 0.5f), Triple(1.35f, 0.3f, 0.36f))) ball(x, -0.03f, z, s, s * 0.36f, s * 0.62f, pick(6, 5, 4, 3), pick(14, 11, 8, 6)) { up -> blend(rgb(0xead9b2), Desert.LIT, up.coerceIn(0f, 1f)).let { color(it[0], it[1], it[2]) } }
        }
    }

    /** Cloth, border and a second band of a banner. */
    private val CLOTHS = listOf(intArrayOf(0xc43a28, 0xeec25a, 0xf6ead0), intArrayOf(0x1f5f9e, 0xf0dcae, 0xc43a28), intArrayOf(0x2f927c, 0xf2c25a, 0x23508a))

    /** A long banner that streams from the arm of a pole. The wind blows toward local +x. */
    fun banner(b: ItemBuilder, variant: Int) = with(b) {
        solid(line = 0.7f) {
            color(0x7a4a32); column(0f, -0.1f, 2.95f, 0f, 0.036f, 0.026f, pick(7, 6, 5, 4)); box(0.2f, 2.72f, 0f, 0.25f, 0.018f, 0.018f)
            color(GOLD); ball(0f, 3f, 0f, 0.055f, 0.075f, 0.055f, pick(5, 4, 3, 2), pick(8, 6, 5, 4))
        }
        val (body, edge, mark) = CLOTHS[variant].map(::rgb)
        foliage(FoliageBuilder().apply {
            val rows = pick(20, 14, 9, 5); val across = floatArrayOf(-1f, -0.8f, -0.8f, 0.8f, 0.8f, 1f); var last = IntArray(0)
            for (n in 0..rows) {
                val t = n.toFloat() / rows; val fold = sin(t * 8.5f + variant * 1.7f)
                val now = IntArray(across.size) { k ->
                    val w = across[k] * 0.19f * (1 - 0.35f * t); val c = if (k < 2 || k > 3) edge else if (((t * 5).toInt() and 1) == 1 && t < 0.8f) mark else body
                    // Folds that turn from the light are darker.
                    val gain = 0.92f + 0.17f * cos(t * 8.5f + variant * 1.7f)
                    vertex(0.23f + w * (1 - 0.35f * t) + 0.55f * t * t + 0.03f * fold * t, 2.7f - 1.85f * t + 0.24f * t * t + w * 0.75f * t, 0.16f * fold * t + 0.05f * w, c, (0.75f - Painter.luma(c) * 0.75f) + (1 - gain), gain)
                }
                if (n > 0) for (k in 0 until across.size step 2) { triangle(last[k], last[k + 1], now[k + 1]); triangle(last[k], now[k + 1], now[k]) }
                last = now
            }
        })
    }
}
