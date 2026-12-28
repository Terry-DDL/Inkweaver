package dev.inkweaver.app.content

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.paint.LifeFxLayer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-216: neither scroll, bar nor mist lies over the being. Beings are made up from a seed that changes each run. */
class MainThingTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val seed = TestSeed.value
    private val dice = Random(seed)
    private val eye = HeadView(0f, 1.6f, 0f, 0f, 0f, -1f)
    private val words = ScrollContent.of("Some Name", "A story of a being that nobody drew before.", "calm")

    private fun range(from: Float, to: Float) = from + dice.nextFloat() * (to - from)

    private fun being(bearingDeg: Float, far: Float, reach: Float, headUp: Float): FloatArray {
        val r = bearingDeg * (Math.PI / 180).toFloat()
        val x = -far * sin(r); val z = -far * cos(r)
        return floatArrayOf(x, z, reach, x, headUp, z, reach * 0.3f)
    }

    private fun waiting(): ScrollController = ScrollController().apply {
        onEnterWorld()
        onContent(words)
    }

    private fun ScrollController.watch(seconds: Float, ready: Boolean = true, being: (Float) -> FloatArray) {
        repeat((seconds * 10f).toInt()) { follow(eye, being(it * 0.1f), ready, 0.1f); step(0.1f) }
    }

    @Test
    fun itOpensOnlyWhenTheBeingRestsAtItsPlace() {
        repeat(100) {
            val rest = being(range(-8f, 8f), range(3f, 5f), range(0.2f, 0.6f), range(0.3f, 1.8f))
            val scroll = waiting()
            scroll.watch(range(1f, 6f), ready = false) { rest }
            assertEquals("seed $seed #$it", ScrollPhase.WAITING, scroll.phase)
            scroll.watch(1f) { rest }
            assertTrue("seed $seed #$it ${scroll.phase}", scroll.phase == ScrollPhase.OPENING || scroll.phase == ScrollPhase.OPEN)
        }
    }

    @Test
    fun oneThatNeverRestsLeavesItTheSideItComesFrom() {
        repeat(100) {
            val far = range(3f, 6f); val way = if (dice.nextBoolean()) 1f else -1f
            val from = range(-5f, 5f)
            val scroll = waiting()
            fun at(sec: Float) = being(from + way * 6f * sec, far, 0.3f, 1f)
            scroll.watch(7.5f, being = ::at)
            assertEquals("seed $seed #$it", ScrollPhase.WAITING, scroll.phase)
            scroll.watch(1f) { s -> at(7.5f + s) }
            assertTrue("seed $seed #$it", scroll.openPose.yawDeg * way < 0f)
        }
    }

    @Test
    fun onceOpenItStaysItsReadingTimeWhereverTheBeingGoes() {
        repeat(300) {
            val far = range(2f, 5f); val reach = range(0.2f, 0.9f); val up = range(0.3f, 1.8f)
            val scroll = waiting()
            val first = being(range(-8f, 8f), far, 0.2f, up)
            scroll.watch(1f) { first }
            assertTrue("seed $seed #$it ${scroll.phase}", scroll.phase == ScrollPhase.OPENING || scroll.phase == ScrollPhase.OPEN)
            // It passes anywhere, right behind the scroll too.
            val from = range(-60f, 60f); val pace = range(-20f, 20f)
            fun at(sec: Float) = being(from + pace * sec, far, reach, up)
            scroll.watch(scroll.holdSeconds - 1.5f, being = ::at)
            assertEquals("seed $seed #$it", ScrollPhase.OPEN, scroll.phase)
            scroll.watch(2.5f, being = ::at)
            assertEquals("seed $seed #$it", ScrollPhase.ROLLED, scroll.phase)
        }
    }

    @Test
    fun whereThereIsNoFreeSideItWaitsRolledAndATouchOpensItAllTheSame() {
        val scroll = waiting()
        val all = being(0f, 1.2f, 2.5f, 1.4f)
        scroll.watch(2f) { all }
        assertEquals(ScrollPhase.ROLLED, scroll.phase)
        scroll.onTouchRolledScroll(eye, all)
        scroll.watch(1f) { all }
        assertEquals(ScrollPhase.OPEN, scroll.phase)
    }

    @Test
    fun theSealGoesToTheOtherSideRatherThanStandBeforeABeing() {
        repeat(100) {
            val bar = BarFollow()
            val far = range(2.4f, 4f); val reach = range(0.2f, 0.5f)
            // Its head is seen just inside the seal's upper half, at one side.
            val up = eye.y - far * kotlin.math.tan(range(22f, 26f) * (Math.PI / 180).toFloat())
            val first = bar.step(eye, 0f)
            val side = if (first.x > eye.x) 1f else -1f
            val away = BarFollow.SIDE_DEG * (Math.PI / 180).toFloat()
            val x = side * far * kotlin.math.sin(away); val z = -far * kotlin.math.cos(away)
            val there = floatArrayOf(x, z, reach, x, up, z, 0.1f)
            repeat(60) { bar.makeWay(eye, there, 0.1f); bar.step(eye, 0.1f) }
            val moved = bar.step(eye, 0f)
            assertTrue("seed $seed #$it: ${first.x} to ${moved.x}", (moved.x - eye.x) * side < -0.2f)
            assertEquals("seed $seed #$it", first.pitchDeg, moved.pitchDeg, 0.2f)
        }
    }

    @Test
    fun theBarMakesWayForTheNearSideOfABigThingFartherOff() {
        repeat(100) {
            // Its middle meets the floor above the bar, its near side reaches down into it.
            val far = range(4.4f, 4.6f); val reach = range(1.8f, 2.2f)
            val bar = BarFollow()
            val usual = bar.step(eye, 0f).pitchDeg
            val thing = floatArrayOf(0f, -far, reach)
            repeat(60) { bar.makeWay(eye, thing, 0.1f); bar.step(eye, 0.1f) }
            assertTrue("seed $seed #$it", bar.step(eye, 0f).pitchDeg < usual - 8f)
        }
    }

    @Test
    fun noPuffOfMistStandsNearerThanTheBeing() {
        repeat(500) {
            val bx = range(-4f, 4f); val bz = range(-4f, 3f); val reach = range(0.2f, 2.5f)
            val x = bx + range(-3f, 3f); val z = bz + range(-1f, 3f)
            val k = LifeFxLayer.behindBeing(x, z, 0f, 7f, bx, bz, reach)[0]
            val far = hypot(bx, bz - 7f)
            fun depth(px: Float, pz: Float) = (px * bx + (pz - 7f) * (bz - 7f)) / far
            if (depth(x, z) >= 0.3f) assertTrue("seed $seed #$it", depth(x * k, 7f + (z - 7f) * k) >= far + reach - 0.01f)
        }
    }
}
