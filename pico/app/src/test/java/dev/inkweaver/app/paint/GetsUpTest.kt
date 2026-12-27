package dev.inkweaver.app.paint

import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.touch.BodySpec
import dev.inkweaver.app.touch.Walker
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-194: a body drawn lying, sitting or crouched gets up on its own legs and lies down again. */
class GetsUpTest {
    private val dt = 1f / 30f
    private val seeds = List(12) { Random.nextInt(1, 1_000_000) }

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
}
