package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.Blossoms.cushion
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
    private const val PINE_BARK = 0x4c352c
    private const val WILLOW_BARK = 0x564536
    private const val PLUM_BARK = 0x392a28
    private val BARK_INK = Painter.rgb(0x211718)

    private val NEEDLE_DEEP = floatArrayOf(0.05f, 0.20f, 0.20f)
    private val NEEDLE_LOW = floatArrayOf(0.08f, 0.29f, 0.26f)
    private val NEEDLE_MID = floatArrayOf(0.14f, 0.43f, 0.34f)
    private val NEEDLE_HIGH = floatArrayOf(0.24f, 0.58f, 0.42f)

    private val WILLOW_SHADE = floatArrayOf(0.15f, 0.34f, 0.21f)
    private val WILLOW_LOW = floatArrayOf(0.25f, 0.50f, 0.24f)
    private val WILLOW_HIGH = floatArrayOf(0.50f, 0.72f, 0.32f)

    private val LEAF_LOW = floatArrayOf(0.10f, 0.33f, 0.20f)
    private val LEAF_HIGH = floatArrayOf(0.30f, 0.56f, 0.31f)

    private fun treeDice(seed: Long, variant: Int, salt: Long) =
        Dice(abs((seed * 6364136223846793005L + variant * 131L + salt) % 2_000_000_000L) + 19L)

    /** A trunk that wanders between dramatic gnarled bends and returns smooth sample points along it. */
    private class Trunk(val control: FloatArray, val radius: Float, val height: Float) {
        private val sampled = checkNotNull(Curve.sample(control, 36))

        fun at(u: Float): FloatArray {
            val f = (u * 36f).coerceIn(0f, 35.999f)
            val i = f.toInt(); val k = f - i
            return FloatArray(3) { Painter.mix(sampled[i * 3 + it], sampled[(i + 1) * 3 + it], k) }
        }

        fun thickness(u: Float) = radius * (1f - 0.76f * u) + radius * 0.82f * exp(-u * 14f)
    }

    /** Fluted twisting bark tube, reusing the sculptural technique from [OldTree]. */
    private fun MeshBuffer.gnarledTube(
        control: FloatArray,
        steps: Int,
        sides: Int,
        lobes: Float,
        twist: Float,
        radius: (Float) -> Float,
    ): FloatArray {
        val path = checkNotNull(Curve.sample(control, steps))
        val first = vertexCount + 1
        Curve.tube(this, path, sides, radius)
        val p = positions.data
        for (i in 0..steps) for (s in 0 until sides) {
            val v = (first + i * sides + s) * 3
            val a = TURN * s / sides + twist * i / steps
            val swell = 1f + lobes * (0.58f * sin(a * 3f) + 0.42f * sin(a * 5f + i * 0.75f)) +
                lobes * 0.75f * (Noise.value(p[v] * 4.5f, p[v + 1] * 3.2f, p[v + 2] * 4.5f) - 0.5f)
            for (k in 0..2) p[v + k] = path[i * 3 + k] + (p[v + k] - path[i * 3 + k]) * swell
        }
        return path
    }

    private fun gnarledTrunk(d: Dice, height: Float, radius: Float, lean: Float, sCoil: Float, yaw: Float): Trunk {
        val control = FloatArray(7 * 3)
        val phase = d.range(0f, TURN)
        val cy = cos(yaw); val sy = sin(yaw)
        for (i in 0..6) {
            val u = i / 6f
            // Dramatic S-coil crane-neck bend: starts anchored, sweeps out strongly, then recovers gracefully.
            val sweep = lean * u.pow(0.85f) + sCoil * sin(u * 4.8f + phase * 0.35f) * sin(u * PI.toFloat()).coerceAtLeast(0f)
            val cross = sCoil * 0.62f * cos(u * 3.9f + phase) * sin(u * PI.toFloat()).coerceAtLeast(0f)
            val x = sweep * cy - cross * sy
            val z = sweep * sy + cross * cy
            val y = if (i == 0) -0.10f else height * u.pow(0.95f)
            control[i * 3] = x; control[i * 3 + 1] = y; control[i * 3 + 2] = z
        }
        return Trunk(control, radius, height)
    }

    /** Renders a gnarled fluted trunk with grasping surface roots, crooked boughs, and ink bark strokes. */
    private fun ItemBuilder.gnarledWood(
        t: Trunk,
        branches: List<Pair<FloatArray, Float>>,
        barkHex: Int,
        d: Dice,
        lobes: Float = 0.22f,
        twist: Float = 3.2f,
        roots: Int = 5,
        sharpBranches: Boolean = false,
    ) {
        val barkLines = FoliageBuilder()
        solid(dark = 0.14f, line = pick(0.75f, 0.62f, 0.48f, 0f)) {
            color(barkHex)
            val steps = pick(18, 12, 7, 4)
            val sides = pick(10, 7, 5, 4)
            val path = gnarledTube(t.control, steps, sides, lobes, twist) { t.thickness(it) }
            // Flared grasping surface roots gripping the ground.
            if (level < 3) {
                val rootCount = pick(roots, (roots * 2 / 3).coerceAtLeast(3), 2, 0)
                for (r in 0 until rootCount) {
                    val a = r * TURN / rootCount + d.range(-0.35f, 0.35f)
                    val len = t.radius * d.range(2.6f, 4.1f)
                    val bend = d.range(-0.35f, 0.35f)
                    val rc = floatArrayOf(
                        cos(a) * t.radius * 0.35f, t.radius * 1.4f, sin(a) * t.radius * 0.35f,
                        cos(a + bend * 0.4f) * len * 0.45f, t.radius * 0.55f, sin(a + bend * 0.4f) * len * 0.45f,
                        cos(a + bend) * len * 0.80f, 0.08f, sin(a + bend) * len * 0.80f,
                        cos(a + bend * 0.7f) * len, -0.05f, sin(a + bend * 0.7f) * len,
                    )
                    gnarledTube(rc, pick(5, 4, 3), pick(5, 4, 3), 0.14f, 0.8f) { t.radius * 0.48f * (1f - 0.72f * it) }
                }
            }
            // Subtle grouped calligraphic bark fissures along the gnarled trunk.
            if (level < 2) {
                val strokeCount = pick(18, 9, 0, 0)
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
                        val w = t.radius * 0.075f * (0.25f + sin(s.toFloat() / lenSteps * PI.toFloat()).coerceAtLeast(0f))
                        val tx = -sin(ang) * w; val tz = cos(ang) * w
                        val l = barkLines.vertex(px - tx, py, pz - tz, BARK_INK, 0.88f)
                        val rV = barkLines.vertex(px + tx, py, pz + tz, BARK_INK, 0.88f)
                        if (s > 0) { barkLines.triangle(prevL, l, rV); barkLines.triangle(prevL, rV, prevR) }
                        prevL = l; prevR = rV
                    }
                }
            }
        }
        val kept = if (level == 3) branches.take(4) else branches
        solid(dark = 0.14f, line = if (level < 2) 0.62f else 0f) {
            color(barkHex, 0.90f)
            for ((path, r) in kept) {
                if (sharpBranches && path.size >= 9) {
                    // Preserve crisp elbow angles along multi-segment angular limbs (e.g. winter plum).
                    val pts = path.size / 3
                    for (seg in 0 until pts - 1) {
                        val u0 = seg.toFloat() / (pts - 1); val u1 = (seg + 1f) / (pts - 1)
                        val r0 = r * (1f - 0.68f * u0); val r1 = r * (1f - 0.68f * u1)
                        val segCtrl = floatArrayOf(
                            path[seg * 3], path[seg * 3 + 1], path[seg * 3 + 2],
                            path[(seg + 1) * 3], path[(seg + 1) * 3 + 1], path[(seg + 1) * 3 + 2],
                        )
                        tube(segCtrl, pick(1, 1, 1, 1), pick(5, 4, 3, 3)) { Painter.mix(r0, r1, it) }
                    }
                } else {
                    gnarledTube(path, pick(7, 5, 3, 2), pick(6, 5, 4, 3), 0.15f, 1.4f) { r * (1f - 0.66f * it) }
                }
            }
        }
        if (level < 2) foliage(barkLines)
    }

    /**
     * Adds one sculpted Song-painting pine needle cloud pad (*songzhen yun*): a flat-bottomed,
     * dome-topped cluster of overlapping tilted [PaintTexture.NEEDLES] fans with dark shaded underside
     * and sunlit mineral malachite crown.
     */
    private fun ItemBuilder.pineCloudPad(
        d: Dice, cx: Float, cy: Float, cz: Float, wide: Float, thick: Float,
    ) {
        val baseYaw = d.range(0f, TURN)
        // 1. Wide flat-bottomed shaded under-skirt (tilted outward so the cloud pad has solid volume from all views).
        val skirtCount = pick(5, 4, 2, 1)
        for (i in 0 until skirtCount) {
            val a = baseYaw + i * TURN / skirtCount + d.range(-0.22f, 0.22f)
            val ca = cos(a); val sa = sin(a)
            val reach = wide * d.range(0.30f, 0.42f)
            val w = wide * d.range(0.76f, 0.96f)
            val sx = -sa; val sz = ca
            val px = cx + ca * reach * 0.45f
            val pz = cz + sa * reach * 0.45f
            sheet(
                PaintTexture.NEEDLES,
                floatArrayOf(
                    px - ca * reach * 0.35f, cy - thick * 0.16f, pz - sa * reach * 0.35f,
                    px + ca * reach * 0.55f, cy + thick * 0.42f, pz + sa * reach * 0.55f,
                ),
                sx, sz, w, NEEDLE_DEEP, NEEDLE_MID,
            )
        }
        // 2. Sculpted mid-to-upper sunlit dome crown (tiered overlapping needle fans).
        val domeCount = pick(4, 3, 2, 1)
        for (i in 0 until domeCount) {
            val a = baseYaw + 0.55f + i * PI.toFloat() / domeCount + d.range(-0.20f, 0.20f)
            val ca = cos(a); val sa = sin(a)
            val ox = cx + d.range(-wide * 0.14f, wide * 0.14f)
            val oz = cz + d.range(-wide * 0.14f, wide * 0.14f)
            val w = wide * d.range(0.68f, 0.88f)
            val h = thick * d.range(0.72f, 0.98f)
            sheet(
                PaintTexture.NEEDLES,
                floatArrayOf(
                    ox, cy + thick * 0.04f, oz,
                    ox + ca * wide * 0.10f, cy + h, oz + sa * wide * 0.10f,
                ),
                -sa, ca, w, NEEDLE_LOW, NEEDLE_HIGH,
            )
        }
    }

    /** Huangshan / shan shui pine: gnarled twisting trunk, crooked welcoming boughs, cloud-like needle masses. */
    fun pine(b: ItemBuilder, variant: Int, seed: Long = 701L + variant * 37L) = with(b) {
        val d = treeDice(seed, variant, 701L)
        val yaw = d.range(-0.45f, 0.45f) + variant * 0.55f
        val lean = floatArrayOf(0.85f, 1.35f, 0.50f)[variant % 3] * d.range(0.88f, 1.14f)
        val coil = floatArrayOf(0.46f, 0.62f, 0.38f)[variant % 3] * d.range(0.88f, 1.14f)
        val height = d.range(4.65f, 5.45f)
        val t = gnarledTrunk(d, height, d.range(0.18f, 0.22f), lean, coil, yaw)
        val branches = ArrayList<Pair<FloatArray, Float>>()

        // Dominant welcoming low bough sweeping asymmetrically out like Huangshan's Yingke Pine.
        val heroDir = yaw + (if (variant % 2 == 0) 0.25f else -0.35f) + d.range(-0.25f, 0.25f)
        val tierCount = 7
        for (i in 0 until tierCount) {
            val u = 0.38f + 0.60f * i / (tierCount - 1)
            val o = t.at(u)
            val isHero = i == 0 || (variant == 1 && i == 1)
            val a = if (isHero) heroDir + i * 0.35f else heroDir + i * 2.25f + d.range(-0.35f, 0.35f)
            val long = (if (isHero) d.range(2.05f, 2.55f) else (2.05f - 1.15f * u) * d.range(0.82f, 1.16f) + 0.50f)
            val dip = d.range(0.18f, 0.36f)
            val lift = d.range(0.06f, 0.26f)
            val ca = cos(a); val sa = sin(a)
            val mid1 = floatArrayOf(o[0] + ca * long * 0.38f, o[1] - dip, o[2] + sa * long * 0.38f)
            val mid2 = floatArrayOf(o[0] + ca * long * 0.72f - sa * 0.14f, o[1] - dip * 0.25f + lift * 0.4f, o[2] + sa * long * 0.72f + ca * 0.14f)
            val tip = floatArrayOf(o[0] + ca * long, o[1] + lift, o[2] + sa * long)
            val rBough = (0.072f - 0.028f * u) * (if (isHero) 1.25f else 1f)
            branches.add(floatArrayOf(o[0], o[1], o[2], mid1[0], mid1[1], mid1[2], mid2[0], mid2[1], mid2[2], tip[0], tip[1], tip[2]) to rBough)

            // Secondary angled fork near the outer half of major boughs.
            if (level < 2 && i < 5) {
                val sideSign = if (i % 2 == 0) 1f else -1f
                val fa = a + sideSign * d.range(0.55f, 0.90f)
                val fLen = long * d.range(0.36f, 0.52f)
                val fTip = floatArrayOf(mid2[0] + cos(fa) * fLen, mid2[1] + d.range(0.05f, 0.22f), mid2[2] + sin(fa) * fLen)
                branches.add(floatArrayOf(mid2[0], mid2[1], mid2[2], (mid2[0] + fTip[0]) * 0.5f, mid2[1] - 0.06f, (mid2[2] + fTip[2]) * 0.5f, fTip[0], fTip[1], fTip[2]) to rBough * 0.58f)
                pineCloudPad(d, fTip[0], fTip[1] + 0.08f, fTip[2], d.range(1.05f, 1.38f) * (1f - 0.16f * u), d.range(0.48f, 0.64f))
            }

            // Layered horizontal pine-cloud pads carried on the middle and tip of each bough.
            val padScale = (1.56f - 0.28f * u) * (if (isHero) 1.18f else 1f)
            pineCloudPad(d, mid2[0], mid2[1] + 0.10f, mid2[2], padScale * d.range(0.98f, 1.22f), padScale * 0.46f)
            pineCloudPad(d, tip[0], tip[1] + 0.08f, tip[2], padScale * d.range(1.06f, 1.32f), padScale * 0.48f)
        }
        // Broad sculptural crown cloud-pad capping the trunk summit.
        val crown = t.at(0.98f)
        pineCloudPad(d, crown[0], crown[1] + 0.14f, crown[2], d.range(1.85f, 2.25f), d.range(0.76f, 0.94f))
        gnarledWood(t, branches, PINE_BARK, d, lobes = 0.24f, twist = 3.6f, roots = 5)
    }

    /** Winter ink plum (*Laomei*): dark gnarled trunk, sharply angular elbowed boughs, iron-wire shoots, blossom sprays. */
    fun plum(b: ItemBuilder, variant: Int, seed: Long = 911L + variant * 53L) = with(b) {
        val d = treeDice(seed, variant, 911L)
        val yaw = d.range(-0.4f, 0.4f) + variant * 0.7f
        val lean = floatArrayOf(0.88f, 0.52f, 1.12f)[variant % 3] * d.range(0.88f, 1.14f)
        val height = d.range(3.05f, 3.55f)
        val t = gnarledTrunk(d, height, d.range(0.16f, 0.20f), lean, 0.44f, yaw)
        val branches = ArrayList<Pair<FloatArray, Float>>()
        val sprays = ArrayList<Pair<FloatArray, Float>>() // point -> cluster size scale

        val boughCount = 5
        for (i in 0 until boughCount) {
            val u = 0.36f + 0.62f * i / (boughCount - 1)
            val o = t.at(u)
            val a1 = yaw + i * 2.15f + d.range(-0.35f, 0.35f)
            val l1 = d.range(0.62f, 0.96f) * (1.12f - 0.35f * u)
            val r1 = d.range(0.10f, 0.38f)
            // Elbow 1: thrust sharply outward.
            val p1 = floatArrayOf(o[0] + cos(a1) * l1, o[1] + r1, o[2] + sin(a1) * l1)
            // Elbow 2: sudden sharp 50–75 deg angular turn (*qu zhi*), then rise briskly!
            val kink = (if (i % 2 == 0) 1f else -1f) * d.range(0.75f, 1.25f)
            val a2 = a1 + kink
            val l2 = d.range(0.56f, 0.92f) * (1.10f - 0.32f * u)
            val r2 = d.range(0.38f, 0.78f)
            val p2 = floatArrayOf(p1[0] + cos(a2) * l2, p1[1] + r2, p1[2] + sin(a2) * l2)
            // Elbow 3: crisp terminal iron-wire whip shoot cutting diagonally upward or across.
            val a3 = a2 - kink * d.range(0.45f, 0.85f)
            val l3 = d.range(0.45f, 0.82f)
            val r3 = d.range(0.32f, 0.68f)
            val p3 = floatArrayOf(p2[0] + cos(a3) * l3, p2[1] + r3, p2[2] + sin(a3) * l3)

            branches.add(floatArrayOf(o[0], o[1], o[2], p1[0], p1[1], p1[2], p2[0], p2[1], p2[2], p3[0], p3[1], p3[2]) to (0.062f - 0.020f * u))
            sprays.add(p2 to d.range(0.95f, 1.20f))
            sprays.add(p3 to d.range(0.75f, 1.00f))

            // Secondary straight diagonal "iron-wire" flowering twigs (*tiexian zhi*) springing off the elbows.
            val shootCount = if (level < 2) 2 else 1
            for (s in 0 until shootCount) {
                val base = if (s == 0) p1 else p2
                val sa = (if (s == 0) a1 else a2) + (if (s == 0) -kink else kink) * d.range(0.65f, 1.05f)
                val sl = d.range(0.65f, 1.15f)
                val sr = d.range(0.48f, 0.92f)
                val tip = floatArrayOf(base[0] + cos(sa) * sl, base[1] + sr, base[2] + sin(sa) * sl)
                branches.add(floatArrayOf(base[0], base[1], base[2], tip[0], tip[1], tip[2]) to 0.022f)
                if (s == 0) sprays.add(floatArrayOf(Painter.mix(base[0], tip[0], 0.56f), Painter.mix(base[1], tip[1], 0.56f), Painter.mix(base[2], tip[2], 0.56f)) to d.range(0.78f, 1.02f))
                sprays.add(tip to d.range(0.72f, 0.96f))
            }
        }
        gnarledWood(t, branches, PLUM_BARK, d, lobes = 0.20f, twist = 2.6f, roots = 4, sharpBranches = true)

        // Asymmetric sprays of 5-petal plum blossoms along the angular shoots, staying well under 5k tris.
        val bloom = FoliageBuilder()
        for ((pt, sc) in sprays) {
            with(bloom) {
                cushion(
                    d, pt[0], pt[1] + 0.03f, pt[2],
                    d.range(0.24f, 0.36f) * sc,
                    pick(4, 3, 2, 0),
                    pick(1, 1, 1, 2),
                    pick(0.078f, 0.092f, 0.115f) * (0.88f + 0.22f * sc),
                )
            }
        }
        foliage(bloom)
    }

    /** Lakeside weeping willow (*Chui Liu*): leaning gnarled trunk, arching boughs, lush layered hanging curtain. */
    fun willow(b: ItemBuilder, variant: Int, seed: Long = 407L + variant * 71L) = with(b) {
        val d = treeDice(seed, variant, 407L)
        val yaw = d.range(-0.45f, 0.45f) + variant * 0.65f
        val lean = floatArrayOf(0.62f, 0.92f, 0.36f)[variant % 3] * d.range(0.88f, 1.14f)
        val height = d.range(3.75f, 4.30f)
        val t = gnarledTrunk(d, height * 0.72f, d.range(0.20f, 0.24f), lean, 0.32f, yaw)
        val branches = ArrayList<Pair<FloatArray, Float>>()
        // Coherent gentle lakeside breeze swaying the entire willow curtain.
        val windDir = yaw + d.range(0.5f, 1.3f)
        val windX = cos(windDir) * 0.34f
        val windZ = sin(windDir) * 0.34f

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
            branches.add(floatArrayOf(o[0], o[1], o[2], apex[0], apex[1], apex[2], end[0], end[1], end[2]) to 0.044f)

            // Layered cascading willow curtain: inner shaded jade veil + outer sweeping celadon curtain!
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
                val outBow = if (inner) 0.14f else 0.30f
                // Alternate facing angles so the curtain looks full and lush from both 0 deg and 45 deg.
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
        // Central dome curtain veiling the upper forks so the crown silhouette has zero bald gap at the top.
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
        gnarledWood(t, branches, WILLOW_BARK, d, lobes = 0.20f, twist = 2.4f, roots = 5)
    }

    fun bamboo(b: ItemBuilder, variant: Int) = with(b) {
        val d = Dice(233L + variant * 29)
        val sides = pick(6, 5, 4, 3)
        class Culm(val x: Float, val z: Float, val h: Float, val lx: Float, val lz: Float, val r: Float, val tone: Float)
        val culms = List(7) { i ->
            val a = i * 2.4f + d.range(-0.4f, 0.4f)
            val r = 0.95f * sqrt((i + 0.5f) / 7)
            Culm(cos(a) * r, sin(a) * r, d.range(3.9f, 6.6f), d.range(-0.35f, 0.35f), d.range(-0.35f, 0.35f), d.range(0.045f, 0.065f), d.range(0.85f, 1.15f))
        }
        solid(line = if (level < 2) 0.7f else 0f) {
            for (c in culms) {
                val joints = pick(6, 5, 4, 1)
                for (s in 0 until joints) {
                    // Each length starts a little darker and leaves a thin gap, so the joints read as rings.
                    val u0 = s.toFloat() / joints; val u1 = (s + 0.965f) / joints
                    val low = vertexCount
                    for ((n, u) in floatArrayOf(u0, u1).withIndex()) {
                        color(0x5f8f4a, c.tone * if (n == 0) 0.72f else 1.08f)
                        for (k in 0 until sides) {
                            val a = 2 * PI.toFloat() * k / sides
                            val r = c.r * (1 - 0.35f * u)
                            vertex(c.x + c.lx * u * u + cos(a) * r, c.h * u - if (s == 0 && n == 0) 0.1f else 0f, c.z + c.lz * u * u - sin(a) * r)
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
            val u = 0.5f + 0.12f * l
            val a = d.range(0f, 6.28f)
            val size = d.range(0.75f, 1.1f)
            val tilt = d.range(0.2f, 0.5f)
            if (level == 3 && l % 2 == 1) continue
            for (cross in 0 until pick(2, 2, 1, 1)) {
                val f = a + cross * 1.4f
                val x = c.x + c.lx * u * u; val y = c.h * u; val z = c.z + c.lz * u * u
                // The leaf fans point down and outward.
                val ox = -sin(f) * tilt * size * 0.6f; val oz = cos(f) * tilt * size * 0.6f
                sheet(
                    PaintTexture.NEEDLES, floatArrayOf(x - ox * 0.2f, y + size * 0.1f, z - oz * 0.2f, x + ox, y - size * 0.5f, z + oz),
                    cos(f), sin(f), size, LEAF_LOW, LEAF_HIGH,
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
        val sides = pick(20, 16, 12, 10)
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
                    // A dark rim draws the edge, and veins alternate toward the middle.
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
        val h = if (variant == 0) 0.62f else 0.42f
        solid(line = 0f) {
            color(0x5c8a4a)
            tube(floatArrayOf(0f, -0.1f, 0f, 0.03f, h * 0.5f, 0.02f, 0f, h, 0f), pick(3, 2, 1, 1), 3) { 0.014f }
        }
        solid(dark = -0.15f, shade = 0.55f, line = 0f) {
            for (layer in 0 until pick(2, 2, 1, 1)) {
                val count = pick(8, 6, 6, 4)
                for (i in 0 until count) {
                    val a = 2 * PI.toFloat() * (i + layer * 0.5f) / count
                    petal(a, h, if (layer == 0) 0.21f else 0.13f, if (layer == 0) 0.13f else 0.22f)
                }
            }
            if (level < 2) { color(GOLD); dot(0f, h + 0.06f, 0f, 0.035f) }
        }
    }

    /** Cupped petal with an inner and an outer face: pale at the root and deep pink at the tip. */
    private fun dev.inkweaver.app.form.MeshBuffer.petal(a: Float, y: Float, out: Float, up: Float) {
        val sx = -sin(a) * 0.062f; val sz = cos(a) * 0.062f
        val cx = cos(a); val cz = sin(a)
        for (face in 0..1) {
            color(0xf7d9d2)
            val root = vertex(0f, y, 0f)
            color(0xf0a3a4)
            val m = max(out * 0.72f, 0.02f)
            val left = vertex(cx * m + sx, y + up * 0.5f, cz * m + sz)
            val right = vertex(cx * m - sx, y + up * 0.5f, cz * m - sz)
            color(0xd9526a)
            val tip = vertex(cx * out, y + up, cz * out)
            if (face == 0) { triangle(root, left, right); triangle(left, tip, right) }
            else { triangle(root, right, left); triangle(left, right, tip) }
        }
    }
}
