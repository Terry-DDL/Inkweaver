package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.StandingBrush.STONE_BASE
import dev.inkweaver.app.paint.StandingBrush.STONE_TOP
import dev.inkweaver.app.paint.StandingBrush.WOOD_CEDAR
import dev.inkweaver.app.paint.StandingBrush.WOOD_EAVE_SHADE
import dev.inkweaver.app.paint.StandingBrush.WOOD_LACQUER
import dev.inkweaver.app.paint.StandingBrush.WOOD_OCHRE
import dev.inkweaver.app.paint.StandingBrush.WOOD_WALNUT
import dev.inkweaver.app.paint.StandingBrush.eaveShadedColumn
import dev.inkweaver.app.paint.StandingBrush.shadedBox
import dev.inkweaver.app.paint.StandingBrush.shadedColumn
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What a scholar sets up in a garden: the guqin on its table, tea, incense, stone lantern, strange rock, gate and fence. */
internal object Garden {
    private const val TURN = 2 * PI.toFloat()
    private const val LACQUER = 0x6e2a1e
    private const val BRONZE = 0x5f7f68
    private const val GLOW = 0xffd98a
    private const val BAMBOO = 0xb89a56

    /** Seven strings over a long black and red lacquer body, the thirteen gold marks on its far edge. The right end is the head. */
    fun guqin(b: ItemBuilder) = with(b) {
        //                 head              neck             waist                              tail
        val x = floatArrayOf(0.625f, 0.62f, 0.5f, 0.46f, 0.4f, 0.34f, 0.0f, -0.24f, -0.29f, -0.34f, -0.58f, -0.6f)
        val w = floatArrayOf(0f, 0.095f, 0.098f, 0.078f, 0.078f, 0.108f, 0.1f, 0.092f, 0.076f, 0.086f, 0.078f, 0f)
        solid(dark = 0.25f, line = 0.7f) {
            lathe(x.size, pick(12, 10, 8, 6), { _, s -> color(if (s > pick(6, 5, 4, 3)) 0x33231f else LACQUER) }) { n, a ->
                // Flat below, arched above.
                val up = -sin(a)
                floatArrayOf(x[n], 0.052f + if (up > 0) up * 0.034f * (w[n] / 0.1f) else up * 0.018f, cos(a) * w[n])
            }
        }
        solid(line = 0f) {
            color(LACQUER); for (z in floatArrayOf(-0.05f, 0.05f)) for (px in floatArrayOf(-0.32f, 0.42f)) box(px, 0.018f, z, 0.02f, 0.02f, 0.016f)
            color(0x8a4a2a); box(0.505f, 0.094f, 0f, 0.008f, 0.01f, 0.084f)
        }
        if (level < 3) solid(shade = 0.35f, line = 0f) {
            color(0xe6d6b0)
            for (i in 0 until pick(7, 5, 4)) { val t = i / (pick(7, 5, 4) - 1f) - 0.5f; box(-0.04f, 0.103f, t * 0.125f, 0.545f, 0.001f, 0.0009f + 0.0002f * i) }
            if (level < 2) { color(GOLD); for (i in 0 until 13) { val u = i / 12f; dot(0.43f - 0.92f * u + 0.03f * sin(u * TURN), 0.09f, -0.078f, 0.0065f) } }
        }
        // A silk tassel hangs from the head.
        if (level < 2) solid(line = 0f) { color(0xc8372a); tube(floatArrayOf(0.6f, 0.06f, 0.1f, 0.61f, 0.0f, 0.125f, 0.6f, -0.1f, 0.12f, 0.605f, -0.2f, 0.125f), 5, 4) { 0.006f + 0.009f * it } }
    }

    /** Low table with inward curved legs. Its top is at [TABLE]. */
    fun table(b: ItemBuilder) = with(b) {
        solid(dark = 0.1f, line = 0.7f) {
            color(0x8a3b27); box(0f, TABLE - 0.02f, 0f, 0.78f, 0.02f, 0.25f)
            color(0x6e2c20); box(0f, TABLE - 0.065f, 0f, 0.7f, 0.028f, 0.215f)
        }
        if (level < 3) solid(dark = 0.1f, line = if (level < 2) 0.7f else 0f) {
            color(0x7a3323)
            for (sx in floatArrayOf(-1f, 1f)) for (sz in floatArrayOf(-1f, 1f))
                tube(floatArrayOf(sx * 0.67f, TABLE - 0.05f, sz * 0.19f, sx * 0.71f, 0.2f, sz * 0.22f, sx * 0.64f, 0.05f, sz * 0.19f, sx * 0.69f, 0f, sz * 0.21f), pick(6, 4, 2), pick(6, 5, 4)) { 0.036f - 0.012f * it }
        }
        if (level < 2) solid(line = 0f) { color(GOLD); for (z in floatArrayOf(-0.248f, 0.248f)) box(0f, TABLE - 0.02f, z, 0.76f, 0.005f, 0.005f) }
    }

    const val TABLE = 0.44f

    fun cushion(b: ItemBuilder) = with(b) {
        val sides = pick(16, 12, 9, 6)
        solid(line = 0.7f) {
            turned(0f, 0f, sides, floatArrayOf(0f, 0.13f, 0.12f, 0.145f, 0.25f, 0.135f, 0.32f, 0.08f, 0.3f, 0.02f, 0f, 0f)) { n, s -> color(if (n < 2) 0xe0b45a else if (n == 3) 0xe8c987 else if (s % 2 == 0) 0x2d5f96 else 0x3f7ab0) }
        }
    }

    /** Three-legged burner with a thread of smoke. */
    fun incense(b: ItemBuilder) = with(b) {
        val sides = pick(12, 9, 7, 5)
        solid(line = 0.6f) {
            turned(0f, 0f, sides, floatArrayOf(0f, 0.235f, 0.02f, 0.225f, 0.03f, 0.2f, 0.075f, 0.175f, 0.09f, 0.15f, 0.078f, 0.135f, 0.098f, 0.09f, 0.075f, 0.045f, 0f, 0.035f)) { n, _ -> if (n < 2) color(GOLD) else if (n == 4) color(0xb8a25a) else color(BRONZE) }
        }
        if (level < 3) solid(line = 0f) {
            color(BRONZE, 0.8f)
            for (i in 0..2) { val a = i * TURN / 3; tube(floatArrayOf(cos(a) * 0.06f, 0.06f, sin(a) * 0.06f, cos(a) * 0.085f, 0.03f, sin(a) * 0.085f, cos(a) * 0.08f, 0f, sin(a) * 0.08f), 2, 4) { 0.014f } }
        }
        if (level < 2) {
            val smoke = FoliageBuilder()
            val pale = Painter.rgb(0xf4efe4); var l = -1; var r = -1
            for (i in 0..12) {
                val t = i / 12f; val x = sin(t * 7f) * 0.07f * t; val z = cos(t * 5f) * 0.05f * t; val w = 0.006f + 0.012f * sin(t * 3.1f)
                val nl = smoke.vertex(x - w, 0.24f + t * 0.75f, z, pale, 0.25f); val nr = smoke.vertex(x + w, 0.24f + t * 0.75f, z, pale, 0.25f)
                if (i > 0) { smoke.triangle(l, r, nr); smoke.triangle(l, nr, nl) }
                l = nl; r = nr
            }
            foliage(smoke)
        }
    }

    /** Tray, pot and cups in blue and white. */
    fun tea(b: ItemBuilder) = with(b) {
        solid(line = 0.6f) { color(0x5a2f22); box(0f, 0.012f, 0f, 0.3f, 0.012f, 0.18f) }
        fun MeshBuffer.glaze(n: Int, s: Int) = color(if (n == 3) 0x2f5fa0 else if (n == 4 && s % 2 == 0) 0x7fa4d0 else 0xf4efe2)
        solid(line = 0.5f) {
            turned(-0.08f, 0f, pick(12, 9, 7, 5), floatArrayOf(0f, 0.19f, 0.016f, 0.18f, 0.02f, 0.165f, 0.055f, 0.155f, 0.09f, 0.105f, 0.06f, 0.035f, 0f, 0.024f)) { n, s -> glaze(n, s) }
            if (level < 3) {
                color(0xf4efe2)
                tube(floatArrayOf(0f, 0.08f, 0f, 0.05f, 0.1f, 0f, 0.075f, 0.155f, 0f), 3, 4) { 0.017f - 0.007f * it }
                tube(floatArrayOf(-0.16f, 0.14f, 0f, -0.215f, 0.15f, 0f, -0.215f, 0.08f, 0f, -0.16f, 0.07f, 0f), pick(6, 4, 3), 4) { 0.009f }
            }
        }
        solid(line = 0f) { for (i in 0 until pick(3, 3, 2, 2)) turned(0.15f + 0.07f * (i % 2), -0.1f + i * 0.1f, pick(8, 6, 5, 4), floatArrayOf(0f, 0.05f, 0.032f, 0.066f, 0.036f, 0.06f, 0.02f, 0.026f, 0f, 0.024f)) { n, _ -> color(if (n == 0) 0x9a7a3a else if (n == 2) 0x2f5fa0 else 0xf4efe2) } }
    }

    /** Six-sided stone lantern whose windows glow, with curved roof eaves and shadow beneath. */
    fun stoneLantern(b: ItemBuilder) = with(b) {
        val a0 = TURN / 12
        solid(Pigment.Gradient(0x6e8774, 0xd8cfb6, 0.9f)) {
            column(0f, -0.06f, 0.14f, 0f, 0.35f, 0.3f, 6, a0); column(0f, 0.14f, 0.24f, 0f, 0.22f, 0.15f, 6, a0)
            column(0f, 0.24f, 0.82f, 0f, 0.115f, 0.1f, pick(10, 8, 6, 5)); column(0f, 0.8f, 0.94f, 0f, 0.12f, 0.29f, 6, a0); column(0f, 0.94f, 1.0f, 0f, 0.3f, 0.3f, 6, a0)
        }
        solid(line = 0.6f) {
            if (level < 2) eaveShadedColumn(0f, 1f, 1.32f, 0f, 0.19f, 0.2f, 6, 0xd4cab0, 0x5c564a, shadowStart = 0.58f, footHex = 0xbfb59c, turn = a0)
            else shadedColumn(0f, 1f, 1.32f, 0f, 0.19f, 0.2f, 6, 0xcac0a6, 0x625c4e, a0)
        }
        solid(dark = -0.2f, shade = 0f, line = 0f) {
            color(GLOW)
            for (i in 0 until 6) { val a = i * TURN / 6; box(cos(a) * 0.168f, 1.16f, -sin(a) * 0.168f, 0.055f, 0.095f, 0.008f, a + TURN / 4) }
        }
        solid {
            // Sweeping stone roof with upturned corners and deep shaded underside.
            lathe(6, pick(12, 12, 6, 6), { n, s ->
                color(when (n) {
                    0, 1 -> 0x7e8d7e
                    2 -> if (s % 2 == 0) 0x9ca694 else 0xb4ba9f
                    3 -> 0xcac5ae
                    else -> 0x454a44
                })
            }) { n, a ->
                val corner = if (abs(cos(a * 3)) > 0.9f) 1f else 0.84f
                val r = floatArrayOf(0f, 0.06f, 0.21f, 0.44f * corner, 0.41f * corner, 0f)[n]
                floatArrayOf(cos(a) * r, floatArrayOf(1.56f, 1.55f, 1.44f, 1.34f + if (corner == 1f) 0.08f else 0f, 1.30f, 1.30f)[n], -sin(a) * r)
            }
            color(0x9ea896)
            turned(0f, 0f, pick(8, 6, 5, 4), floatArrayOf(0f, 1.78f, 0.05f, 1.7f, 0.075f, 1.63f, 0.045f, 1.57f, 0f, 1.53f))
        }
    }

    private val TAIHU_FOOT = Painter.rgb(0xd4c8b2)
    private val TAIHU_MID = Painter.rgb(0x889f9e)
    private val TAIHU_TOP = Painter.rgb(0x4b7486)
    private val TAIHU_CAVE = Painter.rgb(0x2f434e)
    private val TAIHU_MOSS = Painter.rgb(0x285644)

    /**
     * Lake Tai scholar's rock (*Taihushi*): slender eroded waist, overhanging cloud-like upper mass,
     * 2–3 pierced daylight holes framed by angular limestone ribs, and wrinkled chiseled faces.
     */
    fun scholarRock(b: ItemBuilder, variant: Int, seed: Long = 6401L + variant * 137L) = with(b) {
        val d = Dice(abs((seed * 2862933555777941757L + variant * 977L + 6401L) % 2_000_000_000L) + 13L)
        val flip = if ((Math.floorMod(seed + variant, 2L)) == 0L) 1f else -1f
        val yaw = d.range(-0.32f, 0.32f)
        val cy = cos(yaw); val sy = sin(yaw)
        fun rx(x: Float, z: Float) = x * cy + z * sy
        fun rz(x: Float, z: Float) = -x * sy + z * cy

        val totalH = d.range(2.22f, 2.58f)
        val browLean = flip * d.range(0.28f, 0.42f)
        val hole1Y = totalH * d.range(0.34f, 0.44f)
        val hole2Y = totalH * d.range(0.64f, 0.74f)

        // Asymmetric carved limestone piers framing 2–3 jagged pierced windows, crowned by craggy miniature peaks
        // (never a smooth rounded horseshoe loop).
        val leftRib = floatArrayOf(
            rx(-0.18f * flip, 0.02f), 0.14f, rz(-0.18f * flip, 0.02f),
            rx(-0.40f * flip, 0.06f), hole1Y - 0.06f, rz(-0.40f * flip, 0.06f),
            rx(-0.58f * flip, -0.04f), hole1Y + 0.24f, rz(-0.58f * flip, -0.04f),
            rx(-0.30f * flip, 0.05f), hole2Y - 0.08f, rz(-0.30f * flip, 0.05f),
            rx(-0.52f * flip, -0.03f), hole2Y + 0.20f, rz(-0.52f * flip, -0.03f),
            rx(browLean * 0.22f - 0.26f * flip, 0.02f), totalH * 0.96f, rz(browLean * 0.22f - 0.26f * flip, 0.02f),
        )
        val rightRib = floatArrayOf(
            rx(0.18f * flip, -0.02f), 0.14f, rz(0.18f * flip, -0.02f),
            rx(0.46f * flip, -0.05f), hole1Y - 0.04f, rz(0.46f * flip, -0.05f),
            rx(0.28f * flip, 0.06f), hole1Y + 0.28f, rz(0.28f * flip, 0.06f),
            rx(0.60f * flip, -0.03f), hole2Y + 0.06f, rz(0.60f * flip, -0.03f),
            rx(browLean * 1.18f, 0.02f), totalH * 0.88f, rz(browLean * 1.18f, 0.02f),
            rx(browLean * 0.45f, 0.0f), totalH, rz(browLean * 0.45f, 0.0f),
        )
        val bridgeY = (hole1Y + hole2Y) * 0.50f + d.range(-0.08f, 0.08f)
        val bridge = floatArrayOf(
            rx(-0.48f * flip, 0.02f), bridgeY - 0.09f, rz(-0.48f * flip, 0.02f),
            rx(-0.02f * flip, 0.07f), bridgeY + 0.04f, rz(-0.02f * flip, 0.07f),
            rx(0.48f * flip, -0.03f), bridgeY + 0.14f, rz(0.48f * flip, -0.03f),
        )
        // Angular cantilevered limestone shoulder jutting horizontally from the upper rock body.
        val cragOut = floatArrayOf(
            rx(-0.22f * flip, 0.01f), totalH * 0.72f, rz(-0.22f * flip, 0.01f),
            rx(browLean * 0.70f, -0.02f), totalH * 0.82f, rz(browLean * 0.70f, -0.02f),
            rx(browLean * 1.75f, 0.03f), totalH * 0.78f, rz(browLean * 1.75f, 0.03f),
        )

        val steps = pick(18, 13, 8, 5)
        val sides = pick(9, 7, 6, 5)
        val mossSpots = ArrayList<FloatArray>()

        fun MeshBuffer.paintTaihu(hFrac: Float, radEst: Float, seedOff: Float) {
            val h = hFrac.coerceIn(0f, 1f)
            val caveDepth = Painter.step(0.42f, 0.08f, radEst) * Painter.step(0.18f, 0.36f, h) * Painter.step(0.92f, 0.72f, h)
            val topBlend = Painter.step(0.12f, 0.86f, h)
            val vein = 0.5f + 0.5f * sin(h * 15f + seedOff)
            val fluteShade = Painter.step(0.55f, 0.12f, vein) * 0.32f
            fun ch(k: Int): Float {
                var col = Painter.mix(TAIHU_FOOT[k], TAIHU_MID[k], Painter.step(0.05f, 0.45f, h))
                col = Painter.mix(col, TAIHU_TOP[k], topBlend * 0.78f)
                col = Painter.mix(col, TAIHU_CAVE[k], (caveDepth * 0.65f + fluteShade).coerceIn(0f, 0.80f))
                return col.coerceIn(0f, 1f)
            }
            color(ch(0), ch(1), ch(2))
        }

        // Helper for an angular faceted limestone crag / summit peak fused into the pierced body.
        fun MeshBuffer.addCrag(
            cx: Float, baseY: Float, cz: Float, h: Float, rBot: Float, rTop: Float, leanX: Float, sTag: Long,
        ) {
            val rRings = pick(7, 5, 4, 3); val rSides = pick(9, 7, 6, 5)
            val tot = rRings + 2
            lathe(tot, rSides, { n, _ ->
                val hf = when (n) { 0 -> 1f; tot - 1 -> 0f; else -> 1f - (n - 1).toFloat() / (rRings - 1) }
                paintTaihu(((baseY + h * hf) / totalH).coerceIn(0f, 1f), 0.36f, (sTag % 17L).toFloat())
            }) { n, a ->
                when (n) {
                    0 -> floatArrayOf(cx + leanX, baseY + h, cz)
                    tot - 1 -> floatArrayOf(cx, baseY.coerceAtLeast(0f), cz)
                    else -> {
                        val u = (n - 1).toFloat() / (rRings - 1)
                        val hf = 1f - u
                        val facet = 0.72f + 0.48f * Noise.ridged(cos(a) * 2.4f + (sTag % 19L), sin(a) * 2.4f + hf * 1.8f, (sTag % 4000L).toInt(), 2)
                        val r = Painter.mix(rTop, rBot, u.pow(0.95f)) * facet
                        floatArrayOf(cx + leanX * hf + cos(a) * r, (baseY + h * hf).coerceAtLeast(0f), cz - sin(a) * r * 0.66f)
                    }
                }
            }
        }

        solid(dark = 0.06f, line = pick(0.68f, 0.56f, 0.42f, 0f)) {
            val first = vertexCount
            // Craggy weathered limestone foot (tapered stone base, not a flat pancake).
            addCrag(0f, 0f, 0f, h = 0.42f, rBot = 0.44f, rTop = 0.30f, leanX = -0.04f * flip, sTag = seed + 3L)
            val ribList = if (level < 3) listOf(leftRib, rightRib, bridge, cragOut) else listOf(leftRib, rightRib, bridge)
            for ((idx, strand) in ribList.withIndex()) {
                val rBase = when (idx) { 0, 1 -> 0.22f; 2 -> 0.14f; else -> 0.18f }
                val sSteps = if (idx < 2) steps else pick(10, 7, 5, 4)
                val sSides = if (idx < 2) sides else pick(8, 6, 5, 4)
                tube(strand, sSteps, sSides) { t ->
                    val hEst = when (idx) { 0, 1 -> (0.06f + 0.94f * t).coerceIn(0f, 1f); 2 -> (bridgeY / totalH).coerceIn(0f, 1f); else -> 0.80f }
                    val radEst = if (idx == 2) 0.14f else 0.30f + 0.14f * sin(t * PI.toFloat()).coerceAtLeast(0f)
                    paintTaihu(hEst, radEst, idx * 1.7f + (seed % 19L))
                    val swell = 0.66f + 0.48f * abs(sin(t * 7.8f + idx * 1.9f + variant))
                    val crown = if (idx < 2) (0.76f + 0.42f * Painter.step(0.40f, 0.84f, t)) * (1f - 0.55f * Painter.step(0.84f, 1f, t)) else (0.75f + 0.32f * sin(t * PI.toFloat()).coerceAtLeast(0f))
                    rBase * swell * crown
                }
            }
            // Craggy miniature-mountain peak spires crowning the upper rock (breaks the round loop silhouette!).
            addCrag(
                rx(browLean * 0.42f, 0f), totalH * 0.72f, rz(browLean * 0.42f, 0f),
                h = totalH * 0.36f, rBot = 0.34f, rTop = 0.06f, leanX = browLean * 0.25f, sTag = seed + 31L,
            )
            addCrag(
                rx(-0.34f * flip, 0.03f), totalH * 0.68f, rz(-0.34f * flip, 0.03f),
                h = totalH * 0.30f, rBot = 0.26f, rTop = 0.05f, leanX = -0.10f * flip, sTag = seed + 59L,
            )
            if (level < 2) {
                addCrag(
                    rx(browLean * 1.35f, -0.02f), totalH * 0.62f, rz(browLean * 1.35f, -0.02f),
                    h = totalH * 0.26f, rBot = 0.22f, rTop = 0.05f, leanX = browLean * 0.28f, sTag = seed + 89L,
                )
            }
            // Carve crisp angular Taihu wrinkles, vertical rain-chiseled flutes, and slab flattening.
            val p = positions.data
            val sOff = (seed % 991L).toFloat() * 0.19f
            for (v in first until vertexCount) {
                val k = v * 3
                var x = p[k]; var y = p[k + 1]; var z = p[k + 2]
                val hFrac = (y / totalH).coerceIn(0f, 1f)
                z *= 0.66f
                val ridge1 = Noise.ridged(x * 3.8f + sOff, y * 2.9f, (seed % 3000L).toInt(), 2)
                val ridge2 = Noise.value(x * 7.6f + sOff, y * 5.8f, z * 7.6f) - 0.5f
                val chisel = (ridge1 - 0.42f) * 0.22f + ridge2 * 0.09f
                val rad = max(sqrt(x * x + z * z), 1e-4f)
                if (y > 0.04f) {
                    x += (x / rad) * chisel + (Noise.value(y * 4.6f + sOff, x * 3.2f, 2f) - 0.5f) * 0.09f
                    z += (z / rad) * chisel * 0.65f
                }
                val r2 = x * x + z * z
                if (r2 > 0.92f * 0.92f) {
                    val sc = 0.92f / sqrt(r2)
                    x *= sc; z *= sc
                }
                y = y.coerceAtLeast(0f)
                p[k] = x; p[k + 1] = y; p[k + 2] = z

                if (level < 2 && hFrac > 0.55f && ridge1 > 0.76f && v % 19 == 0 && mossSpots.size < 14) {
                    mossSpots.add(floatArrayOf(x, y + 0.02f, z))
                }
            }
        }
        // Subtle grouped ink-moss dots on the upper weathered ledges.
        if (level < 2 && mossSpots.isNotEmpty()) {
            foliage(FoliageBuilder().apply {
                for (spot in mossSpots) {
                    for (m in 0 until pick(3, 2, 0, 0)) {
                        val a = d.range(0f, TURN)
                        val dist = d.range(0f, 0.07f)
                        val r = d.range(0.022f, 0.042f)
                        blade(
                            spot[0] + cos(a) * dist, spot[1] + d.range(-0.01f, 0.02f), spot[2] + sin(a) * dist,
                            a, r * 0.9f, r * 0.7f, r * 1.15f, TAIHU_MOSS, TAIHU_CAVE, 0.62f, false, a + 0.9f,
                        )
                    }
                }
            })
        }
    }

    /** Two pillars, a carved varied-timber beam and a curved tiled roof, with a glowing lantern on each side. */
    fun gate(b: ItemBuilder) = with(b) {
        solid { for (x in floatArrayOf(-1.2f, 1.2f)) shadedColumn(x, -0.08f, 0.22f, 0f, 0.21f, 0.17f, pick(8, 8, 6, 4), STONE_BASE, STONE_TOP) }
        solid(line = 0.9f) {
            val sides = pick(8, 7, 6, 4)
            for (x in floatArrayOf(-1.2f, 1.2f)) {
                if (level < 2) eaveShadedColumn(x, 0.2f, 2.5f, 0f, 0.105f, 0.095f, sides, WOOD_LACQUER, WOOD_EAVE_SHADE, shadowStart = 0.68f, footHex = WOOD_WALNUT)
                else shadedColumn(x, 0.2f, 2.5f, 0f, 0.105f, 0.095f, sides, WOOD_LACQUER, WOOD_EAVE_SHADE)
            }
            shadedBox(0f, 2.18f, 0f, 1.62f, 0.075f, 0.07f, WOOD_CEDAR, WOOD_OCHRE)
            shadedBox(0f, 2.42f, 0f, 1.5f, 0.12f, 0.055f, 0x3c7d99, 0x1a3b52)
            shadedBox(0f, 2.59f, 0f, 1.45f, 0.05f, 0.12f, WOOD_WALNUT, WOOD_EAVE_SHADE)
        }
        if (level < 2) solid(line = 0f) { color(GOLD); for (i in -3..3) dot(i * 0.4f, 2.42f, 0.06f, 0.045f); for (x in floatArrayOf(-1.62f, 1.62f)) dot(x, 2.18f, 0f, 0.085f) }
        solid(dark = 0.05f) { roof(2.6f, 1.48f, 0.64f, 4, pick(6, 4, 3, 2), pick(4, 3, 2, 1), TURN / 8, 1.05f, 0.54f, 0.7f, 0.36f) }
        // The lanterns hang from the ends of the beam.
        for (x in floatArrayOf(-0.72f, 0.72f)) solid(dark = -0.1f, shade = 0f, line = 0f) {
            ball(x, 1.72f, 0f, 0.17f, 0.2f, 0.17f, pick(5, 5, 4, 3), pick(8, 7, 6, 4)) { up -> val warm = 1 - up * up; color(Painter.mix(0.8f, 1f, warm), Painter.mix(0.22f, 0.66f, warm), Painter.mix(0.1f, 0.28f, warm)) }
            color(0x6d2a1c); column(x, 1.9f, 2.12f, 0f, 0.012f, 0.012f, 3); color(0xd8a243); column(x, 1.34f, 1.54f, 0f, 0.028f, 0.012f, pick(5, 4, 3, 3))
        }
    }

    /** A bamboo fence that has lost some of its stakes. */
    fun fence(b: ItemBuilder) = with(b) {
        val d = Dice(6101)
        solid(line = if (level < 2) 0.7f else 0f) {
            for (i in 0 until pick(15, 15, 9, 5)) {
                val u = i / (pick(15, 15, 9, 5) - 1f); val h = d.range(0.78f, 1.02f); val gone = i % 7 == 4
                color(BAMBOO, d.range(0.75f, 1.12f))
                val tilt = if (gone) 0.5f else d.range(-0.07f, 0.07f)
                box(-1.15f + 2.3f * u, h * (if (gone) 0.22f else 0.47f), d.range(-0.02f, 0.02f), 0.026f, h * if (gone) 0.25f else 0.5f, 0.02f, 0f, tilt)
            }
            color(0x8d6f3a)
            box(-0.2f, 0.72f, 0.035f, 1.05f, 0.022f, 0.02f, 0f, 0.015f); box(0.05f, 0.3f, 0.035f, 1.22f, 0.022f, 0.02f, 0f, -0.03f)
        }
    }

    /** Glazed store jars: tall blue and white, round celadon, and one that has fallen over. */
    fun jar(b: ItemBuilder, variant: Int) = with(b) {
        val sides = pick(14, 11, 8, 6)
        solid {
            val body = when (variant) {
                0 -> floatArrayOf(0f, 0.72f, 0.1f, 0.78f, 0.13f, 0.76f, 0.1f, 0.68f, 0.24f, 0.56f, 0.27f, 0.4f, 0.19f, 0.14f, 0.16f, -0.04f, 0f, -0.05f)
                1 -> floatArrayOf(0f, 0.46f, 0.14f, 0.54f, 0.17f, 0.52f, 0.15f, 0.46f, 0.32f, 0.34f, 0.34f, 0.22f, 0.24f, 0.05f, 0.2f, -0.04f, 0f, -0.05f)
                else -> floatArrayOf(0f, 0.68f, 0.09f, 0.74f, 0.12f, 0.72f, 0.09f, 0.64f, 0.23f, 0.54f, 0.26f, 0.38f, 0.18f, 0.13f, 0.12f, 0f, 0f, -0.02f)
            }
            fun tint(n: Int, s: Int) = when {
                n == 0 -> color(0x2b2522)
                variant == 0 -> color(if (n == 3 || n == 6) 0x2a559a else if (n in 4..5 && (s + n) % 2 == 0) 0x5f8fcc else 0xf2ecdc)
                variant == 1 -> color(if (n < 4) 0x5f9a80 else 0x8fc0a0)
                else -> color(if (n == 4) 0xd9a14e else 0x9a5432)
            }
            if (variant < 2) turned(0f, 0f, sides, body, ::tint)
            // Lying on its side along x, a little sunk in.
            else lathe(body.size / 2, sides, ::tint) { n, a -> floatArrayOf(body[n * 2 + 1] - 0.36f, 0.25f - sin(a) * body[n * 2], cos(a) * body[n * 2]) }
        }
    }
}
