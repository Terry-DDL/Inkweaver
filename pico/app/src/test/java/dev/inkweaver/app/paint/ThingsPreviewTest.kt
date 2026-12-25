package dev.inkweaver.app.paint

import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline before-beside-after preview renderer and geometry check for IW-67 world things.
 * Captures baseline tiles when `/tmp/iw67_before_capture` exists, and writes contact sheets
 * into `/tmp/iw67_preview` whenever that folder exists.
 */
class ThingsPreviewTest {

    private data class Tile(val w: Int, val h: Int, val rgb: ByteArray)

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun h2(ix: Int, iy: Int, s: Int): Float {
        var n = ix * 374761393 + iy * 668265263 + s * 1442695041
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFFFF) / 16777216f
    }

    private fun n2(x: Float, y: Float, s: Int): Float {
        val ix = floor(x).toInt(); val iy = floor(y).toInt()
        val fx = x - ix; val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx); val uy = fy * fy * (3f - 2f * fy)
        val a = h2(ix, iy, s) + (h2(ix + 1, iy, s) - h2(ix, iy, s)) * ux
        val b = h2(ix, iy + 1, s) + (h2(ix + 1, iy + 1, s) - h2(ix, iy + 1, s)) * ux
        return a + (b - a) * uy
    }

    private fun fb2(x: Float, y: Float, oct: Int, s: Int): Float {
        var a = 0.5f; var sum = 0f; var px = x; var py = y
        repeat(oct) { sum += a * n2(px, py, s + it); px *= 2.03f; py *= 2.03f; a *= 0.5f }
        return sum
    }

    private val alphaMasks: Map<PaintTexture, Pair<Int, FloatArray>> by lazy {
        val sz = 128
        fun build(fn: (Float, Float) -> Float): Pair<Int, FloatArray> {
            val out = FloatArray(sz * sz)
            for (y in 0 until sz) {
                val v = y.toFloat() / (sz - 1)
                for (x in 0 until sz) out[y * sz + x] = fn(x.toFloat() / (sz - 1), v).coerceIn(0f, 1f)
            }
            return sz to out
        }
        mapOf(
            PaintTexture.NEEDLES to build { u, v ->
                val pxf = u * 2f - 1f; val py = v * 2f - 1f
                val a = atan2(pxf, py + 0.75f); val r = hypot(pxf, py + 0.75f)
                val rayNoise = n2(a * 22f, 1f, 2) * 0.45f
                smoothstep(1.55f, 0.88f, r + rayNoise) *
                    smoothstep(1.38f, 1.04f, abs(a)) *
                    smoothstep(0.24f, 0.72f, abs(sin(a * 30f + n2(u * 9f, v * 9f, 1) * 3f))) *
                    smoothstep(0f, 0.24f, r)
            },
            PaintTexture.WILLOW to build { u, v ->
                val pxf = u * 2f - 1f; val py = v * 2f - 1f
                val colId = floor(pxf * 7f)
                val f = (pxf * 7f + n2(pxf * 9f, 2f, 1)).let { it - floor(it) }
                val strand = smoothstep(0.24f, 0.05f, abs(f - 0.5f + sin(py * 4f + colId) * 0.14f))
                val breaks = 0.55f + 0.45f * n2(py * 24f, colId, 2)
                val sideMask = smoothstep(1f, 0.48f, abs(pxf))
                val tipMask = smoothstep(-1f, -0.35f + n2(colId, 1f, 3) * 0.35f, py)
                val topMask = smoothstep(1f, 0.72f, py)
                strand * breaks * sideMask * tipMask * topMask
            },
            PaintTexture.MIST to build { u, v ->
                val pxf = u * 2f - 1f; val py = v * 2f - 1f
                val d = fb2(pxf * 1.8f + 4f, py * 3.0f + 5f, 3, 5)
                smoothstep(1f, 0.18f, hypot(pxf, py * 1.15f)) * smoothstep(0.30f, 0.64f, d) * 0.85f
            },
        )
    }

    private fun sampleMask(tex: PaintTexture, u: Float, v: Float): Float {
        val pair = alphaMasks[tex] ?: return 1f
        val sz = pair.first; val a = pair.second
        val x = (u.coerceIn(0f, 1f) * (sz - 1)).toInt()
        val y = (v.coerceIn(0f, 1f) * (sz - 1)).toInt()
        return a[y * sz + x]
    }

    private fun linearToSrgbByte(c: Float): Int = (c.coerceIn(0f, 1f).pow(1f / 2.2f) * 255f + 0.5f).toInt().coerceIn(0, 255)

    private fun render(
        batches: List<PaintedBatch>,
        eye: FloatArray,
        target: FloatArray,
        bgHex: Int,
        w: Int = 280,
        h: Int = 220,
        fovDeg: Float = 40f,
        silhouette: Boolean = false,
    ): Tile {
        val bgLin = floatArrayOf(
            Painter.linear(((bgHex shr 16) and 0xFF) / 255f),
            Painter.linear(((bgHex shr 8) and 0xFF) / 255f),
            Painter.linear((bgHex and 0xFF) / 255f),
        )
        val lin = FloatArray(w * h * 3) { bgLin[it % 3] }
        val zbuf = FloatArray(w * h) { Float.POSITIVE_INFINITY }

        var fx = target[0] - eye[0]; var fy = target[1] - eye[1]; var fz = target[2] - eye[2]
        val fl = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
        fx /= fl; fy /= fl; fz /= fl
        var rx = -fz; var ry = 0f; var rz = fx
        val rl = sqrt(rx * rx + rz * rz).coerceAtLeast(1e-6f)
        rx /= rl; rz /= rl
        val ux = ry * fz - rz * fy; val uy = rz * fx - rx * fz; val uz = rx * fy - ry * fx

        val fScale = (h * 0.5f) / tan((fovDeg * PI / 360.0).toFloat())
        val cx = w * 0.5f; val cy = h * 0.5f

        val ordered = batches.sortedBy { it.transparent }
        for (b in ordered) {
            if (silhouette && (b.texture == PaintTexture.MIST || b.texture == PaintTexture.SOLID)) continue
            val n = b.positions.size / 3
            val sx = FloatArray(n); val sy = FloatArray(n); val sz = FloatArray(n)
            for (i in 0 until n) {
                val dx = b.positions[i * 3] - eye[0]
                val dy = b.positions[i * 3 + 1] - eye[1]
                val dz = b.positions[i * 3 + 2] - eye[2]
                val cz = dx * fx + dy * fy + dz * fz
                sz[i] = cz
                if (cz > 0.05f) {
                    val vx = dx * rx + dy * ry + dz * rz
                    val vy = dx * ux + dy * uy + dz * uz
                    sx[i] = cx + vx / cz * fScale
                    sy[i] = cy - vy / cz * fScale
                }
            }
            val masked = b.texture == PaintTexture.NEEDLES || b.texture == PaintTexture.WILLOW || b.texture == PaintTexture.MIST
            val idx = b.indices
            for (t in idx.indices step 3) {
                val i0 = idx[t]; val i1 = idx[t + 1]; val i2 = idx[t + 2]
                val z0 = sz[i0]; val z1 = sz[i1]; val z2 = sz[i2]
                if (z0 <= 0.05f || z1 <= 0.05f || z2 <= 0.05f) continue
                val x0 = sx[i0]; val y0 = sy[i0]
                val x1 = sx[i1]; val y1 = sy[i1]
                val x2 = sx[i2]; val y2 = sy[i2]
                // Screen y points down; CCW in world projects to negative signed area in screen coords.
                val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
                if (abs(area) < 1e-4f) continue
                if (!b.twoSided && area > 0f) continue
                val inv = 1f / area
                val minX = max(0, floor(min(x0, min(x1, x2))).toInt())
                val maxX = min(w - 1, ceil(max(x0, max(x1, x2))).toInt())
                val minY = max(0, floor(min(y0, min(y1, y2))).toInt())
                val maxY = min(h - 1, ceil(max(y0, max(y1, y2))).toInt())
                if (minX > maxX || minY > maxY) continue

                val c0 = i0 * 4; val c1 = i1 * 4; val c2 = i2 * 4
                val u0 = b.uvs[i0 * 2]; val v0 = b.uvs[i0 * 2 + 1]
                val u1 = b.uvs[i1 * 2]; val v1 = b.uvs[i1 * 2 + 1]
                val u2 = b.uvs[i2 * 2]; val v2 = b.uvs[i2 * 2 + 1]

                for (py in minY..maxY) {
                    val qy = py + 0.5f
                    val row = py * w
                    for (px in minX..maxX) {
                        val qx = px + 0.5f
                        val w0 = ((x1 - qx) * (y2 - qy) - (y1 - qy) * (x2 - qx)) * inv
                        val w1 = ((x2 - qx) * (y0 - qy) - (y2 - qy) * (x0 - qx)) * inv
                        val w2 = 1f - w0 - w1
                        if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue
                        val z = w0 * z0 + w1 * z1 + w2 * z2
                        val pIdx = row + px
                        if (z >= zbuf[pIdx]) continue
                        var alpha = w0 * b.colors[c0 + 3] + w1 * b.colors[c1 + 3] + w2 * b.colors[c2 + 3]
                        if (masked) {
                            alpha *= sampleMask(b.texture, w0 * u0 + w1 * u1 + w2 * u2, w0 * v0 + w1 * v1 + w2 * v2)
                        }
                        if (b.transparent && alpha < 0.04f) continue
                        val o = pIdx * 3
                        if (silhouette) {
                            if (b.transparent && alpha < 0.25f) continue
                            zbuf[pIdx] = z
                            lin[o] = 0.008f; lin[o + 1] = 0.008f; lin[o + 2] = 0.010f
                        } else if (!b.transparent) {
                            zbuf[pIdx] = z
                            lin[o] = w0 * b.colors[c0] + w1 * b.colors[c1] + w2 * b.colors[c2]
                            lin[o + 1] = w0 * b.colors[c0 + 1] + w1 * b.colors[c1 + 1] + w2 * b.colors[c2 + 1]
                            lin[o + 2] = w0 * b.colors[c0 + 2] + w1 * b.colors[c1 + 2] + w2 * b.colors[c2 + 2]
                        } else {
                            val a = alpha.coerceIn(0f, 1f)
                            val cr = w0 * b.colors[c0] + w1 * b.colors[c1] + w2 * b.colors[c2]
                            val cg = w0 * b.colors[c0 + 1] + w1 * b.colors[c1 + 1] + w2 * b.colors[c2 + 1]
                            val cb = w0 * b.colors[c0 + 2] + w1 * b.colors[c1 + 2] + w2 * b.colors[c2 + 2]
                            lin[o] = lin[o] * (1f - a) + cr * a
                            lin[o + 1] = lin[o + 1] * (1f - a) + cg * a
                            lin[o + 2] = lin[o + 2] * (1f - a) + cb * a
                        }
                    }
                }
            }
        }
        val rgb = ByteArray(w * h * 3)
        for (i in lin.indices) rgb[i] = linearToSrgbByte(lin[i]).toByte()
        return Tile(w, h, rgb)
    }

    private fun writePng(file: File, w: Int, h: Int, rgb: ByteArray) {
        file.parentFile?.mkdirs()
        val raw = ByteArray((w * 3 + 1) * h)
        for (y in 0 until h) {
            raw[y * (w * 3 + 1)] = 0
            System.arraycopy(rgb, y * w * 3, raw, y * (w * 3 + 1) + 1, w * 3)
        }
        val def = Deflater(6); def.setInput(raw); def.finish()
        val comp = ByteArrayOutputStream(); val buf = ByteArray(16384)
        while (!def.finished()) { val n = def.deflate(buf); comp.write(buf, 0, n) }
        def.end()
        val out = ByteArrayOutputStream(); val dos = DataOutputStream(out)
        dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(tag: String, data: ByteArray) {
            dos.writeInt(data.size)
            val tb = tag.toByteArray(Charsets.US_ASCII)
            dos.write(tb); dos.write(data)
            val crc = CRC32(); crc.update(tb); crc.update(data)
            dos.writeInt(crc.value.toInt())
        }
        val ihdr = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeInt(w); writeInt(h); writeByte(8); writeByte(2); writeByte(0); writeByte(0); writeByte(0)
            }
        }.toByteArray()
        chunk("IHDR", ihdr)
        chunk("IDAT", comp.toByteArray())
        chunk("IEND", ByteArray(0))
        file.writeBytes(out.toByteArray())
    }

    private fun saveRaw(dir: File, key: String, tile: Tile) {
        dir.mkdirs()
        File(dir, "$key.rgb").writeBytes(tile.rgb)
    }

    private fun loadRaw(dir: File, key: String, w: Int, h: Int): Tile? {
        val f = File(dir, "$key.rgb")
        if (!f.exists()) return null
        val bytes = f.readBytes()
        return if (bytes.size == w * h * 3) Tile(w, h, bytes) else null
    }

    private fun stitch(rows: List<List<Tile>>, out: File) {
        val rCount = rows.size; val cCount = rows.first().size
        val tw = rows.first().first().w; val th = rows.first().first().h
        val pad = 4
        val sw = cCount * tw + (cCount - 1) * pad
        val sh = rCount * th + (rCount - 1) * pad
        val rgb = ByteArray(sw * sh * 3) { 0xE6.toByte() }
        for (r in 0 until rCount) for (c in 0 until cCount) {
            val t = rows[r][c]
            val ox = c * (tw + pad); val oy = r * (th + pad)
            for (y in 0 until th) {
                System.arraycopy(t.rgb, y * tw * 3, rgb, ((oy + y) * sw + ox) * 3, tw * 3)
            }
        }
        writePng(out, sw, sh, rgb)
    }

    private fun placeAt(
        kind: WorldKind, variant: Int, scale: Float, palette: MoodPalette,
        x: Float = 0f, z: Float = 0f, yaw: Float = 0f,
        seed: Long = variant.toLong() * 9973L + kind.ordinal * 131L + 7L,
    ): List<PaintedBatch> {
        val habitat = when {
            palette.water != null -> WorldHabitat.SEA
            palette.name.startsWith("DESERT_") -> WorldHabitat.DESERT
            else -> WorldHabitat.LAND
        }
        val out = Batches()
        val placed = Placed(WorldItem(kind, x, 0f, z, yaw, scale), variant, variant * 7.3f, seed)
        Placer(placed, Painter(palette), palette, out).add(WorldKit.build(kind, variant, 0, seed, habitat))
        return out.build()
    }

    private fun cameraEye(dist: Float, eyeY: Float, lookY: Float, degAside: Float): Pair<FloatArray, FloatArray> {
        val a = (degAside * PI / 180.0).toFloat()
        return floatArrayOf(sin(a) * dist, eyeY, cos(a) * dist) to floatArrayOf(0f, lookY, 0f)
    }

    private fun sheetFor(
        name: String,
        palette: MoodPalette,
        dist: Float,
        eyeY: Float,
        lookY: Float,
        buildRow: (Int) -> List<PaintedBatch>,
    ) {
        val captureDir = File("/tmp/iw67_before_capture")
        val beforeDir = File("/tmp/iw67_before")
        val previewDir = File("/tmp/iw67_preview")
        val doCapture = captureDir.exists()
        val doPreview = previewDir.exists()
        val w = 280; val h = 210
        val rows = ArrayList<List<Tile>>()
        for (idx in 0 until 4) {
            val batches = buildRow(idx)
            assertTrue("$name seed $idx produced empty batches", batches.isNotEmpty())
            if (!doCapture && !doPreview) continue
            val (eye0, tgt0) = cameraEye(dist, eyeY, lookY, 0f)
            val (eye45, tgt45) = cameraEye(dist, eyeY, lookY, 45f)
            val after0 = render(batches, eye0, tgt0, palette.paper, w, h)
            val after45 = render(batches, eye45, tgt45, palette.paper, w, h)
            if (doCapture) {
                saveRaw(beforeDir, "${name}_${idx}_0", after0)
                saveRaw(beforeDir, "${name}_${idx}_45", after45)
            }
            if (doPreview) {
                val sil0 = render(batches, eye0, tgt0, 0xF7F4EC, w, h, silhouette = true)
                val bef0 = loadRaw(beforeDir, "${name}_${idx}_0", w, h) ?: after0
                val bef45 = loadRaw(beforeDir, "${name}_${idx}_45", w, h) ?: after45
                rows += listOf(bef0, after0, sil0, bef45, after45)
            }
        }
        if (doPreview && rows.isNotEmpty()) {
            stitch(rows, File(previewDir, "$name.png"))
        }
    }

    @Test
    fun renderAndCheckThings() {
        // 1. Mountains (near mountain scale 14 m, viewed from 32 m away at eye height 1.6 m; 4 seeds, 4 characters)
        val mountainSeeds = longArrayOf(101L, 202L, 303L, 404L)
        val mPositions = HashSet<List<Float>>()
        sheetFor("01_mountains", MoodPalette.DAWN, dist = 34f, eyeY = 1.6f, lookY = 6.2f) { i ->
            val v = i % WorldKit.variants(WorldKind.MOUNTAIN)
            val batches = placeAt(WorldKind.MOUNTAIN, v, scale = 14f, palette = MoodPalette.DAWN, seed = mountainSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Mountain seed ${mountainSeeds[i]} char $v tris=$tris > 6000", tris <= 6000)
            mPositions += batches.first().positions.take(30)
            batches
        }
        assertTrue("All 4 mountain seeds must differ", mPositions.size == 4)

        // 2. Underwater: dark rock arch + pierced rock + coral garden (<= 8k) + overlapping kelp + anemones
        val seaSeeds = longArrayOf(501L, 602L, 703L, 804L)
        sheetFor("02_underwater_arch", MoodPalette.SEA_NOON, dist = 11f, eyeY = 1.6f, lookY = 2.6f) { i ->
            val s = seaSeeds[i]
            val arch = placeAt(WorldKind.REEF_ARCH, 0, scale = 2.4f, palette = MoodPalette.SEA_NOON, seed = s)
            val rock = placeAt(WorldKind.ROCK, i % WorldKit.variants(WorldKind.ROCK), scale = 1.8f, palette = MoodPalette.SEA_NOON, x = 3.2f, z = 1.5f, seed = s + 17L)
            arch + rock
        }
        sheetFor("03_underwater_coral_kelp", MoodPalette.SEA_NOON, dist = 6.5f, eyeY = 1.6f, lookY = 1.3f) { i ->
            val s = seaSeeds[i]
            val vC = i % WorldKit.variants(WorldKind.CORAL)
            val vF = i % WorldKit.variants(WorldKind.SEA_FAN)
            val vP = i % WorldKit.variants(WorldKind.PLATE_CORAL)
            val vS = i % WorldKit.variants(WorldKind.TUBE_SPONGE)
            val vK = i % WorldKit.variants(WorldKind.KELP)
            val garden = placeAt(WorldKind.CORAL, vC, 1.18f, MoodPalette.SEA_NOON, x = -0.35f, z = 0.05f, seed = s) +
                placeAt(WorldKind.SEA_FAN, vF, 0.92f, MoodPalette.SEA_NOON, x = 0.42f, z = -0.35f, seed = s + 11L) +
                placeAt(WorldKind.PLATE_CORAL, vP, 0.86f, MoodPalette.SEA_NOON, x = 0.18f, z = 0.52f, seed = s + 23L) +
                placeAt(WorldKind.TUBE_SPONGE, vS, 0.82f, MoodPalette.SEA_NOON, x = -0.92f, z = 0.42f, seed = s + 37L)
            val gardenTris = garden.sumOf { it.triangles }
            assertTrue("Coral garden seed $s tris=$gardenTris > 8000", gardenTris <= 8000)
            garden + placeAt(WorldKind.KELP, vK, 1.0f, MoodPalette.SEA_NOON, x = 1.8f, z = -1.2f, seed = s + 53L)
        }

        // 3. Desert: S-crested dunes with wind ripples & stratified desert rock (arches, towers, mesas)
        val desertSeeds = longArrayOf(901L, 1002L, 1103L, 1204L)
        sheetFor("04_desert_dunes_rocks", MoodPalette.DESERT_NOON, dist = 16f, eyeY = 1.6f, lookY = 2.4f) { i ->
            val s = desertSeeds[i]
            val vD = i % WorldKit.variants(WorldKind.DUNE)
            val vR = i % WorldKit.variants(WorldKind.ROCK)
            placeAt(WorldKind.DUNE, vD, 2.6f, MoodPalette.DESERT_NOON, x = -2.1f, z = -1.2f, seed = s) +
                placeAt(WorldKind.ROCK, vR, 2.2f, MoodPalette.DESERT_NOON, x = 2.6f, z = 0.5f, seed = s + 19L)
        }
        sheetFor("04b_desert_peaks", MoodPalette.DESERT_NOON, dist = 34f, eyeY = 1.6f, lookY = 6.2f) { i ->
            val s = desertSeeds[i]
            val v = i % WorldKit.variants(WorldKind.MOUNTAIN)
            val batches = placeAt(WorldKind.MOUNTAIN, v, scale = 14f, palette = MoodPalette.DESERT_NOON, seed = s)
            val tris = batches.sumOf { it.triangles }
            assertTrue("Desert peak seed $s char $v tris=$tris > 6000", tris <= 6000)
            batches
        }

        // 4. Rocks and trees near the person: scholar rock, pine, willow, plum (4 distinct seeds each, trees <= 5k tris)
        val nearSeeds = longArrayOf(1301L, 1402L, 1503L, 1604L)
        sheetFor("05_near_scholar_rock", MoodPalette.DAWN, dist = 5.5f, eyeY = 1.6f, lookY = 1.2f) { i ->
            placeAt(WorldKind.SCHOLAR_ROCK, i % WorldKit.variants(WorldKind.SCHOLAR_ROCK), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
        }
        sheetFor("06_near_pine", MoodPalette.DAWN, dist = 11.5f, eyeY = 1.6f, lookY = 2.7f) { i ->
            val batches = placeAt(WorldKind.PINE, i % WorldKit.variants(WorldKind.PINE), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Pine seed ${nearSeeds[i]} tris=$tris > 5000", tris <= 5000)
            batches
        }
        sheetFor("07_near_willow", MoodPalette.DAWN, dist = 10.5f, eyeY = 1.6f, lookY = 2.2f) { i ->
            val batches = placeAt(WorldKind.WILLOW, i % WorldKit.variants(WorldKind.WILLOW), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Willow seed ${nearSeeds[i]} tris=$tris > 5000", tris <= 5000)
            batches
        }
        sheetFor("08_near_plum", MoodPalette.DAWN, dist = 9.0f, eyeY = 1.6f, lookY = 2.0f) { i ->
            val batches = placeAt(WorldKind.PLUM, i % WorldKit.variants(WorldKind.PLUM), 1.0f, MoodPalette.DAWN, seed = nearSeeds[i])
            val tris = batches.sumOf { it.triangles }
            assertTrue("Plum seed ${nearSeeds[i]} tris=$tris > 5000", tris <= 5000)
            batches
        }
    }
}
