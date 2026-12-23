package dev.inkweaver.app.paint

import dev.inkweaver.app.content.InkStroke
import dev.inkweaver.app.content.PaperPoint
import dev.inkweaver.app.content.StrokeToFormAdapter
import dev.inkweaver.app.form.DesignParser
import dev.inkweaver.app.form.DesignResult
import dev.inkweaver.app.form.FormEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintedWorldBudgetTest {

    @Test
    fun deterministicDrawingSeedProducesIdenticalPaintedWorld() {
        val strokes = listOf(
            InkStroke(1L, listOf(PaperPoint(-0.2f, -0.1f), PaperPoint(0.2f, -0.1f), PaperPoint(0.2f, 0.15f), PaperPoint(-0.2f, 0.15f), PaperPoint(-0.2f, -0.1f))),
            InkStroke(2L, listOf(PaperPoint(-0.05f, 0.02f), PaperPoint(0.05f, 0.02f))),
        )
        val s1 = StrokeToFormAdapter.computeDrawingSeed(strokes)
        val s2 = StrokeToFormAdapter.computeDrawingSeed(strokes)
        assertEquals(s1, s2)
        assertTrue(s1 > 0L)

        val inflated = FormEngine.inflate(StrokeToFormAdapter.toFormStrokes(strokes), PaintLimits.FORM)
        assertNotNull(inflated)
        val world = PaintedWorld.of(inflated!!, s1)
        assertTrue("Expected steady tris <= 120,000, got ${world.triangles}", world.triangles <= 120_000)
        assertTrue("Expected steady batches <= 40, got ${world.batchCount}", world.batchCount <= 40)
    }

    @Test
    fun allBundledDesignsBuildWithPaintLimitsUnderBudget() {
        for (name in listOf("beast", "bird", "fish", "land")) {
            val stream = javaClass.classLoader!!.getResourceAsStream("form/design-$name.json")
            assertNotNull("Missing fixture form/design-$name.json", stream)
            val json = stream!!.bufferedReader().use { it.readText() }
            val parsed = DesignParser.parse(json)
            assertTrue("Failed to parse $name: $parsed", parsed is DesignResult.Success)
            val design = (parsed as DesignResult.Success).design
            val built = FormEngine.build(design, seed = 101L, limits = PaintLimits.FORM)
            val world = PaintedWorld.of(built, design.skin, seed = 101L)
            val dry = world.setting != dev.inkweaver.app.form.Setting.UNDERWATER &&
                world.ground in setOf(dev.inkweaver.app.form.Ground.GRASS, dev.inkweaver.app.form.Ground.SNOW, dev.inkweaver.app.form.Ground.SAND)
            val maxTris = if (dry) 140_000 else 120_000
            assertTrue("$name tris=${world.triangles} > $maxTris", world.triangles <= maxTris)
            assertTrue("$name batches=${world.batchCount} > 40", world.batchCount <= 40)
            assertTrue("$name fields=${world.fields.size} > 16", world.fields.size <= 16)
        }
    }
}
