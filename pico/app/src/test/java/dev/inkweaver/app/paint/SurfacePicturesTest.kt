package dev.inkweaver.app.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfacePicturesTest {
    private val closed = ArrayList<String>()
    private var ink = ""; private var color = ""; private var cover = ""
    private var failInk = false
    private val pictures = SurfacePictures<String, String>(
        showInk = { shows(it); if (failInk) error("bind"); ink = it }, showColor = { shows(it); color = it; cover = it }, showCover = { shows(it); cover = it }, close = closed::add,
    )

    private fun shows(t: String) = assertTrue("$t is closed already", t !in closed)
    private fun add(n: Int) { pictures.addColor("c$n"); pictures.addInk("k$n", "i$n") }
    private fun shown() = listOf(ink, color, cover)

    @Test
    fun theNextPairWaitsOutOfViewAndTheOldOneIsClosedAfterItLeft() {
        add(1); pictures.settle(); add(2)
        assertEquals(listOf("i1", "c1", "c1"), shown()); assertEquals("k1", pictures.key); assertTrue(pictures.hasNext)
        pictures.cover(); pictures.cover()
        assertEquals("the next ink lies over the old one", listOf("i1", "c1", "i2"), shown()); assertTrue(closed.isEmpty())
        pictures.settle()
        assertEquals(listOf("i2", "c2", "c2"), shown()); assertEquals("k2", pictures.key); assertEquals(listOf("c1", "i1"), closed)
        pictures.settle(); pictures.release(); pictures.release()
        assertEquals("each is closed once", listOf("c1", "i1", "c2", "i2"), closed); assertNull(pictures.key)
    }

    @Test
    fun droppingTheNextPairAtAnyPointBringsTheOldOneBack() {
        val points = listOf<() -> Unit>({ pictures.addColor("c2") }, { add(2) }, { add(2); pictures.cover() }, { add(2); pictures.cover(); failInk = true; assertThrows(IllegalStateException::class.java) { pictures.settle() }; failInk = false })
        for ((n, reach) in points.withIndex()) {
            closed.clear(); add(1); pictures.settle(); closed.clear()
            reach(); pictures.dropNext(); pictures.dropNext()
            assertEquals("point $n", listOf("i1", "c1", "c1"), shown()); assertEquals("k1", pictures.key)
            assertEquals(if (n == 0) listOf("c2") else listOf("c2", "i2"), closed)
            closed.clear(); pictures.release(); assertEquals(listOf("c1", "i1"), closed)
        }
    }

    @Test
    fun aNewerPairReplacesOneThatWasNeverShown() {
        add(1); pictures.settle(); add(2); add(3); pictures.settle()
        assertEquals(listOf("c2", "i2", "c1", "i1"), closed); assertEquals("k3", pictures.key)
        assertThrows(IllegalStateException::class.java) { pictures.addInk("k4", "i4") }
        assertEquals("i4", closed.last())
    }
}
