package dev.inkweaver.app.paint

import dev.inkweaver.app.TestSeed
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Eye
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Sculptor
import dev.inkweaver.app.touch.BodySpec
import dev.inkweaver.app.touch.Walker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-194: a body drawn lying, sitting or crouched gets up on its own legs and lies down again. */
class GetsUpTest {
    @get:org.junit.Rule val seedSaid = TestSeed

    private val dt = 1f / 30f
    private val seeds = kotlin.random.Random(TestSeed.value).let { r -> List(12) { r.nextInt(1, 1_000_000) } }

    /** One to four rows of legs under a level trunk, each folded so that the hip is [fold] of the leg over the foot. */
    private fun spec(r: Random, fold: Float): BodySpec {
        val rows = r.nextInt(1, 5)
        val upper = 0.2f + r.nextFloat() * 0.8f
        val lower = upper * (0.7f + r.nextFloat() * 0.6f)
        val high = fold * (upper + lower)
        val ankle = 0.05f
        val length = 0.6f * rows * (upper + lower)
        val legs = (0 until rows).flatMap { row ->
            val x = if (rows == 1) 0f else -length / 2 + length * row / (rows - 1)
            listOf(1f, -1f).map { side ->
                val hip = floatArrayOf(x, ankle + high, side * 0.2f)
                val along = (upper * upper + high * high - lower * lower) / (2f * high)
                val out = sqrt((upper * upper - along * along).coerceAtLeast(0f))
                val knee = floatArrayOf(x - out, hip[1] - along, hip[2])
                BodySpec.Leg(0, hip, knee, floatArrayOf(x, ankle, hip[2]), floatArrayOf(-1f, 0f, 0f))
            }
        }
        val y = ankle + high
        val trunk = floatArrayOf(-length / 2, y, 0f, 0f, y, 0f, length / 2, y, 0f)
        return BodySpec(trunk, floatArrayOf(length / 2 + 0.3f * upper, y, 0f), legs, emptyList(), 0f, 0f)
    }

    private fun Walker.hipHeight() = (0 until spec.legs.size).map { joints[it * 9 + 1] }.average().toFloat()
    private fun Walker.run(seconds: Float) = repeat((seconds / dt).toInt()) { step(dt, 0f, 0f, 0f, 1f) }

    @Test
    fun aFoldedBodyGetsUpAndLiesDownAgain() {
        for (seed in seeds) {
            val r = Random(seed)
            val s = spec(r, 0.45f + r.nextFloat() * 0.2f)
            val w = Walker(s)
            val drawn = s.legs[0].hip[1]
            val at = { "seed $seed, ${s.legs.size} legs: " + "%.2f drawn, %.2f".format(Locale.ROOT, drawn, w.hipHeight()) }
            w.run(1f)
            assertEquals("at first as drawn, ${at()}", drawn, w.hipHeight(), 0.1f * s.legLength)
            w.run(6f)
            assertTrue("up, ${at()}", w.hipHeight() > drawn + 0.15f * s.legLength)
            for (i in s.legs.indices) if (w.planted(i)) assertTrue("foot $i off the ground, seed $seed", abs(w.joints[i * 9 + 7] - 0.05f) < 0.06f * s.legLength)
            var lowest = Float.MAX_VALUE
            repeat((25f / dt).toInt()) {
                val before = w.hipHeight()
                w.run(dt)
                assertTrue("a jump, seed $seed", abs(w.hipHeight() - before) < 0.08f * s.legLength)
                lowest = minOf(lowest, w.hipHeight())
            }
            assertTrue("never rests, ${at()} lowest $lowest", lowest < drawn + 0.1f * s.legLength)
        }
    }

    @Test
    fun aBodyDrawnStandingStaysSo() {
        for (seed in seeds) {
            val w = Walker(spec(Random(seed), 0.93f))
            assertTrue("seed $seed", !w.folds)
        }
    }

    /** Thighs and shins drawn as parts of their own: each pair is one leg with its foot on the ground. */
    @Test
    fun aLegDrawnInTwoPartsIsOneLeg() {
        for (seed in seeds) {
            val r = Random(seed)
            val thick = 0.08f + r.nextFloat() * 0.06f
            val knee = 0.35f + r.nextFloat() * 0.25f
            val back = 0.4f + r.nextFloat() * 0.3f
            fun leg(x: Float) = """{"k":"limb","m":1,"b":0.05,"move":"step","p":[[$x,0.8,0.3,$thick],[${x - back},$knee,0.3,$thick]]},
                {"k":"limb","m":1,"b":0.05,"move":"step","p":[[${x - back},$knee,0.3,$thick],[${x - 0.1f},0.08,0.3,0.07]]},"""
            val text = """{"name":"Made Up","kind":"creature","legs":4,"parts":[
                {"k":"limb","b":0.2,"p":[[-1,1.0,0,0.35],[1,1.0,0,0.3]]},${leg(-0.8f)}${leg(0.8f)}
                {"k":"ball","c":[-1.4,1.2,0],"s":[0.3,0.3,0.3]}],"details":[{"k":"eye","m":1,"c":[-1.65,1.3,0.15],"r":0.06,"d":[-1,0,0]}]}"""
            val design = (DesignParser.parse(text) as DesignResult.Success).design
            val skeleton = PartRig.create(design, groundY = 0f, frontAngle = BodyFront.angle(design))!!.skeleton!!
            val legs = skeleton.spec(0f, 0f).legs
            assertEquals("seed $seed", 4, legs.size)
            for (l in legs) assertTrue("seed $seed: foot at ${l.ankle[1]}, hip ${l.hip[1]}", l.ankle[1] < 0.25f && l.hip[1] > 0.7f)
        }
    }

    /** A sitting leg has its knee over its hip fore and aft: it is no spider's, and it opens without folding further. */
    @Test
    fun aSittingBodyGetsUpOnStraightLegs() {
        for (seed in seeds) {
            val r = Random(seed)
            val thigh = 0.4f + r.nextFloat() * 0.5f
            val shin = thigh * (0.9f + r.nextFloat() * 0.5f)
            val hipY = 0.05f + thigh * (0.35f + r.nextFloat() * 0.3f)
            val up = 0.5f + r.nextFloat() * 0.4f // the thigh points this far up, in radians
            val wide = 0.1f + r.nextFloat() * 0.2f
            val legs = listOf(1f, -1f).map { side ->
                val hip = floatArrayOf(0f, hipY, side * wide)
                val knee = floatArrayOf(thigh * cos(up), hipY + thigh * sin(up), side * wide * 1.2f)
                val drop = knee[1] - 0.05f
                val ankle = floatArrayOf(knee[0] + sqrt((shin * shin - drop * drop).coerceAtLeast(0.01f)), 0.05f, knee[2])
                BodySpec.Leg(0, hip, knee, ankle, floatArrayOf(cos(up), sin(up), 0f))
            }
            val trunk = floatArrayOf(0f, hipY, 0f, 0.1f, hipY + 0.4f, 0f, 0.2f, hipY + 0.8f, 0f)
            val w = Walker(BodySpec(trunk, floatArrayOf(0.3f, hipY + 1.1f, 0f), legs, emptyList(), 0f, 0f))
            val drawn = legs.map { BodySpec.distance(it.hip, it.ankle) }
            fun reach(i: Int) = BodySpec.distance(w.joints.copyOfRange(i * 9, i * 9 + 3), w.joints.copyOfRange(i * 9 + 6, i * 9 + 9))
            assertTrue("seed $seed stays down", w.folds)
            repeat((7f / dt).toInt()) {
                w.run(dt)
                for ((i, l) in legs.withIndex()) {
                    val length = l.upper + l.lower
                    assertTrue("seed $seed: leg $i folds to ${reach(i)} of drawn ${drawn[i]}", reach(i) > 0.93f * minOf(drawn[i], 0.8f * length))
                    assertTrue("seed $seed: leg $i crossed over", w.joints[i * 9 + 8] * l.hip[2] > 0f && w.joints[i * 9 + 5] * l.hip[2] > 0f)
                }
                if (w.risen >= 1f) return@repeat
            }
            for ((i, l) in legs.withIndex()) {
                assertTrue("seed $seed: leg $i not straight, ${reach(i) / (l.upper + l.lower)}", reach(i) > 0.8f * (l.upper + l.lower))
                assertTrue("seed $seed: foot $i not under its hip", abs(w.joints[i * 9 + 6] - w.joints[i * 9]) < 0.25f * (l.upper + l.lower))
            }
        }
    }

    /** A thigh with its knee in it and a foot part of its own, and an arm resting by the knee: no skin is torn off. */
    @Test
    fun aSittingBeingGetsUpWithoutTornSkin() {
        for (seed in seeds.take(6)) {
            val r = Random(seed)
            fun f(a: Float, b: Float) = a + r.nextFloat() * (b - a)
            val hipY = f(0.4f, 0.55f); val kneeX = f(0.45f, 0.65f); val kneeY = hipY + f(0.2f, 0.4f); val footX = kneeX + f(0.1f, 0.2f)
            val handY = kneeY - f(0f, 0.15f)
            val text = """{"name":"Made Up","kind":"creature","legs":2,"parts":[
                {"k":"limb","b":0.16,"p":[[0,$hipY,0,0.3],[0,1.1,0,0.3],[0.1,1.7,0,0.25]]},
                {"k":"limb","m":1,"b":0.1,"move":"step","p":[[0.1,$hipY,0.24,0.16],[$kneeX,$kneeY,0.28,0.12],[$footX,0.32,0.28,0.09]]},
                {"k":"limb","m":1,"b":0.08,"move":"step","p":[[$footX,0.32,0.28,0.075],[${footX + 0.05f},0.09,0.28,0.07],[${footX + 0.2f},0.06,0.28,0.06]]},
                {"k":"limb","m":1,"b":0.1,"move":"step","p":[[0.15,1.6,0.28,0.12],[0.45,1.15,0.34,0.09],[${kneeX + 0.1f},$handY,0.3,0.08]]},
                {"k":"ball","c":[0.2,2.1,0],"s":[0.27,0.26,0.25]}],"details":[{"k":"eye","m":1,"c":[0.45,2.15,0.12],"r":0.05,"d":[1,0,0]}]}"""
            val torn = torn((DesignParser.parse(text) as DesignResult.Success).design)
            assertTrue("seed $seed: $torn edges torn", torn == 0)
        }
    }

    /** The most edges of the skin ever drawn out to many times their length while it gets up. */
    private fun torn(d: FormDesign): Int {
        val front = BodyFront.angle(d)
        val limits = FormLimits(sculptureTriangles = 2400, sculptureStep = 0.06f, fieldCells = 60_000, fieldSamples = 1_500_000)
        val sc = Sculptor.build(
            d.parts, 0xffffff, limits, organic = true, frontX = cos(front), frontZ = sin(front),
            eyes = d.details.filterIsInstance<Eye>(), details = d.details, walkingLegs = PartRig.walkingLegs(d),
        )!!
        val p = sc.mesh.positions
        val ground = p.filterIndexed { i, _ -> i % 3 == 1 }.min()
        val rig = PartRig.create(d, groundY = ground, frontAngle = front)!!
        val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to rig.bindSmooth(p, indices = sc.mesh.indices)), shells = sc.shells))
        val life = CreatureLife(d, 1.5f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        var worst = 0
        var t = 0f
        while (t < 7f) {
            t += dt
            life.advance(t, floatArrayOf(0f, 1.65f, 7f))
            drive.update(dt, life)
            val q = drive.pose[0]!!
            var n = 0
            for (i in sc.mesh.indices.indices step 3) for (e in 0..2) {
                val a = sc.mesh.indices[i + e] * 3; val b = sc.mesh.indices[i + (e + 1) % 3] * 3
                fun len(s: FloatArray) = sqrt((s[a] - s[b]).let { it * it } + (s[a + 1] - s[b + 1]).let { it * it } + (s[a + 2] - s[b + 2]).let { it * it })
                if (len(q) > 0.3f && len(q) > 4f * len(p)) n++
            }
            worst = maxOf(worst, n)
        }
        return worst
    }
}
