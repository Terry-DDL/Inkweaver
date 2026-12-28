package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeTemper
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-152: who suddenly stands against a big being gets to see it. */
class RoomTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test
    fun aSecondJumpAwayEndsTheRoomMaking() {
        val seed = TestSeed.value
        val rng = Random(seed)
        repeat(24) { n ->
            val front = rng.nextFloat() + 0.6f
            val across = front * (0.3f + 0.3f * rng.nextFloat())
            val top = LifePlayer.BIG_STATURE + rng.nextFloat()
            val player = LifePlayer(
                LifePlan(stature = top),
                radius = front, obstacles = emptyList(), long = front > 1.2f, seed = rng.nextLong(),
            )
            player.frame.front = front; player.frame.across = across; player.frame.top = top
            player.span = front; player.length = 2f * front
            val dt = 1f / 30f
            val direction = rng.nextFloat() * 2f * Math.PI.toFloat()
            val dx = cos(direction)
            val dz = sin(direction)
            val nearX = player.posX + dx * across * 0.5f
            val nearZ = player.posZ + dz * across * 0.5f
            val awayX = nearX + 12f * dx
            val awayZ = nearZ + 12f * dz
            player.lookX = dx; player.lookZ = dz
            player.advance(dt, awayX, awayZ)
            repeat(6) { player.advance(dt, nearX, nearZ) }

            // Allow the creature to slow down after the first jump before measuring continued movement.
            repeat(15) { player.advance(dt, awayX, awayZ) }
            val startX = player.posX
            val startZ = player.posZ
            repeat(30) { player.advance(dt, awayX, awayZ) }
            val moved = hypot(player.posX - startX, player.posZ - startZ)
            // Ordinary steps can continue, but it should stop circling at the room-making pace.
            assertTrue("seed $seed being $n kept making room after the second jump: moved $moved m", moved < 1.2f)
        }
    }

    @Test
    fun aBigBeingMakesRoomToBeSeenAfterAJump() {
        val seed = TestSeed.value
        val rng = Random(seed)
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        repeat(80) { n ->
            val long = rng.nextBoolean()
            val top = f(LifePlayer.BIG_STATURE, 3.2f)
            val front = if (long) f(1.2f, 2.2f) else f(0.5f, 1.2f)
            val across = f(0.3f, 0.6f) * front
            val plan = LifePlan(
                // Half of them as large as they were drawn, without a stature of their own.
                stature = if (n % 2 == 0) maxOf(top, 2f * front, LifePlayer.BIG_STATURE) else null,
                temper = LifeTemper(f(0f, 1f), f(0f, 1f), f(0f, 1f), f(0f, 1f)),
                near = listOf(dev.inkweaver.app.form.LifeStep(dev.inkweaver.app.form.LifeAction.CALL)),
            )
            val player = LifePlayer(plan, radius = front, obstacles = emptyList(), long = long, seed = rng.nextLong())
            // An oval seen from above.
            val around = FloatArray(32) { i ->
                val a = i * 2.0 * Math.PI / 32
                (1.0 / hypot(cos(a) / front, sin(a) / across)).toFloat()
            }
            player.frame.around = around
            player.frame.front = front; player.frame.across = across; player.frame.top = top
            player.span = front; player.length = 2f * front
            val dt = 1f / 30f
            repeat(90) { player.advance(dt, 0f, 9f) }
            // At once against it, from any side.
            val from = f(-3.14f, 3.14f)
            val near = f(0f, 1f)
            val hx = player.posX + cos(from) * near
            val hz = player.posZ + sin(from) * near
            // They look any way at all.
            val gaze = f(-3.14f, 3.14f)
            player.lookX = cos(gaze); player.lookZ = sin(gaze)
            var answered = false
            repeat(120) { player.advance(dt, hx, hz); answered = answered || player.callNow }
            repeat(60) { player.advance(dt, hx, hz); answered = answered || player.callNow }
            val dx = hx - player.posX
            val dz = hz - player.posZ
            val d = hypot(dx, dz)
            val off = LifePlayer.wrapAngle(atan2(dz, dx) - player.heading)
            val reach = player.frame.reach(off)
            val aside = LifePlayer.wrapAngle(atan2(-dz, -dx) - gaze)
            // Head height and half the body within 30 degrees of level, from eyes at 1.65 m.
            val gap = d - reach
            val say = "seed $seed being $n long=$long top=$top front=$front across=$across: d=$d gap=$gap off=$off"
            assertTrue("head cut off, $say", top - 1.65f <= 0.577f * gap + 0.25f)
            assertTrue("less than half of it, $say", 1.65f - 0.5f * top <= 0.577f * gap + 0.25f)
            assertTrue("face turned away, $say", abs(off) < if (long) 2.2f else 0.9f)
            assertTrue("out of their view by $aside, $say", abs(aside) < 0.7f)
            assertTrue("no answer, $say", answered)
        }
    }

    /** IW-301: once it can be seen again, who walks up slowly after a jump is let in like anybody else. */
    @Test
    fun aFriendlyOneLetsThemComeAgainAfterAJump() {
        val seed = TestSeed.value
        val rng = Random(seed)
        fun f(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        var walkedUp = 0
        repeat(120) { n ->
            val front = f(0.5f, 1.6f)
            val across = f(0.3f, 0.6f) * front
            val top = f(LifePlayer.BIG_STATURE, 3.2f)
            val plan = LifePlan(stature = top, temper = LifeTemper(f(0f, 1f), f(0f, 1f), f(0f, 1f), f(0f, 1f)))
            val player = LifePlayer(plan, radius = front, obstacles = emptyList(), long = front > 1.2f, seed = rng.nextLong())
            player.frame.around = FloatArray(32) { i ->
                val a = i * 2.0 * Math.PI / 32
                (1.0 / hypot(cos(a) / front, sin(a) / across)).toFloat()
            }
            player.frame.front = front; player.frame.across = across; player.frame.top = top
            player.span = front; player.length = 2f * front
            val from = f(-3.14f, 3.14f)
            val near = f(0f, 1f)
            val gaze = f(-3.14f, 3.14f)
            if (!player.friendly) return@repeat
            val dt = 1f / 30f
            repeat(90) { player.advance(dt, 0f, 9f) }
            var hx = player.posX + cos(from) * near
            var hz = player.posZ + sin(from) * near
            player.lookX = cos(gaze); player.lookZ = sin(gaze)
            fun d() = hypot(hx - player.posX, hz - player.posZ)
            var frames = 0
            do player.advance(dt, hx, hz) while (++frames < 600 && d() < player.viewDist(hx, hz) - 0.2f)
            val say = "seed $seed being $n top=$top front=$front across=$across"
            assertTrue("never seen whole, $say", frames < 600)
            // Close contact holds its distance by a rule of its own.
            if (player.relation.contact) return@repeat
            walkedUp++
            // Slowly up to it, on their own feet, looking a little beside it: it is never quite before their eyes.
            val beside = if (rng.nextBoolean()) 0.7f else -0.7f
            var walked = 0
            while (walked++ < 900 && d() > player.standOff(hx, hz) + 0.3f) {
                val k = 0.35f * dt / d()
                hx += (player.posX - hx) * k; hz += (player.posZ - hz) * k
                val to = atan2(player.posZ - hz, player.posX - hx) + beside
                player.lookX = cos(to); player.lookZ = sin(to)
                player.advance(dt, hx, hz)
            }
            assertTrue("kept away: d=${d()} stand=${player.standOff(hx, hz)} view=${player.viewDist(hx, hz)}, $say", walked < 900)
        }
        assertTrue("seed $seed: only $walkedUp walked up to", walkedUp > 10)
    }
}
