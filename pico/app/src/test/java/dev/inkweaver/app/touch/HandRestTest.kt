package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import dev.inkweaver.app.form.Choice
import dev.inkweaver.app.form.ChoiceSignLayout
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.content.STILL
import dev.inkweaver.app.content.STILL_EVERY_MS
import dev.inkweaver.app.content.built
import dev.inkweaver.app.form.SignFollow
import dev.inkweaver.app.form.SignV
import dev.inkweaver.app.form.signRotate
import dev.inkweaver.app.form.signArea
import dev.inkweaver.app.form.choicesOfRules
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HandRestTest {
    @get:Rule val seed = TestSeed

    private fun HandRest.hold(from: Long, to: Long, under: Any?, among: Boolean = false, blocked: Boolean = false): Any? {
        var out = shown
        for (ms in from..to step 10) out = step(ms, under, among, blocked)
        return out
    }

    @Test
    fun signsComeAfterHalfASecondAndGoAfterTheHandHasLeft() {
        val rest = HandRest()
        assertNull(rest.hold(0, 490, "a"))
        assertEquals("a", rest.step(500, "a", false, false))
        assertEquals("a", rest.hold(510, 1290, null))
        assertNull(rest.step(1310, null, false, false))
    }

    @Test
    fun theWayToTheSignsKeepsThemEvenAcrossAnotherThing() {
        val rest = HandRest()
        rest.hold(0, 600, "a")
        assertEquals("a", rest.hold(610, 3000, "b", among = true))
        assertEquals("a", rest.hold(3010, 5000, null, among = true))
        // Off the way, resting on another thing: the first signs have their time to leave, then its signs take the place.
        assertEquals("a", rest.hold(5010, 5800, "b"))
        assertEquals("b", rest.step(5810, "b", false, false))
    }

    @Test
    fun aTakenSignPutsThemAwayUntilTheHandHasLeftTheThing() {
        val rest = HandRest()
        rest.hold(0, 600, "a")
        rest.took()
        assertNull(rest.hold(610, 2000, "a"))
        rest.hold(2010, 2100, null)
        assertEquals("a", rest.hold(2110, 2700, "a"))
    }

    @Test
    fun noSignsWithTheBrushInTheHand() {
        val rest = HandRest()
        assertNull(rest.hold(0, 2000, "a", blocked = true))
        rest.hold(2010, 2700, "a")
        assertNull(rest.step(2710, "a", true, blocked = true))
    }

    @Test
    fun theRayMeetsTheThingWhereverItStandsAndNotBesideIt() {
        val random = Random(seed.value)
        repeat(200) {
            val eye = P3(0f, 1.6f, 7f)
            val w = 0.2f + random.nextFloat() * 2f
            val h = 0.2f + random.nextFloat() * 3f
            val x = random.nextFloat() * 8f - 4f
            val z = random.nextFloat() * 4f - 4f
            val seen = Seen.of(corners(-w / 2, 0f, -w / 4, w / 2, h, w / 4, x, 0f, z, random.nextFloat() * 6f, 1f), eye)
            fun to(at: P3) = HandRay(eye, (at - eye).unit()!!)
            assertNotNull(to(P3(seen.top.x, h / 2, seen.top.z)).meets(seen))
            assertNull(to(P3(seen.top.x + seen.halfWidth * 2.5f + 0.2f, h / 2, seen.top.z)).meets(seen))
            assertNull(to(P3(seen.top.x, h * 1.3f + 0.4f, seen.top.z)).meets(seen))
        }
    }

    @Test
    fun aFarThingsSignsHangNearerAndCoverTheSameOfTheView() {
        val random = Random(seed.value)
        repeat(200) {
            val eye = P3(0f, 1.6f, 0f)
            val far = Seen(P3(random.nextFloat() * 30f - 15f, random.nextFloat() * 12f, -8f - random.nextFloat() * 30f), 0f, 4f)
            val near = far.within(eye, 6f)
            assertEquals(6f, (near.top - eye).length(), 0.001f)
            val a = (far.top - eye).unit()!!
            val b = (near.top - eye).unit()!!
            assertEquals(0f, (a - b).length(), 0.001f)
            assertEquals(far.halfWidth / (far.top - eye).length(), near.halfWidth / 6f, 0.001f)
        }
    }

    @Test
    fun aRayAtASignFindsItAndTheRoomKeepsItOut() {
        val words = listOf("Come closer", "Move away", "Change color", "Shed petals", "Blow bubbles", "Turn away", "Make mist", "Spread out", "Shine")
        val random = Random(seed.value)
        repeat(300) {
            val eye = P3(0f, 1.6f, 0f)
            val top = P3(random.nextFloat() * 4f - 2f, 0.4f + random.nextFloat() * 1.8f, -3f - random.nextFloat() * 3f)
            val seen = Seen(top, 0f, 0.2f + random.nextFloat())
            val layout = ChoiceSignLayout.places(words.shuffled(random).take(1 + random.nextInt(3)), SignV(top.x, top.y, top.z), seen.halfWidth, SignV(eye.x, eye.y, eye.z), { it.length * 0.5f })
            val room = SignRoom(eye, seen, layout)
            for ((i, sign) in layout.places.withIndex()) {
                val ray = HandRay(eye, (P3(sign.center.x, sign.center.y, sign.center.z) - eye).unit()!!)
                assertEquals(sign.word, i, ray.signUnder(layout))
                assertTrue("${sign.word} is outside", room.holds(ray))
            }
            val away = HandRay(eye, (P3(top.x, top.y + 8f, top.z) - eye).unit()!!)
            assertEquals(-1, away.signUnder(layout))
            assertTrue(!room.holds(away))
        }
    }

    @Test
    fun aHandOnTheOuterEdgeOfAGrownSignKeepsItAndTakesIt() {
        val words = listOf("Come closer", "Move away", "Change color", "Shed petals", "Blow bubbles", "Turn away", "Make mist")
        val random = Random(seed.value)
        repeat(100) {
            val eye = P3(0f, 1.6f, 0f)
            val top = P3(random.nextFloat() * 4f - 2f, 0.4f + random.nextFloat() * 1.8f, -3f - random.nextFloat() * 3f)
            val seen = Seen(top, 0f, 0.2f + random.nextFloat())
            val layout = ChoiceSignLayout.places(words.shuffled(random).take(1 + random.nextInt(3)), SignV(top.x, top.y, top.z), seen.halfWidth, SignV(eye.x, eye.y, eye.z), { it.length * 0.5f })
            val room = SignRoom(eye, seen, layout)
            for ((i, sign) in layout.places.withIndex()) {
                val area = sign.signArea()
                // The side that faces away from the thing, at the top, the middle and the bottom of the grown sign.
                val outward = if ((sign.center.x - top.x) * sign.right.x + (sign.center.z - top.z) * sign.right.z < 0f) -1f else 1f
                for (y in listOf(area.top * 0.98f, 0f, area.bottom * 0.98f)) {
                    val at = sign.center + sign.right * (outward * area.halfW * 0.98f) + sign.up * y
                    val ray = HandRay(eye, (P3(at.x, at.y, at.z) - eye).unit()!!)
                    val rest = HandRest()
                    rest.hold(0, 600, "a")
                    var shown: Any? = null
                    for (ms in 610L..2610L step 10) shown = rest.step(ms, null, room.holds(ray), false)
                    assertEquals("${sign.word} went away", "a", shown)
                    assertEquals(sign.word, i, ray.signUnder(layout))
                }
            }
        }
    }

    @Test
    fun sceneryNeverGetsAChoiceThatMovesIt() {
        val random = Random(seed.value)
        repeat(300) {
            val rules = List(1 + random.nextInt(8)) {
                val kind = ActKind.entries.random(random)
                ActRule(
                    ActWhen.TOUCH, kind, target = if (random.nextBoolean()) "" else "door", amount = 0.5f,
                    step = if (kind == ActKind.STEP) LifeAction.entries.random(random) else null,
                )
            }
            for (choice in choicesOfRules(rules)) {
                val rule = choice.rule!!
                val still = rule.kind in setOf(ActKind.LIGHT, ActKind.COLOR, ActKind.DROPS, ActKind.DUST) ||
                    rule.kind == ActKind.TURN && rule.target.isNotEmpty() ||
                    rule.kind == ActKind.STEP && rule.step in setOf(
                        LifeAction.GLOW, LifeAction.PETALS, LifeAction.INK_RIPPLE, LifeAction.WATER_RING,
                        LifeAction.MIST, LifeAction.BUBBLES, LifeAction.SPARKS,
                    )
                assertTrue("$rule moves it", still)
            }
        }
    }

    @Test
    fun aChosenRuleBeginsWhileItsLastPlayingStillRuns() {
        var fired = 0
        val player = ActPlayer(listOf(ActRule(ActWhen.TOUCH, ActKind.LIGHT, amount = 1f, secs = 5f))) { fired++ }
        player.choose(0)
        repeat(20) { player.advance(0.05f) }
        player.choose(0)
        assertEquals(2, fired)
    }

    @Test
    fun aChosenStepIsPerformedAtOnceWhateverElseItWasDoing() {
        val player = LifePlayer(LifePlan(), 0.6f, emptyList(), alive = false)
        player.choose(listOf(LifeStep(LifeAction.SWAY, strength = 1f, secs = 4f)), 0f, 7f)
        repeat(20) { player.advance(0.05f, 0f, 7f) }
        player.choose(listOf(LifeStep(LifeAction.GLOW)), 0f, 7f)
        player.advance(0.05f, 0f, 7f)
        assertEquals(LifeAction.GLOW, player.worldFx)
    }

    private fun P3.s() = SignV(x, y, z)
    private fun SignV.p() = P3(x, y, z)

    private val anyWords = listOf("Come closer", "Move away", "Change color", "Shed petals", "Blow bubbles", "Turn away", "Make mist")

    @Test
    fun theSignsStayWithAMovingThingTurnedToTheEyeAndAreStillTaken() {
        val random = Random(seed.value)
        repeat(200) {
            val eye = P3(0f, 1.6f, 0f)
            val from = P3(random.nextFloat() * 4f - 2f, 0.3f + random.nextFloat() * 1.8f, -2f - random.nextFloat() * 3f)
            val layout = ChoiceSignLayout.places(anyWords.shuffled(random).take(1 + random.nextInt(3)), from.s(), 0.2f + random.nextFloat(), eye.s(), { it.length * 0.5f })
            val follow = SignFollow(eye.s(), from.s())
            // Any way at up to a brisk walk, and up and down, at 30 to 90 frames a second.
            val go = P3(random.nextFloat() - 0.5f, (random.nextFloat() - 0.5f) * 0.4f, random.nextFloat() - 0.5f).unit()!! * (0.3f + random.nextFloat() * 1.5f)
            val dt = 1f / (30 + random.nextInt(61))
            var top = from
            repeat((1.5f / dt).toInt()) {
                top += go * dt
                val before = follow.toStage(from.s())
                follow.step(top.s(), eye.s(), dt)
                assertTrue("fell behind", (follow.toStage(from.s()).p() - top).length() <= 0.05f)
                assertTrue("jumped", (follow.toStage(from.s()).p() - before.p()).length() <= go.length() * dt + 0.011f)
            }
            for ((i, sign) in layout.places.withIndex()) {
                val at = follow.toStage(sign.center).p()
                val look = (at - eye).unit()!!
                assertEquals("turned away", 1f, -signRotate(follow.turn, sign.normal).p().dot(look), 1e-3f)
                // The same size to the eye as when it was made.
                assertEquals((sign.center.p() - eye).length(), (at - eye).length() / follow.scale, 1e-3f)
                assertEquals(sign.word, i, HandRay(eye, look).built(follow).signUnder(layout))
            }
        }
    }

    @Test
    fun aHandThatStaysWhereTheThingWasLosesItsSigns() {
        val random = Random(seed.value)
        repeat(100) {
            val eye = P3(0f, 1.6f, 0f)
            val top = P3(random.nextFloat() - 0.5f, 0.8f + random.nextFloat(), -3f - random.nextFloat() * 2f)
            val seen = Seen(top, 0f, 0.2f + random.nextFloat() * 0.3f)
            val layout = ChoiceSignLayout.places(anyWords.shuffled(random).take(1 + random.nextInt(3)), top.s(), seen.halfWidth, eye.s(), { it.length * 0.5f })
            val room = SignRoom(eye, seen, layout)
            val follow = SignFollow(eye.s(), top.s())
            val hand = HandRay(eye, (top - eye).unit()!!)
            val rest = HandRest()
            rest.hold(0, 600, "a")
            assertTrue(room.holds(hand.built(follow)))
            // It goes a quarter round the person; the hand does not move.
            follow.step(P3(-top.z, top.y, top.x).s(), eye.s(), 1f)
            assertTrue("the room stayed behind", !room.holds(hand.built(follow)))
            var shown: Any? = "a"
            for (ms in 610L..2610L step 10) shown = rest.step(ms, null, room.holds(hand.built(follow)), false)
            assertNull(shown)
        }
    }

    @Test
    fun whileItsSignsAreOutItDoesNotSetOutForANewWalk() {
        val random = Random(seed.value)
        repeat(40) {
            val player = LifePlayer(LifePlan(), 0.3f + random.nextFloat(), emptyList(), seed = random.nextLong())
            val head = 3f + random.nextFloat() * 4f
            repeat(random.nextInt(600)) { player.advance(0.05f, 0f, head) }
            val still = listOf(STILL.step!!)
            var x = 0f
            var z = 0f
            for (frame in 0 until 600) {
                if (frame % (STILL_EVERY_MS / 50).toInt() == 0) player.choose(still, 0f, head)
                player.advance(0.05f, 0f, head)
                // A second to come to rest.
                if (frame == 20) { x = player.posX; z = player.posZ }
                if (frame > 20) assertTrue("walked off", hypot(player.posX - x, player.posZ - z) < 0.1f)
            }
        }
    }

    private fun box(at: P3, half: Float, high: Float) = corners(-half, 0f, -half, half, high, half, at.x, 0f, at.z)

    private fun towards(eye: P3, at: P3) = HandRay(eye, (at - eye).unit()!!)

    @Test
    fun aBeingPastItsReachLosesItsSignsAtOnceEvenWithTheHandOnThem() {
        val random = Random(seed.value)
        repeat(100) {
            val eye = P3(0f, 1.6f, 0f)
            val half = 0.1f + random.nextFloat()
            val high = 0.2f + random.nextFloat() * 3f
            val way = random.nextFloat() * 6f
            fun away(m: Float) = P3(kotlin.math.cos(way) * m, 0f, kotlin.math.sin(way) * m)
            fun thing(m: Float, being: Boolean) = HandThing("a", box(away(m), half, high), emptyList(), {}, being = being)
            // Anywhere before its reach: a large fish swims farther off than its signs hang.
            val near = 1.7f + random.nextFloat() * (SignTurn.REACH_M - 1.8f)
            val far = SignTurn.REACH_M + half * 1.5f + 0.05f + random.nextFloat() * 20f
            val ray = towards(eye, P3(away(near).x, high / 2f, away(near).z))
            val turn = SignTurn()
            var shown: HandThing? = null
            for (ms in 0L..600L step 10) shown = turn.step(ms, ray, eye, listOf(thing(near, true)), false, false)
            assertNotNull(shown)
            // It has gone off; the hand stays on a sign all the while.
            for (ms in 610L..3000L step 10) {
                assertNull("still out", turn.step(ms, ray, eye, listOf(thing(far, true)), true, false))
                assertTrue(!turn.wait(ms, STILL_EVERY_MS))
            }
            // None open out there either, but a thing that only stands has them from afar.
            val there = towards(eye, P3(away(far).x, high / 2f, away(far).z))
            val being = SignTurn()
            val standing = SignTurn()
            for (ms in 0L..600L step 10) shown = being.step(ms, there, eye, listOf(thing(far, true)), false, false)
            assertNull(shown)
            for (ms in 0L..600L step 10) shown = standing.step(ms, there, eye, listOf(thing(far, false)), false, false)
            assertNotNull(shown)
        }
    }

    @Test
    fun aLongBeingIsAsNearAsItsNearestSide() {
        val eye = P3(0f, 1.6f, 0f)
        for (yaw in listOf(0f, 0.7f, (Math.PI / 2).toFloat())) {
            val body = corners(-3f, 0f, -0.5f, 3f, 2f, 0.5f, 0f, 0f, -SignTurn.REACH_M - 0.3f, yaw)
            val fish = HandThing("fish", body, emptyList(), {}, being = true)
            val turn = SignTurn()
            var shown: HandThing? = null
            for (ms in 0L..600L step 10) shown = turn.step(ms, towards(eye, P3(0f, 1f, -SignTurn.REACH_M - 0.3f)), eye, listOf(fish), false, false)
            assertNotNull("yaw $yaw", shown)
        }
    }

    @Test
    fun aChosenActRunsToItsEndAndOnlyThenTheSignsComeBack() {
        val random = Random(seed.value)
        repeat(30) {
            val eye = P3(0f, 1.6f, 0f)
            val at = P3(0f, 0f, -3f)
            val player = LifePlayer(LifePlan(), 0.3f + random.nextFloat() * 0.5f, emptyList(), seed = random.nextLong(), alive = false)
            val secs = 6f + random.nextFloat() * 6f
            val act = LifeStep(LifeAction.SWAY, strength = 1f, secs = secs)
            var waits = 0
            val thing = HandThing(
                "a", box(at, 0.5f, 1f), emptyList(),
                { c -> if (c === STILL) waits++; player.choose(listOfNotNull(c.step), 0f, 7f) },
                being = true, busy = { player.acting }, hold = { player.waiting = it },
            )
            val turn = SignTurn()
            val ray = towards(eye, P3(0f, 0.5f, -3f))
            var ms = 0L
            fun frame(hand: HandRay?): HandThing? {
                ms += 50
                val shown = turn.step(ms, hand, eye, listOf(thing), false, false)
                if (shown != null && turn.wait(ms, STILL_EVERY_MS)) shown.play(STILL)
                player.advance(0.05f, 0f, 7f)
                return shown
            }
            var shown: HandThing? = null
            repeat(20) { shown = frame(ray) }
            assertTrue(player.waiting)
            turn.take(shown!!, Choice("Sway", step = act))
            assertTrue(!player.waiting)
            waits = 0
            val from = ms
            var frames = 0
            // The hand leaves and comes back, again and again.
            while (player.acting || frames == 0) {
                assertNull("signs during the act", frame(if (frames / 30 % 2 == 0) ray else null))
                assertTrue("never ends", ++frames < 600)
            }
            assertEquals(0, waits)
            assertTrue("cut short after ${ms - from} ms of $secs s", ms - from >= (secs * 900).toLong())
            repeat(20) { shown = frame(ray) }
            assertNotNull(shown)
            assertTrue(player.waiting)
        }
    }

    @Test
    fun sceneryKeepsItsExistingTimeLimitForTheWaitChoice() {
        val eye = P3(0f, 1.6f, 0f)
        val thing = HandThing("a", box(P3(0f, 0f, -3f), 0.5f, 1f), emptyList(), {})
        val turn = SignTurn()
        val ray = towards(eye, P3(0f, 0.5f, -3f))
        val waits = ArrayList<Long>()
        for (ms in 0L..30_000L step 10) {
            val shown = turn.step(ms, ray, eye, listOf(thing), false, false)
            assertTrue(ms < 600 || shown != null)
            if (turn.wait(ms, STILL_EVERY_MS)) waits += ms
        }
        assertTrue(waits.size >= 11)
        assertTrue("held too long", waits.last() - waits.first() <= SignTurn.WAIT_FOR_MS)
    }

    @Test
    fun theRayBrakesABeingBeforeItsSignsAppearAndHoldsForOneSecondAfterLeaving() {
        val random = Random(seed.value)
        repeat(20) {
            val eye = P3(0f, 1.6f, 0f)
            val x = random.nextFloat() - 0.5f
            val z = -3f - random.nextFloat() * 5f
            var holds = false
            val body = HandThing("body", box(P3(x, 0f, z), 0.5f, 1f), emptyList(), {},
                being = true, hold = { holds = it })
            val turn = SignTurn()
            val ray = towards(eye, P3(x, 0.5f, z))
            val list = listOf(body.at(body.corners))
            assertNull(turn.step(0, ray, eye, list, false, false))
            assertTrue("body should already be braking", holds)
            turn.step(20, null, eye, list, false, false)
            turn.step(1_019, null, eye, list, false, false)
            assertTrue("released before one second", holds)
            turn.step(1_020, null, eye, list, false, false)
            assertTrue("still held after one second", !holds)
        }
    }

    @Test
    fun tremblingAndTheWayToTheSignsKeepHoldingTheSameBeing() {
        val eye = P3(0f, 1.6f, 0f)
        var near = false
        var other = false
        val body = HandThing("first", box(P3(0f, 0f, -3f), 0.5f, 1f), emptyList(), {},
            being = true, hold = { near = it })
        val second = HandThing("second", box(P3(3f, 0f, -4f), 0.5f, 1f), emptyList(), {},
            being = true, hold = { other = it })
        val ray = towards(eye, P3(0f, 0.5f, -3f))
        val away = towards(eye, P3(3f, 0.5f, -4f))
        val things = listOf(body, second)
        val turn = SignTurn()
        turn.step(0, ray, eye, things, false, false)
        assertEquals(body, turn.step(500, ray, eye, things, false, false))
        for (t in 600L..14_600L step 2000L) {
            turn.step(t, null, eye, things, false, false)
            assertTrue("a brief miss released the body", near)
            assertEquals(body, turn.step(t + 900L, away, eye, things, true, false))
            assertTrue("the corridor should hold the first body only", near && !other)
        }
        turn.step(16_000, away, eye, things, false, false)
        assertTrue("the second body independently brakes", near && other)
        turn.step(17_000, away, eye, things, false, false)
        assertTrue("the first body should have been released", !near && other)
    }

    @Test
    fun returnAndReplacingTheWorldReleaseWhatWasHeld() {
        val eye = P3(0f, 1.6f, 0f)
        val ray = towards(eye, P3(0f, 0.5f, -3f))
        var held = false
        val turn = SignTurn()
        val thing = HandThing("old world", box(P3(0f, 0f, -3f), 0.5f, 1f), emptyList(), {},
            being = true, hold = { held = it })
        turn.step(0, ray, eye, listOf(thing), false, false)
        assertTrue(held)
        turn.clear()
        assertTrue("Return left the body held", !held)
        turn.step(10, ray, eye, listOf(thing), false, false)
        assertTrue(held)
        turn.step(20, null, eye, emptyList(), false, false)
        assertTrue("a removed body kept its hold", !held)
    }

    @Test
    fun aRuleIsUnderWayUntilItAndWhatComesAfterItAreDone() {
        val random = Random(seed.value)
        repeat(100) {
            val first = ActRule(ActWhen.TOUCH, ActKind.entries.random(random), amount = 0.5f, secs = random.nextFloat() * 6f, stay = random.nextBoolean())
            val then = ActRule(ActWhen.AFTER, ActKind.TURN, amount = 0.5f, secs = 1f + random.nextFloat() * 3f, after = 0)
            val player = ActPlayer(listOf(first, then))
            assertTrue(!player.playing(0))
            player.choose(0)
            var frames = 0
            while (player.playing(0)) { player.advance(0.05f); assertTrue("never over: $first", ++frames < 2000) }
            assertTrue("over while the next still runs", !player.playing(1))
        }
    }
}
