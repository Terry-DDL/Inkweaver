package dev.inkweaver.app.touch

import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The way (IW-30): keeps clear of items, off the head, never frontal, and answers in place when nothing is free. */
class CreaturePathTest {
    private val dt = 1f / 60f
    private val radius = 0.4f
    private val headX = 7f
    private val headZ = 0f

    @Test
    fun walksTowardAFreeGoalAndReachesIt() {
        var x = 0f; var z = 0f
        repeat(60 * 6) {
            val n = CreaturePath.step(x, z, 3f, 0f, headX, headZ, radius, emptyList(), dt)
            x = n[0]; z = n[1]
        }
        assertTrue("reaches the goal", hypot(3f - x, z) < 0.25f)
    }

    @Test
    fun slidesAroundAnItemInTheWay() {
        // An item sits right between home and the goal; the creature must get past it without entering its footprint.
        val item = Obstacle(1.5f, 0f, 0.8f)
        var x = 0f; var z = 0f
        var hit = false
        repeat(60 * 20) {
            val n = CreaturePath.step(x, z, 3f, 0f, headX, headZ, radius, listOf(item), dt)
            x = n[0]; z = n[1]
            if (hypot(x - item.x, z - item.z) < item.radius + radius - 1e-3f) hit = true
        }
        assertTrue("never enters the item footprint", !hit)
        assertTrue("gets past the item to the goal: x=$x", x > item.x + 0.3f)
    }

    @Test
    fun keepsItsSurfaceOffTheHead() {
        // Goal is the head itself; the creature must stop at the clearance, never closer.
        var x = 0f; var z = 0f
        var closest = Float.MAX_VALUE
        repeat(60 * 12) {
            val clamped = CreaturePath.clampToHeadClearance(headX, headZ, headX, headZ, radius)
            val n = CreaturePath.step(x, z, clamped[0], clamped[1], headX, headZ, radius, emptyList(), dt)
            x = n[0]; z = n[1]
            closest = minOf(closest, hypot(headX - x, headZ - z) - radius)
        }
        assertTrue("surface never nearer than the clearance: $closest", closest >= CreatureNumbers.HEAD_CLEARANCE - 0.05f)
    }

    @Test
    fun answersInPlaceWhenNoPathIsFree() {
        // A ring of items boxes the creature in; it cannot move and stays where it is.
        val wall = (0 until 12).map { k ->
            val a = k * (2 * Math.PI.toFloat() / 12); Obstacle(kotlin.math.cos(a) * 0.9f, kotlin.math.sin(a) * 0.9f, 0.7f)
        }
        val n = CreaturePath.step(0f, 0f, 5f, 0f, headX, headZ, radius, wall, dt)
        assertEquals("stays in place", 0f, n[0], 1e-4f)
        assertEquals("stays in place", 0f, n[1], 1e-4f)
    }

    @Test
    fun aStepTowardTheHeadFromCloseIsBentAsideNotHeadOn() {
        // Standing within the near band, aiming at the head: the chosen step must not be the straight head-on one.
        val x = 5f; val z = 0f
        val n = CreaturePath.step(x, z, headX, headZ, headX, headZ, radius, emptyList(), dt)
        // A head-on step would keep z = 0 and raise x; a bent one moves off the x axis or does not close in frontally.
        val movedAside = kotlin.math.abs(n[1] - z) > 1e-3f
        val didNotCloseIn = n[0] <= x + 1e-4f
        assertTrue("not a head-on push", movedAside || didNotCloseIn)
    }
}
