package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.Fan
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import dev.inkweaver.app.form.P3
import dev.inkweaver.app.form.Web
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The surface between the ribs of a fan, on stored answers for things that no brief named. */
class WebbedFanTest {
    private val names = listOf("umbrella", "parachute", "frill", "handfan", "jelly")

    private fun design(name: String): FormDesign {
        val file = File("src/debug/assets/form/design-web-$name.json")
        return (DesignParser.parse(file.readText()) as DesignResult.Success).design
    }

    private fun webFan(name: String) = design(name).details.filterIsInstance<Fan>().first { it.web > 0f }

    @Test
    fun ribsAllRoundCloseAndArcsStayOpen() {
        for (name in names) {
            val fan = webFan(name)
            assertEquals(name, name != "handfan", Web.order(fan.root, fan.tips).closed)
        }
        // A nearly flat arc with tips a little to either side, like a wing, stays open.
        val wing = List(7) { P3(-1.5f * cos(it * 0.25f), 1.5f * sin(it * 0.25f), if (it % 2 == 0) 0.1f else -0.1f) }
        assertFalse(Web.order(P3(0f, 0f, 0f), wing).closed)
        // The order in which a design lists a ring does not matter.
        val fan = webFan("umbrella")
        val mixed = listOf(0, 4, 2, 6, 1, 5, 3, 7).map { fan.tips[it] }
        val order = Web.order(fan.root, mixed)
        assertTrue(order.closed)
        for (i in order.tips.indices) {
            val a = order.tips[i]; val b = order.tips[(i + 1) % order.tips.size]
            assertTrue("neighbours", distance(a, b) < 1.3f)
        }
    }

    @Test
    fun oldAnswersAreUnchanged() {
        val old = DesignParser.parse(File("src/debug/assets/form/design-beast.json").readText()) as DesignResult.Success
        for (fan in old.design.details.filterIsInstance<Fan>()) assertEquals(0f, fan.web)
    }

    @Test
    fun everyStoredDesignPaintsWithinTheBudget() {
        for (name in names) {
            val d = design(name)
            val built = FormEngine.build(d, 7, PaintLimits.FORM)
            assertTrue(name, built.details.any { it.webbed })
            assertTrue(name, built.details.sumOf { it.mesh.triangleCount } <= PaintLimits.FORM.detailTriangles)
            val world = PaintedWorld.of(built, d.skin, 7)
            val own = world.batches.filter { it.layer == PaintLayer.SCULPTURE }
            own.forEach { checkBatch("$name ${it.texture}", it) }
            assertTrue(name, own.any { it.twoSided })
            // A web in the body's pigment wears the body's pattern.
            val skinned = d.skin.pattern.name != "NONE" && d.details.filterIsInstance<Fan>().any { it.web > 0f && it.color == d.skin.tint }
            assertEquals(name, skinned, own.any { it.twoSided && it.texture == PaintTexture.SKIN })
        }
    }

    /** Whatever the rig does, points that lie together stay together. */
    @Test
    fun aMovingWebDoesNotTear() {
        for (move in listOf("flap", "wave")) for (size in listOf(1f, 0.3f)) {
            val tips = List(6) { "[${-0.2 * size + it * 0.3 * size},${1.5 + 1.4 * size},${(0.4 + it * 0.1) * size + 0.3}]" }
            val json = """{"name":"Test Wing","kind":"creature","parts":[{"k":"ball","c":[0,1.5,0],"s":[0.5,0.4,0.4]}],
                "details":[{"k":"fan","m":1,"o":[0,1.5,0.3],"tips":[${tips.joinToString(",")}],"web":1,"move":"$move"}],"world":{}}"""
            val d = (DesignParser.parse(json) as DesignResult.Success).design
            val web = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7).batches.single { it.twoSided && it.layer == PaintLayer.SCULPTURE }
            val rig = PartRig.create(d, groundY = 0f)!!
            val binding = rig.bindSmooth(web.positions)
            var moved = 0f
            for (step in 1..6) {
                rig.poseAt(phase = step * 0.17f)
                binding.deform(rig.boneDq)
                val out = binding.outPos
                var worst = 0f
                for (t in web.indices.indices step 3) for (k in 0..2) {
                    val a = web.indices[t + k] * 3; val b = web.indices[t + (k + 1) % 3] * 3
                    worst = maxOf(worst, gap(out, a, b) - gap(web.positions, a, b))
                    moved = maxOf(moved, sqrt((0..2).sumOf { ((out[a + it] - web.positions[a + it]) * (out[a + it] - web.positions[a + it])).toDouble() }).toFloat())
                }
                assertTrue("$move $size stretches by $worst", worst < 0.12f)
            }
            assertTrue("$move $size does not move", moved > 0.01f)
        }
    }

    private fun gap(p: FloatArray, a: Int, b: Int) = sqrt(
        (p[a] - p[b]) * (p[a] - p[b]) + (p[a + 1] - p[b + 1]) * (p[a + 1] - p[b + 1]) + (p[a + 2] - p[b + 2]) * (p[a + 2] - p[b + 2]),
    )

    private fun distance(a: P3, b: P3) = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y) + (a.z - b.z) * (a.z - b.z))
}
