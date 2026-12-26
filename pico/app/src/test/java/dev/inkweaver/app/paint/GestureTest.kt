package dev.inkweaver.app.paint

import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.touch.LifePlayer
import dev.inkweaver.app.touch.Manners
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureTest {
    private val dt = 1f / 60f

    /** Every moment of a visit is held long, fully, after a wind-up, and ends softly. */
    @Test
    fun aVisitGestureIsLargeAndHeld() {
        val bow = listOf(LifeStep(LifeAction.CROUCH, strength = 0.1f, secs = 0.3f))
        val player = LifePlayer(LifePlan(), radius = 0.5f, obstacles = emptyList(), manners = Manners(greet = bow))
        player.legged = true
        var z = 8f
        var full = 0f
        var wound = 0f
        var last = 0f
        var jump = 0f
        repeat(900) {
            z = maxOf(2.5f, z - 1.2f * dt)
            player.advance(dt, 0f, z)
            if (player.gestureAmount > 0.95f) full += dt
            wound = minOf(wound, player.gestureAmount)
            jump = maxOf(jump, kotlin.math.abs(player.gestureAmount - last))
            last = player.gestureAmount
        }
        assertTrue("held $full s", full > 0.6f)
        assertTrue("no wind-up: $wound", wound < -0.1f)
        assertTrue("a jump of $jump", jump < 0.12f)
    }

    /** A big wary one somebody crowds steps back until they see all of it, its head low meanwhile. */
    @Test
    fun aBigOneStepsBackFromWhoeverComesNearerThanItIsLong() {
        val seed = Random.nextInt()
        val rng = Random(seed)
        repeat(20) {
            val length = 2f + rng.nextFloat() * 1.5f
            val player = LifePlayer(LifePlan(stature = 2f + rng.nextFloat(), temper = LifeTemper(fear = 1f, curiosity = 0f, anger = 0f, play = 0f)), radius = 0.5f, obstacles = emptyList())
            player.length = length
            var z = 8f
            var low = 0f
            repeat(900) {
                // Suddenly there, nearer than it is long; then they stand.
                z = 0.7f * length
                player.advance(dt, 0f, z)
                low = maxOf(low, player.bashful)
            }
            repeat(300) { player.advance(dt, 0f, z) }
            val d = hypot(player.posX, player.posZ - z)
            assertTrue("seed $seed: $d of $length", d > 0.9f * length || hypot(player.posX, player.posZ) > 4.5f)
            assertTrue("seed $seed: head stayed up", low > 0.5f)
        }
    }

    /** Walked up to, a flyer turns its head to the person within two and a half seconds, wherever in its flight it is. */
    @Test
    fun aFlyerLooksAtWhoWalksUp() {
        val seed = Random.nextInt()
        val rng = Random(seed)
        repeat(30) {
            val flight = Flight(3f + rng.nextFloat() * 3f)
            flight.start(rng.nextFloat() * 4f - 2f, 2.5f, -3f - rng.nextFloat() * 3f, rng.nextFloat() * 6f)
            var x = 0f
            var z = 6f
            repeat(120 + rng.nextInt(900)) { flight.step(dt, true, x, 1.6f, z, 0f, -3f) }
            // Towards it, wherever it has got to.
            repeat(144) {
                val d = hypot(flight.x - x, flight.z - z).coerceAtLeast(1e-3f)
                val go = minOf(0.6f * dt, d)
                x += (flight.x - x) / d * go; z += (flight.z - z) / d * go
                flight.step(dt, true, x, 1.6f, z, 0f, -3f)
            }
            val off = abs(CreatureLife.wrapAngle(atan2(z - flight.z, x - flight.x) - flight.heading))
            // Almost under or over them the direction turns faster than anything can follow.
            if (hypot(flight.x - x, flight.z - z) > 1f) assertTrue("seed $seed: ${off * 180f / PI.toFloat()} degrees off", off < 0.6f)
        }
    }

    private fun abs(a: Float) = kotlin.math.abs(a)
}
