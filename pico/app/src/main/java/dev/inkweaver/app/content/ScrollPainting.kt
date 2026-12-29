package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/**
 * The painted band of the cocoon (IW-240): any picture of [WIDTH] by [HEIGHT] that goes all round the person in one
 * piece, `x` from behind over the left, the front and the right to behind again, [HEIGHT_M] high on the paper. [bake]
 * lays it on the paper [LEVELS] times: with the painting, and bare. [standIn] is the ink landscape of the unrolled
 * scroll (IW-227), painted by code until real paintings take its place.
 */
internal object ScrollPainting {
    const val WIDTH = 4096
    const val HEIGHT = 512
    const val HEIGHT_M = 0.875f
    const val LEVELS = 2
    private val STRENGTH = floatArrayOf(1f, 0f)
    /** The ink is laid on this often: the hills are seen only in part, and their strokes must still be read. The paper stays as light. */
    private const val INK_PASSES = 3
    /** The stand-in is painted half as high and drawn out. */
    private const val BAND = HEIGHT / 2
    const val LAYERS = 3

    /** Where the mist takes each layer, far to near. */
    val FOOT = floatArrayOf(0.44f, 0.22f, 0.02f)
    private val BASE = floatArrayOf(0.55f, 0.33f, 0.11f)
    private val TALL = floatArrayOf(0.34f, 0.30f, 0.24f)

    /** Where in the texture the height [up] of the painting at [level] lies. */
    fun v(level: Int, up: Float): Float = (LEVELS - 1 - level + up.coerceIn(0.006f, 0.994f)) / LEVELS

    /** Peaks of both halves: centre, height, half width. */
    private val peaks = Array(2) { side ->
        Array(LAYERS) { layer ->
            val random = Random(227L + side * 31 + layer)
            val n = 7 + layer
            Array(n) { floatArrayOf((it + random.nextFloat()) / n, 0.35f + 0.65f * random.nextFloat(), 0.05f + 0.07f * random.nextFloat()) }
        }
    }

    /** [side] 0 is the right half, 1 the left. Behind the drawing the land stays low. */
    fun crest(side: Int, layer: Int, x: Float): Float {
        var high = 0f
        for ((at, tall, wide) in peaks[side][layer]) {
            val d = 1f - abs(x - at) / (wide * 1.5f)
            if (d > 0f) high = maxOf(high, tall * d * sqrtSoft(d))
        }
        val fromMiddle = if (side == 0) x else 1f - x
        val calm = smoothstep(0.03f, 0.2f, fromMiddle)
        val rough = (0.018f * sin(x * 97f + layer * 2.3f + side) + 0.01f * sin(x * 263f + layer)) * smoothstep(0f, 0.05f, fromMiddle)
        return (BASE[layer] + TALL[layer] * high * calm + rough).coerceIn(FOOT[layer] + 0.05f, 0.95f)
    }

    private fun sqrtSoft(d: Float) = 0.45f + 0.55f * d

    /** The whole texture: [painting], [WIDTH] by [HEIGHT], on the paper of the sheet. It is recycled. */
    fun bake(brushes: InkPaperBrushes, painting: Bitmap): Bitmap {
        val image = ImageBitmap(WIDTH, HEIGHT * LEVELS)
        // The grain is that of the sheet, which is 680 units high.
        val k = BAND / ContractToWorldTransform.PAPER_PANEL_HEIGHT_DP
        val flat = Brush.radialGradient(listOf(Color.Transparent, Color.Transparent))
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(image), Size(WIDTH.toFloat(), HEIGHT.toFloat() * LEVELS)) {
            for (level in 0 until LEVELS) translate(top = level * HEIGHT.toFloat()) {
                clipRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()) {
                    scale(k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                        // Larger than the band, so that the wooden rim and the torn edge of the sheet fall outside.
                        translate(-60f, -60f) {
                            val w = WIDTH / k + 120f
                            val h = HEIGHT / k + 120f
                            CanvasDrawScope().draw(this, layoutDirection, drawContext.canvas, Size(w, h)) {
                                drawPaperSheetBackground(brushes.xuanBrush, flat)
                            }
                        }
                    }
                }
            }
        }
        val bitmap = image.asAndroidBitmap()
        val canvas = AndroidCanvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        for (level in 0 until LEVELS) {
            canvas.save()
            canvas.translate(0f, level * HEIGHT.toFloat())
            canvas.clipRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat())
            paint.alpha = (STRENGTH[level] * 255).toInt()
            repeat(INK_PASSES) { canvas.drawBitmap(painting, 0f, 0f, paint) }
            // The paper's own winding: faint level bands, never upright ones.
            val random = Random(97L + level)
            paint.style = Paint.Style.FILL
            repeat(14) {
                val y = random.nextFloat() * HEIGHT
                paint.color = argb(if (it % 2 == 0) GREY else 0xFFFBF0, 0.05f + 0.06f * random.nextFloat())
                canvas.drawRect(0f, y, WIDTH.toFloat(), y + 4f + 18f * random.nextFloat(), paint)
            }
            canvas.restore()
        }
        painting.recycle()
        return bitmap
    }

    /** Each half is painted from the middle outwards, where the land is calm and both meet. */
    fun standIn(): Bitmap {
        val land = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(land)
        canvas.scale(1f, HEIGHT / BAND.toFloat())
        for (side in 0..1) {
            canvas.save()
            canvas.translate(if (side == 0) WIDTH * 0.5f else 0f, 0f)
            canvas.clipRect(0f, 0f, WIDTH * 0.5f, BAND.toFloat())
            landscape(canvas, side)
            canvas.restore()
        }
        return land
    }

    private const val INK = 0x2F2D2A
    private const val GREY = 0x6C6A63
    private const val GREEN = 0x49705C
    private const val PAPER = 0xEDE3CF

    private fun argb(rgb: Int, alpha: Float) = ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24) or rgb

    private fun row(h: Float) = (1f - h) * BAND

    private const val HALF = WIDTH / 2

    private fun landscape(canvas: AndroidCanvas, side: Int) {
        val random = Random(41L + side)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun line(x0: Float, y0: Float, x1: Float, y1: Float, width: Float, rgb: Int, alpha: Float) {
            paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = width; paint.color = argb(rgb, alpha)
            canvas.drawLine(x0, y0, x1, y1, paint)
        }
        fun mist(x: Float, y: Float, radius: Float, alpha: Float) {
            paint.style = Paint.Style.FILL
            paint.color = -0x1000000
            paint.shader = RadialGradient(0f, 0f, radius, argb(PAPER, alpha), argb(PAPER, 0f), Shader.TileMode.CLAMP)
            canvas.save(); canvas.translate(x, y); canvas.scale(1f, 0.22f)
            canvas.drawCircle(0f, 0f, radius, paint)
            canvas.restore()
        }
        fun yAt(layer: Int, x: Float) = row(crest(side, layer, x / HALF))

        for (layer in 0 until LAYERS) {
            val near = layer.toFloat() / (LAYERS - 1)
            val bottom = row(FOOT[layer])
            val wash = if (layer == 1) GREEN else GREY
            // The body: dense under the crest, lost in mist towards its foot.
            var x = 0f
            // Up to the far edge itself: one column short leaves bare paper where the halves meet.
            while (x <= HALF) {
                val top = yAt(layer, x)
                paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.BUTT; paint.strokeWidth = 2.2f
                paint.color = -0x1000000
                paint.shader = LinearGradient(
                    0f, top, 0f, bottom + 6f,
                    intArrayOf(argb(wash, 0.5f + 0.35f * near), argb(if (layer == 2) GREEN else wash, 0.24f + 0.2f * near), argb(PAPER, 0f)),
                    floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
                )
                canvas.drawLine(x, top, x, bottom + 6f, paint)
                x += 2f
            }
            // Dry brush along the crest: broken hairs, heavier at the peaks.
            repeat(520) {
                val from = random.nextFloat() * HALF
                val length = 5f + 26f * random.nextFloat()
                val drop = random.nextFloat() * random.nextFloat() * 9f
                line(from, yAt(layer, from) + drop + 0.8f, from + length, yAt(layer, from + length) + drop + 0.8f, 0.7f + 2.6f * random.nextFloat() * (0.4f + near * 0.6f), INK, (0.2f + 0.6f * random.nextFloat()) * (0.55f + 0.45f * near))
            }
            // Texture strokes down the slopes.
            repeat(650) {
                val from = random.nextFloat() * HALF
                val top = yAt(layer, from)
                val y = top + 3f + random.nextFloat() * random.nextFloat() * (bottom - top) * 0.6f
                val lean = if (yAt(layer, from + 8f) > yAt(layer, from - 8f)) 1f else -1f
                val length = 4f + 14f * random.nextFloat()
                line(from, y, from + lean * length * 0.55f, y + length * 0.8f, 0.6f + 1.8f * random.nextFloat(), INK, 0.1f + 0.28f * random.nextFloat() * (0.5f + near))
            }
            if (layer > 0) repeat(if (layer == 1) 34 else 26) {
                val from = random.nextFloat() * HALF
                val fromMiddle = if (side == 0) from / HALF else 1f - from / HALF
                if (fromMiddle < 0.1f) return@repeat
                val root = yAt(layer, from) + 16f + random.nextFloat() * 14f
                val tall = (13f + 17f * random.nextFloat()) * (0.6f + 0.6f * near)
                line(from, root, from + 2f, root - tall, 1.6f + near, INK, 0.85f)
                for (tier in 0..4) {
                    val y = root - tall * (0.35f + 0.16f * tier)
                    val half = tall * 0.42f * (1f - tier * 0.17f)
                    repeat(11) {
                        val dx = (random.nextFloat() - 0.5f) * 2f * half
                        line(from + dx, y + abs(dx) * 0.22f, from + dx * 1.18f, y + abs(dx) * 0.22f + 2f + 2f * random.nextFloat(), 1.3f, if (random.nextInt(4) == 0) GREEN else INK, 0.75f)
                    }
                }
            }
            // A waterfall in the middle range: bare paper between two wet edges.
            if (layer == 1) {
                val at = HALF * (if (side == 0) 0.27f else 0.38f)
                val top = yAt(layer, at) + 5f
                val foot = bottom - 8f
                var y = top
                while (y < foot) {
                    val u = (y - top) / (foot - top).coerceAtLeast(1f)
                    val half = 2.5f + 6f * u
                    val sway = 4f * sin(u * 5f)
                    line(at + sway - half, y, at + sway + half, y, 3f, PAPER, 0.95f)
                    line(at + sway - half - 2f, y, at + sway - half - 1f, y + 5f, 1.2f + 2f * random.nextFloat(), INK, 0.6f)
                    line(at + sway + half + 2f, y, at + sway + half + 1f, y + 5f, 1.2f + 2f * random.nextFloat(), INK, 0.45f)
                    if (random.nextInt(3) == 0) line(at + sway, y, at + sway + 1f, y + 9f, 0.8f, GREY, 0.6f)
                    y += 3f
                }
                mist(at, foot, 46f, 1f)
            }
            repeat(9) { mist(random.nextFloat() * HALF, bottom - 4f - random.nextFloat() * 14f, 90f + 170f * random.nextFloat(), 0.75f) }
        }
        // Water at the foot, and a small boat on it.
        repeat(150) {
            val x = random.nextFloat() * HALF
            val y = BAND - 4f - random.nextFloat() * 20f
            line(x, y, x + 8f + 30f * random.nextFloat(), y, 0.7f + random.nextFloat(), GREY, 0.3f + 0.3f * random.nextFloat())
        }
        val bx = HALF * (if (side == 0) 0.55f else 0.8f)
        val by = BAND - 26f
        mist(bx, by, 80f, 1f)
        paint.shader = null; paint.style = Paint.Style.FILL; paint.color = argb(INK, 0.9f)
        canvas.drawPath(Path().apply { moveTo(bx - 34f, by - 3f); quadTo(bx, by + 16f, bx + 38f, by - 6f); quadTo(bx, by + 5f, bx - 34f, by - 3f); close() }, paint)
        canvas.drawCircle(bx - 4f, by - 13f, 3.4f, paint)
        line(bx - 4f, by - 10f, bx - 4f, by + 1f, 3.5f, INK, 0.9f)
        line(bx - 11f, by - 14f, bx + 3f, by - 17f, 2.4f, INK, 0.9f)
        line(bx + 2f, by - 18f, bx + 26f, by + 9f, 1.2f, INK, 0.8f)
        line(bx - 40f, by + 10f, bx + 30f, by + 10f, 1f, GREY, 0.6f)
    }
}
