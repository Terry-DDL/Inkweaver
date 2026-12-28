package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.WorldKind
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NearAttentionTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private fun target(x: Float, y: Float, z: Float, near: Boolean = true) = TouchTarget(
        TouchKind.ITEM, x, y, z, 0.25f, 0.5f, TouchShape.SPHERE,
        nearCue = if (near) NearCue(WorldKind.LANTERN, NearSign.LANTERN, 4f) else null,
    )

    @Test
    fun aHeldPointerBreathesOnceAndReturnsToTheRestingGold() {
        val item = target(0f, 1f, 2f)
        val other = target(1f, 1f, 1f)
        val cues = NearAttention(listOf(item, other))
        cues.advance(0f, item, null, 0f)
        assertEquals(0f, cues.strength(item, 0f), 0f)
        assertTrue(cues.strength(item, 0.3f) > 0.6f)
        cues.advance(2f, item, null, 0f)
        val resting = cues.strength(item, 2f)
        assertTrue(resting in 0.1f..0.3f)
        assertEquals(resting, cues.strength(item, 5f), 0f)
        assertEquals(0f, cues.strength(other, 5f), 0f)
        cues.advance(6f, null, null, 0f)
        assertEquals(0f, cues.strength(item, 6f), 0f)
        cues.advance(7f, item, null, 0f)
        assertTrue(cues.strength(item, 7.3f) > resting)
    }

    @Test
    fun twentySecondsAfterAnyTouchTheNearestCueBreathesOnce() {
        val farther = target(4f, 1f, -2f)
        val nearest = target(1f, 1f, -2f)
        val cues = NearAttention(listOf(farther, nearest))
        val visitor = floatArrayOf(0f, 1f, 0f)
        cues.advance(0f, null, visitor, 0f)
        cues.touched(12f)
        cues.advance(31.9f, null, visitor, 0f)
        assertEquals(0f, cues.strength(nearest, 32.2f), 0f)
        cues.advance(32f, null, visitor, 0f)
        assertTrue(cues.strength(nearest, 32.3f) > 0.5f)
        assertEquals(0f, cues.strength(farther, 32.3f), 0f)
        cues.advance(99f, null, visitor, 0f)
        assertEquals(0f, cues.strength(nearest, 99.3f), 0f)
        cues.touched(100f)
        cues.advance(120f, null, visitor, 0f)
        assertTrue(cues.strength(nearest, 120.3f) > 0.5f)
    }

    @Test
    fun movedHitVolumesUsePitchAndPreferTheFirstVisibleSphere() {
        val dice = Random(TestSeed.value)
        repeat(40) {
            val x = dice.nextFloat() - 0.5f
            val y = dice.nextFloat() - 0.5f
            val farther = target(2f * x, 2f * y, -4f)
            val moved = target(3f, 1f, -2f)
            val unrelated = target(x * 0.5f, y * 0.5f, -1f, near = false)
            val cues = NearAttention(listOf(farther, moved, unrelated))
            cues.move(moved, x, y, -2f)
            val head = floatArrayOf(0f, 0f, 0f, x, -2f, y)
            cues.advance(0f, null, head, 0f)
            assertTrue(cues.strength(moved, 0.3f) > 0.6f)
            assertEquals(0f, cues.strength(farther, 0.3f), 0f)
            assertSame(moved, cues.targetAt(x, y, -1.75f))
            assertNull(cues.targetAt(3f, 1f, -2f))
            cues.advance(1f, farther, head, 0f)
            assertTrue(cues.strength(farther, 1.3f) > 0.6f)
        }
    }

    @Test
    fun leavingTheWorldClearsFocusAndRestartsTheQuietClock() {
        val item = target(0f, 1f, -2f)
        val cues = NearAttention(listOf(item))
        cues.advance(1f, item, null, 0f)
        cues.reset()
        cues.advance(45f, null, null, 0f)
        assertEquals(0f, cues.strength(item, 45.3f), 0f)
        cues.advance(65f, null, null, 0f)
        assertTrue(cues.strength(item, 65.3f) > 0.5f)
    }
}
