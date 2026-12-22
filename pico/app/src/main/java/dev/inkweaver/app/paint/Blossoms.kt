package dev.inkweaver.app.paint

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Clouds of five-petalled flowers, shared by the old tree and the distant plums. */
internal object Blossoms {
    val HEART = Painter.rgb(0xa82c3f)
    val DEEP = Painter.rgb(0xc4506c)
    val PINK = Painter.rgb(0xf0a0aa)
    val PALE = Painter.rgb(0xfde6df)
    private val SHADE = Painter.rgb(0xb9506c)

    /**
     * Flowers over a flat cushion of radius [r] around a point. A few large dabs of deep rose lie inside, so that the
     * cloud has a body, and flowers toward the light are pale. [flowers] 0 keeps only the dabs.
     */
    fun FoliageBuilder.cushion(d: Dice, x: Float, y: Float, z: Float, r: Float, flowers: Int, dabs: Int, size: Float, full: Float = 0f) {
        for (i in 0 until dabs) {
            val a = i * 2.4f + d.range(0f, 1f); val q = r * 0.5f * sqrt(d.next())
            val up = d.range(-0.4f, 0.8f); val s = r * d.range(0.34f, 0.5f)
            val tint = if (flowers == 0 && i % 2 == 0) PINK else SHADE
            blade(x + cos(a) * q, y - r * 0.32f, z + sin(a) * q, a, s * (0.5f + up * 0.4f), s * 0.7f, s * 1.3f, tint, DEEP, 0.42f, false, a + 1.1f)
        }
        for (i in 0 until flowers) {
            val a = i * 2.4f + d.range(-0.4f, 0.4f)
            // More flowers on top than below.
            val ny = 1 - 1.55f * (i + 0.5f) / flowers + d.range(-0.12f, 0.12f)
            val flat = sqrt(max(0f, 1 - ny * ny))
            val q = r * d.range(0.72f, 1.12f)
            val nx = cos(a) * flat; val nz = sin(a) * flat
            val light = nx * Painter.LIGHT[0] + ny * Painter.LIGHT[1] + nz * Painter.LIGHT[2]
            val t = (0.5f + 0.5f * light + d.range(-0.22f, 0.22f)).coerceIn(0f, 1f)
            val rim = if (t < 0.4f) FoliageBuilder.blend(DEEP, PINK, t * 2.5f) else FoliageBuilder.blend(PINK, PALE, (t - 0.4f) / 0.6f)
            bloom(
                x + nx * q, y + ny * q * 0.55f, z + nz * q, nx + d.range(-0.4f, 0.4f), ny + 0.25f, nz + d.range(-0.4f, 0.4f),
                size * d.range(0.8f, 1.2f), d.range(0f, 1.2f), 5, FoliageBuilder.blend(HEART, rim, 0.45f), rim, 0.6f, 0.34f * (1 - t), 0.92f, 0.16f, d.next() < full,
            )
        }
    }
}
