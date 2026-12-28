package dev.inkweaver.app.paint

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.Rect
import com.pico.spatial.core.ecs.resource.MaterialTextureSampler
import com.pico.spatial.core.ecs.resource.SamplerMagFilter
import com.pico.spatial.core.ecs.resource.SamplerMinFilter
import com.pico.spatial.core.ecs.resource.SamplerWrapMode
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import dev.inkweaver.app.R
import dev.inkweaver.app.content.smoothstep
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Generates textures matching the painted world kit contract (`docs/paint-design.md`):
 * - `GRAIN`: neutral paper grain close to white (`REPEAT`).
 * - `NEEDLES`, `WILLOW`, `MIST`: pure white shapes with alpha (`CLAMP_TO_EDGE`).
 * - `SKIN`: full-colour tileable pattern carrying the `1.12` lit gain (`REPEAT`).
 * - Sky & Ground bitmaps for all 6 moods (`MoodPalette`), `SkyLight`, and 5 grounds.
 */
object WorldTextures {
    private const val LIT_GAIN = 1.12f

    /** Cool pale silver-white moonlight (IW-80). */
    private val MOON = floatArrayOf(0.90f, 0.94f, 0.99f)

    class SharedBitmaps(
        val grain: Bitmap,
        val needles: Bitmap,
        val willow: Bitmap,
        val mist: Bitmap,
        val wetRing: Bitmap,
        val heartGlow: Bitmap,
        val xuanPixels: IntArray,
        val xuanW: Int,
        val xuanH: Int,
    )

    /** Atomic pair of already-uploaded color+ink textures waiting to be attached to a surface. */
    class UploadedTexPair(
        private val colorRef: java.util.concurrent.atomic.AtomicReference<TextureResource?>,
        private val inkRef: java.util.concurrent.atomic.AtomicReference<TextureResource?>,
    ) {
        constructor(color: TextureResource, ink: TextureResource) : this(
            java.util.concurrent.atomic.AtomicReference(color),
            java.util.concurrent.atomic.AtomicReference(ink),
        )

        fun takeColor(): TextureResource? = colorRef.getAndSet(null)
        fun takeInk(): TextureResource? = inkRef.getAndSet(null)
        fun close() {
            colorRef.getAndSet(null)?.close()
            inkRef.getAndSet(null)?.close()
        }
    }

    class SkyBitmaps(val color: Bitmap, val ink: Bitmap)
    class GroundBitmaps(val color: Bitmap, val ink: Bitmap) {
        fun recycle() {
            for (b in listOf(color, ink)) if (!b.isRecycled) b.recycle()
        }
    }
    class RippleBitmaps(val color: Bitmap, val ink: Bitmap)

    fun decodeXuan(context: Context): Triple<IntArray, Int, Int> {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.ink_material_xuan, opts)
            ?: return Triple(IntArray(0), 0, 0)
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        return Triple(px, w, h)
    }

    fun prepareSharedBitmaps(context: Context): SharedBitmaps {
        val (xuanPx, xuanW, xuanH) = decodeXuan(context)
        return SharedBitmaps(
            grain = buildNeutralGrain(512, 512, xuanPx, xuanW, xuanH),
            needles = buildNeedleFanAlpha(256, 256),
            willow = buildWillowStrandsAlpha(256, 256),
            mist = straight(buildMistWispAlpha(256, 256)),
            wetRing = buildWetRingAlpha(128, 128),
            heartGlow = buildHeartGlowAlpha(128, 128),
            xuanPixels = xuanPx,
            xuanW = xuanW,
            xuanH = xuanH,
        )
    }

    /**
     * Uploads and recycles [bitmap]. The SDK would close the texture as soon as no material shows it, but pictures wait for their
     * turn. So it is global, and whoever asked for it closes it.
     */
    fun uploadBitmap(
        bitmap: Bitmap,
        name: String,
        premultiplied: Boolean = true,
    ): TextureResource {
        if (!premultiplied && bitmap.config == Bitmap.Config.ARGB_8888 && bitmap.hasAlpha()) {
            bitmap.isPremultiplied = false
        }
        val opt = TextureCreateOption().apply {
            this.name = name
            textureEncoding = TextureEncoding.SRGB
            mipmapMode = TextureMipmapMode.GENERATE_ALL
        }
        val tex = TextureResource.create(bitmap, opt)
        bitmap.recycle()
        try {
            tex.toGlobal()
        } catch (t: Throwable) {
            tex.close()
            throw t
        }
        return tex
    }

    fun makeRepeatSampler(): MaterialTextureSampler = MaterialTextureSampler().apply {
        sWrapMode = SamplerWrapMode.REPEAT
        tWrapMode = SamplerWrapMode.REPEAT
        minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
        magFilter = SamplerMagFilter.LINEAR
    }

    fun makeRepeatUClampVSampler(): MaterialTextureSampler = MaterialTextureSampler().apply {
        sWrapMode = SamplerWrapMode.REPEAT
        tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
        minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
        magFilter = SamplerMagFilter.LINEAR
    }

    fun makeClampSampler(): MaterialTextureSampler = MaterialTextureSampler().apply {
        sWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
        tWrapMode = SamplerWrapMode.CLAMP_TO_EDGE
        minFilter = SamplerMinFilter.LINEAR_MIPMAP_LINEAR
        magFilter = SamplerMagFilter.LINEAR
    }

    /** Neutral paper grain, average close to white (`~0.975`), so vertex colours stay faithful. */
    private fun buildNeutralGrain(w: Int, h: Int, xuanPx: IntArray, xuanW: Int, xuanH: Int): Bitmap {
        val px = IntArray(w * h)
        val hasXuan = xuanPx.isNotEmpty() && xuanW > 0 && xuanH > 0
        for (y in 0 until h) {
            val rowOff = y * w
            val xr = if (hasXuan) (y % xuanH) * xuanW else 0
            for (x in 0 until w) {
                val n = periodicNoise(x.toFloat() / w, y.toFloat() / h, 14f, 7)
                val xLum = if (hasXuan) {
                    val c = xuanPx[xr + (x % xuanW)]
                    (Color.red(c) * 0.299f + Color.green(c) * 0.587f + Color.blue(c) * 0.114f) / 255f
                } else {
                    0.96f
                }
                val v = (0.94f + 0.045f * n + (xLum - 0.90f) * 0.22f).coerceIn(0.90f, 1.0f)
                val vi = (v * 255f + 0.5f).toInt()
                px[rowOff + x] = (0xFF shl 24) or (vi shl 16) or (vi shl 8) or vi
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Pure white pine-needle fan shape with alpha (`v = 0` base, `v = 1` tips). */
    private fun buildNeedleFanAlpha(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            // Bitmap row 0 is top (v = 1); row h-1 is bottom (v = 0).
            val v = 1f - y.toFloat() / (h - 1)
            val py = v * 2f - 1f
            val rowOff = y * w
            for (x in 0 until w) {
                val u = x.toFloat() / (w - 1)
                val pxf = u * 2f - 1f
                val a = kotlin.math.atan2(pxf, py + 0.75f)
                val r = hypot(pxf, py + 0.75f)
                val rayNoise = n2(a * 22f, 1f, 2) * 0.45f
                val al = smoothstep(1.55f, 0.88f, r + rayNoise) *
                    smoothstep(1.38f, 1.04f, abs(a)) *
                    smoothstep(0.24f, 0.72f, abs(sin(a * 30f + n2(u * 9f, v * 9f, 1) * 3f))) *
                    smoothstep(0.0f, 0.24f, r)
                val ai = (al.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                // Keep RGB pure white everywhere (even alpha == 0) to prevent dark mipmap fringes.
                px[rowOff + x] = (ai shl 24) or 0x00FFFFFF
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).apply {
            isPremultiplied = false
        }
    }

    /** Pure white hanging willow strands with alpha (ported from `web-reference.html` `leafMat(1)`). */
    private fun buildWillowStrandsAlpha(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val v = 1f - y.toFloat() / (h - 1)
            val py = v * 2f - 1f
            val rowOff = y * w
            for (x in 0 until w) {
                val u = x.toFloat() / (w - 1)
                val pxf = u * 2f - 1f
                val colId = floor(pxf * 7f)
                val f = (pxf * 7f + n2(pxf * 9f, 2f, 1)).let { it - floor(it) }
                val strand = smoothstep(0.24f, 0.05f, abs(f - 0.5f + sin(py * 4f + colId) * 0.14f))
                val breaks = 0.55f + 0.45f * n2(py * 24f, colId, 2)
                val sideMask = smoothstep(1.0f, 0.48f, abs(pxf))
                val tipMask = smoothstep(-1.0f, -0.35f + n2(colId, 1f, 3) * 0.35f, py)
                val topMask = smoothstep(1.0f, 0.72f, py)
                val al = strand * breaks * sideMask * tipMask * topMask
                val ai = (al.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                // Keep RGB pure white everywhere (even alpha == 0) to prevent dark mipmap fringes.
                px[rowOff + x] = (ai shl 24) or 0x00FFFFFF
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).apply {
            isPremultiplied = false
        }
    }

    /** Pure white soft mist wisp with alpha. */
    private fun buildMistWispAlpha(w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val v = 1f - y.toFloat() / (h - 1)
            val py = v * 2f - 1f
            val rowOff = y * w
            for (x in 0 until w) {
                val u = x.toFloat() / (w - 1)
                val pxf = u * 2f - 1f
                val d = fb2(pxf * 1.8f + 4f, py * 3.0f + 5f, 3, 5)
                val radial = smoothstep(1.0f, 0.18f, hypot(pxf, py * 1.15f))
                val al = radial * smoothstep(0.30f, 0.64f, d) * 0.85f
                val ai = (al.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                // Keep RGB pure white everywhere (even alpha == 0) to prevent grey cloud halos.
                px[rowOff + x] = (ai shl 24) or 0x00FFFFFF
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).apply {
            isPremultiplied = false
        }
    }

    /** Soft radial wet-edge watercolor ring texture used by the IW-82 pigment wave (unit radius = 1). */
    fun buildWetRingAlpha(w: Int = 128, h: Int = 128): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val ny = (y.toFloat() / (h - 1)) * 2f - 1f
            val rowOff = y * w
            for (x in 0 until w) {
                val nx = (x.toFloat() / (w - 1)) * 2f - 1f
                val r = hypot(nx, ny)
                val ang = kotlin.math.atan2(ny, nx)
                val wobble = 0.03f * sin(ang * 5f + 0.4f) + 0.02f * cos(ang * 9f - 1.1f)
                val d = abs(r + wobble - 0.80f)
                val core = smoothstep(0.18f, 0.02f, d)
                val trail = smoothstep(0.56f, 0.78f, r + wobble) * smoothstep(0.95f, 0.79f, r + wobble) * 0.42f
                val al = (core * 0.72f + trail).coerceIn(0f, 1f)
                val ai = (al * 255f + 0.5f).toInt()
                // Soft warm celadon-gold wet-edge pigment halo in straight alpha.
                px[rowOff + x] = (ai shl 24) or 0x00E4F1EC
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }

    /** Soft luminous ivory-gold radial glow dot for the first colour spark at the subject's heart/eye (IW-82). */
    fun buildHeartGlowAlpha(w: Int = 128, h: Int = 128): Bitmap {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val ny = (y.toFloat() / (h - 1)) * 2f - 1f
            val rowOff = y * w
            for (x in 0 until w) {
                val nx = (x.toFloat() / (w - 1)) * 2f - 1f
                val r = hypot(nx, ny)
                val al = (exp(-r * r * 5.2f).toFloat() * smoothstep(1f, 0.2f, r)).coerceIn(0f, 1f)
                val ai = (al * 255f + 0.5f).toInt()
                px[rowOff + x] = (ai shl 24) or 0x00FFF1CF
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).apply { isPremultiplied = false }
    }

    /** Flips ARGB rows vertically so top-down pixel arrays match bottom-up `TextureResource` UVs (IW-80). */
    internal fun flipRows(pixels: IntArray, width: Int, height: Int): IntArray {
        val out = IntArray(pixels.size)
        for (y in 0 until height) {
            System.arraycopy(pixels, (height - 1 - y) * width, out, y * width, width)
        }
        return out
    }

    /** Wraps a baked [SkinPicture] atlas into a bottom-up Android [Bitmap] for GPU upload (IW-65 / IW-80). */
    fun bitmapFromPicture(pic: SkinPicture): Bitmap =
        Bitmap.createBitmap(flipRows(pic.pixels, pic.width, pic.height), pic.width, pic.height, Bitmap.Config.ARGB_8888)

    /**
     * White with the alpha of [wisp] in straight alpha. A bitmap made from colours holds them premultiplied, and
     * calling it straight afterwards turns its thin edges grey: once the dark smudges on the horizon (IW-53).
     */
    private fun straight(wisp: Bitmap): Bitmap {
        val px = IntArray(wisp.width * wisp.height)
        // getPixels always answers in straight alpha.
        wisp.isPremultiplied = true
        wisp.getPixels(px, 0, wisp.width, 0, 0, wisp.width, wisp.height)
        val out = Bitmap.createBitmap(wisp.width, wisp.height, Bitmap.Config.ARGB_8888)
        out.isPremultiplied = false
        out.setPixels(IntArray(px.size) { px[it] or 0x00FFFFFF }, 0, wisp.width, 0, 0, wisp.width, wisp.height)
        wisp.recycle()
        return out
    }

    /**
     * Full-colour tileable `SKIN` texture carrying the `1.12` lit gain expected by `Painter`
     * when vertex colours are `Pigment.Light` (divided by `1.12`).
     */
    fun buildSkinBitmap(skin: Skin, w: Int = 512, h: Int = 512): Bitmap {
        val px = IntArray(w * h)
        val br = (((skin.tint shr 16) and 0xFF) / 255f * LIT_GAIN).coerceIn(0f, 1f)
        val bg = (((skin.tint shr 8) and 0xFF) / 255f * LIT_GAIN).coerceIn(0f, 1f)
        val bb = ((skin.tint and 0xFF) / 255f * LIT_GAIN).coerceIn(0f, 1f)
        val ar = (((skin.accent shr 16) and 0xFF) / 255f * LIT_GAIN).coerceIn(0f, 1f)
        val ag = (((skin.accent shr 8) and 0xFF) / 255f * LIT_GAIN).coerceIn(0f, 1f)
        val ab = ((skin.accent and 0xFF) / 255f * LIT_GAIN).coerceIn(0f, 1f)

        for (y in 0 until h) {
            val v = y.toFloat() / h
            val rowOff = y * w
            for (x in 0 until w) {
                val u = x.toFloat() / w
                val pat = skinPattern(skin.pattern, u, v)
                val grain = 0.94f + 0.09f * periodicNoise(u, v, 18f, 13)
                val r = ((br + (ar - br) * pat) * grain).coerceIn(0f, 1f)
                val g = ((bg + (ag - bg) * pat) * grain).coerceIn(0f, 1f)
                val b = ((bb + (ab - bb) * pat) * grain).coerceIn(0f, 1f)
                px[rowOff + x] = packArgb(r, g, b, 1f)
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * The skin painted onto the vertices themselves, for a subject that has no skin picture of its own (IW-44): one
     * sRGB r, g, b per vertex, repeating every metre of the two axes across its normal, as the picture does.
     */
    fun skinColors(skin: Skin, positions: FloatArray, normals: FloatArray): FloatArray {
        val out = FloatArray(positions.size)
        val tint = Painter.rgb(skin.tint)
        val accent = Painter.rgb(skin.accent)
        for (o in positions.indices step 3) {
            val x = abs(normals[o]); val y = abs(normals[o + 1]); val z = abs(normals[o + 2])
            val u = positions[o + if (x >= y && x >= z) 2 else 0]
            val v = positions[o + if (y > x && y >= z) 2 else 1]
            val pat = skinPattern(skin.pattern, u - floor(u), v - floor(v))
            for (k in 0..2) out[o + k] = tint[k] + (accent[k] - tint[k]) * pat
        }
        return out
    }

    private fun skinPattern(pattern: SkinPattern, u: Float, v: Float): Float = when (pattern) {
        SkinPattern.NONE -> 0f
        SkinPattern.LEIWEN -> {
            val gu = abs(((u * 6f) % 1f) - 0.5f)
            val gv = abs(((v * 6f) % 1f) - 0.5f)
            val m = maxOf(gu, gv)
            val outer = smoothstep(0.35f, 0.39f, m) * (1f - smoothstep(0.42f, 0.46f, m))
            val inner = smoothstep(0.16f, 0.20f, m) * (1f - smoothstep(0.23f, 0.27f, m))
            (outer + inner).coerceIn(0f, 1f) * 0.85f
        }
        SkinPattern.SCALES -> {
            val row = floor(v * 5f).toInt()
            val su = ((u * 4f + (row and 1) * 0.5f) % 1f) - 0.5f
            val sv = ((v * 5f) % 1f) - 0.18f
            val d = hypot(su * 1.15f, sv)
            smoothstep(0.45f, 0.52f, d) * (1f - smoothstep(0.55f, 0.64f, d))
        }
        SkinPattern.CLOUDS -> {
            val n = fb2(u * 4f + 2f, v * 4f + 5f, 3, 29)
            val sw = fb2(u * 8f - n * 1.2f, v * 8f + 1f, 2, 13)
            smoothstep(0.50f, 0.68f, n * 0.65f + sw * 0.35f) * 0.85f
        }
        SkinPattern.STRIPES -> {
            val wave = sin((u * 6f + v * 2.5f + n2(u * 4f, v * 4f, 19) * 0.35f) * PI.toFloat() * 2f)
            smoothstep(0.30f, 0.68f, wave * 0.5f + 0.5f) * 0.88f
        }
        SkinPattern.FEATHERS -> {
            val row = floor(v * 6f).toInt()
            val su = ((u * 5f + (row and 1) * 0.5f) % 1f) - 0.5f
            val sv = ((v * 6f) % 1f) - 0.28f
            val d = hypot(su * 1.55f, sv * 0.85f)
            smoothstep(0.38f, 0.46f, d) * (1f - smoothstep(0.49f, 0.58f, d))
        }
        SkinPattern.PLANKS -> {
            val plank = (v * 8f) % 1f
            val seam = smoothstep(0.0f, 0.055f, plank) * smoothstep(0.0f, 0.055f, 1f - plank)
            val woodGrain = smoothstep(0.45f, 0.78f, fb2(u * 12f, v * 48f, 2, 37)) * 0.22f
            ((1f - seam) * 0.78f + woodGrain).coerceIn(0f, 1f)
        }
    }

    /** Rotate the upper hemisphere in texture space and extend its horizon into the lower half. */
    internal fun decodeSky(resources: Resources, key: SkyKey): Bitmap? {
        val panorama = key.panorama ?: return null
        val id = when (panorama) {
            SkyPanorama.DAWN -> R.drawable.sky_dawn
            SkyPanorama.NOON -> R.drawable.sky_noon
            SkyPanorama.DUSK -> R.drawable.sky_dusk
            SkyPanorama.NIGHT -> R.drawable.sky_night
        }
        val source = BitmapFactory.decodeResource(resources, id) ?: return null
        try {
            val w = source.width
            val h = source.height
            val color = Bitmap.createBitmap(w, 2 * h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(color)
            val shift = Math.floorMod(kotlin.math.round(panorama.offsetU(key.toward.toFloatArray()) * w).toInt(), w)
            fun strip(left: Int, right: Int, dest: Int) {
                if (left == right) return
                canvas.drawBitmap(source, Rect(left, 0, right, h), Rect(dest, 0, dest + right - left, h), null)
                canvas.drawBitmap(source, Rect(left, h - 1, right, h), Rect(dest, h, dest + right - left, 2 * h), null)
            }
            strip(0, w - shift, shift)
            strip(w - shift, w, 0)
            drawSea(resources, key, color)
            return color
        } finally {
            source.recycle()
        }
    }

    /** Paints the sea of cloud over the lower half of [sky], turned as far as the sky above it. */
    internal fun drawSea(resources: Resources, key: SkyKey, sky: Bitmap) {
        val sea = key.sea ?: return
        val id = when (sea) {
            CloudSea.DAWN -> R.drawable.sea_dawn
            CloudSea.NOON -> R.drawable.sea_noon
            CloudSea.DUSK -> R.drawable.sea_dusk
            CloudSea.NIGHT -> R.drawable.sea_night
            CloudSea.STORM -> R.drawable.sea_storm
        }
        val source = BitmapFactory.decodeResource(resources, id) ?: return
        try {
            val w = sky.width
            val half = sky.height / 2
            val canvas = Canvas(sky)
            val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
            val shift = Math.floorMod(kotlin.math.round(sea.sky.offsetU(key.toward.toFloatArray()) * w).toInt(), w)
            for (left in intArrayOf(shift - w, shift)) {
                canvas.drawBitmap(source, null, Rect(left, half, left + w, sky.height), smooth)
            }
        } finally {
            source.recycle()
        }
    }

    /** Sky dome equirectangular bitmaps ported from `MOODC`/`MOOD` and `MoodPalette`. */
    fun buildSkyBitmaps(
        mood: Mood,
        light: SkyLight,
        palette: MoodPalette,
        xuanPx: IntArray,
        xuanW: Int,
        xuanH: Int,
        w: Int = 1024,
        h: Int = 512,
        sunDir: FloatArray = SkyCelestial.sunDirFor(mood),
        paintedColor: Bitmap? = null,
    ): SkyBitmaps {
        val pxC = if (paintedColor == null) IntArray(w * h) else null
        val pxM = IntArray(w * h)
        val isStorm = mood == Mood.STORM
        val isNight = mood == Mood.NIGHT

        val cPap = rgb(palette.paper)
        val cTop = rgb(palette.top)
        val moon = light == SkyLight.MOON
        val cSun = if (moon) MOON else rgb(palette.sun)
        val cGold = if (moon) MOON else floatArrayOf(1.00f, 0.93f, 0.74f)
        val cIvory = floatArrayOf(
            (cPap[0] * 0.35f + 0.65f).coerceAtMost(1f),
            (cPap[1] * 0.35f + 0.635f).coerceAtMost(1f),
            (cPap[2] * 0.35f + 0.60f).coerceAtMost(1f),
        )
        val mPapRaw = rgb(palette.inkPaper)
        val mPapL = (mPapRaw[0] * 0.30f + mPapRaw[1] * 0.59f + mPapRaw[2] * 0.11f).coerceIn(0.45f, 0.96f)
        // Neutral monochrome Xuan paper until colour blooms — zero peach/pink cast (IW-71 Step 2).
        val mPap = floatArrayOf(mPapL, mPapL, mPapL)
        val mTopRaw = rgb(inkTopColor(mood))
        val mTopL = (mTopRaw[0] * 0.30f + mTopRaw[1] * 0.59f + mTopRaw[2] * 0.11f).coerceIn(0.10f, 0.45f)
        val mTop = floatArrayOf(mTopL, mTopL, mTopL)
        val mSunRaw = if (moon) MOON else rgb(inkSunColor(mood))
        val mSunL = (mSunRaw[0] * 0.30f + mSunRaw[1] * 0.59f + mSunRaw[2] * 0.11f).coerceIn(0.55f, 0.98f)
        val mSun = floatArrayOf(mSunL, mSunL, mSunL)
        // A painted moon is bare silk with only a faint silver halo. The sun glows warmly instead.
        val cHalo = if (moon) floatArrayOf(0.74f, 0.82f, 0.94f) else FloatArray(3) { cSun[it] * 0.42f + cGold[it] * 0.58f }
        val mHalo = if (moon) FloatArray(3) { mTop[it] * 0.86f } else mSun
        val hasXuan = xuanPx.isNotEmpty() && xuanW > 0 && xuanH > 0
        val showLight = light != SkyLight.NONE

        val cosT = FloatArray(w) { x -> cos(x.toFloat() / w * PI.toFloat() * 2f) }
        val sinT = FloatArray(w) { x -> sin(x.toFloat() / w * PI.toFloat() * 2f) }

        for (y in 0 until h) {
            val tv = 1f - y.toFloat() / (h - 1)
            val phi = (1f - tv) * PI.toFloat()
            val dy = cos(phi)
            val sp = sin(phi)
            // Keep generous bare Xuan paper near the horizon; mineral wash settles higher in the sky (IW-64 Step 6).
            val gC = smoothstep(0.10f, 0.90f, dy) * 0.78f
            val gM = smoothstep(0.10f, 0.88f, dy) * 0.84f
            // One serene horizontal band of silk cloud, or lower brooding banks in storm (IW-78 3c).
            val bandCenter = if (isStorm) 0.34f else if (mood == Mood.DUSK) 0.18f else if (mood == Mood.DAWN) 0.22f else 0.24f
            val bankWidth = if (isStorm) 2.5f else 4.8f
            val bankElevC = exp(-((dy - bandCenter) * bankWidth) * ((dy - bandCenter) * bankWidth)).toFloat()
            val cloudElevM = smoothstep(0.02f, 0.30f, dy) * (1f - smoothstep(0.45f, 0.80f, dy)) * (if (isStorm) 0.78f else 0.48f)
            val rowOff = y * w
            val xuanRow = if (hasXuan) ((y * 2) % xuanH) * xuanW else 0

            for (x in 0 until w) {
                val dx = sp * cosT[x]
                val dz = sp * sinT[x]
                val sunDot = (dx * sunDir[0] + dy * sunDir[1] + dz * sunDir[2]).coerceIn(-1f, 1f)
                // Broad running silk wash bank concentrated away from the sun so the glowing side stays pure and open.
                val bankAz = if (isStorm) 0.65f + 0.35f * smoothstep(0.6f, -0.4f, sunDot) else smoothstep(0.55f, -0.35f, sunDot)
                val warp = fb2(dx * 1.4f + dz * 1.1f + 4.2f, dy * 3.8f + 2.1f, 3, 17)
                val ribbon = fb2(dx * 2.1f - dz * 1.2f + warp * 0.45f + 10f, dy * 6.5f + warp * 0.3f, 2, 29)
                val cmC = smoothstep(if (isStorm) 0.26f else 0.42f, 0.72f, ribbon) * bankElevC * (0.28f + 0.72f * bankAz) * (if (isStorm) 0.86f else 0.58f)
                val cmM = smoothstep(0.48f, 0.78f, ribbon) * cloudElevM * (0.35f + 0.65f * bankAz)

                // Bare paper near the horizon warmed subtly by silk sheen.
                var cr = (cPap[0] * (if (isNight) 0.88f else 1.03f)).coerceAtMost(1f)
                var cg = (cPap[1] * (if (isNight) 0.92f else 1.03f)).coerceAtMost(1f)
                var cb = (cPap[2] * (if (isNight) 1.00f else 1.03f)).coerceAtMost(1f)
                // Running vertical wash breaks slightly with broad noise so edges breathe like water on Xuan paper.
                val washBreak = (warp - 0.5f) * 0.14f
                val wc = (gC + washBreak * gC).coerceIn(0f, 1f)
                cr += (cTop[0] - cr) * wc; cg += (cTop[1] - cg) * wc; cb += (cTop[2] - cb) * wc
                // Two depths of brush-stroke clouds with sunlit warm rims facing sunDir (IW-87).
                val highWarp = fb2(dx * 2.8f - dz * 1.9f + 2.4f, dy * 7.2f + 1.1f, 2, 41)
                val highBand = exp(-((dy - 0.44f) * 5.2f) * ((dy - 0.44f) * 5.2f)).toFloat()
                val highCloud = smoothstep(0.50f, 0.78f, highWarp) * highBand * (if (isStorm) 0.48f else 0.34f)
                val bankR = if (isStorm) 0.22f else cIvory[0]
                val bankG = if (isStorm) 0.26f else cIvory[1]
                val bankB = if (isStorm) 0.31f else cIvory[2]
                val rimGlow = smoothstep(-0.05f, 0.65f, sunDot) * (if (isStorm) 0.14f else if (isNight) 0.24f else 0.36f)
                val rimR = if (isNight) 0.88f else cGold[0]
                val rimG = if (isNight) 0.92f else cGold[1]
                val rimB = if (isNight) 0.98f else cGold[2]
                val litBankR = bankR + (rimR - bankR) * rimGlow
                val litBankG = bankG + (rimG - bankG) * rimGlow
                val litBankB = bankB + (rimB - bankB) * rimGlow
                cr += (litBankR - cr) * cmC; cg += (litBankG - cg) * cmC; cb += (litBankB - cb) * cmC
                cr += (litBankR - cr) * highCloud; cg += (litBankG - cg) * highCloud; cb += (litBankB - cb) * highCloud

                // Delicate twinkling stars across the upper night sky away from the moon halo (IW-87).
                if (isNight && dy > 0.10f) {
                    val starGrid = hash2(x / 3, y / 3, 97)
                    val localX = (x % 3) - 1; val localY = (y % 3) - 1
                    if (starGrid > 0.9965f && localX == 0 && localY == 0 && sunDot < 0.96f) {
                        val twinkle = (0.55f + 0.45f * hash2(x, y, 131)) * smoothstep(0.10f, 0.30f, dy)
                        cr += (0.94f - cr) * twinkle
                        cg += (0.96f - cg) * twinkle
                        cb += (1.00f - cb) * twinkle
                    }
                }

                var mr = (mPap[0] * 1.03f).coerceAtMost(1f)
                var mg = (mPap[1] * 1.03f).coerceAtMost(1f)
                var mb = (mPap[2] * 1.03f).coerceAtMost(1f)
                val wm = (gM + washBreak * gM).coerceIn(0f, 1f)
                mr += (mTop[0] - mr) * wm; mg += (mTop[1] - mg) * wm; mb += (mTop[2] - mb) * wm
                mr += (mPap[0] * 0.98f - mr) * cmM
                mg += (mPap[1] * 0.98f - mg) * cmM
                mb += (mPap[2] * 0.98f - mb) * cmM

                if (showLight) {
                    if (sunDot > 0.05f) {
                        val r = acos(sunDot)
                        // Wide warm golden atmospheric wash + luminous inner corona around the sun (IW-64 Step 6).
                        val horizonLift = (1f - smoothstep(0.0f, 0.78f, dy)) * 0.45f + 0.55f
                        val wide = if (moon) exp(-r * 6.0f).toFloat() * 0.16f else exp(-r * 2.0f).toFloat() * 0.54f * horizonLift
                        cr += (cHalo[0] - cr) * wide; cg += (cHalo[1] - cg) * wide; cb += (cHalo[2] - cb) * wide
                        if (!moon) {
                            val corona = exp(-r * 5.2f).toFloat() * 0.48f
                            cr += (cGold[0] - cr) * corona
                            cg += (cGold[1] - cg) * corona
                            cb += (cGold[2] - cb) * corona
                        }
                        mr += (mHalo[0] - mr) * (wide * 0.55f)
                        mg += (mHalo[1] - mg) * (wide * 0.55f)
                        mb += (mHalo[2] - mb) * (wide * 0.55f)
                    } else if (!moon) {
                        val cool = smoothstep(0.05f, -0.80f, sunDot) * 0.14f
                        cr *= 1f - cool * 0.65f
                        cg *= 1f - cool * 0.14f
                        cb = (cb + cool * 0.09f).coerceAtMost(1f)
                    }
                }

                // Fine woven silk grain + Xuan fiber
                val xuan = if (hasXuan) {
                    val xc = xuanPx[xuanRow + ((x * 2) % xuanW)]
                    ((Color.red(xc) + Color.green(xc) + Color.blue(xc)) / (3f * 255f) - 0.92f) * 0.24f
                } else 0f
                val weave = 0.965f + 0.055f * periodicNoise(x.toFloat() / w, y.toFloat() / h, 44f, 5) + xuan
                if (pxC != null) pxC[rowOff + x] = packArgb(cr * weave, cg * weave, cb * weave, 1f)
                pxM[rowOff + x] = packArgb(mr * weave, mg * weave, mb * weave, 1f)
            }
        }
        return SkyBitmaps(
            color = paintedColor ?: Bitmap.createBitmap(checkNotNull(pxC), w, h, Bitmap.Config.ARGB_8888),
            ink = Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888),
        )
    }

    /** Ground disc bitmaps porting all 5 grounds (`WATER`, `GRASS`, `SAND`, `SNOW`, `CLOUD`). */
    fun buildGroundBitmaps(
        ground: Ground,
        palette: MoodPalette,
        patches: GroundLight? = null,
        w: Int = 1024,
        h: Int = 1024,
        light: FloatArray = Painter.LIGHT,
    ): GroundBitmaps {
        val pxC = IntArray(w * h)
        val pxM = IntArray(w * h)
        val maxR = WorldSkyGround.GROUND_RADIUS
        val pap = rgb(palette.paper)
        val mPap = rgb(palette.inkPaper)
        val ink = floatArrayOf(0.11f, 0.10f, 0.09f)
        val tintBuf = FloatArray(3)
        val meadow = if (ground == Ground.GRASS && patches != null) MeadowLight.forPalette(palette) else null

        fun dryGroundSample(
            lr0: Float, lg0: Float, lb0: Float,
            mt: Float,
            pf: Float,
            dx: Float, dz: Float,
        ): FloatArray {
            var lr = lr0; var lg = lg0; var lb = lb0
            var mr = mPap[0] * 0.97f + (ink[0] - mPap[0] * 0.97f) * mt
            var mg = mPap[1] * 0.97f + (ink[1] - mPap[1] * 0.97f) * mt
            var mb = mPap[2] * 0.97f + (ink[2] - mPap[2] * 0.97f) * mt
            if (patches != null) {
                patches.tint(dx, dz, tintBuf)
                lr *= tintBuf[0]; lg *= tintBuf[1]; lb *= tintBuf[2]
                val inkMul = patches.ink(dx, dz)
                mr *= inkMul; mg *= inkMul; mb *= inkMul
            }
            return floatArrayOf(
                lr + (pap[0] - lr) * pf, lg + (pap[1] - lg) * pf, lb + (pap[2] - lb) * pf,
                mr, mg, mb,
            )
        }

        // The sea of clouds is lit from one side. Its sample offset turns with the light.
        val level = hypot(light[0], light[2]).coerceAtLeast(1e-6f) * hypot(Painter.LIGHT[0], Painter.LIGHT[2])
        val turnCos = (light[0] * Painter.LIGHT[0] + light[2] * Painter.LIGHT[2]) / level
        val turnSin = (Painter.LIGHT[0] * light[2] - Painter.LIGHT[2] * light[0]) / level
        val litX = 1.2f * turnCos + 1.2f * turnSin
        val litZ = 1.2f * turnSin - 1.2f * turnCos

        for (y in 0 until h) {
            val tv = 1f - y.toFloat() / (h - 1)
            val dz = (0.5f - tv) * 2f * maxR
            val rowOff = y * w
            for (x in 0 until w) {
                val tu = x.toFloat() / (w - 1)
                val dx = (tu - 0.5f) * 2f * maxR
                val r = hypot(dx, dz)
                val edgeAlpha = 1f - smoothstep(maxR * 0.88f, maxR * 0.995f, r)
                if (edgeAlpha <= 0.002f) {
                    // Fill transparent border with paper/edge colour (never black) to avoid dark fringes.
                    pxC[rowOff + x] = packArgb(pap[0], pap[1], pap[2], 0f)
                    pxM[rowOff + x] = packArgb(mPap[0] * 0.97f, mPap[1] * 0.97f, mPap[2] * 0.97f, 0f)
                    continue
                }

                val b = fb2(dx * 0.22f, dz * 0.50f, 3, 11)
                val fadeDist = 1f - smoothstep(18f, 82f, r)

                val c6 = when (ground) {
                    Ground.WATER -> {
                        val ring = (0.5f + 0.5f * sin(r * 4.8f - 0.6f)).toDouble().pow(56.0).toFloat() * exp(-r * 0.22f).toFloat()
                        val brush = smoothstep(0.64f, 0.84f, fb2(dx * 0.26f + 3.1f, dz * 2.9f - 1.2f, 2, 53)) *
                            smoothstep(2.5f, 10f, r) * (1f - smoothstep(26f, 62f, r))
                        val line = smoothstep(0.60f, 0.78f, fb2(dx * 0.40f, dz * 3.0f, 2, 23)) * smoothstep(2f, 9f, r)
                        // Broken horizontal sun-reflection shimmer strokes stretching toward the sun or moon (IW-69 Point 5).
                        val invR = 1f / maxOf(r, 1f)
                        val sunAlign = (dx * light[0] + dz * light[2]) * invR
                        val sunCol = if (palette == MoodPalette.NIGHT || palette == MoodPalette.SEA_NIGHT) MOON else rgb(palette.sun)
                        val glintBand = smoothstep(0.76f, 0.99f, sunAlign) * smoothstep(3.5f, 11f, r) * (1f - smoothstep(45f, 88f, r))
                        val glintStroke = smoothstep(0.54f, 0.76f, fb2(dx * 0.42f + 1.7f, dz * 4.6f - 0.9f, 2, 71))
                        val glint = glintBand * glintStroke * 0.58f
                        val ton = (smoothstep(0.42f, 0.80f, b) * 0.30f + ring * 0.36f + line * 0.18f) * fadeDist
                        val pf = smoothstep(4f, 62f, r) * 0.86f
                        val br = 0.30f + (pap[0] - 0.30f) * pf + 0.18f * brush
                        val bg = 0.57f + (pap[1] - 0.57f) * pf + 0.17f * brush
                        val bb = 0.55f + (pap[2] - 0.55f) * pf + 0.14f * brush
                        val ct = (ton * 0.62f).coerceIn(0f, 0.78f)
                        val mt = (ton * 0.70f).coerceIn(0f, 0.82f)
                        val wr = br + (0.06f - br) * ct
                        val wg = bg + (0.28f - bg) * ct
                        val wb = bb + (0.36f - bb) * ct
                        floatArrayOf(
                            wr + ((sunCol[0] * 0.78f + 0.22f) - wr) * glint,
                            wg + ((sunCol[1] * 0.78f + 0.22f) - wg) * glint,
                            wb + ((sunCol[2] * 0.78f + 0.22f) - wb) * glint,
                            mPap[0] * 0.97f + (ink[0] - mPap[0] * 0.97f) * mt,
                            mPap[1] * 0.97f + (ink[1] - mPap[1] * 0.97f) * mt,
                            mPap[2] * 0.97f + (ink[2] - mPap[2] * 0.97f) * mt,
                        )
                    }
                    Ground.GRASS -> {
                        val blade = smoothstep(0.58f, 0.84f, n2(dx * 6.5f, dz * 1.9f, 2)) * 0.32f * (1f - smoothstep(4f, 26f, r))
                        val ton = (smoothstep(0.40f, 0.80f, b) * 0.28f + blade) * fadeDist
                        val ct = (ton * 0.72f).coerceIn(0f, 0.82f)
                        // Grown over to the hills, not a smooth sheet (IW-220).
                        val grown = Sward.tint(dx, dz)
                        val fade = smoothstep(15f, 95f, r) * 0.70f
                        val valleyHaze = if (meadow == null) 0f
                            else smoothstep(28f, 55f, r) * (1f - smoothstep(66f, 98f, r)) * 0.28f
                        if (meadow != null && patches != null) {
                            val exposure = patches.sun(dx, dz)
                            for (k in 0..2) grown[k] *= meadow.gain(k, exposure)
                        }
                        dryGroundSample(
                            (0.50f + (0.24f - 0.50f) * ct) * grown[0],
                            (0.62f + (0.42f - 0.62f) * ct) * grown[1],
                            (0.40f + (0.30f - 0.40f) * ct) * grown[2],
                            (ton * 0.68f).coerceIn(0f, 0.78f),
                            fade + (1f - fade) * valleyHaze,
                            dx, dz,
                        )
                    }
                    Ground.SAND -> {
                        val dune = smoothstep(0.32f, 0.68f, abs(sin(dz * 0.32f + b * 5.0f))) * 0.07f + b * 0.10f
                        val ton = dune * fadeDist
                        val ct = (ton * 0.55f).coerceIn(0f, 0.45f)
                        dryGroundSample(
                            0.94f + (0.85f - 0.94f) * ct,
                            0.79f + (0.66f - 0.79f) * ct,
                            0.53f + (0.44f - 0.53f) * ct,
                            (ton * 0.40f).coerceIn(0f, 0.45f),
                            smoothstep(20f, 95f, r) * 0.60f,
                            dx, dz,
                        )
                    }
                    Ground.SNOW -> {
                        val drift = fb2(dx * 0.08f + 3f, dz * 0.08f + 5f, 3, 19)
                        val ton = smoothstep(0.32f, 0.78f, drift) * 0.18f * fadeDist
                        val ct = (ton * 0.75f).coerceIn(0f, 0.52f)
                        dryGroundSample(
                            0.96f + (0.76f - 0.96f) * ct,
                            0.97f + (0.84f - 0.97f) * ct,
                            0.99f + (0.94f - 0.99f) * ct,
                            (ton * 0.55f).coerceIn(0f, 0.50f),
                            0.22f,
                            dx, dz,
                        )
                    }
                    Ground.CLOUD -> {
                        // Sea of clouds: distinct billowing sunlit banks, cool slate undersides, and open deep gaps (IW-80).
                        val puff = fb2(dx * 0.10f + 2f, dz * 0.10f + 4f, 4, 7)
                        val billow = fb2(dx * 0.24f + puff * 1.3f, dz * 0.24f - puff * 1.1f, 3, 23)
                        val puffLit = fb2((dx + litX) * 0.10f + 2f, (dz + litZ) * 0.10f + 4f, 3, 7)
                        val density = puff * 0.62f + billow * 0.38f
                        val bank = smoothstep(0.41f, 0.59f, density)
                        val rim = smoothstep(0.38f, 0.52f, density) * (1f - smoothstep(0.56f, 0.72f, density))
                        val slope = ((puffLit - puff) * 3.8f + 0.5f).coerceIn(0f, 1f)
                        val peak = smoothstep(0.42f, 0.76f, fb2(dx * 0.15f + 9f, dz * 0.15f - 3f, 2, 41))
                        // Cloud bank body: cool slate-blue shadowed edge rising into luminous warm-ivory sunlit crests.
                        val shade = (smoothstep(0.35f, 0.75f, billow) * 0.65f + slope * 0.35f).coerceIn(0f, 1f)
                        var br = 0.66f + (0.99f - 0.66f) * shade
                        var bg = 0.74f + (0.98f - 0.74f) * shade
                        var bb = 0.85f + (0.95f - 0.85f) * shade
                        // Bright crisp rim where cloud billow catches the sun along a gap edge.
                        br += (1.0f - br) * rim * slope * 0.55f
                        bg += (0.99f - bg) * rim * slope * 0.55f
                        bb += (0.96f - bb) * rim * slope * 0.55f
                        // Deep misty blue-slate peaks far below in the open gaps.
                        val vr = 0.25f + (0.44f - 0.25f) * peak
                        val vg = 0.37f + (0.55f - 0.37f) * peak
                        val vb = 0.51f + (0.66f - 0.51f) * peak
                        val gapBlend = (1f - bank) * smoothstep(2.5f, 7.5f, r)
                        var lr = br + (vr - br) * gapBlend * 0.90f
                        var lg = bg + (vg - bg) * gapBlend * 0.90f
                        var lb = bb + (vb - bb) * gapBlend * 0.90f
                        val distFade = smoothstep(38f, 118f, r) * 0.52f
                        lr += (pap[0] - lr) * distFade; lg += (pap[1] - lg) * distFade; lb += (pap[2] - lb) * distFade
                        val mt = ((1f - bank) * 0.56f + rim * 0.16f).coerceIn(0f, 0.74f)
                        floatArrayOf(
                            lr, lg, lb,
                            mPap[0] * 0.97f + (ink[0] - mPap[0] * 0.97f) * mt,
                            mPap[1] * 0.97f + (ink[1] - mPap[1] * 0.97f) * mt,
                            mPap[2] * 0.97f + (ink[2] - mPap[2] * 0.97f) * mt,
                        )
                    }
                }
                pxC[rowOff + x] = packArgb(c6[0], c6[1], c6[2], edgeAlpha)
                pxM[rowOff + x] = packArgb(c6[3], c6[4], c6[5], edgeAlpha)
            }
        }
        return GroundBitmaps(
            color = Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888).apply {
                isPremultiplied = false
            },
            ink = Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888).apply {
                isPremultiplied = false
            },
        )
    }

    /**
     * Dedicated near-sculpture water ripple overlay (`radius = 12 m`) with 3 thin, faint
     * concentric rings. RGB stays constant everywhere (only alpha varies) with unpremultiplied
     * storage so edges never bleed dark halos.
     */
    fun buildNearRippleBitmaps(w: Int = 512, h: Int = 512): RippleBitmaps {
        val pxC = IntArray(w * h)
        val pxM = IntArray(w * h)
        val maxR = WorldSkyGround.RIPPLE_RADIUS
        // Fixed ink-teal (colour) and sumi (ink) RGB across all pixels.
        val colRgb = packArgb(0.14f, 0.36f, 0.42f, 0f) and 0x00FFFFFF
        val inkRgb = packArgb(0.16f, 0.15f, 0.13f, 0f) and 0x00FFFFFF
        val ringRadii = floatArrayOf(2.4f, 4.3f, 6.6f)
        val ringWeights = floatArrayOf(0.30f, 0.22f, 0.15f)
        val ringWidths = floatArrayOf(0.18f, 0.22f, 0.26f)

        for (y in 0 until h) {
            val tv = 1f - y.toFloat() / (h - 1)
            val dz = (0.5f - tv) * 2f * maxR
            val rowOff = y * w
            for (x in 0 until w) {
                val tu = x.toFloat() / (w - 1)
                val dx = (tu - 0.5f) * 2f * maxR
                val r = hypot(dx, dz)
                val wobble = n2(dx * 0.45f, dz * 0.45f, 29) * 0.18f
                var alpha = 0f
                for (i in ringRadii.indices) {
                    val d = abs(r + wobble - ringRadii[i]) / ringWidths[i]
                    alpha = maxOf(alpha, exp(-d * d * 2.2f).toFloat() * ringWeights[i])
                }
                val fade = exp(-r * 0.18f).toFloat() * (1f - smoothstep(maxR * 0.72f, maxR * 0.96f, r))
                val ai = ((alpha * fade).coerceIn(0f, 0.34f) * 255f + 0.5f).toInt()
                pxC[rowOff + x] = (ai shl 24) or colRgb
                pxM[rowOff + x] = (ai shl 24) or inkRgb
            }
        }
        return RippleBitmaps(
            color = Bitmap.createBitmap(pxC, w, h, Bitmap.Config.ARGB_8888).apply {
                isPremultiplied = false
            },
            ink = Bitmap.createBitmap(pxM, w, h, Bitmap.Config.ARGB_8888).apply {
                isPremultiplied = false
            },
        )
    }

    private fun inkTopColor(mood: Mood): Int = when (mood) {
        Mood.DAWN -> 0xB9B2A4
        Mood.NOON -> 0xB8C4C2
        Mood.DUSK -> 0xB08A83
        Mood.NIGHT -> 0x27344D
        Mood.STORM -> 0x5F6469
        Mood.SNOW -> 0xC3CCD3
    }

    private fun inkSunColor(mood: Mood): Int = when (mood) {
        Mood.DAWN -> 0xB2331F
        Mood.NOON -> 0xD0953A
        Mood.DUSK -> 0xB5301C
        Mood.NIGHT -> 0xE8EEF6
        Mood.STORM -> 0x8D8D86
        Mood.SNOW -> 0xB9574A
    }

    private fun rgb(hex: Int): FloatArray = floatArrayOf(
        ((hex shr 16) and 0xFF) / 255f,
        ((hex shr 8) and 0xFF) / 255f,
        (hex and 0xFF) / 255f,
    )

    private fun packArgb(r: Float, g: Float, b: Float, a: Float): Int {
        val ai = (a.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val ri = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val gi = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        val bi = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
    }

    private fun hash2(ix: Int, iy: Int, seed: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + seed * 2147483647
        h = (h xor (h shr 13)) * 1274126177
        return ((h xor (h shr 16)) and 0x7FFFFFFF) / 2147483647f
    }

    private fun n2(x: Float, y: Float, seed: Int): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val a = hash2(ix, iy, seed)
        val b = hash2(ix + 1, iy, seed)
        val c = hash2(ix, iy + 1, seed)
        val d = hash2(ix + 1, iy + 1, seed)
        return a + (b - a) * ux + (c - a) * uy + (a - b - c + d) * ux * uy
    }

    private fun fb2(x: Float, y: Float, octaves: Int, seed: Int): Float {
        var v = 0f
        var a = 0.5f
        var f = 1f
        var norm = 0f
        for (i in 0 until octaves) {
            v += a * n2(x * f, y * f, seed + i * 17)
            norm += a
            a *= 0.5f
            f *= 2.03f
        }
        return if (norm > 0f) v / norm else 0f
    }

    private fun periodicNoise(u: Float, v: Float, freq: Float, seed: Int): Float {
        val x = u * freq
        val y = v * freq
        val pf = freq.toInt().coerceAtLeast(1)
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val x0 = ((ix % pf) + pf) % pf
        val x1 = (x0 + 1) % pf
        val y0 = ((iy % pf) + pf) % pf
        val y1 = (y0 + 1) % pf
        val a = hash2(x0, y0, seed)
        val b = hash2(x1, y0, seed)
        val c = hash2(x0, y1, seed)
        val d = hash2(x1, y1, seed)
        return a + (b - a) * ux + (c - a) * uy + (a - b - c + d) * ux * uy
    }
}
