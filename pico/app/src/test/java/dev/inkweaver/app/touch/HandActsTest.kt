package dev.inkweaver.app.touch

import dev.inkweaver.app.form.P3
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class HandActsTest {
    private val seed = System.nanoTime()

    private fun at(joints: List<P3>, palm: P3) = joints.map { it + (palm - joints[0]) }

    /** A hand through the real filter, one frame each 11 ms, lost where [lost] says. */
    private class Run(val grip: HandGrip = HandGrip { it.pinch }) {
        val filter = HandPoseFilter(HandSide.RIGHT)
        var now = 0L
        var takes = 0
        var letsGo = 0

        fun play(joints: List<P3>, ms: Long, lost: Boolean = false, reaches: Boolean = true) {
            val end = now + ms
            while (now < end) {
                now += 11
                val had = grip.holding
                val pose = if (lost) filter.apply { sample(null, now) }.current(now) else filter.sample(joints, now)
                grip.update(now, Hands(right = pose)) { reaches }
                if (!had && grip.holding) takes++
                if (had && !grip.holding) letsGo++
            }
        }
    }

    @Test fun noHandsDoNothing() {
        val grip = HandGrip { it.pinch }
        val pet = HandPet()
        val call = HandCall()
        val being = BeingSpace(0f, 0f, 1f, 2f)
        for (now in 0L..3_000L step 11) {
            assertNull(grip.update(now, Hands()) { true })
            assertNull(pet.update(Hands(), being))
            assertFalse(call.update(now, Hands(), 1.6f))
        }
    }

    @Test fun onePinchTakesOnceAndDropoutsDoNotLetGo() {
        val random = Random(seed)
        val open = handJoints(TestGesture.OPEN)
        val pinch = handJoints(TestGesture.PINCH)
        repeat(40) {
            val run = Run()
            run.play(open, 200)
            run.play(pinch, 300L + random.nextInt(600))
            repeat(1 + random.nextInt(4)) {
                run.play(pinch, 1L + random.nextInt(200), lost = true)
                run.play(pinch, 120L + random.nextInt(400))
            }
            assertEquals("seed $seed", 1, run.takes)
            assertEquals("seed $seed", 0, run.letsGo)
            run.play(open, 600)
            assertEquals("seed $seed", 1, run.letsGo)
            assertEquals("seed $seed", 1, run.takes)
        }
    }

    @Test fun aPinchBegunElsewhereTakesNothing() {
        val run = Run()
        run.play(handJoints(TestGesture.OPEN), 200)
        run.play(handJoints(TestGesture.PINCH), 400, reaches = false)
        run.play(handJoints(TestGesture.PINCH), 400)
        assertEquals(0, run.takes)
        val appears = Run()
        appears.play(handJoints(TestGesture.PINCH), 600)
        assertEquals(0, appears.takes)
    }

    @Test fun reachIsNearTheThingOrAlongTheRay() {
        val random = Random(seed)
        repeat(60) {
            fun r() = random.nextFloat() * 2f - 1f
            val target = P3(r(), 1.2f + r() * 0.3f, -1f + r() * 0.3f)
            val from = target + P3(r(), r(), 1.5f + random.nextFloat())
            val pose = HandPose.fromPointer(HandRay(from, (target - from).unit()!!), 0.3f, true)!!
            assertTrue("seed $seed", pose.reaches(target, 0.09f, pose.pinchPoint))
            val past = pose.copy(aim = HandRay(from, (target + P3(0.3f, 0.3f, 0f) - from).unit()!!))
            assertFalse("seed $seed", past.reaches(target, 0.09f, past.pinchPoint))
            assertTrue("seed $seed", past.reaches(target, 0.09f, target + P3(0.05f, 0f, 0f)))
        }
    }

    @Test fun aHandStrokesOnceForEachTimeItComes() {
        val random = Random(seed)
        val open = handJoints(TestGesture.OPEN)
        repeat(60) {
            val radius = 0.05f + random.nextFloat() * 2f
            val x = random.nextFloat() * 4f - 2f
            val z = random.nextFloat() * 4f - 2f
            val top = 0.1f + random.nextFloat() * 1.5f
            val head = P3(x + radius + 0.5f, top, z)
            val being = BeingSpace.of(floatArrayOf(x, z, radius, head.x, head.y, head.z, 0.15f))
            fun hand(palm: P3, pinch: Boolean = false) = Hands(
                right = HandPose(HandSide.RIGHT, at(open, palm), UP, pinch = pinch),
            )
            val pet = HandPet()
            val far = P3(x, top * 0.5f, z + radius + 1f)
            for (spot in listOf(P3(x, top * 0.5f, z + radius), head)) {
                assertNull("seed $seed", pet.update(hand(far), being))
                assertNotNull("seed $seed", pet.update(hand(spot), being))
                repeat(20) { assertNull("seed $seed", pet.update(hand(spot), being)) }
                assertNull(pet.update(Hands(), being))
                assertNotNull("seed $seed: a hand that was lost comes anew", pet.update(hand(spot), being))
                pet.update(hand(far), being)
            }
            assertNull("a pinch is not a stroke", pet.update(hand(head, pinch = true), being))
        }
    }

    @Test fun aRaisedOpenPalmCallsAndTheCallStays() {
        val up = handJoints(TestGesture.OPEN, turnPalm = true)
        fun hands(height: Float) = Hands(right = HandPose(HandSide.RIGHT, at(up, P3(0f, height, -0.3f)), UP, palmUp = true))
        val call = HandCall()
        var now = 0L
        fun run(hands: Hands, ms: Long): Boolean {
            var on = false
            val end = now + ms
            while (now < end) { now += 11; on = call.update(now, hands, 1.6f) }
            return on
        }
        assertFalse("a palm in the lap", run(hands(0.7f), 2_000))
        assertFalse("too short", run(hands(1.3f), RAISED_MS - 100))
        assertTrue(run(hands(1.3f), 200))
        assertTrue("it stays", run(Hands(), STAY_MS - 500))
        assertFalse(run(Hands(), 1_000))
    }

    @Test fun aSecondTapSoonCallsOnceAndALoneTapDoesNot() {
        val random = Random(seed)
        repeat(60) {
            val call = HandCall()
            var now = 10_000L
            assertFalse(call.tap(now))
            assertFalse("seed $seed", call.update(now + 11, Hands(), 1.6f))
            now += TWICE_MS + 1 + random.nextInt(3_000)
            assertFalse("seed $seed: too late", call.tap(now))
            now += 1 + random.nextInt(TWICE_MS.toInt())
            assertTrue("seed $seed", call.tap(now))
            assertTrue("seed $seed", call.update(now + 11, Hands(), 1.6f))
            assertFalse("a third starts again", call.tap(now + 100))
        }
    }

    @Test fun theLedHandTurnsItsPalmUpAndItsBrushEndsBelowThePinch() {
        val random = Random(seed)
        repeat(60) {
            val ray = HandRay(P3(0f, 1.6f, 0f), P3(random.nextFloat() - 0.5f, random.nextFloat() * 0.6f - 0.3f, -1f).unit()!!)
            for (side in HandSide.entries) {
                val down = HandPose.fromPointer(ray, 1f, false, side)!!
                val up = HandPose.fromPointer(ray, 1f, false, side, turnedUp = true)!!
                assertTrue("seed $seed", down.palmNormal.y < -0.9f)
                assertTrue("seed $seed", up.palmNormal.y > 0.9f)
                val pressed = HandPose.fromPointer(ray, 1f, true, side)!!
                val tip = HandModel.brushTip(pressed)
                val batch = HandModel.brush(pressed)
                val nearest = (0 until batch.positions.size / 3).minOf { i ->
                    (P3(batch.positions[i * 3], batch.positions[i * 3 + 1], batch.positions[i * 3 + 2]) - tip).length()
                }
                assertTrue("seed $seed tip $nearest", nearest < 0.004f)
                assertTrue("seed $seed", tip.y < pressed.pinchPoint.y)
            }
        }
    }

    @Test fun onlyAHandSeenToOpenLetsGoAndADropForgetsWhatWasOpen() {
        val random = Random(seed)
        val open = handJoints(TestGesture.OPEN)
        val pinch = handJoints(TestGesture.PINCH)
        repeat(40) {
            val lost = Run()
            lost.play(open, 200)
            lost.play(pinch, 300)
            lost.play(pinch, 500L + random.nextInt(2_000), lost = true)
            assertEquals("seed $seed", 1, lost.letsGo)
            assertFalse("seed $seed: a lost hand presses nothing", lost.grip.released)
            val opened = Run()
            opened.play(open, 200)
            opened.play(pinch, 300)
            var released = false
            repeat(60) {
                opened.play(open, 11)
                released = released || opened.grip.released
            }
            assertTrue("seed $seed", released)
            val gone = Run()
            gone.play(open, 200)
            gone.grip.drop()
            gone.play(pinch, 300L + random.nextInt(600))
            assertEquals("seed $seed: it was closed already when the thing came", 0, gone.takes)
        }
    }

    @Test fun onlyTapsOnTheBeingCallAndNoTapIsHeldBackByTheClock() {
        val random = Random(seed)
        repeat(100) {
            val rules = TapRules(HandCall())
            var now = 10_000L
            assertTrue("seed $seed", rules.stroked(now))
            now += random.nextInt(250)
            assertEquals("seed $seed", Tap.TOUCH, rules.tapped(true, now))
            now += 5_000
            assertEquals("seed $seed: elsewhere", Tap.TOUCH, rules.tapped(false, now))
            assertEquals("seed $seed", Tap.TOUCH, rules.tapped(true, now + 50))
            assertEquals("seed $seed", Tap.CALL, rules.tapped(true, now + 100 + random.nextInt(1_000)))
        }
    }

    @Test fun aPressHasOneOwnerFromDownToUp() {
        val random = Random(seed)
        repeat(100) {
            val press = Press()
            val hand = HandSide.entries[random.nextInt(2)]
            // A finger that pokes the being: the hand is there before the press is told of.
            press.down(stroke = true, by = hand)
            press.up()
            assertFalse("seed $seed: the poke is no tap too", press.claim(PressFor.TAP))
            // The hand comes while its press is already down: still one act.
            press.down(by = hand)
            assertTrue("seed $seed", press.stroke(hand))
            assertFalse("seed $seed", press.claim(PressFor.TAP))
            press.up()
            // A drag is no tap at its end, and a press that was tapped strokes no more while it is down.
            press.down(by = hand)
            assertTrue("seed $seed", press.claim(PressFor.DRAW))
            press.up()
            assertFalse("seed $seed", press.claim(PressFor.TAP))
            press.down(by = hand)
            assertTrue("seed $seed", press.claim(PressFor.TAP))
            assertFalse("seed $seed", press.stroke(hand))
            press.up()
            assertTrue("seed $seed: between presses a hand strokes freely", press.stroke(hand))
        }
    }

    @Test fun onlyTheStrokingHandsOwnTouchIsNoTap() {
        val random = Random(seed)
        val open = handJoints(TestGesture.OPEN)
        repeat(100) {
            val radius = 0.1f + random.nextFloat() * 0.6f
            val being = BeingSpace(random.nextFloat() - 0.5f, -1f, radius, radius * 2f)
            val stroking = HandSide.entries[random.nextInt(2)]
            val other = HandSide.entries.first { it != stroking }
            val spot = P3(being.x, being.top * random.nextFloat(), being.z + radius)
            fun hands(): Hands {
                val pose = HandPose(stroking, at(open, spot), UP)
                return if (stroking == HandSide.LEFT) Hands(left = pose) else Hands(right = pose)
            }
            val pet = HandPet()
            val press = Press()
            assertNotNull("seed $seed", pet.update(hands(), being))
            assertEquals("seed $seed", stroking, pet.touchedBy)
            // The hand stays near. A tap from afar, and a touch of the other hand, are their own.
            for (by in listOf(null, other)) {
                press.down(pet.pressIsStroke(by), by)
                // And the stroke that goes on does not take it.
                assertTrue("seed $seed", press.stroke(stroking))
                assertTrue("seed $seed: $by is a tap", press.claim(PressFor.TAP))
                press.up()
            }
            // Its own touch is not a tap, the one after it is.
            press.down(pet.pressIsStroke(stroking), stroking); press.up()
            assertFalse("seed $seed", press.claim(PressFor.TAP))
            press.down(pet.pressIsStroke(stroking), stroking); press.up()
            assertTrue("seed $seed", press.claim(PressFor.TAP))
            // A hand that is no longer tracked has no touch left to be counted.
            pet.update(Hands(), being); assertNotNull("seed $seed", pet.update(hands(), being))
            pet.update(Hands(), being)
            assertFalse("seed $seed: lost", pet.touching)
            assertFalse("seed $seed: lost", pet.pressIsStroke(stroking))
        }
    }
}
