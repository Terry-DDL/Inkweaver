package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Composition
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Land
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.WorldLayout
import dev.inkweaver.app.form.design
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
 * Software rasterizer of the app's own standing-item meshes and vertex colours for IW-93.
 * Renders every tree, plant, building, rock, underwater kelp/coral, and small animal from a
 * standing person's eye height (1.6 m) at the distance where Composed places it (and 2 m for
 * near plants), using PlacePlan's light direction.
 */
class StandingPreviewTest {

    private data class Tile(val w: Int, val h: Int, val rgb: ByteArray)

    private data class Shot(
        val key: String,
        val group: String,
        val palette: MoodPalette,
        val groundHex: Int,
        val dist: Float,
        val eyeY: Float,
        val lookY: Float,
        val fovDeg: Float,
        val build: (Painter) -> List<PaintedBatch>,
    )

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

    private fun linearToSrgbByte(c: Float): Int =
        (WorldLight.linearToSrgb(c) * 255f + 0.5f).toInt().coerceIn(0, 255)

    private fun hexToLinear(hex: Int) = floatArrayOf(
        Painter.linear(((hex shr 16) and 0xFF) / 255f),
        Painter.linear(((hex shr 8) and 0xFF) / 255f),
        Painter.linear((hex and 0xFF) / 255f),
    )

    private fun render(
        batches: List<PaintedBatch>,
        eye: FloatArray,
        target: FloatArray,
        skyHex: Int,
        groundHex: Int,
        w: Int,
        h: Int,
        fovDeg: Float,
    ): Tile {
        val skyLin = hexToLinear(skyHex)
        val groundLin = hexToLinear(groundHex)
        val lin = FloatArray(w * h * 3)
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

        // Background: sky above y=0 plane, soft ground wash below y=0 so grounding is directly visible.
        for (py in 0 until h) {
            val ndy = (cy - (py + 0.5f)) / fScale
            val dirY = fy + ndy * uy
            val row = py * w
            if (dirY < -1e-4f && eye[1] > 0f) {
                val tPlane = -eye[1] / dirY
                val fog = smoothstep(4f, 48f, tPlane) * 0.72f
                val gr = Painter.mix(groundLin[0], skyLin[0], fog)
                val gg = Painter.mix(groundLin[1], skyLin[1], fog)
                val gb = Painter.mix(groundLin[2], skyLin[2], fog)
                for (px in 0 until w) {
                    val o = (row + px) * 3
                    lin[o] = gr; lin[o + 1] = gg; lin[o + 2] = gb
                }
            } else {
                for (px in 0 until w) {
                    val o = (row + px) * 3
                    lin[o] = skyLin[0]; lin[o + 1] = skyLin[1]; lin[o + 2] = skyLin[2]
                }
            }
        }

        val ordered = batches.sortedBy { it.transparent }
        for (b in ordered) {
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
                        if (!b.transparent) {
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

    private fun stitch(rows: List<List<Tile>>, out: File) {
        val rCount = rows.size; val cCount = rows.first().size
        val tw = rows.first().first().w; val th = rows.first().first().h
        val pad = 3
        val sw = cCount * tw + (cCount - 1) * pad
        val sh = rCount * th + (rCount - 1) * pad
        val rgb = ByteArray(sw * sh * 3) { 0xD8.toByte() }
        for (r in 0 until rCount) for (c in 0 until cCount) {
            val t = rows[r][c]
            val ox = c * (tw + pad); val oy = r * (th + pad)
            for (y in 0 until th) {
                System.arraycopy(t.rgb, y * tw * 3, rgb, ((oy + y) * sw + ox) * 3, tw * 3)
            }
        }
        writePng(out, sw, sh, rgb)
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

    private fun place(
        painter: Painter,
        palette: MoodPalette,
        kind: WorldKind,
        variant: Int = 0,
        scale: Float = 1f,
        y: Float = 0f,
        yaw: Float = 0.25f,
        seed: Long = variant.toLong() * 9973L + kind.ordinal * 131L + 7L,
    ): List<PaintedBatch> {
        val habitat = when {
            palette.water != null -> WorldHabitat.SEA
            palette.sand -> WorldHabitat.DESERT
            else -> WorldHabitat.LAND
        }
        val out = Batches()
        val placed = Placed(WorldItem(kind, 0f, y, 0f, yaw, scale), variant, variant * 7.3f, seed)
        Placer(placed, painter, palette, out).add(WorldKit.build(kind, variant, 0, seed, habitat))
        return out.build()
    }

    private fun placeMover(
        painter: Painter,
        kind: WorldKind,
        items: List<WorldItem>,
    ): List<PaintedBatch> {
        val pieces = WorldKit.build(kind, 0, 0).pieces
        val clear = pieces.any { it.clear }
        val buf = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = clear, twoSided = !clear)
        val home = floatArrayOf(0f, 1.6f, 7f)
        for (piece in pieces) {
            val m = piece.mesh
            val paint = painter.paint(m.positions, m.normals, piece.pigment, home, brush = piece.brush)
            buf.addMetric(m.positions, m.normals, m.indices, paint)
        }
        val batch = checkNotNull(buf.build())
        return items.map { batch.at(it) }
    }

    private fun shots(): List<Shot> {
        val grass = 0x86a36e
        val water = 0x6ba2a4
        val sand = 0xe8d4a6
        val seaFloor = 0x2d6672
        return listOf(
            // Group 1: Trees (Composed near distance ~14 m, scale ~1.2)
            Shot("tree_pine", "trees", MoodPalette.DAWN, grass, 14f, 1.6f, 2.8f, 34f) { p -> place(p, MoodPalette.DAWN, WorldKind.PINE, 0, 1.2f) },
            Shot("tree_plum", "trees", MoodPalette.DAWN, grass, 14f, 1.6f, 2.2f, 28f) { p -> place(p, MoodPalette.DAWN, WorldKind.PLUM, 0, 1.2f) },
            Shot("tree_willow", "trees", MoodPalette.DAWN, grass, 14f, 1.6f, 2.3f, 32f) { p -> place(p, MoodPalette.DAWN, WorldKind.WILLOW, 0, 1.15f) },
            Shot("tree_bamboo", "trees", MoodPalette.DAWN, grass, 14f, 1.6f, 3.0f, 34f) { p -> place(p, MoodPalette.DAWN, WorldKind.BAMBOO, 0, 1.0f) },
            Shot("tree_poplar", "trees", MoodPalette.DESERT_DAWN, sand, 14f, 1.6f, 2.2f, 30f) { p -> place(p, MoodPalette.DESERT_DAWN, WorldKind.POPLAR, 0, 1.15f) },
            Shot("tree_tamarisk", "trees", MoodPalette.DESERT_DAWN, sand, 10f, 1.6f, 0.8f, 24f) { p -> place(p, MoodPalette.DESERT_DAWN, WorldKind.TAMARISK, 0, 1.2f) },

            // Group 2: Flowers and near leaves (at 2 m from standing eye y = 1.6 m)
            Shot("flower_cup", "flowers", MoodPalette.DAWN, grass, 2f, 1.6f, 0.24f, 24f) { p -> listOf(Flowers.cup().batch(p, 0f)) },
            Shot("flower_daisy", "flowers", MoodPalette.DAWN, grass, 2f, 1.6f, 0.18f, 24f) { p -> listOf(Flowers.daisy().batch(p, 0f)) },
            Shot("flower_lotus_group", "flowers", MoodPalette.DAWN, water, 2f, 1.6f, 0.22f, 36f) { p -> listOf(Flowers.lotusGroup(true).batch(p, 0f)) },
            Shot("flower_lotus_item", "flowers", MoodPalette.DAWN, water, 2f, 1.6f, 0.30f, 36f) { p -> place(p, MoodPalette.DAWN, WorldKind.LOTUS, 0, 1f) },
            Shot("flower_iris", "flowers", MoodPalette.DAWN, sand, 2f, 1.6f, 0.28f, 28f) { p -> listOf(ShorePlants.iris().batch(p, 0f)) },
            Shot("flower_peony", "flowers", MoodPalette.DAWN, grass, 2f, 1.6f, 0.36f, 36f) { p -> place(p, MoodPalette.DAWN, WorldKind.PEONY, 0, 1f) },

            // Group 2b: More near plants & leaves (at 2 m)
            Shot("plant_spike", "flowers", MoodPalette.DAWN, grass, 2f, 1.6f, 0.30f, 28f) { p -> listOf(Flowers.spike().batch(p, 0f)) },
            Shot("plant_lilies", "flowers", MoodPalette.DAWN, water, 2f, 1.6f, 0.08f, 32f) { p -> listOf(Flowers.waterLilies().batch(p, 0f)) },
            Shot("plant_chrys", "flowers", MoodPalette.DAWN, sand, 2f, 1.6f, 0.12f, 24f) { p -> listOf(ShorePlants.chrysanthemum().batch(p, 0f)) },
            Shot("plant_bindweed", "flowers", MoodPalette.DAWN, sand, 2f, 1.6f, 0.06f, 28f) { p -> listOf(ShorePlants.bindweed().batch(p, 0f)) },
            Shot("plant_azalea", "flowers", MoodPalette.DAWN, grass, 2.5f, 1.6f, 0.42f, 36f) { p -> place(p, MoodPalette.DAWN, WorldKind.AZALEA, 0, 1f) },
            Shot("plant_fern", "flowers", MoodPalette.DAWN, grass, 2f, 1.6f, 0.26f, 36f) { p -> place(p, MoodPalette.DAWN, WorldKind.FERN, 0, 1f) },

            // Group 3: Buildings & garden (Composed story distance 20 m, smaller props closer)
            Shot("bldg_pavilion", "buildings", MoodPalette.DAWN, grass, 20f, 1.6f, 1.7f, 22f) { p -> place(p, MoodPalette.DAWN, WorldKind.PAVILION, 0, 0.85f, yaw = 0.35f) },
            Shot("bldg_house", "buildings", MoodPalette.DAWN, grass, 20f, 1.6f, 1.5f, 22f) { p -> place(p, MoodPalette.DAWN, WorldKind.HOUSE, 0, 0.85f, yaw = 0.38f) },
            Shot("bldg_pagoda", "buildings", MoodPalette.DAWN, grass, 22f, 1.6f, 3.0f, 28f) { p -> place(p, MoodPalette.DAWN, WorldKind.PAGODA, 0, 0.85f, yaw = 0.25f) },
            Shot("bldg_hut", "buildings", MoodPalette.DAWN, grass, 16f, 1.6f, 1.2f, 22f) { p -> place(p, MoodPalette.DAWN, WorldKind.HUT, 0, 0.9f, yaw = 0.35f) },
            Shot("bldg_bridge", "buildings", MoodPalette.DAWN, water, 14f, 1.6f, 0.9f, 26f) { p -> place(p, MoodPalette.DAWN, WorldKind.BRIDGE, 0, 1f, yaw = 0.35f) },
            Shot("bldg_gate", "buildings", MoodPalette.DAWN, grass, 14f, 1.6f, 1.7f, 26f) { p -> place(p, MoodPalette.DAWN, WorldKind.GATE, 0, 1f, yaw = 0.28f) },

            // Group 3b: Rocks & standing props
            Shot("rock_scholar", "buildings", MoodPalette.DAWN, grass, 8f, 1.6f, 1.2f, 26f) { p -> place(p, MoodPalette.DAWN, WorldKind.SCHOLAR_ROCK, 0, 1f, yaw = 0.2f) },
            Shot("rock_desert", "buildings", MoodPalette.DESERT_DAWN, sand, 10f, 1.6f, 0.85f, 26f) { p -> place(p, MoodPalette.DESERT_DAWN, WorldKind.ROCK, 0, 1f, yaw = 0.25f) },
            Shot("rock_desert_mtn", "buildings", MoodPalette.DESERT_DAWN, sand, 32f, 1.6f, 6.5f, 34f) { p -> place(p, MoodPalette.DESERT_DAWN, WorldKind.MOUNTAIN, 0, 14f, yaw = 0.15f) },
            Shot("rock_reef_arch", "underwater", MoodPalette.SEA_NOON, seaFloor, 18f, 1.6f, 2.2f, 32f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.REEF_ARCH, 0, 2.2f, yaw = 0.2f) },
            Shot("rock_pierced", "underwater", MoodPalette.SEA_NOON, seaFloor, 10f, 1.6f, 0.9f, 26f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.ROCK, 0, 1.1f, yaw = 0.2f) },
            Shot("prop_lantern", "buildings", MoodPalette.DAWN, grass, 4f, 1.6f, 0.9f, 34f) { p -> place(p, MoodPalette.DAWN, WorldKind.STONE_LANTERN, 0, 1f, yaw = 0.2f) },

            // Group 4: Underwater kelp & corals (Composed distances 10-14 m)
            Shot("sea_kelp0", "underwater", MoodPalette.SEA_NOON, seaFloor, 14f, 1.6f, 2.6f, 32f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.KELP, 0, 1.3f, yaw = 0.2f) },
            Shot("sea_kelp1", "underwater", MoodPalette.SEA_NOON, seaFloor, 14f, 1.6f, 2.6f, 32f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.KELP, 1, 1.3f, yaw = 0.2f) },
            Shot("sea_coral0", "underwater", MoodPalette.SEA_NOON, seaFloor, 10f, 1.6f, 0.9f, 26f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.CORAL, 0, 1.15f, yaw = 0.25f) },
            Shot("sea_coral1", "underwater", MoodPalette.SEA_NOON, seaFloor, 10f, 1.6f, 0.9f, 26f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.CORAL, 1, 1.15f, yaw = 0.25f) },
            Shot("sea_fan", "underwater", MoodPalette.SEA_NOON, seaFloor, 10f, 1.6f, 1.0f, 26f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.SEA_FAN, 0, 1.1f, yaw = 0.2f) },
            Shot("sea_plate", "underwater", MoodPalette.SEA_NOON, seaFloor, 10f, 1.6f, 0.85f, 26f) { p -> place(p, MoodPalette.SEA_NOON, WorldKind.PLATE_CORAL, 0, 1.1f, yaw = 0.2f) },

            // Group 5: Small animals & caravan (at 10 m, or closer for tiny insects/songbird)
            Shot("anim_crane", "animals", MoodPalette.DAWN, grass, 10f, 1.6f, 2.4f, 22f) { p ->
                placeMover(
                    p, WorldKind.CRANE,
                    listOf(
                        WorldItem(WorldKind.CRANE, -0.9f, 2.4f, 0f, 1.15f, 1.2f),
                        WorldItem(WorldKind.CRANE, 0.8f, 2.8f, -1.2f, 0.95f, 1.1f),
                    ),
                )
            },
            Shot("anim_songbird", "animals", MoodPalette.DAWN, grass, 2.5f, 1.6f, 0.2f, 16f) { p ->
                placeMover(p, WorldKind.SONGBIRD, listOf(WorldItem(WorldKind.SONGBIRD, 0f, 0.0f, 0f, 1.1f, 1.0f)))
            },
            Shot("anim_butterfly", "animals", MoodPalette.DAWN, grass, 2.0f, 1.6f, 0.55f, 18f) { p ->
                placeMover(
                    p, WorldKind.BUTTERFLY,
                    listOf(
                        WorldItem(WorldKind.BUTTERFLY, -0.10f, 0.55f, 0f, 0.9f, 1.2f),
                        WorldItem(WorldKind.BUTTERFLY, 0.14f, 0.62f, -0.1f, -0.7f, 1.0f),
                    ),
                )
            },
            Shot("anim_fish_swarm", "animals", MoodPalette.SEA_NOON, seaFloor, 10f, 1.6f, 1.6f, 22f) { p ->
                placeMover(
                    p, WorldKind.SMALL_FISH,
                    listOf(
                        WorldItem(WorldKind.SMALL_FISH, -0.8f, 1.7f, 0.4f, 1.3f, 1.1f),
                        WorldItem(WorldKind.SMALL_FISH, -0.1f, 1.9f, -0.3f, 1.25f, 1.0f),
                        WorldItem(WorldKind.SMALL_FISH, 0.5f, 1.5f, 0.2f, 1.35f, 1.15f),
                        WorldItem(WorldKind.SMALL_FISH, 0.9f, 1.8f, -0.5f, 1.2f, 0.95f),
                        WorldItem(WorldKind.SMALL_FISH, -0.4f, 1.3f, -0.2f, 1.4f, 1.0f),
                    ),
                )
            },
            Shot("anim_koi", "animals", MoodPalette.SEA_NOON, seaFloor, 6f, 1.6f, 1.2f, 22f) { p ->
                placeMover(
                    p, WorldKind.KOI,
                    listOf(
                        WorldItem(WorldKind.KOI, -0.35f, 1.25f, 0.1f, 1.2f, 1.1f),
                        WorldItem(WorldKind.KOI, 0.45f, 1.10f, -0.4f, 1.05f, 0.95f),
                    ),
                )
            },
            Shot("anim_camel", "animals", MoodPalette.DESERT_DAWN, sand, 10f, 1.6f, 1.2f, 26f) { p ->
                place(p, MoodPalette.DESERT_DAWN, WorldKind.CAMEL, 1, 1.0f, yaw = 0.25f)
            },
        )
    }

    @Test
    fun renderStandingPreviewAndRecordBudgets() {
        val all = shots()
        val planLand = PlacePlan.of(7L, Mood.DAWN)
        val planSea = PlacePlan.of(7L, Mood.NOON)
        val mode = System.getProperty("iw93.mode")
            ?: File("/tmp/iw93_mode").takeIf { it.exists() }?.readText()?.trim()
            ?: ""
        val beforeDir = File("/tmp/iw93_before")
        val outDir = File("/tmp/iw93_out")
        val tw = 240; val th = 190

        val rendered = LinkedHashMap<String, Tile>()
        for (s in all) {
            val light = if (s.palette.water != null) planSea.lightDir else planLand.lightDir
            val painter = Painter(s.palette, deep = true, light = light)
            val batches = s.build(painter)
            assertTrue("${s.key} produced empty batches", batches.isNotEmpty())
            if (mode.isNotEmpty()) {
                val eye = floatArrayOf(0f, s.eyeY, s.dist)
                val target = floatArrayOf(0f, s.lookY, 0f)
                val tile = render(batches, eye, target, s.palette.paper, s.groundHex, tw, th, s.fovDeg)
                rendered[s.key] = tile
                if (mode == "before") saveRaw(beforeDir, s.key, tile)
            }
        }

        if (mode == "before") {
            val rows = all.chunked(6).map { row -> row.map { rendered[it.key]!! } }
            stitch(rows, File(outDir, "before.png"))
        } else if (mode.startsWith("after:")) {
            val group = mode.removePrefix("after:")
            val picked = all.filter { it.group == group }
            val pairs = picked.map { s ->
                val aft = rendered[s.key]!!
                val bef = loadRaw(beforeDir, s.key, tw, th) ?: aft
                listOf(bef, aft)
            }
            // Arrange pairs into 2 side-by-side pair columns if > 4 items so the sheet stays compact and legible.
            val rows = if (pairs.size > 4) {
                pairs.chunked(2).map { two ->
                    if (two.size == 2) two[0] + two[1] else two[0] + listOf(two[0][0], two[0][1])
                }
            } else {
                pairs
            }
            stitch(rows, File(outDir, "compare-$group.png"))
        }

        // Report world-level triangle and batch budgets for baseline comparison.
        val budgets = ArrayList<String>()
        for (name in listOf("beast", "land", "carp", "whale")) {
            val d = design(name)
            val form = FormEngine.build(d, 7, PaintLimits.FORM)
            val w = PaintedWorld.of(form, d.skin, 7)
            checkWorld("iw93-$name", w)
            budgets.add("$name: tris=${w.triangles} batches=${w.batchCount} fields=${w.fields.size} fieldTris=${w.fields.sumOf { it.triangles }}")
        }
        val kindTris = listOf(
            WorldKind.PINE, WorldKind.PLUM, WorldKind.WILLOW, WorldKind.BAMBOO, WorldKind.POPLAR,
            WorldKind.LOTUS, WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA, WorldKind.HUT,
            WorldKind.KELP, WorldKind.CORAL, WorldKind.SEA_FAN, WorldKind.PLATE_CORAL,
            WorldKind.CRANE, WorldKind.SMALL_FISH, WorldKind.KOI, WorldKind.CAMEL,
        ).joinToString(" ") { k -> "${k.name}=${WorldKit.build(k, 0, 0).triangles}" }
        if (mode.isNotEmpty()) {
            outDir.mkdirs()
            File(outDir, "budgets-$mode.txt").writeText(budgets.joinToString("\n") + "\n" + kindTris + "\n")
        }
    }

    @Test
    fun buildingsStandOnSlopingGroundWithoutSinkingOrFloating() {
        val land = Land(Composition.TALL_PEAK, Land.LEVEL, false, 7L)
        val palette = MoodPalette.DAWN
        val painter = Painter(palette, deep = true, light = PlacePlan.of(7L, Mood.DAWN).lightDir)
        // Find a hillside spot with a clear slope around r ~ 20 m where Composed places buildings.
        val x = -14f; val z = -15f
        val hCenter = land.height(x, z)
        for (kind in listOf(WorldKind.PAVILION, WorldKind.HOUSE, WorldKind.PAGODA, WorldKind.HUT, WorldKind.GATE, WorldKind.STONE_LANTERN)) {
            val scale = 0.85f
            val low = land.lowest(x, z, kind.reach * scale)
            val raw = WorldItem(kind, x, 0f, z, 0.3f, scale)
            val item = WorldLayout.stand(listOf(raw), land, emptyMap()).single()
            val out = Batches()
            Placer(Placed(item, 0, 0f, 7L), painter, palette, out, composed = true).add(WorldKit.build(kind, 0, 0, 7L))
            val solid = out.build().first { it.texture == PaintTexture.GRAIN }
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (i in solid.positions.indices step 3) {
                val py = solid.positions[i + 1]
                if (py < minY) minY = py
                if (py > maxY) maxY = py
            }
            assertTrue("$kind foundation floats ($minY > $low)", minY <= low + 0.01f)
            assertTrue("$kind superstructure sunk ($maxY < ${hCenter + kind.height * scale * 0.85f})", maxY >= hCenter + kind.height * scale * 0.85f)
        }
    }
}
