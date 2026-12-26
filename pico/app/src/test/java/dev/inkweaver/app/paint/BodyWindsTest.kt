package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFrame
import dev.inkweaver.app.form.DesignKind
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.Ground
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
            listOf(dev.inkweaver.app.form.Eye(P3(nodes[0], nodes[1] + radius, nodes[2]), 0.04f, P3(cos(front), 0f, sin(front)), 0, false)),
            WorldPlan(Mood.NOON, Ground.GRASS, Ridge.HILLS, SkyLight.SUN, emptyList(), emptyList(), Setting.LAND),
        )
        return d to front
    }

    @Test
    fun aWaveRunsFromHeadToTailAndNoCurveIsSharp() {
        val seed = System.nanoTime()
        val rng = Random(seed)
        var ran = 0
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
            for (f in 0 until 600) {
                bend.update(dt, 0f, 0f, 0f, 0f, 0f)
                bend.weave(dt, wave, waves, false, 0f, 0f, coil)
                if (f < 300) continue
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
        assertTrue("seed $seed: only $ran long bodies", ran >= 30)
    }
}
