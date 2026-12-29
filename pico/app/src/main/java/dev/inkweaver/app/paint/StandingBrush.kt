package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Curve
import dev.inkweaver.app.form.MeshBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Shared painterly geometry and directional-light tools for standing world items (IW-93):
 * one living trunk/branch builder, one curved leaf/petal/bud builder, one undulating ribbon builder,
 * and one world-light modifier driven by [PlacePlan.lightDir].
 */
internal object StandingBrush {
    private const val TURN = 2f * PI.toFloat()

    /**
     * Modulates pre-baked sRGB foliage vertex colours using the world's [light] direction (from [PlacePlan]).
     * Vertices on the sun-facing upper side gain warm sunlit lift; opposite/lower vertices deepen into cool shade.
     */
    fun shadeFoliageByLight(
        colors: FloatArray,
        inks: FloatArray,
        worldPos: FloatArray,
        originX: Float,
        originY: Float,
        originZ: Float,
        light: FloatArray,
        sea: Boolean,
    ): Pair<FloatArray, FloatArray> {
        val count = inks.size
        if (count == 0) return colors to inks
        // Find the foliage cloud's vertical center so upper crowns catch sun and undersides hold shade.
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
            val dy = (worldPos[o + 1] - midY) * 0.95f
            val dz = worldPos[o + 2] - cz
            val len = max(sqrt(dx * dx + dy * dy + dz * dz), 0.18f)
            val facing = (dx * lx + dy * ly + dz * lz) / len
            val heightBias = ((worldPos[o + 1] - minY) / spanY - 0.45f) * 0.45f
            val sun = (facing * 0.78f + heightBias).coerceIn(-1f, 1f)
            val t = Painter.step(-0.68f, 0.72f, sun)
            // Warm sunlit lift vs cool mineral shadow depth (never muddy grey).
            val rMul = if (sea) Painter.mix(0.70f, 1.12f, t) else Painter.mix(0.72f, 1.15f, t)
            val gMul = if (sea) Painter.mix(0.84f, 1.14f, t) else Painter.mix(0.79f, 1.12f, t)
            val bMul = if (sea) Painter.mix(0.94f, 1.06f, t) else Painter.mix(0.89f, 1.02f, t)
            val warmAdd = if (sea) 0.015f * t else 0.032f * t * t
            outC[o] = (colors[o] * rMul + warmAdd).coerceIn(0f, 1f)
            outC[o + 1] = (colors[o + 1] * gMul + warmAdd * 0.72f).coerceIn(0f, 1f)
            outC[o + 2] = (colors[o + 2] * bMul).coerceIn(0f, 1f)
            outI[i] = (inks[i] + (0.48f - t) * 0.24f).coerceIn(0f, 1f)
        }
        return outC to outI
    }

    /**
     * Modulates transparent sheet colours (pine needle clouds, willow curtains, bamboo leaf fans)
     * with [light] so the sun side glows warm and the shaded interior holds cool mineral depth.
     */
    fun shadeSheetByLight(
        colorsRgba: FloatArray,
        worldPos: FloatArray,
        originX: Float,
        originY: Float,
        originZ: Float,
        light: FloatArray,
        sea: Boolean,
    ): FloatArray {
        val count = worldPos.size / 3
        if (count == 0) return colorsRgba
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var cx = 0f; var cz = 0f
        for (i in 0 until count) {
            val o = i * 3
            cx += worldPos[o]; cz += worldPos[o + 2]
            val y = worldPos[o + 1]
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        cx = Painter.mix(originX, cx / count, 0.45f)
        cz = Painter.mix(originZ, cz / count, 0.45f)
        val midY = Painter.mix(originY, (minY + maxY) * 0.5f, 0.70f)
        val spanY = max(maxY - minY, 0.5f)
        val lx = light[0]; val ly = light[1]; val lz = light[2]
        val out = FloatArray(colorsRgba.size)
        for (i in 0 until count) {
            val po = i * 3
            val co = i * 4
            val dx = worldPos[po] - cx
            val dy = (worldPos[po + 1] - midY) * 0.85f
            val dz = worldPos[po + 2] - cz
            val len = max(sqrt(dx * dx + dy * dy + dz * dz), 0.28f)
            val facing = (dx * lx + dy * ly + dz * lz) / len
            val heightBias = ((worldPos[po + 1] - minY) / spanY - 0.45f) * 0.55f
            val t = Painter.step(-0.62f, 0.68f, (facing * 0.82f + heightBias).coerceIn(-1f, 1f))
            val rMul = if (sea) Painter.mix(0.62f, 1.18f, t) else Painter.mix(0.64f, 1.24f, t)
            val gMul = if (sea) Painter.mix(0.78f, 1.18f, t) else Painter.mix(0.74f, 1.18f, t)
            val bMul = if (sea) Painter.mix(0.92f, 1.08f, t) else Painter.mix(0.86f, 1.02f, t)
            val sunGold = if (sea) 0.02f * t else 0.048f * t * t
            out[co] = (colorsRgba[co] * rMul + sunGold).coerceIn(0f, 1f)
            out[co + 1] = (colorsRgba[co + 1] * gMul + sunGold * 0.85f).coerceIn(0f, 1f)
            out[co + 2] = (colorsRgba[co + 2] * bMul).coerceIn(0f, 1f)
            out[co + 3] = colorsRgba[co + 3]
        }
        return out
    }

    /**
     * One general way to make a living trunk or branch: continuous fluted curve with bark tone variation
     * (dark fissures in hollows, warm weathered ridges, optional moss near the base) and clean taper.
     */
    fun MeshBuffer.livingTube(
        control: FloatArray,
        steps: Int,
        sides: Int,
        lobes: Float,
        twist: Float,
        darkHex: Int,
        warmHex: Int,
        mossHex: Int = 0,
        radius: (Float) -> Float,
    ): FloatArray {
        val path = checkNotNull(Curve.sample(control, steps))
        val cDark = Painter.rgb(darkHex)
        val cWarm = Painter.rgb(warmHex)
        val cMoss = if (mossHex != 0) Painter.rgb(mossHex) else null
        val last = path.size / 3 - 1
        var ux = 0f; var uy = 0f; var uz = 0f
        var previous = -1
        for (i in 0..last) {
            val u = i.toFloat() / max(last, 1)
            val aIdx = max(i - 1, 0) * 3
            val bIdx = minOf(i + 1, last) * 3
            var tx = path[bIdx] - path[aIdx]; var ty = path[bIdx + 1] - path[aIdx + 1]; var tz = path[bIdx + 2] - path[aIdx + 2]
            val tl = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-9f)
            tx /= tl; ty /= tl; tz /= tl
            var along = ux * tx + uy * ty + uz * tz
            var nx = ux - tx * along; var ny = uy - ty * along; var nz = uz - tz * along
            var nl = sqrt(nx * nx + ny * ny + nz * nz)
            if (nl < 1e-3f) {
                val ax = abs(tx); val ay = abs(ty); val az = abs(tz)
                ux = if (ax <= ay && ax <= az) 1f else 0f
                uy = if (ux == 0f && ay <= az) 1f else 0f
                uz = if (ux == 0f && uy == 0f) 1f else 0f
                along = ux * tx + uy * ty + uz * tz
                nx = ux - tx * along; ny = uy - ty * along; nz = uz - tz * along
                nl = sqrt(nx * nx + ny * ny + nz * nz)
            }
            ux = nx / nl; uy = ny / nl; uz = nz / nl
            val vx = ty * uz - tz * uy; val vy = tz * ux - tx * uz; val vz = tx * uy - ty * ux
            val cx = path[i * 3]; val cy = path[i * 3 + 1]; val cz = path[i * 3 + 2]
            val baseR = radius(u).coerceAtLeast(0.002f)
            val cap = baseR * 0.6f

            val start = if (i == 0) {
                color(cDark[0], cDark[1], cDark[2])
                vertex(cx - tx * cap, cy - ty * cap, cz - tz * cap)
            } else -1

            val ring = vertexCount
            for (s in 0 until sides) {
                val ang = TURN * s / sides
                val twistAng = ang + twist * u
                val ridge = 0.58f * sin(twistAng * 3f) + 0.42f * sin(twistAng * 5f + i * 0.72f)
                val ca = cos(ang); val sa = sin(ang)
                val rx0 = cx + (ux * ca + vx * sa) * baseR
                val ry0 = cy + (uy * ca + vy * sa) * baseR
                val rz0 = cz + (uz * ca + vz * sa) * baseR
                val grain = Noise.value(rx0 * 4.2f, ry0 * 2.8f, rz0 * 4.2f) - 0.5f
                val r = baseR * (1f + lobes * (ridge + 0.72f * grain)).coerceAtLeast(0.35f)
                val tone = (0.48f + 0.34f * ridge + 0.30f * grain + 0.16f * u).coerceIn(0f, 1f)
                val mossW = if (cMoss != null) Painter.step(0.32f, 0.04f, u) * Painter.step(0.15f, 0.65f, grain + 0.45f) * 0.55f else 0f
                var rCh = Painter.mix(cDark[0], cWarm[0], tone)
                var gCh = Painter.mix(cDark[1], cWarm[1], tone)
                var bCh = Painter.mix(cDark[2], cWarm[2], tone)
                if (cMoss != null && mossW > 0f) {
                    rCh = Painter.mix(rCh, cMoss[0], mossW)
                    gCh = Painter.mix(gCh, cMoss[1], mossW)
                    bCh = Painter.mix(bCh, cMoss[2], mossW)
                }
                color(rCh.coerceIn(0f, 1f), gCh.coerceIn(0f, 1f), bCh.coerceIn(0f, 1f))
                vertex(cx + (ux * ca + vx * sa) * r, cy + (uy * ca + vy * sa) * r, cz + (uz * ca + vz * sa) * r)
            }
            for (s in 0 until sides) {
                val t = (s + 1) % sides
                if (i == 0) {
                    triangle(start, ring + t, ring + s)
                } else {
                    triangle(previous + s, previous + t, ring + t)
                    triangle(previous + s, ring + t, ring + s)
                }
            }
            if (i == last) {
                color(cWarm[0], cWarm[1], cWarm[2])
                val end = vertex(cx + tx * cap, cy + ty * cap, cz + tz * cap)
                for (s in 0 until sides) triangle(end, ring + s, ring + (s + 1) % sides)
            }
            previous = ring
        }
        return path
    }

    /**
     * One general way to make a curved flower petal cluster with a deep dark throat, curved cup profile,
     * and sunlit rim. [curve] controls how strongly the petals cup upward and arch outward at the tip.
     */
    fun FoliageBuilder.curvedBloom(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        r: Float, spin: Float, petals: Int,
        throat: FloatArray, mid: FloatArray, tip: FloatArray,
        inkThroat: Float, inkTip: Float,
        wide: Float = 0.92f, cup: Float = 0.48f, curl: Float = 0.16f, detailed: Boolean = true,
    ) {
        val nl = max(length(nx, ny, nz), 1e-5f)
        val ax = nx / nl; val ay = ny / nl; val az = nz / nl
        var ux = if (abs(ay) < 0.9f) az else 1f
        var uy = if (abs(ay) < 0.9f) 0f else -ax / ay
        var uz = if (abs(ay) < 0.9f) -ax else 0f
        val ul = max(length(ux, uy, uz), 1e-5f)
        ux /= ul; uy /= ul; uz /= ul
        val vx = ay * uz - az * uy; val vy = az * ux - ax * uz; val vz = ax * uy - ay * ux

        val center = vertex(x, y, z, throat, inkThroat)
        fun pt(a: Float, rad: Float, up: Float, col: FloatArray, ink: Float, gain: Float = 1f) = vertex(
            x + (ux * cos(a) + vx * sin(a)) * rad + ax * up,
            y + (uy * cos(a) + vy * sin(a)) * rad + ay * up,
            z + (uz * cos(a) + vz * sin(a)) * rad + az * up,
            col, ink, gain,
        )
        val half = PI.toFloat() / petals * wide
        val inkMid = Painter.mix(inkThroat, inkTip, 0.55f)
        for (i in 0 until petals) {
            val a = spin + TURN * i / petals
            val midR = r * 0.58f
            val midUp = r * cup * 0.68f
            val tipUp = r * (cup - curl)
            if (detailed) {
                // Curved 3-triangle petal: narrow throat -> cupped broad belly -> gently arching pointed/rounded tip.
                val mL = pt(a - half * 0.88f, midR, midUp, mid, inkMid, 0.94f)
                val mR = pt(a + half * 0.88f, midR, midUp, mid, inkMid, 1.04f)
                val tL = pt(a - half * 0.46f, r * 0.92f, r * cup * 0.95f, tip, inkTip, 0.98f)
                val tR = pt(a + half * 0.46f, r * 0.92f, r * cup * 0.95f, tip, inkTip, 1.06f)
                val apex = pt(a, r, tipUp, tip, inkTip * 0.85f, 1.08f)
                triangle(center, mL, mR)
                triangle(mL, tL, tR); triangle(mL, tR, mR)
                triangle(tL, apex, tR)
            } else {
                // Lean 2-triangle cupped petal for distant/dense clusters: still curved at mid-belly, never a flat wedge.
                val mL = pt(a - half * 0.82f, r * 0.68f, midUp, mid, inkMid, 0.96f)
                val mR = pt(a + half * 0.82f, r * 0.68f, midUp, mid, inkMid, 1.04f)
                val apex = pt(a, r, tipUp, tip, inkTip, 1.06f)
                triangle(center, mL, mR)
                triangle(mL, apex, mR)
            }
        }
    }

    /** A closed, plump tapered bud (3 triangles) that nestles between open blooms. */
    fun FoliageBuilder.bud(
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        r: Float, length: Float, spin: Float,
        calyx: FloatArray, petal: FloatArray, tip: FloatArray,
    ) {
        val nl = max(length(nx, ny, nz), 1e-5f)
        val ax = nx / nl; val ay = ny / nl; val az = nz / nl
        var ux = if (abs(ay) < 0.9f) az else 1f
        var uy = if (abs(ay) < 0.9f) 0f else -ax / ay
        var uz = if (abs(ay) < 0.9f) -ax else 0f
        val ul = max(length(ux, uy, uz), 1e-5f)
        ux /= ul; uy /= ul; uz /= ul
        val vx = ay * uz - az * uy; val vy = az * ux - ax * uz; val vz = ax * uy - ay * ux

        val base = vertex(x, y, z, calyx, 0.72f)
        val apex = vertex(x + ax * length, y + ay * length, z + az * length, tip, 0.14f, 1.08f)
        val ring = IntArray(3) { i ->
            val a = spin + TURN * i / 3f
            val bx = x + (ux * cos(a) + vx * sin(a)) * r + ax * length * 0.45f
            val by = y + (uy * cos(a) + vy * sin(a)) * r + ay * length * 0.45f
            val bz = z + (uz * cos(a) + vz * sin(a)) * r + az * length * 0.45f
            vertex(bx, by, bz, petal, 0.42f, if (i == 0) 1.06f else 0.92f)
        }
        for (i in 0 until 3) {
            val next = (i + 1) % 3
            triangle(base, ring[i], ring[next])
            triangle(ring[i], apex, ring[next])
        }
    }

    /**
     * One general way to make an arching brush-stroke leaf: folded rib, tapered tip, warm sunlit face vs cool shadow face.
     */
    fun FoliageBuilder.curvedLeaf(
        x: Float, y: Float, z: Float,
        yaw: Float, len: Float, rise: Float, droop: Float, width: Float,
        baseCol: FloatArray, midCol: FloatArray, tipCol: FloatArray,
        ink: Float = 0.65f,
    ) {
        val cx = cos(yaw); val cz = sin(yaw)
        val sx = -cz * width * 0.5f; val sz = cx * width * 0.5f
        val root = vertex(x, y, z, baseCol, ink)
        val mX = x + cx * len * 0.48f; val mY = y + rise * 0.72f; val mZ = z + cz * len * 0.48f
        val mC = vertex(mX, mY - width * 0.08f, mZ, midCol, ink * 0.72f)
        val mL = vertex(mX + sx, mY + width * 0.14f, mZ + sz, midCol, ink * 0.50f, 1.08f)
        val mR = vertex(mX - sx, mY + width * 0.10f, mZ - sz, midCol, ink * 0.85f, 0.86f)
        val tip = vertex(x + cx * len, y + rise - droop, z + cz * len, tipCol, ink * 0.35f, 1.06f)
        triangle(root, mL, mC); triangle(root, mC, mR)
        triangle(mL, tip, mC); triangle(mC, tip, mR)
    }

    /**
     * One general way to make a flowing undulating ribbon (for kelp, seaweed, banners, trailing fins)
     * in a [FoliageBuilder]: smooth S-wave centerline, gentle arch across the width, sunlit edge vs deep center.
     */
    fun FoliageBuilder.waveRibbon(
        steps: Int,
        low: FloatArray,
        mid: FloatArray,
        high: FloatArray,
        ribTint: FloatArray,
        pointAt: (Float) -> FloatArray,
        sideAt: (Float) -> FloatArray,
        widthAt: (Float) -> Float,
        ruffleAt: (Float) -> Float = { 0f },
    ) {
        if (steps < 2) return
        var pL = -1; var pC = -1; var pR = -1
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val p = pointAt(t)
            val s = sideAt(t)
            val w = widthAt(t)
            val ruf = ruffleAt(t)
            val col = if (t < 0.5f) FoliageBuilder.blend(low, mid, t * 2f) else FoliageBuilder.blend(mid, high, (t - 0.5f) * 2f)
            val centerCol = FoliageBuilder.blend(ribTint, col, 0.35f + 0.50f * t)
            val ink = (0.86f - 0.52f * t).coerceIn(0.15f, 0.92f)
            if (i == steps) {
                val tip = vertex(p[0], p[1], p[2], high, ink * 0.7f, 1.08f)
                triangle(pL, pC, tip); triangle(pC, pR, tip)
            } else {
                val l = vertex(p[0] - s[0] * w, p[1] - s[1] * w + ruf, p[2] - s[2] * w, col, ink * 0.82f, 1.06f)
                val c = vertex(p[0], p[1], p[2], centerCol, (ink + 0.12f).coerceAtMost(0.95f), 0.92f)
                val r = vertex(p[0] + s[0] * w, p[1] + s[1] * w - ruf, p[2] + s[2] * w, col, ink * 0.95f, 0.90f)
                if (i > 0) {
                    triangle(pL, pC, c); triangle(pL, c, l)
                    triangle(pC, pR, r); triangle(pC, r, c)
                }
                pL = l; pC = c; pR = r
            }
        }
    }

    /**
     * One general way to make an organic brush-stroke canopy group (used by trees and shrubs):
     * layered tilted strokes forming an asymmetric dome with deep shaded underside and luminous crown strokes.
     */
    fun FoliageBuilder.strokeCloud(
        d: Dice,
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float,
        strokes: Int,
        deep: FloatArray, mid: FloatArray, lit: FloatArray,
        strokeLen: Float, strokeWide: Float,
    ) {
        for (i in 0 until strokes) {
            val a = i * 2.399f + d.range(-0.35f, 0.35f)
            val frac = (i + 0.5f) / max(strokes, 1)
            val elev = (1f - 1.75f * frac + d.range(-0.14f, 0.14f)).coerceIn(-0.85f, 0.95f)
            val flat = sqrt(max(0f, 1f - elev * elev))
            val dist = d.range(0.35f, 1.0f)
            val px = cx + cos(a) * flat * rx * dist
            val py = cy + elev * ry * dist
            val pz = cz + sin(a) * flat * rx * dist
            val hT = Painter.step(-0.65f, 0.72f, elev)
            val cBase = FoliageBuilder.blend(deep, mid, hT * 0.85f)
            val cTip = FoliageBuilder.blend(mid, lit, hT)
            val l = strokeLen * d.range(0.76f, 1.24f)
            val w = strokeWide * d.range(0.80f, 1.22f)
            val yaw = a + d.range(-0.65f, 0.65f)
            val rise = l * (0.12f + 0.38f * elev)
            val droop = l * (0.10f + 0.18f * (1f - hT))
            curvedLeaf(px, py, pz, yaw, l, rise, droop, w, cBase, FoliageBuilder.blend(cBase, cTip, 0.5f), cTip, 0.82f - 0.45f * hT)
        }
    }

    /** Mixes two 0xRRGGBB colours in sRGB and sets [MeshBuffer.color]. */
    fun MeshBuffer.mixColor(a: Int, b: Int, t: Float) {
        val k = t.coerceIn(0f, 1f)
        val r = Painter.mix(((a shr 16) and 255) / 255f, ((b shr 16) and 255) / 255f, k)
        val g = Painter.mix(((a shr 8) and 255) / 255f, ((b shr 8) and 255) / 255f, k)
        val bl = Painter.mix((a and 255) / 255f, (b and 255) / 255f, k)
        color(r, g, bl)
    }

    // Shared architectural pigment family (varied lacquered/aged wood, eave-shaded plaster, grounded stone).
    const val WOOD_LACQUER = 0xb0432b
    const val WOOD_ROSEWOOD = 0x7d3a2c
    const val WOOD_EAVE_SHADE = 0x3c1714
    const val WOOD_CEDAR = 0x94613d
    const val WOOD_WALNUT = 0x4e3020
    const val WOOD_OCHRE = 0xc9924c
    const val PLASTER_LIT = 0xf2e7cf
    const val PLASTER_EAVE = 0x625a52
    const val PLASTER_FOOT = 0xd2c6ac
    const val STONE_BASE = 0x6b6457
    const val STONE_TOP = 0xd8ccb3

    /**
     * Box with a vertical colour gradient from [bottomHex] to [topHex], giving clean eave shadow at the top
     * or grounded dampness at the foot with the exact same triangle count as [box].
     */
    fun MeshBuffer.shadedBox(
        x: Float, y: Float, z: Float, hx: Float, hy: Float, hz: Float,
        bottomHex: Int, topHex: Int, yaw: Float = 0f, roll: Float = 0f,
    ) {
        val cy = cos(yaw); val sy = sin(yaw); val cr = cos(roll); val sr = sin(roll)
        fun corner(a: Int, b: Int, c: Int): Int {
            color(if (b > 0) topHex else bottomHex)
            val px = a * hx; val py = b * hy; val pz = c * hz
            val rx = px * cr - py * sr; val ry = px * sr + py * cr
            return vertex(x + rx * cy + pz * sy, y + ry, z - rx * sy + pz * cy)
        }
        fun face(a: IntArray, b: IntArray, c: IntArray, d: IntArray) {
            val i = corner(a[0], a[1], a[2]); val j = corner(b[0], b[1], b[2])
            val k = corner(c[0], c[1], c[2]); val l = corner(d[0], d[1], d[2])
            triangle(i, j, k); triangle(i, k, l)
        }
        fun p(a: Int, b: Int, c: Int) = intArrayOf(a, b, c)
        face(p(-1, -1, 1), p(1, -1, 1), p(1, 1, 1), p(-1, 1, 1))
        face(p(1, -1, -1), p(-1, -1, -1), p(-1, 1, -1), p(1, 1, -1))
        face(p(1, -1, 1), p(1, -1, -1), p(1, 1, -1), p(1, 1, 1))
        face(p(-1, -1, -1), p(-1, -1, 1), p(-1, 1, 1), p(-1, 1, -1))
        face(p(-1, 1, 1), p(1, 1, 1), p(1, 1, -1), p(-1, 1, -1))
        face(p(-1, -1, -1), p(1, -1, -1), p(1, -1, 1), p(-1, -1, 1))
    }

    /**
     * Two-band upright box that stays cleanly lit across its lower [shadowStart] share and drops into
     * a crisp architectural shadow band right beneath overhanging eaves.
     */
    fun MeshBuffer.eaveShadedBox(
        x: Float, y0: Float, y1: Float, z: Float, hx: Float, hz: Float,
        litHex: Int, eaveHex: Int, shadowStart: Float = 0.64f, footHex: Int = litHex, yaw: Float = 0f,
    ) {
        val cy = cos(yaw); val sy = sin(yaw)
        val yMid = y0 + (y1 - y0) * shadowStart
        fun pt(a: Int, py: Float, c: Int, hex: Int): Int {
            color(hex)
            val px = a * hx; val pz = c * hz
            return vertex(x + px * cy + pz * sy, py, z - px * sy + pz * cy)
        }
        fun sideQuad(a0: Int, c0: Int, a1: Int, c1: Int) {
            val b0 = pt(a0, y0, c0, footHex); val b1 = pt(a1, y0, c1, footHex)
            val m1 = pt(a1, yMid, c1, litHex); val m0 = pt(a0, yMid, c0, litHex)
            val t1 = pt(a1, y1, c1, eaveHex); val t0 = pt(a0, y1, c0, eaveHex)
            triangle(b0, b1, m1); triangle(b0, m1, m0)
            triangle(m0, m1, t1); triangle(m0, t1, t0)
        }
        sideQuad(-1, 1, 1, 1)
        sideQuad(1, -1, -1, -1)
        sideQuad(1, 1, 1, -1)
        sideQuad(-1, -1, -1, 1)
        val t0 = pt(-1, y1, 1, eaveHex); val t1 = pt(1, y1, 1, eaveHex)
        val t2 = pt(1, y1, -1, eaveHex); val t3 = pt(-1, y1, -1, eaveHex)
        triangle(t0, t1, t2); triangle(t0, t2, t3)
        val f0 = pt(-1, y0, -1, footHex); val f1 = pt(1, y0, -1, footHex)
        val f2 = pt(1, y0, 1, footHex); val f3 = pt(-1, y0, 1, footHex)
        triangle(f0, f1, f2); triangle(f0, f2, f3)
    }

    /**
     * Upright column with a vertical gradient from [bottomHex] to [topHex], matching [column]'s exact triangle count.
     * Without [capped] the ends are left open, for a post whose ends nobody can see.
     */
    fun MeshBuffer.shadedColumn(
        x: Float, y0: Float, y1: Float, z: Float, r0: Float, r1: Float, sides: Int,
        bottomHex: Int, topHex: Int, turn: Float = 0f, capped: Boolean = true,
    ) {
        fun ring(y: Float, r: Float, hex: Int): Int {
            color(hex)
            val first = vertexCount
            for (s in 0 until sides) {
                val a = turn + TURN * s / sides
                vertex(x + cos(a) * r, y, z - sin(a) * r)
            }
            return first
        }
        val low = ring(y0, r0, bottomHex); val high = ring(y1, r1, topHex)
        val floor = ring(y0, r0, bottomHex); val roof = ring(y1, r1, topHex)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            triangle(low + s, low + t, high + t)
            triangle(low + s, high + t, high + s)
            if (capped && s in 1 until sides - 1) {
                triangle(roof, roof + s, roof + t)
                triangle(floor, floor + t, floor + s)
            }
        }
    }

    /**
     * Three-ring upright column that keeps its lower [shadowStart] cleanly lit and drops into crisp
     * eave shadow right beneath overhanging roofs.
     */
    fun MeshBuffer.eaveShadedColumn(
        x: Float, y0: Float, y1: Float, z: Float, r0: Float, r1: Float, sides: Int,
        litHex: Int, eaveHex: Int, shadowStart: Float = 0.68f, footHex: Int = litHex, turn: Float = 0f,
    ) {
        val yMid = y0 + (y1 - y0) * shadowStart
        val rMid = r0 + (r1 - r0) * shadowStart
        fun ring(y: Float, r: Float, hex: Int): Int {
            color(hex)
            val first = vertexCount
            for (s in 0 until sides) {
                val a = turn + TURN * s / sides
                vertex(x + cos(a) * r, y, z - sin(a) * r)
            }
            return first
        }
        val low = ring(y0, r0, footHex)
        val mid = ring(yMid, rMid, litHex)
        val high = ring(y1, r1, eaveHex)
        val floor = ring(y0, r0, footHex)
        val roof = ring(y1, r1, eaveHex)
        for (s in 0 until sides) {
            val t = (s + 1) % sides
            triangle(low + s, low + t, mid + t)
            triangle(low + s, mid + t, mid + s)
            triangle(mid + s, mid + t, high + t)
            triangle(mid + s, high + t, high + s)
            if (s in 1 until sides - 1) {
                triangle(roof, roof + s, roof + t)
                triangle(floor, floor + t, floor + s)
            }
        }
    }
}
