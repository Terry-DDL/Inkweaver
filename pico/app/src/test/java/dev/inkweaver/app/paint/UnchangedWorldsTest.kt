package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FIXTURES
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.InflatedDrawing
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Checksums of every array, taken after set pieces, plants and animals filled every world. A change that is meant to repaint
 * worlds without a setting must update them. All of them changed then.
 */
class UnchangedWorldsTest {
    // Updated for IW-87 (seed-driven composition, sunlit ridges, round lotus pads, feathered flower drifts, curved sand ripples, ground-tinted shadow).
    private val before = mapOf(
        "beast" to "9852501b", "fish" to "1dd9dfe4", "bird" to "0a0a3cc8", "lighthouse" to "5332dbe9", "land" to "b7be0ca1",
        "drawing-beast" to "826cbb40",
        "body-beast" to "e5465421", "body-fish" to "e2f2fc31", "body-bird" to "237e7a69", "body-lighthouse" to "1c3c6a0e",
    )

    @Test
    fun worldsWithoutASettingAreTheSameToTheBit() {
        val now = HashMap<String, String>()
        val sheet = FormEngine.inflate(strokes("beast"))!!
        for (name in FIXTURES) {
            val form = FormEngine.build(design(name), 7, PaintLimits.FORM)
            now[name] = sum(PaintedWorld.of(form, design(name).skin, 7))
            // A finished body in place of a drawing, so that work on the inflater does not touch these.
            form.sculpture?.let { now["body-$name"] = sum(PaintedWorld.of(InflatedDrawing(it.mesh, null, sheet.transform), 7)) }
        }
        now["drawing-beast"] = sum(PaintedWorld.of(sheet, 7))
        assertEquals(before.toSortedMap(), now.toSortedMap())
    }

    private fun sum(w: PaintedWorld): String {
        val crc = CRC32()
        fun floats(a: FloatArray) = crc.update(ByteBuffer.allocate(a.size * 4).also { it.asFloatBuffer().put(a) }.array())
        for (b in w.batches + w.movers.map { it.batch }) {
            floats(b.positions); floats(b.uvs); floats(b.colors); floats(b.inkColors)
            crc.update(ByteBuffer.allocate(b.indices.size * 4).also { it.asIntBuffer().put(b.indices) }.array())
        }
        for (m in w.movers) for (i in m.items) floats(floatArrayOf(i.x, i.y, i.z, i.yaw, i.scale))
        return "%08x".format(crc.value)
    }
}
