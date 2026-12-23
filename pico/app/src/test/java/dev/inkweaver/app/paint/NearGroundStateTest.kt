package dev.inkweaver.app.paint

import dev.inkweaver.app.form.CancelCheck
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.SkyLight
import java.lang.ref.WeakReference
import java.util.concurrent.CancellationException
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NearGroundStateTest {
    private val meadow = GroundTextureKey.of(Ground.GRASS, Mood.DAWN, Setting.LAND, 7, hasPatches = true)

    @Test
    fun anotherDrawingSeedOrGroundNeedsAnotherPicture() {
        val key = NearGroundKey(listOf("stroke"), 7, meadow)
        assertEquals(key, NearGroundKey(listOf("stroke"), 7, meadow))
        assertNotEquals(key, NearGroundKey(listOf("stroke", "another"), 7, meadow))
        assertNotEquals(key, NearGroundKey(listOf("stroke"), 8, meadow))
        assertNotEquals(key, NearGroundKey(listOf("stroke"), 7, meadow.copy(ground = Ground.SNOW)))
    }

    /** One mood has another sky over the desert, so mood and light alone would keep the wrong one. */
    @Test
    fun theDesertHasItsOwnSkyKey() {
        fun key(g: Ground) = MoodPalette.of(Mood.DAWN, Setting.LAND, g) to SkyLight.SUN
        assertNotEquals(key(Ground.GRASS), key(Ground.SAND))
        assertEquals(key(Ground.GRASS), key(Ground.SNOW))
    }

    @Test
    fun thePictureIsPaintedOnceAndEverythingIsLetGo() {
        var painted = 0
        var world: IntArray? = IntArray(1_000_000)
        var pixels: WeakReference<IntArray>? = null
        val worldRef = WeakReference(world)
        val once = holding(world!!) { painted++; IntArray(1_000_000).also { pixels = WeakReference(it) } }
        world = null
        once.prepare(CancelCheck.NEVER); once.prepare(CancelCheck.NEVER)
        assertEquals(1, painted)
        assertTrue(once.isReady)
        assertGone("the world that was painted", worldRef)
        assertNotNull(once.take())
        assertFalse(once.isReady)
        assertNull(once.take())
        assertGone("the pixels", pixels!!)
    }

    private fun holding(world: IntArray, paint: () -> IntArray) = OneTimePicture({ _: CancelCheck -> check(world.isNotEmpty()); paint() }) { it }

    private fun assertGone(what: String, ref: WeakReference<*>) {
        repeat(50) { if (ref.get() != null) { System.gc(); Thread.sleep(10) } }
        assertNull("$what is still held", ref.get())
    }

    @Test
    fun aCancelledPictureCanBePaintedAgain() {
        var tries = 0
        val once = OneTimePicture({ _: CancelCheck -> if (++tries == 1) throw CancellationException() else "picture" }) { it }
        assertThrows(CancellationException::class.java) { once.prepare(CancelCheck.NEVER) }
        assertFalse(once.isReady)
        once.prepare(CancelCheck.NEVER)
        assertEquals("picture", once.take())
    }

    @Test
    fun theNearGroundSpreadsWithoutAJumpAndEndsAsOneDisc() {
        assertEquals(listOf(1f, 0f, 0f, 0f), nearGroundWeights(0f).toList())
        assertEquals(listOf(0f, 0f, 0f, 1f), nearGroundWeights(1f).toList())
        var last = nearGroundWeights(0f)
        for (i in 1..500) {
            val now = nearGroundWeights(i / 500f)
            for (k in now.indices) assertTrue("part $k at $i", abs(now[k] - last[k]) < 0.05f)
            if (now[0] < 0.999f) assertEquals("the disc covers before ink and rings go", 1f, now[3], 1e-3f)
            last = now
        }
    }

    @Test
    fun aLatePictureFadesInAndAnEarlyOneIsThereAtOnce() {
        val r = Reveal()
        r.arrived(worldVisible = false)
        assertEquals(1f, r.amount, 0f)
        assertFalse(r.advance(5f))
        r.arrived(worldVisible = true)
        assertEquals(0f, r.amount, 0f)
        assertTrue(r.advance(10f)); assertEquals(0f, r.amount, 1e-4f)
        assertTrue(r.advance(10f + Reveal.SECONDS / 2)); assertEquals(0.5f, r.amount, 1e-3f)
        assertTrue(r.advance(10f + Reveal.SECONDS)); assertEquals(1f, r.amount, 1e-4f)
        assertFalse(r.advance(20f))
    }
}
