package dev.inkweaver.app.paint

import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormDesign
import dev.inkweaver.app.form.FormEngine
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IW-43 Part B: up to four subjects in one drawing. */
class SubjectsTest {
    private fun design(json: String): FormDesign = (DesignParser.parse(json) as DesignResult.Success).design

    private fun stored(name: String) = javaClass.classLoader!!.getResourceAsStream("interact/$name.json")!!.bufferedReader().use { it.readText() }

    private fun world(d: FormDesign) = PaintedWorld.of(FormEngine.build(d, 7, PaintLimits.FORM), d.skin, 7)

    @Test
    fun atMostFourSubjectsEachWithItsOwnMeshesRulesAndPlace() {
        val d = design(stored("four-subjects"))
        assertEquals(3, d.others.size)
        val w = world(d)
        assertEquals(3, w.others.size)
        assertEquals(setOf(0, 1, 2, 3), w.batches.map { it.subject }.toSet())
        // None of these travels, so their shadows lie with the items'.
        assertEquals(0, w.subjectShadows.size)
        for ((n, s) in w.others.withIndex()) {
            val own = w.batches.filter { it.subject == n + 1 }
            val plan = SubjectActPlan.of(s.design, own.map { it.positions }, own.map { it.indices }, BooleanArray(own.size) { own[it].texture == PaintTexture.SOLID })
            assertNotNull(plan)
            assertEquals(s.design.life!!.rules.size, plan!!.rules.size)
            // The meshes are about the subject's own middle, and nothing of the world stands inside it.
            assertTrue(s.reach in 0.2f..3f)
            for (i in w.worldItems) assertTrue("${i.kind} stands in subject $n", hypot(i.x - s.x, i.z - s.z) > s.reach)
        }
        // The first subject reaches no further than its own meshes.
        assertTrue(w.sculptureReach < 3f)
    }

    @Test
    fun allSubjectsShareOneTriangleBudget() {
        fun sculpted(d: FormDesign) = world(d).batches.filter { it.layer == PaintLayer.SCULPTURE }.sumOf { it.triangles }
        val one = design(stored("seesaw"))
        val four = design(stored("four-subjects"))
        val limit = PaintLimits.FORM.sculptureTriangles + PaintLimits.FORM.detailTriangles
        // Contour lines and two sides of a web come on top of the form's own triangles.
        assertTrue("${sculpted(four)}", sculpted(four) < limit * 3)
        assertTrue(world(four).triangles < 350_000)
        assertTrue(world(one).batches.all { it.subject == 0 } && world(one).others.isEmpty())
    }

    @Test
    fun aDrawingMadeOnlyOfFurtherSubjectsIsBuilt() {
        val d = design("""{"kind":"landscape","subjects":[{"kind":"object","at":[2,0],"parts":[{"k":"ball","c":[0,1,0],"s":[0.4,0.4,0.4]}]}],"world":{"setting":"land","ground":"grass"}}""")
        assertEquals(1, world(d).others.size)
    }

    @Test
    fun fourSubjectsStayWithinTheHeadsetsPeakEvenWhenAllOfThemTravel() {
        // The same four, each now able to walk.
        val walking = stored("four-subjects").replace("\"mood\":\"waiting\"", "\"mood\":\"walking\",\"motion\":{\"carry\":\"ground\"}")
        val world = world(design(walking))
        assertEquals(3, world.subjectShadows.size)
        val (triangles, draws) = BloomPeakTest().peak(world)
        println("four subjects: $triangles triangles, $draws draws before the sky, ground and lights")
        // 18 for sky, ground and rings. Lit shells and lamps show only after the bloom, when each batch is drawn once.
        assertTrue("$draws draws", draws + 18 <= 90)
        assertTrue("$triangles triangles", triangles + BloomPeakTest.FLAT_TRIANGLES <= 350_000)
    }
}
