package dev.inkweaver.app.content

import android.graphics.Bitmap
import android.graphics.Color
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Deterministic procedural Chinese ink-wash textures generated offline in memory
 * and uploaded via PICO Spatial SDK's [TextureResource] Bitmap constructor.
 *
 * Palette:
 * - Warm Xuan rice paper: #F4EDE0 / #EBE2D0
 * - Deep sumi charcoal ink: #161719
 * - Smoky wash echo: #232528 -> transparent warm parchment
 */
internal class InkWashTextureSet(
    val xuanSky: TextureResource,
    val mistBand: TextureResource,
    val inkEchoWash: TextureResource,
) {
    fun close() {
        xuanSky.close()
        mistBand.close()
        inkEchoWash.close()
    }

    companion object {
        fun create(): InkWashTextureSet = InkWashTextureSet(
            xuanSky = bitmapToTexture(buildXuanSkyBitmap(512, 256)),
            mistBand = bitmapToTexture(buildMistBandBitmap(256, 128)),
            inkEchoWash = bitmapToTexture(buildInkEchoWashBitmap(256, 128)),
        )

        private fun bitmapToTexture(bitmap: Bitmap): TextureResource {
            val texture = TextureResource(bitmap)
            bitmap.recycle()
            return texture
        }

        private fun hashNoise(x: Int, y: Int): Float {
            val n = sin(x * 12.9898 + y * 78.233) * 43758.5453
            return (n - kotlin.math.floor(n)).toFloat()
        }

        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

        private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
            val k = t.coerceIn(0f, 1f)
            val a = lerp(Color.alpha(c0).toFloat(), Color.alpha(c1).toFloat(), k).toInt()
            val r = lerp(Color.red(c0).toFloat(), Color.red(c1).toFloat(), k).toInt()
            val g = lerp(Color.green(c0).toFloat(), Color.green(c1).toFloat(), k).toInt()
            val b = lerp(Color.blue(c0).toFloat(), Color.blue(c1).toFloat(), k).toInt()
            return Color.argb(a, r, g, b)
        }

        /** Warm off-white Xuan paper sky dome texture with subtle fiber grain. */
        private fun buildXuanSkyBitmap(width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height)
            val zenithColor = Color.rgb(0xE8, 0xDF, 0xCD)
            val horizonColor = Color.rgb(0xF6, 0xF0, 0xE3)
            val inkCloudTint = Color.rgb(0xDF, 0xD5, 0xC2)

            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                val horizonFactor = (1f - kotlin.math.abs(v - 0.52f) * 1.9f).coerceIn(0f, 1f)
                val base = lerpColor(zenithColor, horizonColor, horizonFactor)
                for (x in 0 until width) {
                    val u = x.toFloat() / width.toFloat()
                    val wash = (
                        sin(u * PI.toFloat() * 4f + v * 3f) * 0.35f +
                            cos(u * PI.toFloat() * 6f - v * 5f) * 0.25f +
                            0.4f
                        ).coerceIn(0f, 1f)
                    val grain = (hashNoise(x, y) - 0.5f) * 0.025f
                    val color = lerpColor(base, inkCloudTint, wash * 0.14f + (grain.coerceAtLeast(0f)))
                    pixels[y * width + x] = color
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        /** Soft horizontal warm rice-paper mist band with Gaussian vertical falloff. */
        private fun buildMistBandBitmap(width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                val dy = (v - 0.52f) / 0.28f
                val vAlpha = exp(-dy * dy * 1.4f).toFloat()
                for (x in 0 until width) {
                    val u = x.toFloat() / width.toFloat()
                    val wave = 0.78f + 0.22f * sin(u * PI.toFloat() * 3f + v * 2.5f)
                    val hFade = sin(PI * u).toFloat().coerceIn(0f, 1f)
                    val a = (vAlpha * hFade * wave * 185f).toInt().coerceIn(0, 255)
                    pixels[y * width + x] = Color.argb(a, 0xF5, 0xEF, 0xE2)
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        /**
         * Smoky sumi depth-echo texture for spatial ink ribbons.
         * In PICO `MeshModel` UV convention:
         * - Bitmap top (`y = 0`, `v = 1.0f`): deep smoky charcoal `#232528` anchoring the ink spine.
         * - Bitmap bottom (`y = height - 1`, `v = 0.0f`): transparent warm parchment trailing into mist.
         */
        private fun buildInkEchoWashBitmap(width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height)
            val spineR = 0x23
            val spineG = 0x25
            val spineB = 0x28
            val mistR = 0xD8
            val mistG = 0xCE
            val mistB = 0xBD

            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat() // 0 = top (spine), 1 = bottom (trailing mist)
                val fade = (1f - v)
                val alphaCurve = fade * fade * (0.85f + 0.15f * fade)
                val r = lerp(spineR.toFloat(), mistR.toFloat(), v).toInt().coerceIn(0, 255)
                val g = lerp(spineG.toFloat(), mistG.toFloat(), v).toInt().coerceIn(0, 255)
                val b = lerp(spineB.toFloat(), mistB.toFloat(), v).toInt().coerceIn(0, 255)
                for (x in 0 until width) {
                    val u = x.toFloat() / (width - 1).toFloat()
                    val endFade = 0.35f + 0.65f * sin(PI * u).toFloat().coerceIn(0f, 1f)
                    val fiber = 0.88f + 0.12f * sin(u * PI.toFloat() * 11f + v * 3f) +
                        (hashNoise(x / 2, y / 2) - 0.5f) * 0.06f
                    val a = (alphaCurve * endFade * fiber * 195f).toInt().coerceIn(0, 255)
                    pixels[y * width + x] = Color.argb(a, r, g, b)
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }
    }
}
