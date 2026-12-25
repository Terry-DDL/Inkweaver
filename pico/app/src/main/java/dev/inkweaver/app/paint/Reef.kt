package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.Underwater.mixed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Larger things of the seabed: dark carved rock arches, pierced sea rocks, giant clams, fluted tube
 * sponges, and sunken columns (IW-67).
 */
internal object Reef {
    private const val TURN = 2 * PI.toFloat()

    private val DARK_INK = Painter.rgb(0x0c1d27)
    private val SLATE_DEEP = Painter.rgb(0x142f3c)
    private val SLATE_MID = Painter.rgb(0x214a56)
    private val SLATE_TOP = Painter.rgb(0x3b6c72)
    private val SEA_MOSS = Painter.rgb(0x1f594e)

    /**
     * A dramatic dark underwater rock arch with a main sea-gate opening and a smaller pierced side window,
     * chiseled strata, ink rock strokes, and small warm corals/anemones on its ledges.
     */
    fun arch(b: ItemBuilder, seed: Long = 8101L) = with(b) {
        val d = Dice(abs((seed * 2654435761L + 8101L) % 2_000_000_000L) + 11L)
        val asym = d.range(-0.22f, 0.22f)
        val crownH = d.range(2.28f, 2.58f)
        val span = d.range(1.48f, 1.72f)
        val lean = d.range(-0.18f, 0.18f)
        val sideSign = if (d.next() < 0.5f) 1f else -1f

        val mainSteps = pick(24, 16, 11, 7)
        val mainSides = pick(12, 9, 7, 5)
        val sideSteps = pick(12, 8, 6, 4)
        val sideSides = pick(9, 7, 5, 4)

        val archCtrl = floatArrayOf(
            -span * 1.02f, -0.25f, d.range(-0.15f, 0.15f),
            -span * 0.92f, crownH * 0.44f, 0.12f + lean * 0.4f,
            -span * 0.56f + asym * 0.3f, crownH * 0.88f, -0.06f,
            asym, crownH, -0.10f,
            span * 0.54f + asym * 0.2f, crownH * 0.84f, 0.04f,
            span * 0.88f, crownH * 0.38f, 0.14f - lean * 0.4f,
            span * 0.98f, -0.25f, d.range(-0.14f, 0.14f),
        )
        // Secondary buttress pier that splits off one side to carve a second pierced sea window.
        val buttressCtrl = floatArrayOf(
            sideSign * (span * 0.62f), -0.22f, 0.54f,
            sideSign * (span * 0.48f), crownH * 0.28f, 0.52f,
            sideSign * (span * 0.64f), crownH * 0.58f, 0.34f,
            sideSign * (span * 0.72f), crownH * 0.78f, 0.06f,
        )
        // Craggy pinnacle shoulder crowning the thicker pier.
        val cragCtrl = floatArrayOf(
            -sideSign * (span * 0.82f), crownH * 0.50f, -0.18f,
            -sideSign * (span * 0.72f), crownH * 0.86f, -0.14f,
            -sideSign * (span * 0.52f), crownH * 1.04f, -0.08f,
        )

        solid(dark = 0.22f, line = pick(0.75f, 0.65f, 0.5f, 0f)) {
            val first = vertexCount
            tube(archCtrl, mainSteps, mainSides) { t ->
                val mid = sin(t * PI.toFloat()).coerceAtLeast(0f)
                paintSeaRockRing(mid, t * 7.5f + asym * 3f, seed)
                val foot = (1f - mid).pow(1.4f) * 0.22f
                val swell = 0.09f * sin(t * 17f + asym * 5f)
                (0.46f + foot - 0.14f * mid + swell).coerceAtLeast(0.24f)
            }
            tube(buttressCtrl, sideSteps, sideSides) { t ->
                paintSeaRockRing(t * 0.78f, t * 6f + 1.4f, seed + 19L)
                0.34f - 0.11f * t + 0.04f * sin(t * 11f)
            }
            if (level < 3) {
                tube(cragCtrl, pick(8, 6, 4, 3), pick(8, 6, 5, 4)) { t ->
                    paintSeaRockRing(0.55f + t * 0.45f, t * 5f + 2.8f, seed + 37L)
                    0.34f * (1f - 0.58f * t) + 0.04f * sin(t * 9f)
                }
            }
            sculptDarkSeaRock(first, seed, strataFreq = 4.6f, rough = 0.26f)
        }

        // Ink texture strokes and small bright coral/anemone accents clinging to the dark rock.
        if (level < 3) {
            val fol = FoliageBuilder()
            val strokeCount = pick(42, 22, 10, 0)
            for (i in 0 until strokeCount) {
                val t = d.range(0.08f, 0.92f)
                val ang = PI.toFloat() * t
                val cx = -cos(ang) * span * 0.92f + asym * sin(ang)
                val cy = sin(ang) * crownH * 0.88f + d.range(-0.18f, 0.18f)
                if (cy < 0.12f) continue
                val cz = d.range(-0.28f, 0.34f)
                val len = d.range(0.18f, 0.42f)
                val w = d.range(0.014f, 0.028f)
                val tilt = d.range(-0.5f, 0.5f)
                val a = fol.vertex(cx - len * 0.5f, cy - len * 0.2f * tilt, cz + 0.16f, DARK_INK, 0.96f)
                val b0 = fol.vertex(cx, cy + w, cz + 0.22f, DARK_INK, 0.96f)
                val c = fol.vertex(cx + len * 0.5f, cy + len * 0.2f * tilt, cz + 0.16f, DARK_INK, 0.96f)
                val e = fol.vertex(cx, cy - w, cz + 0.22f, DARK_INK, 0.96f)
                fol.triangle(a, b0, c); fol.triangle(a, c, e)
            }
            // Bright coral-red and amber sea anemones tucked along the dark crown and side shelves.
            val anemCount = pick(7, 4, 2, 0)
            for (i in 0 until anemCount) {
                val a = PI.toFloat() * (0.16f + 0.68f * i / max(1, anemCount - 1))
                val x = -cos(a) * span * 0.90f + d.range(-0.12f, 0.12f)
                val y = sin(a) * crownH * 0.95f + 0.18f
                val z = d.range(-0.14f, 0.24f)
                Underwater.addAnemoneCrown(fol, d, x, y, z, r = d.range(0.11f, 0.18f), tall = d.range(0.08f, 0.14f), paletteIdx = i, tentacles = pick(12, 8, 6, 0))
            }
            foliage(fol)
        }

        // Small clustered warm coral cushions & tiny shelves along the crown ledges.
        if (level < 3) {
            solid(dark = -0.1f, line = 0f) {
                for (i in 0 until pick(12, 8, 4, 0)) {
                    val a = PI.toFloat() * (0.14f + 0.72f * i / pick(11, 7, 3, 1))
                    val r = d.range(0.08f, 0.17f)
                    val tint = intArrayOf(0xc84836, 0xe09644, 0xd86f86, 0x38887c)[i % 4]
                    val px = -cos(a) * span * 0.94f + asym * sin(a)
                    val py = sin(a) * crownH * 0.96f + 0.12f
                    val pz = d.range(-0.22f, 0.26f)
                    ball(px, py, pz, r * 1.25f, r * 0.68f, r, pick(4, 3, 2, 2), pick(7, 6, 5, 4)) { up ->
                        mixed(tint, 0xfff0d8, 0.08f + 0.36f * up.coerceAtLeast(0f))
                    }
                }
            }
        }
    }

    /**
     * Near dark pierced underwater rock (used for `WorldKind.ROCK` under water): 3-4 sculpted dark
     * stone ribs that part and rejoin around genuine open holes, with chiseled strata and coral accents.
     */
    fun piercedRock(b: ItemBuilder, variant: Int, seed: Long = 8419L + variant * 97L) = with(b) {
        val d = Dice(abs((seed * 1103515245L + variant * 7919L + 31L) % 2_000_000_000L) + 7L)
        val h = floatArrayOf(1.55f, 1.25f, 1.80f)[variant % 3] * d.range(0.92f, 1.12f)
        val w = floatArrayOf(0.95f, 1.18f, 0.85f)[variant % 3] * d.range(0.90f, 1.12f)
        val yaw = d.range(-0.45f, 0.45f)
        val cy = cos(yaw); val sy = sin(yaw)
        fun pt(lx: Float, ly: Float, lz: Float) = floatArrayOf(lx * cy + lz * sy, ly, -lx * sy + lz * cy)
        fun strand(vararg p: FloatArray): FloatArray {
            val out = FloatArray(p.size * 3)
            for (i in p.indices) { out[i * 3] = p[i][0]; out[i * 3 + 1] = p[i][1]; out[i * 3 + 2] = p[i][2] }
            return out
        }

        // Left & right carved pillars arching together over a central see-through hole, plus a cross-bridge.
        val sLeft = strand(
            pt(-w * 0.66f, -0.18f, 0.08f),
            pt(-w * 0.82f, h * 0.34f, -0.05f),
            pt(-w * 0.62f, h * 0.72f, 0.06f),
            pt(-w * 0.14f, h * 0.96f, -0.04f),
            pt(w * 0.22f, h, 0.02f),
        )
        val sRight = strand(
            pt(w * 0.62f, -0.18f, -0.06f),
            pt(w * 0.78f, h * 0.32f, 0.10f),
            pt(w * 0.56f, h * 0.70f, -0.04f),
            pt(w * 0.16f, h * 0.94f, 0.04f),
        )
        val sSpur = strand(
            pt(-w * 0.28f, -0.18f, 0.48f),
            pt(-w * 0.42f, h * 0.28f, 0.42f),
            pt(-w * 0.05f, h * 0.50f, 0.24f),
            pt(w * 0.48f, h * 0.48f, 0.08f),
        )
        val sCrown = strand(
            pt(-w * 0.54f, h * 0.56f, -0.16f),
            pt(-w * 0.42f, h * 0.88f, -0.10f),
            pt(-w * 0.22f, h * 1.06f, -0.04f),
        )

        val steps = pick(16, 11, 7, 5)
        val sides = pick(10, 8, 6, 5)
        solid(dark = 0.24f, line = pick(0.75f, 0.65f, 0.45f, 0f)) {
            val first = vertexCount
            tube(sLeft, steps, sides) { t ->
                paintSeaRockRing(t, t * 7f + variant, seed)
                (0.27f - 0.09f * t) * (0.82f + 0.26f * abs(sin(t * 8f + variant)))
            }
            tube(sRight, steps, sides) { t ->
                paintSeaRockRing(t * 0.92f, t * 6.5f + 1.2f, seed + 13L)
                (0.25f - 0.08f * t) * (0.82f + 0.24f * abs(sin(t * 7f + 1.2f)))
            }
            tube(sSpur, pick(10, 7, 5, 4), pick(8, 6, 5, 4)) { t ->
                paintSeaRockRing(t * 0.5f, t * 5f + 2.3f, seed + 29L)
                0.17f * (0.82f + 0.25f * sin(t * 6f))
            }
            if (level < 3) {
                tube(sCrown, pick(8, 6, 4, 3), pick(7, 6, 5, 4)) { t ->
                    paintSeaRockRing(0.6f + t * 0.4f, t * 4f + 3.1f, seed + 47L)
                    0.19f * (1f - 0.55f * t)
                }
            }
            sculptDarkSeaRock(first, seed, strataFreq = 5.4f, rough = 0.18f)
        }

        // Ink strokes + bright sea anemones clinging to the pierced dark rock.
        if (level < 3) {
            val fol = FoliageBuilder()
            for (i in 0 until pick(24, 12, 5, 0)) {
                val a = d.range(0f, TURN)
                val py = d.range(0.18f, h * 0.85f)
                val rad = w * d.range(0.32f, 0.68f)
                val px = cos(a) * rad; val pz = sin(a) * rad * 0.65f
                val l = d.range(0.12f, 0.28f); val th = d.range(0.012f, 0.022f)
                val v0 = fol.vertex(px - l * 0.5f, py - 0.03f, pz, DARK_INK, 0.95f)
                val v1 = fol.vertex(px, py + th, pz + 0.06f, DARK_INK, 0.95f)
                val v2 = fol.vertex(px + l * 0.5f, py + 0.03f, pz, DARK_INK, 0.95f)
                val v3 = fol.vertex(px, py - th, pz + 0.06f, DARK_INK, 0.95f)
                fol.triangle(v0, v1, v2); fol.triangle(v0, v2, v3)
            }
            for (k in 0 until pick(3, 2, 1, 0)) {
                val side = if (k % 2 == 0) -1f else 1f
                val ax = side * w * d.range(0.34f, 0.56f)
                val ay = h * d.range(0.42f, 0.78f)
                val az = d.range(0.06f, 0.24f)
                Underwater.addAnemoneCrown(fol, d, ax, ay, az, r = d.range(0.11f, 0.16f), tall = d.range(0.08f, 0.13f), paletteIdx = k + variant, tentacles = pick(11, 8, 6, 0))
            }
            foliage(fol)
        }
    }

    /** Dark indigo-slate mineral sea-rock shading along a sculpted stone pier or arch. */
    private fun MeshBuffer.paintSeaRockRing(hFrac: Float, strataPhase: Float, seed: Long) {
        val h = hFrac.coerceIn(0f, 1f)
        val strata = sin(strataPhase + (seed % 31L) * 0.2f)
        val crease = Painter.step(0.65f, -0.55f, strata)
        val moss = Painter.step(0.58f, 0.94f, h)
        fun ch(k: Int): Float {
            var col = Painter.mix(SLATE_DEEP[k], SLATE_MID[k], Painter.step(0.06f, 0.68f, h))
            col = Painter.mix(col, SLATE_TOP[k], moss * 0.52f)
            col = Painter.mix(col, SEA_MOSS[k], moss * 0.26f)
            col = Painter.mix(col, DARK_INK[k], crease * 0.55f)
            return col.coerceIn(0f, 1f)
        }
        color(ch(0), ch(1), ch(2))
    }

    /** Chiseled horizontal strata and angular roughness on every vertex from [first] on. */
    private fun MeshBuffer.sculptDarkSeaRock(first: Int, seed: Long, strataFreq: Float, rough: Float) {
        val p = positions.data
        val sOff = (seed % 997L).toFloat() * 0.13f
        for (k in first * 3 until vertexCount * 3 step 3) {
            val x = p[k]; val y = p[k + 1]; val z = p[k + 2]
            val n1 = Noise.value(x * 2.4f + sOff, y * 2.4f, z * 2.4f) - 0.5f
            val n2 = Noise.ridged(x * 2.9f + sOff, z * 2.9f + y * 1.4f, (seed % 5000L).toInt(), 2)
            val strata = sin(y * strataFreq + n1 * 2.2f)
            val dx = (n1 * rough + strata * rough * 0.28f)
            val dz = ((Noise.value(x * 2.4f + 7f, y * 2.4f, z * 2.4f + sOff) - 0.5f) * rough + strata * rough * 0.25f)
            val dy = (n2 - 0.5f) * rough * 0.35f
            p[k] = x + dx; p[k + 1] = y + dy; p[k + 2] = z + dz
        }
    }

    /** Two waved lips with an azure mantle between them. */
    fun clam(b: ItemBuilder) = with(b) {
        val waves = 5; val sides = pick(40, 30, 20, 10)
        //            heart         mantle                lip    outside
        val ring = floatArrayOf(0f, 0.35f, 0.72f, 0.93f, 1f, 0.86f, 0.55f, 0f)
        val high = floatArrayOf(0.2f, 0.26f, 0.4f, 0.4f, 0.47f, 0.3f, 0.05f, -0.06f)
        solid(line = 0.9f) {
            lathe(ring.size, sides, { n, s ->
                when (n) {
                    0 -> color(0x163a78); 1 -> color(0x2560b0); 2 -> mixed(0x2f86cc, 0x7fe0d8, if (s % 2 == 0) 0.9f else 0.1f)
                    3 -> color(0x2a4f8c); 4 -> color(0xfdf3e0); else -> mixed(0xc9ab8c, 0x8c6a5c, if (s % 4 < 2) 0f else 0.6f)
                }
            }) { n, a ->
                val fold = cos(a * waves * 2) * ring[n].pow(2)
                // Both lips stand high in the middle and meet at the hinge.
                val lip = 0.55f + 0.45f * abs(sin(a))
                val r = ring[n] * (1 + 0.07f * fold)
                floatArrayOf(cos(a) * 0.72f * r, high[n] * (if (n < 6) lip else 1f) + (if (n in 2..5) 0.055f * fold else 0f), -sin(a) * (0.42f + 0.06f * fold) * r)
            }
        }
    }

    /** Sculpted fluted coral/sponge tubes in a seeded cluster on a dark rock base, with anemones at the foot. */
    fun sponge(b: ItemBuilder, variant: Int, seed: Long = 8201L + variant * 29L) = with(b) {
        val d = Dice(abs((seed * 48271L + variant * 131L + 8201L) % 2_000_000_000L) + 5L)
        val deep = intArrayOf(0x52348a, 0xb26624, 0xa83a5a)[variant % 3]
        val pale = intArrayOf(0xd0b8f0, 0xffe49c, 0xffccd0)[variant % 3]
        solid(dark = -0.08f, line = pick(0.55f, 0.45f, 0f, 0f)) {
            // Dark rocky base anchoring the chimneys.
            val baseStart = vertexCount
            ball(0f, 0.06f, 0f, 0.34f, 0.14f, 0.32f, pick(3, 3, 2, 2), pick(8, 6, 5, 4)) { up ->
                mixed(0x16323e, 0x2f5e66, 0.3f + 0.6f * up.coerceAtLeast(0f))
            }
            roughen(baseStart, 4.5f, 0.07f)

            val count = pick(7, 6, 4, 3)
            for (i in 0 until count) {
                val a = i * 2.399f + d.range(-0.22f, 0.22f)
                val r = if (i == 0) 0f else d.range(0.11f, 0.25f)
                // Strong vertical hierarchy: one commanding cathedral chimney surrounded by staggered mid and low tubes.
                val h = when (i) {
                    0 -> d.range(1.38f, 1.66f)
                    1, 2 -> d.range(0.76f, 1.04f)
                    else -> d.range(0.32f, 0.62f)
                }
                val w = (if (i == 0) 0.105f else 0.076f) * d.range(0.88f, 1.12f)
                val lean = 0.20f * h
                val ring = floatArrayOf(0f, 0.56f, 0.78f, 1.12f, 0.94f, 0.78f, 0f)
                val at = floatArrayOf(0.68f, 0.74f, 0.99f, 1.0f, 0.84f, 0.0f, -0.05f)
                val sides = pick(9, 7, 6, 5)
                lathe(ring.size, sides, { n, s ->
                    val fluteShade = if (n in 3..5 && s % 2 == 0) 0.14f else 0f
                    if (n < 2) color(0x1a1426)
                    else mixed(deep, pale, (floatArrayOf(0f, 0f, 0.75f, 1f, 0.58f, 0.1f, 0f)[n] - fluteShade).coerceIn(0f, 1f))
                }) { n, q ->
                    val flute = if (n in 3..5) 1f + 0.09f * cos(q * (sides / 2)) else 1f
                    val bend = sin(at[n] * 2.2f) * 0.05f
                    floatArrayOf(
                        cos(a) * (r + lean * at[n] + bend) + cos(q) * w * ring[n] * flute,
                        at[n] * h,
                        sin(a) * (r + lean * at[n] + bend) - sin(q) * w * ring[n] * flute,
                    )
                }
            }
        }
        if (level < 2) {
            val fol = FoliageBuilder()
            for (k in 0..1) {
                val a = d.range(0f, TURN)
                Underwater.addAnemoneCrown(fol, d, cos(a) * 0.26f, 0.12f, sin(a) * 0.26f, r = 0.11f, tall = 0.08f, paletteIdx = variant + k, tentacles = pick(10, 7, 0, 0))
            }
            foliage(fol)
        }
    }

    /** Fluted columns: one still stands, one is broken off, one has fallen. */
    fun column(b: ItemBuilder, variant: Int) = with(b) {
        val sides = pick(24, 16, 12, 8)
        val high = floatArrayOf(2.1f, 0.95f, 1.7f)[variant]
        fun flute(s: Int) = if (level < 2 && s % 2 == 1) 0.91f else 1f
        solid(Pigment.Gradient(0x6f9a94, 0xe6dcc0, if (variant == 2) 0.7f else high)) {
            // Break, shaft with its flutes, moulding and foot.
            val r = floatArrayOf(0f, 0.2f, 0.24f, 0.27f, 0.36f, 0.38f, 0f); val y = floatArrayOf(1f, 1f, 0.93f, 0.16f / high, 0.13f / high, 0f, -0.05f)
            lathe(r.size, sides, { _, _ -> }) { n, a ->
                val s = (a / TURN * sides + 0.5f).toInt()
                val q = r[n] * if (n in 1..3) flute(s) else 1f
                val along = y[n] * high + if (n in 0..1) 0.1f * sin(a * 2 + variant) * (r[n] / 0.2f) else 0f
                if (variant < 2) floatArrayOf(cos(a) * q, along, -sin(a) * q)
                else floatArrayOf(along - high / 2, 0.24f - sin(a) * q, cos(a) * q)
            }
        }
        // Weed and small corals have settled on it.
        solid(dark = -0.1f, line = 0f) {
            for (i in 0 until pick(7, 5, 3, 2)) {
                val a = i * 2.4f; val u = 0.15f + 0.11f * i; val r = 0.07f + 0.02f * (i % 3)
                val tint = intArrayOf(0x5fa66a, 0xe07a5a, 0xe9b45c)[i % 3]
                if (variant < 2) ball(cos(a) * 0.25f, u * high, sin(a) * 0.25f, r, r, r, pick(3, 3, 2, 2), 5) { up -> mixed(tint, 0xffffff, 0.25f * up.coerceAtLeast(0f)) }
                else ball((u - 0.5f) * high, 0.45f, sin(a) * 0.1f, r, r * 0.8f, r, pick(3, 3, 2, 2), 5) { up -> mixed(tint, 0xffffff, 0.25f * up.coerceAtLeast(0f)) }
            }
        }
    }
}
