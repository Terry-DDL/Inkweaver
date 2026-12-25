package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline software rasterizer matching PICO `UnlitMaterial` (`linear vertex color * sRGB->linear texture`,
 * `BACK` face culling when `!twoSided`) to inspect creatures from front and three-quarters (IW-65).
 * Writes PNGs when `IW65_PREVIEW_DIR` is set.
 */
class CreaturePreviewTest {

    data class TextureRgb(val w: Int, val h: Int, val linearRgb: FloatArray, val clamp: Boolean = false) {
        fun sample(uIn: Float, vIn: Float, out: FloatArray) {
            val u = if (clamp) uIn.coerceIn(0f, 1f) else (uIn - floor(uIn))
            val v = if (clamp) vIn.coerceIn(0f, 1f) else (vIn - floor(vIn))
            val fx = u * w - 0.5f
            val fy = v * h - 0.5f
            val x0i = floor(fx).toInt()
            val y0i = floor(fy).toInt()
            val tx = fx - x0i
            val ty = fy - y0i
            fun wrapX(x: Int) = if (clamp) x.coerceIn(0, w - 1) else ((x % w) + w) % w
            fun wrapY(y: Int) = if (clamp) y.coerceIn(0, h - 1) else ((y % h) + h) % h
            val x0 = wrapX(x0i); val x1 = wrapX(x0i + 1)
            val y0 = wrapY(y0i); val y1 = wrapY(y0i + 1)
            val i00 = (y0 * w + x0) * 3; val i10 = (y0 * w + x1) * 3
            val i01 = (y1 * w + x0) * 3; val i11 = (y1 * w + x1) * 3
            val w00 = (1f - tx) * (1f - ty); val w10 = tx * (1f - ty)
            val w01 = (1f - tx) * ty; val w11 = tx * ty
            for (k in 0..2) {
                out[k] = linearRgb[i00 + k] * w00 + linearRgb[i10 + k] * w10 +
                    linearRgb[i01 + k] * w01 + linearRgb[i11 + k] * w11
            }
        }
    }

    private fun srgbToLinear(c: Float): Float = WorldLight.srgbToLinear(c)
    private fun linearToSrgbByte(c: Float): Int = (WorldLight.linearToSrgb(c) * 255f + 0.5f).toInt().coerceIn(0, 255)

    internal fun skinPictureTexture(pic: SkinPicture): TextureRgb {
        val lin = FloatArray(pic.width * pic.height * 3)
        val px = pic.pixels
        for (i in px.indices) {
            val c = px[i]
            val o = i * 3
            lin[o] = srgbToLinear(((c shr 16) and 0xFF) / 255f)
            lin[o + 1] = srgbToLinear(((c shr 8) and 0xFF) / 255f)
            lin[o + 2] = srgbToLinear((c and 0xFF) / 255f)
        }
        return TextureRgb(pic.width, pic.height, lin, clamp = true)
    }

    internal fun legacySkinTexture(skin: Skin, w: Int = 256, h: Int = 256): TextureRgb {
        val lin = FloatArray(w * h * 3)
        val br = (((skin.tint shr 16) and 0xFF) / 255f * 1.12f).coerceIn(0f, 1f)
        val bg = (((skin.tint shr 8) and 0xFF) / 255f * 1.12f).coerceIn(0f, 1f)
        val bb = ((skin.tint and 0xFF) / 255f * 1.12f).coerceIn(0f, 1f)
        val ar = (((skin.accent shr 16) and 0xFF) / 255f * 1.12f).coerceIn(0f, 1f)
        val ag = (((skin.accent shr 8) and 0xFF) / 255f * 1.12f).coerceIn(0f, 1f)
        val ab = ((skin.accent and 0xFF) / 255f * 1.12f).coerceIn(0f, 1f)
        for (y in 0 until h) {
            val v = y.toFloat() / h
            for (x in 0 until w) {
                val u = x.toFloat() / w
                val pat = legacyPattern(skin.pattern, u, v)
                val r = (br + (ar - br) * pat).coerceIn(0f, 1f)
                val g = (bg + (ag - bg) * pat).coerceIn(0f, 1f)
                val b = (bb + (ab - bb) * pat).coerceIn(0f, 1f)
                val o = (y * w + x) * 3
                lin[o] = srgbToLinear(r); lin[o + 1] = srgbToLinear(g); lin[o + 2] = srgbToLinear(b)
            }
        }
        return TextureRgb(w, h, lin, clamp = false)
    }

    private fun ss(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun legacyPattern(pattern: SkinPattern, u: Float, v: Float): Float = when (pattern) {
        SkinPattern.NONE -> 0f
        SkinPattern.LEIWEN -> {
            val gu = abs(((u * 6f) % 1f) - 0.5f)
            val gv = abs(((v * 6f) % 1f) - 0.5f)
            val m = maxOf(gu, gv)
            val outer = ss(0.35f, 0.39f, m) * (1f - ss(0.42f, 0.46f, m))
            val inner = ss(0.16f, 0.20f, m) * (1f - ss(0.23f, 0.27f, m))
            (outer + inner).coerceIn(0f, 1f) * 0.85f
        }
        SkinPattern.SCALES -> {
            val row = floor(v * 5f).toInt()
            val su = ((u * 4f + (row and 1) * 0.5f) % 1f) - 0.5f
            val sv = ((v * 5f) % 1f) - 0.18f
            val d = hypot(su * 1.15f, sv)
            ss(0.45f, 0.52f, d) * (1f - ss(0.55f, 0.64f, d))
        }
        SkinPattern.CLOUDS -> {
            val n = Noise.cloud(u * 4f + 2f, v * 4f + 5f, 1.3f)
            val sw = Noise.cloud(u * 8f - n * 1.2f, v * 8f + 1f, 3.7f)
            ss(0.50f, 0.68f, n * 0.65f + sw * 0.35f) * 0.85f
        }
        SkinPattern.STRIPES -> {
            val wave = sin((u * 6f + v * 2.5f + Noise.value(u * 4f, v * 4f, 0.5f) * 0.35f) * PI.toFloat() * 2f)
            ss(0.30f, 0.68f, wave * 0.5f + 0.5f) * 0.88f
        }
        SkinPattern.FEATHERS -> {
            val row = floor(v * 6f).toInt()
            val su = ((u * 5f + (row and 1) * 0.5f) % 1f) - 0.5f
            val sv = ((v * 6f) % 1f) - 0.28f
            val d = hypot(su * 1.55f, sv * 0.85f)
            ss(0.38f, 0.46f, d) * (1f - ss(0.49f, 0.58f, d))
        }
        SkinPattern.PLANKS -> {
            val plank = (v * 8f) % 1f
            val seam = ss(0.0f, 0.055f, plank) * ss(0.0f, 0.055f, 1f - plank)
            ((1f - seam) * 0.78f).coerceIn(0f, 1f)
        }
    }

    internal fun renderView(
        batches: List<PaintedBatch>,
        skinTex: TextureRgb?,
        frontAngle: Float,
        yawOffsetDeg: Float,
        pitchDeg: Float,
        w: Int,
        h: Int,
        silhouette: Boolean = false,
        /** A person's eye and what it looks at, in place of the view that frames the whole form. */
        eye: FloatArray? = null,
        target: FloatArray? = null,
        zoom: Float = 1.25f,
    ): ByteArray {
        val rgb = ByteArray(w * h * 3)
        // Warm Xuan paper background
        for (i in 0 until w * h) {
            rgb[i * 3] = 236.toByte(); rgb[i * 3 + 1] = 229.toByte(); rgb[i * 3 + 2] = 212.toByte()
        }
        val zbuf = FloatArray(w * h) { Float.POSITIVE_INFINITY }

        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (b in batches) {
            val p = b.positions
            for (i in p.indices step 3) {
                minX = min(minX, p[i]); maxX = max(maxX, p[i])
                minY = min(minY, p[i + 1]); maxY = max(maxY, p[i + 1])
                minZ = min(minZ, p[i + 2]); maxZ = max(maxZ, p[i + 2])
            }
        }
        if (minX > maxX) return rgb
        val cx = target?.get(0) ?: ((minX + maxX) * 0.5f)
        val cy = target?.get(1) ?: ((minY + maxY) * 0.5f)
        val cz = target?.get(2) ?: ((minZ + maxZ) * 0.5f)
        val radius = max(0.3f, sqrt((maxX - minX) * (maxX - minX) + (maxY - minY) * (maxY - minY) + (maxZ - minZ) * (maxZ - minZ)) * 0.5f)

        val camAngle = frontAngle + yawOffsetDeg * PI.toFloat() / 180f
        val elev = pitchDeg * PI.toFloat() / 180f
        val dist = radius * 2.85f
        val camX = eye?.get(0) ?: (cx + cos(camAngle) * cos(elev) * dist)
        val camY = eye?.get(1) ?: (cy + sin(elev) * dist)
        val camZ = eye?.get(2) ?: (cz + sin(camAngle) * cos(elev) * dist)

        // Camera basis: forward = target - cam
        var fx = cx - camX; var fy = cy - camY; var fz = cz - camZ
        val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
        fx /= fl; fy /= fl; fz /= fl
        // right = normalize(forward x up(0,1,0)) = (-fz, 0, fx)
        var rx = -fz; var ry = 0f; var rz = fx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-6f)
        rx /= rl; rz /= rl
        // up = right x forward
        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx

        val focal = w * zoom
        val halfW = w * 0.5f
        val halfH = h * 0.5f
        val texSample = FloatArray(3)

        for (b in batches) {
            val pos = b.positions
            val uvs = b.uvs
            val col = b.colors
            val idx = b.indices
            val vc = pos.size / 3
            val sx = FloatArray(vc); val sy = FloatArray(vc); val sz = FloatArray(vc)
            for (v in 0 until vc) {
                val dx = pos[v * 3] - camX; val dy = pos[v * 3 + 1] - camY; val dz = pos[v * 3 + 2] - camZ
                val vz = dx * fx + dy * fy + dz * fz
                val vx = dx * rx + dy * ry + dz * rz
                val vy = dx * ux + dy * uy + dz * uz
                val invZ = if (vz > 0.05f) focal / vz else 0f
                sx[v] = halfW + vx * invZ
                sy[v] = halfH - vy * invZ
                sz[v] = vz
            }
            val useSkin = b.texture == PaintTexture.SKIN && skinTex != null
            val useGrain = b.texture == PaintTexture.GRAIN
            val grainLinear = WorldLight.srgbToLinear(WorldLight.GRAIN_MEAN_SRGB)
            val twoSided = b.twoSided
            for (t in idx.indices step 3) {
                val a = idx[t]; val d = idx[t + 1]; val e = idx[t + 2]
                val z0 = sz[a]; val z1 = sz[d]; val z2 = sz[e]
                if (z0 <= 0.05f || z1 <= 0.05f || z2 <= 0.05f) continue
                val x0 = sx[a]; val y0 = sy[a]
                val x1 = sx[d]; val y1 = sy[d]
                val x2 = sx[e]; val y2 = sy[e]
                // Screen-space Y points down: CCW in 3D right-handed space has negative screen area.
                val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
                if (abs(area) < 1e-4f) continue
                if (!twoSided && area > 0f) continue
                val inv = 1f / area
                val minPx = max(0, floor(min(x0, min(x1, x2))).toInt())
                val maxPx = min(w - 1, ceil(max(x0, max(x1, x2))).toInt())
                val minPy = max(0, floor(min(y0, min(y1, y2))).toInt())
                val maxPy = min(h - 1, ceil(max(y0, max(y1, y2))).toInt())
                val iz0 = 1f / z0; val iz1 = 1f / z1; val iz2 = 1f / z2
                val u0 = uvs[a * 2] * iz0; val v0 = uvs[a * 2 + 1] * iz0
                val u1 = uvs[d * 2] * iz1; val v1 = uvs[d * 2 + 1] * iz1
                val u2 = uvs[e * 2] * iz2; val v2 = uvs[e * 2 + 1] * iz2
                val r0 = col[a * 4]; val g0 = col[a * 4 + 1]; val b0 = col[a * 4 + 2]
                val r1 = col[d * 4]; val g1 = col[d * 4 + 1]; val b1 = col[d * 4 + 2]
                val r2 = col[e * 4]; val g2 = col[e * 4 + 1]; val b2 = col[e * 4 + 2]
                for (py in minPy..maxPy) {
                    val cyf = py + 0.5f
                    val row = py * w
                    for (px in minPx..maxPx) {
                        val cxf = px + 0.5f
                        val w0 = ((x1 - cxf) * (y2 - cyf) - (y1 - cyf) * (x2 - cxf)) * inv
                        val w1 = ((x2 - cxf) * (y0 - cyf) - (y2 - cyf) * (x0 - cxf)) * inv
                        val w2 = 1f - w0 - w1
                        if (w0 >= 0f && w1 >= 0f && w2 >= 0f) {
                            val iz = w0 * iz0 + w1 * iz1 + w2 * iz2
                            val z = 1f / iz
                            val cell = row + px
                            if (z < zbuf[cell]) {
                                zbuf[cell] = z
                                var cr = w0 * r0 + w1 * r1 + w2 * r2
                                var cg = w0 * g0 + w1 * g1 + w2 * g2
                                var cb = w0 * b0 + w1 * b1 + w2 * b2
                                if (useSkin) {
                                    val uu = (w0 * u0 + w1 * u1 + w2 * u2) * z
                                    val vv = (w0 * v0 + w1 * v1 + w2 * v2) * z
                                    skinTex!!.sample(uu, vv, texSample)
                                    cr *= texSample[0]; cg *= texSample[1]; cb *= texSample[2]
                                } else if (useGrain) {
                                    cr *= grainLinear; cg *= grainLinear; cb *= grainLinear
                                }
                                val o = cell * 3
                                if (silhouette) {
                                    rgb[o] = 24.toByte(); rgb[o + 1] = 22.toByte(); rgb[o + 2] = 20.toByte()
                                } else {
                                    rgb[o] = linearToSrgbByte(cr).toByte()
                                    rgb[o + 1] = linearToSrgbByte(cg).toByte()
                                    rgb[o + 2] = linearToSrgbByte(cb).toByte()
                                }
                            }
                        }
                    }
                }
            }
        }
        return rgb
    }

    private fun composeSideBySide(left: ByteArray, right: ByteArray, w: Int, h: Int): ByteArray {
        val gap = 8
        val totalW = w * 2 + gap
        val out = ByteArray(totalW * h * 3) { 210.toByte() }
        for (y in 0 until h) {
            System.arraycopy(left, y * w * 3, out, y * totalW * 3, w * 3)
            System.arraycopy(right, y * w * 3, out, (y * totalW + w + gap) * 3, w * 3)
        }
        return out
    }

    internal fun writePng(file: File, w: Int, h: Int, rgb: ByteArray) {
        file.parentFile?.mkdirs()
        val raw = ByteArray(h * (1 + w * 3))
        for (y in 0 until h) {
            raw[y * (1 + w * 3)] = 0
            System.arraycopy(rgb, y * w * 3, raw, y * (1 + w * 3) + 1, w * 3)
        }
        val deflater = Deflater(6)
        deflater.setInput(raw)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            compressed.write(buf, 0, n)
        }
        deflater.end()

        fun chunk(dos: DataOutputStream, tag: String, data: ByteArray) {
            dos.writeInt(data.size)
            val tagBytes = tag.toByteArray(Charsets.US_ASCII)
            dos.write(tagBytes)
            dos.write(data)
            val crc = CRC32()
            crc.update(tagBytes)
            crc.update(data)
            dos.writeInt(crc.value.toInt())
        }

        val ihdr = ByteArrayOutputStream()
        DataOutputStream(ihdr).apply {
            writeInt(w); writeInt(h); writeByte(8); writeByte(2); writeByte(0); writeByte(0); writeByte(0)
        }
        file.outputStream().buffered().use { os ->
            val dos = DataOutputStream(os)
            dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            chunk(dos, "IHDR", ihdr.toByteArray())
            chunk(dos, "IDAT", compressed.toByteArray())
            chunk(dos, "IEND", ByteArray(0))
        }
    }

    private fun loadFixture(path: String): FormDesign =
        (DesignParser.parse(File(path).readText()) as DesignResult.Success).design

    @Test
    fun renderFixturesFrontAndThreeQuarters() {
        val defaultDir = File("/tmp/iw65_preview")
        val outDir = when {
            defaultDir.isDirectory -> defaultDir
            else -> System.getenv("IW65_PREVIEW_DIR")?.let { File(it) }
        }
        val silDir = File("/tmp/iw65_silhouette").takeIf { it.isDirectory }
        val fixtures = listOf(
            "shelled" to "src/test/resources/ai/answer-shelled.json",
            "winged" to "src/test/resources/ai/answer-winged.json",
            "cat" to "src/test/resources/ai/answer-cat.json",
            "bird" to "src/test/resources/ai/answer-bird.json",
            "fish" to "src/test/resources/ai/answer-fish.json",
            "long" to "src/test/resources/ai/answer-long.json",
            "flower" to "src/test/resources/ai/answer-flower.json",
            "house" to "src/test/resources/ai/answer-house.json",
            "beast" to "src/test/resources/form/design-beast.json",
            "carp" to "src/test/resources/form/design-carp.json",
            "whale" to "src/test/resources/form/design-whale.json",
        )
        val writeAny = outDir != null || silDir != null
        val targets = if (writeAny) fixtures else fixtures.take(2)
        val tileW = if (writeAny) 420 else 160
        for ((name, path) in targets) {
            val d = loadFixture(path)
            val built = FormEngine.build(d, 7L, PaintLimits.FORM)
            val world = PaintedWorld.of(built, d.skin, 7L)
            val batches = world.batches.filter { it.layer == PaintLayer.SCULPTURE && it.subject == 0 }
            assertTrue("$name has sculpture batches", batches.isNotEmpty())
            val fa = BodyFront.angle(d)
            val skinTex = world.skinPicture?.let { skinPictureTexture(it) }
                ?: if (d.skin.pattern != SkinPattern.NONE) legacySkinTexture(d.skin) else null
            if (outDir != null || !writeAny) {
                val front = renderView(batches, skinTex, fa, 0f, 8f, tileW, tileW)
                val threeQ = renderView(batches, skinTex, fa, 40f, 14f, tileW, tileW)
                assertTrue("$name rendered pixels", front.size == tileW * tileW * 3)
                if (outDir != null) {
                    val combined = composeSideBySide(front, threeQ, tileW, tileW)
                    writePng(File(outDir, "$name.png"), tileW * 2 + 8, tileW, combined)
                }
            }
            if (silDir != null) {
                val sFront = renderView(batches, null, fa, 0f, 8f, tileW, tileW, silhouette = true)
                val sThreeQ = renderView(batches, null, fa, 40f, 14f, tileW, tileW, silhouette = true)
                val combined = composeSideBySide(sFront, sThreeQ, tileW, tileW)
                writePng(File(silDir, "$name.png"), tileW * 2 + 8, tileW, combined)
            }
        }
    }
}
