package dev.inkweaver.app.paint

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Confirms skin atlas rows are flipped top-to-bottom for bottom-up `TextureResource` UVs (IW-80). */
class SkinAtlasFlipTest {
    @Test
    fun flipRowsReversesRowOrderWithoutChangingPixelsWithinEachRow() {
        val w = 3
        val h = 3
        val src = intArrayOf(
            0xFF110000.toInt(), 0xFF120000.toInt(), 0xFF130000.toInt(), // v=0 row (top of SkinPicture)
            0xFF210000.toInt(), 0xFF220000.toInt(), 0xFF230000.toInt(), // middle row
            0xFF310000.toInt(), 0xFF320000.toInt(), 0xFF330000.toInt(), // v=1 row (bottom of SkinPicture)
        )
        val flipped = WorldTextures.flipRows(src, w, h)
        assertArrayEquals(
            intArrayOf(
                0xFF310000.toInt(), 0xFF320000.toInt(), 0xFF330000.toInt(),
                0xFF210000.toInt(), 0xFF220000.toInt(), 0xFF230000.toInt(),
                0xFF110000.toInt(), 0xFF120000.toInt(), 0xFF130000.toInt(),
            ),
            flipped,
        )
        // Double flip restores original exactly; original array stays untouched for offline previews.
        assertArrayEquals(src, WorldTextures.flipRows(flipped, w, h))
        assertEquals(0xFF110000.toInt(), src[0])
    }
}
