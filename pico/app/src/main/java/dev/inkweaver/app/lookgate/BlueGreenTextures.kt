package dev.inkweaver.app.lookgate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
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
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

private const val TAG = "BlueGreenLookGate"

/**
 * Cached CPU-synthesized texture set for the IW-10A blue-green landscape look gate.
 * Uses allocation-free 2D hash-FBM loops so full texture generation completes in ~1 second
 * while preserving silk weave, cinnabar sun, ridged mountains, hoof ripples, and sharp scales.
 */
internal data class PreparedBlueGreenBitmaps(
    val skyColor: Bitmap,
    val skyMono: Bitmap,
    val ridgesColor: List<Bitmap>,
    val ridgesMono: List<Bitmap>,
    val waterColor: Bitmap,
    val waterMono: Bitmap,
    val qilinBodyColor: Bitmap,
    val qilinBodyMono: Bitmap,
    val detailAtlasColor: Bitmap,
    val detailAtlasMono: Bitmap,
    val pineNeedleColor: Bitmap,
    val pineNeedleMono: Bitmap,
    val mistWisp: Bitmap,
    val mineralGrain: Bitmap,
    val cpuBuildTimeMs: Long,
)

internal class BlueGreenTextureSet(
    val skyColor: TextureResource,
    val skyMono: TextureResource,
    val ridgesColor: List<TextureResource>,
    val ridgesMono: List<TextureResource>,
    val waterColor: TextureResource,
    val waterMono: TextureResource,
    val qilinBodyColor: TextureResource,
    val qilinBodyMono: TextureResource,
    val detailAtlasColor: TextureResource,
    val detailAtlasMono: TextureResource,
    val pineNeedleColor: TextureResource,
    val pineNeedleMono: TextureResource,
    val mistWisp: TextureResource,
    val mineralGrain: TextureResource,
    val repeatUV: MaterialTextureSampler,
    val repeatUClampV: MaterialTextureSampler,
    val clampUV: MaterialTextureSampler,
    val buildTimeMs: Long,
) {
    fun close() {
        skyColor.close()
        skyMono.close()
        ridgesColor.forEach { it.close() }
        ridgesMono.forEach { it.close() }
        waterColor.close()
        waterMono.close()
        qilinBodyColor.close()
        qilinBodyMono.close()
        detailAtlasColor.close()
        detailAtlasMono.close()
        pineNeedleColor.close()
        pineNeedleMono.close()
        mistWisp.close()
        mineralGrain.close()
    }

    companion object {
        /** Runs entirely off the main thread (pure CPU bitmap synthesis, zero GPU calls). */
        fun prepareBitmaps(context: Context): PreparedBlueGreenBitmaps {
            val t0 = SystemClock.elapsedRealtime()
            val opts = BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val xuanBmp = BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts)
            val xuanW = xuanBmp?.width ?: 0
            val xuanH = xuanBmp?.height ?: 0
            val xuanPixels = if (xuanBmp != null) {
                IntArray(xuanW * xuanH).also {
                    xuanBmp.getPixels(it, 0, xuanW, 0, 0, xuanW, xuanH)
                    xuanBmp.recycle()
                }
            } else {
                IntArray(0)
            }

            // Sun framed clearly between Qilin's antlers/mane and the midground pine.
            val sunDir = V3(0.11f, 0.25f, -0.962f).normalized()

            val (skyC, skyM) = buildSkyBitmaps(1024, 512, sunDir, xuanPixels, xuanW, xuanH)
            val tSky = SystemClock.elapsedRealtime()

            val ridgeKs = floatArrayOf(0.80f, 0.56f, 0.36f)
            val ridgeSeeds = floatArrayOf(13f, 7f, 2f)
            val ridgesC = ArrayList<Bitmap>(3)
            val ridgesM = ArrayList<Bitmap>(3)
            for (i in 0 until 3) {
                val (rc, rm) = buildRidgeBitmaps(1024, 256, ridgeSeeds[i], ridgeKs[i])
                ridgesC += rc
                ridgesM += rm
            }
            val tRidge = SystemClock.elapsedRealtime()

            val (wCol, wMono) = buildWaterBitmaps(512, 512)
            val tWater = SystemClock.elapsedRealtime()

            val (qbCol, qbMono) = buildQilinScaleBitmaps(512, 512)
            val (daCol, daMono) = buildDetailAtlasBitmaps(256, 256)
            val (pnCol, pnMono) = buildPineNeedleBitmaps(256, 160)
            val mist = buildMistWispBitmap(256, 128)
            val grain = buildMineralGrainBitmap(256, 256, xuanPixels, xuanW, xuanH)

            val cpuMs = SystemClock.elapsedRealtime() - t0
            Log.i(
                TAG,
                "bitmaps_prepared cpu_ms=$cpuMs sky_ms=${tSky - t0} ridge_ms=${tRidge - tSky} " +
                    "water_ms=${tWater - tRidge} rest_ms=${SystemClock.elapsedRealtime() - tWater}",
            )
            return PreparedBlueGreenBitmaps(
                skyColor = skyC,
                skyMono = skyM,
                ridgesColor = ridgesC,
                ridgesMono = ridgesM,
                waterColor = wCol,
                waterMono = wMono,
                qilinBodyColor = qbCol,
                qilinBodyMono = qbMono,
                detailAtlasColor = daCol,
                detailAtlasMono = daMono,
                pineNeedleColor = pnCol,
                pineNeedleMono = pnMono,
                mistWisp = mist,
                mineralGrain = grain,
                cpuBuildTimeMs = cpuMs,
            )
        }

        /** Uploads prepared bitmaps on the main/render thread and recycles all bitmaps. */
        fun uploadPrepared(prepared: PreparedBlueGreenBitmaps): BlueGreenTextureSet {
            val t0 = SystemClock.elapsedRealtime()
            val skyColor = upload(prepared.skyColor, "iw10_sky_color")
            val skyMono = upload(prepared.skyMono, "iw10_sky_mono")
            val ridgesColor = prepared.ridgesColor.mapIndexed { i, b -> upload(b, "iw10_ridge_c_$i") }
            val ridgesMono = prepared.ridgesMono.mapIndexed { i, b -> upload(b, "iw10_ridge_m_$i") }
            val waterColor = upload(prepared.waterColor, "iw10_water_color")
            val waterMono = upload(prepared.waterMono, "iw10_water_mono")
            val qilinBodyColor = upload(prepared.qilinBodyColor, "iw10_qilin_body_c")
            val qilinBodyMono = upload(prepared.qilinBodyMono, "iw10_qilin_body_m")
            val detailAtlasColor = upload(prepared.detailAtlasColor, "iw10_detail_c")
            val detailAtlasMono = upload(prepared.detailAtlasMono, "iw10_detail_m")
            val pineNeedleColor = upload(prepared.pineNeedleColor, "iw10_pine_c")
            val pineNeedleMono = upload(prepared.pineNeedleMono, "iw10_pine_m")
            val mistWisp = upload(prepared.mistWisp, "iw10_mist_wisp")
            val mineralGrain = upload(prepared.mineralGrain, "iw10_mineral_grain")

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

            val uploadMs = SystemClock.elapsedRealtime() - t0
            Log.i(TAG, "textures_uploaded upload_ms=$uploadMs cpu_ms=${prepared.cpuBuildTimeMs}")
            return BlueGreenTextureSet(
                skyColor = skyColor,
                skyMono = skyMono,
                ridgesColor = ridgesColor,
                ridgesMono = ridgesMono,
                waterColor = waterColor,
                waterMono = waterMono,
                qilinBodyColor = qilinBodyColor,
                qilinBodyMono = qilinBodyMono,
                detailAtlasColor = detailAtlasColor,
                detailAtlasMono = detailAtlasMono,
                pineNeedleColor = pineNeedleColor,
                pineNeedleMono = pineNeedleMono,
                mistWisp = mistWisp,
                mineralGrain = mineralGrain,
                repeatUV = repeatUV,
                repeatUClampV = repeatUClampV,
                clampUV = clampUV,
                buildTimeMs = prepared.cpuBuildTimeMs + uploadMs,
            )
        }

        fun create(context: Context): BlueGreenTextureSet = uploadPrepared(prepareBitmaps(context))

        private fun upload(bitmap: Bitmap, name: String): TextureResource {
            val opt = TextureCreateOption().apply {
                this.name = name
                textureEncoding = TextureEncoding.SRGB
                mipmapMode = TextureMipmapMode.GENERATE_ALL
            }
            val tex = TextureResource.create(bitmap, opt)
            bitmap.recycle()
            return tex
        }

        private fun packArgb(r: Float, g: Float, b: Float, a: Float = 1f): Int {
            val ai = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
        }

        private fun buildSkyBitmaps(
            w: Int,
            h: Int,
            sunDir: V3,
            xuanPx: IntArray,
            xuanW: Int,
            xuanH: Int,
        ): Pair<Bitmap, Bitmap> {
            val pxC = IntArray(w * h)
            val pxM = IntArray(w * h)
            val cPapR = InkPaintMath.COLOR_PAPER.r; val cPapG = InkPaintMath.COLOR_PAPER.g; val cPapB = InkPaintMath.COLOR_PAPER.b
            val cTopR = InkPaintMath.COLOR_TOP.r; val cTopG = InkPaintMath.COLOR_TOP.g; val cTopB = InkPaintMath.COLOR_TOP.b
            val cSunR = InkPaintMath.COLOR_SUN.r; val cSunG = InkPaintMath.COLOR_SUN.g; val cSunB = InkPaintMath.COLOR_SUN.b
            val mPapR = InkPaintMath.MONO_PAPER.r; val mPapG = InkPaintMath.MONO_PAPER.g; val mPapB = InkPaintMath.MONO_PAPER.b
            val mTopR = InkPaintMath.MONO_TOP.r; val mTopG = InkPaintMath.MONO_TOP.g; val mTopB = InkPaintMath.MONO_TOP.b
            val mSunR = InkPaintMath.MONO_SUN.r; val mSunG = InkPaintMath.MONO_SUN.g; val mSunB = InkPaintMath.MONO_SUN.b
            val hasXuan = xuanPx.isNotEmpty() && xuanW > 0 && xuanH > 0

            val cosT = FloatArray(w) { x -> cos(x.toFloat() / w * PI.toFloat() * 2f) }
            val sinT = FloatArray(w) { x -> sin(x.toFloat() / w * PI.toFloat() * 2f) }

            for (y in 0 until h) {
                val tv = 1f - y.toFloat() / (h - 1)
                val phi = (1f - tv) * PI.toFloat()
                val dy = cos(phi)
                val sp = sin(phi)
                val gC = InkPaintMath.smoothstep(0.02f, 0.78f, dy) * 0.80f
                val gM = InkPaintMath.smoothstep(0.04f, 0.82f, dy) * 0.90f
                val cloudElevC = InkPaintMath.smoothstep(-0.02f, 0.22f, dy) * 0.62f
                val cloudElevM = InkPaintMath.smoothstep(-0.04f, 0.35f, dy) * 0.65f
                val rowOff = y * w
                val xuanRow = if (hasXuan) ((y * 2) % xuanH) * xuanW else 0

                for (x in 0 until w) {
                    val dx = sp * cosT[x]
                    val dz = sp * sinT[x]

                    // Soft periodic sky clouds
                    val cc = InkPaintMath.fb2(dx * 3.0f + dz * 1.7f + 10f, dy * 8.0f + 5f, 3, 17)
                    val cmC = InkPaintMath.smoothstep(0.46f, 0.75f, cc) * cloudElevC
                    val cmM = InkPaintMath.smoothstep(0.48f, 0.78f, cc) * cloudElevM

                    var cr = (cPapR * 1.02f).coerceAtMost(1f); var cg = (cPapG * 1.02f).coerceAtMost(1f); var cb = (cPapB * 1.02f).coerceAtMost(1f)
                    cr += (cTopR - cr) * gC; cg += (cTopG - cg) * gC; cb += (cTopB - cb) * gC
                    cr += ((cPapR * 0.4f + 0.6f) - cr) * cmC
                    cg += ((cPapG * 0.4f + 0.588f) - cg) * cmC
                    cb += ((cPapB * 0.4f + 0.558f) - cb) * cmC

                    var mr = (mPapR * 1.03f).coerceAtMost(1f); var mg = (mPapG * 1.03f).coerceAtMost(1f); var mb = (mPapB * 1.03f).coerceAtMost(1f)
                    mr += (mTopR - mr) * gM; mg += (mTopG - mg) * gM; mb += (mTopB - mb) * gM
                    mr += (mTopR * 0.80f - mr) * cmM
                    mg += (mTopG * 0.80f - mg) * cmM
                    mb += (mTopB * 0.80f - mb) * cmM

                    // Flat cinnabar sun disc + soft halo
                    val dotSun = (dx * sunDir.x + dy * sunDir.y + dz * sunDir.z).coerceIn(-1f, 1f)
                    if (dotSun > 0.78f) {
                        val r = acos(dotSun)
                        val halo = exp(-r * 4.8f).toFloat() * 0.28f
                        cr += (cSunR - cr) * halo; cg += (cSunG - cg) * halo; cb += (cSunB - cb) * halo
                        if (r < 0.12f) {
                            val e = InkPaintMath.n2(dx * 16f, dy * 16f, 41) * 0.007f
                            val sm = InkPaintMath.smoothstep(0.106f, 0.097f, r + e)
                            val smC = sm * 0.94f
                            val sr = cSunR + (cPapR - cSunR) * (0.12f * cc)
                            val sg = cSunG + (cPapG - cSunG) * (0.12f * cc)
                            val sb = cSunB + (cPapB - cSunB) * (0.12f * cc)
                            cr += (sr - cr) * smC; cg += (sg - cg) * smC; cb += (sb - cb) * smC
                            val smM = sm * 0.28f
                            mr += (mSunR - mr) * smM; mg += (mSunG - mg) * smM; mb += (mSunB - mb) * smM
                        }
                    }

                    // Moiré-free antique woven silk grain (smooth warp/weft noise + Xuan fiber)
                    val warpN = InkPaintMath.n2(x * 0.22f, y * 0.04f, 73)
                    val weftN = InkPaintMath.n2(x * 0.04f, y * 0.22f, 89)
                    val fine = InkPaintMath.n2(x * 0.09f, y * 0.09f, 103)
                    var silkMul = 0.968f + (0.40f * warpN + 0.40f * weftN + 0.20f * fine - 0.5f) * 0.048f
                    if (hasXuan) {
                        val xp = xuanPx[xuanRow + ((x * 2) % xuanW)]
                        val luma = (((xp ushr 16) and 0xFF) + ((xp ushr 8) and 0xFF) + (xp and 0xFF)) * (1f / 765f)
                        silkMul += (luma - 0.92f) * 0.22f
                    }
                    pxC[rowOff + x] = packArgb(cr * silkMul, cg * silkMul, cb * silkMul)
                    pxM[rowOff + x] = packArgb(mr * silkMul, mg * silkMul, mb * silkMul)
                }
            }
            return Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888) to
                Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildRidgeBitmaps(w: Int, h: Int, seed: Float, darkK: Float): Pair<Bitmap, Bitmap> {
            val pxC = IntArray(w * h)
            val pxM = IntArray(w * h)
            val seedI = seed.toInt()
            val heights = FloatArray(w)
            for (i in 0 until w) {
                val u = i.toFloat() / w
                var v = 0f
                var a = 0.5f
                var freq = 6.0f
                for (oct in 0 until 6) {
                    val s = seed + oct * 9f
                    val wu = InkPaintMath.seedN(u * freq, s)
                    val w1 = InkPaintMath.seedN((u + 1f) * freq, s)
                    val b = if (u < 0.08f) wu * (u / 0.08f) + w1 * (1f - u / 0.08f) else wu
                    v += a * (1f - abs(2f * b - 1f))
                    a *= 0.48f
                    freq *= 2.1f
                }
                heights[i] = (v.coerceAtLeast(0f).toDouble().pow(1.85) * 0.92).toFloat().coerceIn(0.05f, 0.94f)
            }

            val cPapR = InkPaintMath.COLOR_PAPER.r; val cPapG = InkPaintMath.COLOR_PAPER.g; val cPapB = InkPaintMath.COLOR_PAPER.b
            val mPapR = InkPaintMath.MONO_PAPER.r; val mPapG = InkPaintMath.MONO_PAPER.g; val mPapB = InkPaintMath.MONO_PAPER.b
            val mixK = (darkK * 1.28f).coerceIn(0f, 0.94f)

            for (y in 0 until h) {
                val qy = 1f - y.toFloat() / (h - 1)
                val rowOff = y * w
                for (x in 0 until w) {
                    val ridgeH = heights[x]
                    val e = ridgeH - qy
                    if (e < -0.02f) continue
                    val qx = x.toFloat() / w
                    val edgeN = InkPaintMath.n2(qx * 68f, qy * 14f, seedI) * 0.010f - 0.005f
                    val silAlpha = InkPaintMath.smoothstep(0f, 0.022f, e + edgeN)
                    if (silAlpha <= 0.003f) continue

                    val ePos = max(e, 0f)
                    val edge = exp(-ePos * 26f).toFloat()
                    val cun = InkPaintMath.smoothstep(0.48f, 0.72f, InkPaintMath.fb2(qx * 140f + qy * 10f, qy * 12f, 2, seedI + 4)) *
                        exp(-ePos * 5.2f).toFloat()
                    val mistN = (InkPaintMath.n2(qx * 22f, qy * 4f, seedI + 9) - 0.5f) * 0.28f
                    val footMist = InkPaintMath.smoothstep(0.05f, 0.46f, qy + mistN)
                    val a = silAlpha * footMist

                    // Colour mineral gradient: ochre foot -> malachite mid -> azurite peak
                    val hh = (qy / max(ridgeH, 0.08f)).coerceIn(0f, 1.2f)
                    val n1 = (InkPaintMath.n2(qx * 42f, qy * 8f, seedI + 19) - 0.5f) * 0.48f
                    val n2 = (InkPaintMath.n2(qx * 32f, qy * 9f, seedI + 29) - 0.5f) * 0.56f
                    val tMal = InkPaintMath.smoothstep(0.05f, 0.45f, hh + n1)
                    val tAzu = InkPaintMath.smoothstep(0.45f, 0.92f, hh + n2)
                    var hr = 0.80f + (0.36f - 0.80f) * tMal; var hg = 0.66f + (0.62f - 0.66f) * tMal; var hb = 0.44f + (0.47f - 0.44f) * tMal
                    hr += (0.10f - hr) * tAzu; hg += (0.36f - hg) * tAzu; hb += (0.53f - hb) * tAzu
                    var cr = cPapR + (hr - cPapR) * mixK
                    var cg = cPapG + (hg - cPapG) * mixK
                    var cb = cPapB + (hb - cPapB) * mixK
                    val inkAmt = (0.64f * exp(-ePos * 62f).toFloat() + 0.34f * cun) * darkK
                    cr += (0.09f - cr) * inkAmt; cg += (0.20f - cg) * inkAmt; cb += (0.27f - cb) * inkAmt
                    pxC[rowOff + x] = packArgb(cr, cg, cb, a)

                    // Monochrome ink-wash ridge
                    val mt = (0.32f + 0.62f * edge + 0.48f * cun).coerceIn(0f, 1f) * darkK
                    val mr = mPapR * 0.94f + (0.085f - mPapR * 0.94f) * mt
                    val mg = mPapG * 0.94f + (0.075f - mPapG * 0.94f) * mt
                    val mb = mPapB * 0.94f + (0.070f - mPapB * 0.94f) * mt
                    pxM[rowOff + x] = packArgb(mr, mg, mb, a)
                }
            }
            return Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888) to
                Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildWaterBitmaps(w: Int, h: Int): Pair<Bitmap, Bitmap> {
            val pxC = IntArray(w * h)
            val pxM = IntArray(w * h)
            val maxR = BlueGreenWorldBuilder.WATER_RADIUS
            val cPapR = InkPaintMath.COLOR_PAPER.r; val cPapG = InkPaintMath.COLOR_PAPER.g; val cPapB = InkPaintMath.COLOR_PAPER.b
            val mPapR = InkPaintMath.MONO_PAPER.r; val mPapG = InkPaintMath.MONO_PAPER.g; val mPapB = InkPaintMath.MONO_PAPER.b

            for (y in 0 until h) {
                val tv = 1f - y.toFloat() / (h - 1)
                val dz = (0.5f - tv) * 2f * maxR
                val rowOff = y * w
                for (x in 0 until w) {
                    val tu = x.toFloat() / (w - 1)
                    val dx = (tu - 0.5f) * 2f * maxR
                    val r = hypot(dx, dz)
                    val edgeAlpha = 1f - InkPaintMath.smoothstep(maxR * 0.84f, maxR * 0.99f, r)
                    if (edgeAlpha <= 0.002f) continue

                    val b = InkPaintMath.fb2(dx * 0.22f, dz * 0.48f, 3, 11)
                    val ringWave = 0.5f + 0.5f * sin(r * 4.2f)
                    val ring = ringWave * ringWave * ringWave * ringWave * ringWave * ringWave * ringWave * exp(-r * 0.22f).toFloat()
                    val line = InkPaintMath.smoothstep(0.56f, 0.76f, InkPaintMath.fb2(dx * 0.35f, dz * 2.1f, 2, 23)) *
                        InkPaintMath.smoothstep(1.8f, 8.0f, r)
                    val distFade = InkPaintMath.smoothstep(16f, 62f, r)
                    val ton = (InkPaintMath.smoothstep(0.42f, 0.80f, b) * 0.30f + ring * 0.55f + line * 0.22f) * (1f - distFade)

                    val pf = InkPaintMath.smoothstep(4f, 52f, r) * 0.86f
                    val shimmer = line * (1f - InkPaintMath.smoothstep(20f, 58f, r))
                    var cr = 0.30f + (cPapR - 0.30f) * pf + 0.12f * shimmer
                    var cg = 0.57f + (cPapG - 0.57f) * pf + 0.13f * shimmer
                    var cb = 0.55f + (cPapB - 0.55f) * pf + 0.10f * shimmer
                    val ct = (ton * 0.60f).coerceIn(0f, 0.80f)
                    cr += (0.06f - cr) * ct; cg += (0.28f - cg) * ct; cb += (0.36f - cb) * ct
                    val shadow = exp(-(dx * dx * 0.25f + dz * dz * 0.65f)).toFloat() * 0.22f
                    cr += (0.09f - cr) * shadow; cg += (0.20f - cg) * shadow; cb += (0.27f - cb) * shadow
                    val crestWave = 0.5f + 0.5f * sin(r * 4.2f - 0.8f)
                    val crest = crestWave * crestWave * crestWave * crestWave * crestWave * crestWave * crestWave * crestWave * exp(-r * 0.24f).toFloat() * 0.52f
                    cr += (cPapR - cr) * crest; cg += (cPapG - cg) * crest; cb += (cPapB - cb) * crest
                    pxC[rowOff + x] = packArgb(cr, cg, cb, edgeAlpha)

                    val mt = (ton * 0.72f).coerceIn(0f, 0.82f)
                    val mr = mPapR * 0.97f + (0.085f - mPapR * 0.97f) * mt
                    val mg = mPapG * 0.97f + (0.075f - mPapG * 0.97f) * mt
                    val mb = mPapB * 0.97f + (0.070f - mPapB * 0.97f) * mt
                    pxM[rowOff + x] = packArgb(mr, mg, mb, edgeAlpha)
                }
            }
            return Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888) to
                Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildQilinScaleBitmaps(w: Int, h: Int): Pair<Bitmap, Bitmap> {
            val pxC = IntArray(w * h)
            val pxM = IntArray(w * h)
            val br = InkPaintMath.QILIN_MALACHITE.r; val bg = InkPaintMath.QILIN_MALACHITE.g; val bb = InkPaintMath.QILIN_MALACHITE.b
            val ar = (InkPaintMath.QILIN_ACCENT_CINNABAR.r * 1.15f).coerceAtMost(1f)
            val ag = (InkPaintMath.QILIN_ACCENT_CINNABAR.g * 1.15f).coerceAtMost(1f)
            val ab = (InkPaintMath.QILIN_ACCENT_CINNABAR.b * 1.15f).coerceAtMost(1f)

            for (y in 0 until h) {
                val tv = 1f - y.toFloat() / h
                val rowOff = y * w
                for (x in 0 until w) {
                    val tu = x.toFloat() / w
                    val su = tu * 8f
                    val sv = tv * 10f
                    var d = 9f
                    for (i in 0..1) {
                        val sh = i * 0.5f
                        val fx = InkPaintMath.fract(su + sh) - 0.5f
                        val fy = InkPaintMath.fract(sv + sh) - 0.95f
                        val dist = abs(hypot(fx, fy * 0.92f) - 0.52f)
                        if (dist < d) d = dist
                    }
                    val arc = InkPaintMath.smoothstep(0.095f, 0.022f, d)
                    val vary = 0.58f + 0.36f * InkPaintMath.fb2(tu * 5f + 2f, tv * 5f + 7f, 2, 19)
                    val grain = InkPaintMath.n2(tu * 52f, tv * 52f, 37)
                    val gm = 0.90f + 0.18f * grain

                    val sc = (arc * vary * 0.86f).coerceIn(0f, 1f)
                    val cr = (br + (ar - br) * sc) * gm
                    val cg = (bg + (ag - bg) * sc) * gm
                    val cb = (bb + (ab - bb) * sc) * gm
                    pxC[rowOff + x] = packArgb(cr, cg, cb)

                    val sm = (arc * vary * 0.50f).coerceIn(0f, 1f)
                    val mr = (0.92f + (0.28f - 0.92f) * sm) * gm
                    val mg = (0.90f + (0.25f - 0.90f) * sm) * gm
                    val mb = (0.86f + (0.22f - 0.86f) * sm) * gm
                    pxM[rowOff + x] = packArgb(mr, mg, mb)
                }
            }
            return Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888) to
                Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildDetailAtlasBitmaps(w: Int, h: Int): Pair<Bitmap, Bitmap> {
            val pxC = IntArray(w * h)
            val pxM = IntArray(w * h)
            for (y in 0 until h) {
                val tv = 1f - y.toFloat() / (h - 1)
                val rowOff = y * w
                for (x in 0 until w) {
                    val tu = x.toFloat() / (w - 1)
                    val g = 0.92f + 0.14f * InkPaintMath.n2(tu * 28f, tv * 28f, 51)
                    val cr: Float; val cg: Float; val cb: Float
                    val mr: Float; val mg: Float; val mb: Float
                    if (tv >= 0.5f) {
                        if (tu < 0.5f) {
                            val uL = (tu * 2f).coerceIn(0f, 1f) * 0.85f
                            cr = InkPaintMath.QILIN_ACCENT_CINNABAR.r + (InkPaintMath.FLAME_ORANGE_TIP.r - InkPaintMath.QILIN_ACCENT_CINNABAR.r) * uL
                            cg = InkPaintMath.QILIN_ACCENT_CINNABAR.g + (InkPaintMath.FLAME_ORANGE_TIP.g - InkPaintMath.QILIN_ACCENT_CINNABAR.g) * uL
                            cb = InkPaintMath.QILIN_ACCENT_CINNABAR.b + (InkPaintMath.FLAME_ORANGE_TIP.b - InkPaintMath.QILIN_ACCENT_CINNABAR.b) * uL
                            mr = 0.24f + 0.31f * uL; mg = 0.22f + 0.30f * uL; mb = 0.20f + 0.28f * uL
                        } else if (tu < 0.75f) {
                            cr = InkPaintMath.IVORY.r; cg = InkPaintMath.IVORY.g; cb = InkPaintMath.IVORY.b
                            mr = 0.86f; mg = 0.83f; mb = 0.77f
                        } else {
                            cr = InkPaintMath.GOLD_EYE.r; cg = InkPaintMath.GOLD_EYE.g; cb = InkPaintMath.GOLD_EYE.b
                            mr = 0.65f; mg = 0.62f; mb = 0.57f
                        }
                    } else {
                        if (tu < 0.5f) {
                            cr = InkPaintMath.SUMI_INK.r; cg = InkPaintMath.SUMI_INK.g; cb = InkPaintMath.SUMI_INK.b
                            mr = cr; mg = cg; mb = cb
                        } else if (tu < 0.75f) {
                            cr = 0.16f; cg = 0.20f; cb = 0.19f
                            mr = InkPaintMath.SUMI_INK.r; mg = InkPaintMath.SUMI_INK.g; mb = InkPaintMath.SUMI_INK.b
                        } else {
                            cr = InkPaintMath.COLOR_PAPER.r; cg = InkPaintMath.COLOR_PAPER.g; cb = InkPaintMath.COLOR_PAPER.b
                            mr = cr; mg = cg; mb = cb
                        }
                    }
                    pxC[rowOff + x] = packArgb(cr * g, cg * g, cb * g)
                    pxM[rowOff + x] = packArgb(mr * g, mg * g, mb * g)
                }
            }
            return Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888) to
                Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildPineNeedleBitmaps(w: Int, h: Int): Pair<Bitmap, Bitmap> {
            val pxC = IntArray(w * h)
            val pxM = IntArray(w * h)
            for (y in 4 until h - 4) {
                val qy = 1f - y.toFloat() / (h - 1)
                val py = qy * 2f - 1f
                val rowOff = y * w
                for (x in 4 until w - 4) {
                    val qx = x.toFloat() / (w - 1)
                    val px = qx * 2f - 1f
                    val a = atan2(px, py + 0.75f)
                    val r = hypot(px, py + 0.75f)
                    val al = InkPaintMath.smoothstep(1.52f, 0.90f, r + InkPaintMath.n2(a * 22f, 1.5f, 13) * 0.48f) *
                        InkPaintMath.smoothstep(1.32f, 1.02f, abs(a)) *
                        InkPaintMath.smoothstep(0.24f, 0.74f, abs(sin(a * 28f + InkPaintMath.n2(qx * 9f, qy * 9f, 29) * 2.8f))) *
                        InkPaintMath.smoothstep(0f, 0.22f, r)
                    if (al <= 0.004f) continue
                    val af = (al * 0.92f).coerceIn(0f, 1f)
                    pxC[rowOff + x] = packArgb(
                        0.06f + (0.16f - 0.06f) * qy,
                        0.25f + (0.47f - 0.25f) * qy,
                        0.24f + (0.36f - 0.24f) * qy,
                        af,
                    )
                    pxM[rowOff + x] = packArgb(
                        0.085f + 0.12f * qy,
                        0.075f + 0.11f * qy,
                        0.070f + 0.10f * qy,
                        af,
                    )
                }
            }
            return Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888) to
                Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildMistWispBitmap(w: Int, h: Int): Bitmap {
            val pixels = IntArray(w * h)
            val mr = InkPaintMath.COLOR_PAPER.r * 0.45f + 0.55f
            val mg = InkPaintMath.COLOR_PAPER.g * 0.45f + 0.539f
            val mb = InkPaintMath.COLOR_PAPER.b * 0.45f + 0.522f
            for (y in 6 until h - 6) {
                val v = y.toFloat() / (h - 1)
                val dy = (v - 0.5f) / 0.42f
                val rowOff = y * w
                for (x in 6 until w - 6) {
                    val u = x.toFloat() / (w - 1)
                    val dx = (u - 0.5f) / 0.44f
                    val d = InkPaintMath.fb2(u * 3.6f, v * 5.2f, 3, 47)
                    val len = hypot(dx, dy * 1.15f)
                    val al = InkPaintMath.smoothstep(1.05f, 0.22f, len) * InkPaintMath.smoothstep(0.32f, 0.65f, d) * 0.72f
                    if (al > 0.004f) pixels[rowOff + x] = packArgb(mr, mg, mb, al)
                }
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }

        private fun buildMineralGrainBitmap(w: Int, h: Int, xuanPx: IntArray, xuanW: Int, xuanH: Int): Bitmap {
            val pixels = IntArray(w * h)
            val hasXuan = xuanPx.isNotEmpty() && xuanW > 0 && xuanH > 0
            val period = 32
            for (y in 0 until h) {
                val rowOff = y * w
                val xr = if (hasXuan) ((y * 2) % xuanH) * xuanW else 0
                val fy = (y.toFloat() / h) * period
                val iy0 = fy.toInt() % period
                val iy1 = (iy0 + 1) % period
                val ty = (fy - fy.toInt()).let { it * it * (3f - 2f * it) }
                for (x in 0 until w) {
                    val fx = (x.toFloat() / w) * period
                    val ix0 = fx.toInt() % period
                    val ix1 = (ix0 + 1) % period
                    val tx = (fx - fx.toInt()).let { it * it * (3f - 2f * it) }
                    val n00 = InkPaintMath.hash2i(ix0, iy0, 61)
                    val n10 = InkPaintMath.hash2i(ix1, iy0, 61)
                    val n01 = InkPaintMath.hash2i(ix0, iy1, 61)
                    val n11 = InkPaintMath.hash2i(ix1, iy1, 61)
                    val g = (n00 + (n10 - n00) * tx) * (1f - ty) + (n01 + (n11 - n01) * tx) * ty
                    var mul = 0.91f + 0.12f * g
                    if (hasXuan) {
                        val xp = xuanPx[xr + ((x * 2) % xuanW)]
                        val luma = (((xp ushr 16) and 0xFF) + ((xp ushr 8) and 0xFF) + (xp and 0xFF)) * (1f / 765f)
                        mul += (luma - 0.92f) * 0.28f
                    }
                    val vi = (mul.coerceIn(0.78f, 1f) * 255f + 0.5f).toInt()
                    pixels[rowOff + x] = Color.rgb(vi, vi, (vi - 2).coerceAtLeast(0))
                }
            }
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }
    }
}
