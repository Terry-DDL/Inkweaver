package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.touch.BodySpec
import dev.inkweaver.app.touch.Walker
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-196: short legs in a thick trunk grow to stand, and a leaping body leaves the ground. */
class LeapTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 60f
    private val seeds = kotlin.random.Random(TestSeed.value).let { r -> List(16) { r.nextInt(1, 1_000_000) } }
    private val ankle = 0.05f

    private class Made(val spec: BodySpec, val drawnBelly: Float)

    /** One to four rows of short legs, folded, under a thick trunk whose belly all but lies on the ground. */
    private fun made(r: Random, lying: Boolean = true): Made {
        val rows = r.nextInt(1, 5)
        val upper = 0.15f + r.nextFloat() * 0.5f
        val lower = upper * (0.7f + r.nextFloat() * 0.6f)
        val high = (if (lying) 0.6f + r.nextFloat() * 0.15f else 0.93f) * (upper + lower)
        val length = (0.8f + r.nextFloat()) * rows * (upper + lower)
        val y = ankle + high
        val belly = if (lying) r.nextFloat() * 0.1f * (upper + lower) else 0.8f * y
        val legs = (0 until rows).flatMap { row ->
            val x = if (rows == 1) 0f else -length / 2 + length * row / (rows - 1)
            listOf(1f, -1f).map { side ->
                val hip = floatArrayOf(x, y, side * 0.2f)
                val along = (upper * upper + high * high - lower * lower) / (2f * high)
                val out = sqrt((upper * upper - along * along).coerceAtLeast(0f))
                BodySpec.Leg(0, hip, floatArrayOf(x - out, y - along, hip[2]), floatArrayOf(x, ankle, hip[2]), floatArrayOf(-1f, 0f, 0f))
            }
        }
        val trunk = floatArrayOf(-length / 2, y, 0f, 0f, y, 0f, length / 2, y, 0f)
        return Made(BodySpec(trunk, floatArrayOf(length / 2 + 0.3f * upper, y, 0f), legs, emptyList(), 0f, 0f, belly = belly), belly)
    }

    private fun Walker.run(seconds: Float) = repeat((seconds / dt).toInt()) { step(dt, 0f, 0f, 0f, 1f) }

    /** How high the lowest of the trunk's skin is, measured where the bones take it. */
    private fun Walker.bellyNow(drawn: Float) = (0 until spec.trunkPieces).minOf { move(it, spec.trunk[it * 3], drawn, 0f)[1] }

    private fun Walker.boneLengths(i: Int) = floatArrayOf(
        hypot(joints[i * 9 + 3] - joints[i * 9], hypot(joints[i * 9 + 4] - joints[i * 9 + 1], joints[i * 9 + 5] - joints[i * 9 + 2])),
        hypot(joints[i * 9 + 6] - joints[i * 9 + 3], hypot(joints[i * 9 + 7] - joints[i * 9 + 4], joints[i * 9 + 8] - joints[i * 9 + 5])),
    )

    @Test
    fun shortLegsGrowUntilTheBellyIsClearAndNeverSeenToJump() {
        for (seed in seeds) {
            val m = made(Random(seed))
            val w = Walker(m.spec)
            val drawn = m.spec.legs[0].let { it.upper + it.lower }
            w.run(1f)
            assertTrue("as drawn at first, seed $seed", w.bellyNow(m.drawnBelly) < m.drawnBelly + 0.1f * drawn)
            var before = w.bellyNow(m.drawnBelly)
            repeat((7f / dt).toInt()) {
                w.run(dt)
                val now = w.bellyNow(m.drawnBelly)
                assertTrue("a jump, seed $seed", now - before < 0.02f * drawn)
                before = now
            }
            val long = w.boneLengths(0).sum()
            assertTrue("seed $seed: legs ${long / drawn} of drawn", long <= 1.4f * drawn * 1.02f)
            // As clear as a third of a leg, or its legs are as long as they may get.
            assertTrue("seed $seed: belly $before, leg $long of $drawn", before >= long / 3f || long > 1.35f * drawn)
            for (i in m.spec.legs.indices) if (w.planted(i)) assertEquals("foot $i, seed $seed", ankle, w.joints[i * 9 + 7], 0.08f * drawn)
        }
    }

    @Test
    fun aStandingBodyKeepsItsLegs() {
        for (seed in seeds) {
            val m = made(Random(seed), lying = false)
            val w = Walker(m.spec)
            w.run(8f)
            val drawn = m.spec.legs[0].let { it.upper + it.lower }
            assertEquals("seed $seed", drawn, w.boneLengths(0).sum(), 0.02f * drawn)
        }
    }

    @Test
    fun aLeapLeavesTheGroundStretchesTheHindLegsAndLandsInFront() {
        for (seed in seeds) {
            val m = made(Random(seed), lying = seed % 2 == 0)
            val w = Walker(m.spec).apply { leaps = true }
            val xs = m.spec.legs.map { it.hip[0] }
            val hind = xs.indexOf(xs.min())
            var highest = 0f
            var farthest = 0f
            var stretched = 0f
            var from = 0f
            var one = 0f
            var hops = 0
            var flying = false
            repeat((20f / dt).toInt()) {
                w.run(dt)
                val hip = w.joints[hind * 9 + 1]
                val foot = w.joints[hind * 9 + 7]
                val inAir = m.spec.legs.indices.none { w.planted(it) } && foot > ankle + 0.05f * w.spec.legLength
                if (inAir) {
                    highest = max(highest, m.spec.legs.indices.minOf { w.joints[it * 9 + 7] } - ankle)
                    val bone = w.boneLengths(hind).sum()
                    val behind = w.joints[hind * 9] - w.joints[hind * 9 + 6]
                    if (behind > 0.5f * bone) stretched = max(stretched, hypot(behind, hip - foot) / bone)
                }
                if (inAir && !flying) { from = w.x; hops++ }
                if (!inAir && flying) one = max(one, w.x - from)
                flying = inAir
                farthest = max(farthest, hypot(w.x, w.z))
                for (i in m.spec.legs.indices) assertTrue("foot $i under the ground, seed $seed", w.joints[i * 9 + 7] > ankle - 0.1f * w.spec.legLength)
            }
            val body = max(m.spec.trunk[6] - m.spec.trunk[0], w.spec.legLength)
            assertTrue("seed $seed: $hops leaps", hops >= 4)
            assertTrue("seed $seed: ${highest / body} of its length high", highest > 0.2f * body)
            assertTrue("seed $seed: hind legs $stretched", stretched > 0.9f)
            assertTrue("seed $seed: ${one / body} of its length far", one > 0.4f * body)
            assertTrue("seed $seed: ran off ${farthest / body}", farthest < 4f * body)
        }
    }

    @Test
    fun aPulsingBodyClosesByATenthOfItsWidthAndOpensAgain() {
        for (seed in seeds) {
            val r = Random(seed)
            val wide = 0.2f + r.nextFloat()
            val long = 0.2f + 2f * r.nextFloat()
            val drawn = floatArrayOf(0f, 1f, wide, long, 1f, -wide, long / 2f, 1.5f, 0f, 0f, 0.5f, 0f)
            val stance = Stance.of(listOf(drawn), 0f, true)!!
            fun widths(close: Float): Pair<Float, Float> {
                stance.stroke(0f, 0f, close)
                val p = drawn.copyOf().also(stance::apply)
                return (p[2] - p[5]) to (p[3] - p[9])
            }
            val (z, x) = widths(1f)
            assertEquals("across, seed $seed", 0.9f * 2f * wide, z, 0.01f * wide)
            assertEquals("along, seed $seed", 0.9f * long, x, 0.01f * long)
            assertEquals("open again, seed $seed", 2f * wide, widths(0f).first, 1e-4f)
        }
    }
}
