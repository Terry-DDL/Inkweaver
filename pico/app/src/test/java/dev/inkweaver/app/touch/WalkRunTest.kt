package dev.inkweaver.app.touch

import dev.inkweaver.app.TestSeed
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who flees leaves the ground if it is built for it, and does not fake it if not. */
class WalkRunTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private class Flight(val speed: Float, val air: Float, val longestAir: Float, val brake: Float, val bent: Float, val heel: Float)

    /** Flees far ahead; speed in sqrt(g leg), the share of time with no foot down, and the longest such time in seconds. */
    private fun flee(spec: BodySpec, size: Float, urgent: Int = 2): Flight {
        val walker = Walker(spec)
        val leg = spec.legLength * size
        val natural = sqrt(leg / 9.81f)
        val dt = 1f / 72
        var t = 0f
        var from = 0f
        var frames = 0
        var off = 0
        var long = 0f
        var longest = 0f
        var began = 0f
        var was = 0f
        var drop = 0f
        var least = 1f
        var most = -1f
        var heel = 0f
        walker.step(dt, 0f, 0f, 0f, size)
        while (t < 30f * natural) {
            walker.step(dt, 55f * leg, 0f, 0f, size, urgent = urgent)
            t += dt
            if (t < 15f * natural) { from = walker.x; began = t; was = walker.speed; continue }
            drop = max(drop, (was - walker.speed) / dt / 9.81f); was = walker.speed
            frames++
            // How far the middle of the back stands off the line from pelvis to chest, and how far a standing heel comes up.
            val p = walker.spine
            val arch = (p[p.size / 3 / 2 * 3 + 1] - 0.5f * (p[1] + p[p.size - 2])) / spec.legLength
            least = minOf(least, arch)
            most = max(most, arch)
            for ((i, l) in spec.legs.withIndex()) if (walker.planted(i)) {
                val a = walker.move(spec.firstLegBone + 3 * i + 2, l.ankle[0], l.ankle[1], l.ankle[2])
                val toe = walker.move(spec.firstLegBone + 3 * i + 2, l.ankle[0] + 1f, l.ankle[1], l.ankle[2])
                heel = max(heel, a[1] - toe[1])
            }
            if (spec.legs.indices.none { walker.planted(it) }) { off++; long += dt; longest = max(longest, long) } else long = 0f
        }
        return Flight(hypot(walker.x - from, walker.z) / (t - began) / sqrt(9.81f * leg), off / frames.toFloat(), longest, drop, most - least, heel)
    }

    /** The same being with its feet set far out to the sides. */
    private fun splayed(spec: BodySpec) = BodySpec(
        spec.trunk, spec.head,
        spec.legs.map { l ->
            val out = 0.75f * (l.upper + l.lower) * if (l.hip[2] < 0f) -1f else 1f
            val ankle = floatArrayOf(l.ankle[0], l.ankle[1], l.hip[2] + out)
            val knee = floatArrayOf(l.knee[0], l.knee[1], l.hip[2] + 0.5f * out)
            BodySpec.Leg(l.trunkPiece, l.hip, knee, ankle, l.pole)
        },
        spec.chains, spec.pivotX, spec.pivotZ, spec.rearSlope,
    )

    @Test
    fun whoCanRunLeavesTheGround() {
        val seed = MadeUpBeings.seed()
        println("seed $seed")
        val bad = ArrayList<String>()
        var runners = 0
        var others = 0
        for (i in 0 until 80) {
            val b = MadeUpBeings.being(seed + i)
            val legs = b.spec.legs.size
            // Two or four legs, all drawn under the body: built to run. More legs, or feet far out: not.
            val built = legs == 2 || legs == 4
            if (built) {
                runners++
                val r = flee(b.spec, b.size)
                println("%s: speed %.2f air %.0f%% longest %.3f s brake %.2f g".format(b.name, r.speed, r.air * 100, r.longestAir, r.brake))
                // A leg swings no quicker than the eye can follow (0.09 s): very small legs stay slower for their size.
                val fast = if (b.spec.legLength * b.size > 0.13f) 0.9f else 0.65f
                // A back with a pair of legs at each end rounds and stretches in the gallop.
                if (legs == 4 && r.bent < 0.04f) bad += "%s runs with a stiff back: %.3f".format(b.name, r.bent)
                if (r.heel < 0.08f) bad += "%s stands flat until it lifts: %.2f".format(b.name, r.heel)
                if (r.speed < fast || r.air < 0.03f) bad += "%s does not run: speed %.2f air %.0f%%".format(b.name, r.speed, r.air * 100)
            }
            for (spec in listOfNotNull(b.spec.takeIf { legs > 4 }, splayed(b.spec).takeIf { legs == 4 })) {
                others++
                val r = flee(spec, b.size)
                val calm = flee(spec, b.size, urgent = 0)
                println("%s, cannot: speed %.2f calm %.2f air %.0f%%".format(b.name, r.speed, calm.speed, r.air * 100))
                // As fast as its legs step on the ground, never slower than at ease.
                if (r.air > 0.01f || r.speed < 0.95f * calm.speed) bad += "%s fakes a run or dawdles: speed %.2f calm %.2f air %.0f%%".format(b.name, r.speed, calm.speed, r.air * 100)
            }
        }
        assertTrue("${bad.size} of $runners runners and $others others\n" + bad.take(20).joinToString("\n"), bad.isEmpty())
    }
}
