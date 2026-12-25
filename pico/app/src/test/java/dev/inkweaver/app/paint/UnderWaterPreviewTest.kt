package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.SEA
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
import dev.inkweaver.app.form.design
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Software rasterizer of the app's own underwater meshes and vertex colours for IW-93c.
 * Renders kelp, coral groups, sea rocks, reef arches, sponges, and fish swarms (at 10 m and
 * close up) from a standing person's eye height (1.6 m) with light from [PlacePlan].
 */
class UnderWaterPreviewTest {

    private data class Tile(val w: Int, val h: Int, val rgb: ByteArray)

    private data class Shot(
        val key: String,
        val dist: Float,
        val eyeY: Float,
        val lookY: Float,
        val fovDeg: Float,
        val build: (Painter, PlacePlan) -> List<PaintedBatch>,
    )

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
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
        palette: MoodPalette,
        sandHex: Int,
        w: Int,
        h: Int,
        fovDeg: Float,
    ): Tile {
        val water = palette.water!!
        val sandLin = hexToLinear(sandHex)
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
        val bgRgb = FloatArray(3)

        for (py in 0 until h) {
            val ndy = (cy - (py + 0.5f)) / fScale
            val dirY = fy + ndy * uy
            val dirLen = sqrt(fx * fx + dirY * dirY + fz * fz).coerceAtLeast(1e-6f)
            water.at((dirY / dirLen).coerceIn(-1f, 1f), bgRgb)
            val wr = Painter.linear(bgRgb[0])
            val wg = Painter.linear(bgRgb[1])
            val wb = Painter.linear(bgRgb[2])
            val row = py * w
            if (dirY < -1e-4f && eye[1] > 0f) {
                val tPlane = -eye[1] / dirY
                val fog = smoothstep(4f, 34f, tPlane) * 0.90f
                val gr = Painter.mix(sandLin[0], wr, fog)
                val gg = Painter.mix(sandLin[1], wg, fog)
                val gb = Painter.mix(sandLin[2], wb, fog)
                for (px in 0 until w) {
                    val o = (row + px) * 3
                    lin[o] = gr; lin[o + 1] = gg; lin[o + 2] = gb
                }
            } else {
                for (px in 0 until w) {
                    val o = (row + px) * 3
                    lin[o] = wr; lin[o + 1] = wg; lin[o + 2] = wb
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
                        val alpha = w0 * b.colors[c0 + 3] + w1 * b.colors[c1 + 3] + w2 * b.colors[c2 + 3]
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
        val pad = 4
        val w = cCount * tw + (cCount + 1) * pad
        val h = rCount * th + (rCount + 1) * pad
        val rgb = ByteArray(w * h * 3) { 26.toByte() }
        for (r in 0 until rCount) for (c in 0 until cCount) {
            val t = rows[r][c]
            val ox = pad + c * (tw + pad); val oy = pad + r * (th + pad)
            for (y in 0 until th) {
                System.arraycopy(t.rgb, y * tw * 3, rgb, ((oy + y) * w + ox) * 3, tw * 3)
            }
        }
        writePng(out, w, h, rgb)
    }

    private fun placeItems(
        painter: Painter,
        palette: MoodPalette,
        items: List<Triple<WorldItem, Int, Int>>, // item, variant, level
        seed: Long = 101L,
    ): List<PaintedBatch> {
        val out = Batches()
        for ((idx, spec) in items.withIndex()) {
            val (item, variant, level) = spec
            val itemSeed = seed + idx * 97L + variant * 31L
            val placed = Placed(item, variant, idx * 3.7f, itemSeed, idx).also { it.level = level }
            val mesh = WorldKit.build(item.kind, variant, level, itemSeed, WorldHabitat.SEA)
            Placer(placed, painter, palette, out, composed = true).add(mesh)
        }
        return out.build()
    }

    private fun placeMoverInstances(
        painter: Painter,
        kind: WorldKind,
        level: Int,
        poses: List<WorldItem>,
    ): List<PaintedBatch> {
        val mesh = WorldKit.build(kind, 0, level, 77L, WorldHabitat.SEA)
        val out = ArrayList<PaintedBatch>()
        for (piece in mesh.pieces) {
            val m = piece.mesh
            val b = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = piece.clear, twoSided = !piece.clear)
            val viewer = floatArrayOf(0f, 1.6f, 0f)
            for (item in poses) {
                val c = cos(item.yaw); val s = sin(item.yaw); val k = item.scale
                val pos = FloatArray(m.positions.size)
                val nrm = FloatArray(m.normals.size)
                for (i in pos.indices step 3) {
                    pos[i] = (m.positions[i] * c + m.positions[i + 2] * s) * k + item.x
                    pos[i + 1] = m.positions[i + 1] * k + item.y
                    pos[i + 2] = (m.positions[i + 2] * c - m.positions[i] * s) * k + item.z
                    nrm[i] = m.normals[i] * c + m.normals[i + 2] * s
                    nrm[i + 1] = m.normals[i + 1]
                    nrm[i + 2] = m.normals[i + 2] * c - m.normals[i] * s
                }
                val paint = painter.paint(pos, nrm, piece.pigment, viewer, m.positions, piece.brush)
                b.addMetric(pos, nrm, m.indices, paint)
            }
            b.build()?.let { out.add(it) }
        }
        return out
    }

    @Test
    fun renderUnderwaterSheetAndCheckBudgets() {
        val outDir = File(System.getProperty("iw93c.out") ?: "build/paint-preview/iw93c")
        val defaultTag = if (File(outDir, "before.png").exists()) "after" else "before"
        val tag = System.getProperty("iw93c.tag") ?: defaultTag
        val palette = MoodPalette.SEA_NOON
        val plan = PlacePlan.of(2026L, Mood.NOON)
        val painter = Painter(palette, deep = true, ground = dev.inkweaver.app.form.Ground.SAND, light = plan.lightDir)
        val sandHex = 0x5c8c88

        // Log baseline triangles & batches for all sea fixtures and every marine kind at every LOD.
        println("=== IW-93c BUDGET ($tag) ===")
        for (name in SEA) {
            val d = design(name)
            val w = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)
            println("fixture %-8s tris=%6d batches=%2d movers=%2d".format(name, w.triangles, w.batchCount, w.movers.sumOf { it.items.size }))
            assertTrue("$name over triangle limit", w.triangles <= w.limit)
        }
        val marineKinds = listOf(
            WorldKind.KELP, WorldKind.SEA_GRASS, WorldKind.SEAWEED,
            WorldKind.CORAL, WorldKind.SEA_FAN, WorldKind.PLATE_CORAL,
            WorldKind.ROCK, WorldKind.REEF_ARCH, WorldKind.TUBE_SPONGE, WorldKind.COLUMN, WorldKind.GIANT_CLAM,
            WorldKind.SMALL_FISH, WorldKind.STRIPED_FISH, WorldKind.KOI,
        )
        for (k in marineKinds) {
            val tris = (0..WorldKit.COARSEST).map { lvl ->
                WorldKit.build(k, 0, lvl, 101L, WorldHabitat.SEA).triangles
            }
            println("kind %-13s tris L0..L3 = %s".format(k.name, tris.joinToString("/")))
        }

        val shots = listOf(
            // Row 1: Kelp variants (level 0 near & level 2 far)
            Shot("kelp-0", 7.0f, 1.6f, 2.0f, 44f) { p, _ ->
                placeItems(p, palette, listOf(Triple(WorldItem(WorldKind.KELP, 0f, 0f, -7f, 0.2f, 1.15f), 0, 0)), 301L)
            },
            Shot("kelp-1", 7.0f, 1.6f, 2.0f, 44f) { p, _ ->
                placeItems(p, palette, listOf(Triple(WorldItem(WorldKind.KELP, 0f, 0f, -7f, -0.15f, 1.15f), 1, 0)), 307L)
            },
            Shot("kelp-2", 7.0f, 1.6f, 2.0f, 44f) { p, _ ->
                placeItems(p, palette, listOf(Triple(WorldItem(WorldKind.KELP, 0f, 0f, -7f, 0.1f, 1.15f), 2, 0)), 313L)
            },
            Shot("kelp-lod2", 9.0f, 1.6f, 2.0f, 44f) { p, _ ->
                placeItems(
                    p, palette,
                    listOf(
                        Triple(WorldItem(WorldKind.KELP, -1.4f, 0f, -9f, 0.1f, 1.1f), 0, 2),
                        Triple(WorldItem(WorldKind.KELP, 0.0f, 0f, -9f, -0.2f, 1.1f), 1, 2),
                        Triple(WorldItem(WorldKind.KELP, 1.4f, 0f, -9f, 0.25f, 1.1f), 2, 2),
                    ),
                    319L,
                )
            },
            // Row 2: Corals in groups + Reef rocks with growth
            Shot("coral-group-0", 4.6f, 1.6f, 0.95f, 40f) { p, _ ->
                placeItems(
                    p, palette,
                    listOf(
                        Triple(WorldItem(WorldKind.CORAL, 0f, 0f, -4.6f, 0.3f, 1.15f), 0, 0),
                        Triple(WorldItem(WorldKind.SEA_FAN, -1.0f, 0f, -5.0f, 0.5f, 1.0f), 0, 0),
                        Triple(WorldItem(WorldKind.PLATE_CORAL, 1.05f, 0f, -4.9f, -0.4f, 0.95f), 0, 0),
                    ),
                    401L,
                )
            },
            Shot("coral-group-1", 4.6f, 1.6f, 0.95f, 40f) { p, _ ->
                placeItems(
                    p, palette,
                    listOf(
                        Triple(WorldItem(WorldKind.CORAL, 0f, 0f, -4.6f, 1.1f, 1.15f), 1, 0),
                        Triple(WorldItem(WorldKind.TUBE_SPONGE, -0.95f, 0f, -4.8f, 0.2f, 1.05f), 1, 0),
                        Triple(WorldItem(WorldKind.CORAL, 0.95f, 0f, -5.1f, -0.8f, 0.9f), 2, 0),
                    ),
                    419L,
                )
            },
            Shot("rock-pierced", 5.2f, 1.6f, 1.0f, 42f) { p, _ ->
                placeItems(
                    p, palette,
                    listOf(
                        Triple(WorldItem(WorldKind.ROCK, -0.95f, -0.1f, -5.2f, 0.25f, 1.05f), 0, 0),
                        Triple(WorldItem(WorldKind.ROCK, 1.05f, -0.1f, -5.4f, -0.35f, 1.0f), 1, 0),
                    ),
                    503L,
                )
            },
            Shot("reef-arch", 9.0f, 1.6f, 1.8f, 46f) { p, _ ->
                placeItems(
                    p, palette,
                    listOf(Triple(WorldItem(WorldKind.REEF_ARCH, 0f, 0f, -9.0f, 0.15f, 1.5f), 0, 0)),
                    521L,
                )
            },
            // Row 3: Fish swarms at 10 m, fish close-up (small, striped, koi), and sea plants/column
            Shot("swarm-10m", 10.0f, 1.6f, 1.7f, 38f) { p, _ ->
                val schoolA = listOf(
                    WorldItem(WorldKind.SMALL_FISH, -1.8f, 1.8f, -10.0f, 1.25f, 1.1f),
                    WorldItem(WorldKind.SMALL_FISH, -1.1f, 2.05f, -9.6f, 1.32f, 1.0f),
                    WorldItem(WorldKind.SMALL_FISH, -0.4f, 1.65f, -10.3f, 1.20f, 1.15f),
                    WorldItem(WorldKind.SMALL_FISH, 0.2f, 1.95f, -9.8f, 1.28f, 0.95f),
                    WorldItem(WorldKind.SMALL_FISH, 0.9f, 1.55f, -10.1f, 1.24f, 1.05f),
                    WorldItem(WorldKind.SMALL_FISH, -0.7f, 1.35f, -9.5f, 1.30f, 0.9f),
                    WorldItem(WorldKind.SMALL_FISH, 1.5f, 1.85f, -10.4f, 1.22f, 1.1f),
                )
                val schoolB = listOf(
                    WorldItem(WorldKind.STRIPED_FISH, -1.3f, 0.95f, -9.7f, -1.25f, 1.1f),
                    WorldItem(WorldKind.STRIPED_FISH, -0.3f, 1.15f, -10.2f, -1.20f, 1.05f),
                    WorldItem(WorldKind.STRIPED_FISH, 0.6f, 0.85f, -9.8f, -1.28f, 1.0f),
                    WorldItem(WorldKind.STRIPED_FISH, 1.4f, 1.10f, -10.0f, -1.22f, 1.15f),
                )
                placeMoverInstances(p, WorldKind.SMALL_FISH, 1, schoolA) +
                    placeMoverInstances(p, WorldKind.STRIPED_FISH, 1, schoolB)
            },
            Shot("fish-close-side", 2.2f, 1.6f, 1.55f, 36f) { p, _ ->
                placeMoverInstances(p, WorldKind.SMALL_FISH, 0, listOf(WorldItem(WorldKind.SMALL_FISH, -0.55f, 1.82f, -2.2f, 1.48f, 1.2f))) +
                    placeMoverInstances(p, WorldKind.STRIPED_FISH, 0, listOf(WorldItem(WorldKind.STRIPED_FISH, 0.05f, 1.52f, -2.2f, 1.48f, 1.15f))) +
                    placeMoverInstances(p, WorldKind.KOI, 0, listOf(WorldItem(WorldKind.KOI, 0.45f, 1.25f, -2.35f, 1.48f, 1.0f)))
            },
            Shot("fish-close-top3q", 2.1f, 2.25f, 1.55f, 38f) { p, _ ->
                placeMoverInstances(p, WorldKind.SMALL_FISH, 0, listOf(WorldItem(WorldKind.SMALL_FISH, -0.45f, 1.75f, -2.1f, 0.85f, 1.2f))) +
                    placeMoverInstances(p, WorldKind.STRIPED_FISH, 0, listOf(WorldItem(WorldKind.STRIPED_FISH, 0.10f, 1.55f, -2.1f, 0.85f, 1.15f))) +
                    placeMoverInstances(p, WorldKind.KOI, 0, listOf(WorldItem(WorldKind.KOI, 0.35f, 1.30f, -2.25f, 0.85f, 1.0f)))
            },
            Shot("seabed-and-column", 4.5f, 1.6f, 1.0f, 42f) { p, _ ->
                placeItems(
                    p, palette,
                    listOf(
                        Triple(WorldItem(WorldKind.COLUMN, -0.8f, 0f, -4.5f, 0.3f, 0.9f), 0, 0),
                        Triple(WorldItem(WorldKind.SEAWEED, 0.3f, 0f, -4.0f, 0.1f, 1.1f), 0, 0),
                        Triple(WorldItem(WorldKind.SEA_GRASS, 1.0f, 0f, -4.2f, 0.0f, 1.1f), 0, 0),
                    ),
                    607L,
                )
            },
        )

        val tiles = shots.map { s ->
            val batches = s.build(painter, plan)
            render(batches, floatArrayOf(0f, s.eyeY, 0f), floatArrayOf(0f, s.lookY, -s.dist), palette, sandHex, 320, 240, s.fovDeg)
        }
        val rows = tiles.chunked(4)
        val outPng = File(outDir, "$tag.png")
        stitch(rows, outPng)
        println("Wrote underwater sheet: ${outPng.path}")
        assertTrue(outPng.exists() && outPng.length() > 1000L)
    }

    @Test
    fun underwaterLightFollowsPlacePlanAcrossSeeds() {
        val palette = MoodPalette.SEA_NOON
        for (seed in listOf(11L, 42L, 107L, 313L, 887L, 1999L)) {
            val plan = PlacePlan.of(seed, Mood.NOON)
            val flipped = plan.copy(lightDir = floatArrayOf(-plan.lightDir[0], plan.lightDir[1], plan.lightDir[2]))
            val p1 = Painter(palette, deep = true, ground = dev.inkweaver.app.form.Ground.SAND, light = plan.lightDir)
            val p2 = Painter(palette, deep = true, ground = dev.inkweaver.app.form.Ground.SAND, light = flipped.lightDir)

            // Check both kelp foliage and reef rock solids respond to PlacePlan's light side.
            for (kind in listOf(WorldKind.KELP, WorldKind.CORAL, WorldKind.ROCK)) {
                val item = WorldItem(kind, 0f, 0f, -6f, 0f, 1f)
                val b1 = placeItems(p1, palette, listOf(Triple(item, (seed % 3).toInt(), 0)), seed)
                val b2 = placeItems(p2, palette, listOf(Triple(item, (seed % 3).toInt(), 0)), seed)
                fun sunSideLuma(batches: List<PaintedBatch>, lx: Float): Double {
                    var sum = 0.0; var n = 0
                    for (b in batches) if (b.texture == PaintTexture.GRAIN) {
                        for (i in 0 until b.positions.size / 3) {
                            if (b.positions[i * 3] * lx > 0.05f) {
                                sum += b.colors[i * 4] + b.colors[i * 4 + 1] + b.colors[i * 4 + 2]
                                n++
                            }
                        }
                    }
                    return if (n > 0) sum / n else 0.0
                }
                val lit = sunSideLuma(b1, plan.lightDir[0])
                val dark = sunSideLuma(b2, plan.lightDir[0])
                assertTrue("$kind seed=$seed lit=$lit should exceed flipped=$dark", lit > dark)
            }
        }
    }

    @Test
    fun underwaterKindsHoldInvariantsAcrossRandomSeeds() {
        val kinds = listOf(WorldKind.KELP, WorldKind.CORAL, WorldKind.SEA_FAN, WorldKind.PLATE_CORAL, WorldKind.ROCK, WorldKind.REEF_ARCH, WorldKind.TUBE_SPONGE)
        for (seed in listOf(17L, 83L, 251L, 719L, 1423L, 5003L)) {
            for (k in kinds) {
                val v = (seed % WorldKit.variants(k)).toInt()
                var last = Int.MAX_VALUE
                for (lvl in 0..WorldKit.COARSEST) {
                    val m = WorldKit.build(k, v, lvl, seed, WorldHabitat.SEA)
                    assertTrue("$k seed=$seed L$lvl tris=${m.triangles} > prev=$last", m.triangles <= last)
                    last = m.triangles
                }
                assertTrue("$k seed=$seed L3=$last > 520", last <= 520)
            }
        }
    }
}
