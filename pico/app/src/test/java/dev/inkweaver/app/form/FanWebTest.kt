package dev.inkweaver.app.form

import dev.inkweaver.app.paint.PaintLimits
import dev.inkweaver.app.paint.PaintTexture
import dev.inkweaver.app.paint.PaintedWorld
import dev.inkweaver.app.paint.PartRig
import dev.inkweaver.app.touch.LifeWorldFx
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IW-42: verifies optional `fan.web` fills a double-sided sagging membrane using body skin pattern and ink outline,
 * stays within detail budget, moves smoothly with the rig without tearing, and preserves old answers unchanged.
 */
class FanWebTest {

    private fun parse(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    @Test
    fun oldFanWithoutWebDefaultsToZeroAndProducesNoSkinnedDetailGroup() {
        val d = parse("""{"name":"Old Fan","kind":"object","parts":[],"details":[{"k":"fan","o":[0,1,0],"tips":[[1,1,0],[0.5,1,0.8],[0,1,1]],"w":0.2,"color":"red"}],"world":{"setting":"land"}}""")
        val fan = d.details.single() as Fan
        assertEquals(0f, fan.web, 1e-6f)
        val built = FormEngine.build(d, 7L, PaintLimits.FORM)
        assertTrue("web=0 must produce no skinned detail group", built.details.none { it.skinned })
    }

    @Test
    fun umbrellaAndFourNewWebbedThingsBuildWithinBudgetAndWearSkinAndInk() {
        val names = listOf("umbrella", "handfan", "parachute", "lotus_pad", "hang_glider")
        for (name in names) {
            val stream = javaClass.classLoader!!.getResourceAsStream("motion/$name.json")
            assertNotNull("Missing motion/$name.json", stream)
            val json = stream!!.bufferedReader().readText()
            val design = parse(json)
            val webFans = design.details.filterIsInstance<Fan>().filter { it.web > 0f }
            assertTrue("$name must have at least one webbed fan", webFans.isNotEmpty())

            val built = FormEngine.build(design, 7L, PaintLimits.FORM)
            val totalDetailTris = built.details.sumOf { it.mesh.indices.size / 3 }
            assertTrue("$name detail tris $totalDetailTris exceed budget ${PaintLimits.FORM.detailTriangles}", totalDetailTris <= PaintLimits.FORM.detailTriangles)
            val webGroup = built.details.firstOrNull { it.skinned }
            assertNotNull("$name must emit a skinned web DetailGroup", webGroup)
            assertTrue("$name web must have non-trivial triangles", webGroup!!.mesh.indices.size / 3 >= 40)

            val world = PaintedWorld.of(built, design.skin, 7L)
            assertTrue("$name painted world must include SKIN batch for web", world.batches.any { it.texture == PaintTexture.SKIN })
        }
    }

    @Test
    fun radialWebClosesAllRoundEvenWithUnorderedTipsAndOpenWebSagsBetweenTips() {
        val root = P3(0f, 2f, 0f)
        // Deliberately scrambled angular order around Y.
        val tips = listOf(P3(1f, 1.6f, 0f), P3(-1f, 1.6f, 0f), P3(0f, 1.6f, 1f), P3(0f, 1.6f, -1f))
        val radialClosed = DetailBuilder.build(listOf(Fan(root, tips, 0.2f, 0xCC4422, mirror = false, web = 1.0f)), null)
        val closedTris = radialClosed.first { it.skinned }.mesh.indices.size / 3
        // 4 sectors * 2 * 6 * (2*6 + 1) = 624 triangles.
        assertTrue("Closed 4-sector radial web should have >= 500 tris (got $closedTris)", closedTris >= 500)

        // Open 2-tip fan with low web (0.3) vs taut web (1.0): low web sags deeper toward root at midpoint.
        val twoTips = listOf(P3(1f, 1.5f, 0.6f), P3(1f, 1.5f, -0.6f))
        val lowWeb = DetailBuilder.build(listOf(Fan(P3(0f, 1.5f, 0f), twoTips, 0.2f, 0xCC4422, mirror = false, web = 0.3f)), null).first { it.skinned }.mesh
        val fullWeb = DetailBuilder.build(listOf(Fan(P3(0f, 1.5f, 0f), twoTips, 0.2f, 0xCC4422, mirror = false, web = 1.0f)), null).first { it.skinned }.mesh
        fun midMinRadius(m: FormMesh): Float {
            var minX = Float.MAX_VALUE
            var i = 0
            while (i < m.positions.size) {
                val x = m.positions[i]; val z = m.positions[i + 2]
                if (x > 0.2f && abs(z) < 0.08f) minX = minOf(minX, x)
                i += 3
            }
            return minX
        }
        assertTrue("Lower web value should sag deeper inward between tips", midMinRadius(lowWeb) < midMinRadius(fullWeb))
    }

    @Test
    fun webbedFanDeformsSmoothlyWithRigWithoutTearingOrNaNs() {
        for (name in listOf("hang_glider", "handfan", "umbrella")) {
            val json = javaClass.classLoader!!.getResourceAsStream("motion/$name.json")!!.bufferedReader().readText()
            val design = parse(json)
            val built = FormEngine.build(design, 7L, PaintLimits.FORM)
            val webMesh = built.details.first { it.skinned }.mesh
            val rig = PartRig.create(design, groundY = 0f, frontX = 1f)!!
            val bind = rig.bindSmooth(webMesh.positions)
            // Compute rest max edge length.
            fun maxEdge(pos: FloatArray): Float {
                var mx = 0f
                val idx = webMesh.indices
                var t = 0
                while (t + 2 < idx.size) {
                    val a = idx[t] * 3; val b = idx[t + 1] * 3; val c = idx[t + 2] * 3
                    mx = maxOf(
                        mx,
                        hypot(pos[a] - pos[b], hypot(pos[a + 1] - pos[b + 1], pos[a + 2] - pos[b + 2])),
                        hypot(pos[b] - pos[c], hypot(pos[b + 1] - pos[c + 1], pos[b + 2] - pos[c + 2])),
                        hypot(pos[c] - pos[a], hypot(pos[c + 1] - pos[a + 1], pos[c + 2] - pos[a + 2])),
                    )
                    t += 3
                }
                return mx
            }
            val restMax = maxEdge(webMesh.positions)
            for (step in 0 until 8) {
                rig.poseAt(step / 8f, active = true, allowFlap = true, blend = 1f)
                bind.deform(rig.boneDq)
                for (v in bind.outPos) assertTrue("$name non-finite deformed vertex", v.isFinite())
                val posedMax = maxEdge(bind.outPos)
                assertTrue("$name web tore at step $step: rest=$restMax posed=$posedMax", posedMax <= restMax * 1.45f)
            }
        }
    }

    @Test
    fun worldEffectsStoreSubjectRadiusForScaling() {
        val fx = LifeWorldFx()
        for (a in listOf(LifeAction.PETALS, LifeAction.WATER_RING, LifeAction.INK_RIPPLE)) {
            fx.resetAll()
            assertTrue(fx.trigger(a, 0f, 0f, 0f, radius = 0.6f, nowSec = 0f))
            val smallR = fx.activeOf(a)!!.radius
            fx.resetAll()
            assertTrue(fx.trigger(a, 0f, 0f, 0f, radius = 2.4f, nowSec = 0f))
            val largeR = fx.activeOf(a)!!.radius
            assertTrue("$a radius must scale with creature size ($smallR vs $largeR)", largeR >= smallR * 3.5f)
        }
    }
}
