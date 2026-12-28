package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
import dev.inkweaver.app.form.PartMove
import dev.inkweaver.app.form.Part
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.Detail
import dev.inkweaver.app.form.Ball
import dev.inkweaver.app.form.Limb
import dev.inkweaver.app.form.Mood
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Ridge
import dev.inkweaver.app.form.Setting
import dev.inkweaver.app.form.Skin
import dev.inkweaver.app.form.SkinPattern
import dev.inkweaver.app.form.SkyLight
import dev.inkweaver.app.form.WorldPlan
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** A long body lives with its whole length (IW-187), whatever shape it was drawn in. New bodies at each run. */
class BodyWindsTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    /** A legless body of even thickness along a random crooked line: a corner, a front standing up, any heading. */
    private fun body(rng: Random, radius: Float): Pair<FormDesign, Float> {
        val front = rng.nextFloat() * 2f * PI.toFloat()
        val n = 9
        val piece = (2.8f + rng.nextFloat() * 1.8f) / (n - 1)
        val corner = 2 + rng.nextInt(3)
        val upright = 0.6f + rng.nextFloat() * 0.9f
        val nodes = FloatArray(n * 4)
        var x = 0f; var y = 0.3f; var z = 0f
        // Tail first, along the ground, then up at a corner.
        for (k in n - 1 downTo 0) {
            nodes[k * 4] = x * cos(front) - z * sin(front); nodes[k * 4 + 1] = y
            nodes[k * 4 + 2] = x * sin(front) + z * cos(front); nodes[k * 4 + 3] = radius
            val up = if (k <= corner) upright else (rng.nextFloat() - 0.5f) * 0.2f
            x += piece * cos(up); y += piece * sin(up); z += (rng.nextFloat() - 0.5f) * 0.15f
        }
        val d = FormDesign(
            "long", "", DesignKind.CREATURE, null, Skin(SkinPattern.NONE, 0x8090a0, 0xd0a040, 0f),
            listOf(Limb(nodes, blend = 0.1f, mirror = false, move = null)),
            listOf(Eye(P3(nodes[0], nodes[1] + radius, nodes[2]), 0.04f, P3(cos(front), 0f, sin(front)), 0, false)),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        )
        return d to front
    }

    private fun turnAt(c: FloatArray, j: Int): Float {
        val a = FloatArray(3) { c[j * 3 + it] - c[(j - 1) * 3 + it] }
        val b = FloatArray(3) { c[(j + 1) * 3 + it] - c[j * 3 + it] }
        val la = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); val lb = sqrt(b[0] * b[0] + b[1] * b[1] + b[2] * b[2])
        return acos(((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]) / (la * lb)).coerceIn(-1f, 1f))
    }

    /** [d] with more on it. */
    private fun with(d: FormDesign, parts: List<Part> = emptyList(), details: List<Detail> = emptyList()) = FormDesign(
        d.name, d.story, d.kind, d.viewDistance, d.skin, d.parts + parts, d.details + details, d.world,
    )

    private fun winds(d: FormDesign, front: Float) = BodyBend.createCanonical(d, BodyFrame(front))?.canWind(0, false) == true

    @Test
    fun onlyABodyWhoseOwnMassIsLongWinds() {
        val seed = TestSeed.value
        val rng = Random(seed)
        var long = 0
        for (idx in 0 until 40) {
            val radius = 0.07f + rng.nextFloat() * 0.07f
            val (d, front) = body(rng, radius)
            if (!winds(d, front)) continue
            long++
            val name = "seed $seed body $idx"
            val nodes = (d.parts[0] as Limb).nodes
            fun at(node: Int, up: Float = 0f) = P3(nodes[node * 4], nodes[node * 4 + 1] + up, nodes[node * 4 + 2])
            // A shell or bell much thicker than the body, anywhere along it.
            val size = radius * (3.5f + rng.nextFloat() * 2f)
            val shell = Ball(at(2 + rng.nextInt(5), radius), P3(size, size, size), false, 0.1f, false)
            assertTrue("$name: a shelled body winds", !winds(with(d, listOf(shell)), front))
            // A second neck with a head and eyes of its own, rising from the far half.
            val from = 5 + rng.nextInt(3)
            val top = at(from, 1.2f)
            val neck = Limb(floatArrayOf(at(from).x, at(from).y, at(from).z, radius, top.x, top.y, top.z, radius), 0.1f, false, null)
            val head = Ball(top, P3(radius * 1.8f, radius * 1.8f, radius * 1.8f), false, 0.1f, false)
            val eye = Eye(P3(top.x, top.y, top.z + radius * 1.8f), 0.04f, P3(0f, 0f, 1f), 0, true)
            assertTrue("$name: a two headed body winds", !winds(with(d, listOf(neck, head), listOf(eye)), front))
            // A pair of large wings.
            val root = at(4)
            val wing = Fan(root, listOf(P3(root.x, root.y + 0.4f, root.z + 2.2f)), 0.4f, 0, true, PartMove.FLAP)
            assertTrue("$name: a large winged body winds", !winds(with(d, details = listOf(wing)), front))
        }
        assertTrue("seed $seed: only $long long bodies", long >= 30)
    }

    @Test
    fun beingPutDownElsewhereIsNoTurnToTrailBehind() {
        val seed = TestSeed.value
        val rng = Random(seed)
        val (d, front) = body(rng, 0.1f)
        val bend = BodyBend.createCanonical(d, BodyFrame(front))!!
        bend.update(1f / 30f, 0f, 0f, 0f, 0f, 0f)
        bend.placed()
        for (f in 0 until 30) bend.update(1f / 30f, 0f, 0f, 1f + rng.nextFloat(), 0f, 0f).also { bend.placed() }
        for (i in bend.chain.indices) assertTrue("seed $seed: the body trails", kotlin.math.abs(bend.chain[i] - bend.restChain[i]) < 1e-3f)
    }

    @Test
    fun aLongFlyerKeepsAllOfItselfAwayFromThePerson() {
        val seed = TestSeed.value
        val rng = Random(seed)
        val at = FloatArray(3)
        for (idx in 0 until 20) {
            val length = 2f + rng.nextFloat() * 5f
            val flight = Flight(length)
            flight.keep(1f)
            flight.start(0f, 1f, -2f - rng.nextFloat() * 3f, rng.nextFloat() * 6f)
            var px = 0f; var pz = 0f
            for (f in 0 until 1800) {
                if (f % 300 == 0) { px = rng.nextFloat() * 2f - 1f; pz = rng.nextFloat() * 2f - 1f }
                flight.step(1f / 30f, true, px, 1.6f, pz, 0f, -3f)
                if (f % 30 != 0) continue
                for (k in 0..16) {
                    flight.behind(length * k / 16, at)
                    if (at[1] < 1.9f) {
                        val far = kotlin.math.hypot(at[0] - px, at[2] - pz)
                        assertTrue("seed $seed flyer $idx: $far m from the person", far > 1.45f)
                    }
                }
            }
        }
    }

    @Test
    fun aWaveRunsFromHeadToTailAndNoCurveIsSharp() {
        val seed = TestSeed.value
        val rng = Random(seed)
        var ran = 0
        var stoppedShare = 0f
        for (idx in 0 until 40) {
            val radius = 0.07f + rng.nextFloat() * 0.09f
            val (d, front) = body(rng, radius)
            val frame = BodyFrame(front)
            val bend = BodyBend.createCanonical(d, frame) ?: continue
            if (!bend.canWind(0, false)) continue
            ran++
            val name = "seed $seed body $idx"
            val rest = bend.restChain
            val joints = rest.size / 3
            val binding = bend.bind(rest.copyOf())
            val coil = if (idx % 4 == 3) 1f else 0f
            val wave = 0.2f + rng.nextFloat() * 0.8f
            val waves = 0.8f + rng.nextFloat() * 1.2f
            val dt = 1f / 30f
            val seen = ArrayList<FloatArray>()
            var sharpest = 0f
            val turns = ArrayList<FloatArray>()
            for (f in 0 until 600) {
                bend.update(dt, 0f, 0f, 0f, 0f, 0f)
                bend.weave(dt, wave, waves, false, 0f, 0f, coil)
                if (f < 300) continue
                turns += FloatArray(joints - 2) { j -> turnAt(bend.chain, j + 1) }
                val p = rest.copyOf().also { bend.apply(binding, it) }
                seen += p
                // Every third joint, so that the unevenness of the blend does not count as a curve.
                for (j in 3 until joints - 3) {
                    val a = FloatArray(3) { p[j * 3 + it] - p[(j - 3) * 3 + it] }
                    val b = FloatArray(3) { p[(j + 3) * 3 + it] - p[j * 3 + it] }
                    val la = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); val lb = sqrt(b[0] * b[0] + b[1] * b[1] + b[2] * b[2])
                    val turn = acos(((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]) / (la * lb)).coerceIn(-1f, 1f))
                    if (turn > 1e-3f) sharpest = maxOf(sharpest, 2f * radius / ((la + lb) / 2f / turn))
                }
            }
            // No tight J: joints do not stop one after another at the most they may turn.
            val length = (1 until joints).sumOf { j -> sqrt((0..2).sumOf { a -> ((rest[j * 3 + a] - rest[j * 3 - 3 + a]) * (rest[j * 3 + a] - rest[j * 3 - 3 + a])).toDouble() }) }.toFloat()
            // A piece over three times the thickness, or the wider curve a thin body keeps.
            val most = length / (joints - 1) / maxOf(6f * radius, 0.11f * length)
            val stopped = turns.sumOf { t -> (0 until t.size - 2).count { j -> (j..j + 2).all { t[it] > 0.98f * most } } }
            val share = stopped.toFloat() / (turns.size * (joints - 4))
            if (coil == 0f) stoppedShare += share
            // The smallest radius is about three times the thickness.
            assertTrue("$name: radius ${1f / sharpest} thicknesses", sharpest <= 1f / 2.4f)
            if (coil > 0f) continue
            var moving = 0
            for (j in 0 until joints) {
                val far = (0..2).maxOf { axis -> seen.maxOf { it[j * 3 + axis] } - seen.minOf { it[j * 3 + axis] } }
                if (far > 0.04f) moving++
            }
            assertTrue("$name: only $moving of $joints joints move", moving >= joints * 0.8f)
            // Toward the tail every place does later what the one before it did.
            val across = seen.map { p ->
                val ax = p[0] - p[joints * 3 - 3]; val az = p[2] - p[joints * 3 - 1]
                val l = sqrt(ax * ax + az * az)
                FloatArray(joints) { j -> ((p[j * 3] - p[0]) * az - (p[j * 3 + 2] - p[2]) * ax) / l }
            }
            val still = FloatArray(joints) { j -> across.map { it[j] }.average().toFloat() }
            fun alike(late: Int) = (6 until joints - 3).sumOf { j ->
                (20 until across.size - 20).sumOf { t -> ((across[t][j] - still[j]) * (across[t + late][j + 2] - still[j + 2])).toDouble() }
            }
            assertTrue("$name: the wave does not run toward the tail", alike(8) > alike(-8))
        }
        assertTrue("seed $seed: joints stop at the tightest turn in ${stoppedShare / ran * 100}% of places", stoppedShare / ran < 0.008f)
        assertTrue("seed $seed: only $ran long bodies", ran >= 30)
    }
}
