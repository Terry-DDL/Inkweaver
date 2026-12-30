package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.Bond
import dev.inkweaver.app.form.BondSpace
import dev.inkweaver.app.form.LegOrder
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.form.WaveAxis
import dev.inkweaver.app.sound.VoiceSounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-33 / IW-39: tests 200 random & hostile `life` objects with random `motion`, touch timing, and voice mapping. */
class LifePlayerTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 60f
    private val quietBond = Bond(BondSpace(give = 0f, follow = 0f), emptyMap())

    @Test
    fun whileItWaitsItStaysWhereItIsWhateverItWasDoingAndGoesOnAfterwards() {
        val random = Random(MadeUpBeings.seed())
        repeat(60) {
            val motion = MotionParams(carry = MotionCarry.entries.random(random))
            val player = LifePlayer(LifePlan(motion = motion), 0.3f + random.nextFloat(), emptyList(), seed = random.nextLong(), legs = random.nextInt(13))
            val head = 3f + random.nextFloat() * 4f
            repeat(random.nextInt(900)) { player.advance(0.05f, 0f, head) }
            player.waiting = true
            // A second to come to rest.
            repeat(20) { player.advance(0.05f, 0f, head) }
            val x = player.posX
            val z = player.posZ
            val height = player.altitude
            repeat(600) {
                player.advance(0.05f, 0f, head)
                assertTrue("$motion went off", hypot(player.posX - x, player.posZ - z) < 0.1f)
                assertEquals("$motion left its height", height, player.altitude, 0.01f)
            }
            player.waiting = false
            player.lead(x + 2f, z)
            repeat(100) { player.advance(0.05f, 0f, head) }
            assertTrue("$motion does not move again", hypot(player.posX - x, player.posZ - z) > 0.3f)
        }
    }

    @Test
    fun aBeingInTheAirStopsAndHoversWhileItWaits() {
        val seed = MadeUpBeings.seed()
        val random = Random(seed)
        val flyers = dev.inkweaver.app.paint.EntranceTest().stages().filter { it.second.life.alive && it.second.life.flies }
        assertTrue(flyers.isNotEmpty())
        for ((name, stage) in flyers.shuffled(random).take(6)) {
            val life = stage.life
            val head = floatArrayOf(0f, 1.6f, 3f + random.nextFloat() * 4f, 0f, -1f)
            var t = 0f
            fun run(secs: Float) = repeat((secs * 30).toInt()) { t += 1f / 30f; life.advance(t, head) }
            run(4f + random.nextFloat() * 20f)
            val flight = life.flight ?: continue
            fun place() = floatArrayOf(flight.x, flight.y, flight.z)
            fun gone(a: FloatArray) = hypot(hypot(flight.x - a[0], flight.z - a[2]), flight.y - a[1])
            life.waiting = true
            // It slows and turns to the person.
            run(6f)
            val rest = place()
            val beat = life.cyclePhase
            run(2f)
            assertTrue("$name (seed $seed) flew ${gone(rest)} m in 2 s", gone(rest) < 0.1f)
            assertTrue("$name (seed $seed): its wings stopped", life.cyclePhase != beat)
            life.waiting = false
            var far = 0f
            repeat(20) { run(0.5f); far = maxOf(far, gone(rest)) }
            assertTrue("$name (seed $seed) did not go on: $far m", far > 0.3f)
        }
    }

    @Test
    fun aWalkAroundItMovesTheHeadWithinReachAndLeavesTheBodyInPlace() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(24) {
            val heading = rng.nextFloat() * 2f * PI.toFloat()
            val faceOff = (rng.nextFloat() - 0.5f) * 1.5f
            val side = if (rng.nextBoolean()) 1f else -1f
            val p = LifePlayer(
                LifePlan(bond = quietBond), 0.2f + rng.nextFloat() * 0.6f, emptyList(), heading,
                seed = rng.nextLong(), faceOff = faceOff, long = rng.nextBoolean(), legs = rng.nextInt(13),
            )
            for (frame in 0..1200) {
                val bearing = frame / 1200f * 2f * PI.toFloat()
                val a = heading + faceOff + bearing * side
                p.lookX = -cos(a); p.lookZ = -sin(a)
                p.advance(dt, 3f * cos(a), 3f * sin(a))
                assertTrue("seed $seed body turned at frame $frame", abs(LifePlayer.wrapAngle(p.heading - heading)) < 0.02f)
                assertTrue("seed $seed exceeded neck reach", abs(p.lookYaw) < 1.05f)
                if (frame == 150) assertTrue("seed $seed did not track within reach", p.lookYaw * side > 0.5f)
                if (frame == 600) assertTrue("seed $seed kept tracking behind its back", abs(p.lookYaw) < 0.06f)
            }
            assertTrue("seed $seed walked away", hypot(p.posX, p.posZ) < 0.02f)
        }
    }

    @Test
    fun aTouchTurnsItBrieflyThenItSettlesAtAnAngle() {
        val p = LifePlayer(LifePlan(bond = quietBond), 0.35f, emptyList())
        val side = PI.toFloat() / 2f
        p.triggerTouch(0f, 3f)
        repeat(105) { p.advance(dt, 0f, 3f) }
        assertTrue("never turned to the touch", abs(p.heading - side) < 0.25f)
        repeat(240) { p.advance(dt, 0f, 3f) }
        assertTrue("did not settle obliquely", abs(p.heading - side) in 0.75f..1.35f)
    }

    @Test
    fun aThingKeepsItsDrawnHeadingWhenTheVisitorWalksAroundIt() {
        val drawn = -0.85f
        for (alive in listOf(false, true)) {
            val p = LifePlayer(LifePlan(), 0.6f, emptyList(), alive = alive).apply {
                thing = true
                show(drawn)
                firstSight()
            }
            for (frame in 0..1200) {
                val a = frame / 1200f * 2f * PI.toFloat()
                p.lookX = -cos(a); p.lookZ = -sin(a)
                p.advance(dt, 3f * cos(a), 3f * sin(a))
                assertEquals("thing turned at frame $frame", drawn, p.heading, 0.001f)
            }
        }
    }

    @Test
    fun aPlayfulCuriousTemperTurnsSoonerOfItsOwnAccord() {
        val curious = LifePlayer(LifePlan(temper = LifeTemper(fear = 0f, curiosity = 1f, play = 1f), bond = quietBond), 0.35f, emptyList())
        val wary = LifePlayer(LifePlan(temper = LifeTemper(fear = 1f, curiosity = 0f, play = 0f), bond = quietBond), 0.35f, emptyList())
        var curiousTurn = 0f
        var waryTurn = 0f
        repeat(45 * 60) {
            curious.advance(dt, 0f, 4f)
            wary.advance(dt, 0f, 4f)
            curiousTurn = maxOf(curiousTurn, abs(curious.heading))
            waryTurn = maxOf(waryTurn, abs(wary.heading))
        }
        assertTrue("the curious one never turned", curiousTurn > 1f)
        assertTrue("the wary one turned too readily", waryTurn < 0.05f)
    }

    @Test
    fun aBeingThatFallsOutOfViewComesBackWithinTenSeconds() {
        val p = LifePlayer(LifePlan(bond = quietBond), 0.35f, emptyList())
        p.lookZ = -1f
        repeat(120) { p.advance(dt, 0f, 4f) }
        p.lookX = 1f; p.lookZ = 0f
        var returned = false
        repeat(600) {
            p.advance(dt, 0f, 4f)
            val bearing = kotlin.math.atan2(p.posZ - 4f, p.posX)
            if (abs(bearing) <= 0.5f && hypot(p.posX, p.posZ - 4f) <= 6.5f) returned = true
        }
        assertTrue("the being stayed out of view", returned)
    }

    @Test
    fun twoHundredRandomAndBrokenLifePlansWithRandomMotionNeverBreakSafetyRules() {
        val rng = Random(20261224)
        val actions = LifeAction.entries
        val carries = MotionCarry.entries
        val axes = WaveAxis.entries
        val orders = LegOrder.entries
        val dt = 1f / 60f
        val headX = 5f
        val headZ = 5f
        val obstacles = listOf(Obstacle(-3f, -2f, 1.5f), Obstacle(3f, -3f, 1.8f))

        for (i in 0 until 200) {
            val size = when (i % 5) {
                0 -> 0.95f
                1 -> -1f
                2 -> Float.NaN
                else -> rng.nextFloat()
            }
            val safeSize = if (size.isFinite()) size.coerceIn(0f, 1f) else 0.4f
            val radius = 0.3f + rng.nextFloat() * 1.4f
            val motion = MotionParams(
                carry = carries[rng.nextInt(carries.size)],
                wave = rng.nextFloat() * 1.5f - 0.2f,
                waveAxis = axes[rng.nextInt(axes.size)],
                waveLen = 0.1f + rng.nextFloat() * 4.5f,
                spring = rng.nextFloat() * 1.4f - 0.2f,
                stride = rng.nextFloat() * 3.0f,
                tempo = rng.nextFloat() * 4.0f,
                lift = rng.nextFloat() * 2.0f,
                order = orders[rng.nextInt(orders.size)],
                lean = rng.nextFloat() * 1.5f,
                squash = rng.nextFloat() * 1.5f,
                headingDeg = rng.nextFloat() * 400f - 200f,
            ).clamped()
            val steps = List(rng.nextInt(1, 7)) {
                LifeStep(
                    action = actions[rng.nextInt(actions.size)],
                    far = if (i % 7 == 0) 999f else rng.nextFloat() * 8f,
                    speed = if (i % 9 == 0) 100f else 0.2f + rng.nextFloat() * 2.3f,
                    strength = rng.nextFloat() * 2f - 0.5f,
                    times = rng.nextInt(1, 6),
                    secs = if (i % 11 == 0) 99f else 0.2f + rng.nextFloat() * 3.8f,
                )
            }
            val plan = LifePlan(
                mood = "rand_$i",
                size = safeSize,
                idle = if (i % 3 == 0) listOf(LifeStep(LifeAction.LOOK, secs = 0.5f)) else emptyList(),
                touch = listOf(steps),
                voice = LifeVoice(VoiceFamily.entries[rng.nextInt(VoiceFamily.entries.size)]),
                motion = motion,
            )
            val player = LifePlayer(plan, radius = radius, obstacles = obstacles)
            val minAllowed = if (safeSize > 0.7f) maxOf(3.0f, 0.8f + radius) else 0.8f + radius

            player.triggerTouch(headX, headZ)
            var prevX = player.posX
            var prevZ = player.posZ
            repeat(60 * 24) {
                player.advance(dt, headX, headZ)
                val dHead = hypot(headX - player.posX, headZ - player.posZ)
                assertTrue("plan $i broke head dist: $dHead < $minAllowed", dHead >= minAllowed - 0.03f)
                val step = hypot(player.posX - prevX, player.posZ - prevZ)
                assertTrue("plan $i jumped: $step", step <= 0.25f)
                assertTrue("plan $i finite", player.posX.isFinite() && player.posZ.isFinite() && player.offsetY.isFinite())
                prevX = player.posX
                prevZ = player.posZ
            }
            // The person goes away: it goes home.
            repeat(60 * 40) { player.advance(dt, 30f, 30f) }
            assertTrue("plan $i did not return home: (${player.posX}, ${player.posZ})", hypot(player.posX, player.posZ) < 0.35f)
        }
    }

    @Test
    fun aSecondTouchBreaksOffTheFirstAnswerAtOnce() {
        val plan = LifePlan(
            mood = "responsive",
            touch = listOf(
                listOf(
                    LifeStep(LifeAction.COME, far = 2.0f, speed = 1.2f, secs = 1.0f),
                    LifeStep(LifeAction.WAIT, secs = 1.0f),
                ),
                listOf(
                    LifeStep(LifeAction.SWELL, strength = 0.9f, secs = 0.8f),
                    LifeStep(LifeAction.HOME, speed = 1.0f, secs = 1.5f),
                ),
            ),
            motion = MotionParams(carry = MotionCarry.GROUND, spring = 0.2f),
        )
        val player = LifePlayer(plan, radius = 0.4f, obstacles = emptyList())
        player.triggerTouch(0f, 7f)
        repeat(9) { player.advance(1f / 60f, 0f, 7f) } // 0.15 s
        assertTrue("The touch must show within 0.15 s, scale=${player.scaleMul}", player.scaleMul > 1.1f)

        // Long after the first, while it is still busy with it: the next answer begins now.
        repeat(111) { player.advance(1f / 60f, 0f, 7f) }
        player.triggerTouch(0f, 7f)
        var peakScale = 1f
        repeat(30) {
            player.advance(1f / 60f, 0f, 7f)
            peakScale = maxOf(peakScale, player.scaleMul)
        }
        assertTrue("The second touch must SWELL within half a second, peakScale=$peakScale", peakScale > 1.08f)
    }

    @Test
    fun speedSmoothlyRaisesSpringAndTempoAndLowersDuty() {
        val base = MotionParams(carry = MotionCarry.GROUND, spring = 0.10f, tempo = 1.0f)
        val slow = LifePlayer(LifePlan(touch = listOf(listOf(LifeStep(LifeAction.LEAVE, far = 4f, speed = 0.5f, secs = 3f))), motion = base), 0.4f, emptyList())
        val fast = LifePlayer(LifePlan(touch = listOf(listOf(LifeStep(LifeAction.LEAVE, far = 4f, speed = 2.0f, secs = 3f))), motion = base), 0.4f, emptyList())
        slow.triggerTouch(0f, 7f); fast.triggerTouch(0f, 7f)
        repeat(30) { slow.advance(1f / 60f, 0f, 7f); fast.advance(1f / 60f, 0f, 7f) }
        assertTrue("Fast (${fast.effSpring}) should raise spring above slow (${slow.effSpring})", fast.effSpring > slow.effSpring)
        assertTrue("Fast (${fast.effTempo}) should raise tempo above slow (${slow.effTempo})", fast.effTempo > slow.effTempo)
        assertTrue("Fast (${fast.duty}) should lower duty below slow (${slow.duty})", fast.duty < slow.duty)
    }

    @Test
    fun fourDefaultTempersPlayAndResetAtHome() {
        for (temper in Temper.entries) {
            val player = LifePlayer(LifeDefaults.forTemper(temper, Voice.CAT), radius = 0.4f, obstacles = emptyList())
            player.triggerTouch(0f, 7f)
            repeat(60 * 18) { player.advance(1f / 60f, 0f, 7f) }
            repeat(60 * 25) { player.advance(1f / 60f, 30f, 30f) }
            assertTrue("$temper ends home", hypot(player.posX, player.posZ) < 0.35f)
            player.reset()
            assertEquals(0f, player.posX, 1e-4f)
            assertEquals(0f, player.posZ, 1e-4f)
            assertEquals(1f, player.scaleMul, 1e-4f)
        }
    }

    @Test
    fun voiceFamiliesMapToNearestExistingSound() {
        for (f in VoiceFamily.entries) {
            val ev = VoiceSounds.eventFor(f)
            if (f == VoiceFamily.NONE) assertNull("$f", ev)
            else assertNotNull("$f", ev)
        }
    }
}
