package dev.inkweaver.app.look

import dev.inkweaver.app.content.SealKind
import dev.inkweaver.app.content.SealMesh
import dev.inkweaver.app.content.SealModels
import dev.inkweaver.app.content.SealSet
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
        val x = (u * side).toInt().coerceIn(0, side - 1)
        val y = ((1f - v) * side).toInt().coerceIn(0, side - 1)
        linear(px[y * side + x], out)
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

    private fun near(set: SealSet, kind: SealKind, w: Int, h: Int, fov: Float): Picture {
        val model = SealModels.seal(set, kind)
        val r = view(w, h, fov)
        r.draw(batch(model.mesh), sampler(model.texture, SealModels.TEXTURE_PX))
        return r.picture()
    }

    @Test
    fun `every seal is within its budget, its size and the texture`() {
        for (set in SealSet.entries) for (kind in SealKind.entries) {
            val mesh = SealModels.seal(set, kind).mesh
            val triangles = mesh.indices.size / 3
            val (x, y) = (0..1).map { axis -> (0 until mesh.positions.size / 3).map { mesh.positions[it * 3 + axis] } }
            println("$set $kind: $triangles triangles, ${(x.max() - x.min()) * 100} cm wide, ${y.max() * 100} cm high")
            assertTrue("$set $kind has $triangles triangles", triangles <= SealModels.MAX_TRIANGLES)
            assertTrue("$set $kind is ${x.max() - x.min()} wide", x.max() - x.min() in 0.048f..0.068f)
            assertTrue("$set $kind is ${y.max()} high", y.max() in 0.09f..0.115f)
            assertTrue(mesh.uvs.all { it in 0f..1f })
        }
    }

    /** Six times the volume a closed surface holds. */
    private fun volume(mesh: SealMesh): Double = (0 until mesh.indices.size / 3).sumOf { t ->
        val p = Array(3) { k -> DoubleArray(3) { mesh.positions[mesh.indices[t * 3 + k] * 3 + it].toDouble() } }
        val (a, b, c) = p
        a[0] * (b[1] * c[2] - b[2] * c[1]) - a[1] * (b[0] * c[2] - b[2] * c[0]) + a[2] * (b[0] * c[1] - b[1] * c[0])
    }

    @Test
    fun `the pieces of the jade seal fit together and the cracks grow`() {
        for (set in SealSet.entries) {
            val pieces = SealModels.shards(set)
            assertTrue("$set breaks into ${pieces.size}", pieces.size in 14..20)
            // Together they hold what the whole seal holds: no gap and nothing twice.
            val whole = volume(SealModels.seal(set, SealKind.SECOND).mesh)
            val parts = pieces.sumOf { volume(it.mesh) }
            assertEquals("$set body and pieces: whole $whole parts $parts", whole, parts, abs(whole) * 0.01)
            val grown = listOf(0f, 0.25f, 0.5f, 1f).map { SealModels.cracks(set, it).indices.size }
            assertTrue("$set cracks $grown", grown[0] == 0 && grown[1] > 0 && grown[2] > grown[1] && grown[3] > grown[2])
        }
    }

    @Test
    fun `the choice is drawn`() {
        val w = 420
        val heights = listOf(330, 520, 520, 210, 520)
        val all = Picture(w * 3 + 16, heights.sum() + 4 * 8)
        for ((column, set) in SealSet.entries.withIndex()) {
            val x = column * (w + 8)
            var y = 0
            fun place(picture: Picture) { all.put(picture, x, y); y += picture.h + 8 }
            val pair = view(w, heights[0], 17f)
            for (kind in SealKind.entries) {
                val model = SealModels.seal(set, kind)
                pair.draw(batch(model.mesh, dx = if (kind == SealKind.FIRST) -0.045f else 0.045f), sampler(model.texture, SealModels.TEXTURE_PX))
            }
            place(pair.picture())
            place(near(set, SealKind.FIRST, w, heights[1], 16f))
            place(near(set, SealKind.SECOND, w, heights[2], 16f))
            place(marks(w, heights[3]))
            val broken = view(w, heights[4], 26f)
            val model = SealModels.seal(set, SealKind.SECOND)
            broken.draw(batch(model.mesh, dx = -0.058f), sampler(model.texture, SealModels.TEXTURE_PX))
            broken.draw(batch(SealModels.cracks(set, 1f), dx = -0.058f, rgb = floatArrayOf(1f, 0.93f, 0.65f)), null)
            // Beside it the pieces, a little apart.
            for (piece in SealModels.shards(set)) {
                val c = piece.centre
                broken.draw(batch(piece.mesh, 0.045f + c[0] * 1.3f, (c[1] - 0.05f) * 0.55f + 0.028f, c[2] * 1.3f), sampler(model.texture, SealModels.TEXTURE_PX))
            }
            place(broken.picture())
        }
        val dir = File("build/seal-look").apply { mkdirs() }
        writePng(File(dir, "choice.png"), all)
    }

    /** The two prints side by side on paper. */
    private fun marks(w: Int, h: Int): Picture {
        val out = Picture(w, h)
        val side = 170
        val prints = SealKind.entries.map { SealModels.mark(it, side) }
        val paper = intArrayOf(0xe9, 0xdf, 0xc8)
        for (y in 0 until h) for (x in 0 until w) {
            val i = if (x < w / 2) 0 else 1
            val px = x - i * (w / 2) - (w / 2 - side) / 2
            val py = y - (h - side) / 2
            val ink = if (px in 0 until side && py in 0 until side) prints[i][py * side + px] else 0
            val a = (ink ushr 24) / 255f
            for (c in 0 until 3) out.rgb[(y * w + x) * 3 + c] = (paper[c] + ((ink shr (16 - c * 8) and 255) - paper[c]) * a).toInt().toByte()
        }
        return out
    }
}
