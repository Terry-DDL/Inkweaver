package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.sound.SoundEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LifeWorldFxTest {

    @Test
    fun allSevenEffectsStartAnimateAndFinish() {
        val fx = LifeWorldFx()
        val all = listOf(
            LifeAction.GLOW, LifeAction.PETALS, LifeAction.MIST, LifeAction.SPARKS,
            LifeAction.BUBBLES, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
        )
        for (a in all) {
            assertTrue("Expected $a to start", fx.trigger(a, 0f, 0f, 0f, 1.0f, nowSec = 1.0f))
            assertTrue(fx.isActive(a))
            val dur = LifeWorldFx.durationOf(a)!!
            fx.advance(1.0f + dur * 0.35f)
            assertTrue("Expected positive strength mid-way for $a", fx.activeOf(a)!!.strength > 0.1f)
            fx.advance(1.0f + dur + 0.05f)
            assertFalse("Expected $a to finish", fx.isActive(a))
        }
        assertFalse(fx.anyActive())
        assertFalse(fx.trigger(LifeAction.WAIT, 0f, 0f, 0f, 1f, nowSec = 2f))
    }

    @Test
    fun petalBurstCappedAtTwoPerWorld() {
        val fx = LifeWorldFx()
        assertTrue(fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, nowSec = 0f))
        assertTrue(fx.shouldEmitPetals())
        fx.advance(2.9f)
        assertFalse(fx.shouldEmitPetals())

        assertTrue(fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, nowSec = 3f))
        assertEquals(2, fx.petalBurstsUsed)
        fx.advance(6.0f)

        assertFalse("Third petal burst must be blocked", fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, nowSec = 7f))
        assertEquals(2, fx.petalBurstsUsed)
    }

    @Test
    fun resetClearsEverythingImmediately() {
        val fx = LifeWorldFx()
        fx.trigger(LifeAction.GLOW, 0f, 0f, 0f, 1f, nowSec = 0f)
        fx.trigger(LifeAction.PETALS, 0f, 0f, 0f, 1f, nowSec = 0f)
        fx.trigger(LifeAction.MIST, 0f, 0f, 0f, 1f, nowSec = 0f)
        fx.advance(0.4f)
        assertTrue(fx.anyActive())
        assertTrue(fx.shouldEmitPetals())

        fx.reset()
        assertFalse(fx.anyActive())
        assertFalse(fx.shouldEmitPetals())
        assertEquals(1, fx.petalBurstsUsed)
    }

    @Test
    fun selectGlowTrianglesPicksBrightWindowOverDarkWall() {
        // Tri 0: dark charcoal wall at y=0..1. Tri 1: warm amber window at y=2..2.5.
        val positions = floatArrayOf(
            -1f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f,
            -0.3f, 2f, 0f, 0.3f, 2f, 0f, 0f, 2.5f, 0f,
        )
        val colors = floatArrayOf(
            0.05f, 0.05f, 0.06f, 1f,
            0.05f, 0.05f, 0.06f, 1f,
            0.05f, 0.05f, 0.06f, 1f,
            0.90f, 0.65f, 0.22f, 1f,
            0.90f, 0.65f, 0.22f, 1f,
            0.90f, 0.65f, 0.22f, 1f,
        )
        val indices = intArrayOf(0, 1, 2, 3, 4, 5)
        val sel = LifeWorldFx.selectGlowTriangles(positions, colors, indices, inflate = 0.01f)
        assertTrue(sel.matchedBrightFaces)
        assertEquals(3, sel.indices.size)
        assertTrue("Glow centroid should sit on the window", sel.centerY > 2.0f)
    }

    @Test
    fun soundMappingStaysGentleAndSilentWhereAppropriate() {
        assertEquals(SoundEvent.CHIME, LifeWorldFx.soundFor(LifeAction.GLOW))
        assertEquals(SoundEvent.BUBBLE, LifeWorldFx.soundFor(LifeAction.BUBBLES))
        assertEquals(SoundEvent.BUBBLE, LifeWorldFx.soundFor(LifeAction.WATER_RING))
        assertNull(LifeWorldFx.soundFor(LifeAction.MIST))
        assertNull(LifeWorldFx.soundFor(LifeAction.INK_RIPPLE))
        assertNotNull(LifeWorldFx.soundFor(LifeAction.SPARKS))
    }

    @Test
    fun worldEffectsGrowWithTheCreature() {
        val small = LifeWorldFx.sizeOf(0.4f, 0.6f)
        val tall = LifeWorldFx.sizeOf(0.6f, 3.5f)
        val wide = LifeWorldFx.sizeOf(2.6f, 1.5f)
        assertTrue(small < tall && tall < wide)
        assertTrue(LifeWorldFx.petalCount(small) < LifeWorldFx.petalCount(wide))
        assertTrue(LifeWorldFx.petalCount(4f) <= LifeWorldFx.MAX_PETALS)
        assertTrue(LifeWorldFx.petalScale(small) < LifeWorldFx.petalScale(wide))
        for (size in listOf(small, tall, wide, 4f)) {
            // Rings show outside the body, spread, and never pass the viewer.
            assertTrue(LifeWorldFx.ringRadius(size, 0f) > size * 0.9f)
            assertTrue(LifeWorldFx.ringRadius(size, 1f) >= LifeWorldFx.ringRadius(size, 0f))
            assertTrue(LifeWorldFx.ringRadius(size, 1f) <= 5.5f)
        }
    }
}
