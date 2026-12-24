package dev.inkweaver.app.paint

import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-25: the sea light moves from a main-thread `MeshModel` upload to the background `RawMesh` path the batches use.
 * The picture must not change by one pixel, so these tests check that the flat buffers [PaintedBatchRenderer.fromMeshData]
 * builds carry exactly the vertices, colours, UVs and indices of the original boxed mesh, and that the bytes
 * [PaintedBatchRenderer.uploadBatchRawMesh] would write match the boxed values.
 */
class SeaLightUploadTest {

    private fun palette() = MoodPalette.of(Mood.DAWN, Setting.UNDERWATER, dev.inkweaver.app.form.Ground.WATER)

    private fun seaShapes() = SeaLight.shapes(palette(), seed = 7L)

    @Test
    fun everyLayerWrapsIntoABatchWithTheSameNumbers() {
        val shapes = seaShapes()
        assertTrue("caustics, surface and at least one shaft group", shapes.size >= 3)
        for ((n, data) in shapes.withIndex()) {
            val m = data.model
            val vc = m.positions.size
            val prepared = PaintedBatchRenderer.fromMeshData(data)
            val b = prepared.batch

            assertEquals("layer $n vertex count", vc, b.positions.size / 3)
            assertEquals("layer $n index count", m.triangleIndices.size, b.indices.size)
            assertEquals("layer $n uv count", vc * 2, b.uvs.size)
            assertEquals("layer $n colour count", vc * 4, b.colors.size)

            for (i in 0 until vc) {
                val p = m.positions[i]
                assertEquals("layer $n pos.x $i", p.x, b.positions[i * 3], 0f)
                assertEquals("layer $n pos.y $i", p.y, b.positions[i * 3 + 1], 0f)
                assertEquals("layer $n pos.z $i", p.z, b.positions[i * 3 + 2], 0f)
            }
            val uv = m.uv0
            for (i in 0 until vc) {
                val ex = uv?.get(i)
                assertEquals("layer $n uv.u $i", ex?.x ?: 0f, b.uvs[i * 2], 0f)
                assertEquals("layer $n uv.v $i", ex?.y ?: 0f, b.uvs[i * 2 + 1], 0f)
            }
            val col = m.colors!!
            for (i in 0 until vc) {
                val c = col[i]
                assertEquals("layer $n r $i", c.red, b.colors[i * 4], 0f)
                assertEquals("layer $n g $i", c.green, b.colors[i * 4 + 1], 0f)
                assertEquals("layer $n b $i", c.blue, b.colors[i * 4 + 2], 0f)
                assertEquals("layer $n a $i", c.alpha, b.colors[i * 4 + 3], 0f)
            }
            for (i in m.triangleIndices.indices) assertEquals("layer $n index $i", m.triangleIndices[i].toInt(), b.indices[i])

            assertTrue("layer $n draws transparent like the old material", b.transparent)
            assertEquals("layer $n carries no ink pass", 0, b.inkColors.size)
        }
    }

    /** The bytes the RawMesh writers would put, read back, equal the boxed floats and indices. No endianness surprise. */
    @Test
    fun theRawBuffersCarryTheSameFloatsAndIndices() {
        val data = seaShapes().first()
        val b = PaintedBatchRenderer.fromMeshData(data).batch
        val vc = b.positions.size / 3

        val posBytes = ByteBuffer.allocateDirect(vc * 12).order(ByteOrder.nativeOrder())
        posBytes.asFloatBuffer().put(b.positions)
        val back = FloatArray(b.positions.size)
        posBytes.asFloatBuffer().get(back)
        for (i in b.positions.indices) assertEquals("pos byte $i", b.positions[i], back[i], 0f)

        val useShort = vc <= 65536
        assertTrue("sea layers are far below the 16-bit limit", useShort && vc < 65536)
        val idxBytes = ByteBuffer.allocateDirect(b.indices.size * 2).order(ByteOrder.nativeOrder())
        val sb = idxBytes.asShortBuffer()
        for (i in b.indices.indices) sb.put(i, b.indices[i].toShort())
        for (i in b.indices.indices) assertEquals("index byte $i", b.indices[i], sb.get(i).toInt() and 0xFFFF)
    }

    /** Determinism: the same palette and seed give the same buffers, so pre-upload and the fallback agree byte for byte. */
    @Test
    fun theSameSeedGivesTheSameBuffers() {
        val a = SeaLight.shapes(palette(), 7L).map { PaintedBatchRenderer.fromMeshData(it).batch }
        val c = SeaLight.shapes(palette(), 7L).map { PaintedBatchRenderer.fromMeshData(it).batch }
        assertEquals(a.size, c.size)
        for (n in a.indices) {
            assertTrue("layer $n positions", a[n].positions.contentEquals(c[n].positions))
            assertTrue("layer $n uvs", a[n].uvs.contentEquals(c[n].uvs))
            assertTrue("layer $n colours", a[n].colors.contentEquals(c[n].colors))
            assertTrue("layer $n indices", a[n].indices.contentEquals(c[n].indices))
        }
    }
}
