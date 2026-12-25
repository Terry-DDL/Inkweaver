package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.BodyFront
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Sculptor
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sign
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** A thick body takes its other forms without drawing its skin out so far that the brake has to act (IW-84). */
class ThickBodyTest {
    /** Comes closer in steps, stands, goes back, then runs in. */
    private fun walk(t: Float): Float {
        var z = 7f; var c = 6f
        fun go(m: Float, v: Float, pause: Float) {
            if (t > c) z += sign(m) * min(abs(m), v * (t - c))
            c += abs(m) / v + pause
        }
        repeat(4) { go(-1f, 1.2f, 1.5f) }; c += 8f
        repeat(3) { go(1f, 1.2f, 0.8f) }; c += 6f
        go(-2.5f, 3f, 6f); go(3f, 1.2f, 5f)
        return z
    }

    @Test
    fun wideBodiesOnManyLegsNeverNeedTheBrake() {
        val rng = Random(84L)
        val coarse = FormLimits(sculptureTriangles = 1200, sculptureStep = 0.08f, fieldCells = 12_000, fieldSamples = 500_000)
        // Only the parts are made up; the life that moves them is a stored answer's.
        val answer = File("src/test/resources/ai/answer-shelled.json").readText()
        val head = answer.substring(0, answer.indexOf("\"parts\""))
        val tail = answer.substring(answer.indexOf("\"details\""))
        val braked = ArrayList<String>()
        for (k in 0 until 60) {
            val w = 0.7f + rng.nextFloat() * 0.8f
            val h = 0.3f + rng.nextFloat() * 0.5f
            val deep = 0.5f + rng.nextFloat() * 0.6f
            val legs = 4 + 2 * rng.nextInt(5)
            val y = h + 0.5f
            val parts = ArrayList<String>()
            parts += """{"k":"ball","b":0.2,"c":[0,$y,0],"s":[$w,$h,$deep]}"""
            for (pair in 0 until legs / 2) for (side in floatArrayOf(1f, -1f)) {
                val z = (0.5f - pair / (legs / 2f - 1f)) * deep
                parts += """{"k":"limb","b":0.1,"move":"step","p":[[${side * w * 0.7f},$y,$z,0.1],""" +
                    """[${side * (w + 0.3f)},${y - 0.1f},$z,0.08],[${side * (w + 0.5f)},0.08,$z,0.06]]}"""
            }
            val design = (DesignParser.parse("$head\"parts\":[${parts.joinToString(",")}],$tail") as DesignResult.Success).design
            val mesh = Sculptor.build(design.parts, 0xffffff, coarse)!!.mesh
            var ground = 9f
            var reach = 0f
            for (i in mesh.positions.indices step 3) {
                ground = min(ground, mesh.positions[i + 1])
                reach = maxOf(reach, hypot(mesh.positions[i], mesh.positions[i + 2]))
            }
            val front = BodyFront.angle(design)
            val rig = PartRig.create(design, groundY = ground, frontAngle = front) ?: continue
            val skin = rig.bindSmooth(mesh.positions, indices = mesh.indices)
            val life = CreatureLife(design, reach * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
            val drive = RigDrive(PreparedPartRig(rig, mapOf(0 to skin)))
            var t = 0f
            while (t < 55f) {
                t += 1f / 60
                life.advance(t, floatArrayOf(0f, 1.65f, walk(t)))
                drive.update(1f / 60, life)
            }
            if (drive.brakeFrames > 0) braked += "body $k (w=$w h=$h legs=$legs) ${drive.brakeFrames}"
        }
        assertTrue(braked.joinToString("; "), braked.isEmpty())
    }
}
