package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.Underwater.mixed
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Schooling fish of three sizes, all swimming toward +z along an expressive S-curved spine
 * with bending tails and sweeping fin silhouettes that read clearly at 10 m (IW-93c).
 */
internal object Fishes {
    private const val TURN = 2f * PI.toFloat()

    /**
     * Closed body swept along an S-curved horizontal spine [spineX] (indexed by station).
     * Cross-sections rotate cleanly to follow the spine tangent while keeping outward winding.
     */
    private fun MeshBuffer.curvedBody(
        z: FloatArray,
        high: FloatArray,
        spineX: FloatArray,
        sides: Int,
        flat: Float,
        tint: MeshBuffer.(Int, Float) -> Unit,
    ) {
        val last = z.size - 1
        val yaw = FloatArray(z.size) { n ->
            val a = (n - 1).coerceAtLeast(0)
            val b = (n + 1).coerceAtMost(last)
            // Forward is +z (decreasing station index), so forward tangent is (x[a]-x[b], z[a]-z[b]).
            atan2(spineX[a] - spineX[b], (z[a] - z[b]).coerceAtLeast(1e-4f))
        }
        lathe(z.size, sides, { n, s -> tint(n, sin(TURN * s / sides)) }) { n, a ->
            val rx = cos(a) * high[n] * flat
            val ry = sin(a) * high[n]
            val c = cos(yaw[n]); val s = sin(yaw[n])
            floatArrayOf(spineX[n] + rx * c, ry, z[n] - rx * s)
        }
    }

    /**
     * Multi-stage bending forked tail fin: sweeps smoothly from the tail wrist through a mid-curve
     * to flared upper and lower tips so the bend reads in 3D from both side and top views.
     */
    private fun MeshBuffer.bendingTail(
        z0: Float, zMid: Float, zTip: Float, zNotch: Float,
        yRoot: Float, yMidTop: Float, yMidBot: Float, yTipTop: Float, yTipBot: Float,
        x0: Float, xMid: Float, xTip: Float, xNotch: Float,
        rootCol: Int, midCol: Int, tipCol: Int,
        detailed: Boolean,
    ) {
        if (!detailed) {
            color(rootCol); val r = vertex(x0, 0f, z0)
            color(tipCol); val ut = vertex(xTip, yTipTop, zTip)
            color(midCol); val nt = vertex(xNotch, 0f, zNotch)
            color(tipCol); val lt = vertex(xTip, yTipBot, zTip)
            triangle(r, ut, nt)
            triangle(r, nt, lt)
            return
        }
        // Root (3 verts) -> Mid-bend (3 verts) -> Flared forked tips + center notch (5 verts) = 8 tris.
        color(rootCol)
        val rTop = vertex(x0, yRoot, z0)
        val rMid = vertex(x0, 0f, z0 - 0.008f)
        val rBot = vertex(x0, -yRoot, z0)

        color(midCol)
        val mTop = vertex(xMid, yMidTop, zMid)
        val mMid = vertex(xMid, 0f, zMid)
        val mBot = vertex(xMid, yMidBot, zMid)

        // Upper & lower fork tips curve further along the stroke arc than the center notch.
        color(tipCol)
        val tTop = vertex(xTip, yTipTop, zTip)
        val tUpperMid = vertex((xMid + xTip) * 0.55f, yTipTop * 0.52f, (zTip + zNotch) * 0.5f)
        color(midCol)
        val tNotch = vertex(xNotch, 0f, zNotch)
        color(tipCol)
        val tLowerMid = vertex((xMid + xTip) * 0.55f, yTipBot * 0.52f, (zTip + zNotch) * 0.5f)
        val tBot = vertex(xTip, yTipBot, zTip)

        // Stage 1: root to mid-bend (4 tris)
        triangle(rTop, mTop, mMid); triangle(rTop, mMid, rMid)
        triangle(rMid, mMid, mBot); triangle(rMid, mBot, rBot)
        // Stage 2: mid-bend to flared forked tips (4 tris)
        triangle(mTop, tTop, tUpperMid); triangle(mTop, tUpperMid, mMid)
        triangle(mMid, tUpperMid, tNotch); triangle(mMid, tNotch, tLowerMid)
        triangle(mMid, tLowerMid, mBot); triangle(mBot, tLowerMid, tBot)
    }

    /** A curved strip fin (dorsal, anal, or pectoral) given root/tip point pairs (x, y, z) along the curve. */
    private fun MeshBuffer.ribbonFin(rootCol: Int, tipCol: Int, roots: FloatArray, tips: FloatArray) {
        val n = roots.size / 3
        val rIdx = IntArray(n)
        val tIdx = IntArray(n)
        for (i in 0 until n) {
            color(rootCol); rIdx[i] = vertex(roots[i * 3], roots[i * 3 + 1], roots[i * 3 + 2])
            color(tipCol); tIdx[i] = vertex(tips[i * 3], tips[i * 3 + 1], tips[i * 3 + 2])
        }
        for (i in 0 until n - 1) {
            triangle(rIdx[i], tIdx[i], tIdx[i + 1])
            triangle(rIdx[i], tIdx[i + 1], rIdx[i + 1])
        }
    }

    /** Sleek cinnabar swallowtail reef fish: bold arched silhouette, narrow tail wrist, and sweeping forked bending tail. */
    fun small(b: ItemBuilder) = with(b) {
        //                      nose   brow   chest  waist  wrist  tail-base
        val z = floatArrayOf(0.265f, 0.205f, 0.095f, -0.025f, -0.105f, -0.155f)
        val high = floatArrayOf(0f, 0.044f, 0.076f, 0.060f, 0.024f, 0f)
        // Living S-curve: nose leans slightly left, mid-body curves right, tail wrist whips cleanly left.
        val sx = floatArrayOf(-0.012f, 0.010f, 0.020f, 0.005f, -0.016f, -0.032f)
        solid(dark = 0.04f, shade = 0.80f, line = 0f) {
            curvedBody(z, high, sx, pick(6, 5, 4, 4), 0.46f) { n, up ->
                when {
                    n == 0 -> color(0xeb9b6c)
                    n == 5 -> color(0xb82e1a)
                    up > 0.35f -> color(0xbe2f1a)
                    up > -0.25f -> mixed(0xeb7b40, 0xf8b068, (0.35f - up) / 0.6f)
                    else -> color(0xfff1d8)
                }
            }
            // Sweeping deeply forked crescent tail bending cleanly out to -0.086 m in x.
            bendingTail(
                z0 = -0.125f, zMid = -0.205f, zTip = -0.282f, zNotch = -0.228f,
                yRoot = 0.022f, yMidTop = 0.078f, yMidBot = -0.074f, yTipTop = 0.138f, yTipBot = -0.130f,
                x0 = -0.022f, xMid = -0.052f, xTip = -0.088f, xNotch = -0.062f,
                rootCol = 0xb52b18, midCol = 0xe86c3c, tipCol = 0xffcf8a,
                detailed = level < 3,
            )
            // Sleek swept-back sickle dorsal fin tapering cleanly from the shoulder back over the tail wrist.
            if (level == 0) {
                ribbonFin(
                    0xb82e1a, 0xffbe78,
                    floatArrayOf(0.018f, 0.066f, 0.11f, 0.012f, 0.062f, 0.02f, -0.010f, 0.026f, -0.09f),
                    floatArrayOf(0.015f, 0.095f, 0.06f, 0.002f, 0.148f, -0.045f, -0.024f, 0.088f, -0.145f),
                )
            } else {
                ribbonFin(
                    0xb82e1a, 0xffbe78,
                    floatArrayOf(0.018f, 0.066f, 0.11f, -0.010f, 0.026f, -0.09f),
                    floatArrayOf(0.004f, 0.145f, -0.03f, -0.024f, 0.090f, -0.14f),
                )
            }
            // Swept ventral/anal fin balancing the silhouette.
            if (level < 3) {
                color(0xc84528); val a0 = vertex(0.004f, -0.052f, -0.01f)
                color(0xf4a86c); val a1 = vertex(-0.018f, -0.108f, -0.11f)
                color(0xe46e42); val a2 = vertex(-0.014f, -0.028f, -0.095f)
                triangle(a0, a2, a1)
            }
            // Flared sweeping pectoral fins.
            if (level < 2) for (side in floatArrayOf(-1f, 1f)) {
                color(0xd85a34); val p0 = vertex(0.016f + side * 0.026f, -0.026f, 0.12f)
                color(0xffd296); val p1 = vertex(0.010f + side * 0.112f, -0.068f, 0.045f)
                color(0xf29a62); val p2 = vertex(0.006f + side * 0.072f, -0.078f, -0.005f)
                triangle(p0, p1, p2)
            }
        }
    }

    /** Tall graceful banner reef fish: azurite & mineral-gold curved bands, trailing pennant streamer, bending forked tail. */
    fun striped(b: ItemBuilder) = with(b) {
        //                      nose   brow  chest  mid   rear  wrist  tail-base
        val z = floatArrayOf(0.255f, 0.185f, 0.095f, 0.005f, -0.080f, -0.145f, -0.185f)
        val high = floatArrayOf(0f, 0.056f, 0.128f, 0.148f, 0.102f, 0.030f, 0f)
        // Graceful curved swimming stroke whipping the tail cleanly to the right (+x).
        val sx = floatArrayOf(0.014f, -0.010f, -0.022f, -0.012f, 0.006f, 0.026f, 0.042f)
        solid(dark = 0f, shade = 0.78f, line = 0f) {
            curvedBody(z, high, sx, pick(8, 6, 5, 4), 0.28f) { n, up ->
                when (n) {
                    0 -> color(0xf7dc8e)
                    1 -> if (up > -0.15f) color(0x1b3466) else color(0xf5cf72) // dark ink-azurite brow bar
                    2 -> mixed(0xf0b238, 0xfff0c4, 0.5f - up * 0.45f)
                    3 -> mixed(0x1e4894, 0x4b8ad0, 0.5f + up * 0.45f)
                    4 -> mixed(0xf2ba42, 0xfff2cc, 0.5f - up * 0.45f)
                    else -> mixed(0x1b3f84, 0x3b72ba, 0.5f + up * 0.4f)
                }
            }
            // Deeply forked bending crescent tail sweeping out to +0.105 m in x.
            bendingTail(
                z0 = -0.155f, zMid = -0.240f, zTip = -0.322f, zNotch = -0.268f,
                yRoot = 0.026f, yMidTop = 0.075f, yMidBot = -0.072f, yTipTop = 0.128f, yTipBot = -0.122f,
                x0 = 0.030f, xMid = 0.066f, xTip = 0.106f, xNotch = 0.078f,
                rootCol = 0x1d448c, midCol = 0x4282c8, tipCol = 0xfae08c,
                detailed = level < 3,
            )
            // Graceful sweeping Moorish-idol / banner dorsal streamer curving to a slender trailing pennant.
            ribbonFin(
                0x224c98, 0xfae292,
                floatArrayOf(-0.020f, 0.118f, 0.095f, -0.012f, 0.140f, 0.005f, 0.004f, 0.094f, -0.080f, 0.018f, 0.042f, -0.135f),
                floatArrayOf(-0.014f, 0.178f, 0.045f, 0.002f, 0.285f, -0.085f, 0.036f, 0.255f, -0.245f, 0.062f, 0.175f, -0.305f),
            )
            // Matching sweeping sickle anal streamer tapering backward below.
            ribbonFin(
                0x224c98, 0xfae08c,
                floatArrayOf(-0.016f, -0.115f, 0.065f, -0.006f, -0.132f, -0.015f, 0.014f, -0.072f, -0.100f),
                floatArrayOf(-0.008f, -0.165f, 0.015f, 0.016f, -0.242f, -0.125f, 0.046f, -0.175f, -0.245f),
            )
            // Delicate side fins at finer levels.
            if (level < 2) for (side in floatArrayOf(-1f, 1f)) {
                color(0x3a76be); val p0 = vertex(-0.018f + side * 0.034f, -0.035f, 0.10f)
                color(0xf8dc86); val p1 = vertex(-0.010f + side * 0.098f, -0.065f, 0.02f)
                color(0x285aa4); val p2 = vertex(-0.004f + side * 0.064f, -0.085f, -0.02f)
                triangle(p0, p1, p2)
            }
        }
    }

    /** Expressive ink-and-cinnabar carp: sinuous S-curved body, silk pectoral fans, and flowing bending veil tail. */
    fun koi(b: ItemBuilder) = with(b) {
        //                       nose   brow   chest  mid    back   rear   wrist  tail-base
        val z = floatArrayOf(0.455f, 0.375f, 0.255f, 0.105f, -0.045f, -0.175f, -0.275f, -0.345f)
        val high = floatArrayOf(0f, 0.060f, 0.104f, 0.118f, 0.102f, 0.066f, 0.034f, 0f)
        // Sinuous swimming S-curve from head to sweeping tail wrist.
        val sx = floatArrayOf(-0.024f, 0.012f, 0.038f, 0.032f, 0.002f, -0.032f, -0.062f, -0.084f)
        solid(dark = 0f, shade = 0.80f, line = 0f) {
            curvedBody(z, high, sx, pick(8, 6, 5, 4), 0.68f) { n, up ->
                when {
                    up < -0.28f -> color(0xfff8ec)
                    n == 1 && up > 0.25f -> color(0xd23820) // cinnabar crown spot (tancho)
                    n == 2 && up > 0.10f -> mixed(0xd63b22, 0xf28c5c, 0.5f - up * 0.5f)
                    n == 4 && up > 0.45f -> color(0x24262e) // ink-black dorsal cloud
                    n == 5 && up > 0.05f -> mixed(0xd23a22, 0xf29060, 0.45f - up * 0.4f)
                    else -> color(0xfcf0dc)
                }
            }
            // Flowing two-stage bending silk veil tail sweeping gracefully to -0.168 m in x.
            bendingTail(
                z0 = -0.295f, zMid = -0.425f, zTip = -0.548f, zNotch = -0.468f,
                yRoot = 0.034f, yMidTop = 0.125f, yMidBot = -0.118f, yTipTop = 0.195f, yTipBot = -0.185f,
                x0 = -0.068f, xMid = -0.116f, xTip = -0.168f, xNotch = -0.132f,
                rootCol = 0xd6482c, midCol = 0xf4a07c, tipCol = 0xfff5e6,
                detailed = level < 3,
            )
            // Long arched dorsal fin riding smoothly along the curved spine.
            if (level < 3) {
                ribbonFin(
                    0xdc583a, 0xfff2df,
                    floatArrayOf(0.036f, 0.104f, 0.175f, 0.022f, 0.110f, 0.035f, -0.010f, 0.088f, -0.095f, -0.038f, 0.052f, -0.195f),
                    floatArrayOf(0.030f, 0.150f, 0.115f, 0.010f, 0.205f, -0.035f, -0.026f, 0.172f, -0.165f, -0.056f, 0.115f, -0.255f),
                )
            } else {
                ribbonFin(
                    0xdc583a, 0xfff2df,
                    floatArrayOf(0.036f, 0.104f, 0.175f, -0.010f, 0.088f, -0.095f, -0.038f, 0.052f, -0.195f),
                    floatArrayOf(0.012f, 0.198f, -0.015f, -0.026f, 0.165f, -0.155f, -0.056f, 0.110f, -0.245f),
                )
            }
            // Broad curved silk pectoral fans & ventral fins.
            if (level < 3) for (side in floatArrayOf(-1f, 1f)) {
                ribbonFin(
                    0xeb8464, 0xfff4e4,
                    floatArrayOf(0.036f + side * 0.062f, -0.052f, 0.245f, 0.032f + side * 0.066f, -0.062f, 0.145f, 0.022f + side * 0.055f, -0.066f, 0.075f),
                    floatArrayOf(0.028f + side * 0.225f, -0.105f, 0.165f, 0.018f + side * 0.235f, -0.118f, 0.065f, 0.006f + side * 0.160f, -0.108f, -0.015f),
                )
                if (level < 2) {
                    color(0xef9c7c); val v0 = vertex(0.004f + side * 0.044f, -0.074f, -0.05f)
                    color(0xfff4e4); val v1 = vertex(-0.012f + side * 0.128f, -0.135f, -0.14f)
                    color(0xf7c2a4); val v2 = vertex(-0.022f + side * 0.078f, -0.118f, -0.19f)
                    triangle(v0, v1, v2)
                }
            }
        }
    }
}
