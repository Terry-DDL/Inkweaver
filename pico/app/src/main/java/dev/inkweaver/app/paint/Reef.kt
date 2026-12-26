package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.form.SetPieces
import dev.inkweaver.app.paint.Underwater.addCoralPlate
import dev.inkweaver.app.paint.Underwater.mixed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Larger things of the seabed: dark carved rock arches, pierced sea rocks with clinging algae and
 * coral shelves, giant clams, fluted tube sponges, and sunken columns (IW-67, IW-93c).
 */
internal object Reef {
    private const val TURN = 2 * PI.toFloat()

    private val DARK_INK = Painter.rgb(0x0c1d27)
    private val SLATE_DEEP = Painter.rgb(0x142f3c)
    private val SLATE_MID = Painter.rgb(0x214a56)
    private val SLATE_TOP = Painter.rgb(0x3b6c72)
    private val SEA_MOSS = Painter.rgb(0x226854)
    private val MOSS_LOW = Painter.rgb(0x144842)
    private val MOSS_HIGH = Painter.rgb(0x7ac888)
    private val ALGAE_LOW = Painter.rgb(0x24563a)
    private val ALGAE_HIGH = Painter.rgb(0xc6cb6a)

    /**
     * A dramatic dark underwater rock arch with a main sea-gate opening and a smaller pierced side window,
     * chiseled strata, and anchored living growth (streaming sea-moss fringes, coral shelves, and anemones
     * in one leading colour) seated directly onto the stone ledges.
     */
    fun arch(b: ItemBuilder, seed: Long = 8101L) = with(b) {
        val d = Dice(abs((seed * 2654435761L + 8101L) % 2_000_000_000L) + 11L)
        val harmony = Underwater.coralHarmony(abs((seed % 3L).toInt()))
        val asym = d.range(-0.22f, 0.22f)
        val crownH = d.range(2.28f, 2.58f)
        val span = d.range(1.48f, 1.72f)
        val lean = d.range(-0.18f, 0.18f)
        val sideSign = if (d.next() < 0.5f) 1f else -1f

        val mainSteps = pick(20, 14, 10, 6)
        val mainSides = pick(10, 8, 6, 4)
        val sideSteps = pick(10, 7, 5, 4)
        val sideSides = pick(8, 6, 5, 4)

        val archCtrl = floatArrayOf(
            -span * 1.02f, -0.25f, d.range(-0.15f, 0.15f),
            -span * 0.92f, crownH * 0.44f, 0.12f + lean * 0.4f,
            -span * 0.56f + asym * 0.3f, crownH * 0.88f, -0.06f,
            asym, crownH, -0.10f,
            span * 0.54f + asym * 0.2f, crownH * 0.84f, 0.04f,
            span * 0.88f, crownH * 0.38f, 0.14f - lean * 0.4f,
            span * 0.98f, -0.25f, d.range(-0.14f, 0.14f),
        )
        val buttressCtrl = floatArrayOf(
            sideSign * (span * 0.62f), -0.22f, 0.54f,
            sideSign * (span * 0.48f), crownH * 0.28f, 0.52f,
            sideSign * (span * 0.64f), crownH * 0.58f, 0.34f,
            sideSign * (span * 0.72f), crownH * 0.78f, 0.06f,
        )
        val cragCtrl = floatArrayOf(
            -sideSign * (span * 0.82f), crownH * 0.50f, -0.18f,
            -sideSign * (span * 0.72f), crownH * 0.86f, -0.14f,
            -sideSign * (span * 0.52f), crownH * 1.04f, -0.08f,
        )

        fun archRadius(t: Float): Float {
            val mid = sin(t * PI.toFloat()).coerceAtLeast(0f)
            val foot = (1f - mid).pow(1.4f) * 0.22f
            val swell = 0.09f * sin(t * 17f + asym * 5f)
            return (0.46f + foot - 0.14f * mid + swell).coerceAtLeast(0.24f)
        }

        solid(dark = 0.20f, line = pick(0.55f, 0.45f, 0f, 0f)) {
            val first = vertexCount
            tube(archCtrl, mainSteps, mainSides) { t ->
                val mid = sin(t * PI.toFloat()).coerceAtLeast(0f)
                paintSeaRockRing(mid, t * 7.5f + asym * 3f, seed)
                archRadius(t)
            }
            tube(buttressCtrl, sideSteps, sideSides) { t ->
                paintSeaRockRing(t * 0.78f, t * 6f + 1.4f, seed + 19L)
                0.34f - 0.11f * t + 0.04f * sin(t * 11f)
            }
            if (level < 3) {
                tube(cragCtrl, pick(7, 5, 4, 3), pick(7, 6, 5, 4)) { t ->
                    paintSeaRockRing(0.55f + t * 0.45f, t * 5f + 2.8f, seed + 37L)
                    0.34f * (1f - 0.58f * t) + 0.04f * sin(t * 9f)
                }
            }
            sculptDarkSeaRock(first, seed, strataFreq = 4.6f, rough = 0.25f)
        }

        // Sample actual points on the arch crown and buttress shoulders (plus sun-facing front ledges) for visible lush growth.
        val archPts = Curve.sample(archCtrl, 16)
        val buttPts = Curve.sample(buttressCtrl, 8)
        val ledges = ArrayList<FloatArray>()
        if (archPts != null) {
            for (idx in intArrayOf(3, 5, 7, 8, 10, 12, 13)) {
                val t = idx / 16f
                val r = archRadius(t) * 0.88f
                val frontOut = if (idx in intArrayOf(3, 5, 10, 12)) r * 0.42f else 0.08f
                ledges.add(floatArrayOf(archPts[idx * 3], archPts[idx * 3 + 1] + r, archPts[idx * 3 + 2] + frontOut, r))
            }
        }
        if (buttPts != null) {
            for (idx in intArrayOf(3, 5)) {
                val r = (0.34f - 0.11f * (idx / 8f)) * 0.90f
                ledges.add(floatArrayOf(buttPts[idx * 3], buttPts[idx * 3 + 1] + r, buttPts[idx * 3 + 2] + 0.14f, r))
            }
        }
        growth { addRockGrowth(d, ledges, harmony, scale = 1.25f) }
    }

    /**
     * Near dark pierced underwater rock (used for `WorldKind.ROCK` under water): carved dark stone
     * ribs parting around genuine open holes, clothed in anchored sea-moss fringes and cohesive coral shelves.
     */
    fun piercedRock(b: ItemBuilder, variant: Int, seed: Long = 8419L + variant * 97L) = with(b) {
        val d = Dice(abs((seed * 1103515245L + variant * 7919L + 31L) % 2_000_000_000L) + 7L)
        val harmony = Underwater.coralHarmony(variant)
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

        val steps = pick(12, 9, 6, 4)
        val sides = pick(8, 6, 5, 4)
        solid(dark = 0.22f, line = pick(0.50f, 0.40f, 0f, 0f)) {
            val first = vertexCount
            tube(sLeft, steps, sides) { t ->
                paintSeaRockRing(t, t * 7f + variant, seed)
                (0.27f - 0.09f * t) * (0.82f + 0.26f * abs(sin(t * 8f + variant)))
            }
            tube(sRight, steps, sides) { t ->
                paintSeaRockRing(t * 0.92f, t * 6.5f + 1.2f, seed + 13L)
                (0.25f - 0.08f * t) * (0.82f + 0.24f * abs(sin(t * 7f + 1.2f)))
            }
            tube(sSpur, pick(8, 6, 4, 3), pick(6, 5, 5, 4)) { t ->
                paintSeaRockRing(t * 0.5f, t * 5f + 2.3f, seed + 29L)
                0.17f * (0.82f + 0.25f * sin(t * 6f))
            }
            if (level < 3) {
                tube(sCrown, pick(6, 5, 4, 3), pick(6, 5, 5, 4)) { t ->
                    paintSeaRockRing(0.6f + t * 0.4f, t * 4f + 3.1f, seed + 47L)
                    0.19f * (1f - 0.55f * t)
                }
            }
            sculptDarkSeaRock(first, seed, strataFreq = 5.4f, rough = 0.17f)
        }

        // Sample actual rock curve ledges (top & front shoulders) so moss, coral shelves, and anemones stand out clearly.
        val ledges = ArrayList<FloatArray>()
        Curve.sample(sLeft, 10)?.let { p ->
            for (idx in intArrayOf(4, 7, 9)) ledges.add(floatArrayOf(p[idx * 3], p[idx * 3 + 1] + 0.20f, p[idx * 3 + 2] + 0.12f, 0.20f))
        }
        Curve.sample(sRight, 10)?.let { p ->
            for (idx in intArrayOf(4, 8)) ledges.add(floatArrayOf(p[idx * 3], p[idx * 3 + 1] + 0.19f, p[idx * 3 + 2] + 0.12f, 0.18f))
        }
        Curve.sample(sSpur, 8)?.let { p ->
            ledges.add(floatArrayOf(p[4 * 3], p[4 * 3 + 1] + 0.16f, p[4 * 3 + 2] + 0.14f, 0.16f))
        }
        growth { addRockGrowth(d, ledges, harmony, scale = 1.05f) }
    }

    /**
     * General rock-growth builder: clothes sampled rock ledges with draped waving sea-moss/algae ribbons,
     * encrusting ruffled coral shelves, and sea anemones in ONE leading [harmony].
     */
    private fun ItemBuilder.addRockGrowth(
        d: Dice,
        ledges: List<FloatArray>,
        harmony: Underwater.CoralHarmony,
        scale: Float,
    ) {
        if (ledges.isEmpty() || level >= 3) return
        // 1. Encrusting ruffled coral shelves nested onto sun-facing rock shoulders and crowns.
        val plateMax = pick(minOf(ledges.size, 4), minOf(ledges.size, 3), minOf(ledges.size, 2), 0)
        if (plateMax > 0) {
            solid(dark = -0.08f, line = 0f) {
                val pSides = pick(7, 6, 5, 4)
                for (i in 0 until plateMax) {
                    val l = ledges[(i * 2) % ledges.size]
                    val size = d.range(0.22f, 0.34f) * scale
                    addCoralPlate(l[0], l[1] - 0.01f, l[2], size, d.range(0f, TURN), pSides, harmony)
                    if (level == 0 && i % 2 == 0) {
                        val ang = d.range(0f, TURN)
                        addCoralPlate(
                            l[0] + cos(ang) * size * 0.58f,
                            l[1] - 0.07f,
                            l[2] + sin(ang) * size * 0.58f,
                            size * 0.68f, d.range(0f, TURN), pSides, harmony,
                        )
                    }
                }
            }
        }
        // 2. Draped waving sea-moss & algae ribbons streaming with the current + visible coral anemones.
        val fol = FoliageBuilder()
        val tuftSteps = pick(5, 4, 3, 0)
        val perLedge = pick(3, 2, 1, 0)
        for ((idx, l) in ledges.withIndex()) {
            val lx = l[0]; val ly = l[1]; val lz = l[2]; val lr = l[3]
            for (k in 0 until perLedge) {
                val a = k * 2.2f + idx * 0.9f + d.range(-0.3f, 0.3f)
                val ox = lx + cos(a) * lr * 0.42f
                val oz = lz + sin(a) * lr * 0.42f
                val warm = (idx + k) % 3 == 0
                Underwater.addWavedRibbon(
                    fol = fol,
                    x0 = ox, y0 = ly - 0.05f, z0 = oz,
                    height = d.range(0.36f, 0.78f) * scale,
                    driftX = d.range(0.24f, 0.50f) * scale,
                    driftZ = d.range(-0.12f, 0.12f) * scale,
                    waveAmp = d.range(0.05f, 0.11f) * scale,
                    waveFreq = d.range(5.0f, 7.2f),
                    phase = d.range(0f, TURN),
                    face = a + 0.8f,
                    twist = d.range(0.8f, 1.8f),
                    halfW = d.range(0.048f, 0.082f) * scale,
                    ruffleAmp = 0.015f * scale,
                    low = if (warm) ALGAE_LOW else MOSS_LOW,
                    high = if (warm) ALGAE_HIGH else MOSS_HIGH,
                    steps = tuftSteps,
                )
            }
            if (idx % 2 == 1 && idx / 2 < pick(3, 2, 1, 0)) {
                Underwater.addAnemoneCrown(
                    fol, d, lx, ly + 0.01f, lz,
                    r = d.range(0.16f, 0.23f) * scale,
                    tall = d.range(0.11f, 0.17f) * scale,
                    harmony = harmony,
                    tentacles = pick(10, 7, 5, 0),
                )
            }
        }
        foliage(fol)
    }

    /** Dark indigo-slate mineral sea-rock shading with moss patina along upper ledges. */
    private fun MeshBuffer.paintSeaRockRing(hFrac: Float, strataPhase: Float, seed: Long) {
        val h = hFrac.coerceIn(0f, 1f)
        val strata = sin(strataPhase + (seed % 31L) * 0.2f)
        val crease = Painter.step(0.65f, -0.55f, strata)
        val moss = Painter.step(0.50f, 0.92f, h)
        fun ch(k: Int): Float {
            var col = Painter.mix(SLATE_DEEP[k], SLATE_MID[k], Painter.step(0.06f, 0.68f, h))
            col = Painter.mix(col, SLATE_TOP[k], moss * 0.46f)
            col = Painter.mix(col, SEA_MOSS[k], moss * 0.36f)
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
        val high = floatArrayOf(SetPieces.CLAM_MANTLE, 0.26f, 0.4f, 0.4f, 0.47f, 0.3f, 0.05f, -0.06f)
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

    /** Sculpted fluted coral/sponge tubes in ONE leading colour on a dark rock base, with matching foot growth. */
    fun sponge(b: ItemBuilder, variant: Int, seed: Long = 8201L + variant * 29L) = with(b) {
        val d = Dice(abs((seed * 48271L + variant * 131L + 8201L) % 2_000_000_000L) + 5L)
        val harmony = Underwater.coralHarmony(variant)
        solid(dark = -0.08f, line = pick(0.42f, 0.35f, 0f, 0f)) {
            val baseStart = vertexCount
            ball(0f, 0.06f, 0f, 0.34f, 0.14f, 0.32f, pick(3, 3, 2, 2), pick(8, 6, 5, 4)) { up ->
                mixed(0x142e3a, 0x2a5a60, 0.3f + 0.6f * up.coerceAtLeast(0f))
            }
            roughen(baseStart, 4.5f, 0.07f)

            val count = pick(7, 6, 4, 3)
            for (i in 0 until count) {
                val a = i * 2.399f + d.range(-0.22f, 0.22f)
                val r = if (i == 0) 0f else d.range(0.11f, 0.24f)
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
                    when {
                        n < 2 -> color(0x1a1424)
                        n == 3 -> mixed(harmony.bright, harmony.rim, (1f - fluteShade).coerceIn(0f, 1f))
                        n == 2 -> mixed(harmony.body, harmony.rim, 0.72f)
                        n == 4 -> mixed(harmony.body, harmony.bright, (0.62f - fluteShade).coerceIn(0f, 1f))
                        else -> mixed(harmony.deep, harmony.body, 0.22f)
                    }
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
                Underwater.addAnemoneCrown(fol, d, cos(a) * 0.25f, 0.11f, sin(a) * 0.25f, r = 0.11f, tall = 0.08f, harmony = harmony, tentacles = pick(10, 7, 0, 0))
            }
            foliage(fol)
        }
    }

    /** Fluted sunken columns clothed in anchored sea-moss fronds and encrusting coral plates (no polka-dot spheres). */
    fun column(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(8609L + variant * 131L)
        val harmony = Underwater.coralHarmony(variant)
        val sides = pick(14, 10, 8, 6)
        val high = floatArrayOf(2.1f, 0.95f, 1.7f)[variant]
        fun flute(s: Int) = if (level < 2 && s % 2 == 1) 0.91f else 1f
        solid(Pigment.Gradient(0x56847e, 0xd8d2b6, if (variant == 2) 0.7f else high), line = pick(0.55f, 0f, 0f, 0f)) {
            val r = floatArrayOf(0f, 0.2f, 0.24f, 0.27f, 0.36f, 0.38f, 0f); val y = floatArrayOf(1f, 1f, 0.93f, 0.16f / high, 0.13f / high, 0f, -0.05f)
            lathe(r.size, sides, { _, _ -> }) { n, a ->
                val s = (a / TURN * sides + 0.5f).toInt()
                val q = r[n] * if (n in 1..3) flute(s) else 1f
                val along = y[n] * high + if (n in 0..1) 0.1f * sin(a * 2 + variant) * (r[n] / 0.2f) else 0f
                if (variant < 2) floatArrayOf(cos(a) * q, along, -sin(a) * q)
                else floatArrayOf(along - high / 2, 0.24f - sin(a) * q, cos(a) * q)
            }
        }
        // Anchored ledges along the shaft and break for real coral shelf & sea-moss growth.
        val ledges = ArrayList<FloatArray>()
        if (variant < 2) {
            ledges.add(floatArrayOf(0f, high - 0.02f, 0.06f, 0.18f))
            ledges.add(floatArrayOf(0.24f, high * 0.56f, 0.14f, 0.12f))
        } else {
            ledges.add(floatArrayOf(-0.32f, 0.44f, 0.08f, 0.15f))
            ledges.add(floatArrayOf(0.28f, 0.42f, 0.06f, 0.15f))
        }
        growth { addRockGrowth(d, ledges, harmony, scale = 0.76f) }
    }
}
