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
    // Updated for IW-77 (subject lighting, close-up detail/outlines, and living ink waiting drawing; `land` unchanged).
    private val before = mapOf(
        "beast" to "b4f752cb", "fish" to "e2a174d0", "bird" to "7b097ace", "lighthouse" to "cb79b309", "land" to "c42a7fba",
        "drawing-beast" to "1c3a8c65",
        "body-beast" to "7254189d", "body-fish" to "49508dee", "body-bird" to "99b75e28", "body-lighthouse" to "6ae797e5",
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
