package dev.inkweaver.app.paint

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** The painted water in every direction, the seabed that melts into it, and the net of light, for a world under water. */
internal object WaterPictures {
    /** Metres from the middle where the seabed starts to sink into the water, and where nothing of it is left. */
    private const val MELT = 10f
    const val GONE = 44f
    private const val EYE = 1.6f

    /** Laid out like the sky, on the same dome. Everything far away fades into these colours, so the brush stays faint. */
    fun surround(palette: MoodPalette, w: Int = 512, h: Int = 256): WorldTextures.SkyBitmaps {
        val water = checkNotNull(palette.water); val inkWater = checkNotNull(palette.inkWater)
        val color = IntArray(w * h); val ink = IntArray(w * h)
        val c = FloatArray(3); val m = FloatArray(3)
        for (y in 0 until h) {
            val phi = y.toFloat() / (h - 1) * PI.toFloat()
            val up = cos(phi); val flat = sin(phi)
            water.at(up, c); inkWater.at(up, m)
            // Washes only where no ridge or plant has to match the water exactly.
            val free = Painter.step(0.12f, 0.5f, up) + Painter.step(0.1f, 0.5f, -up)
            for (x in 0 until w) {
                val turn = x.toFloat() / w * 2 * PI.toFloat(); val dx = cos(turn) * flat; val dz = sin(turn) * flat
                val wash = if (free == 0f) 0f else (Noise.cloud(dx * 2.2f + 9f, up * 7f + 3f, dz * 2.2f + 5f) - 0.5f) * 0.10f * free
                val silk = (Noise.value(dx * 150f + 400f, up * 150f + 400f, dz * 150f + 400f) - 0.5f) * 0.012f
                color[y * w + x] = pixel(c, 1 + wash + silk); ink[y * w + x] = pixel(m, 1 + wash * 0.8f + silk)
            }
        }
        return WorldTextures.SkyBitmaps(opaque(color, w, h), opaque(ink, w, h))
    }

    /** The large picture around the finely painted middle. Its sand has the same colours. */
    fun seabed(palette: MoodPalette, size: Int = 1024): WorldTextures.GroundBitmaps {
        val water = checkNotNull(palette.water); val inkWater = checkNotNull(palette.inkWater)
        val tone = Painter.rgb(palette.tone); val paper = Painter.rgb(palette.inkPaper)
        val color = IntArray(size * size); val ink = IntArray(size * size)
        val sand = FloatArray(3); val dry = FloatArray(3); val c = FloatArray(3); val m = FloatArray(3)
        for (y in 0 until size) for (x in 0 until size) {
            val px = metres(x, size); val pz = metres(y, size); val r = hypot(px, pz)
            val up = -EYE / hypot(r, EYE)
            water.at(up, c); inkWater.at(up, m)
            if (r < GONE) {
                val k = GroundPainting.SEABED.at(px, pz, 0f, sand)
                val haze = seaHazeAt(r)
                for (i in 0..2) {
                    dry[i] = Painter.mix(paper[i] * 0.97f, Painter.INK[i], k * GroundPainting.WASH_INK)
                    c[i] = Painter.mix(sand[i] * tone[i], c[i], haze); m[i] = Painter.mix(dry[i], m[i], haze)
                }
            }
            color[y * size + x] = pixel(c, 1f); ink[y * size + x] = pixel(m, 1f)
        }
        return WorldTextures.GroundBitmaps(opaque(color, size, size), opaque(ink, size, size))
    }

    /** As in the finely painted middle near the viewer, and all water from [GONE] on. */
    internal fun seaHazeAt(r: Float) = maxOf(GroundPainting.seaHaze(r), Painter.step(MELT, GONE, r))

    /** A net of brush lines that repeats on every side, white with alpha. It serves the water surface and the light on the seabed. */
    fun net(size: Int = 512): Bitmap {
        val alpha = netAlpha(size)
        val px = IntArray(size * size) { ((alpha[it] * 255 + 0.5f).toInt() shl 24) or 0xffffff }
        // Marked before it is filled. Otherwise faint pixels are stored darkened, and the lines get a grey edge.
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false; setPixels(px, 0, size, 0, 0, size, size) }
    }

    /** Lines where the two nearest of a set of scattered points are equally far away, dappled only in sunlit patches (IW-64 Step 8). */
    internal fun netAlpha(size: Int): FloatArray {
        val dice = Dice(611)
        val points = FloatArray(CELLS * CELLS * 2) { dice.range(0.12f, 0.88f) }
        val turn = 2 * PI.toFloat()
        return FloatArray(size * size) { n ->
            val u = (n % size) / size.toFloat(); val v = (n / size) / size.toFloat()
            val x = (u + 0.022f * sin(turn * (2 * v + 0.1f)) + 0.014f * sin(turn * (3 * u + 4 * v))) * CELLS
            val y = (v + 0.022f * sin(turn * (2 * u + 0.4f)) + 0.014f * sin(turn * (4 * u - 3 * v))) * CELLS
            val cx = floor(x).toInt(); val cy = floor(y).toInt()
            var near = 9f; var next = 9f
            for (gy in cy - 1..cy + 1) for (gx in cx - 1..cx + 1) {
                val at = (Math.floorMod(gy, CELLS) * CELLS + Math.floorMod(gx, CELLS)) * 2
                val dx = gx + points[at] - x; val dy = gy + points[at + 1] - y; val d = dx * dx + dy * dy
                if (d < near) { next = near; near = d } else if (d < next) next = d
            }
            val gap = sqrt(next) - sqrt(near)
            // How hard the brush presses: delicate ripples that swell, thin out, and break apart.
            val press = (0.5f + 0.25f * sin(turn * (u + 2 * v) + 1f) + 0.25f * sin(turn * (3 * u - 2 * v) + 2f) + 0.18f * sin(turn * (5 * u + 4 * v) + 0.5f)).coerceIn(0f, 1f)
            // Broad sunlit patches so the net dapples naturally instead of blanketing the whole frame.
            val sunPatch = (0.5f + 0.28f * sin(turn * (2 * u + v) + 0.6f) + 0.24f * sin(turn * (u - 2 * v) + 2.1f) + 0.18f * cos(turn * (3 * u + 2 * v) - 0.8f)).coerceIn(0f, 1f)
            val dapple = 0.24f + 0.76f * Painter.step(0.28f, 0.74f, sunPatch)
            val wide = 0.022f + 0.078f * press
            val line = (1 - Painter.step(wide * 0.24f, wide, gap)) * Painter.step(0.24f, 0.66f, press)
            val glow = (1 - Painter.step(0f, 0.38f, gap)) * Painter.step(0.16f, 0.80f, press)
            ((line * 0.52f + glow * 0.24f) * dapple).coerceAtMost(1f)
        }
    }

    private const val CELLS = 14

    private fun metres(pixel: Int, size: Int) = (pixel.toFloat() / (size - 1) - 0.5f) * 2 * WorldSkyGround.GROUND_RADIUS

    private fun pixel(c: FloatArray, light: Float): Int {
        fun part(k: Int) = (c[k] * light * 255 + 0.5f).toInt().coerceIn(0, 255)
        return (0xff shl 24) or (part(0) shl 16) or (part(1) shl 8) or part(2)
    }

    private fun opaque(px: IntArray, w: Int, h: Int) = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
}
