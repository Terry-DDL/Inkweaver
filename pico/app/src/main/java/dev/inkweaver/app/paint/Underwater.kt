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

    // --- kelp forest whose blades overlap ---

    fun kelp(b: ItemBuilder, variant: Int, seed: Long = 2029L + variant * 197L) = when (variant % 3) {
        0 -> overlappingRibbons(b, seed)
        1 -> canopyStalks(b, seed)
        else -> layeredCurtain(b, seed)
    }

    /** Dense overlapping S-curved giant kelp blades rising from a dark rocky holdfast. */
    private fun overlappingRibbons(b: ItemBuilder, seed: Long) = with(b) {
        val d = Dice(abs((seed * 48271L + 2029L) % 2_000_000_000L) + 13L)
        val low = intArrayOf(0x134442, 0x1e5a46, 0x2e5e32, 0x164e58, 0x3f5a28, 0x226048)
        val high = intArrayOf(0x5ec69c, 0x9cd072, 0xd8ca64, 0x6ac4b2, 0xe0b254, 0xa8d488)
        solid(line = pick(0.55f, 0.45f, 0f, 0f)) {
            // Anchoring dark reef holdfast mound.
            ball(0f, 0.05f, 0f, 0.42f, 0.16f, 0.36f, pick(4, 3, 2, 2), pick(8, 6, 5, 4)) { up ->
                mixed(0x132b34, 0x265456, 0.25f + 0.55f * up.coerceAtLeast(0f))
            }
            val count = pick(9, 7, 5, 3)
            for (i in 0 until count) {
                val a = i * 2.399f + d.range(-0.3f, 0.3f)
                val rad = 0.08f + 0.36f * sqrt((i + 0.4f) / count)
                val x = cos(a) * rad; val z = sin(a) * rad
                val h = d.range(2.6f, 4.9f) * (1.08f - 0.04f * i)
                val sway = d.range(0.28f, 0.48f)
                val phase = d.range(0f, TURN)
                val drift = d.range(0.55f, 0.95f)
                val path = curve(pick(13, 9, 5, 2)) { t ->
                    val bend = sin(t * 5.4f + phase) * sway * t.pow(0.75f) + t * t * drift
                    floatArrayOf(
                        x * (1f + 0.8f * t) + bend,
                        h * t - 0.08f,
                        z * (1f + 1.1f * t) + cos(t * 4.2f + phase) * 0.22f * t,
                    )
                }
                val wScale = d.range(0.19f, 0.29f)
                blade(path, a * 0.45f + 0.25f, d.range(1.1f, 2.0f), low[i % low.size], high[i % high.size]) { t ->
                    wScale * (0.38f + 0.62f * Painter.step(0f, 0.20f, t)) * (1f - t.pow(3.0f)) * (1f + 0.22f * sin(t * 28f + i))
                }
            }
        }
        // Additional broad overlapping ruffled foliage ribbons layered across front and back for dense forest feel.
        if (level < 3) {
            val fol = FoliageBuilder()
            val extra = pick(9, 6, 3, 0)
            for (i in 0 until extra) {
                val a = i * 2.1f + d.range(-0.4f, 0.4f)
                val rad = d.range(0.14f, 0.54f)
                val x0 = cos(a) * rad; val z0 = sin(a) * rad
                val h = d.range(1.9f, 4.2f)
                val phase = d.range(0f, TURN)
                val drift = d.range(0.45f, 0.85f)
                val cLow = Painter.rgb(low[(i + 2) % low.size])
                val cHigh = Painter.rgb(high[(i + 2) % high.size])
                addRuffledKelpRibbon(fol, x0, z0, h, drift, phase, a + 0.9f, d.range(0.20f, 0.30f), cLow, cHigh, pick(10, 7, 4, 0))
            }
            foliage(fol)
        }
    }

    /** Curving bull-kelp stalks carrying cascading overlapping curtains of broad lance fronds. */
    private fun canopyStalks(b: ItemBuilder, seed: Long) = with(b) {
        val d = Dice(abs((seed * 48271L + 2203L) % 2_000_000_000L) + 17L)
        solid(line = pick(0.5f, 0.4f, 0f, 0f)) {
            ball(0f, 0.05f, 0f, 0.38f, 0.14f, 0.34f, pick(4, 3, 2, 2), pick(8, 6, 5, 4)) { up ->
                mixed(0x142d36, 0x2a5c54, 0.25f + 0.55f * up.coerceAtLeast(0f))
            }
            val stalks = pick(4, 3, 3, 2)
            for (i in 0 until stalks) {
                val a = i * 2.3f + d.range(-0.3f, 0.3f)
                val x = cos(a) * (0.14f + 0.10f * i); val z = sin(a) * (0.14f + 0.10f * i)
                val h = d.range(3.0f, 4.7f)
                val ph = d.range(0f, TURN)
                fun stem(t: Float) = floatArrayOf(
                    x + sin(t * 4.5f + ph) * 0.28f * t + 0.58f * t * t,
                    h * t - 0.08f,
                    z + cos(t * 3.6f + ph) * 0.18f * t,
                )
                color(0x3a522a)
                tube(floats(4) { stem(it / 4f) }, pick(8, 6, 4, 2), pick(4, 4, 3, 3)) { 0.030f * (1f - 0.62f * it) }
                // Buoyant float bulb near upper third.
                if (level < 2) {
                    val top = stem(0.84f)
                    color(0x889e48)
                    ball(top[0], top[1], top[2], 0.06f, 0.08f, 0.06f, 3, 5)
                }
                val fronds = pick(7, 6, 4, 3)
                for (n in 0 until fronds) {
                    val t = 0.22f + 0.76f * n / max(1, fronds - 1)
                    val from = stem(t)
                    val side = if (n % 2 == 0) 1f else -1f
                    val long = d.range(0.75f, 1.15f) * (1.18f - 0.45f * t)
                    val path = curve(pick(4, 3, 2, 2)) { u ->
                        floatArrayOf(
                            from[0] + long * u * (0.42f + 0.55f * u) + 0.06f * u,
                            from[1] + long * 0.65f * u - 0.34f * u * u,
                            from[2] + side * long * 0.68f * u.pow(0.82f),
                        )
                    }
                    blade(path, 0.25f + side * 0.25f, 0.6f, 0x265c3e, if (n % 3 == 0) 0xd6b456 else 0x8cc064) { u ->
                        0.15f * sin((0.10f + 0.90f * u) * PI.toFloat()).coerceAtLeast(0f).pow(0.68f)
                    }
                }
            }
        }
        if (level < 3) {
            val fol = FoliageBuilder()
            for (i in 0 until pick(6, 4, 2, 0)) {
                val a = i * 1.9f + d.range(-0.3f, 0.3f)
                addRuffledKelpRibbon(
                    fol, cos(a) * 0.42f, sin(a) * 0.42f, d.range(1.6f, 3.1f),
                    d.range(0.45f, 0.75f), d.range(0f, TURN), a + 1.1f, d.range(0.16f, 0.24f),
                    Painter.rgb(0x18524a), Painter.rgb(0x88c87a), pick(8, 6, 4, 0),
                )
            }
            foliage(fol)
        }
    }

    /** Multi-depth layered curtain of broad malachite rear blades and sunlit olive-gold front blades. */
    private fun layeredCurtain(b: ItemBuilder, seed: Long) = with(b) {
        val d = Dice(abs((seed * 48271L + 2411L) % 2_000_000_000L) + 19L)
        solid(line = pick(0.5f, 0.4f, 0f, 0f)) {
            ball(0f, 0.05f, 0f, 0.44f, 0.14f, 0.34f, pick(4, 3, 2, 2), pick(8, 6, 5, 4)) { up ->
                mixed(0x122a33, 0x245254, 0.25f + 0.55f * up.coerceAtLeast(0f))
            }
            val count = pick(8, 6, 5, 3)
            for (i in 0 until count) {
                val frac = i.toFloat() / max(1, count - 1) - 0.5f
                val x = frac * 0.72f + d.range(-0.08f, 0.08f)
                val z = (if (i % 2 == 0) -0.28f else 0.28f) + d.range(-0.14f, 0.14f)
                val h = d.range(2.4f, 4.4f)
                val ph = d.range(0f, TURN)
                val path = curve(pick(10, 7, 5, 2)) { t ->
                    floatArrayOf(
                        x + 0.65f * t.pow(1.8f) + sin(t * 4.8f + ph) * 0.24f * t,
                        h * sin(t * 1.62f) / 0.99f - 0.08f,
                        z + cos(t * 3.8f + ph) * 0.18f * t,
                    )
                }
                val dark = i % 2 == 0
                blade(path, 1.35f + d.range(-0.4f, 0.4f), 0.9f, if (dark) 0x144b48 else 0x2e6438, if (dark) 0x62b890 else 0xc8cc66) { t ->
                    0.18f * (0.4f + 0.6f * Painter.step(0f, 0.18f, t)) * (1f - t.pow(2.5f)) * (1f + 0.18f * sin(t * 22f + i))
                }
            }
        }
        if (level < 3) {
            val fol = FoliageBuilder()
            for (i in 0 until pick(10, 6, 3, 0)) {
                val frac = (i % 5) / 4f - 0.5f
                val z = if (i < 5) -0.34f else 0.34f
                addRuffledKelpRibbon(
                    fol, frac * 0.85f + d.range(-0.1f, 0.1f), z + d.range(-0.14f, 0.14f),
                    d.range(1.8f, 3.8f), d.range(0.5f, 0.9f), d.range(0f, TURN),
                    1.2f + d.range(-0.5f, 0.5f), d.range(0.18f, 0.27f),
                    Painter.rgb(if (i % 2 == 0) 0x164f4c else 0x356436),
                    Painter.rgb(if (i % 2 == 0) 0x6ec6a0 else 0xd8c868),
                    pick(9, 6, 4, 0),
                )
            }
            foliage(fol)
        }
    }

    private fun addRuffledKelpRibbon(
        fol: FoliageBuilder, x0: Float, z0: Float, h: Float, drift: Float, phase: Float,
        face: Float, halfW: Float, low: FloatArray, high: FloatArray, steps: Int,
    ) {
        if (steps < 2) return
        val ribColor = FoliageBuilder.blend(low, Painter.rgb(0x0f2d30), 0.45f)
        var pL = -1; var pC = -1; var pR = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val cx = x0 + sin(t * 5.2f + phase) * 0.30f * t + drift * t * t
            val cy = h * t - 0.05f
            val cz = z0 + cos(t * 4.0f + phase) * 0.20f * t
            val ang = face + t * 1.15f
            val sx = cos(ang); val sz = sin(ang)
            val w = halfW * (0.35f + 0.65f * Painter.step(0f, 0.18f, t)) * (1f - t.pow(2.8f)) * (1f + 0.24f * sin(t * 26f + phase))
            val ruffle = 0.05f * sin(t * 22f + phase) * (1f - t * 0.5f)
            val col = FoliageBuilder.blend(low, high, t.pow(0.85f))
            val ink = 0.85f - 0.45f * t
            if (i == steps) {
                val tip = fol.vertex(cx, cy, cz, high, 0.35f)
                fol.triangle(pL, pC, tip); fol.triangle(pC, pR, tip)
            } else {
                val l = fol.vertex(cx - sx * w, cy + ruffle, cz - sz * w, col, ink)
                val c = fol.vertex(cx, cy, cz, FoliageBuilder.blend(ribColor, col, t * 0.65f), ink + 0.1f)
                val r = fol.vertex(cx + sx * w, cy - ruffle, cz + sz * w, col, ink)
                if (i > 0) {
                    fol.triangle(pL, pC, c); fol.triangle(pL, c, l)
                    fol.triangle(pC, pR, r); fol.triangle(pC, r, c)
                }
                pL = l; pC = c; pR = r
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
            val tubeScale = if (heroMode == 2) 1.12f else 0.78f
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
                tube(floatArrayOf(sx, 0.06f, sz, sx + 0.05f, 0.78f, sz, sx, 1.48f, sz), pick(4, 3, 2, 1), pick(6, 5, 4, 3)) { 0.16f - 0.07f * it }
            }
            for (i in 0 until shelfCount) {
                val sy = if (heroMode == 2) 0.30f + i * 0.32f else 0.28f + i * 0.20f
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

            // Branching staghorn coral: commanding 1.85..2.05 m hero when heroMode == 0, lower overlapping companion otherwise.
            val depth = pick(3, 2, 2, 1)
            val stagScale = when (heroMode) { 0 -> 1.28f; 1 -> 0.72f; else -> 0.58f }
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
            val fanH = if (heroMode == 1) d.range(1.68f, 1.96f) else d.range(0.75f, 1.05f)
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
