package dev.inkweaver.app.touch

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.LifeAction
import dev.inkweaver.app.form.LifeCan
import dev.inkweaver.app.form.LifePlan
import dev.inkweaver.app.form.LifeStep
import dev.inkweaver.app.form.LifeTemper
import dev.inkweaver.app.form.MotionCarry
import dev.inkweaver.app.form.MotionParams
import dev.inkweaver.app.form.Posture
import dev.inkweaver.app.paint.BodyForm
import dev.inkweaver.app.paint.PartRig
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-50: random bodies, fixed seeds. */
class ManyFormsTest {
    private val dt = 1f / 60f

    /** A trunk of random pieces, sometimes with legs, sometimes with wings, sometimes neither. */
    private fun design(rng: Random): dev.inkweaver.app.form.FormDesign {
        val length = 0.5 + rng.nextDouble() * 4.0
        val y = 0.6 + rng.nextDouble()
        val nodes = (0..5).joinToString(",") { i ->
            "[${length / 2 - i * length / 5},${y + rng.nextDouble() * 0.4 - 0.2},${rng.nextDouble() * 0.3 - 0.15},${0.08 + rng.nextDouble() * 0.2}]"
        }
        val parts = arrayListOf("""{"k":"limb","p":[$nodes]}""")
        if (rng.nextBoolean()) repeat(1 + rng.nextInt(4)) { i ->
            val x = length / 2 - (i + 0.5) * length / 5
            parts += """{"k":"limb","m":true,"move":"step","p":[[$x,$y,0.2,0.1],[${x + 0.1},${y * 0.5},0.35,0.07],[$x,0.06,0.4,0.06]]}"""
        }
        if (rng.nextBoolean()) parts += """{"k":"limb","m":true,"move":"flap","p":[[0,$y,0.2,0.1],[-0.1,${y + 0.2},0.9,0.07],[-0.3,${y + 0.1},1.6,0.04]]}"""
        val json = """{"name":"any","kind":"creature","parts":[${parts.joinToString(",")}]}"""
        return (DesignParser.parse(json) as DesignResult.Success).design
    }

    private fun gap(a: FloatArray, i: Int, b: FloatArray, j: Int): Float {
        val x = a[i * 3] - b[j * 3]; val y = a[i * 3 + 1] - b[j * 3 + 1]; val z = a[i * 3 + 2] - b[j * 3 + 2]
        return sqrt(x * x + y * y + z * z)
    }

    @Test
    fun everyFormGoesSmoothlyIntoEveryOtherWithoutStretchingOrTearing() {
        val rng = Random(50)
        for (n in 0 until 60) {
            val form = BodyForm.create(design(rng), if (n % 2 == 0) 1f else -1f, 0f, long = n % 3 == 0) ?: continue
            val length = gap(form.joints, 0, form.joints, 1)
            // Pairs of skin points a centimetre apart.
            val points = FloatArray(400 * 3)
            for (p in 0 until 200) {
                val o = p * 6
                points[o] = rng.nextFloat() * 5f - 2.5f; points[o + 1] = 0.3f + rng.nextFloat() * 1.5f; points[o + 2] = rng.nextFloat() * 1.4f - 0.7f
                points[o + 3] = points[o] + 0.01f; points[o + 4] = points[o + 1]; points[o + 5] = points[o + 2]
            }
            val binding = form.bind(points)
            var before: FloatArray? = null
            for (from in Posture.entries) for (to in Posture.entries) for (posture in listOf(from, to)) {
                repeat(45) {
                    form.update(dt, posture, 1f, 0f)
                    for (i in 0 until BodyForm.PIECES) assertEquals("body $n piece $i", length, gap(form.joints, i, form.joints, i + 1), 0.001f)
                    val out = points.copyOf()
                    form.apply(binding, out)
                    for (p in 0 until 200) assertTrue("body $n tears in $from to $to", gap(out, p * 2, out, p * 2 + 1) < 0.12f)
                    before?.let { old -> for (p in 0 until 400) assertTrue("body $n jumps ${gap(out, p, old, p)} in $posture", gap(out, p, old, p) < 0.3f) }
                    before = out
                }
            }
            repeat(600) { form.update(dt, Posture.DRAWN, 0f, 0f) }
            val out = points.copyOf()
            form.apply(binding, out)
            for (i in out.indices) assertEquals("body $n does not come back to the drawing", points[i], out[i], 0.05f)
        }
    }

    @Test
    fun legsAndWingsKeepTheirLengthsInEveryForm() {
        val rng = Random(51)
        for (n in 0 until 80) {
            val rig = PartRig.create(design(rng), groundY = 0f) ?: continue
            fun lengths(points: FloatArray) = (0 until points.size / 3 - 1).map { gap(points, it, points, it + 1) }
            fun all() = (0 until rig.legCount).map { lengths(rig.posedLegPoints(it)) } +
                (0 until rig.motionChainCount).map { lengths(rig.posedMotionChainPoints(it)) }
            rig.poseAt(0f, gait = 0f)
            val drawn = all()
            repeat(20) {
                rig.poseAt(
                    rng.nextFloat(), gait = rng.nextFloat(), open = rng.nextFloat() * 2f - 1f,
                    tuck = rng.nextFloat(), splay = rng.nextFloat(),
                )
                for ((c, chain) in all().withIndex()) for ((s, l) in chain.withIndex()) {
                    assertEquals("body $n chain $c piece $s", drawn[c][s], l, 0.02f)
                }
            }
        }
    }

    @Test
    fun whateverFliesAlwaysComesDown() {
        val rng = Random(52)
        var flights = 0
        for (n in 0 until 200) {
            val fly = LifeStep(LifeAction.FLY, secs = 0.2f)
            val plan = LifePlan(
                size = rng.nextFloat(), touch = listOf(listOf(fly)),
                temper = LifeTemper(rng.nextFloat(), rng.nextFloat(), rng.nextFloat(), rng.nextFloat()),
            )
            val player = LifePlayer(
                plan, radius = 0.3f + rng.nextFloat(), obstacles = emptyList(),
                motion = MotionParams(carry = if (n % 2 == 0) MotionCarry.FLOAT else MotionCarry.GROUND),
                seed = n.toLong(), can = LifeCan(fly = 0.2f + 0.8f * rng.nextFloat(), dive = rng.nextFloat()),
            )
            var hx = 3f; var hz = 1f
            var aloft = 0f
            var last = 0f
            repeat(60 * 60) { t ->
                // Comes, goes, goes round, rushes, touches, and is sometimes gone altogether.
                if (t % 200 == 0) {
                    val gone = rng.nextInt(5) == 0
                    hx = if (gone) 30f else rng.nextFloat() * 10f - 5f
                    hz = if (gone) 30f else rng.nextFloat() * 10f - 5f
                }
                if (t % 333 == 1) player.triggerTouch(hx, hz)
                player.advance(dt, hx, hz)
                assertTrue("body $n jumps in height", abs(player.altitude - last) < 0.03f)
                assertTrue("body $n at ${player.altitude}", player.altitude in -0.25f..3f)
                if (player.altitude > 0.3f && last <= 0.3f) flights++
                aloft = if (player.altitude > 0.05f) aloft + dt else 0f
                assertTrue("body $n stays up $aloft s", aloft < 13f)
                last = player.altitude
            }
            repeat(60 * 15) { player.advance(dt, 30f, 30f) }
            assertEquals("body $n is left in the air", 0f, player.altitude, 0f)
        }
        assertTrue("only $flights flights", flights > 400)
    }

    @Test
    fun theAnswersNumbersAndTrickAreRead() {
        val json = """{"name":"a","kind":"creature","parts":[{"k":"ball","c":[0,1,0],"s":[0.5,0.4,0.4]}],
            "life":{"can":{"fly":0.9,"coil":2},"trick":[{"do":"rear"},{"do":"nothing"},{"do":"fly"}]}}"""
        val life = (DesignParser.parse(json) as DesignResult.Success).design.life!!
        assertEquals(0.9f, life.can!!.fly, 0f)
        assertEquals(1f, life.can!!.coil, 0f)
        assertEquals(listOf(LifeAction.REAR, LifeAction.FLY), life.trick.map { it.action })
    }
}
