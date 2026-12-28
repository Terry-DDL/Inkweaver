package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import kotlin.math.hypot
import org.junit.Assert.assertTrue
import org.junit.Test

/** The legs go only where the one clearance check lets the body be (IW-115b). */
class OnePositionTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 72

    @Test
    fun legsDoNotCarryABodyWhereItMayNotBe() {
        val seed = MadeUpBeings.seed()
        val bad = (0 until 40).mapNotNull { i ->
            val b = MadeUpBeings.being(seed + i)
            val walker = Walker(b.spec)
            walker.step(dt, 0f, 0f, 0f, b.size)
            val leg = b.spec.legLength * b.size
            // Somebody stands ahead; the goal lies beyond them.
            val room = 3f * leg
            val at = 8f * leg
            var near = Float.MAX_VALUE
            repeat(1440) {
                walker.step(dt, 16f * leg, 0f, 0f, b.size, urgent = it / 500, may = { x, z -> hypot(x - at, z) >= room })
                near = minOf(near, hypot(walker.x - at, walker.z))
            }
            // It did come up to them, and no nearer than allowed.
            "${b.name}: ${near / leg} legs".takeIf { near < room - 0.01f * leg || near > room + leg }
        }
        assertTrue("seed $seed, ${bad.size} of 40\n" + bad.take(12).joinToString("\n"), bad.isEmpty())
    }
}
