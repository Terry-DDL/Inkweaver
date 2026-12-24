package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LegOrder
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.form.WaveAxis
import dev.inkweaver.app.sound.VoiceSounds
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-33 / IW-39: tests 200 random & hostile `life` objects with random `motion`, touch timing, and voice mapping. */
class LifePlayerTest {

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
    fun touchMovesPromptlyAndSecondTouchQueuesForNextStep() {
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

        // Second touch while away queues to fire right when current step ends.
        player.triggerTouch(0f, 7f)
        var peakScale = 1f
        repeat(120) {
            player.advance(1f / 60f, 0f, 7f)
            peakScale = maxOf(peakScale, player.scaleMul)
        }
        assertTrue("Queued second touch must have triggered SWELL, peakScale=$peakScale", peakScale > 1.08f)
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
