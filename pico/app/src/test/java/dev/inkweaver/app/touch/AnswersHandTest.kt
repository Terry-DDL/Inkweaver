package dev.inkweaver.app.touch

import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-250: made-up beings answer a pointer, a touch and a stroke at once. */
class AnswersHandTest {
    private val dt = 1f / 60f
    private val UP = dev.inkweaver.app.form.P3(0f, 1f, 0f)
    private fun at(joints: List<dev.inkweaver.app.form.P3>, palm: dev.inkweaver.app.form.P3) = joints.map { it + (palm - joints[0]) }

    private class Made(val p: LifePlayer, val heading: Float, val faceOff: Float, val headed: Boolean)

    private fun made(rng: Random): Made {
        val legs = rng.nextInt(13)
        val heading = rng.nextFloat() * 2f * PI.toFloat()
        val faceOff = (rng.nextFloat() - 0.5f) * 1.5f
        val long = rng.nextBoolean()
        val step = LifeStep(LifeAction.entries.random(rng), secs = 1f + rng.nextFloat() * 3f)
        val plan = LifePlan(
            touch = listOf(listOf(step, LifeStep(LifeAction.WAIT, secs = 2f))),
            temper = LifeTemper(fear = rng.nextFloat(), curiosity = rng.nextFloat(), play = rng.nextFloat()),
        )
        val p = LifePlayer(plan, 0.15f + rng.nextFloat(), emptyList(), heading, seed = rng.nextLong(), faceOff = faceOff, long = long, legs = legs)
        p.headed = legs > 0
        return Made(p, heading, faceOff, legs > 0 && !long)
    }

    /** Runs [sec] seconds with the person before the face, [each] frame. */
    private fun Made.run(sec: Float, each: (Int) -> Unit = {}) {
        val a = heading + faceOff
        repeat((sec / dt).toInt()) { each(it); p.advance(dt, p.posX + 4f * cos(a), p.posZ + 4f * sin(a)) }
    }

    private fun Made.front() = LifePlayer.wrapAngle(p.heading + faceOff + p.lookYaw)

    @Test
    fun theFrontFollowsThePointerAtOnceAndRestsWithIt() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(60) {
            val m = made(rng)
            m.run(1f + rng.nextFloat() * 4f)
            val side = if (rng.nextBoolean()) 1f else -1f
            val to = m.front() + side * (0.6f + rng.nextFloat() * 1.8f)
            val before = m.front()
            fun point(i: Int) {
                val wobble = if (i % 2 == 0) 0.04f else -0.04f
                val x = m.p.posX + 2f * cos(to) + wobble
                m.p.point(x, m.p.posZ + 2f * sin(to))
            }
            m.run(0.3f, ::point)
            assertTrue("seed $seed #$it did not turn in 0.3 s", LifePlayer.wrapAngle(m.front() - before) * side > 0.05f)
            m.run(4f, ::point)
            val left = abs(LifePlayer.wrapAngle(atan2(m.p.posZ + 2f * sin(to) - m.p.posZ, 2f * cos(to)) - m.front()))
            assertTrue("seed $seed #$it looks past it by $left", left < 0.5f)
            m.run(2f)
            assertTrue("seed $seed #$it a resting pointer still points", !m.p.pointing)
        }
    }

    /** Each touched being has a twin that is left alone: what differs between them is the answer. */
    @Test
    fun everyTouchShowsWithinAFifthOfASecondWhateverItIsDoing() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(60) {
            val of = rng.nextLong()
            val m = made(Random(of))
            val twin = made(Random(of))
            val both = listOf(m, twin)
            both.forEach { it.run(1f) }
            repeat(10) { n ->
                val wait = 2.5f + rng.nextFloat() * 4f
                both.forEach { it.run(wait) }
                val x = m.p.posX + rng.nextFloat() - 0.5f
                val z = m.p.posZ + rng.nextFloat() - 0.5f
                m.p.feel(x, z)
                m.p.triggerTouch(x + 4f, z)
                both.forEach { it.run(0.2f) }
                val seen = abs(m.p.scaleMul - twin.p.scaleMul) + abs(m.p.offsetY - twin.p.offsetY) +
                    abs(m.p.squashY - twin.p.squashY) + abs(m.p.flankRad - twin.p.flankRad)
                assertTrue("seed $seed #$it touch $n shows only $seen", seen > 0.05f)
            }
        }
    }

    @Test
    fun strokingGrowsFonderAndItAsksOnceWhenItStops() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(40) {
            val m = made(rng)
            m.run(1f)
            val x = m.p.posX + 0.3f
            val z = m.p.posZ + 0.3f
            var last = 0f
            repeat(6) { n ->
                m.p.stroke(x + n % 2 * 0.1f, z)
                m.run(0.5f)
                assertTrue("seed $seed #$it fondness fell", m.p.fondness >= last)
                last = m.p.fondness
            }
            assertTrue("seed $seed #$it", m.p.stroked && m.p.fondness == 1f)
            val stoodAt = m.p.posX to m.p.posZ
            var asked = 0
            m.run(6f) { if (m.p.callNow) asked++ }
            assertTrue("seed $seed #$it still stroked at $stoodAt", !m.p.stroked)
            assertTrue("seed $seed #$it asked $asked times", asked >= 1)
        }
    }

    @Test
    fun aMovingHandStrokesAndAPointingOneFromAfarPoints() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        val open = handJoints(TestGesture.OPEN)
        repeat(40) {
            val radius = 0.1f + rng.nextFloat()
            val being = BeingSpace(rng.nextFloat() - 0.5f, -2f, radius, radius * 2f)
            val start = dev.inkweaver.app.form.P3(being.x, radius, -2f + radius)
            fun pose(palm: dev.inkweaver.app.form.P3, aim: HandRay? = null) =
                HandPose(HandSide.RIGHT, at(open, palm), UP, aim = aim)
            val pet = HandPet()
            var strokes = 0
            repeat(12) { n -> if (pet.update(Hands(right = pose(start + dev.inkweaver.app.form.P3(n % 2 * 0.06f, 0f, 0f))), being) != null) strokes++ }
            assertTrue("seed $seed #$it strokes $strokes", strokes == 12)
            val from = dev.inkweaver.app.form.P3(being.x + 0.2f, 1.2f, 0f)
            val to = dev.inkweaver.app.form.P3(being.x, radius, -2f)
            val aimed = pose(from, HandRay(from, (to - from).unit()!!)).pointedAt(being)
            assertTrue("seed $seed #$it", aimed != null && (aimed - to).length() < 0.05f)
        }
    }

    @Test
    fun aThingGetsNoGazeButStirsAndGivesWay() {
        val seed = MadeUpBeings.seed()
        val rng = Random(seed)
        repeat(30) {
            val p = LifePlayer(LifePlan(), 0.15f + rng.nextFloat(), emptyList(), alive = rng.nextBoolean(), seed = rng.nextLong())
            p.thing = true
            repeat(60) { p.advance(dt, 4f, 0f) }
            p.point(rng.nextFloat() - 0.5f, 1f + rng.nextFloat())
            repeat(12) { p.advance(dt, 4f, 0f) }
            assertTrue("seed $seed #$it did not stir", p.scaleMul > 1.01f)
            assertTrue("seed $seed #$it looks", p.lookYaw == 0f)
            repeat(120) { p.advance(dt, 4f, 0f) }
            p.triggerTouch(4f, 0f)
            var low = 1f
            repeat(12) { p.advance(dt, 4f, 0f); low = minOf(low, p.scaleMul) }
            assertTrue("seed $seed #$it did not give way: $low", low < 0.93f)
            repeat(60) { p.advance(dt, 4f, 0f) }
            assertTrue("seed $seed #$it did not spring back", abs(p.scaleMul - 1f) < 0.02f)
        }
    }
}
