package dev.inkweaver.app.paint

import dev.inkweaver.app.form.MeshBuffer
import dev.inkweaver.app.paint.Underwater.mixed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Fish of three sizes, all swimming toward +z. Bodies are closed, fins are single sheets seen from both sides. */
internal object Fishes {
    /** Body around the z axis. [tint] gets the station and how far up the flank it is, -1 to 1. */
    private fun MeshBuffer.body(z: FloatArray, high: FloatArray, sides: Int, flat: Float, tint: MeshBuffer.(Int, Float) -> Unit) =
        lathe(z.size, sides, { n, s -> tint(n, sin(2 * PI.toFloat() * s / sides)) }) { n, a -> floatArrayOf(cos(a) * high[n] * flat, sin(a) * high[n], z[n]) }

    /** A fan of triangles from the first of the points in [p], with rays in two colours. */
    private fun MeshBuffer.fin(root: Int, ray: Int, between: Int, vararg p: Float) {
        color(root); val first = vertex(p[0], p[1], p[2])
        for (i in 1 until p.size / 3) { color(if (i % 2 == 1) ray else between); vertex(p[i * 3], p[i * 3 + 1], p[i * 3 + 2]) }
        for (i in 1 until p.size / 3 - 1) triangle(first, first + i, first + i + 1)
    }

    /** Cinnabar back, ivory belly and long soft fins. */
    fun small(b: ItemBuilder) = with(b) {
        //                             nose  gill  middle  rear  tail root
        val z = floatArrayOf(0.25f, 0.21f, 0.11f, -0.02f, -0.13f, -0.19f)
        solid(dark = 0.05f, shade = 0.8f, line = 0f) {
            body(z, floatArrayOf(0f, 0.036f, 0.068f, 0.062f, 0.028f, 0f), pick(8, 6, 5, 4), 0.55f) { n, up ->
                when { n == 0 -> color(0xe8a27a); n == 5 -> color(0xc23a22); up > 0.3f -> color(0xc8391f); up > -0.3f -> color(0xef8a4e); else -> color(0xf8ead0) }
            }
            // Forked tail, back fin and a pair of side fins.
            fun fin(vararg p: Float) = fin(0xb5301e, 0xf0a060, 0xd9583a, *p)
            fin(0f, 0f, -0.15f, 0.012f, 0.1f, -0.29f, 0.016f, 0.045f, -0.25f, 0.018f, 0.0f, -0.225f, 0.012f, -0.05f, -0.25f, 0.004f, -0.095f, -0.28f)
            fin(0f, 0.05f, 0.09f, 0f, 0.115f, 0.03f, 0f, 0.1f, -0.03f, 0f, 0.05f, -0.06f)
            if (level < 3) for (s in floatArrayOf(-1f, 1f)) fin(s * 0.03f, -0.03f, 0.12f, s * 0.1f, -0.07f, 0.07f, s * 0.075f, -0.075f, 0.03f)
        }
    }

    /** A tall flat reef fish with azurite bands on gold and long streamers. */
    fun striped(b: ItemBuilder) = with(b) {
        val z = floatArrayOf(0.2f, 0.15f, 0.09f, 0.03f, -0.03f, -0.09f, -0.14f, -0.17f)
        solid(dark = 0f, shade = 0.75f, line = 0f) {
            body(z, floatArrayOf(0f, 0.045f, 0.105f, 0.135f, 0.13f, 0.09f, 0.035f, 0f), pick(10, 8, 6, 4), 0.3f) { n, up ->
                if (n % 2 == 1) mixed(0x24509c, 0x4f8cd0, 0.5f + up * 0.5f) else mixed(0xf0b43c, 0xfdf0c8, 0.5f - up * 0.5f)
            }
            fun fin(vararg p: Float) = fin(0x24509c, 0xf4c65a, 0x3f78c0, *p)
            fin(0f, 0f, -0.13f, 0f, 0.085f, -0.26f, 0f, 0.03f, -0.225f, 0f, -0.03f, -0.225f, 0f, -0.085f, -0.26f)
            fin(0f, 0.11f, 0.07f, 0f, 0.2f, 0f, 0f, 0.24f, -0.17f, 0f, 0.13f, -0.09f, 0f, 0.07f, -0.1f)
            fin(0f, -0.11f, 0.05f, 0f, -0.19f, -0.01f, 0f, -0.21f, -0.14f, 0f, -0.12f, -0.08f, 0f, -0.07f, -0.1f)
        }
    }

    /** A carp half a metre long: ivory with cinnabar clouds and one of ink. */
    fun koi(b: ItemBuilder) = with(b) {
        val z = floatArrayOf(0.42f, 0.36f, 0.26f, 0.13f, 0f, -0.13f, -0.25f, -0.33f)
        solid(dark = 0f, shade = 0.8f, line = 0f) {
            body(z, floatArrayOf(0f, 0.055f, 0.092f, 0.112f, 0.105f, 0.075f, 0.04f, 0f), pick(10, 8, 6, 4), 0.72f) { n, up ->
                when {
                    up < -0.25f -> color(0xfdf6e8)
                    n == 1 || n == 2 || n == 5 -> mixed(0xd63a22, 0xf28a5a, 0.5f - up * 0.5f)
                    n == 3 && up > 0.6f -> color(0x2b2a33)
                    else -> color(0xf9ead6)
                }
            }
            fun fin(vararg p: Float) = fin(0xe8785a, 0xfdf0e0, 0xf3b59c, *p)
            fin(0f, 0f, -0.28f, 0.02f, 0.15f, -0.5f, 0.03f, 0.07f, -0.46f, 0.03f, 0f, -0.41f, 0.02f, -0.07f, -0.46f, 0f, -0.14f, -0.5f)
            fin(0f, 0.09f, 0.14f, 0f, 0.18f, 0.06f, 0f, 0.15f, -0.03f, 0f, 0.13f, -0.08f, 0f, 0.075f, -0.11f)
            if (level < 3) for (s in floatArrayOf(-1f, 1f)) {
                fin(s * 0.06f, -0.05f, 0.24f, s * 0.2f, -0.1f, 0.16f, s * 0.19f, -0.11f, 0.08f, s * 0.1f, -0.09f, 0.1f)
                fin(s * 0.04f, -0.07f, -0.06f, s * 0.11f, -0.13f, -0.13f, s * 0.07f, -0.11f, -0.17f)
                color(0x23262b); dot(s * 0.05f, 0.02f, 0.345f, 0.012f)
            }
        }
    }
}
