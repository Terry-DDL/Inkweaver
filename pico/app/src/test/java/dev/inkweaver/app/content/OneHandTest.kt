package dev.inkweaver.app.content

import dev.inkweaver.app.form.P3
import dev.inkweaver.app.touch.BrushAt
import dev.inkweaver.app.touch.BrushFlight
import dev.inkweaver.app.touch.Follow
import dev.inkweaver.app.touch.HandJoint
import dev.inkweaver.app.touch.HandModel
import dev.inkweaver.app.touch.LedShape
import dev.inkweaver.app.touch.Shape
import dev.inkweaver.app.touch.length
import dev.inkweaver.app.touch.minus
import dev.inkweaver.app.touch.plus
import dev.inkweaver.app.touch.times
import dev.inkweaver.app.touch.unit
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class OneHandTest {
    private val seed = System.nanoTime()
    private val random = Random(seed)
    private fun range(a: Float, b: Float) = a + (b - a) * random.nextFloat()
    private fun point() = P3(range(-2f, 2f), range(0f, 2f), range(-2f, 2f))
    private fun way() = P3(range(-1f, 1f), range(-1f, 1f), range(-1f, 1f)).unit() ?: P3(0f, 1f, 0f)
    private fun brush() = BrushAt(point(), way(), range(0.04f, 0.2f))

    @Test fun theBrushFliesInHalfASecondAndNeverJumps() {
        repeat(100) {
            val home = brush()
            // Also the lie straight against the other.
            val hand = brush().let { if (it.wide > 0.15f) it.copy(axis = home.axis * -1f) else it }
            val flight = BrushFlight()
            assertEquals(0f, (flight.at(home, hand).center - home.center).length(), 1e-6f)
            var last = flight.at(home, hand)
            var seconds = 0f
            var toHand = true
            repeat(400) {
                if (random.nextInt(30) == 0) toHand = !toHand
                flight.step(1f / 90f, toHand)
                val now = flight.at(home, hand)
                assertTrue("seed $seed: place", (now.center - last.center).length() < (hand.center - home.center).length() * 0.05f + 0.02f)
                assertTrue("seed $seed: turn", (now.axis - last.axis).length() < 0.12f)
                assertEquals("seed $seed", 1f, now.axis.length(), 1e-3f)
                last = now
            }
            flight.home()
            while (flight.share < 1f) { flight.step(1f / 90f, true); seconds += 1f / 90f }
            assertEquals("seed $seed", 0.5f, seconds, 0.03f)
            val there = flight.at(home, hand)
            assertTrue("seed $seed", (there.center - hand.center).length() < 1e-3f && (there.axis - hand.axis).length() < 1e-2f)
        }
    }

    @Test fun theHandIsAtThePointerWithinATenthOfASecondAndDoesNotTremble() {
        repeat(200) {
            val follow = Follow()
            follow.to(point(), 0f)
            val goal = point()
            var at = goal
            val far = (goal - follow.at!!).length()
            repeat(9) { at = follow.to(goal, 1f / 90f) }
            assertTrue("seed $seed: ${(at - goal).length()} of $far", (at - goal).length() <= far * 0.06f + Follow.STILL_M)
            repeat(60) { at = follow.to(goal, 1f / 90f) }
            val still = at
            repeat(60) { assertEquals("seed $seed", still, follow.to(still + way() * range(0f, Follow.STILL_M * 0.9f), 1f / 90f)) }
        }
    }

    @Test fun theLedHandHasItsPointOnThePointerAndBlendsFromShapeToShape() {
        repeat(60) {
            val tip = point()
            val way = P3(range(-1f, 1f), range(-0.5f, 0.5f), range(-1f, -0.2f))
            val led = LedShape()
            var last = led.pose(tip, way)!!
            var wanted = Shape.OPEN
            repeat(200) {
                if (random.nextInt(25) == 0) wanted = Shape.entries.random(random)
                led.step(wanted, 1f / 90f)
                val now = led.pose(tip, way)!!
                val most = now.joints.indices.maxOf { (now.joints[it] - last.joints[it]).length() }
                assertTrue("seed $seed $wanted: $most", most < 0.07f)
                last = now
            }
            repeat(30) { led.step(wanted, 1f / 90f) }
            val there = led.pose(tip, way)!!
            val on = if (wanted.pinched) there.pinchPoint else there[HandJoint.INDEX_TIP]
            assertTrue("seed $seed $wanted: ${(on - tip).length()}", (on - tip).length() < 0.003f)
            assertTrue(HandModel.Skin().mesh(there).positions.all { it.isFinite() })
        }
    }
}
