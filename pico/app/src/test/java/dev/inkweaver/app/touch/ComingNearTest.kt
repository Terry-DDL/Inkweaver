package dev.inkweaver.app.touch

import dev.inkweaver.app.form.ActKind
import dev.inkweaver.app.form.ActRule
import dev.inkweaver.app.form.ActWhen
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-47: continuous proximity, scenery wake, hysteresis, and near/away/touch-at-reach rules. */
class ComingNearTest {

    @Test
    fun pathThroughHundredRandomWorldsAnswersWithoutJumpsAndRests() {
        val rng = Random(4700)
        val dt = 0.05f
        repeat(100) { w ->
            val count = 10 + rng.nextInt(15)
            val wakes = ArrayList<SceneryWake>(count)
            repeat(count) {
                val r = 0.2f + rng.nextFloat() * 1.4f
                val slender = rng.nextInt(4) == 0
                val heavy = !slender && r > 0.9f
                val light = rng.nextInt(3) == 0
                val shed = rng.nextInt(4) == 0
                wakes += SceneryWake(
                    x = (rng.nextFloat() - 0.5f) * 14f,
                    y = 0.8f,
                    z = (rng.nextFloat() - 0.5f) * 14f,
                    radius = r,
                    slender = slender,
                    heavy = heavy,
                    lightCapable = light,
                    shedCapable = shed,
                )
            }
            val everReached = BooleanArray(count)
            val everAnswered = BooleanArray(count)
            val prevWeight = FloatArray(count)
            val prevLight = FloatArray(count)
            val prevSwell = FloatArray(count)
            val prevBX = FloatArray(count)
            val prevBZ = FloatArray(count)
            val everInZone = BooleanArray(count)

            // Walk a smooth curved pass from (-16, 1.4, -2) across the field to (+16, 1.4, +2).
            var t = 0f
            while (t < 18f) {
                val u = t / 18f
                val hx = -16f + u * 32f
                val hz = sin(u * Math.PI.toFloat() * 2f) * 3.5f
                val head = floatArrayOf(hx, 1.2f, hz)
                for (i in wakes.indices) {
                    val wk = wakes[i]
                    val shedNow = wk.advance(dt, head)
                    val d = wk.prox.distance
                    if (wk.prox.zone.ordinal >= ProximityZone.NOTICED.ordinal) everInZone[i] = true
                    if (d <= Proximity.reachEdge(wk.radius) - 0.05f) everReached[i] = true
                    if (wk.visible || shedNow) everAnswered[i] = true
                    // Nothing may start answering before ever entering the first zone.
                    assertTrue(
                        "world $w thing $i answered beyond noticed zone (dist=$d noticed=${Proximity.noticedEdge(wk.radius)})",
                        everInZone[i] || (!wk.visible && !shedNow),
                    )
                    // No jumps at zone edges.
                    if (t > 0f) {
                        assertTrue("weight jump world $w/$i", abs(wk.prox.weight - prevWeight[i]) < 0.25f)
                        assertTrue("light jump world $w/$i", abs(wk.light - prevLight[i]) < 0.25f)
                        assertTrue("swell jump world $w/$i", abs(wk.swell - prevSwell[i]) < 0.03f)
                        assertTrue("bendX jump world $w/$i", abs(wk.bendX - prevBX[i]) < 12f)
                        assertTrue("bendZ jump world $w/$i", abs(wk.bendZ - prevBZ[i]) < 12f)
                    }
                    prevWeight[i] = wk.prox.weight
                    prevLight[i] = wk.light
                    prevSwell[i] = wk.swell
                    prevBX[i] = wk.bendX
                    prevBZ[i] = wk.bendZ
                }
                t += dt
            }
            for (i in wakes.indices) {
                if (everReached[i]) {
                    assertTrue("world $w thing $i reached but never answered", everAnswered[i])
                }
            }
            // Stand far away for 6 seconds: everything must be back at rest.
            val farHead = floatArrayOf(40f, 1.5f, 40f)
            repeat(120) {
                for (wk in wakes) wk.advance(dt, farHead)
            }
            for (i in wakes.indices) {
                assertFalse("world $w thing $i still active after leaving", wakes[i].visible)
                assertEquals(ProximityZone.FAR, wakes[i].prox.zone)
            }
        }
    }

    @Test
    fun zoneEdgesHaveHysteresisWithoutChatter() {
        val p = ProximityState(0f, 1.5f, 0f, radius = 0.5f)
        val nearEdge = Proximity.nearEdge(0.5f)
        // Enter NEAR cleanly.
        p.update(0.05f, floatArrayOf(0f, 1.5f, 0.5f + nearEdge - 0.1f))
        assertEquals(ProximityZone.NEAR, p.zone)
        // Jitter just outside nearEdge (within HYSTERESIS): stays NEAR.
        repeat(20) { i ->
            val z = 0.5f + nearEdge + if (i % 2 == 0) 0.10f else -0.05f
            p.update(0.05f, floatArrayOf(0f, 1.5f, z))
            assertEquals("jittered out of NEAR on step $i", ProximityZone.NEAR, p.zone)
        }
        // Step clearly beyond hysteresis: drops to NOTICED.
        p.update(0.05f, floatArrayOf(0f, 1.5f, 0.5f + nearEdge + Proximity.HYSTERESIS + 0.1f))
        assertEquals(ProximityZone.NOTICED, p.zone)
    }

    @Test
    fun rulesFireOnNearAwayAndTouchAtReachAndRearmAfterLeaving() {
        val events = ArrayList<String>()
        val rules = listOf(
            ActRule(ActWhen.NEAR, ActKind.LIGHT, part = "lamp"),
            ActRule(ActWhen.AWAY, ActKind.SLIDE, part = "lamp"),
            ActRule(ActWhen.TOUCH, ActKind.TURN, part = "door"),
            ActRule(ActWhen.TOUCH, ActKind.SWELL, part = "bell"),
        )
        val player = ActPlayer(rules) { events += "${it.on}:${it.part}" }

        player.proximity("lamp", ProximityZone.NOTICED)
        assertTrue(events.isEmpty())

        player.proximity("lamp", ProximityZone.NEAR)
        assertEquals(listOf("NEAR:lamp"), events)

        // Stepping into arm's reach of door triggers TOUCH once.
        player.proximity("door", ProximityZone.REACH)
        assertEquals(listOf("NEAR:lamp", "TOUCH:door"), events)

        // Staying in reach or moving back to NEAR does not re-trigger door.
        player.proximity("door", ProximityZone.REACH)
        player.proximity("door", ProximityZone.NEAR)
        assertEquals(listOf("NEAR:lamp", "TOUCH:door"), events)

        // Reaching another part (bell) while still near still fires bell once.
        player.proximity("bell", ProximityZone.REACH)
        assertEquals(listOf("NEAR:lamp", "TOUCH:door", "TOUCH:bell"), events)

        // Stepping away fires AWAY and re-arms TOUCH.
        player.proximity("lamp", ProximityZone.NOTICED)
        assertEquals(listOf("NEAR:lamp", "TOUCH:door", "TOUCH:bell", "AWAY:lamp"), events)

        // Let the first door animation finish before returning to reach.
        repeat(40) { player.advance(0.1f) }
        player.proximity("door", ProximityZone.REACH)
        assertEquals(listOf("NEAR:lamp", "TOUCH:door", "TOUCH:bell", "AWAY:lamp", "TOUCH:door"), events)
    }

    @Test
    fun slenderBendsAwayHeavyWaitsForReachAndSheddingTriggersOnBrushOrRush() {
        val slender = SceneryWake(0f, 1f, 0f, 0.3f, slender = true, heavy = false, lightCapable = true, shedCapable = true)
        val heavy = SceneryWake(0f, 1f, 0f, 1.2f, slender = false, heavy = true, lightCapable = false, shedCapable = false)

        // Person at +X in NEAR zone: slender bends toward -X (bendZ > 0) and glows; heavy stays still.
        val nearX = Proximity.nearEdge(0.3f) - 0.1f
        repeat(20) {
            slender.advance(0.05f, floatArrayOf(0.3f + nearX, 1f, 0f))
            heavy.advance(0.05f, floatArrayOf(1.2f + nearX, 1f, 0f))
        }
        assertTrue("slender should bend away (+Z rot tilts +Y to -X): ${slender.bendZ}", slender.bendZ > 1f)
        assertTrue("light should rise: ${slender.light}", slender.light > 0.05f)
        assertFalse("heavy must stay still outside reach", heavy.visible)

        // Move person into REACH of heavy: now it responds.
        repeat(10) { heavy.advance(0.05f, floatArrayOf(1.2f + 0.3f, 1f, 0f)) }
        assertTrue(heavy.prox.zone == ProximityZone.REACH)

        // Rush past shedding object: fires once, does not spam.
        var sheds = 0
        for (k in 0..10) {
            val x = 3.5f - k * 0.25f // 5 m/s approach
            if (slender.advance(0.05f, floatArrayOf(x, 1f, 0f))) sheds++
        }
        assertEquals(1, sheds)
    }

    @Test
    fun handsInsideReachTriggerWithoutMovingHead() {
        val wk = SceneryWake(0f, 1f, 0f, 0.3f, slender = true, heavy = false, lightCapable = true, shedCapable = false)
        val farHead = floatArrayOf(0f, 1.6f, 6f)
        val nearHand = floatArrayOf(0f, 1.0f, 0.5f)
        repeat(15) { wk.advance(0.05f, farHead, listOf(nearHand)) }
        assertEquals(ProximityZone.REACH, wk.prox.zone)
        assertTrue(wk.light > 0.8f)
        assertTrue(wk.bendX < -5f) // hand at +Z bends slender thing toward -Z
    }
}
