package dev.inkweaver.app.paint

import dev.inkweaver.app.paint.StandingBrush.bud
import dev.inkweaver.app.paint.StandingBrush.curvedBloom
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Clouds of five-petalled flowers with buds and shaded depth, shared by the old tree and the distant plums. */
internal object Blossoms {
    val HEART = Painter.rgb(0x7c1c2e)
    val DEEP = Painter.rgb(0xb83c58)
    val PINK = Painter.rgb(0xf29eaa)
    val PALE = Painter.rgb(0xfef0e8)
    private val SHADE = Painter.rgb(0x98344c)
    private val CALYX = Painter.rgb(0x4b2a2c)

    /**
     * Flowers over an organic cloud of radius [r] around a point: deep rose ink-wash dabs underneath for body,
     * cupped five-petalled blossoms in three sizes, and closed crimson buds nestled between them.
     * Directional sun/shade contrast is added by [Placer] from [PlacePlan.lightDir].
     */
    fun FoliageBuilder.cushion(
        d: Dice, x: Float, y: Float, z: Float, r: Float,
        flowers: Int, dabs: Int, size: Float, full: Float = 0f, buds: Int = 0,
    ) {
        // Shaded inner wash strokes give the blossom cloud painterly body and depth from below.
        for (i in 0 until dabs) {
            val a = i * 2.399f + d.range(0f, 1f)
            val q = r * 0.48f * sqrt(d.next())
            val up = d.range(-0.35f, 0.55f)
            val s = r * d.range(0.38f, 0.56f)
            val tint = if (flowers == 0 && i % 2 == 0) PINK else SHADE
            blade(x + cos(a) * q, y - r * 0.28f, z + sin(a) * q, a, s * (0.48f + up * 0.35f), s * 0.72f, s * 1.32f, tint, DEEP, 0.48f, false, a + 1.1f)
        }
        val sizeLadder = floatArrayOf(1.22f, 0.96f, 0.74f)
        for (i in 0 until flowers) {
            val a = i * 2.399f + d.range(-0.38f, 0.38f)
            val ny = (1f - 1.50f * (i + 0.5f) / max(flowers, 1) + d.range(-0.12f, 0.12f)).coerceIn(-0.85f, 0.98f)
            val flat = sqrt(max(0f, 1f - ny * ny))
            val q = r * d.range(0.55f, 1.08f)
            val nx = cos(a) * flat; val nz = sin(a) * flat
            // Vertical dome gradient (upper blossoms brighter pearl-pink, lower blossoms deeper rose); Placer adds world sun.
            val topT = Painter.step(-0.5f, 0.85f, ny + d.range(-0.15f, 0.15f))
            val midCol = FoliageBuilder.blend(DEEP, PINK, 0.35f + 0.55f * topT)
            val rimCol = FoliageBuilder.blend(PINK, PALE, topT)
            val sz = size * sizeLadder[i % 3] * d.range(0.90f, 1.12f)
            val useCurved = full > 0f && d.next() < full
            if (useCurved) {
                curvedBloom(
                    x + nx * q, y + ny * q * 0.62f, z + nz * q,
                    nx + d.range(-0.35f, 0.35f), ny + 0.30f, nz + d.range(-0.35f, 0.35f),
                    sz, d.range(0f, 1.25f), 5,
                    HEART, midCol, rimCol, 0.76f, 0.24f * (1f - topT),
                    wide = 0.94f, cup = 0.34f, curl = 0.10f, detailed = false,
                )
            } else {
                bloom(
                    x + nx * q, y + ny * q * 0.60f, z + nz * q,
                    nx + d.range(-0.35f, 0.35f), ny + 0.28f, nz + d.range(-0.35f, 0.35f),
                    sz, d.range(0f, 1.25f), 5,
                    HEART, rimCol, 0.72f, 0.28f * (1f - topT),
                    wide = 0.92f, cup = 0.24f, full = false,
                )
            }
        }
        // Plump crimson-tipped buds tucked around the spray edges.
        for (i in 0 until buds) {
            val a = i * 2.65f + d.range(0f, 1.2f)
            val q = r * d.range(0.82f, 1.25f)
            val ny = d.range(-0.15f, 0.75f)
            val bx = x + cos(a) * q; val by = y + ny * r * 0.55f; val bz = z + sin(a) * q
            bud(bx, by, bz, cos(a) * 0.6f, 0.75f + ny * 0.3f, sin(a) * 0.6f, size * 0.34f, size * 0.85f, a, CALYX, DEEP, PINK)
        }
    }
}
