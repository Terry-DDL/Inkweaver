package dev.inkweaver.app.content

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.SamplerMagFilter
import com.pico.spatial.core.ecs.resource.SamplerMinFilter
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

private const val TEXTURE_TAG = "InkSpatialScene"

/**
 * Cached runtime texture set and reusable samplers for Inkweaver IW-06B.
 *
 * Reuses all three accepted IW-06A assets (loaded once from `drawable-nodpi` with
 * `inScaled = false`, zero per-frame bitmap generation):
 * - `ink_material_xuan.png` (512x512 RGB): fiber grain composited into the surrounding sky dome.
 * - `ink_material_sumi.png` (512x512 RGB): bound directly to spatial ink stroke tubes (U along
 *   stroke, V around tube) and sampled into the trailing ink-wash echo veil.
 * - `ink_material_brush_edge.png` (512x128 RGBA straight-alpha PNG, Android-premultiplied on
 *   decode): bound directly to spatial brush-edge ribbons with U=REPEAT, V=CLAMP_TO_EDGE.
 *
 * Plus two lightweight subject-neutral atmospheric textures (`xuanSky`, `cloudWisp`) and the
 * trailing `inkEchoWash` veil with strict zero-alpha borders to prevent quad edge seams.
 */
internal class InkWashTextureSet(
    val xuanSky: TextureResource,
    val sumiPigment: TextureResource,
    val brushEdgeMask: TextureResource,
    val inkEchoWash: TextureResource,
    val cloudWisp: TextureResource,
    val repeatUVSampler: MaterialTextureSampler,
    val repeatUClampVSampler: MaterialTextureSampler,
    val clampUVSampler: MaterialTextureSampler,
) {
    fun close() {
        xuanSky.close()
        sumiPigment.close()
        brushEdgeMask.close()
        inkEchoWash.close()
        cloudWisp.close()
    }

    companion object {
        fun create(context: Context): InkWashTextureSet {
            val res = context.resources
            val decodeOpts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            val xuanBmp = requireNotNull(
                BitmapFactory.decodeResource(res, R.drawable.ink_material_xuan, decodeOpts)
            ) { "Failed to decode R.drawable.ink_material_xuan" }
            val sumiBmp = requireNotNull(
                BitmapFactory.decodeResource(res, R.drawable.ink_material_sumi, decodeOpts)
            ) { "Failed to decode R.drawable.ink_material_sumi" }
            val brushEdgeBmp = requireNotNull(
                BitmapFactory.decodeResource(res, R.drawable.ink_material_brush_edge, decodeOpts)
            ) { "Failed to decode R.drawable.ink_material_brush_edge" }

            // Extract raw ARGB pixel arrays once for offline synthesis of sky and echo textures.
            val xuanW = xuanBmp.width
            val xuanH = xuanBmp.height
            val xuanPixels = IntArray(xuanW * xuanH)
            xuanBmp.getPixels(xuanPixels, 0, xuanW, 0, 0, xuanW, xuanH)
            xuanBmp.recycle()

            val sumiW = sumiBmp.width
            val sumiH = sumiBmp.height
            val sumiPixels = IntArray(sumiW * sumiH)
            sumiBmp.getPixels(sumiPixels, 0, sumiW, 0, 0, sumiW, sumiH)

            val brushW = brushEdgeBmp.width
            val brushH = brushEdgeBmp.height

            val xuanSkyTex = bitmapToTexture(
                bitmap = buildXuanSkyBitmap(512, 256, xuanPixels, xuanW, xuanH),
                name = "ink_xuan_sky",
            )
            val sumiTex = bitmapToTexture(
                bitmap = sumiBmp,
                name = "ink_material_sumi",
            )
            val brushEdgeTex = bitmapToTexture(
                bitmap = brushEdgeBmp,
                name = "ink_material_brush_edge",
            )
            val echoTex = bitmapToTexture(
                bitmap = buildInkEchoWashBitmap(256, 128, sumiPixels, sumiW, sumiH),
                name = "ink_echo_wash",
            )
            val wispTex = bitmapToTexture(
                bitmap = buildCloudWispBitmap(256, 128),
                name = "ink_cloud_wisp",
            )

            val repeatUV = MaterialTextureSampler().apply {
                sWrapMode = SamplerWrapMode.REPEAT
                tWrapMode = SamplerWrapMode.REPEAT
                minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
                magFilter = SamplerMagFilter.LINEAR
            }
            val repeatUClampV = MaterialTextureSampler().apply {
                sWrapMode = SamplerWrapMode.REPEAT
                tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
                minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
                magFilter = SamplerMagFilter.LINEAR
            }
            val clampUV = MaterialTextureSampler().apply {
                sWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
                tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
                minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
                magFilter = SamplerMagFilter.LINEAR
            }

            Log.i(
                TEXTURE_TAG,
                "Loaded IW-06A assets xuan=${xuanW}x${xuanH} sumi=${sumiW}x${sumiH} " +
                    "brushEdge=${brushW}x${brushH}; synthesized sky=512x256 echo=256x128 wisp=256x128 " +
                    "(5 GPU textures, 3 samplers cached)",
            )

            return InkWashTextureSet(
                xuanSky = xuanSkyTex,
                sumiPigment = sumiTex,
                brushEdgeMask = brushEdgeTex,
                inkEchoWash = echoTex,
                cloudWisp = wispTex,
                repeatUVSampler = repeatUV,
                repeatUClampVSampler = repeatUClampV,
                clampUVSampler = clampUV,
            )
        }

        private fun bitmapToTexture(bitmap: Bitmap, name: String): TextureResource {
            val option = TextureCreateOption().apply {
                this.name = name
                textureEncoding = TextureEncoding.SRGB
                mipmapMode = TextureMipmapMode.GENERATE_ALL
            }
            val texture = TextureResource.create(bitmap, option)
            bitmap.recycle()
            return texture
        }

        private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

        private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun hash2(ix: Int, iy: Int, seed: Int): Float {
            var n = ix * 374761393 + iy * 668265263 + seed * 1442695041
            n = (n xor (n ushr 13)) * 1274126177
            return ((n xor (n ushr 16)) and 0x7FFFFFFF).toFloat() / 2147483647.0f
        }

        private fun periodicValueNoise(
            u: Float,
            v: Float,
            periodX: Int,
            periodY: Int,
            seed: Int,
        ): Float {
            val fx = u * periodX
            val fy = v * periodY
            val x0 = floor(fx).toInt()
            val y0 = floor(fy).toInt()
            val tx = fx - x0
            val ty = fy - y0
            val sx = tx * tx * (3f - 2f * tx)
            val sy = ty * ty * (3f - 2f * ty)

            val ix0 = ((x0 % periodX) + periodX) % periodX
            val ix1 = (ix0 + 1) % periodX
            val iy0 = ((y0 % periodY) + periodY) % periodY
            val iy1 = (iy0 + 1) % periodY

            val n00 = hash2(ix0, iy0, seed)
            val n10 = hash2(ix1, iy0, seed)
            val n01 = hash2(ix0, iy1, seed)
            val n11 = hash2(ix1, iy1, seed)
            return lerp(lerp(n00, n10, sx), lerp(n01, n11, sx), sy)
        }

        private fun periodicFbm(u: Float, v: Float, baseFreqX: Int, baseFreqY: Int, seed: Int): Float {
            var sum = 0f
            var amp = 0.52f
            var norm = 0f
            var fx = baseFreqX
            var fy = baseFreqY
            for (octave in 0 until 4) {
                sum += amp * periodicValueNoise(u, v, fx, fy, seed + octave * 31)
                norm += amp
                amp *= 0.50f
                fx *= 2
                fy *= 2
            }
            return (sum / norm).coerceIn(0f, 1f)
        }

        private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
            val k = t.coerceIn(0f, 1f)
            val a = lerp(Color.alpha(c0).toFloat(), Color.alpha(c1).toFloat(), k).toInt()
            val r = lerp(Color.red(c0).toFloat(), Color.red(c1).toFloat(), k).toInt()
            val g = lerp(Color.green(c0).toFloat(), Color.green(c1).toFloat(), k).toInt()
            val b = lerp(Color.blue(c0).toFloat(), Color.blue(c1).toFloat(), k).toInt()
            return Color.argb(a, r, g, b)
        }

        /**
         * Warm Xuan-paper sky dome (1024x512 RGB, seamless along U):
         * - Softly luminous ivory center backlighting the user's strokes.
         * - Deeper warm stone-parchment zenith and base for spatial enclosure.
         * - Real tiled fiber texture extracted from `ink_material_xuan.png`.
         * - Low-frequency subject-neutral ink-wash cloud currents (zero horizons or mountains).
         */
        private fun buildXuanSkyBitmap(
            width: Int,
            height: Int,
            xuanPixels: IntArray,
            xuanW: Int,
            xuanH: Int,
        ): Bitmap {
            val pixels = IntArray(width * height)
            val zenithColor = Color.rgb(0xDD, 0xD1, 0xBC)
            val horizonGlow = Color.rgb(0xF6, 0xF0, 0xE4)
            val groundColor = Color.rgb(0xC9, 0xBC, 0xA6)
            val warmWashColor = Color.rgb(0xB8, 0xAA, 0x93)
            val paleSumiColor = Color.rgb(0x9B, 0x91, 0x82)

            // Reference mean of ink_material_xuan.png (~241, 235, 224) for relative grain modulation.
            val refR = 241f
            val refG = 235f
            val refB = 224f

            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                val baseColor = if (v <= 0.48f) {
                    val k = smoothstep(0.0f, 0.48f, v)
                    lerpColor(zenithColor, horizonGlow, k)
                } else {
                    val k = smoothstep(0.48f, 1.0f, v)
                    lerpColor(horizonGlow, groundColor, k * 0.92f)
                }
                val baseR = Color.red(baseColor).toFloat()
                val baseG = Color.green(baseColor).toFloat()
                val baseB = Color.blue(baseColor).toFloat()
                // Attenuate cloud contrast near poles to avoid pinch distortion.
                val poleFade = sin(PI * v).toFloat().coerceIn(0f, 1f)

                for (x in 0 until width) {
                    val u = x.toFloat() / width.toFloat()

                    // Soft periodic ink-wash cloud currents drifting around the dome.
                    val warpU = u + 0.04f * sin(v * PI.toFloat() * 3f + u * PI.toFloat() * 2f)
                    val cloud1 = periodicFbm(warpU, v, 4, 3, seed = 107)
                    val cloud2 = periodicFbm(u + 0.37f, v * 0.85f + 0.08f, 7, 5, seed = 419)
                    val broadMask = smoothstep(0.32f, 0.74f, cloud1) * (0.30f + 0.70f * poleFade)
                    val inkMask = smoothstep(0.52f, 0.84f, cloud2) * (0.22f + 0.78f * poleFade)

                    var c = lerpColor(
                        Color.rgb(baseR.toInt(), baseG.toInt(), baseB.toInt()),
                        warmWashColor,
                        broadMask * 0.52f,
                    )
                    c = lerpColor(c, paleSumiColor, inkMask * 0.30f)

                    // Modulate by real Xuan paper fiber grain (fine 8x4 tile, restrained contrast).
                    val sx = ((u * 8f) * xuanW).toInt() % xuanW
                    val sy = ((v * 4f) * xuanH).toInt() % xuanH
                    val xp = xuanPixels[sy * xuanW + sx]
                    val dR = (Color.red(xp) - refR) * 0.48f
                    val dG = (Color.green(xp) - refG) * 0.48f
                    val dB = (Color.blue(xp) - refB) * 0.48f

                    val outR = (Color.red(c) + dR).toInt().coerceIn(0, 255)
                    val outG = (Color.green(c) + dG).toInt().coerceIn(0, 255)
                    val outB = (Color.blue(c) + dB).toInt().coerceIn(0, 255)
                    pixels[y * width + x] = Color.rgb(outR, outG, outB)
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        /**
         * Translucent ray-aligned depth echo wash for spatial ink ribbons.
         * PICO `MeshModel` UV convention:
         * - Bitmap top (`y = 0`, `v = 1.0f`): smoky sumi charcoal anchoring the stroke spine.
         * - Bitmap bottom (`y = height - 1`, `v = 0.0f`): strict zero-alpha feathered mist edge.
         */
        private fun buildInkEchoWashBitmap(
            width: Int,
            height: Int,
            sumiPixels: IntArray,
            sumiW: Int,
            sumiH: Int,
        ): Bitmap {
            val pixels = IntArray(width * height)
            val spineR = 0x1F.toFloat()
            val spineG = 0x1D.toFloat()
            val spineB = 0x1B.toFloat()
            val midR = 0x58.toFloat()
            val midG = 0x51.toFloat()
            val midB = 0x48.toFloat()
            val mistR = 0xB5.toFloat()
            val mistG = 0xAA.toFloat()
            val mistB = 0x98.toFloat()

            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat() // 0 = spine, 1 = trailing mist
                val fade = (1f - v).coerceIn(0f, 1f)
                val baseAlpha = fade.let { Math.pow(it.toDouble(), 1.45).toFloat() }
                // Enforce strict zero-alpha margin on bottom rows so CLAMP_TO_EDGE stays spotless.
                val bottomClamp = if (y >= height - 6) 0f else smoothstep(1.0f, 0.84f, v)

                val colorT = smoothstep(0.0f, 0.62f, v)
                val mistT = smoothstep(0.45f, 1.0f, v)
                val rBase = lerp(lerp(spineR, midR, colorT), mistR, mistT)
                val gBase = lerp(lerp(spineG, midG, colorT), mistG, mistT)
                val bBase = lerp(lerp(spineB, midB, colorT), mistB, mistT)

                for (x in 0 until width) {
                    val u = x.toFloat() / (width - 1).toFloat()
                    // Strict zero-alpha side margins to prevent abrupt rectangular ends.
                    val edgeMask = if (x < 4 || x >= width - 4) {
                        0f
                    } else {
                        smoothstep(0.0f, 0.14f, u) * smoothstep(1.0f, 0.86f, u)
                    }

                    // Sample real pigment striation from ink_material_sumi.png.
                    val sx = ((u * 2f) * sumiW).toInt() % sumiW
                    val sy = ((v * 1f) * sumiH).toInt() % sumiH
                    val sumiLuma = Color.red(sumiPixels[sy * sumiW + sx]) / 255f
                    val pigmentMod = (0.82f + (0.28f - sumiLuma).coerceIn(-0.16f, 0.22f))
                    val eddy = 0.78f + 0.34f * periodicFbm(u, v, 5, 3, seed = 733)

                    val a = (baseAlpha * bottomClamp * edgeMask * pigmentMod * eddy * 235f)
                        .toInt()
                        .coerceIn(0, 255)
                    val r = (rBase * (0.90f + 0.20f * sumiLuma)).toInt().coerceIn(0, 255)
                    val g = (gBase * (0.90f + 0.20f * sumiLuma)).toInt().coerceIn(0, 255)
                    val b = (bBase * (0.90f + 0.20f * sumiLuma)).toInt().coerceIn(0, 255)
                    // Pass straight ARGB; Bitmap.createBitmap premultiplies internally.
                    pixels[y * width + x] = Color.argb(a, r, g, b)
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        /**
         * Painterly, subject-neutral Chinese ink-wash cloud wisp (512x256 RGBA).
         * Strict zero-alpha border (>= 10 px on all sides) guarantees zero rectangular seams
         * regardless of viewing angle or mipmap level.
         */
        private fun buildCloudWispBitmap(width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height)
            val paleMist = Color.rgb(0xE8, 0xDF, 0xCF)
            val warmSmoke = Color.rgb(0xAF, 0xA2, 0x8E)
            val inkCore = Color.rgb(0x7A, 0x70, 0x63)

            for (y in 0 until height) {
                val v = y.toFloat() / (height - 1).toFloat()
                val dy = (v - 0.50f) / 0.42f
                val borderY = y < 8 || y >= height - 8
                for (x in 0 until width) {
                    if (borderY || x < 8 || x >= width - 8) {
                        pixels[y * width + x] = Color.TRANSPARENT
                        continue
                    }
                    val u = x.toFloat() / (width - 1).toFloat()
                    val dx = (u - 0.50f) / 0.44f

                    // Organic domain-warped radial envelope so the cloud reads like flowing mist.
                    val warp = periodicFbm(u, v, 3, 2, seed = 911) - 0.5f
                    val distSq = (dx + warp * 0.24f) * (dx + warp * 0.24f) +
                        (dy - warp * 0.18f) * (dy - warp * 0.18f)
                    val envelope = exp(-distSq * 2.35f).toFloat() *
                        smoothstep(1.18f, 0.40f, sqrt(distSq))

                    val fbmBroad = periodicFbm(u, v, 4, 2, seed = 211)
                    val fbmFine = periodicFbm(u + 0.19f, v + 0.11f, 8, 4, seed = 523)
                    val density = (fbmBroad * 0.68f + fbmFine * 0.32f)
                    val wispy = smoothstep(0.22f, 0.78f, density)

                    val a = (envelope * wispy * 215f).toInt().coerceIn(0, 255)
                    if (a == 0) {
                        pixels[y * width + x] = Color.TRANSPARENT
                        continue
                    }
                    val shade = lerpColor(paleMist, warmSmoke, smoothstep(0.30f, 0.70f, density))
                    val finalRgb = lerpColor(shade, inkCore, smoothstep(0.56f, 0.90f, density) * 0.55f)
                    // Pass straight ARGB; Bitmap.createBitmap premultiplies internally.
                    pixels[y * width + x] = Color.argb(
                        a,
                        Color.red(finalRgb),
                        Color.green(finalRgb),
                        Color.blue(finalRgb),
                    )
                }
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }
    }
}
