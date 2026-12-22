package dev.inkweaver.app.paint

import dev.inkweaver.app.form.FIXTURES
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.design
import dev.inkweaver.app.form.strokes
import java.nio.ByteBuffer
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Checksums of every array, taken from main at 56bf501, before settings existed. A change that is meant to repaint
 * worlds without a setting must update them. The drawing ones also change when the inflated fixtures do.
 */
class UnchangedWorldsTest {
    private val before = mapOf(
        "beast" to "f4c6fb16", "drawing-beast" to "35dc0499", "fish" to "db8279c4", "drawing-fish" to "06e46fa1",
        "bird" to "247965b1", "drawing-bird" to "695a5e26", "lighthouse" to "543b7e7b", "drawing-lighthouse" to "2cfeb359",
        "land" to "c96481c8", "drawing-land" to "7afb8db1",
    )

    @Test
    fun worldsWithoutASettingAreTheSameToTheBit() {
        val now = FIXTURES.flatMap { name ->
            listOf(
                name to sum(PaintedWorld.of(FormEngine.build(design(name), 7, PaintLimits.FORM), design(name).skin, 7)),
                "drawing-$name" to sum(PaintedWorld.of(FormEngine.inflate(strokes(name))!!, 7)),
            )
        }.toMap()
        assertEquals(before, now)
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
