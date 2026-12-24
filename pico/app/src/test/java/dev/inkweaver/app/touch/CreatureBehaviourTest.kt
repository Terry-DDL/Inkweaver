package dev.inkweaver.app.touch

import dev.inkweaver.app.form.Temper
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The seeded, pure behaviour machine (IW-30): every state, no jump between two steps, distance to the head, Return. */
class CreatureBehaviourTest {
    // The person stands about 7 m away, off the body's rest axis, as the brief says.
    private val headX = 5f
    private val headZ = 5f
    private val dt = 1f / 60f
    private val towardPerson = kotlin.math.atan2(headZ, headX)

    private fun machine(temper: Temper) = CreatureBehaviour(temper, seed = 42L)

    /** Drives one step: tick, then let the creature take the small move toward its goal and smooth its heading. */
    private fun advance(m: CreatureBehaviour, steps: Int, onGoal: (CreatureGoal) -> Unit = {}) {
        repeat(steps) {
            val g = m.tick(dt, headX, headZ)
            onGoal(g)
            val p = m.position()
            val toGoalX = g.goalX - p[0]; val toGoalZ = g.goalZ - p[1]
            val d = hypot(toGoalX, toGoalZ)
            if (d > 1e-4f) {
                val speed = if (hypot(headX - p[0], headZ - p[1]) < CreatureNumbers.NEAR_PERSON) CreatureNumbers.SPEED_NEAR else CreatureNumbers.SPEED
                val stepLen = minOf(d, speed * dt)
                m.applyStep(p[0] + toGoalX / d * stepLen, p[1] + toGoalZ / d * stepLen)
            }
            m.applyHeading(g.faceHeading, dt)
        }
    }

    @Test
    fun restingGlancesNowAndThenAndStaysHome() {
        val m = machine(Temper.CALM)
        var glances = 0; var wasGlancing = false
        // Rest only: do not smooth the stored heading, so the rest face stays 0 and a glance to the person stands out.
        repeat(60 * 30) {
            val g = m.tick(dt, headX, headZ)
            assertTrue("stays home while resting", hypot(g.goalX, g.goalZ) < 1e-3f)
            val glancing = abs(g.faceHeading - towardPerson) < 1e-3f
            if (glancing && !wasGlancing) glances++
            wasGlancing = glancing
        }
        assertTrue("glances several times over 30 s", glances in 3..9)
    }

    @Test
    fun shyFleesAsideStopsLooksBackCallsThenComesHome() {
        val m = machine(Temper.SHY)
        m.touch(0f, headX, headZ)
        var fledDist = 0f; var calls = 0
        advance(m, 60 * 12) { g -> if (g.call) calls++ }
        val p = m.position()
        // It returns home by the end.
        assertTrue("home again", hypot(p[0], p[1]) < 0.3f)
        // While away it stood 2 to 3 m off and away from the person (-x side).
        val m2 = machine(Temper.SHY); m2.touch(0f, headX, headZ)
        advance(m2, 60 * 2) { }
        val a = m2.position(); fledDist = hypot(a[0], a[1])
        assertTrue("fled 2 to 3 m: $fledDist", fledDist in (CreatureNumbers.SHY_FLEE_MIN - 0.3f)..(CreatureNumbers.SHY_FLEE_MAX + 0.1f))
        assertTrue("fled away from the person", a[0] < 0f)
        assertTrue("calls at least once", calls >= 1)
    }

    @Test
    fun friendlyComesToTheSideNeverNearerThanTheClearanceThenGoesHome() {
        val m = machine(Temper.FRIENDLY)
        m.touch(0f, headX, headZ)
        var closest = Float.MAX_VALUE
        advance(m, 60 * 14) {
            val p = m.position()
            closest = minOf(closest, hypot(headX - p[0], headZ - p[1]))
        }
        assertTrue("never nearer than the clearance to the head: $closest", closest >= CreatureNumbers.HEAD_CLEARANCE - 0.05f)
        assertTrue("goes home", hypot(m.position()[0], m.position()[1]) < 0.3f)
    }

    @Test
    fun calmTurnsAndAQuickSecondTouchWarmsItToFriendly() {
        val m = machine(Temper.CALM)
        m.touch(0f, headX, headZ)
        // A calm reaction keeps it home (today's turn only) through the hold.
        var holdSec = 0f
        while (holdSec < CreatureNumbers.CALM_HOLD) { val g = m.tick(dt, headX, headZ); assertTrue(hypot(g.goalX, g.goalZ) < 1e-3f); holdSec += dt }
        // Settled now, and still inside the warm window: a second touch warms it to friendly, so it approaches.
        assertTrue("settled after the turn", m.canAcceptTouch())
        m.touch(holdSec, headX, headZ)
        var moved = false
        advance(m, 60 * 4) { val p = m.position(); if (hypot(p[0], p[1]) > 0.5f) moved = true }
        assertTrue("a quick second touch warms it", moved)
    }

    @Test
    fun aTouchIsTakenOnlyAtASettledMomentNeverMidMotion() {
        val m = machine(Temper.SHY)
        m.touch(0f, headX, headZ)
        advance(m, 30) { } // now fleeing, not settled
        assertFalse("cannot accept a touch mid-flee", m.canAcceptTouch())
        val before = m.position().copyOf()
        m.touch(0.5f, -headX, headZ) // a touch from the other side is ignored now
        val g = m.tick(dt, headX, headZ)
        // The goal did not flip to the other side; the flee goal is still on the -x side it chose.
        assertTrue("no jump of intent", g.goalX <= before[0] + 0.5f)
    }

    @Test
    fun headingNeverJumpsBetweenTwoSteps() {
        val m = machine(Temper.FRIENDLY)
        m.touch(0f, headX, headZ)
        var last = m.headingNow()
        val limit = CreatureNumbers.TURN_RATE * dt * Math.PI.toFloat() + 1e-3f
        advance(m, 60 * 14) {
            val now = m.headingNow()
            var d = abs(now - last) % (2 * Math.PI.toFloat())
            if (d > Math.PI) d = 2 * Math.PI.toFloat() - d
            assertTrue("heading step $d <= $limit", d <= limit)
            last = now
        }
    }

    @Test
    fun resetEndsEverythingAtOnceAndPutsItHome() {
        val m = machine(Temper.FRIENDLY)
        m.touch(0f, headX, headZ)
        advance(m, 60 * 3) { }
        m.reset()
        val g = m.tick(dt, headX, headZ)
        assertTrue("home at once", hypot(m.position()[0], m.position()[1]) < 1e-3f)
        assertTrue("goal is home", hypot(g.goalX, g.goalZ) < 1e-3f)
        assertTrue("reports at home", g.atHome)
        assertTrue("accepts a touch again", m.canAcceptTouch())
    }

    @Test
    fun friendlyLargeRadiusReachesPassAndCallsAgain() {
        // Point 3: with radius=1.8 m, personSide must clamp to HEAD_CLEARANCE+radius so APPROACH reaches PASS and calls.
        val r = 1.8f
        val m = CreatureBehaviour(Temper.FRIENDLY, seed = 42L, radius = r)
        m.touch(0f, headX, headZ)
        var calls = 0
        repeat(60 * 16) {
            val g = m.tick(dt, headX, headZ)
            if (g.call) calls++
            val clamped = CreaturePath.clampToHeadClearance(g.goalX, g.goalZ, headX, headZ, r)
            val next = CreaturePath.step(m.posX, m.posZ, clamped[0], clamped[1], headX, headZ, r, emptyList(), dt)
            m.applyStep(next[0], next[1])
            m.applyHeading(g.faceHeading, dt)
        }
        assertTrue("large creature reaches PASS and calls twice (got $calls)", calls >= 2)
        assertTrue("large creature returns home", hypot(m.posX, m.posZ) < 0.3f)
    }

    @Test
    fun fierceLowersRoarsStepsNoNearerThanThreeMetresPatrolsAndReturns() {
        val m = CreatureBehaviour(Temper.FIERCE, seed = 42L, radius = 0.4f)
        m.touch(0f, headX, headZ)
        var calls = 0
        var sawCrouch = false
        var sawPatrol = false
        var minPersonDist = Float.MAX_VALUE
        repeat(60 * 18) {
            val g = m.tick(dt, headX, headZ)
            if (g.call) calls++
            if (g.crouchY < -0.1f) sawCrouch = true
            val dHome = hypot(m.posX, m.posZ)
            if (dHome > 1.0f && g.crouchY == 0f) sawPatrol = true
            val clamped = CreaturePath.clampToHeadClearance(g.goalX, g.goalZ, headX, headZ, 0.4f)
            val next = CreaturePath.step(m.posX, m.posZ, clamped[0], clamped[1], headX, headZ, 0.4f, emptyList(), dt)
            m.applyStep(next[0], next[1])
            minPersonDist = minOf(minPersonDist, hypot(headX - m.posX, headZ - m.posZ))
        }
        assertTrue("fierce roars", calls >= 1)
        assertTrue("fierce lowers itself", sawCrouch)
        assertTrue("fierce walks its round", sawPatrol)
        assertTrue("never nearer than 3 m (min=$minPersonDist)", minPersonDist >= CreatureNumbers.FIERCE_MIN_DIST - 0.05f)
        assertTrue("returns home to lie in wait", hypot(m.posX, m.posZ) < 0.3f)
    }
}
