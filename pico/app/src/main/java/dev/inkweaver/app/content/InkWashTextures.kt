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
 * - Deep sumi charcoal ink: #18191B
 * - Mid slate wash: #4D5356
 * - Pale distant mist: #ACA69A -> #F2ECE0
 */
internal class InkWashTextureSet(
    val xuanSky: TextureResource,
    val heroInkWash: TextureResource,
    val previewInkWash: TextureResource,
    val distantMountainWash: TextureResource,
    val mistBand: TextureResource,
    val waterWash: TextureResource,
) {
    fun close() {
        xuanSky.close()
        heroInkWash.close()
        previewInkWash.close()
        distantMountainWash.close()
        mistBand.close()
        waterWash.close()
    }

    companion object {
        fun create(): InkWashTextureSet = InkWashTextureSet(
            xuanSky = bitmapToTexture(buildXuanSkyBitmap(512, 256)),
            heroInkWash = bitmapToTexture(buildMountainWashBitmap(256, 256, isHero = true)),
            previewInkWash = bitmapToTexture(buildMountainWashBitmap(256, 128, isHero = false)),
            distantMountainWash = bitmapToTexture(buildDistantMountainBitmap(256, 128)),
            mistBand = bitmapToTexture(buildMistBandBitmap(256, 128)),
            waterWash = bitmapToTexture(buildWaterWashBitmap(256, 256)),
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
                // Smooth warm gradient brightest around the horizon.
                val horizonFactor = (1f - kotlin.math.abs(v - 0.52f) * 1.9f).coerceIn(0f, 1f)
                val base = lerpColor(zenithColor, horizonColor, horizonFactor)
                for (x in 0 until width) {
                    val u = x.toFloat() / width.toFloat()
                    // Gentle horizontal paper-wash cloud bands.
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

        /**
         * Vertical sumi-ink mountain wash (fully opaque for clean depth sorting & crisp contrast):
         * - v = 0 (ridge crest): deep charcoal ink
         * - v = 1 (base skirt): warm smoky ink fading into Xuan paper mist tone
         */
        private fun buildMountainWashBitmap(width: Int, height: Int, isHero: Boolean): Bitmap {
            val pixels = IntArray(width * height)
            val crestInk = if (isHero) Color.rgb(0x14, 0x16, 0x19) else Color.rgb(0x1A, 0x1D, 0x21)
            val midWash = if (isHero) Color.rgb(0x36, 0x3C, 0x41) else Color.rgb(0x3B, 0x41, 0x46)
            val lowerWash = if (isHero) Color.rgb(0x8D, 0x87, 0x7C) else Color.rgb(0x7B, 0x75, 0x6B)
            val baseMist = if (isHero) Color.rgb(0xEC, 0xE5, 0xD6) else Color.rgb(0xC8, 0xC0, 0xB0)

            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                for (x in 0 until width) {
                    val u = x.toFloat() / width.toFloat()
                    // Subtle vertical brush-wash streaks mimicking wet sumi bleeding downward.
                    val streak = (
                        sin(u * PI.toFloat() * 14f) * 0.045f +
                            sin(u * PI.toFloat() * 31f + 1.3f) * 0.025f +
                            (hashNoise(x / 2, y / 4) - 0.5f) * 0.03f
                        )
                    val vn = (v + streak * (0.20f + v * 0.80f)).coerceIn(0f, 1f)
                    val color = when {
                        vn < 0.30f -> lerpColor(crestInk, midWash, vn / 0.30f)
                        vn < 0.72f -> lerpColor(midWash, lowerWash, (vn - 0.30f) / 0.42f)
                        else -> lerpColor(lowerWash, baseMist, (vn - 0.72f) / 0.28f)
                    }
                    pixels[y * width + x] = color
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        /** Subtle low-contrast distant mountain range so it never competes with the hero peak. */
        private fun buildDistantMountainBitmap(width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height)
            val distantCrest = Color.argb(165, 0xA7, 0xA1, 0x95)
            val distantBase = Color.argb(30, 0xF0, 0xE9, 0xDC)
            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                val base = lerpColor(distantCrest, distantBase, v * v.coerceAtLeast(0f).let { kotlin.math.sqrt(it) })
                for (x in 0 until width) {
                    val u = x.toFloat() / width.toFloat()
                    val edgeFade = sin(PI * u).toFloat().coerceIn(0f, 1f)
                    val alpha = (Color.alpha(base) * (0.35f + 0.65f * edgeFade)).toInt().coerceIn(0, 255)
                    pixels[y * width + x] = Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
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

        /** Tranquil warm parchment water plane fading gently into mist toward the horizon. */
        private fun buildWaterWashBitmap(width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height)
            val nearWater = Color.rgb(0xDC, 0xD4, 0xC4)
            val farMist = Color.rgb(0xF3, 0xED, 0xDF)
            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                val base = lerpColor(farMist, nearWater, v)
                for (x in 0 until width) {
                    val ripple = sin(y * 0.19f + sin(x * 0.04f) * 2f) * 0.04f
                    val col = lerpColor(base, Color.rgb(0xCE, 0xC5, 0xB4), ripple.coerceAtLeast(0f))
                    pixels[y * width + x] = col
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }
    }
}
