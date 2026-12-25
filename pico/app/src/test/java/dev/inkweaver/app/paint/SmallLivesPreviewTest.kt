package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.WorldItem
import dev.inkweaver.app.form.WorldKind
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
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline before-beside-after mesh preview renderer and geometry/budget checks for IW-93d small lives & caravan.
 * Renders the app's own [PaintedBatch] meshes with their own vertex colours lit by [PlacePlan].
 * Captures baseline tiles when `/tmp/iw93d_before_capture` exists, and writes contact sheets
 * into `/tmp/iw93d_preview` whenever that folder exists.
 */
class SmallLivesPreviewTest {

    private data class Tile(val w: Int, val h: Int, val rgb: ByteArray)

    private fun linearToSrgbByte(c: Float): Int =
        (c.coerceIn(0f, 1f).pow(1f / 2.2f) * 255f + 0.5f).toInt().coerceIn(0, 255)

    private fun render(
        batches: List<PaintedBatch>,
        eye: FloatArray,
        target: FloatArray,
        bgHex: Int,
        w: Int = 300,
        h: Int = 220,
        fovDeg: Float = 36f,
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
                        if (silhouette) {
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

    /** Places a standing item using [Placer] and [PlacePlan] light, identical to [PaintedWorld]. */
    private fun placeStill(
        kind: WorldKind, variant: Int, scale: Float, palette: MoodPalette, plan: PlacePlan,
        x: Float = 0f, y: Float = 0f, z: Float = 0f, yaw: Float = 0f,
        level: Int = 0,
        seed: Long = variant.toLong() * 9973L + kind.ordinal * 131L + 7L,
    ): List<PaintedBatch> {
        val habitat = if (palette.name.startsWith("DESERT_")) WorldHabitat.DESERT else WorldHabitat.LAND
        val ground = if (habitat == WorldHabitat.DESERT) Ground.SAND else Ground.GRASS
        val painter = Painter(palette, deep = true, ground = ground, light = plan.lightDir)
        val out = Batches()
        val placed = Placed(WorldItem(kind, x, y, z, yaw, scale), variant, variant * 7.3f, seed)
        Placer(placed, painter, palette, out, composed = true).add(WorldKit.build(kind, variant, level, seed, habitat))
        return out.build()
    }

    /** Paints a mover the same way [PaintedWorld.assemble] does, then transforms to world pose. */
    private fun placeMover(
        kind: WorldKind, scale: Float, palette: MoodPalette, plan: PlacePlan,
        x: Float = 0f, y: Float = 0f, z: Float = 0f, yaw: Float = 0f,
        level: Int = 0,
        seed: Long = kind.ordinal * 131L + 7L,
    ): List<PaintedBatch> {
        val painter = Painter(palette, deep = true, ground = Ground.GRASS, light = plan.lightDir)
        val mesh = WorldKit.build(kind, 0, level, seed, WorldHabitat.LAND)
        val clear = mesh.pieces.any { it.clear }
        val home = floatArrayOf(0f, 1.6f, 7f)
        val buf = BatchBuffer(PaintTexture.GRAIN, PaintLayer.MIDDLE, transparent = clear, twoSided = !clear && kind != WorldKind.LANTERN)
        val c = cos(yaw); val s = sin(yaw)
        for (piece in mesh.pieces) {
            val m = piece.mesh
            val paint = painter.paint(m.positions, m.normals, piece.pigment, home, brush = piece.brush)
            if (piece.clear) rim(m.positions, m.normals, paint, home)
            val worldPos = FloatArray(m.positions.size)
            for (i in worldPos.indices step 3) {
                worldPos[i] = (m.positions[i] * c + m.positions[i + 2] * s) * scale + x
                worldPos[i + 1] = m.positions[i + 1] * scale + y
                worldPos[i + 2] = (m.positions[i + 2] * c - m.positions[i] * s) * scale + z
            }
            buf.addMetric(worldPos, m.normals, m.indices, paint)
        }
        return listOfNotNull(buf.build())
    }

    private data class SceneSpec(
        val key: String,
        val bgHex: Int,
        val eyeA: FloatArray,
        val targetA: FloatArray,
        val fovA: Float,
        val eyeB: FloatArray,
        val targetB: FloatArray,
        val fovB: Float,
        val batches: List<PaintedBatch>,
    )

    @Test
    fun renderAndCheckSmallLivesAndCaravan() {
        // Print exact triangle counts at levels 0..3 for every kind in scope.
        val scoped = listOf(
            WorldKind.CRANE, WorldKind.BUTTERFLY, WorldKind.DRAGONFLY, WorldKind.SONGBIRD, WorldKind.LANTERN,
            WorldKind.CAMEL, WorldKind.CART, WorldKind.BANNER, WorldKind.BUNDLE, WorldKind.CAMPFIRE,
        )
        for (kind in scoped) {
            for (v in 0 until WorldKit.variants(kind)) {
                val counts = (0..WorldKit.COARSEST).map { lvl -> WorldKit.build(kind, v, lvl).triangles }
                println("IW93D_TRIS $kind v$v = $counts")
                for (i in 1 until counts.size) {
                    assertTrue("$kind v$v LOD $i (${counts[i]}) > LOD ${i - 1} (${counts[i - 1]})", counts[i] <= counts[i - 1])
                }
            }
        }

        // Capture / render before-beside-after sheet from standing eye height (y = 1.6 m).
        val planDawn = PlacePlan.of(107L, Mood.DAWN)
        val planDusk = PlacePlan.of(211L, Mood.DUSK)
        val planDesert = PlacePlan.of(307L, Mood.DAWN)

        val scenes = listOf(
            // 1. Sky cranes at ~10 m (looking up from standing eye height 1.6 m toward gliding pair).
            SceneSpec(
                key = "crane_sky",
                bgHex = MoodPalette.DAWN.top,
                eyeA = floatArrayOf(0f, 1.6f, 9.5f),
                targetA = floatArrayOf(0f, 4.3f, 0f),
                fovA = 20f,
                eyeB = floatArrayOf(6.8f, 1.6f, 6.8f),
                targetB = floatArrayOf(0f, 4.3f, 0f),
                fovB = 22f,
                batches = placeMover(WorldKind.CRANE, 1.0f, MoodPalette.DAWN, planDawn, x = -0.55f, y = 4.4f, z = 0.2f, yaw = 0.75f) +
                    placeMover(WorldKind.CRANE, 0.88f, MoodPalette.DAWN, planDawn, x = 0.95f, y = 4.0f, z = -0.8f, yaw = 0.55f),
            ),
            // 2. Butterfly & dragonfly near the person (~1.6 m away at standing eye height).
            SceneSpec(
                key = "butterfly_dragonfly",
                bgHex = MoodPalette.DAWN.paper,
                eyeA = floatArrayOf(0f, 1.6f, 1.15f),
                targetA = floatArrayOf(0f, 1.38f, 0f),
                fovA = 24f,
                eyeB = floatArrayOf(0.85f, 1.72f, 0.78f),
                targetB = floatArrayOf(0f, 1.38f, 0f),
                fovB = 24f,
                batches = placeMover(WorldKind.BUTTERFLY, 1.25f, MoodPalette.DAWN, planDawn, x = -0.18f, y = 1.40f, z = 0f, yaw = 0.5f) +
                    placeMover(WorldKind.DRAGONFLY, 1.25f, MoodPalette.DAWN, planDawn, x = 0.20f, y = 1.36f, z = 0.04f, yaw = -0.65f),
            ),
            // 3. Songbird perched (~1.5 m) and sky lantern floating (~3.5 m).
            SceneSpec(
                key = "songbird_lantern",
                bgHex = MoodPalette.DUSK.paper,
                eyeA = floatArrayOf(0f, 1.6f, 1.65f),
                targetA = floatArrayOf(0f, 1.42f, 0f),
                fovA = 26f,
                eyeB = floatArrayOf(1.15f, 1.6f, 1.15f),
                targetB = floatArrayOf(0f, 1.42f, 0f),
                fovB = 26f,
                batches = placeMover(WorldKind.SONGBIRD, 1.3f, MoodPalette.DUSK, planDusk, x = -0.26f, y = 1.28f, z = 0.1f, yaw = 0.85f) +
                    placeMover(WorldKind.LANTERN, 0.78f, MoodPalette.DUSK, planDusk, x = 0.28f, y = 1.56f, z = -0.2f, yaw = 0.3f),
            ),
            // 4. Caravan camels (standing loaded v1 + resting v0) at ~10 m from standing eye height.
            SceneSpec(
                key = "caravan_camels",
                bgHex = MoodPalette.DESERT_DAWN.paper,
                eyeA = floatArrayOf(0f, 1.6f, 10.0f),
                targetA = floatArrayOf(0f, 1.15f, 0f),
                fovA = 26f,
                eyeB = floatArrayOf(6.8f, 1.6f, 7.2f),
                targetB = floatArrayOf(0f, 1.15f, 0f),
                fovB = 26f,
                batches = placeStill(WorldKind.CAMEL, 1, 1.05f, MoodPalette.DESERT_DAWN, planDesert, x = -1.25f, z = -0.2f, yaw = 0.22f) +
                    placeStill(WorldKind.CAMEL, 0, 1.0f, MoodPalette.DESERT_DAWN, planDesert, x = 1.45f, z = 0.25f, yaw = -0.35f),
            ),
            // 5. Caravan camp (cart, banners, bundle, campfire) at ~10 m from standing eye height.
            SceneSpec(
                key = "caravan_camp",
                bgHex = MoodPalette.DESERT_DAWN.paper,
                eyeA = floatArrayOf(0f, 1.6f, 10.0f),
                targetA = floatArrayOf(0f, 1.25f, 0f),
                fovA = 28f,
                eyeB = floatArrayOf(6.6f, 1.6f, 7.4f),
                targetB = floatArrayOf(0f, 1.25f, 0f),
                fovB = 28f,
                batches = placeStill(WorldKind.CART, 0, 1.05f, MoodPalette.DESERT_DAWN, planDesert, x = -1.75f, z = -0.25f, yaw = 0.35f) +
                    placeStill(WorldKind.BANNER, 0, 1.0f, MoodPalette.DESERT_DAWN, planDesert, x = 0.05f, z = -0.85f, yaw = 0.1f) +
                    placeStill(WorldKind.BANNER, 1, 0.95f, MoodPalette.DESERT_DAWN, planDesert, x = 1.95f, z = -0.65f, yaw = -0.2f) +
                    placeStill(WorldKind.BUNDLE, 0, 1.05f, MoodPalette.DESERT_DAWN, planDesert, x = 0.35f, z = 0.85f, yaw = 0.4f) +
                    placeStill(WorldKind.CAMPFIRE, 0, 1.15f, MoodPalette.DESERT_DAWN, planDesert, x = 1.45f, z = 0.85f, yaw = 0f),
            ),
        )

        val captureDir = File("/tmp/iw93d_before_capture")
        val beforeDir = File("/tmp/iw93d_before")
        val previewDir = File("/tmp/iw93d_preview")
        val doCapture = captureDir.exists()
        val doPreview = previewDir.exists()
        val w = 300; val h = 210
        val rows = ArrayList<List<Tile>>()
        for (sc in scenes) {
            assertTrue("${sc.key} produced empty batches", sc.batches.isNotEmpty())
            if (!doCapture && !doPreview) continue
            val afterA = render(sc.batches, sc.eyeA, sc.targetA, sc.bgHex, w, h, sc.fovA)
            val afterB = render(sc.batches, sc.eyeB, sc.targetB, sc.bgHex, w, h, sc.fovB)
            if (doCapture) {
                saveRaw(beforeDir, "${sc.key}_a", afterA)
                saveRaw(beforeDir, "${sc.key}_b", afterB)
            }
            if (doPreview) {
                val silA = render(sc.batches, sc.eyeA, sc.targetA, 0xF7F4EC, w, h, sc.fovA, silhouette = true)
                val befA = loadRaw(beforeDir, "${sc.key}_a", w, h) ?: afterA
                val befB = loadRaw(beforeDir, "${sc.key}_b", w, h) ?: afterB
                rows += listOf(befA, afterA, silA, befB, afterB)
            }
        }
        if (doPreview && rows.isNotEmpty()) {
            stitch(rows, File(previewDir, "before-after.png"))
        }
    }
}
