package dev.inkweaver.app.touch

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a walk meets: stones, hills, being lifted, a new size, a turning head and things that drag. */
class WalkPlacesTest {
    private val dt = 1f / 72

    /** Runs made-up beings through [one] and fails with what it says about them. */
    private fun beings(one: (MadeUpBeings.Being, Random) -> String?) {
        val seed = MadeUpBeings.seed()
        println("seed $seed")
        val bad = (0 until 40).mapNotNull { i ->
            val b = MadeUpBeings.being(seed + i)
            one(b, Random(seed + i))?.let { "${b.name}: $it" }
        }
        assertTrue("seed $seed, ${bad.size} of 40\n" + bad.take(12).joinToString("\n"), bad.isEmpty())
    }

    private fun natural(b: MadeUpBeings.Being) = sqrt(b.spec.legLength * b.size / 9.81f)

    /** A point of the body's space in the world. */
    private fun world(b: MadeUpBeings.Being, w: Walker, p: FloatArray, size: Float = b.size): FloatArray {
        val px = (p[0] - b.spec.pivotX) * size
        val pz = (p[2] - b.spec.pivotZ) * size
        return floatArrayOf(w.x + px * cos(w.heading) - pz * sin(w.heading), p[1] * size, w.z + px * sin(w.heading) + pz * cos(w.heading))
    }

    private fun boneFault(b: MadeUpBeings.Being, w: Walker): Float {
        var worst = 0f
        for ((i, l) in b.spec.legs.withIndex()) {
            val j = w.joints.copyOfRange(i * 9, i * 9 + 9)
            val upper = BodySpec.distance(j.copyOfRange(0, 3), j.copyOfRange(3, 6))
            val lower = BodySpec.distance(j.copyOfRange(3, 6), j.copyOfRange(6, 9))
            worst = max(worst, max(abs(upper / l.upper - 1f), abs(lower / l.lower - 1f)))
        }
        return if (w.joints.any { !it.isFinite() } || w.bones.any { !it.isFinite() }) 1f else worst
    }

    @Test
    fun noFootComesDownOnAStone() = beings { b, rng ->
        val walker = Walker(b.spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = b.spec.legLength * b.size
        // Small stones strewn over the way, each smaller than a step.
        val stones = (0 until 24).map { Obstacle((2f + it) * leg, (rng.nextFloat() - 0.5f) * 1.5f * leg, (0.1f + 0.15f * rng.nextFloat()) * leg) }
        val stood = BooleanArray(b.spec.legs.size) { true }
        var t = 0f
        var steps = 0
        var on = 0
        while (t < 60f * natural(b) + 2f) {
            walker.step(dt, 30f * leg, 0f, 0f, b.size, urgent = rng.nextInt(1), stones = stones)
            t += dt
            for (i in stood.indices) {
                val now = walker.planted(i)
                if (now && !stood[i]) {
                    steps++
                    if (stones.any { hypot(walker.footX(i) - it.x, walker.footZ(i) - it.z) < 0.9f * it.radius }) on++
                }
                stood[i] = now
            }
        }
        "$on of $steps steps on a stone".takeIf { steps == 0 || on > 0.04f * steps }
    }

    @Test
    fun hillsAreWalkedOnAndNotThrough() = beings { b, rng ->
        val walker = Walker(b.spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = b.spec.legLength * b.size
        val high = 0.15f * leg
        val long = (1.5f + 2f * rng.nextFloat()) * leg
        val ground = { x: Float, z: Float -> high * sin(x / long) * cos(z / long) }
        var t = 0f
        var under = 0f
        var off = 0f
        var bone = 0f
        while (t < 60f * natural(b) + 2f) {
            walker.step(dt, 25f * leg, 8f * leg, 0.3f, b.size, urgent = if (t < 30f * natural(b)) 0 else 2, ground = ground)
            t += dt
            bone = max(bone, boneFault(b, walker))
            for ((i, l) in b.spec.legs.withIndex()) {
                val ankle = world(b, walker, walker.joints.copyOfRange(i * 9 + 6, i * 9 + 9))
                val knee = world(b, walker, walker.joints.copyOfRange(i * 9 + 3, i * 9 + 6))
                under = max(under, (ground(knee[0], knee[2]) - knee[1]) / leg)
                val over = (ankle[1] - l.ankle[1] * b.size - ground(walker.footX(i), walker.footZ(i))) / leg
                under = max(under, -over)
                // A standing foot is on the hill; only its heel comes up.
                if (walker.planted(i)) off = max(off, over)
            }
        }
        "under %.3f off %.3f bone %.3f over %d".format(under, off, bone, walker.overReached).takeIf { under > 0.04f || off > 0.08f || bone > 0.01f }
    }

    @Test
    fun liftedAndSetDownAgain() = beings { b, rng ->
        val walker = Walker(b.spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = b.spec.legLength * b.size
        var t = 0f
        var fault = 0f
        var stoodAloft = false
        val long = 30f * natural(b) + 2f
        while (t < 2f * long) {
            val aloft = t > 0.3f * long && t < 0.6f * long
            walker.step(dt, min(t / natural(b), 4f) * leg, 0f, rng.nextFloat() * 0.01f, b.size, aloft = aloft)
            t += dt
            fault = max(fault, boneFault(b, walker))
            if (aloft && b.spec.legs.indices.any { walker.planted(it) }) stoodAloft = true
        }
        val down = b.spec.legs.indices.all { walker.planted(it) }
        "bone %.3f stood aloft %b stands after %b".format(fault, stoodAloft, down).takeIf { fault > 0.01f || stoodAloft || !down }
    }

    @Test
    fun aNewSizeMovesNothingAboutTheBody() = beings { b, rng ->
        val walker = Walker(b.spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = b.spec.legLength * b.size
        val factor = if (rng.nextBoolean()) 1.6f + rng.nextFloat() else 1f / (1.6f + rng.nextFloat())
        var t = 0f
        val change = (8f + 6f * rng.nextFloat()) * natural(b)
        var jump = 0f
        var bone = 0f
        var usual = 0f
        while (t < 2f * change) {
            val before = walker.joints.copyOf()
            val was = t
            t += dt
            walker.step(dt, 20f * leg, 0f, 0f, if (t < change) b.size else b.size * factor)
            // In the body's own space the change of size is no move at all.
            val moved = before.indices.maxOf { abs(walker.joints[it] - before[it]) } / b.spec.legLength
            if (was < change && t >= change) jump = moved else if (was > 0.3f * change && was < change) usual = max(usual, moved)
            bone = max(bone, boneFault(b, walker))
        }
        "size x%.2f: jump %.3f, else %.3f, bone %.3f".format(factor, jump, usual, bone).takeIf { jump > usual + 0.05f || bone > 0.01f }
    }

    @Test
    fun theHeadTurnsSoftlyAndStaysOnItsNeck() = beings { b, rng ->
        val walker = Walker(b.spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = b.spec.legLength * b.size
        val head = b.spec.head!!
        var yaw = 0f
        var t = 0f
        var fastest = 0f
        var loose = 0f
        var was: Float? = null
        while (t < 8f) {
            if (rng.nextInt(60) == 0) yaw = (rng.nextFloat() - 0.5f) * 6f
            walker.step(dt, 10f * leg, 0f, 0f, b.size, headYaw = yaw)
            t += dt
            // The way the face points against the body.
            val at = walker.move(b.spec.headBone, head[0], head[1], head[2])
            val nose = walker.move(b.spec.headBone, head[0] + 1f, head[1], head[2])
            val way = kotlin.math.atan2(nose[2] - at[2], nose[0] - at[0])
            was?.let { fastest = max(fastest, abs(kotlin.math.atan2(sin(way - it), cos(way - it))) / dt) }
            was = way
            val neck = walker.move(b.spec.neckBone, head[0], head[1], head[2])
            loose = max(loose, BodySpec.distance(at, neck) / b.spec.legLength)
        }
        "turns %.1f rad/s, off its neck %.3f".format(fastest, loose).takeIf { fastest > 3.2f || loose > 0.02f }
    }

    @Test
    fun theHeadIsCarriedLevelAndNeverHangs() = beings { b, rng ->
        val head = b.spec.head ?: return@beings null
        val walker = Walker(b.spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = b.spec.legLength * b.size
        val n = b.spec.trunkPieces * 3
        val drawn = elevation(head[0] - b.spec.trunk[n], head[1] - b.spec.trunk[n + 1], head[2] - b.spec.trunk[n + 2])
        var lean = 0f
        var bent = 0f
        var t = 0f
        var word = Stand.UP
        var aloft = false
        var goal = 0f
        var turn = 0f
        var urgent = 0
        while (t < 30f) {
            if (rng.nextInt(90) == 0) {
                word = Stand.values()[rng.nextInt(Stand.values().size)]
                aloft = rng.nextInt(8) == 0
                goal = (rng.nextFloat() - 0.3f) * 20f * leg
                turn = (rng.nextFloat() - 0.5f) * 6f
                urgent = rng.nextInt(3)
            }
            walker.step(dt, goal, 0f, turn, b.size, urgent = urgent, stand = word, aloft = aloft, headYaw = turn * 0.2f)
            t += dt
            val at = walker.move(b.spec.headBone, head[0], head[1], head[2])
            val up = walker.move(b.spec.headBone, head[0], head[1] + 1f, head[2])
            lean = max(lean, kotlin.math.acos((up[1] - at[1]).coerceIn(-1f, 1f)))
            val from = walker.spine.copyOfRange(n, n + 3)
            bent = max(bent, abs(elevation(at[0] - from[0], at[1] - from[1], at[2] - from[2]) - drawn))
        }
        "head leans %.2f, neck bent %.2f rad".format(lean, bent).takeIf { lean > 0.218f || bent > 0.5f }
    }

    private fun elevation(x: Float, y: Float, z: Float) = kotlin.math.atan2(y, hypot(x, z))

    @Test
    fun whatHangsDragsOnTheGroundAndNotInIt() = beings { b, rng ->
        val s = b.spec
        // A tail longer than the body is high, lying on the ground at its end.
        val pieces = 5
        val low = 0.04f * s.legLength
        val tail = FloatArray((pieces + 1) * 3) { i ->
            val j = i / 3
            when (i % 3) { 0 -> s.trunk[0] - j * 0.35f * s.legLength; 1 -> max(low, s.trunk[1] * (1f - j / 3f)); else -> 0f }
        }
        val spec = BodySpec(s.trunk, s.head, s.legs, listOf(BodySpec.Chain(0, tail)), s.pivotX, s.pivotZ, s.rearSlope)
        val walker = Walker(spec)
        walker.step(dt, 0f, 0f, 0f, b.size)
        val leg = spec.legLength * b.size
        val high = 0.1f * leg
        val ground = { x: Float, z: Float -> high * sin(x / (2f * leg)) * cos(z / (2f * leg)) }
        var under = 0f
        var t = 0f
        val long = 60f * natural(b) + 2f
        val words = listOf(Stand.SIT, Stand.LIE, Stand.CROUCH, Stand.UP)
        val word = words[rng.nextInt(words.size)]
        while (t < long) {
            val going = t < 0.5f * long
            walker.step(dt, (if (going) t / long else 0.5f) * 20f * leg, 0f, 0f, b.size, stand = if (going) Stand.UP else word, ground = ground)
            t += dt
            for (p in 0 until pieces) {
                val end = world(b, walker, walker.move(spec.firstChainBone + p, tail[p * 3 + 3], tail[p * 3 + 4], tail[p * 3 + 5]))
                under = max(under, (ground(end[0], end[2]) - end[1]) / leg)
            }
        }
        "tail %.3f of a leg in the ground, %s".format(under, word).takeIf { under > 0.05f }
    }
}
