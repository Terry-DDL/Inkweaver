package dev.inkweaver.app.look

import dev.inkweaver.app.content.SealKind
import dev.inkweaver.app.content.SealMesh
import dev.inkweaver.app.content.SealModels
import dev.inkweaver.app.paint.PaintLayer
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedBatch
import dev.inkweaver.app.paint.WorldLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class SealPicturesTest {
    private fun linear(argb: Int, out: FloatArray) {
        for (c in 0 until 3) out[c] = WorldLight.srgbToLinear((argb shr (16 - c * 8) and 255) / 255f)
        out[3] = (argb ushr 24) / 255f
    }

    /** v = 0 is the bottom row, as on the headset. */
    private fun sampler(px: IntArray, side: Int): (Float, Float, FloatArray) -> Unit = { u, v, out ->
        // Smoothed between texels, as the headset does.
        val x = (u * side - 0.5f).coerceIn(0f, side - 1.001f)
        val y = ((1f - v) * side - 0.5f).coerceIn(0f, side - 1.001f)
        val i = x.toInt()
        val j = y.toInt()
        val corner = FloatArray(4)
        out.fill(0f)
        for (k in 0 until 4) {
            linear(px[(j + k / 2) * side + i + k % 2], corner)
            val wx = if (k % 2 == 0) 1f - (x - i) else x - i
            val wy = if (k / 2 == 0) 1f - (y - j) else y - j
            for (c in 0 until 4) out[c] += corner[c] * wx * wy
        }
    }

    private fun batch(mesh: SealMesh, dx: Float = 0f, dy: Float = 0f, dz: Float = 0f, rgb: FloatArray = floatArrayOf(1f, 1f, 1f)): PaintedBatch {
        val n = mesh.positions.size / 3
        val at = FloatArray(n * 3) { mesh.positions[it] + floatArrayOf(dx, dy, dz)[it % 3] }
        val colours = FloatArray(n * 4) { if (it % 4 == 3) 1f else rgb[it % 4] }
        return PaintedBatch(PaintTexture.SOLID, PaintLayer.entries.first(), at, mesh.uvs, colours, colours, mesh.indices)
    }

    private fun flat(y: Float, x: Float, z: Float, hx: Float, hz: Float, hex: Int): PaintedBatch {
        val c = FloatArray(4)
        linear(hex or (255 shl 24), c)
        val at = floatArrayOf(x - hx, y, z + hz, x + hx, y, z + hz, x + hx, y, z - hz, x - hx, y, z - hz)
        return batch(SealMesh(at, FloatArray(8), intArrayOf(0, 1, 2, 0, 2, 3)), rgb = c)
    }

    /** A seal's eye view: 50 cm away and above, over the desk and the paper in the day's light. */
    private fun view(w: Int, h: Int, fov: Float, aim: Float = 0.05f): Renderer {
        val r = Renderer(w, h, floatArrayOf(0f, aim + 0.21f, 0.455f), floatArrayOf(0f, aim, 0f), fov)
        r.sky(floatArrayOf(0.62f, 0.76f, 0.86f), floatArrayOf(0.86f, 0.89f, 0.86f), floatArrayOf(0.62f, 0.66f, 0.55f))
        r.draw(flat(-0.002f, 0f, -0.08f, 0.6f, 0.22f, 0x6b4a2e), null)
        r.draw(flat(-0.001f, 0f, -0.14f, 0.21f, 0.13f, 0xe9dfc8), null)
        return r
    }

    private fun near(kind: SealKind, w: Int, h: Int, fov: Float): Picture {
        val model = SealModels.seal(kind)
        val r = view(w, h, fov)
        r.draw(batch(model.mesh), sampler(model.texture, SealModels.TEXTURE_PX))
        return r.picture()
    }

    @Test
    fun `both seals stand equally high within their budget, size and texture`() {
        val high = SealKind.entries.map { kind ->
            val mesh = SealModels.mesh(kind)
            val triangles = mesh.indices.size / 3
            val (x, y) = (0..1).map { axis -> (0 until mesh.positions.size / 3).map { mesh.positions[it * 3 + axis] } }
            println("$kind: $triangles triangles, ${(x.max() - x.min()) * 100} cm wide, ${y.max() * 100} cm high")
            assertTrue("$kind has $triangles triangles", triangles <= SealModels.MAX_TRIANGLES)
            assertTrue("$kind is ${x.max() - x.min()} wide", x.max() - x.min() in 0.048f..0.068f)
            assertTrue(mesh.uvs.all { it in 0f..1f })
            y.max()
        }
        for (h in high) assertEquals(SealModels.HIGH_M, h, 0.002f)
    }

    /** Six times the volume a closed surface holds. */
    private fun volume(mesh: SealMesh): Double = (0 until mesh.indices.size / 3).sumOf { t ->
        val p = Array(3) { k -> DoubleArray(3) { mesh.positions[mesh.indices[t * 3 + k] * 3 + it].toDouble() } }
        val (a, b, c) = p
        a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])
    }

    @Test
    fun `the pieces of the jade seal fit together and the cracks grow`() {
        val pieces = SealModels.shards()
        assertTrue("breaks into ${pieces.size}", pieces.size in 14..20)
        // Together they hold what the whole seal holds: no gap and nothing twice.
        val whole = volume(SealModels.mesh(SealKind.SECOND))
        val parts = pieces.sumOf { volume(it.mesh) }
        assertEquals("body and pieces: whole $whole parts $parts", whole, parts, abs(whole) * 0.01)
        val grown = listOf(0f, 0.25f, 0.5f, 1f).map { SealModels.cracks(it).indices.size }
        assertTrue("cracks $grown", grown[0] == 0 && grown[1] > 0 && grown[2] > grown[1] && grown[3] > grown[2])
    }

    /** The pair, each near, the jade one cracked and broken, and the pair as it is seen from the seat. */
    @Test
    fun `the pair is drawn`() {
        val w = 520
        val all = Picture(w * 2 + 8, 420 + 640 + 520 + 420 + 3 * 8)
        val models = SealKind.entries.associateWith { SealModels.seal(it) }
        fun pairInto(r: Renderer, apart: Float): Picture {
            for ((kind, model) in models) {
                r.draw(batch(model.mesh, dx = if (kind == SealKind.FIRST) -apart else apart), sampler(model.texture, SealModels.TEXTURE_PX))
            }
            return r.picture()
        }
        all.put(pairInto(view(all.w, 420, 17f, 0.055f), 0.045f), 0, 0)
        for ((i, kind) in SealKind.entries.withIndex()) all.put(near(kind, w, 640, 15f), i * (w + 8), 428)
        val jade = models.getValue(SealKind.SECOND)
        val cracked = view(w, 520, 17f, 0.055f)
        cracked.draw(batch(jade.mesh), sampler(jade.texture, SealModels.TEXTURE_PX))
        cracked.draw(batch(SealModels.cracks(1f), rgb = floatArrayOf(1f, 0.93f, 0.65f)), null)
        all.put(cracked.picture(), 0, 1076)
        val broken = view(w, 520, 22f)
        for (piece in SealModels.shards()) {
            val c = piece.centre
            broken.draw(batch(piece.mesh, c[0] * 1.3f, (c[1] - 0.05f) * 0.55f + 0.028f, c[2] * 1.3f), sampler(jade.texture, SealModels.TEXTURE_PX))
        }
        all.put(broken.picture(), w + 8, 1076)
        // From the seat both are small: the view of a headset, some twenty pixels to a degree, then doubled.
        val seat = pairInto(view(all.w / 2, 210, 17f, 0.055f), 0.09f)
        val twice = Picture(all.w, 420)
        for (y in 0 until 420) for (x in 0 until seat.w * 2) {
            System.arraycopy(seat.rgb, (y / 2 * seat.w + x / 2) * 3, twice.rgb, (y * twice.w + x) * 3, 3)
        }
        all.put(twice, 0, 1604)
        val dir = File("build/seal-look").apply { mkdirs() }
        writePng(File(dir, "pair.png"), all)
    }
}
