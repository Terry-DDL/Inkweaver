package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeDefaults
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeVoice
import dev.inkweaver.app.form.Temper
import dev.inkweaver.app.form.Voice
import dev.inkweaver.app.form.VoiceFamily
import dev.inkweaver.app.sound.VoiceSounds
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-33: tests 200 random & hostile `life` objects plus default temper lists and voice family mapping. */
class LifePlayerTest {

    @Test
    fun twoHundredRandomAndBrokenLifePlansNeverBreakSafetyRules() {
        val rng = Random(20261223)
        val actions = LifeAction.entries
        val dt = 1f / 60f
        val headX = 5f
        val headZ = 5f
        val obstacles = listOf(Obstacle(-3f, -2f, 1.5f), Obstacle(3f, -3f, 1.8f))

        for (i in 0 until 200) {
            val size = when (i % 5) {
                0 -> 0.95f // large (>0.7): must stay >= 3.0 m
                1 -> -1f   // broken negative
                2 -> Float.NaN
                else -> rng.nextFloat()
            }
            val safeSize = if (size.isFinite()) size.coerceIn(0f, 1f) else 0.4f
            val radius = 0.3f + rng.nextFloat() * 1.4f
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
            )
            val player = LifePlayer(plan, radius = radius, obstacles = obstacles)
            val minAllowed = if (safeSize > 0.7f) maxOf(3.0f, 0.8f + radius) else 0.8f + radius

            player.triggerTouch(headX, headZ)
            var prevX = player.posX
            var prevZ = player.posZ
            // 12 s answer + generous return time (up to 12 s more at slow speed).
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
            assertTrue("plan $i did not return home: (${player.posX}, ${player.posZ})", hypot(player.posX, player.posZ) < 0.35f)
        }
    }

    @Test
    fun fourDefaultTempersPlayAndResetAtHome() {
        for (temper in Temper.entries) {
            val player = LifePlayer(LifeDefaults.forTemper(temper, Voice.CAT), radius = 0.4f, obstacles = emptyList())
            player.triggerTouch(0f, 7f)
            repeat(60 * 18) { player.advance(1f / 60f, 0f, 7f) }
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
            if (f == VoiceFamily.NONE || f == VoiceFamily.WIND) assertNull("$f", ev)
            else assertNotNull("$f", ev)
        }
    }
}
