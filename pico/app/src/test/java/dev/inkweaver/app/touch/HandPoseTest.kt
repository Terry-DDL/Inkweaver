package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.P3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class HandPoseTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    @Test fun pinchRequiresDwellAndUsesSeparateReleaseThreshold() {
        val hand = HandPoseFilter(HandSide.RIGHT)
        val pinch = handJoints(TestGesture.PINCH)
        assertFalse(feed(hand, pinch, 0, 80).pinch)
        val on = hand.sample(pinch, 90)!!
        assertTrue(on.pinch)
        assertEquals(0f, (on.pinchPoint - mix(pinch[5], pinch[10], 0.5f)).length(), 0.00001f)

        val betweenThresholds = pinch.toMutableList().apply {
            this[5] = this[10] + P3(-0.016f, 0f, 0f)
        }
        assertTrue(feed(hand, betweenThresholds, 100, 260).pinch)
        assertFalse(feed(hand, handJoints(TestGesture.OPEN), 270, 520).pinch)
    }

    @Test fun palmDirectionAndCurlAreMeasuredAfterDwellOnBothHands() {
        for (side in HandSide.entries) {
            val up = handJoints(TestGesture.OPEN, side, turnPalm = true)
            val hand = HandPoseFilter(side)
            assertFalse(feed(hand, up, 0, 80).palmUp)
            val open = hand.sample(up, 90)!!
            assertTrue(open.palmUp)
            assertTrue(open.palmNormal.y > 0.99f)
            assertFalse(open.fist)
            val down = handJoints(TestGesture.OPEN, side)
            assertFalse(feed(hand, down, 100, 350).palmUp)
            val curled = handJoints(TestGesture.FIST, side)
            val fresh = HandPoseFilter(side)
            assertFalse(feed(fresh, curled, 0, 80).fist)
            assertTrue(fresh.sample(curled, 90)!!.fist)
            val fist = feed(hand, curled, 360, 650)
            assertTrue(fist.fist)
            assertFalse(fist.pinch)
            assertFalse(fist.palmUp)
        }
    }

    @Test fun dropHoldsPoseButBreaksPendingGestureAndExpiresOnTime() {
        val hand = HandPoseFilter(HandSide.RIGHT)
        val pinch = handJoints(TestGesture.PINCH)
        assertFalse(feed(hand, pinch, 0, 70).pinch)
        assertFalse(hand.sample(null, 80)!!.tracked)
        assertFalse(hand.sample(pinch, 130)!!.pinch)
        assertTrue(feed(hand, pinch, 140, 220).pinch)
        val held = hand.current(419)!!
        assertTrue(held.pinch)
        assertFalse(held.tracked)
        assertNull(hand.current(420))
        assertFalse(hand.sample(pinch, 421)!!.pinch)
    }

    @Test fun jitterStaysQuietAndLargeMovementCatchesUpOnTheNextSample() {
        val random = Random(TestSeed.value)
        val hand = HandPoseFilter(HandSide.RIGHT)
        val open = handJoints(TestGesture.OPEN)
        val first = hand.sample(open, 0)!!
        for (frame in 1..30) {
            val noisy = open.map { p ->
                p + P3(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f) * 0.0005f
            }
            assertTrue((hand.sample(noisy, frame * 16L)!!.palm - first.palm).length() < 0.0004f)
        }
        val moved = open.map { it + P3(0.08f, 0f, 0f) }
        assertTrue((hand.sample(moved, 496)!!.palm - moved[0]).length() < 0.004f)
        val invalid = moved.toMutableList().apply { this[5] = P3(Float.NaN, 0f, 0f) }
        assertFalse(hand.sample(invalid, 512)!!.tracked)
    }

    @Test fun readySdkPinchCanConfirmMildTipOcclusionAndAimExpiresWithTracking() {
        val pinch = handJoints(TestGesture.PINCH).toMutableList().apply {
            this[5] = this[10] + P3(-0.018f, 0f, 0f)
        }
        val hand = HandPoseFilter(HandSide.RIGHT)
        val ray = HandRay(P3(0f, 0f, 0f), P3(0f, 0f, -1f))
        assertFalse(feed(hand, pinch, 0, 100).pinch)
        for (ms in 110L..200L step 10) hand.sample(pinch, ms, pinchValue = 0.95f, aim = ray)
        val tracked = hand.current(200)!!
        assertTrue(tracked.pinch)
        assertSame(ray, tracked.aim)
        assertNull(hand.sample(null, 210)!!.aim)
    }

    @Test fun pointerPlacesIndexOrPinchAtTheHitAndUsesTheButtonImmediately() {
        val ray = HandRay(P3(-0.2f, 1.5f, 0.1f), P3(0.2f, -0.6f, -1f))
        val hit = ray.origin + ray.direction.unit()!! * 0.62f
        val open = HandPose.fromPointer(ray, 0.62f, false)!!
        assertFalse(open.pinch)
        assertFalse(open.tracked)
        assertTrue((open[HandJoint.INDEX_TIP] - hit).length() < 1e-5f)
        val pressed = HandPose.fromPointer(ray, 0.62f, true, HandSide.LEFT)!!
        assertTrue(pressed.pinch)
        assertEquals(HandSide.LEFT, pressed.side)
        assertTrue((pressed.pinchPoint - hit).length() < 1e-5f)
        assertNull(HandPose.fromPointer(ray, -1f, false))
    }

    private fun feed(hand: HandPoseFilter, joints: List<P3>, from: Long, to: Long): HandPose {
        for (ms in from until to step 10) hand.sample(joints, ms)
        return hand.sample(joints, to)!!
    }
}

internal enum class TestGesture { OPEN, PINCH, FIST }

internal fun handJoints(
    gesture: TestGesture,
    side: HandSide = HandSide.RIGHT,
    turnPalm: Boolean = false,
    tilt: Float = 0f,
    scale: Float = 1f,
    offset: P3 = P3(0f, 0f, 0f),
): List<P3> {
    val points = mutableListOf(P3(0f, 0f, -0.038f), P3(0f, 0f, 0f))
    points += P3(-0.024f, -0.005f, -0.026f)
    points += P3(-0.041f, -0.012f, -0.048f)
    points += when (gesture) {
        TestGesture.OPEN -> P3(-0.055f, -0.017f, -0.060f)
        TestGesture.PINCH -> P3(-0.046f, -0.024f, -0.075f)
        TestGesture.FIST -> P3(-0.032f, -0.030f, -0.070f)
    }
    points += when (gesture) {
        TestGesture.OPEN -> P3(-0.066f, -0.019f, -0.073f)
        TestGesture.PINCH -> P3(-0.032f, -0.025f, -0.095f)
        TestGesture.FIST -> P3(-0.017f, -0.036f, -0.072f)
    }
    for (i in 0..3) {
        val x = (i - 1.5f) * 0.019f
        val knuckle = 0.081f - i * 0.003f
        val length = listOf(0.061f, 0.075f, 0.068f, 0.050f)[i]
        points += P3(x * 0.67f, 0f, -0.015f)
        points += P3(x, 0f, -knuckle)
        if (gesture == TestGesture.FIST) {
            points += P3(x, -length * 0.40f, -knuckle - length * 0.19f)
            points += P3(x, -length * 0.67f, -knuckle + length * 0.01f)
            points += P3(x, -length * 0.63f, -knuckle + length * 0.25f)
        } else if (gesture == TestGesture.PINCH && i == 0) {
            points += P3(x, 0.008f, -0.110f)
            points += P3(x, -0.010f, -0.112f)
            points += P3(-0.027f, -0.026f, -0.098f)
        } else {
            points += P3(x * 1.07f, 0f, -knuckle - length * 0.45f)
            points += P3(x * 1.12f, -0.002f, -knuckle - length * 0.78f)
            points += P3(x * 1.17f, -0.004f, -knuckle - length)
        }
    }
    val mirrored = (side == HandSide.LEFT) xor turnPalm
    return points.map { p ->
        val y = if (turnPalm) -p.y else p.y
        val x = if (mirrored) -p.x else p.x
        offset + P3(x, y * cos(tilt) - p.z * sin(tilt), y * sin(tilt) + p.z * cos(tilt)) * scale
    }
}
