package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.paint.ActBox
import dev.inkweaver.app.sound.SoundEvent
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LifeWorldFxTest {

    @Test
    fun offCentreEyeCanSeeShineBesideWideHouse() {
        val house = ActBox(-1f, 0f, -1f, 1f, 2f, 1f)
        val eyeX = 1.10f
        val eyeZ = 0.40f
        val front = GlowFront()
        house.placeGlowFront(eyeX, eyeZ, front)
        val depth = ((eyeX - front.x) * eyeX + (eyeZ - front.z) * eyeZ) / hypot(eyeX, eyeZ)
        assertTrue("House halo depth was $depth m", depth >= 0.06f - 1e-5f)
        assertTrue("House halo was at x=${front.x} m", front.x >= house.maxX - 1e-5f)
    }

    @Test
    fun haloReachesTheSurfaceWhenTheGapRunsOutAndKeepsItsFarClearance() {
        val box = ActBox(-1f, 0f, -1f, 1f, 2f, 1f)
        val front = GlowFront()
        box.placeGlowFront(8f, 0f, front)
        assertEquals(1.02f, front.x, 1e-5f)
        assertEquals(90f, front.yawDeg, 1e-5f)

        box.placeGlowFront(1.02f, 0.4f, front)
        assertEquals(1f, front.x, 1e-5f)
        assertEquals(90f, front.yawDeg, 1e-5f)

        box.placeGlowFront(1f, 0.4f, front)
        assertEquals(1f, front.x, 1e-5f)
        assertEquals(0.4f, front.z, 1e-5f)
    }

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
    fun choosingGlowDuringTheFadeKeepsTheLightAndRisesAgain() {
        val fx = LifeWorldFx()
        fun trigger(now: Float) = fx.trigger(LifeAction.GLOW, 0f, 0f, 0f, 1f, now)
        fun strength() = fx.activeOf(LifeAction.GLOW)!!.strength
        trigger(0f)
        fx.advance(1.5f)
        val before = strength()
        assertTrue(before in 0.1f..0.9f)
        trigger(1.5f)
        assertEquals(before, strength(), 1e-6f)
        fx.advance(1.65f)
        assertTrue(strength() > before)
        fx.advance(1.8f)
        assertEquals(1f, strength(), 1e-5f)
        fx.advance(4.11f)
        assertNull(fx.activeOf(LifeAction.GLOW))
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
}
