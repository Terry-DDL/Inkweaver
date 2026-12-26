package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.paint.Blossoms.cushion
import dev.inkweaver.app.paint.StandingBrush.curvedLeaf
import dev.inkweaver.app.paint.StandingBrush.livingTube
import dev.inkweaver.app.paint.StandingBrush.strokeCloud
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Pine, plum, willow, bamboo, reed and lotus. Seeded generators keep silhouettes lively and within reach. */
internal object Trees {
    private const val TURN = 2f * PI.toFloat()

    // Living bark pairs (crevice ink-umber -> warm weathered ridge + optional root moss).
    private const val PINE_BARK_DARK = 0x3b2721
    private const val PINE_BARK_WARM = 0x7c543e
    private const val PINE_MOSS = 0x3a5d43

    private const val PLUM_BARK_DARK = 0x322324
    private const val PLUM_BARK_WARM = 0x6f5349
    private const val PLUM_MOSS = 0x45634a

    private const val WILLOW_BARK_DARK = 0x413227
    private const val WILLOW_BARK_WARM = 0x826b51
    private const val WILLOW_MOSS = 0x4b6a46

    private val BARK_INK = Painter.rgb(0x211718)

    private val NEEDLE_DEEP = floatArrayOf(0.04f, 0.16f, 0.19f)
    private val NEEDLE_LOW = floatArrayOf(0.08f, 0.29f, 0.26f)
    private val NEEDLE_MID = floatArrayOf(0.15f, 0.45f, 0.34f)
    private val NEEDLE_HIGH = floatArrayOf(0.32f, 0.64f, 0.41f)

    private val WILLOW_SHADE = floatArrayOf(0.12f, 0.30f, 0.21f)
    private val WILLOW_LOW = floatArrayOf(0.24f, 0.50f, 0.25f)
    private val WILLOW_HIGH = floatArrayOf(0.56f, 0.76f, 0.32f)

    private val LEAF_DEEP = floatArrayOf(0.07f, 0.25f, 0.18f)
    private val LEAF_LOW = floatArrayOf(0.13f, 0.38f, 0.22f)
    private val LEAF_HIGH = floatArrayOf(0.38f, 0.64f, 0.31f)

    private fun treeDice(seed: Long, variant: Int, salt: Long) =
        Dice(abs((seed * 6364136223846793005L + variant * 131L + salt) % 2_000_000_000L) + 19L)

    /** A trunk that wanders in a living S-bend and returns smooth sample points along it. */
    private class Trunk(val control: FloatArray, val radius: Float, val height: Float) {
        private val sampled = checkNotNull(Curve.sample(control, 36))

        fun at(u: Float): FloatArray {
            val f = (u * 36f).coerceIn(0f, 35.999f)
            val i = f.toInt(); val k = f - i
            return FloatArray(3) { Painter.mix(sampled[i * 3 + it], sampled[(i + 1) * 3 + it], k) }
        }

        fun thickness(u: Float) = radius * (1f - 0.78f * u) + radius * 0.85f * exp(-u * 13f)
    }

    private fun gnarledTrunk(d: Dice, height: Float, radius: Float, lean: Float, sCoil: Float, yaw: Float): Trunk {
        val control = FloatArray(7 * 3)
        val phase = d.range(0f, TURN)
        val cy = cos(yaw); val sy = sin(yaw)
        for (i in 0..6) {
            val u = i / 6f
            // Living calligraphic S-bend: anchored root, sweeping crane-neck curve, graceful recovery.
            val sweep = lean * u.pow(0.84f) + sCoil * sin(u * 4.9f + phase * 0.35f) * sin(u * PI.toFloat()).coerceAtLeast(0f)
            val cross = sCoil * 0.65f * cos(u * 3.8f + phase) * sin(u * PI.toFloat()).coerceAtLeast(0f)
            val x = sweep * cy - cross * sy
            val z = sweep * sy + cross * cy
            val y = if (i == 0) -0.10f else height * u.pow(0.95f)
            control[i * 3] = x; control[i * 3 + 1] = y; control[i * 3 + 2] = z
        }
        return Trunk(control, radius, height)
    }

    /**
     * Renders a living gnarled trunk with painted bark variation, grasping surface roots,
     * smoothly tapering branches, and subtle ink bark fissures.
     * Thin twigs are placed without heavy contour shells so they never read as bloated black sticks.
     */
    private fun ItemBuilder.livingWood(
        t: Trunk,
        majorBranches: List<Pair<FloatArray, Float>>,
        twigs: List<Pair<FloatArray, Float>>,
        darkHex: Int,
        warmHex: Int,
        mossHex: Int,
        d: Dice,
        lobes: Float = 0.22f,
        twist: Float = 3.0f,
        roots: Int = 5,
    ) {
        val barkLines = FoliageBuilder()
        solid(dark = 0.10f, line = pick(0.55f, 0.45f, 0.35f, 0f)) {
            val steps = pick(15, 10, 6, 4)
            val sides = pick(8, 6, 5, 4)
            val path = livingTube(t.control, steps, sides, lobes, twist, darkHex, warmHex, mossHex) { t.thickness(it) }
            if (level < 3) {
                val rootCount = pick(roots, (roots * 2 / 3).coerceAtLeast(3), 2, 0)
                for (r in 0 until rootCount) {
                    val a = r * TURN / rootCount + d.range(-0.35f, 0.35f)
                    val len = t.radius * d.range(2.6f, 4.0f)
                    val bend = d.range(-0.35f, 0.35f)
                    val rc = floatArrayOf(
                        cos(a) * t.radius * 0.32f, t.radius * 1.35f, sin(a) * t.radius * 0.32f,
                        cos(a + bend * 0.4f) * len * 0.45f, t.radius * 0.52f, sin(a + bend * 0.4f) * len * 0.45f,
                        cos(a + bend) * len * 0.80f, 0.08f, sin(a + bend) * len * 0.80f,
                        cos(a + bend * 0.7f) * len, -0.05f, sin(a + bend * 0.7f) * len,
                    )
                    livingTube(rc, pick(4, 3, 2), pick(5, 4, 3), 0.14f, 0.8f, darkHex, warmHex, mossHex) { t.radius * 0.46f * (1f - 0.76f * it) }
                }
            }
            if (level < 2) {
                val strokeCount = pick(16, 8, 0, 0)
                for (k in 0 until strokeCount) {
                    val i0 = (d.range(0.06f, 0.74f) * steps).toInt().coerceIn(0, steps - 2)
                    val lenSteps = pick(3, 2, 1)
                    val a0 = d.range(0f, TURN)
                    var prevL = -1; var prevR = -1
                    for (s in 0..lenSteps) {
                        val idx = (i0 + s).coerceAtMost(steps)
                        val u = idx.toFloat() / steps
                        val r = t.thickness(u) * 1.07f
                        val ang = a0 + 0.22f * s
                        val px = path[idx * 3] + cos(ang) * r
                        val py = path[idx * 3 + 1]
                        val pz = path[idx * 3 + 2] + sin(ang) * r
                        val w = t.radius * 0.072f * (0.25f + sin(s.toFloat() / lenSteps * PI.toFloat()).coerceAtLeast(0f))
                        val tx = -sin(ang) * w; val tz = cos(ang) * w
                        val l = barkLines.vertex(px - tx, py, pz - tz, BARK_INK, 0.88f)
                        val rV = barkLines.vertex(px + tx, py, pz + tz, BARK_INK, 0.88f)
                        if (s > 0) { barkLines.triangle(prevL, l, rV); barkLines.triangle(prevL, rV, prevR) }
                        prevL = l; prevR = rV
                    }
                }
            }
        }
        val keptMajor = if (level == 3) majorBranches.take(4) else majorBranches
        if (keptMajor.isNotEmpty()) {
            solid(dark = 0.08f, line = if (level < 2) 0.42f else 0f) {
                for ((path, r) in keptMajor) {
                    livingTube(path, pick(6, 4, 3, 2), pick(5, 4, 4, 3), 0.14f, 1.3f, darkHex, warmHex) {
                        r * (1f - 0.76f * it).pow(1.08f)
                    }
                }
            }
        }
        if (twigs.isNotEmpty() && level < 3) {
            // Fine outer shoots have no dark contour shell so they taper gracefully into the blossoms/needles.
            solid(dark = 0.06f, line = 0f) {
                for ((path, r) in twigs) {
                    livingTube(path, pick(4, 3, 2, 1), pick(4, 3, 3, 3), 0.08f, 0.6f, darkHex, warmHex) {
                        r * (1f - 0.82f * it)
                    }
                }
            }
        }
        if (level < 2) foliage(barkLines)
    }

    /**
     * Sculpted Song-painting pine needle cloud (*songzhen yun*) built as billowing groups of curved
     * brush-stroke fans (never flat horizontal plates): deep shaded under-strokes below, stepped
     * arched needle clusters around the body, and sunlit mineral malachite strokes crowning the top.
     */
    private fun ItemBuilder.pineStrokeCloud(
        d: Dice, cx: Float, cy: Float, cz: Float, wide: Float, thick: Float,
    ) {
        val baseYaw = d.range(0f, TURN)
        // 1. Deep shaded under-strokes cupping the underside for rich depth in the shade.
        val underCount = pick(4, 3, 2, 1)
        for (i in 0 until underCount) {
            val a = baseYaw + i * TURN / underCount + d.range(-0.26f, 0.26f)
            val ca = cos(a); val sa = sin(a)
            val rad = wide * d.range(0.24f, 0.38f)
            val w = wide * d.range(0.64f, 0.84f)
            val droop = thick * d.range(0.14f, 0.28f)
            sheet(
                PaintTexture.NEEDLES,
                floatArrayOf(
                    cx + ca * rad * 0.15f, cy - droop, cz + sa * rad * 0.15f,
                    cx + ca * rad * 0.78f, cy + thick * 0.14f, cz + sa * rad * 0.78f,
                    cx + ca * rad * 1.12f, cy + thick * 0.34f, cz + sa * rad * 1.12f,
                ),
                -sa, ca, w, NEEDLE_DEEP, NEEDLE_LOW,
            )
        }
        // 2. Stepped asymmetric mid-and-upper billowing brush-stroke fans arching upward at varied tilts.
        val crestCount = pick(5, 4, 2, 1)
        for (i in 0 until crestCount) {
            val a = baseYaw + 0.52f + i * TURN / crestCount + d.range(-0.28f, 0.28f)
            val ca = cos(a); val sa = sin(a)
            val tier = if (i == 0) 0.16f else d.range(0.26f, 0.52f)
            val ox = cx + ca * wide * tier * 0.55f + d.range(-wide * 0.10f, wide * 0.10f)
            val oz = cz + sa * wide * tier * 0.55f + d.range(-wide * 0.10f, wide * 0.10f)
            val yBase = cy + thick * (if (i == 0) 0.18f else d.range(0.02f, 0.24f))
            val h = thick * (if (i == 0) d.range(0.95f, 1.18f) else d.range(0.68f, 0.98f))
            val w = wide * d.range(0.58f, 0.82f)
            val lean = wide * d.range(0.12f, 0.26f)
            sheet(
                PaintTexture.NEEDLES,
                floatArrayOf(
                    ox, yBase, oz,
                    ox + ca * lean * 0.55f, yBase + h * 0.58f, oz + sa * lean * 0.55f,
                    ox + ca * lean, yBase + h, oz + sa * lean,
                ),
                -sa, ca, w, NEEDLE_LOW, NEEDLE_HIGH,
            )
        }
    }

    /** Huangshan / shan shui pine: living bent trunk, tapering welcoming boughs, billowing brush-stroke needle clouds. */
    fun pine(b: ItemBuilder, variant: Int, seed: Long = 701L + variant * 37L) = with(b) {
        val d = treeDice(seed, variant, 701L)
        val yaw = d.range(-0.45f, 0.45f) + variant * 0.55f
        val lean = floatArrayOf(0.88f, 1.38f, 0.54f)[variant % 3] * d.range(0.88f, 1.14f)
        val coil = floatArrayOf(0.48f, 0.64f, 0.40f)[variant % 3] * d.range(0.88f, 1.14f)
        val height = d.range(4.65f, 5.45f)
        val t = gnarledTrunk(d, height, d.range(0.18f, 0.22f), lean, coil, yaw)
        val major = ArrayList<Pair<FloatArray, Float>>()
        val forks = ArrayList<Pair<FloatArray, Float>>()

        val heroDir = yaw + (if (variant % 2 == 0) 0.25f else -0.35f) + d.range(-0.25f, 0.25f)
        val tierCount = 7
        for (i in 0 until tierCount) {
            val u = 0.38f + 0.60f * i / (tierCount - 1)
            val o = t.at(u)
            val isHero = i == 0 || (variant == 1 && i == 1)
            val a = if (isHero) heroDir + i * 0.35f else heroDir + i * 2.25f + d.range(-0.35f, 0.35f)
            val long = (if (isHero) d.range(2.05f, 2.55f) else (2.05f - 1.15f * u) * d.range(0.82f, 1.16f) + 0.50f)
            val dip = d.range(0.18f, 0.36f)
            val lift = d.range(0.10f, 0.30f)
            val ca = cos(a); val sa = sin(a)
            val mid1 = floatArrayOf(o[0] + ca * long * 0.38f, o[1] - dip, o[2] + sa * long * 0.38f)
            val mid2 = floatArrayOf(o[0] + ca * long * 0.72f - sa * 0.14f, o[1] - dip * 0.22f + lift * 0.42f, o[2] + sa * long * 0.72f + ca * 0.14f)
            val tip = floatArrayOf(o[0] + ca * long, o[1] + lift, o[2] + sa * long)
            val rBough = (0.072f - 0.028f * u) * (if (isHero) 1.22f else 1f)
            major.add(floatArrayOf(o[0], o[1], o[2], mid1[0], mid1[1], mid1[2], mid2[0], mid2[1], mid2[2], tip[0], tip[1], tip[2]) to rBough)

            if (level < 2 && i < 5) {
                val sideSign = if (i % 2 == 0) 1f else -1f
                val fa = a + sideSign * d.range(0.55f, 0.90f)
                val fLen = long * d.range(0.36f, 0.52f)
                val fTip = floatArrayOf(mid2[0] + cos(fa) * fLen, mid2[1] + d.range(0.08f, 0.24f), mid2[2] + sin(fa) * fLen)
                forks.add(floatArrayOf(mid2[0], mid2[1], mid2[2], (mid2[0] + fTip[0]) * 0.5f, mid2[1] - 0.05f, (mid2[2] + fTip[2]) * 0.5f, fTip[0], fTip[1], fTip[2]) to rBough * 0.52f)
                pineStrokeCloud(d, fTip[0], fTip[1] + 0.08f, fTip[2], d.range(0.95f, 1.26f) * (1f - 0.14f * u), d.range(0.58f, 0.78f))
            }

            val padScale = (1.44f - 0.26f * u) * (if (isHero) 1.16f else 1f)
            pineStrokeCloud(d, mid2[0], mid2[1] + 0.12f, mid2[2], padScale * d.range(0.92f, 1.15f), padScale * 0.62f)
            pineStrokeCloud(d, tip[0], tip[1] + 0.10f, tip[2], padScale * d.range(0.98f, 1.24f), padScale * 0.64f)
        }
        val crown = t.at(0.98f)
        pineStrokeCloud(d, crown[0], crown[1] + 0.16f, crown[2], d.range(1.75f, 2.15f), d.range(0.96f, 1.22f))
        livingWood(t, major, forks, PINE_BARK_DARK, PINE_BARK_WARM, PINE_MOSS, d, lobes = 0.24f, twist = 3.5f, roots = 5)
    }

    /**
     * Winter ink plum (*Laomei*): living curved trunk, smoothly tapering crooked boughs and delicate whip shoots
     * carrying lush asymmetric clouds of curved 5-petal blossoms and crimson buds.
     */
    fun plum(b: ItemBuilder, variant: Int, seed: Long = 911L + variant * 53L) = with(b) {
        val d = treeDice(seed, variant, 911L)
        val yaw = d.range(-0.4f, 0.4f) + variant * 0.7f
        val lean = floatArrayOf(0.92f, 0.56f, 1.15f)[variant % 3] * d.range(0.88f, 1.14f)
        val height = d.range(3.05f, 3.55f)
        val t = gnarledTrunk(d, height, d.range(0.16f, 0.20f), lean, 0.52f, yaw)
        val major = ArrayList<Pair<FloatArray, Float>>()
        val twigs = ArrayList<Pair<FloatArray, Float>>()
        val sprays = ArrayList<Pair<FloatArray, Float>>()

        val boughCount = 5
        for (i in 0 until boughCount) {
            val u = 0.36f + 0.62f * i / (boughCount - 1)
            val o = t.at(u)
            val a1 = yaw + i * 2.15f + d.range(-0.32f, 0.32f)
            val l1 = d.range(0.62f, 0.94f) * (1.12f - 0.34f * u)
            val r1 = d.range(0.12f, 0.36f)
            val p1 = floatArrayOf(o[0] + cos(a1) * l1, o[1] + r1, o[2] + sin(a1) * l1)

            val kink = (if (i % 2 == 0) 1f else -1f) * d.range(0.68f, 1.10f)
            val a2 = a1 + kink
            val l2 = d.range(0.56f, 0.88f) * (1.08f - 0.30f * u)
            val r2 = d.range(0.36f, 0.74f)
            val p2 = floatArrayOf(p1[0] + cos(a2) * l2, p1[1] + r2, p1[2] + sin(a2) * l2)

            val a3 = a2 - kink * d.range(0.42f, 0.78f)
            val l3 = d.range(0.44f, 0.78f)
            val r3 = d.range(0.28f, 0.62f)
            val p3 = floatArrayOf(p2[0] + cos(a3) * l3, p2[1] + r3, p2[2] + sin(a3) * l3)

            // Continuous living curve along the bough (tapering cleanly from shoulder to tip).
            major.add(floatArrayOf(o[0], o[1], o[2], p1[0], p1[1], p1[2], p2[0], p2[1], p2[2], p3[0], p3[1], p3[2]) to (0.058f - 0.018f * u))
            sprays.add(p2 to d.range(1.05f, 1.32f))
            sprays.add(p3 to d.range(0.88f, 1.15f))

            // Slender arching flowering whip shoots springing off the elbows (no black contour shell).
            val shootCount = if (level < 2) 2 else 1
            for (s in 0 until shootCount) {
                val base = if (s == 0) p1 else p2
                val sa = (if (s == 0) a1 else a2) + (if (s == 0) -kink else kink) * d.range(0.58f, 0.96f)
                val sl = d.range(0.62f, 1.05f)
                val sr = d.range(0.42f, 0.84f)
                val mid = floatArrayOf(base[0] + cos(sa) * sl * 0.52f, base[1] + sr * 0.62f + 0.08f, base[2] + sin(sa) * sl * 0.52f)
                val tip = floatArrayOf(base[0] + cos(sa + 0.14f) * sl, base[1] + sr, base[2] + sin(sa + 0.14f) * sl)
                twigs.add(floatArrayOf(base[0], base[1], base[2], mid[0], mid[1], mid[2], tip[0], tip[1], tip[2]) to 0.022f)
                if (s == 0) sprays.add(mid to d.range(0.86f, 1.12f))
                sprays.add(tip to d.range(0.82f, 1.08f))
            }
        }
        // Crown blossom cloud near the trunk apex.
        val apex = t.at(0.95f)
        sprays.add(floatArrayOf(apex[0], apex[1] + 0.22f, apex[2]) to 1.25f)

        livingWood(t, major, twigs, PLUM_BARK_DARK, PLUM_BARK_WARM, PLUM_MOSS, d, lobes = 0.22f, twist = 2.8f, roots = 4)

        // Lush ink-wash blossom clouds (three sizes + dark throat + crimson buds), well under the baseline triangle budget.
        val bloom = FoliageBuilder()
        for ((idx, pair) in sprays.withIndex()) {
            val (pt, sc) = pair
            if (level == 3 && idx % 2 == 1) continue
            with(bloom) {
                cushion(
                    d, pt[0], pt[1] + 0.04f, pt[2],
                    d.range(0.36f, 0.52f) * sc,
                    flowers = pick(8, 6, 3, 0),
                    dabs = pick(3, 3, 2, 2),
                    size = pick(0.120f, 0.138f, 0.168f) * (0.88f + 0.18f * sc),
                    full = if (level == 0) 0.42f else 0f,
                    buds = pick(3, 2, 1, 0),
                )
            }
        }
        foliage(bloom)
    }

    /** Lakeside weeping willow (*Chui Liu*): leaning living trunk, arching tapering boughs, lush sunlit/shaded curtain. */
    fun willow(b: ItemBuilder, variant: Int, seed: Long = 407L + variant * 71L) = with(b) {
        val d = treeDice(seed, variant, 407L)
        val yaw = d.range(-0.45f, 0.45f) + variant * 0.65f
        val lean = floatArrayOf(0.72f, 1.02f, 0.44f)[variant % 3] * d.range(0.88f, 1.14f)
        val height = d.range(3.75f, 4.30f)
        val t = gnarledTrunk(d, height * 0.72f, d.range(0.20f, 0.24f), lean, 0.38f, yaw)
        val major = ArrayList<Pair<FloatArray, Float>>()
        val windDir = yaw + d.range(0.5f, 1.3f)
        val windX = cos(windDir) * 0.38f
        val windZ = sin(windDir) * 0.38f

        val crownBase = t.at(0.76f)
        val boughCount = 9
        for (i in 0 until boughCount) {
            val u = 0.62f + 0.38f * i / (boughCount - 1)
            val o = t.at(u)
            val a = yaw + i * TURN / boughCount + d.range(-0.24f, 0.24f)
            val ca = cos(a); val sa = sin(a)
            val long = d.range(1.25f, 1.88f)
            val archUp = d.range(0.60f, 1.02f)
            val tipDrop = d.range(0.18f, 0.44f)
            val apex = floatArrayOf(o[0] + ca * long * 0.52f, o[1] + archUp, o[2] + sa * long * 0.52f)
            val end = floatArrayOf(o[0] + ca * long, o[1] + archUp - tipDrop, o[2] + sa * long)
            major.add(floatArrayOf(o[0], o[1], o[2], apex[0], apex[1], apex[2], end[0], end[1], end[2]) to 0.044f)

            val tiers = pick(5, 4, 2, 2)
            for (l in 0 until tiers) {
                val f = 0.24f + 0.76f * l / max(1, tiers - 1)
                val inner = l < tiers / 2
                val x = Painter.mix(o[0], end[0], f)
                val z = Painter.mix(o[2], end[2], f)
                val archH = 4f * f * (1f - f) * archUp * 0.52f + f * (archUp - tipDrop)
                val topY = o[1] + archH + 0.34f
                val hem = if (inner) d.range(0.75f, 1.35f) else d.range(0.24f, 0.85f)
                val drop = (topY - hem).coerceIn(1.35f, 3.25f)
                val outBow = if (inner) 0.14f else 0.32f
                val face = a + (if (l % 2 == 0) PI.toFloat() * 0.46f else -PI.toFloat() * 0.12f) + d.range(-0.35f, 0.35f)
                val lowCol = if (inner) WILLOW_SHADE else WILLOW_LOW
                val highCol = if (inner) WILLOW_LOW else WILLOW_HIGH
                val width = d.range(1.10f, 1.62f) * (if (inner) 0.90f else 1.05f)
                sheet(
                    PaintTexture.WILLOW,
                    floatArrayOf(
                        x + ca * outBow + windX, topY - drop, z + sa * outBow + windZ,
                        x + ca * outBow * 1.15f + windX * 0.55f, topY - drop * 0.62f, z + sa * outBow * 1.15f + windZ * 0.55f,
                        x + ca * outBow * 0.82f + windX * 0.18f, topY - drop * 0.26f, z + sa * outBow * 0.82f + windZ * 0.18f,
                        x, topY, z,
                    ),
                    cos(face), sin(face), width, lowCol, highCol,
                )
            }
        }
        for (c in 0 until pick(4, 3, 2, 1)) {
            val a = yaw + c * PI.toFloat() / pick(4, 3, 2, 1) + 0.3f
            val topY = crownBase[1] + d.range(1.15f, 1.55f)
            val drop = d.range(1.8f, 2.5f).coerceAtMost(topY - 0.55f)
            sheet(
                PaintTexture.WILLOW,
                floatArrayOf(
                    crownBase[0] + windX * 0.7f, topY - drop, crownBase[2] + windZ * 0.7f,
                    crownBase[0] + windX * 0.3f, topY - drop * 0.45f, crownBase[2] + windZ * 0.3f,
                    crownBase[0], topY, crownBase[2],
                ),
                cos(a), sin(a), d.range(1.45f, 1.95f), WILLOW_SHADE, WILLOW_HIGH,
            )
        }
        livingWood(t, major, emptyList(), WILLOW_BARK_DARK, WILLOW_BARK_WARM, WILLOW_MOSS, d, lobes = 0.20f, twist = 2.4f, roots = 5)
    }

    fun bamboo(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(233L + variant * 29)
        val sides = pick(6, 5, 4, 3)
        class Culm(val x: Float, val z: Float, val h: Float, val lx: Float, val lz: Float, val r: Float, val tone: Float)
        val culms = List(7) { i ->
            val a = i * 2.399f + d.range(-0.35f, 0.35f)
            val r = 0.88f * sqrt((i + 0.5f) / 7f)
            // Graceful outward lean with breeze bias so culms never read as rigid parallel pipes.
            val arch = d.range(0.42f, 0.88f)
            Culm(cos(a) * r, sin(a) * r, d.range(3.9f, 6.6f), cos(a) * arch + 0.25f, sin(a) * arch, d.range(0.044f, 0.064f), d.range(0.86f, 1.14f))
        }
        solid(line = if (level < 2) 0.55f else 0f) {
            for (c in culms) {
                val joints = pick(6, 5, 4, 1)
                for (s in 0 until joints) {
                    val u0 = s.toFloat() / joints; val u1 = (s + 0.965f) / joints
                    val low = vertexCount
                    for ((n, u) in floatArrayOf(u0, u1).withIndex()) {
                        // Subtle emerald-to-warm-olive climb along the culm with crisp dark node rings.
                        val baseHex = if (u < 0.45f) 0x3f6e44 else 0x6a9a4e
                        color(baseHex, c.tone * if (n == 0) 0.68f else 1.10f)
                        for (k in 0 until sides) {
                            val a = TURN * k / sides
                            val rad = c.r * (1f - 0.42f * u)
                            val bend = u * u * (0.72f + 0.28f * u)
                            vertex(c.x + c.lx * bend + cos(a) * rad, c.h * u - if (s == 0 && n == 0) 0.1f else 0f, c.z + c.lz * bend - sin(a) * rad)
                        }
                    }
                    for (k in 0 until sides) {
                        val n = (k + 1) % sides
                        triangle(low + k, low + n, low + sides + n); triangle(low + k, low + sides + n, low + sides + k)
                    }
                }
            }
        }
        for (c in culms) for (l in 0 until 5) {
            val u = 0.48f + 0.125f * l
            val a = d.range(0f, TURN)
            val size = d.range(0.78f, 1.14f)
            val tilt = d.range(0.24f, 0.54f)
            if (level == 3 && l % 2 == 1) continue
            val bend = u * u * (0.72f + 0.28f * u)
            val x = c.x + c.lx * bend; val y = c.h * u; val z = c.z + c.lz * bend
            val lowCol = if (l < 2) LEAF_DEEP else LEAF_LOW
            for (cross in 0 until pick(2, 2, 1, 1)) {
                val f = a + cross * 1.45f
                val ox = -sin(f) * tilt * size * 0.62f; val oz = cos(f) * tilt * size * 0.62f
                sheet(
                    PaintTexture.NEEDLES,
                    floatArrayOf(x - ox * 0.2f, y + size * 0.12f, z - oz * 0.2f, x + ox, y - size * 0.52f, z + oz),
                    cos(f), sin(f), size, lowCol, LEAF_HIGH,
                )
            }
        }
    }

    fun reed(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(131L + variant * 19)
        solid(dark = 0.25f, line = 0f) {
            for (i in 0 until pick(5, 4, 3, 2)) {
                val a = i * 2.4f + d.range(-0.4f, 0.4f)
                val r = d.range(0.03f, 0.26f)
                val h = d.range(0.75f, 1.75f)
                val bend = d.range(0.05f, 0.42f)
                val x = cos(a) * r; val z = sin(a) * r
                color(if (i % 2 == 0) 0x6b5a34 else 0x5d6f3c)
                tube(
                    floatArrayOf(x, -0.12f, z, x + cos(a) * bend * 0.2f, h * 0.6f, z + sin(a) * bend * 0.2f, x + cos(a) * bend, h, z + sin(a) * bend),
                    pick(4, 3, 2, 1), 3,
                ) { 0.016f * (1 - 0.6f * it) }
                if (variant < 2 && level < 2 && i % 2 == variant) {
                    color(0x8a5230)
                    ball(x + cos(a) * bend, h + 0.05f, z + sin(a) * bend, 0.032f, 0.13f, 0.032f, 3, 4)
                }
            }
        }
    }

    fun lotus(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(577L + variant * 23)
        val sides = pick(16, 14, 12, 10)
        solid(line = 0f) {
            for (i in 0 until pick(4, 3, 3, 2)) {
                val a = i * 2.2f + d.range(-0.3f, 0.3f)
                val r = d.range(0.26f, 0.44f)
                val at = if (i == 0) 0.12f else d.range(0.42f, 0.66f)
                val y = 0.035f + i * 0.012f
                val cx = cos(a) * at; val cz = sin(a) * at
                val notch = d.range(0f, 6.28f)
                color(0x8fb86a)
                val middle = vertex(cx, y - 0.012f, cz)
                val rings = if (level < 2) floatArrayOf(0.62f, 1f) else floatArrayOf(1f)
                for ((n, ring) in rings.withIndex()) for (s in 0..sides) {
                    color(if (n == rings.size - 1) 0x2c5f48 else if (s % 2 == 0) 0x5f9a63 else 0x4f8a5c)
                    val f = notch + 0.22f + (2 * PI.toFloat() - 0.44f) * s / sides
                    vertex(cx + cos(f) * r * ring, y + if (n == rings.size - 1) 0.02f else 0f, cz - sin(f) * r * ring)
                }
                for (s in 0 until sides) {
                    triangle(middle, middle + 1 + s, middle + 2 + s)
                    if (rings.size > 1) {
                        val o = middle + 1 + s; val e = o + sides + 1
                        triangle(o, e, e + 1); triangle(o, e + 1, o + 1)
                    }
                }
            }
        }
        if (variant == 2) return@with
        val h = if (variant == 0) 0.62f else 0.44f
        solid(line = 0f) {
            color(0x4c7c40)
            tube(floatArrayOf(0f, -0.1f, 0f, 0.03f, h * 0.5f, 0.02f, 0f, h, 0f), pick(3, 2, 1, 1), 3) { 0.014f }
            if (level < 2) {
                // Companion bud stem rising beside the main flower.
                val bh = h * 0.72f
                tube(floatArrayOf(0.18f, -0.1f, 0.14f, 0.21f, bh * 0.5f, 0.16f, 0.24f, bh, 0.18f), 2, 3) { 0.011f }
            }
        }
        solid(dark = -0.12f, shade = 0.55f, line = 0f) {
            for (layer in 0 until pick(2, 2, 1, 1)) {
                val count = pick(7, 6, 5, 4)
                for (i in 0 until count) {
                    val a = 2 * PI.toFloat() * (i + layer * 0.5f) / count
                    petal(a, h, if (layer == 0) 0.21f else 0.13f, if (layer == 0) 0.15f else 0.22f)
                }
            }
            if (level < 2) {
                color(0x7c1d34); dot(0f, h + 0.035f, 0f, 0.042f)
                color(GOLD); dot(0f, h + 0.068f, 0f, 0.030f)
                // Plump closed lotus bud beside the open blossom.
                val bh = h * 0.72f
                ball(0.24f, bh + 0.06f, 0.18f, 0.038f, 0.072f, 0.038f, 3, 5) { up ->
                    color(if (up < -0.2f) 0x4c7c40 else if (up < 0.35f) 0xd9526a else 0xfdeae2)
                }
            }
        }
    }

    /** Cupped arching lotus petal: dark crimson-rose throat, broad cupped belly, gently out-curving pearl-rose tip. */
    private fun dev.inkweaver.app.form.MeshBuffer.petal(a: Float, y: Float, out: Float, up: Float) {
        val sx = -sin(a) * 0.068f; val sz = cos(a) * 0.068f
        val cx = cos(a); val cz = sin(a)
        val m = max(out * 0.62f, 0.02f)
        for (face in 0..1) {
            color(if (face == 0) 0x861e36 else 0xd9647a)
            val root = vertex(0f, y, 0f)
            color(if (face == 0) 0xf2a2a8 else 0xe27284)
            val left = vertex(cx * m + sx, y + up * 0.62f, cz * m + sz)
            val right = vertex(cx * m - sx, y + up * 0.62f, cz * m - sz)
            color(if (face == 0) 0xfff0e8 else 0xd8526a)
            val tip = vertex(cx * out, y + up * 0.94f, cz * out)
            if (face == 0) { triangle(root, left, right); triangle(left, tip, right) }
            else { triangle(root, right, left); triangle(left, right, tip) }
        }
    }
}
