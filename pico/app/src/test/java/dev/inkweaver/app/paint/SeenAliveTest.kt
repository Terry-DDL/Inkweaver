package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.DetailBuilder
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormLimits
import dev.inkweaver.app.form.Sculptor
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-68: what was seen wrong of living bodies, held for any drawing. */
class SeenAliveTest {
    private val dt = 1f / 60f

    private class Being(val life: CreatureLife, val drive: RigDrive, val skin: PartRig.SkinBinding)

    private val STILL = 0.12f

    private fun design(body: String, stature: Float, bond: String): FormDesign {
        val text = File("src/test/resources/ai/answer-$body.json").readText()
        val block = "\"stature\":$stature,\"bond\":" + File("src/test/resources/bond/$bond.json").readText()
        val life = Regex("\"life\"\\s*:\\s*\\{")
        val with = if (life.containsMatchIn(text)) text.replaceFirst(life, "\"life\":{$block,") else "{\"life\":{$block}," + text.trim().removePrefix("{")
        return (DesignParser.parse(with) as DesignResult.Success).design
    }

    private fun being(d: FormDesign): Being {
        val sc = Sculptor.build(d.parts, 0xffffff, FormLimits())!!
        val groups = DetailBuilder.build(d.details, sc, FormLimits())
        var gy = 9f; var rad = 0.2f
        for (i in sc.mesh.positions.indices step 3) {
            gy = min(gy, sc.mesh.positions[i + 1]); rad = max(rad, hypot(sc.mesh.positions[i], sc.mesh.positions[i + 2]))
        }
        val front = dev.inkweaver.app.form.BodyFront.angle(d)
        val rig = PartRig.create(d, groundY = gy, frontAngle = front)!!
        val skin = rig.bindSmooth(sc.mesh.positions, indices = sc.mesh.indices)
        val binds = LinkedHashMap<Int, PartRig.SkinBinding>()
        binds[0] = skin
        groups.forEachIndexed { i, g -> binds[i + 1] = rig.bindDetailsByComponent(g.mesh.positions, g.mesh.indices, skinBind = skin) }
        val life = CreatureLife(d, rad * 0.85f, emptyList(), 1L, legCount = rig.legCount, frontAngle = front)
        return Being(life, RigDrive(PreparedPartRig(rig, binds)), skin)
    }

    /**
     * The worst frame of a walk out, as the farthest any place of the skin moves over what it may. Standing feet hold
     * it to [STILL]. A swinging foot goes a whole stride, at most 2.3 leg lengths (Alexander), along the way of least
     * jerk (peak 1.875 times the mean) in the time a leg of its length in the world takes to swing, never under 0.09 s.
     */
    private fun walkOutJump(b: Being): Float {
        val prev = b.skin.outPos.copyOf()
        var most = 0f
        var t = 0f
        var swung = false
        while (t < CreatureLife.WALK_SEC + 0.5f) {
            t += dt
            b.life.advance(t, floatArrayOf(0f, 1.65f, 7f))
            b.drive.update(dt, b.life)
            var step = 0f
            val p = b.skin.outPos
            for (i in p.indices step 3) {
                val x = p[i] - prev[i]; val y = p[i + 1] - prev[i + 1]; val z = p[i + 2] - prev[i + 2]
                step = max(step, sqrt(x * x + y * y + z * z))
            }
            p.copyInto(prev)
            val walker = b.drive.walking
            val swinging = walker != null && walker.spec.legs.indices.any { !walker.planted(it) }
            var may = STILL
            if (walker != null && (swinging || swung)) {
                val leg = walker.spec.legLength
                val swing = max(0.8f * sqrt(leg * b.life.scale / 9.81f), 0.09f)
                may = max(STILL, 1.875f * 2.3f * leg * dt / swing)
            }
            swung = swinging
            most = max(most, step / may)
        }
        return most
    }

    @Test
    fun walkingOutNeverJerksTheLegsAtAnySize() {
        val errs = ArrayList<String>()
        for (body in listOf("shelled", "cat", "bird", "long", "winged", "fish")) for (stature in floatArrayOf(0.25f, 0.6f, 2.6f, 7f)) {
            val made = design(body, stature, "two")
            // What flies does not walk out on its legs: it beats and floats, far more than a resting body may move.
            if (CreatureLife.flies(made)) continue
            val jump = walkOutJump(being(made))
            println("WALK $body $stature ${"%.3f".format(jump)}")
            if (jump > 1f) errs += "$body@$stature=$jump"
        }
        assertTrue(errs.joinToString(), errs.isEmpty())
    }
}
