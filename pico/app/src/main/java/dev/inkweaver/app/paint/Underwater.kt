package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plants, coral gardens and swimmers in the colours of a "fish and waterweeds" scroll (IW-67):
 * overlapping kelp forests, multi-species coral gardens (fans, brain domes, tubes, tables, anemones),
 * and glowing marine life.
 */
internal object Underwater {
    private const val TURN = 2f * PI.toFloat()

    // --- kelp forest: flowing waved ribbons, never rigid boxes or masts ---

    fun kelp(b: ItemBuilder, variant: Int, seed: Long = 2029L + variant * 197L) = when (variant % 3) {
        0 -> sweepingKelp(b, seed)
        1 -> streamingKelp(b, seed)
        else -> layeredKelp(b, seed)
    }

    /** Broad S-curved giant kelp ribbons sweeping together in the current from a dark rocky holdfast. */
    private fun sweepingKelp(b: ItemBuilder, seed: Long) = with(b) {
        val d = Dice(abs((seed * 48271L + 2029L) % 2_000_000_000L) + 13L)
        addHoldfast(0.36f, 0.13f, seed)
        val low = intArrayOf(0x124242, 0x1a5646, 0x265c36, 0x154d58, 0x2e5c30, 0x1d5b48)
        val high = intArrayOf(0x66ce9c, 0xa8d876, 0xd8ce66, 0x6ec8b8, 0xdcb858, 0x9cd48a)
        val fol = FoliageBuilder()
        val count = pick(12, 8, 5, 3)
        val steps = pick(13, 9, 7, 3)
        val waveBase = d.range(0f, TURN)
        for (i in 0 until count) {
            val a = i * 2.399f + d.range(-0.28f, 0.28f)
            val rad = 0.06f + 0.34f * sqrt((i + 0.35f) / count)
            val h = d.range(2.55f, 4.45f) * (1.06f - 0.025f * i)
            val drift = d.range(0.55f, 0.92f)
            val waveAmp = d.range(0.24f, 0.42f)
            val waveFreq = d.range(5.4f, 7.6f)
            val phase = waveBase + d.range(-0.9f, 0.9f) + i * 0.55f
            addWavedRibbon(
                fol = fol,
                x0 = cos(a) * rad, y0 = -0.05f, z0 = sin(a) * rad,
                height = h,
                driftX = drift, driftZ = d.range(-0.24f, 0.24f),
                waveAmp = waveAmp, waveFreq = waveFreq, phase = phase,
                face = a * 0.55f + d.range(-0.45f, 0.45f),
                twist = d.range(1.6f, 2.8f) * if (i % 2 == 0) 1f else -1f,
                halfW = d.range(0.14f, 0.23f),
                ruffleAmp = d.range(0.032f, 0.056f),
                low = Painter.rgb(low[i % low.size]),
                high = Painter.rgb(high[i % high.size]),
                steps = steps,
            )
        }
        foliage(fol)
    }

    /** Slender undulating stipes arching with the tide and trailing graceful waved streamer ribbons. */
    private fun streamingKelp(b: ItemBuilder, seed: Long) = with(b) {
        val d = Dice(abs((seed * 48271L + 2203L) % 2_000_000_000L) + 17L)
        addHoldfast(0.34f, 0.12f, seed + 5L)
        val fol = FoliageBuilder()
        val vines = pick(5, 4, 3, 2)
        val vineSteps = pick(12, 9, 6, 3)
        val streamerSteps = pick(7, 5, 4, 0)
        val waveBase = d.range(0f, TURN)
        val baseLow = Painter.rgb(0x164a46)
        val frondLow = Painter.rgb(0x205c44)
        val frondHighA = Painter.rgb(0x9ad274)
        val frondHighB = Painter.rgb(0xd8c660)
        for (i in 0 until vines) {
            val a = i * 2.25f + d.range(-0.35f, 0.35f)
            val rad = 0.08f + 0.22f * sqrt((i + 0.3f) / vines)
            val x0 = cos(a) * rad; val z0 = sin(a) * rad
            val h = d.range(2.85f, 4.35f)
            val drift = d.range(0.62f, 0.96f)
            val dz = d.range(-0.22f, 0.22f)
            val wAmp = d.range(0.26f, 0.40f)
            val wFreq = d.range(5.0f, 6.8f)
            val ph = waveBase + i * 1.1f + d.range(-0.4f, 0.4f)
            // Main sinuous ribbon-vine (narrower and flowing, never a rigid vertical pole).
            addWavedRibbon(
                fol = fol,
                x0 = x0, y0 = -0.05f, z0 = z0,
                height = h,
                driftX = drift, driftZ = dz,
                waveAmp = wAmp, waveFreq = wFreq, phase = ph,
                face = a + 0.5f,
                twist = d.range(1.8f, 3.0f),
                halfW = d.range(0.085f, 0.125f),
                ruffleAmp = 0.025f,
                low = baseLow,
                high = if (i % 2 == 0) frondHighA else frondHighB,
                steps = vineSteps,
            )
            // Streaming daughter ribbons peeling off into the current along the upper curve.
            if (streamerSteps >= 3) {
                val branches = pick(3, 2, 1, 0)
                for (n in 0 until branches) {
                    val u = 0.30f + 0.46f * n / max(1, branches - 1) + d.range(-0.04f, 0.04f)
                    val sx = x0 + sin(u * wFreq + ph) * wAmp * Painter.step(0.05f, 0.30f, u) + drift * u.pow(1.45f)
                    val sy = h * u - 0.05f
                    val sz = z0 + cos(u * wFreq * 0.78f + ph) * wAmp * 0.55f * u + dz * u.pow(1.45f)
                    val side = if ((i + n) % 2 == 0) 1f else -1f
                    addWavedRibbon(
                        fol = fol,
                        x0 = sx, y0 = sy, z0 = sz,
                        height = d.range(0.75f, 1.30f) * (1.15f - 0.35f * u),
                        driftX = d.range(0.45f, 0.78f),
                        driftZ = side * d.range(0.18f, 0.38f),
                        waveAmp = d.range(0.10f, 0.18f),
                        waveFreq = d.range(6.2f, 8.2f),
                        phase = ph + n * 1.4f,
                        face = 0.35f + side * 0.55f,
                        twist = side * d.range(1.2f, 2.2f),
                        halfW = d.range(0.11f, 0.16f),
                        ruffleAmp = 0.024f,
                        low = frondLow,
                        high = if ((i + n) % 3 == 0) frondHighB else frondHighA,
                        steps = streamerSteps,
                    )
                }
            }
        }
        foliage(fol)
    }

    /** Multi-depth layered wave curtain: deep malachite-teal rear ribbons and sunlit olive-gold front ribbons. */
    private fun layeredKelp(b: ItemBuilder, seed: Long) = with(b) {
        val d = Dice(abs((seed * 48271L + 2411L) % 2_000_000_000L) + 19L)
        addHoldfast(0.38f, 0.12f, seed + 11L)
        val fol = FoliageBuilder()
        val count = pick(12, 8, 5, 3)
        val steps = pick(12, 9, 7, 3)
        val waveBase = d.range(0f, TURN)
        val darkLow = Painter.rgb(0x114448); val darkHigh = Painter.rgb(0x62c0a0)
        val litLow = Painter.rgb(0x2b5f38); val litHigh = Painter.rgb(0xdcce68)
        for (i in 0 until count) {
            val layer = i % 2 // 0 = rear deep malachite, 1 = front sunlit olive-gold
            val frac = (i / 2).toFloat() / max(1, (count + 1) / 2 - 1) - 0.5f
            val x0 = frac * 0.68f + d.range(-0.08f, 0.08f)
            val z0 = (if (layer == 0) -0.24f else 0.24f) + d.range(-0.12f, 0.12f)
            val h = d.range(2.35f, 4.15f) * (if (layer == 0) 1.05f else 0.92f)
            addWavedRibbon(
                fol = fol,
                x0 = x0, y0 = -0.05f, z0 = z0,
                height = h,
                driftX = d.range(0.58f, 0.94f),
                driftZ = d.range(-0.16f, 0.16f),
                waveAmp = d.range(0.22f, 0.38f),
                waveFreq = d.range(5.6f, 7.4f),
                phase = waveBase + frac * 1.4f + layer * 0.7f,
                face = 1.15f + d.range(-0.45f, 0.45f),
                twist = d.range(1.5f, 2.5f) * if (layer == 0) 1f else -1f,
                halfW = d.range(0.13f, 0.21f),
                ruffleAmp = d.range(0.028f, 0.048f),
                low = if (layer == 0) darkLow else litLow,
                high = if (layer == 0) darkHigh else litHigh,
                steps = steps,
            )
        }
        foliage(fol)
    }

    /** Small irregular dark reef stone anchoring a kelp cluster to the seabed. */
    private fun ItemBuilder.addHoldfast(rad: Float, height: Float, seed: Long) {
        solid(dark = 0.15f, line = 0f) {
            val start = vertexCount
            ball(0f, height * 0.35f, 0f, rad, height, rad * 0.88f, pick(3, 3, 2, 2), pick(7, 6, 5, 4)) { up ->
                mixed(0x112832, 0x265456, 0.25f + 0.55f * up.coerceAtLeast(0f))
            }
            roughen(start, 4.2f + (seed % 7L) * 0.1f, rad * 0.16f)
        }
    }

    /**
     * General flowing underwater ribbon builder: builds a double-sided undulating blade with an S-wave spine,
     * helical twist, 3D ruffled margins, darker calligraphic midrib, and translucent pale wave edges.
     */
    internal fun addWavedRibbon(
        fol: FoliageBuilder,
        x0: Float, y0: Float, z0: Float,
        height: Float,
        driftX: Float, driftZ: Float,
        waveAmp: Float, waveFreq: Float, phase: Float,
        face: Float, twist: Float,
        halfW: Float, ruffleAmp: Float,
        low: FloatArray, high: FloatArray,
        steps: Int,
    ) {
        if (steps < 2) return
        val ribDark = FoliageBuilder.blend(low, Painter.rgb(0x0b252a), 0.48f)
        val edgeGlow = FoliageBuilder.blend(high, Painter.rgb(0xf4f2cc), 0.26f)
        // Compute spine positions first so tangents and ribbon normals are exact and smooth.
        val sxArr = FloatArray(steps + 1)
        val syArr = FloatArray(steps + 1)
        val szArr = FloatArray(steps + 1)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val env = Painter.step(0.04f, 0.28f, t) * (1f - 0.10f * t * t)
            val sway = sin(t * waveFreq + phase) * waveAmp * env
            val depthWave = cos(t * waveFreq * 0.78f + phase + 0.4f) * waveAmp * 0.52f * env
            val driftT = t.pow(1.45f)
            sxArr[i] = x0 + sway + driftX * driftT
            // Slight graceful arch near tip as current pulls the ribbon.
            syArr[i] = y0 + height * (t - 0.08f * t * t * t)
            szArr[i] = z0 + depthWave + driftZ * driftT
        }
        var pL = -1; var pC = -1; var pR = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val cx = sxArr[i]; val cy = syArr[i]; val cz = szArr[i]
            if (i == steps) {
                val tip = fol.vertex(cx, cy, cz, edgeGlow, 0.28f)
                fol.triangle(pL, pC, tip); fol.triangle(pC, pR, tip)
                return
            }
            val iA = max(0, i - 1); val iB = minOf(steps, i + 1)
            var tx = sxArr[iB] - sxArr[iA]; var ty = syArr[iB] - syArr[iA]; var tz = szArr[iB] - szArr[iA]
            val tl = max(length(tx, ty, tz), 1e-5f)
            tx /= tl; ty /= tl; tz /= tl
            val ang = face + twist * t + 0.30f * sin(t * waveFreq + phase)
            var sideX = cos(ang); var sideY = 0f; var sideZ = sin(ang)
            val along = sideX * tx + sideZ * tz
            sideX -= tx * along; sideY -= ty * along; sideZ -= tz * along
            val sl = max(length(sideX, sideY, sideZ), 1e-4f)
            sideX /= sl; sideY /= sl; sideZ /= sl
            val nx = ty * sideZ - tz * sideY; val ny = tz * sideX - tx * sideZ; val nz = tx * sideY - ty * sideX

            // Broad organic kelp blade envelope with soft scalloped edge wave and fine whip taper.
            val swell = 0.24f + 0.76f * Painter.step(0f, 0.22f, t)
            val taper = (1f - t.pow(2.4f)).coerceAtLeast(0.06f)
            val scallop = 1f + 0.22f * sin(t * (waveFreq * 3.2f) + phase * 1.4f) * (1f - 0.5f * t)
            val w = halfW * swell * taper * scallop
            val ruf = ruffleAmp * sin(t * (waveFreq * 3.0f) + phase) * (1f - 0.4f * t)

            // Colour progression: dark mineral midrib, luminous translucent margins, wave-crest glow.
            val crest = 0.5f + 0.5f * sin(t * waveFreq + phase + 0.8f)
            val bodyCol = FoliageBuilder.blend(low, high, (t.pow(0.78f) * 0.88f + crest * 0.14f).coerceIn(0f, 1f))
            val marginCol = FoliageBuilder.blend(bodyCol, edgeGlow, 0.22f + 0.20f * t)
            val spineCol = FoliageBuilder.blend(ribDark, bodyCol, 0.35f + 0.50f * t)
            val inkEdge = (0.72f - 0.42f * t).coerceIn(0.18f, 0.85f)
            val inkSpine = (inkEdge + 0.16f).coerceAtMost(0.95f)

            val l = fol.vertex(cx - sideX * w + nx * ruf, cy - sideY * w + ny * ruf, cz - sideZ * w + nz * ruf, marginCol, inkEdge)
            val c = fol.vertex(cx, cy, cz, spineCol, inkSpine)
            val r = fol.vertex(cx + sideX * w - nx * ruf, cy + sideY * w - ny * ruf, cz + sideZ * w - nz * ruf, marginCol, inkEdge)
            if (i > 0) {
                fol.triangle(pL, pC, c); fol.triangle(pL, c, l)
                fol.triangle(pC, pR, r); fol.triangle(pC, r, c)
            }
            pL = l; pC = c; pR = r
        }
    }

    /**
     * Shades underwater [Foliage] vertex colours and ink tones using the refracted [PlacePlan] light direction
     * so sun-facing kelp crests, sea fans, and rock growth glow while shadowed interiors hold cool depth.
     */
    internal fun shadeFoliageByLight(
        colors: FloatArray,
        inks: FloatArray,
        worldPos: FloatArray,
        originX: Float,
        originY: Float,
        originZ: Float,
        light: FloatArray,
    ): Pair<FloatArray, FloatArray> {
        val count = inks.size
        if (count == 0) return colors to inks
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var cx = 0f; var cz = 0f
        for (i in 0 until count) {
            val o = i * 3
            cx += worldPos[o]; cz += worldPos[o + 2]
            val y = worldPos[o + 1]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        cx = Painter.mix(originX, cx / count, 0.55f)
        cz = Painter.mix(originZ, cz / count, 0.55f)
        val midY = Painter.mix(originY, (minY + maxY) * 0.5f, 0.65f)
        val spanY = max(maxY - minY, 0.35f)
        val lx = light[0]; val ly = light[1]; val lz = light[2]
        val outC = FloatArray(colors.size)
        val outI = FloatArray(inks.size)
        for (i in 0 until count) {
            val o = i * 3
            val dx = worldPos[o] - cx
            val dy = (worldPos[o + 1] - midY) * 0.90f
            val dz = worldPos[o + 2] - cz
            val len = max(sqrt(dx * dx + dy * dy + dz * dz), 0.18f)
            val facing = (dx * lx + dy * ly + dz * lz) / len
            val heightBias = ((worldPos[o + 1] - minY) / spanY - 0.42f) * 0.45f
            val t = Painter.step(-0.65f, 0.72f, (facing * 0.76f + heightBias).coerceIn(-1f, 1f))
            val rMul = Painter.mix(0.68f, 1.13f, t)
            val gMul = Painter.mix(0.82f, 1.14f, t)
            val bMul = Painter.mix(0.92f, 1.07f, t)
            val warm = 0.018f * t
            outC[o] = (colors[o] * rMul + warm).coerceIn(0f, 1f)
            outC[o + 1] = (colors[o + 1] * gMul + warm * 0.8f).coerceIn(0f, 1f)
            outC[o + 2] = (colors[o + 2] * bMul).coerceIn(0f, 1f)
            outI[i] = (inks[i] + (0.48f - t) * 0.22f).coerceIn(0f, 1f)
        }
        return outC to outI
    }

    fun seaGrass(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(2609L + variant * 37)
        val tall = floatArrayOf(0.88f, 0.56f, 1.15f)[variant % 3]
        val low = Painter.rgb(intArrayOf(0x1f5c4a, 0x356438, 0x1b5658)[variant % 3])
        val high = Painter.rgb(intArrayOf(0x88c882, 0xc8c86a, 0x72c8ac)[variant % 3])
        val fol = FoliageBuilder()
        val count = pick(10, 7, 5, 3)
        val steps = pick(5, 4, 3, 2)
        for (i in 0 until count) {
            val a = i * 2.4f + d.range(-0.25f, 0.25f)
            val r = 0.04f + 0.020f * i
            val h = tall * d.range(0.65f, 1.08f)
            addWavedRibbon(
                fol = fol,
                x0 = cos(a) * r, y0 = -0.03f, z0 = sin(a) * r,
                height = h,
                driftX = d.range(0.18f, 0.34f), driftZ = sin(a) * d.range(0.06f, 0.16f),
                waveAmp = d.range(0.035f, 0.065f), waveFreq = d.range(4.8f, 6.5f), phase = d.range(0f, TURN),
                face = a + 1.3f, twist = d.range(0.5f, 1.1f),
                halfW = d.range(0.020f, 0.030f), ruffleAmp = 0.006f,
                low = low, high = high, steps = steps,
            )
        }
        foliage(fol)
    }

    // --- coral gardens (fans, brain domes, tubes, tables, anemones; 0.3 to 2 m tall) ---

    /**
     * A seeded coral garden group on a dark reef mound with strong height hierarchy (0.3 m to ~2.0 m),
     * tight overlapping forms, and ONE commanding hero coral leading each variant (0 = towering staghorn,
     * 1 = towering cathedral sea-fan, 2 = monumental terraced pagoda table coral).
     */
    fun coral(b: ItemBuilder, variant: Int, seed: Long = 3001L + variant * 173L) = with(b) {
        val d = Dice(abs((seed * 6364136223L + variant * 3001L + 19L) % 2_000_000_000L) + 7L)
        val root = intArrayOf(0xb83324, 0xc4486c, 0xc67c2e)[variant % 3]
        val tip = intArrayOf(0xff9b68, 0xffd8d6, 0xffe8a0)[variant % 3]
        val rot = d.range(0f, TURN)
        val cr = cos(rot); val sr = sin(rot)
        fun rx(x: Float, z: Float) = x * cr + z * sr
        fun rz(x: Float, z: Float) = -x * sr + z * cr
        val heroMode = variant % 3 // 0 = towering staghorn, 1 = towering fan, 2 = towering table pagoda

        // 1. Tiered dark reef base + tightly overlapping brain dome, tubes, table shelves, and branching coral.
        solid(dark = -0.10f, shade = 0.78f, line = pick(0.45f, 0.40f, 0f, 0f)) {
            val baseStart = vertexCount
            ball(0f, 0.10f, 0f, 0.64f, 0.24f, 0.58f, pick(3, 3, 2, 2), pick(9, 7, 6, 5)) { up ->
                mixed(0x132c38, 0x2a5660, 0.25f + 0.55f * up.coerceAtLeast(0f))
            }
            roughen(baseStart, 3.8f, 0.09f)

            // Low nestled brain coral dome (0.30..0.46 m) tightly overlapping the foreground foot.
            val bx = rx(-0.22f, 0.22f); val bz = rz(-0.22f, 0.22f)
            val bRad = d.range(0.22f, 0.30f)
            val bRidge = if (variant % 2 == 0) 0xe6c87a else 0x72be9c
            val bGroove = if (variant % 2 == 0) 0x7d4c22 else 0x1b5248
            addBrainDome(bx, 0.12f, bz, bRad, bRad * d.range(0.85f, 1.15f), pick(5, 4, 3, 2), pick(12, 9, 7, 5), bGroove, bRidge, seed)

            // Overlapping fluted tube cluster at varied staggered heights (0.38..1.28 m).
            val tx = rx(0.22f, 0.18f); val tz = rz(0.22f, 0.18f)
            val tubeDeep = intArrayOf(0x54368c, 0xb05828, 0xa43a5c)[(variant + 1) % 3]
            val tubePale = intArrayOf(0xd4bcf4, 0xffe098, 0xffccd0)[(variant + 1) % 3]
            val tubeCount = pick(4, 3, 2, 2)
            val tubeScale = if (heroMode == 2) 0.96f else 0.72f
            for (i in 0 until tubeCount) {
                val a = i * 2.4f + rot
                val off = if (i == 0) 0f else d.range(0.08f, 0.16f)
                val th = (when (i) { 0 -> d.range(0.88f, 1.14f); 1 -> d.range(0.54f, 0.76f); else -> d.range(0.32f, 0.50f) }) * tubeScale
                val tw = d.range(0.052f, 0.074f)
                val tRing = floatArrayOf(0f, 0.55f, 0.80f, 1.10f, 0.92f, 0.78f, 0f)
                val tAt = floatArrayOf(0.70f, 0.76f, 0.99f, 1f, 0.84f, 0f, -0.05f)
                val tSides = pick(7, 6, 5, 4)
                lathe(tRing.size, tSides, { n, _ ->
                    if (n < 2) color(0x1a1226)
                    else mixed(tubeDeep, tubePale, floatArrayOf(0f, 0f, 0.75f, 1f, 0.55f, 0.08f, 0f)[n])
                }) { n, q ->
                    val lean = 0.12f * th * tAt[n]
                    floatArrayOf(
                        tx + cos(a) * (off + lean) + cos(q) * tw * tRing[n],
                        0.12f + tAt[n] * th,
                        tz + sin(a) * (off + lean) - sin(q) * tw * tRing[n],
                    )
                }
            }

            // Tiered ruffled table coral shelves (hero pagoda reaches ~1.68 m in heroMode == 2; low overlapping apron otherwise).
            val sx = if (heroMode == 2) rx(0.02f, -0.06f) else rx(0.14f, -0.20f)
            val sz = if (heroMode == 2) rz(0.02f, -0.06f) else rz(0.14f, -0.20f)
            val shelfCount = if (heroMode == 2) pick(5, 4, 3, 2) else pick(3, 2, 2, 1)
            val shelfDeep = intArrayOf(0x1c6272, 0x267456, 0x864056)[variant % 3]
            val shelfMid = intArrayOf(0x5eb4b2, 0x94c686, 0xe09692)[variant % 3]
            val shelfRim = intArrayOf(0xeef4de, 0xf6f0c8, 0xfae6d6)[variant % 3]
            val sSides = pick(9, 7, 6, 5)
            if (heroMode == 2) {
                color(shelfDeep, 0.70f)
                tube(floatArrayOf(sx, 0.06f, sz, sx + 0.04f, 0.56f, sz, sx, 1.08f, sz), pick(4, 3, 2, 1), pick(6, 5, 4, 3)) { 0.15f - 0.06f * it }
            }
            for (i in 0 until shelfCount) {
                val sy = if (heroMode == 2) 0.24f + i * 0.21f else 0.26f + i * 0.18f
                val size = (if (heroMode == 2) 0.56f - i * 0.05f else 0.42f - i * 0.07f) * d.range(0.92f, 1.12f)
                val wave = d.range(0f, TURN)
                val ox = sx + cos(rot + i * 2.1f) * (if (heroMode == 2) 0.18f else 0.12f)
                val oz = sz + sin(rot + i * 2.1f) * (if (heroMode == 2) 0.18f else 0.12f)
                val ring = floatArrayOf(0f, 0.55f, 1f, 0.90f, 0.35f, 0f)
                val rise = floatArrayOf(0.02f, 0.05f, 0.15f, 0.08f, -0.04f, -0.08f)
                lathe(ring.size, sSides, { n, s ->
                    when (n) {
                        0 -> mixed(shelfDeep, shelfMid, 0.3f)
                        1 -> if (s % 2 == 0) mixed(shelfMid, shelfDeep, 0.3f) else color(shelfMid)
                        2 -> color(shelfRim)
                        else -> color(shelfDeep, 0.72f)
                    }
                }) { n, a ->
                    val lobes = 1f + (0.13f * sin(a * 5f + wave) + 0.07f * sin(a * 3f + wave * 2f)) * ring[n]
                    val r = size * ring[n] * lobes
                    floatArrayOf(ox + cos(a) * r, sy + rise[n] * size * 1.4f + 0.04f * sin(a * 5f + wave) * ring[n] * size, oz - sin(a) * r)
                }
            }

            // Branching staghorn coral: commanding ~1.22 m hero within CORAL's sightline envelope when heroMode == 0.
            val depth = pick(3, 2, 2, 1)
            val stagScale = when (heroMode) { 0 -> 0.80f; 1 -> 0.62f; else -> 0.52f }
            fun grow(x: Float, y: Float, z: Float, turn: Float, up: Float, long: Float, thick: Float, lvl: Int) {
                val out = cos(up) * long
                val ex = x + cos(turn) * out; val ey = y + sin(up) * long; val ez = z + sin(turn) * out
                val path = floatArrayOf(
                    x, y, z,
                    (x + ex) * 0.5f + cos(turn) * out * 0.15f, (y + ey) * 0.5f - long * 0.04f, (z + ez) * 0.5f + sin(turn) * out * 0.15f,
                    ex, ey, ez,
                )
                tubeTinted(path, pick(2, 1, 1, 1), pick(4, 3, 3, 3), { thick * (1f - 0.35f * it) }) { t ->
                    mixed(root, tip, ((3 - lvl) + t) / 4f)
                }
                if (lvl == 3 - depth) return
                val twigs = if (lvl == 3) 4 else 2
                val first = d.range(0f, TURN)
                for (n in 0 until twigs) {
                    val aim = if (lvl == 3) first + n * 1.57f + d.range(-0.3f, 0.3f) else turn + (n - 0.5f) * d.range(1.05f, 1.75f)
                    val rise = (up + d.range(-0.24f, 0.24f) - if (lvl == 3) 0.30f else 0f).coerceIn(0.55f, 1.50f)
                    grow(ex, ey - thick * 0.25f, ez, aim, rise, long * d.range(0.76f, 0.92f), thick * 0.68f, lvl - 1)
                }
            }
            val cx = if (heroMode == 0) rx(-0.04f, -0.04f) else rx(-0.26f, 0.08f)
            val cz = if (heroMode == 0) rz(-0.04f, -0.04f) else rz(-0.26f, 0.08f)
            grow(cx, 0.10f, cz, rot + 0.4f, 1.44f, d.range(0.50f, 0.60f) * stagScale, 0.092f * (0.75f + 0.25f * stagScale), 3)
        }

        // 2. Overlapping sea-fan lace (towering 1.72..1.98 m cathedral hero when heroMode == 1) + anemones around the foot.
        if (level < 3) {
            val fol = FoliageBuilder()
            val fanH = if (heroMode == 1) d.range(1.06f, 1.22f) else d.range(0.68f, 0.90f)
            val fx = if (heroMode == 1) rx(0.02f, -0.08f) else rx(-0.20f, -0.18f)
            val fz = if (heroMode == 1) rz(0.02f, -0.08f) else rz(-0.20f, -0.18f)
            addFanLace(fol, d, fx, 0.18f, fz, rot + 0.5f, height = fanH, rootHex = intArrayOf(0x9a3a64, 0xc27e2c, 0xc23e2c)[(variant + 2) % 3], tipHex = intArrayOf(0xf4acc4, 0xffe49c, 0xffb28a)[(variant + 2) % 3], depth = pick(4, 3, 2, 0))
            if (heroMode == 1 && level < 2) {
                // Secondary overlapping daughter fan turned at an angle for lush depth.
                addFanLace(fol, d, fx + rx(0.18f, 0.14f), 0.16f, fz + rz(0.18f, 0.14f), rot + 1.4f, height = fanH * 0.56f, rootHex = root, tipHex = tip, depth = pick(3, 2, 0, 0))
            }
            val anemCount = pick(3, 2, 1, 0)
            for (k in 0 until anemCount) {
                val a = rot + k * 2.1f + 0.8f
                val r = d.range(0.26f, 0.44f)
                addAnemoneCrown(fol, d, cos(a) * r, 0.16f, sin(a) * r, r = d.range(0.14f, 0.22f), tall = d.range(0.11f, 0.17f), paletteIdx = variant + k, tentacles = pick(14, 10, 7, 0))
            }
            foliage(fol)
        }
    }

    /** Meandering brain-coral dome with deeply sculpted ridges and ink-tinted labyrinthine furrows. */
    private fun MeshBuffer.addBrainDome(
        cx: Float, cy: Float, cz: Float, rad: Float, height: Float,
        rings: Int, sides: Int, grooveHex: Int, ridgeHex: Int, seed: Long,
    ) {
        val sOff = (seed % 773L).toFloat() * 0.19f
        fun meander(ux: Float, uy: Float, uz: Float): Float {
            val warp = Noise.value(ux * 3.8f + sOff, uy * 3.8f, uz * 3.8f) * 2.6f
            val wave = sin((ux * 9.5f + uz * 8.2f + warp) * 1.4f) * cos((uy * 8.5f - uz * 6.5f + warp * 0.8f) * 1.2f)
            return wave
        }
        lathe(rings + 2, sides, { n, s ->
            val t = n.toFloat() / (rings + 1)
            val polar = t * PI.toFloat() * 0.56f
            val a = s * TURN / sides
            val ux = sin(polar) * cos(a); val uy = cos(polar); val uz = -sin(polar) * sin(a)
            val m = if (n == rings + 1) -0.5f else meander(ux, uy, uz)
            mixed(grooveHex, ridgeHex, (0.50f + 0.50f * m).coerceIn(0f, 1f))
        }) { n, a ->
            if (n == rings + 1) {
                floatArrayOf(cx, cy - 0.08f, cz)
            } else {
                val t = n.toFloat() / rings
                val polar = t * PI.toFloat() * 0.56f
                val ux = sin(polar) * cos(a); val uy = cos(polar); val uz = -sin(polar) * sin(a)
                val m = meander(ux, uy, uz)
                val disp = 1f + 0.095f * m * Painter.step(0f, 0.25f, t)
                floatArrayOf(cx + ux * rad * disp, cy + uy * height * disp, cz + uz * rad * disp)
            }
        }
    }

    /** Flat laced coral fan built in a [FoliageBuilder] with forked curved ribs and delicate cross-webbing. */
    private fun addFanLace(
        fol: FoliageBuilder, d: Dice, ox: Float, oy: Float, oz: Float, yaw: Float,
        height: Float, rootHex: Int, tipHex: Int, depth: Int,
    ) {
        if (depth <= 0) return
        val cRoot = Painter.rgb(rootHex); val cTip = Painter.rgb(tipHex)
        val cy = cos(yaw); val sy = sin(yaw)
        fun world(lx: Float, ly: Float, lz: Float): FloatArray {
            val dish = lx * lx * 0.22f + lz
            return floatArrayOf(ox + lx * cy + dish * sy, oy + ly, oz - lx * sy + dish * cy)
        }
        fun seg(ax: Float, ay: Float, bx: Float, by: Float, w0: Float, w1: Float, t0: Float, t1: Float) {
            val dx = bx - ax; val dy = by - ay
            val len = max(sqrt(dx * dx + dy * dy), 1e-4f)
            val px = -dy / len; val py = dx / len
            val c0 = FoliageBuilder.blend(cRoot, cTip, t0.coerceIn(0f, 1f))
            val c1 = FoliageBuilder.blend(cRoot, cTip, t1.coerceIn(0f, 1f))
            val p0 = world(ax - px * w0, ay - py * w0, 0f)
            val p1 = world(ax + px * w0, ay + py * w0, 0f)
            val p2 = world(bx + px * w1, by + py * w1, 0f)
            val p3 = world(bx - px * w1, by - py * w1, 0f)
            val v0 = fol.vertex(p0[0], p0[1], p0[2], c0, 0.85f - 0.5f * t0)
            val v1 = fol.vertex(p1[0], p1[1], p1[2], c0, 0.85f - 0.5f * t0)
            val v2 = fol.vertex(p2[0], p2[1], p2[2], c1, 0.85f - 0.5f * t1)
            val v3 = fol.vertex(p3[0], p3[1], p3[2], c1, 0.85f - 0.5f * t1)
            fol.triangle(v0, v1, v2); fol.triangle(v0, v2, v3)
        }
        fun split(x: Float, y: Float, lean: Float, long: Float, w: Float, lvl: Int) {
            val ex = x + sin(lean) * long
            val ey = y + cos(lean) * long
            val t0 = 1f - lvl.toFloat() / depth
            val t1 = 1f - (lvl - 1).toFloat() / depth
            seg(x, y, ex, ey, w, w * 0.72f, t0, t1)
            if (lvl == 1) return
            val open = 0.24f + 0.04f * (depth - lvl)
            val lLean = lean - open * d.range(0.78f, 1.22f)
            val rLean = lean + open * d.range(0.78f, 1.22f)
            val lLen = long * d.range(0.78f, 0.92f)
            val rLen = long * d.range(0.78f, 0.92f)
            // Delicate cross-bridge lace connecting twin sub-twigs.
            if (lvl <= depth - 1) {
                val mx1 = ex + sin(lLean) * lLen * 0.55f; val my1 = ey + cos(lLean) * lLen * 0.55f
                val mx2 = ex + sin(rLean) * rLen * 0.55f; val my2 = ey + cos(rLean) * rLen * 0.55f
                seg(mx1, my1, mx2, my2, w * 0.42f, w * 0.42f, t1, t1)
            }
            split(ex, ey, lLean, lLen, max(w * 0.70f, 0.008f), lvl - 1)
            split(ex, ey, rLean, rLen, max(w * 0.70f, 0.008f), lvl - 1)
        }
        val stems = 3
        val baseLong = height * 0.35f
        for (i in 0 until stems) {
            val lean = ((i + 0.5f) / stems - 0.5f) * 1.45f
            split(0f, 0f, lean, baseLong * (1f - 0.1f * abs(lean)), 0.026f, depth)
        }
    }

    /** Sculptural 3D waving sea anemone crown with curved outer and inner tentacle rings. */
    internal fun addAnemoneCrown(
        fol: FoliageBuilder, d: Dice, cx: Float, cy: Float, cz: Float,
        r: Float, tall: Float, paletteIdx: Int, tentacles: Int,
    ) {
        if (tentacles <= 0) return
        val heart = Painter.rgb(intArrayOf(0x8e2444, 0xa85f18, 0x266a68, 0x6c347a)[paletteIdx % 4])
        val mid = Painter.rgb(intArrayOf(0xdc5872, 0xe89e3c, 0x52b69a, 0xb868c0)[paletteIdx % 4])
        val tip = Painter.rgb(intArrayOf(0xffd2cf, 0xfff0b8, 0xd8f8e6, 0xf6d4ff)[paletteIdx % 4])
        // Two concentric rings of arching 3D tentacles curving outward like chrysanthemum petals.
        for (ring in 0..1) {
            val n = if (ring == 0) tentacles else max(5, tentacles * 2 / 3)
            val rScale = if (ring == 0) 1f else 0.58f
            val hScale = if (ring == 0) 0.78f else 1.15f
            val baseR = r * (if (ring == 0) 0.28f else 0.14f)
            for (i in 0 until n) {
                val a = i * TURN / n + ring * 0.35f + d.range(-0.12f, 0.12f)
                val reach = r * rScale * d.range(0.84f, 1.16f)
                val th = tall * hScale * d.range(0.85f, 1.18f)
                val sw = 0.022f * r / 0.14f
                val dx = cos(a); val dz = sin(a)
                val sx = -dz * sw; val sz = dx * sw
                val x0 = cx + dx * baseR; val z0 = cz + dz * baseR
                val xm = cx + dx * (baseR + reach * 0.55f); val ym = cy + th * 0.76f; val zm = cz + dz * (baseR + reach * 0.55f)
                val xt = cx + dx * (baseR + reach) + 0.04f * r; val yt = cy + th * (if (ring == 0) 0.65f else 1.0f); val zt = cz + dz * (baseR + reach)
                val v0 = fol.vertex(x0 - sx, cy, z0 - sz, heart, 0.88f)
                val v1 = fol.vertex(x0 + sx, cy, z0 + sz, heart, 0.88f)
                val v2 = fol.vertex(xm + sx * 0.65f, ym, zm + sz * 0.65f, mid, 0.52f)
                val v3 = fol.vertex(xm - sx * 0.65f, ym, zm - sz * 0.65f, mid, 0.52f)
                val vt = fol.vertex(xt, yt, zt, tip, 0.14f)
                fol.triangle(v0, v1, v2); fol.triangle(v0, v2, v3); fol.triangle(v3, v2, vt)
            }
        }
    }

    /** One towering hero sea-fan lace overlapped by shorter angled daughter fans and a nestled anemone. */
    fun seaFan(b: ItemBuilder, variant: Int, seed: Long = 3301L + variant * 149L) = with(b) {
        val d = Dice(abs((seed * 48271L + variant * 47L + 3301L) % 2_000_000_000L) + 11L)
        val root = intArrayOf(0x9a3c64, 0xc0822c, 0xc64430)[variant % 3]
        val tip = intArrayOf(0xf4acc6, 0xffe69c, 0xffb28a)[variant % 3]
        val wide = floatArrayOf(1.05f, 1.18f, 0.90f)[variant % 3]
        val levels = pick(4, 3, 3, 2)
        val stems = 4
        fun MeshBuffer.split(x: Float, y: Float, lean: Float, long: Float, thick: Float, level: Int) {
            val ex = x + sin(lean) * long * wide; val ey = y + cos(lean) * long
            fun z(px: Float) = px * px * 0.22f
            val mx = (x + ex) / 2 + cos(lean) * long * 0.05f; val my = (y + ey) / 2
            val at = 1f - level.toFloat() / levels
            tubeTinted(
                floatArrayOf(x, y, z(x), mx, my, z(mx), ex, ey, z(ex)), if (level > levels - 2) pick(2, 1, 1, 1) else 1, 3,
                { thick * (1 - 0.3f * it) },
            ) { t -> mixed(root, tip, at + t / levels) }
            if (level == 1) return
            val open = 0.20f + 0.03f * (levels - level)
            for (side in floatArrayOf(-1f, 1f)) {
                split(ex, ey, lean + side * open * d.range(0.75f, 1.25f), long * d.range(0.78f, 0.95f), max(thick * 0.7f, 0.011f), level - 1)
            }
        }
        solid(dark = -0.1f, shade = 0.75f, line = pick(0.45f, 0f, 0f, 0f)) {
            ball(0f, 0.05f, 0f, 0.34f, 0.13f, 0.28f, pick(3, 3, 2, 2), pick(8, 6, 5, 4)) { up ->
                mixed(0x142c38, 0x2c5c62, 0.3f + 0.5f * up.coerceAtLeast(0f))
            }
            // Commanding tall hero sea-fan spire (~1.65..1.90 m).
            for (i in 0 until stems) {
                val lean = ((i + 0.5f) / stems - 0.5f) * 2.05f
                split(0f, 0.04f, lean, floatArrayOf(0f, 0f, 0.78f, 0.66f, 0.55f)[levels] * (1 - 0.12f * abs(lean)), 0.040f, levels)
            }
        }
        if (level < 2) {
            val fol = FoliageBuilder()
            // Two staggered overlapping smaller daughter fans tucked in front/aside for depth and height contrast.
            addFanLace(fol, d, -0.22f, 0.10f, 0.20f, 0.85f, height = d.range(0.78f, 1.02f), rootHex = intArrayOf(0xb8382c, 0x9a3a64, 0xc27e2c)[variant % 3], tipHex = intArrayOf(0xffb48a, 0xf6b8cc, 0xffe69c)[variant % 3], depth = pick(3, 2, 0, 0))
            addFanLace(fol, d, 0.24f, 0.08f, -0.16f, -0.75f, height = d.range(0.45f, 0.64f), rootHex = root, tipHex = tip, depth = pick(3, 2, 0, 0))
            addAnemoneCrown(fol, d, 0.20f, 0.10f, 0.22f, r = 0.15f, tall = 0.11f, paletteIdx = variant + 1, tentacles = pick(10, 7, 0, 0))
            foliage(fol)
        }
    }

    /** Multi-tiered asymmetric pagoda table coral: one broad leading canopy stepping down into overlapping low skirts. */
    fun plateCoral(b: ItemBuilder, variant: Int, seed: Long = 3607L + variant * 157L) = with(b) {
        val d = Dice(abs((seed * 48271L + variant * 59L + 3607L) % 2_000_000_000L) + 13L)
        val deep = intArrayOf(0x1b6476, 0x2a7658, 0x8a4258)[variant % 3]
        val fresh = intArrayOf(0x5eb8b4, 0x98c988, 0xe29894)[variant % 3]
        val rim = intArrayOf(0xecf2dc, 0xf4eec4, 0xfae6d6)[variant % 3]
        val sides = pick(11, 9, 7, 5)
        val plates = pick(5, 4, 3, 3)
        val leadH = d.range(1.22f, 1.48f)
        solid(dark = -0.12f, line = pick(0.55f, 0.45f, 0f, 0f)) {
            color(deep, 0.68f)
            tube(floatArrayOf(0f, -0.08f, 0f, 0.08f, leadH * 0.52f, 0.04f, 0f, leadH * 0.94f, 0f), pick(4, 3, 2, 1), pick(6, 5, 4, 3)) { 0.22f - 0.10f * it }
            for (i in 0 until plates) {
                val frac = i.toFloat() / max(1, plates - 1)
                val turn = i * 2.25f + d.range(-0.28f, 0.28f)
                // Broad leading canopy near the upper-mid tier + smaller lower/upper overlapping shelves.
                val size = (if (i == plates - 2) 0.78f else 0.62f - abs(frac - 0.65f) * 0.34f) * d.range(0.92f, 1.10f)
                val off = 0.26f * (1f - 0.45f * frac)
                val y = 0.20f + frac * (leadH - 0.22f)
                val wave = d.range(0f, TURN)
                val ring = floatArrayOf(0f, 0.55f, 1f, 0.92f, 0.4f, 0f)
                val rise = floatArrayOf(0.02f, 0.05f, 0.17f, 0.10f, -0.03f, -0.07f)
                val shades = arrayOf(deep to 0.25f, fresh to 0f, rim to 0f, deep to 0f, deep to 0f, deep to 0f)
                lathe(ring.size, sides, { n, s ->
                    val (c, m) = shades[n]
                    if (n == 1 && s % 2 == 0) mixed(fresh, deep, 0.35f) else if (n > 2) color(c, 0.72f) else mixed(c, fresh, m)
                }) { n, a ->
                    val lobes = 1 + (0.12f * sin(a * 5 + wave) + 0.07f * sin(a * 3 + wave * 2)) * ring[n]
                    val r = size * ring[n] * lobes
                    floatArrayOf(cos(turn) * off + cos(a) * r, y + rise[n] * size * 1.5f + 0.05f * sin(a * 5 + wave) * ring[n] * size, sin(turn) * off - sin(a) * r)
                }
            }
            if (level < 2) {
                addBrainDome(-0.30f, 0.08f, 0.26f, 0.24f, 0.22f, pick(5, 4, 3, 2), pick(12, 8, 6, 5), 0x744620, 0xe4c678, seed)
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

    /** One clear pearl. [BubbleColumn] strings them. */
    fun pearl(b: ItemBuilder) = with(b) {
        clear {
            color(0xeaf7f0)
            ball(0f, 0f, 0f, BubbleColumn.PEARL, BubbleColumn.PEARL * 0.94f, BubbleColumn.PEARL, pick(4, 4, 3, 3), pick(8, 6, 5, 4))
        }
    }

    private inline fun curve(steps: Int, at: (Float) -> FloatArray) = floats(steps) { at(it.toFloat() / steps) }

    private inline fun floats(steps: Int, at: (Int) -> FloatArray): FloatArray {
        val out = FloatArray((steps + 1) * 3)
        for (i in 0..steps) at(i).copyInto(out, i * 3)
        return out
    }

    internal fun MeshBuffer.mixed(a: Int, b: Int, t: Float) {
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
}
